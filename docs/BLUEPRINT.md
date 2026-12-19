# ToonMaker AI Studio – AI video editor blueprint

Android-first, offline-first editor: the user uploads a video, describes the edit in plain language, and the app produces a finished short.
The AI never edits pixels. It writes a versioned **Edit Plan** (JSON), and a conventional editing engine renders it.

Core loop: **Describe → Understand → Edit → Export**.

Editing modes: **Automatic** (apply plan directly), **Guided** (review plan on screen 9 first), **Manual** (timeline only).

## Screens (38)

Screens 1–30 follow the complete UI mockup; 31–38 are added for a real release.

| # | Screen | Flow | Phase |
| --- | --- | --- | --- |
| 1 | Splash | Start | 1 |
| 2–4 | Onboarding (Edit with AI, Creative assets, Save time) | Start | 1 |
| 5 | Login / sign up / offline | Start | 1 (offline), 9 |
| 6 | Home dashboard | Start | 1 |
| 7 | Project type (AI Auto Edit, Manual, Template, AI Short) | Create | 1, 4 |
| 8 | Import video | Create | 1 |
| 9 | Trim and cut | Create | 1 |
| 10 | Aspect ratio | Create | 1 |
| 11 | AI prompt (chat) | AI edit | 4 |
| 12 | AI analysing | AI edit | 4, 5 |
| 13 | AI editing plan | AI edit | 4 |
| 14 | AI preview (before/after) | AI edit | 4 |
| 15 | Main editor (timeline) | Editor | 1 |
| 16 | Edit tools (trim, split, merge, crop, rotate, speed, reverse, freeze...) | Editor | 1 |
| 17 | Zoom and motion | Editor | 3 |
| 18 | Captions / subtitles | Editor | 2 |
| 19 | Text and title | Editor | 2 |
| 20 | Emojis and stickers | Editor | 2 |
| 21 | Effects library | Library | 3 |
| 22 | Filters and LUTs | Library | 3 |
| 23 | Transitions | Library | 3 |
| 24 | Sound effects | Library | 2 |
| 25 | Background music | Library | 2 |
| 26 | Voice tools (record, TTS, voice effects) | Library | 2, 8 |
| 27 | AI tools (remove background/object, enhance, denoise, reframe) | Advanced | 7–8 |
| 28 | Templates | Advanced | 6 |
| 29 | Export settings | Finish | 1 |
| 30 | Export complete / share | Finish | 1 |
| 31 | Projects list | Added | 1 |
| 32 | AI change review (keep / undo one chat edit) | Added | 4 |
| 33 | Export progress (background + notification) | Added | 1 |
| 34 | Settings | Added | 1 |
| 35 | AI models (download / delete) | Added | 4 |
| 36 | Asset packs | Added | 2 |
| 37 | Profile | Added | 9 |
| 38 | Help and tips | Added | 2 |

## Design system

Dark canvas, one vivid violet brand colour; colour is spent on actions and creative content.

| Token | Value | Use |
| --- | --- | --- |
| bg | #0E0B1A | Screen background |
| surface | #1A1530 | Cards, sheets, tracks |
| surface-raised | #251E42 | Selected cards, chips, inputs |
| primary | #7C3AED | Buttons, selected tabs, sliders |
| primary-gradient | #7C3AED → #C026D3 | Hero cards, main CTA, splash |
| accent | #F472B6 | Badges, trending tags |
| ai | #22D3EE | Marks anything the AI made or suggests |
| success | #22C55E | Ticks, export complete |
| warning / error | #F59E0B / #EF4444 | Storage, failures |
| premium | #FACC15 | Crown icon only |
| text / text-muted | #FFFFFF / #A8A3C1 | Text |

- Timeline track colours: video violet, captions/text blue, stickers pink, SFX orange, music green, voice cyan.
- Type: one open-licence family with Latin, Telugu and Devanagari (e.g. Noto Sans). 28/20/16/14/12 sp.
- Shape: 16 dp card radius, 12 dp tiles/chips, pill buttons; 8 dp grid, 16 dp margins.
- Motion: 150–250 ms; spring on primary button; shimmer placeholders; confetti on export complete; fades only when system animations are off.

## UX and speed rules

| Moment | Target (mid-range 6 GB phone) |
| --- | --- |
| Cold start to Home | < 2 s |
| Tap to visible response | < 100 ms |
| Screen transition | < 300 ms |
| Import grid first thumbnails | < 500 ms |
| Editor open to first preview frame | < 1 s |
| Timeline scrub | 60 fps on proxy |
| Rule-based chat command to preview | < 1 s |
| LLM chat command to plan | progress at once, < 15 s |

- One main action per screen, gradient button at the bottom.
- Three taps to a first AI edit (AI Edit card → pick video → send prompt); smart defaults 9:16, 30 s.
- Suggestion chips and example prompts instead of blank boxes.
- Undo always visible; each AI change undoable on its own (screen 32).
- AI-made timeline items carry the cyan sparkle and show why they were added.
- Analysis and export never block the UI.
- UI strings in English, Telugu and Hindi from day one.
- Proxy files, thumbnail/waveform cache, Baseline Profiles, models off the main thread.
- 48 dp touch targets, 4.5:1 contrast, system font scaling tested at 130%, labelled icons, one-handed reach.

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
