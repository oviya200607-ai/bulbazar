# SIH 26173: low-bitrate speech transport and STCTS review

## Decision

iTantra implements local speech recognition, lossless transmission of recognized
text, local translation, and local speech synthesis. This already follows the
speech/text/speech principle relevant to the supplied problem statement.
The new `itantra-binary-1` transport reduces metadata and framing costs; it does
not replace recognition or claim to recover words an ASR engine misrecognized.

We inspected the user-supplied `STCTS-main.zip` as source material. No STCTS
source code or weights were copied into either application. The Android wire
implementation was written independently. It is not an XTTS voice-cloning port
and must not be described as reproducing the STCTS paper's benchmark.

## Findings from the supplied archive

* `src/compression/text.py`: Brotli or LZ4 on UTF-8 text, with optional whitespace
  normalization and English substitutions. Those substitutions are not lossless.
  iTantra preserves the complete recognized text, including names, negations,
  numbers and Indian scripts.
* `src/network/packet.py`: five-byte packet header (the nearby four-byte comment
  disagrees with its actual `!BHH` struct). Timestamp is masked to 13 bits.
* `benchmarks/run_all.py`: bitrate calculation sums compressed text, prosody and
  timbre sizes divided by audio duration. It does not add packet headers,
  WebRTC/IP framing, acknowledgements, signaling, or retransmissions there.
* `src/pipeline/receiver.py`: the streaming prosody path contains a TODO.
* `src/tts/xtts.py`: requests English synthesis, requires reference audio for
  cloning, and explicitly documents that the ECAPA embedding is not used directly.
* `LICENSE`: claims AGPL-3.0 with additional noncommercial and source-disclosure
  terms. It must not be treated as an unrestricted drop-in dependency.

## Dependency mapping

| STCTS component | Supplied dependency | Android decision |
| --- | --- | --- |
| Speech recognition | faster-whisper/CTranslate2, optional Vosk | Retain existing Whisper/AI4Bharat Android engines and local model packs |
| Text compression | Brotli or LZ4 | Android/JVM raw DEFLATE plus lossless binary field encoding; choose smaller wire frame |
| Speech synthesis | Python Coqui XTTS-v2/PyTorch | Retain existing Android offline TTS; no unsupported Tamil XTTS promise |
| Speaker embedding | SpeechBrain ECAPA-TDNN, 192 dimensions | Not transmitted; no identity-cloning claim |
| Prosody | Parselmouth/Praat, NumPy/SciPy | Not part of this implementation; optional future measured enhancement |
| Transport | aiortc/WebRTC, signaling server | Existing offline Wi-Fi Direct TCP sessions with negotiated binary frames |
| Benchmark-only models | NISQA, PESQ, STOI, EnCodec | Research tools; not required in the phone APK |

The original model list is not one tiny model. Importing the Python environment
does not produce an Android inference library. Existing Android inference paths
are maintained to avoid losing the supported Indian-language workflow.

## New wire format

The initial hello is legacy UTF-framed JSON and advertises `wire=itantra-binary-1`.
Only peers advertising that capability receive binary frames. Old peers continue
using the original UTF framing and optional `~z1:` DEFLATE/base64.

Binary frames consist of a zero 16-bit marker, a 16-bit payload length, then a
one-byte compression mode followed by typed fields. The zero marker cannot be a
valid existing JSON message. Common keys/values use a fixed dictionary; canonical
UUID strings use 16 bytes; integers use variable-length encoding. Unknown fields
are retained. Raw DEFLATE is optional and selected only when smaller. The final
binary frame is used only if it is smaller than the actual legacy frame.

Encrypted private messages remain encrypted. Both apps advertise public keys,
use the existing ECDH/AES-GCM scheme, retain message IDs for retries, and validate
recipient/envelope identity. Compact encoding operates on the outer frame and
does not remove authentication or substitute summaries for the original text.

Decoder bounds: frame and expanded payload <=65,534 bytes; nesting <=16;
collection length <=4,096. Invalid tags, lengths and truncated DEFLATE are rejected.

## What to demonstrate to the mentor

Measured fixture results are in `LOW_BITRATE_MEASUREMENTS.csv`, generated from
`CompactWireTest.reportActualFrameSizesForSixLanguages`. These are synthetic
text fixtures, not a recognition-quality or noisy-radio benchmark. The old-frame
baseline includes the existing thresholded DEFLATE/base64 policy and UTF framing.
Compact frames measured 153–221 bytes against 280–406 bytes, saving approximately
45–47%. The quoted 10-second bps column assumes a duration for illustration; no
10-second audio recording was used. These fixtures exclude GPS and encryption
metadata; real private SOS sessions can cost more and are counted by Health.

1. Disconnect from a Wi-Fi router; use a Wi-Fi Direct rescue group.
2. Speak on the civilian phone and verify the recognized text, especially numbers
   and names. Transmit the request and hear receiver-side TTS.
3. Show the civilian Health page's actual sent bytes, legacy-equivalent bytes and
   compact frame count. These include application framing and count repeat sends.
4. Show six-language codec round-trip tests and their generated size report.
5. Record a real utterance duration before claiming a bitrate. Compute
   `application_bps = transmitted_application_bytes * 8 / utterance_seconds`.
6. Separately capture handshake, acknowledgements, retries and network/radio
   overhead for a full session. Wi-Fi Direct demonstrates the offline carrier;
   it is not itself a narrowband RF modem or proof of performance on one.

Do not present illustrative 10-second calculations as recorded speech results.
UTF-8 Indian-script byte counts differ from English, short SOS messages have
proportionally more metadata, and encryption adds cost. Do not claim 80 bps
universally or compare payload-only results to another codec's full network rate.
Speech quality, word error rate and noisy-disaster accuracy need separate audio
testing; transport compression alone cannot improve recognition.

## Build and verification (2026-09-05)

- Civilian complete APK and debug unit tests: build successful; complete APK is 1,322,192,906 bytes and retains offline model assets.
- Rescue debug APK, instrumentation APK and four compact-wire unit tests: successful.
- Rescue lint: zero errors, 19 warnings.
- Narzo RMX3998: installed rescue v1.2.0 without clearing data; all three instrumentation tests passed (encrypted chat, persistent chat-to-incident flow, dispatch assignment).
- These instrumentation tests are not an over-the-air two-phone delivery test. Real Wi-Fi Direct session bitrate, retries, location acquisition and speech accuracy still require field testing.

## Alternative codec comparison

| Approach | Published codec/payload rate | Relevance |
| --- | --- | --- |
| STCTS | approximately 80 bps under paper conditions | Closest semantic approach; Python prototype and rate-accounting caveats above |
| Codec 2 | 700–3,200 bit/s in repository description | Native speech codec for narrowband radio; preserves audio rather than converting words |
| Lyra v2 | 3,200 / 6,000 / 9,200 bit/s | Android-capable neural speech codec; higher rates than semantic text |
| Opus | 6–510 kbit/s in public API overview | Mature audio baseline; useful when preserving the original voice matters |

These are different operating points, not interchangeable ASR/TTS models.

Sources checked: [STCTS paper](https://arxiv.org/abs/2512.00451),
[STCTS source](https://github.com/dywsy21/STCTS),
[XTTS-v2 model card](https://huggingface.co/coqui/XTTS-v2),
[Codec 2](https://github.com/drowe67/codec2),
[Lyra releases](https://github.com/google/lyra/releases),
[Opus public API](https://github.com/xiph/opus/blob/main/include/opus.h).
