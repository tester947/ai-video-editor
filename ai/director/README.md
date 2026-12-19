# AI Director: on-device editing model

The Director is the "brain" of the app's AI edit. It reads the user's request (any language, often vague) plus what the analysis engine found in the video, and makes every creative decision itself, like a professional director: which moments to keep, the hook, the order, pacing, zooms, captions, emoji and sound effects, music, colour, reframing and speed. It never asks questions back. It answers with a small **Director Decision** JSON; a deterministic compiler turns that into the Edit Plan (`docs/edit-plan.schema.json`) that the render engine plays.

```
user prompt ─┐
             ├─> candidate clips + compact prompt ─> Director LLM (llama.cpp, grammar) ─> Director Decision ─> compiler ─> Edit Plan
AnalysisIndex┘                                                                                                ↑
                                                                                                  AnalysisIndex (exact timestamps)
```

## Why this design

- **A 1-2B model can't do timestamp arithmetic reliably**, so the video is pre-cut into up to 30 candidate clips (`c00..c29`, snapped to sentences and scene cuts) and the model picks clip ids. All timing is done by the compiler.
- **Grammar-constrained decoding** (`grammar/director-decision.gbnf`) means the output always parses on the phone.
- **The compiler is a safety net**: unknown clip ids are dropped and the cut is trimmed to the target length.
- **Fine-tuned short prompt**: the craft rules live in the weights, so the on-device system prompt is two sentences, saving ~600 tokens of prefill per request.

## Base model

| | Qwen3.5-2B (ship) | Qwen3.5-0.8B (fast / low-end) |
|---|---|---|
| Licence | Apache-2.0 | Apache-2.0 |
| Q4_K_M GGUF | ~1.3 GB | ~0.52 GB |
| Fits 6 GB phone | yes, with whisper unloaded | yes |
| llama.cpp support | yes (`qwen35` arch) | yes |

Both are text+vision models, so a later version can also look at keyframes.

## What's here

| path | what |
|---|---|
| `schemas/` | Analysis Index (input) and Director Decision (output) JSON schemas |
| `grammar/director-decision.gbnf` | llama.cpp grammar generated from the decision schema |
| `prompts/` | system prompts (short one for the fine-tuned model, long rule-filled one for untuned models) |
| `director/clips.py` | candidate clip builder |
| `director/prompt.py` | prompt formatter and ChatML wrapper (thinking disabled) |
| `director/compiler.py` | Director Decision + analysis → Edit Plan |
| `director/expert.py` | the expert director: professional editing rules, the teacher the model learns from |
| `director/synth.py` | synthetic analysis for 14 kinds of phone video, English / Hindi / Telugu speech |
| `director/briefs.py` | user intents and how people really type them (English, Hinglish, Telugu-English, terse, typos, revisions) |
| `director/metrics.py`, `scripts/eval.py` | evaluation (validity, obedience to explicit asks, hook strength, moment quality, length, agreement with the expert) |
| `data/` | dataset: 4,000 train, 200 val, 200 test (`*.jsonl.gz`) plus a readable `sample.jsonl` |
| `golden/` | golden vectors for the Kotlin port |
| `train/` | LoRA trainer, merge + GGUF export, Colab notebook for the 2B model |
| `tests/` | unit tests (`python -m unittest discover -s ai/director/tests`) |
| `INTERFACE.md` | the contract with the Android app |

## The craft rules (summary of `expert.py`)

- Obey explicit asks first; fill everything unsaid with a professional default per content type (vlog, podcast, tutorial, cooking, gaming, travel, wedding, sports, dance, comedy, review, speech, family, concert), inferred from the analysis when the user doesn't say.
- Platform → format: Shorts/Reels/TikTok/status 9:16, YouTube 16:9, Instagram feed 4:5; 30 s default short; WhatsApp status ≤ 30 s; never longer than the usable footage, and say so.
- Hook in the first 3 s: the strongest moment (peak score, laugh, cheer, bold line, question, number) goes first.
- Story order after the hook; montages end on the strongest shot; keep the setup before a punchline.
- Talking videos: silence trimming tuned to the mood, punch-in zooms on key lines to hide jump cuts, captions on (muted viewing).
- Caption style, position and words per line by mood and aspect; captions in the spoken language unless asked.
- Emoji and sound effects only for funny/hype edits, on reactions, capped at one per 5-6 s, never for weddings, speeches or emotional edits.
- Music by mood, ducked under speech, skipped when the video already has music or the user said no.
- Hard cuts by default; crossfade / dip to black for emotional and cinematic; whip / zoom only for hype montages.
- Reframe to faces when the aspect changes; slow motion on the peak in sports and dance; 2x on slow process shots; voice clean-up when noisy.

## Reproduce

```bash
pip install -r ai/director/requirements.txt
cd ai/director
python scripts/build_dataset.py                 # regenerate data/ (deterministic seeds)
python scripts/make_golden.py                   # regenerate golden vectors + prompts
python -m unittest discover -s tests
python scripts/eval.py --backend expert         # upper bound: the rules themselves

# train (GPU recommended; see train/colab_train_director_2b.ipynb)
python train/train_lora.py --base Qwen/Qwen3.5-2B --out runs/director-2b --epochs 2
LLAMA_CPP=~/llama.cpp ./train/export_gguf.sh Qwen/Qwen3.5-2B runs/director-2b out/director-2b

# evaluate the GGUF the way the phone runs it
llama-server -m out/director-2b/director-Q4_K_M.gguf -c 4096 --port 8080 &
python scripts/eval.py --backend llama --name director-2b
```

Model weights are not stored in git; they are published separately (GitHub release or Hugging Face).

## Results (first checkpoint, Dec 2026)

| model | Director score /100 | explicit asks obeyed | hook strength |
|---|---|---|---|
| expert rules (upper bound) | 99.0 | 100% | 96% |
| Qwen3.5-2B untuned, long prompt | 49.9 | 47% | 16% |
| Qwen3.5-0.8B untuned, long prompt | 54.1 | 41% | 13% |
| **Director 0.8B v0.1** (100 CPU LoRA steps) | 88.5 | 82% | 90% |
| **Director 0.8B v0.1 + guards** | **94.0** | **98%** | 90% |

Full table and notes: `eval/RESULTS.md`. Weights (21 MB LoRA GGUF to load on top of the stock Qwen3.5-0.8B GGUF with llama.cpp `--lora`, or merge with `llama-export-lora`) are kept outside git.

## Next step for a stronger model

Train the 2B on a GPU with the whole dataset (`train/colab_train_director_2b.ipynb`, free Colab T4, about 1-2 hours), then re-run `scripts/eval.py`. Mixing in real analysis output from the app and a few hundred human-rated edits will matter more than more synthetic data.
