# Director ↔ app interface

How the Android app calls the AI director. The Kotlin side lives in `com.toonmaker.studio.ai`.

```kotlin
interface DirectorModel {
    suspend fun direct(request: DirectorRequest): DirectorDecision
}
data class DirectorRequest(val prompt: String, val analysis: AnalysisIndex, val currentPlan: DirectorDecision? = null)
object PlanCompiler { fun compile(decision: DirectorDecision, analysis: AnalysisIndex): EditPlan }
```

## Flow

1. **Analyse** (once per import) → `AnalysisIndex` JSON, schema `schemas/analysis-index.schema.json`.
2. **Candidate clips**: `build_clips(analysis)` (`director/clips.py`) cuts the video into at most 30 clips `c00..c29`, snapped to sentences and scene cuts. The model never writes timestamps; it picks clip ids.
3. **Prompt**: `chatml_prompt(build_messages(prompt, analysis, currentPlan))` (`director/prompt.py`). The system prompt for the fine-tuned model is `prompts/system_tuned.txt`.
4. **Generate** with llama.cpp:
   - model: `director-Q4_K_M.gguf`
   - grammar: `grammar/director-decision.gbnf` (output always parses). Better: build it per request from `schema_for_request(prompt, analysis)` (`director/limits.py`) with llama.cpp's `json_schema_to_grammar`, which caps how many clips / emoji / sound effects the model may list for the requested length. Fewer tokens = faster on phones. Golden files carry the expected `limits`.
   - temperature 0 (greedy), `n_predict` 900, stop on `<|im_end|>`, context 4096
   - keep the KV cache of the system prompt between requests
5. **Guards**: `apply_guards(decision, prompt, analysis)` (`director/guards.py`) enforces literal asks the model may miss (stated length, platform format, "no music", "no emoji", "no captions", caption language). Port it too.
6. **Validate** against `schemas/director-decision.schema.json`. On failure, fall back to the rule-based planner.
7. **Compile**: `compile_plan(decision, analysis)` (`director/compiler.py`) → Edit Plan (`docs/edit-plan.schema.json`). It drops unknown clip ids, trims the cut to the target length, removes silences, times captions, and places stickers, sound effects, music, voice clean-up, filter, reframe and transitions.
8. **Chat revisions**: send the new message with `currentPlan` = the last decision. The model returns a full new decision; diff it for per-change undo.

## Director Decision (model output)

```json
{"understanding": "30 s Reel from a vlog, funny style",
 "style": "funny",
 "output": {"aspect": "9:16", "target_duration_ms": 30000, "preset": "reels_1080"},
 "intents": [
   {"id": "op_1", "type": "select_highlights", "params": {"hook": "c17", "clips": ["c17", "c02", "c05", "c09"]}},
   {"id": "op_2", "type": "trim_silence", "params": {"min_silence_ms": 300, "padding_ms": 100}},
   {"id": "op_3", "type": "reframe", "params": {"mode": "face_track"}},
   {"id": "op_4", "type": "smart_zoom", "params": {"clips": ["c05", "c17"], "scale": 1.2, "anchor": "face"}},
   {"id": "op_5", "type": "auto_captions", "params": {"style": "bold_pop", "position": "center", "language": "en", "max_words": 3, "highlight_keywords": true}},
   {"id": "op_6", "type": "add_emoji", "params": {"items": [{"clip": "c17", "emoji": "😂"}]}},
   {"id": "op_7", "type": "background_music", "params": {"mood": "funny", "volume_db": -20, "duck_under_speech": true}}
 ],
 "notes": "I open on the big laugh at 1:01 to hook viewers ..."}
```

Intent types and params (full rules in the schema):

| type | params |
|---|---|
| select_highlights | `hook` clip id, `clips` clip ids in output order (hook first) |
| trim_silence | `min_silence_ms` 150-3000, `padding_ms` 0-500 |
| reframe | `mode` face_track / center / motion_track |
| speed | `clips`, `factor` 0.25-4 (0.5 = slow motion, 2 = fast) |
| smart_zoom | `clips`, `scale` 1.05-1.5, `anchor` face / center / object |
| transitions | `style` cut / crossfade / dip_to_black / whip / zoom / glitch / slide, `duration_ms` |
| filter | `look` natural / warm / cool / vibrant / cinematic / vintage / black_white / moody / bright_clean / pastel, `intensity` 0-1 |
| auto_captions | `style` bold_pop / clean_minimal / karaoke / subtitle / typewriter, `position`, `language` (ISO 639-1), `max_words`, `highlight_keywords` |
| add_emoji | `items[]` of `{clip, emoji}` (20 allowed emoji) |
| add_sound_effect | `items[]` of `{clip, sfx}` (whoosh, pop, ding, boom, ...) |
| background_music | `mood`, `volume_db` -30..-6, `duck_under_speech` |
| voice_enhance | `denoise` 0-1, `loudness_lufs` -24..-9 |

## Edit Plan style strings written by the compiler

| track | encoding |
|---|---|
| caption | `style`: `bold_pop\|center\|en\|kw` (style, position, language, kw/plain) |
| sticker | `asset_id`: `emoji:😂`, `style`: `pop_in` |
| sfx | `asset_id`: `sfx:whoosh` |
| music | `asset_id`: `music:<mood>`, `style`: `volume_db=-20;duck=1;fade_out_ms=1500` |
| voice | `style`: `denoise=0.45;loudness_lufs=-14` |
| effect | `filter:warm;intensity=0.4`, `reframe:face_track;aspect=9:16`, `transition:crossfade` |
| video | `effects[]` zoom (`from`=`to`=scale, anchor) and speed |

## Golden vectors

`golden/*.json` hold, per case: `analysis`, `user_prompt`, `current_plan`, expected `clips`, exact `prompt_text`, a `decision` and the expected `edit_plan`. The Kotlin ports of `build_clips`, `format_request`/`chatml_prompt` and `compile_plan` must reproduce them. `tests/test_director.py` checks the Python reference against them.
