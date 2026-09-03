# Third-party offline language components

iTantra uses the following open-source components for its fully offline ASR baseline:

- **Vosk API / Vosk Android 0.3.75** — Apache License 2.0 — https://github.com/alphacep/vosk-api
- **Vosk small Hindi model 0.22** — Apache License 2.0 — https://alphacephei.com/vosk/models
- **Vosk small Indian-English model 0.4** — Apache License 2.0 — https://alphacephei.com/vosk/models
- **Java Native Access 5.18.1** — Apache License 2.0 / LGPL 2.1 dual license — https://github.com/java-native-access/jna
- **sherpa-onnx 1.13.6** — Apache License 2.0 — https://github.com/k2-fsa/sherpa-onnx
- **Whisper Tiny multilingual model (int8 ONNX export)** — Whisper model/code under the MIT License; ONNX export distributed by sherpa-onnx — https://github.com/openai/whisper
- **eSpeak NG 1.52.0 synthesizer and language data** — GNU General Public License v3.0 or later — https://github.com/espeak-ng/espeak-ng/tree/1.52.0
- **eSpeak NG Android JNI binding interface** — Apache License 2.0 — https://github.com/espeak-ng/espeak-ng/tree/1.52.0/android
- **AI4Bharat IndicTrans2 distilled 200M translation models** — MIT License — https://github.com/AI4Bharat/IndicTrans2
- **IndicTrans2 dynamic INT8 ONNX exports by Hari31416** — MIT License, derived from AI4Bharat IndicTrans2 — https://github.com/Hari31416/indictrans2-onnx-export
- **Indic NLP Library Unicode script transliteration rules** — MIT License — https://github.com/anoopkunchukuttan/indic_nlp_library
- **Piper English Lessac medium and Hindi Priyamvada medium voices** — MIT License; converted for sherpa-onnx by k2-fsa maintainer csukuangfj — https://huggingface.co/rhasspy/piper-voices
- **AI4Bharat VITS Rasa 13 Indic speech model** — Creative Commons Attribution 4.0; used for Kannada, Malayalam, Tamil and Telugu — https://huggingface.co/ai4bharat/vits_rasa_13
- **Sherpa-compatible VITS Rasa 13 ONNX export by MatiasLin** — model remains CC BY 4.0; export tooling is MIT — https://huggingface.co/MatiasLin/sherpa-onnx-vits-rasa-13

The original model README files are retained inside each bundled model asset directory. The complete GPL text is shipped as `LICENSE`, and the exact corresponding eSpeak NG source is available at the tagged source URL above.
