# ToonMaker AI Studio

AI-first Android video editor: pick a video, tell the AI director what you want, review the plan, and export a finished short. Free, open source and fully offline.

See [docs/BLUEPRINT.md](docs/BLUEPRINT.md) for the product blueprint and [docs/edit-plan.schema.json](docs/edit-plan.schema.json) for the Edit Plan data model.

## The Android app (`app/`)

Kotlin, Jetpack Compose (Material 3), Media3 Transformer / CompositionPlayer, Room. Min Android 10 (API 29), target API 36.

| Area | Where |
| --- | --- |
| Edit Plan model, manual edit ops, undo/redo | `core/plan/` |
| AI director contract (`DirectorModel`), candidate clips, plan compiler, rule-based director | `ai/director/` |
| On-device analysis: scenes, motion, faces, silences, highlights | `ai/analysis/` |
| Plan to Media3 composition (preview = export), overlays, timed effects, export | `engine/render/` |
| Generated music, sound effects, voice effects, mixing, recording, text-to-speech | `engine/audio/` |
| 38 screens, theme, components, navigation | `ui/` |

How it fits together: every edit, AI or manual, changes the Edit Plan JSON. `PlanRenderer` turns the plan into a Media3 `Composition`; the same composition plays in the editor (`CompositionPlayer`) and renders on export (`Transformer`), so the preview always matches the file.

The AI director: `RuleBasedDirector` (built in, offline) reads the prompt and the Analysis Index and writes a Director Decision; `PlanCompiler` (a port of `ai/director/director/compiler.py`) turns it into the Edit Plan. `LlmDirector` runs the fine-tuned director model from `ai/director/` on the phone and is tried first by `FallbackDirector` once the model is downloaded; any failure falls back to the rule-based director. `GoldenVectorsTest` and `DirectorPromptTest` check the Kotlin clip builder, compiler, prompt builder and guards against the Python reference's golden vectors.

### Build

Needs JDK 17+, the Android SDK (platform 36), NDK 28.2 and CMake 3.22 (Android Studio installs them on first build).

```
git submodule update --init         # whisper.cpp (captions) and llama.cpp (AI director)
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease      # minified, signed with the debug key for testing
./gradlew :app:testDebugUnitTest    # golden-vector tests
```

Or open the folder in Android Studio and press Run.

### Auto captions

English speech-to-text runs on the phone with [whisper.cpp](https://github.com/ggml-org/whisper.cpp) (MIT), built from the `third_party/whisper.cpp` submodule through `app/src/main/cpp`. The app downloads the `ggml-base.en-q5_1.bin` model (57 MB, checked by SHA-256) once from Hugging Face when the user taps Download in Captions → Auto or Settings → AI Models.

### AI director model

The director is Qwen3.5-0.8B (Apache-2.0, Q4_K_M GGUF from Hugging Face, pinned revision) plus the ToonMaker director LoRA trained in `ai/director/` (21 MB, in this repo). Settings → AI Models (or the card on the AI chat screen) downloads both once, about 530 MB, checked by SHA-256. It runs through [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT, `third_party/llama.cpp` submodule), built by the `llm/` module with CPU variants picked at run time for the phone's processor. It follows `ai/director/INTERFACE.md`: prompt (`DirectorPrompt`), grammar-constrained greedy decoding, schema check (`SchemaValidator`), guards (`Guards`), then `PlanCompiler`. 64-bit phones only; 32-bit phones use the rule-based director.

To run the real model in a JVM test on the build machine: build `llm/src/main/cpp/llama_jni.cpp` for the host, then `TM_LLM_LIB=<dir with libtoonmaker_llm.so> TM_LLM_MODELS=<dir with the two GGUFs> ./gradlew :app:testDebugUnitTest --tests '*LlmDirectorHostTest*'`.

### Google sign-in and Drive backup

Projects back up to a private app-data folder in the user's own Google Drive (scope `drive.appdata`). Only project data by default, with an option to include video files. There is no server. Google sign-in needs a free one-time setup in [Google Cloud Console](https://console.cloud.google.com/):

1. Create a project, then enable the **Google Drive API**.
2. Under **OAuth consent screen**, choose External, fill in the app name, and add your Google account as a test user.
3. Under **Credentials**, create an **OAuth client ID** of type **Android**, with package `com.toonmaker.studio` and the SHA-1 of the key that signs the APK (`keytool -list -v -keystore <keystore>`).

No client ID goes in the code: Google Play services matches the package name and signing key.

### Not in this version yet

- Telugu and Hindi UI strings (captions and text-to-speech already support them).
