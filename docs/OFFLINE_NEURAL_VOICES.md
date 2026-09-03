# Six-language offline neural voices

iTantra uses three local ONNX model files for six listening languages:

- English: Piper Lessac medium
- Hindi: Piper Priyamvada medium
- Kannada, Malayalam, Tamil and Telugu: one shared AI4Bharat VITS Rasa 13 model with language-specific speaker IDs

The Android app contains no model-download client and calls no speech API. Initial deployment copies the verified model files from a PC over USB; after that, synthesis runs entirely on the phone through sherpa-onnx. The small bundled eSpeak NG engine remains available as an emergency fallback if a neural pack is absent or damaged.

## Install on a connected phone

Build and install iTantra first, then run:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-offline-neural-voices.ps1
```

The first invocation downloads pinned open-source model revisions into the git-ignored `.voice-model-packs` cache and verifies their SHA-256 hashes. Reinstall on another connected phone without any network access by reusing that cache:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-offline-neural-voices.ps1 -CacheOnly
```

Pass `-DeviceSerial SERIAL` if more than one adb device is connected. The script writes to Android's app-specific files directory, so `adb install -r` preserves the voice packs. Uninstalling the app removes them.

## Storage layout

```text
speech-model-packs/
  en/tts/                 Piper English model and manifest
  hi/tts/                 Piper Hindi model and manifest
  kn|ml|ta|te/tts/        Small language-specific manifests
  shared/vits-rasa-13/    One model and token set shared by four languages
```

The pinned model revisions, checksums, licenses and speaker IDs are recorded in the installer and in `THIRD_PARTY_NOTICES.md`.
