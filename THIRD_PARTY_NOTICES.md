# Third-party speech components

iTantra uses the following open-source components for its fully offline ASR baseline:

- **Vosk API / Vosk Android 0.3.75** — Apache License 2.0 — https://github.com/alphacep/vosk-api
- **Vosk small Hindi model 0.22** — Apache License 2.0 — https://alphacephei.com/vosk/models
- **Vosk small Indian-English model 0.4** — Apache License 2.0 — https://alphacephei.com/vosk/models
- **Java Native Access 5.18.1** — Apache License 2.0 / LGPL 2.1 dual license — https://github.com/java-native-access/jna
- **sherpa-onnx 1.13.6** — Apache License 2.0 — https://github.com/k2-fsa/sherpa-onnx
- **Whisper Tiny multilingual model (int8 ONNX export)** — Whisper model/code under the MIT License; ONNX export distributed by sherpa-onnx — https://github.com/openai/whisper
- **eSpeak NG 1.52.0 synthesizer and language data** — GNU General Public License v3.0 or later — https://github.com/espeak-ng/espeak-ng/tree/1.52.0
- **eSpeak NG Android JNI binding interface** — Apache License 2.0 — https://github.com/espeak-ng/espeak-ng/tree/1.52.0/android

The original model README files are retained inside each bundled model asset directory. The complete GPL text is shipped as `LICENSE`, and the exact corresponding eSpeak NG source is available at the tagged source URL above.
