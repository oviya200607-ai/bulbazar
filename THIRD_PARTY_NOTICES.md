# Third-party offline language components

- **Brotli** — MIT License, official native encoder/decoder used by the STCTS
  content path. Submodule revision 4508218e7fef90fa4273286f7a415065946f2c43;
  license retained at third_party/brotli/LICENSE. https://github.com/google/brotli
- **STCTS research** — studied from the user-supplied archive. No Python source
  or model weights copied. Sparse prosody algorithms independently adapted,
  with corrected signed packing; this is not official/full STCTS.
- **JFK recorded benchmark fixture** — the existing whisper.cpp samples/jfk.wav
  is reused unchanged in Android test assets only; no new model dependency.

iTantra uses the following open-source components for its fully offline ASR baseline:

- **Java Native Access 5.18.1** — Apache License 2.0 / LGPL 2.1 dual license — https://github.com/java-native-access/jna
- **sherpa-onnx 1.13.6** — Apache License 2.0 — https://github.com/k2-fsa/sherpa-onnx
- **Whisper Small multilingual model (INT8 ONNX export)** — Whisper model/code under the MIT License; ONNX export distributed by sherpa-onnx — https://github.com/openai/whisper
- **whisper.cpp** — MIT License; native CPU inference for the English premium pack — https://github.com/ggml-org/whisper.cpp
- **Whisper Large-v3-Turbo Q5_0 model** — MIT License; quantized GGML model distributed by whisper.cpp — https://huggingface.co/ggerganov/whisper.cpp
- **AI4Bharat IndicConformer 600M multilingual model** — MIT License; premium Hindi, Kannada, Malayalam, Tamil and Telugu ASR — https://huggingface.co/ai4bharat/indic-conformer-600m-multilingual
- **IndicConformer INT8 ONNX export by yashwork-byte** — MIT License; quantized encoder and CTC head derived from AI4Bharat — https://huggingface.co/yashwork-byte/indic-conformer-600m-int8-onnx
- **Vernacula IndicConformer ONNX frontend by Christopher Thompson** — MIT License; `nemo128.onnx` audio preprocessor — https://huggingface.co/christopherthompson81/indicconformer-600m-onnx
- **sherpa-onnx Zipformer Chinese/English 3M keyword spotter (2025-12-20, chunk-16 graph)** — Apache License 2.0; offline “Hey iTantra” wake phrase — https://github.com/k2-fsa/sherpa-onnx
- **eSpeak NG 1.52.0 synthesizer and language data** — GNU General Public License v3.0 or later — https://github.com/espeak-ng/espeak-ng/tree/1.52.0
- **eSpeak NG Android JNI binding interface** — Apache License 2.0 — https://github.com/espeak-ng/espeak-ng/tree/1.52.0/android
- **AI4Bharat IndicTrans2 distilled 200M translation models** — MIT License — https://github.com/AI4Bharat/IndicTrans2
- **IndicTrans2 dynamic INT8 ONNX exports by Hari31416** — MIT License, derived from AI4Bharat IndicTrans2 — https://github.com/Hari31416/indictrans2-onnx-export
- **Indic NLP Library Unicode script transliteration rules** — MIT License — https://github.com/anoopkunchukuttan/indic_nlp_library
- **Piper English Lessac medium and Hindi Priyamvada medium voices** — MIT License; converted for sherpa-onnx by k2-fsa maintainer csukuangfj — https://huggingface.co/rhasspy/piper-voices
- **AI4Bharat VITS Rasa 13 Indic speech model** — Creative Commons Attribution 4.0; used for Kannada, Malayalam, Tamil and Telugu — https://huggingface.co/ai4bharat/vits_rasa_13
- **Sherpa-compatible VITS Rasa 13 ONNX export by MatiasLin** — model remains CC BY 4.0; export tooling is MIT — https://huggingface.co/MatiasLin/sherpa-onnx-vits-rasa-13

The original model README files are retained inside each bundled model asset directory. The complete GPL text is shipped as `LICENSE`, and the exact corresponding eSpeak NG source is available at the tagged source URL above.
