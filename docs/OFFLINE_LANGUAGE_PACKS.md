# Offline six-language voice and translation

iTantra's base APK supports these six offline voice languages:

- English
- Hindi
- Tamil
- Telugu
- Kannada
- Malayalam

Speech recognition is bundled in the APK: compact Vosk models provide low-latency English and Hindi input, and a multilingual Whisper Tiny INT8 model provides Tamil, Telugu, Kannada, and Malayalam input. Speech playback uses the bundled eSpeak engine, with optional neural voice packs when present.

## Translation model

The suitable phone-side translation model is AI4Bharat IndicTrans2 distilled 200M, exported to dynamic INT8 ONNX. iTantra uses two direction packs:

- `hari31416/indictrans2-en-indic-dist-200M-ONNX-int8`
- `hari31416/indictrans2-indic-en-dist-200M-ONNX-int8`

English-to-Indic and Indic-to-English translations use one pass. Translation between two Indic languages uses English as the local pivot. Only one direction model stays loaded at a time to control RAM use on phones such as the Samsung M31.

The two packs total roughly 600 MB, so they are not committed to GitHub or duplicated inside the already large base APK. Once installed, they never require internet and remain in the app-specific external-files directory.

## Install on a connected test phone

Install the current iTantra APK first, enable USB debugging, and connect one phone. From the repository root run:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-indictrans2-six-language-packs.ps1
```

For a specific connected phone:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-indictrans2-six-language-packs.ps1 -Serial DEVICE_SERIAL
```

The script caches downloads in `.model-packs`, pushes both packs to the app's expected directory, and stops the app so the next launch sees a consistent pack. The emergency semantic templates and compact phrase translation remain available even when these optional neural packs are absent.

## Complete mentor-demo APK

When `.model-packs` and `.voice-model-packs` have both been populated, build the single-file demo edition with:

```powershell
.\gradlew.bat :app:packageNamedComplete
```

The result is written to `artifacts/iTantra-v0.24.16-complete-offline-demo.apk`. The complete build embeds the translation and neural voice files in the APK. On its first launch it copies them into Android's app-specific files directory, verifies every SHA-256 digest, and atomically activates each file. Keep the app open while the preparation screen is visible.

The complete APK is approximately 1.16 GB and needs about 2 GB of free device storage because Android retains the installed APK as well as the extracted ONNX files. It does not keep additional models in RAM: inference still loads only the required translation direction and voice engine.
