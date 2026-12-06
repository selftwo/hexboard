# Hexboard

An open-source Android keyboard (IME) combining a Gboard-caliber Material You typing experience with Hex's local voice dictation, on-device speech models, and local neural cleanup.

100% open-source (MIT) and 100% on-device — zero Google Play Services, zero telemetry, zero proprietary keyboard code.

## Features

### Typing & Material You UX
- **Material You Dynamic Theme (default on Android 12+):** Dynamically tints keys, modifier pills, action Enter key, suggestion strip, waveform well, and Settings from your system wallpaper palette in light and dark mode (plus selectable Automatic, Black, White, Navy, Forest, Ember, and Burgundy themes).
- **Gboard-measured key geometry:** Responsive key sizing across phone/tablet widths, optional dedicated number row, and symbols on letter keys.
- **HXTM v3 memory-mapped spatial typing & swipe decoder:**
  - Bundled language models for English, Spanish, German, Norwegian Bokmål, French, Italian, and Portuguese (plus Polish/Dutch/Russian layouts).
  - Swipe/glide typing with live trail, next-reading chips, and whole-word delete-undo.
  - **Spacebar cursor drag** (horizontal slide across the spacebar to move the cursor by grapheme cluster, or hold-to-trackpad mode).
  - **Delete slide** (swipe left from Delete to select and delete whole words).
  - Emoji panel + emoji search + emoji strip suggestions, clipboard history, inline autofill, smart quotes, key pop-ups, and tactile haptics.

### Local Voice Input & Local Neural Cleanup
- **Hex-style Voice UX:** Hold the Hex/Mic key at the trailing end of the suggestion strip for push-to-talk, tap for hands-free dictation (`✓` finish, `✕` cancel), or slide to open the quick voice menu; live dot waveform (`DotScopeView`), `FLAG_KEEP_SCREEN_ON` during dictation, optional Voice-only bar, dictation sounds, and Quick Settings tile.
- **On-device Speech-to-Text:**
  - **Bundled offline starter:** `whisper-tiny-q5_1.bin` (`whisper.cpp`, multilingual, works offline from first launch).
  - **Optional high-accuracy download:** `ggml-small-q5_1.bin` (190 MB, multilingual).
  - **Optional fast English engine:** NVIDIA `parakeet-tdt_ctc-110m-Q8_0.gguf` (135 MB, via `transcribe.cpp`).
- **Two-tier Local Cleanup Pipeline (enabled by default):**
  - **Deterministic rule cleanup (`SpokenCleanup`, `SpokenNumbers`, `SpokenPunctuation`, `SpokenLists`, `SpokenText`, `VocabularySpelling`, `DictationFixes`):** Zero-download filler/stutter removal, self-correction resolution, spoken punctuation/lists, custom vocabulary, and on-device learning from your manual edits.
  - **Local Neural Cleanup (`HexCleanupTagger-3-onnx`, 27 MB):** Optional downloadable INT8 ONNX 5-head tagger + CRF + inverse text normalization (numbers, currencies, units, emails, URLs, camelCase code, clock times) + negation/protected-term safety vetoes running locally via ONNX Runtime (`onnxruntime-android`), failing open to rule cleanup when not downloaded.

## Build & Install

### Prerequisites
- JDK 21 (`java-21-openjdk-amd64`)
- Android SDK Platform 36 (`platforms;android-36`), NDK `27.2.12479018`, CMake `3.22.1`
- `local.properties` with `sdk.dir=/path/to/Android/Sdk`

### Build & Run Tests
```bash
# Run JVM unit tests (includes typing, speech pipeline, and ONNX cleanup tests)
./gradlew testDebugUnitTest

# Build debug APK (arm64-v8a + x86_64)
./gradlew assembleDebug
```

Debug APK output:
`app/build/outputs/apk/debug/app-debug.apk`

### Install & Enable on Device or Emulator
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell ime enable dev.selftwo.hexboard/.keyboard.HexKeyboard
adb shell ime set dev.selftwo.hexboard/.keyboard.HexKeyboard
```

## Models & Checksums

| Component | Model | Size | License | Source / Verification |
|---|---|---|---|---|
| Bundled ASR | `ggml-tiny-q5_1.bin` | ~32 MB | MIT | Downloaded at build time, SHA-256 verified |
| Standard ASR (optional) | `ggml-small-q5_1.bin` | 190 MB | MIT | `ggerganov/whisper.cpp`, SHA-256 `ae85e4a9...` |
| Fast English ASR (optional) | `parakeet-tdt_ctc-110m-Q8_0.gguf` | 135 MB | CC BY 4.0 | NVIDIA / `transcribe.cpp`, SHA-256 `7dd44c74...` |
| Neural Cleanup (optional) | `HexCleanupTagger-3-onnx` | 27 MB | MIT | `anomalyco/hex` `model-cleanup-tagger-3`, SHA-256 `e8e468e3...` |
| Typing Models | `*.hextm`, `*.valid`, `*.capitals` | Bundled | CC BY 3.0 / SCOWL / CC BY 4.0 | Verified at build time via `SHA256SUMS` |

## Upstream Attribution & License

Derived from [Hex for Android](https://github.com/anomalyco/hex) (MIT License, Copyright (c) 2026 Christopher Langton) with Material You dynamic theming and ONNX `HexCleanupTagger-3-onnx` local neural cleanup integration. See [LICENSE](LICENSE) and `app/src/main/assets/licenses/credits.txt` for full third-party notices.
