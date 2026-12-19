# ToonMaker AI Studio – AI video editor blueprint

Android-first, offline-first editor: the user uploads a video, describes the edit in plain language, and the app produces a finished short.
The AI never edits pixels. It writes a versioned **Edit Plan** (JSON), and a conventional editing engine renders it.

Core loop: **Describe → Understand → Edit → Export**.

Editing modes: **Automatic** (apply plan directly), **Guided** (review plan on screen 9 first), **Manual** (timeline only).

## Architecture

```
            App screens (Jetpack Compose)
  Import 5–6   AI chat 7–9   Timeline 10–14   Preview/Export 15–16
      |            |              |                  ^
      v            v              v                  |
  Analysis --> AI planner --> EDIT PLAN -------> Render engine
   engine     rules+llama.cpp  intents+timeline   Media3 composition
      ^            ^           undo, locks           ^
      |            |              ^                  |
      +-- Model manager --+       +-- Asset & audio engines --+
```

Only the Edit Plan is shared. Chat edits and manual edits both write to it; the renderer reads only it, so preview always matches export.

## Edit Plan

Two layers:

- **intents**: high-level ops written by the LLM (`select_highlights`, `smart_zoom`, `auto_captions`, `add_emoji`, `background_music`, ...).
- **tracks**: concrete timeline items compiled deterministically from intents (source-ms timestamps, keyframes, asset ids).

Rules:

- Every timeline item records `from_op`; revising an intent recompiles only its items.
- Manual edits add the item id to `locks`; the AI may not overwrite locked items.
- Revisions are small patches validated against [`edit-plan.schema.json`](edit-plan.schema.json), stored as a patch log (undo/redo, crash recovery).
- The source video is never modified. Times are in source milliseconds.

## AI pipeline

1. **Analyse** (once per import, cached as an Analysis Index): low-res proxy decode, scene cuts, MediaPipe face tracks, whisper.cpp transcript with word timestamps, audio events (speech/silence/laughter/applause/music), motion energy, per-second highlight score.
2. **Plan**: fast rule matcher for common commands, then llama.cpp (1–3B, 4-bit) with grammar-constrained JSON output; input = user text + current plan + Analysis Index summary.
3. **Compile and match assets**: tag search then embedding search over asset descriptions; density cap and confidence threshold; each pick stores `confidence` and `reason`.

Only one large model is loaded at a time.

## Tech stack

| Layer | Choice |
| --- | --- |
| UI | Kotlin, Jetpack Compose, Material 3 |
| Preview | Media3 ExoPlayer / CompositionPlayer |
| Render & export | Media3 Transformer + MediaCodec (H.264, H.265 where supported) |
| Effects | OpenGL ES via Media3 GlEffect; TextOverlay / BitmapOverlay for captions & stickers |
| LLM | llama.cpp (JNI) |
| Speech | whisper.cpp (JNI) |
| Faces | MediaPipe Face Detector |
| Audio events | TFLite audio classifier (YAMNet-class) |
| Storage | Room |
| Background work | WorkManager + foreground service |
| Import | Photo Picker / Storage Access Framework |

FFmpegKit was retired in 2025, so FFmpeg is optional (built from source) and only for formats Media3 cannot read.

## Modules

```
app/            Compose screens, navigation, DI
core/plan/      Edit Plan schema, patches, compiler, undo history
core/timeline/  Timeline model, Plan -> Media3 Composition mapping
engine/render/  Preview + export, presets, effects, overlays
engine/audio/   Music, SFX, ducking, voice cleanup
ai/analysis/    Proxy decode, scenes, faces, audio events, highlight score
ai/speech/      whisper.cpp JNI, caption generation
ai/planner/     Prompt rules, llama.cpp JNI, grammar, patch validation
ai/models/      Model download, checksum, load/unload
assets/         Catalogue, packs, search, licences
data/           Room database, repositories
```

## Roadmap

| Phase | Scope | Priority |
| --- | --- | --- |
| 1 Core editor | Import, preview, trim/split, multi-track timeline, undo/redo, export presets | Critical |
| 2 Captions, audio, stickers | Whisper captions + styles, music & SFX, emoji/sticker library v1 with licences | Critical |
| 3 Effects and zoom | Zoom/pan keyframes, transitions, filters & LUTs, speed | Critical |
| 4 AI prompt to plan | Rules + llama.cpp planner, plan review, chat revisions as patches | Critical |
| **MVP gate** | Raw video → captioned 9:16 short by chat, fully offline, on a 6 GB phone | |
| 5 Video analysis | Scenes, faces, audio events, highlight scoring | High |
| 6 Auto timeline & asset matching | Highlights to target length, semantic asset search, density caps | High |
| 7 Face tracking & reframing | Face-aware zoom, auto 9:16 reframe | High |
| 8 Advanced AI effects | Voice cleanup, object removal where supported, more languages | Later |
| 9 Cloud & sync (optional) | Sign-in, project sync, cloud models | Later |

## Open decisions

- Product name (ToonMaker vs VideoMaker AI Studio).
- Minimum Android version (proposed: Android 10 / API 29).
- MVP caption languages (English only, or + Telugu and Hindi).
- Sign-in in MVP (proposed: offline only).
