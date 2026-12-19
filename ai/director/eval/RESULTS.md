# Director evaluation results

Test set: `data/test.jsonl.gz` (videos and requests never seen in training). Models run through llama.cpp with the decision grammar and greedy decoding, exactly as on the phone. `expert` is the rule system the model is distilled from (the upper bound). Untuned base models get the long rule-filled system prompt (`prompts/system_zero_shot.txt`); the fine-tuned model gets the two-sentence one.

| metric | expert | base-0.8b-zero-shot | base-2b-zero-shot | base-2b-zero-shot+guards | director-0.8b-cpu-step100 | director-0.8b-cpu-step100+guards |
|---|---|---|---|---|---|---|
| examples | 200 | 15 | 12 | 12 | 50 | 50 |
| Director score /100 | 99.0 | 54.1 | 49.9 | 55.5 | 88.5 | 94.0 |
| valid Edit Plan | 100% | 100% | 83% | 83% | 100% | 100% |
| explicit asks obeyed | 100% | 41% | 47% | 68% | 82% | 98% |
| hook strength | 96% | 13% | 16% | 16% | 90% | 90% |
| moment quality | 102% | 85% | 84% | 86% | 102% | 101% |
| length within 25% | 96% | 40% | 50% | 58% | 78% | 90% |
| decisions match expert (F1) | 100% | 28% | 22% | 23% | 78% | 80% |
| style match | 100% | 20% | 17% | 17% | 72% | 72% |
| same clips as expert | 97% | 57% | 57% | 59% | 76% | 80% |
| gen tok/s (server CPU, 4 threads) |  | 23.9 | 13.8 | 13.8 | 26.6 | 26.6 |
| output tokens |  | 398 | 515 | 515 | 435 | 435 |

Director score = 25% valid plan + 25% asks obeyed + 15% hook + 10% moment quality + 10% length + 15% expert agreement.
Moment quality is the mean highlight score of the chosen footage relative to the expert's choice (100% = as good as the expert).

## Reading the numbers

- **Fine-tuning works even on a tiny CPU budget.** 100 LoRA steps (52 min on a 4-core server CPU, 1,495 short examples) took Qwen3.5-0.8B from 54 to 88.5/100, and to 94/100 with the hard guards. The untuned 2B model with a long rule-filled prompt scores only 50 to 56: it can write the JSON but does not pick hooks or follow the craft rules.
- **Weakest spots of the CPU checkpoint:** stated lengths combined with platform caps, and style choice (72% match). The guards fix literal asks; the rest needs a full training run (all 4,000+ examples, 2 epochs, ideally the 2B model).
- **Speed:** about 27 tokens/s generation and 390 tokens/s prompt processing on 4 server CPU threads for the 0.8B Q4_K_M; a decision is about 435 tokens. Phone speed will differ; measure on device.
- Untuned 2B produced an incomplete JSON in 2 of 12 cases (it ran past the 900-token limit); the fine-tuned model was valid in 50 of 50.
- Small baseline samples (12 to 15 examples, CPU time) - treat those columns as indicative.

## Example (fine-tuned 0.8B, test set)

Request: `isko short bana do, funny parts rakhna, upbeat gaana lagao, beech ke pause hata do`

```json
{"understanding":"30 s vertical short from a tutorial, informative style, funny moments, upbeat music","style":"informative","output":{"aspect":"9:16","target_duration_ms":30000,"preset":"shorts_1080"},"intents":[{"id":"op_1","type":"select_highlights","params":{"hook":"c00","clips":["c00","c01","c02","c03","c04","c05","c06","c07","c08","c09","c10","c11","c12","c13","c14","c15","c16","c17","c18","c19","c20","c21","c24","c25","c26"]}},{"id":"op_2","type":"reframe","params":{"mode":"face_track"}},{"id":"op_3","type":"transitions","params":{"style":"crossfade","duration_ms":500}},{"id":"op_4","type":"filter","params":{"look":"warm","intensity":0.3}},{"id":"op_5","type":"background_music","params":{"mood":"upbeat","volume_db":-12,"duck_under_speech":false}}],"notes":"I open on the most exciting shot at 0:00 to hook viewers in the first seconds, then 19 more moments building to the strongest shot for about 30 s. Added upbeat music."}
```
