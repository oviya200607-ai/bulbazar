# STCTS integration analysis

Source inspected: user-supplied STCTS-main.zip, not executed or imported.

- Sender: faster-whisper (default small), 16 kHz microphone, text plus separately
  queued prosody and speaker packets. Its comment equating 50 × 1024 samples
  with one second is inconsistent with 16 kHz (3.2 seconds).
- Text: Brotli/LZ4; default preprocessing changes whitespace and English words.
  We must not copy those lossy substitutions.
- Prosody: sparse pitch/energy keyframes, delta quantization (6-bit pitch by
  default), interpolation and state between chunks. Receiver pipeline still has
  TODOs for reconstructing prosody and initializes TTS as disabled/None.
- Timbre: SpeechBrain ECAPA 192-dimensional embeddings, float16 (384 raw bytes)
  or float32, optional zlib/Brotli, four-byte profile references after first use.
  This is speaker identity, unlike our ordinary node/session identity.
- XTTS adapter: PyTorch/Coqui, hard-coded English synthesis, requires reference
  WAV; ECAPA embedding is explicitly not consumed directly. Not a working
  multilingual Android inference module.
- Packets: five-byte !BHH header, 16-bit sequence, 13-bit wrapping timestamp;
  WebRTC/aiortc, signaling/server and Python audio assumptions elsewhere.
- Dependencies include CTranslate2, PyTorch, Coqui, SpeechBrain, Parselmouth,
  NumPy/SciPy, Brotli/LZ4, PortAudio and Python WebRTC. Not Android drop-ins.
- Archive contains no .pt/.pth/.onnx/.bin/.tflite weights, so actual downloaded
  model sizes cannot be measured from it. No weights downloaded for this change.
- LICENSE text claims AGPL-3.0 plus noncommercial and disclosure terms.
  No STCTS code or weights copied. Model licensing would need separate review.

Existing apps: civilian C:/26174; rescue Z:/RESCUE APP/iTantraRescue.
OfflineSpeechRecognizer uses existing Android Whisper/IndicConformer;
OfflineSpeechPlayer uses bundled local voices. MessageCodec, NodeCrypto,
CompactWire and the Wi-Fi Direct socket writers generate the transmitted bytes.
Rescue uses CivilianWireCodec, compatible NodeCrypto and CivilianWifiDirectHost.
No working Opus fallback was found in the inspected app/relay source.

## Updated implementation scope: speech reconstruction, not text-only

The user superseded the text-only direction. Civilian 0.26.0 now has an English
experimental path with the actual STCTS family of content/prosody mechanisms:

- Official native Brotli quality 5 content encoder/decoder (MIT, source revision
  4508218e7fef90fa4273286f7a415065946f2c43), or explicit raw-text mode if smaller.
- Independently implemented 1 Hz pitch/energy keyframes; Android autocorrelation
  replaces Praat. Per-utterance normalization/reset replaces long calibration.
- Six-bit pitch and five-bit energy signed dead-zone delta coding. The archive
  incorrectly clips negative values in its less-than-eight-bit packer; our
  two's-complement representation preserves negative deltas. Predictor feedback
  limits accumulated quantization error. This is not wire-compatible with STCTS.
- Decoder reconstructs trajectories and interpolates them over word positions.
  eSpeak SSML controls actually consume pitch/energy/rate. Alignment is approximate,
  not phoneme-aligned neural prosody transfer. Naturalness is experimental.
- Local voice profile 1 selects the bundled English voice. No ECAPA/XTTS speaker
  identity clone is claimed: those models were not integrated.
- Dedicated binary speech payload: 12-byte content/prosody/metadata header,
  Brotli linguistic content, signed prosody bitstream and lossless metadata.
  This is constructed BEFORE the existing authenticated encryption, transported
  on the negotiated session path, then decoded before local synthesis.
- Microphone final transcripts carry their measured PCM-derived prosody.
  Ten-language model replacement remains pluggable through the existing ASR/TTS
  boundaries; only English-to-English negotiated private speech selects v1.
- Rescue 1.2.2 supports session/binary text but does not advertise this new speech
  reconstruction capability. It safely retains text fallback.

No STCTS Python source or weights copied; no full-STCTS or published-bitrate claim.
735 bytes was the prior single private application frame, NOT a session total.
