# Android STCTS adaptation: measured status

## v0.26.1 default speech restoration

At the user's request, regular microphone recognition no longer extracts STCTS
prosody. Ordinary compact-text transport and normal neural-first speech playback
are the default again when both peers run this build. Experimental STCTS code is
retained, and its instrumentation explicitly opts into prosody extraction.
The v0.25.2 APK's Whisper Small encoder, decoder and tokens match the current APK
byte-for-byte (SHA-256 comparison). This is not a verified rollback of every ASR
code path and does not prove the reported recognition regression is resolved.

Actual PCM duration is now retained locally for outgoing normal speech, so its
chat TX bitrate no longer depends on attaching STCTS features. No duration field
is added to transmitted packets. Partial auto-conversation tails without exact
audio alignment deliberately have no bitrate. Local diagnostic duration/counts
are not persisted to the chat database.

## Chat demonstration indicator

Sent English speech messages carrying recorded prosody show `Speech TX · … bps`
after an actual Wi-Fi socket write. This is cumulative application message-frame
bytes times 8 divided by recorded seconds, including encryption, framing and
additional app-level writes of the same message. It excludes inbound ACKs, setup,
other control traffic, TCP/IP and radio overhead; the chat explicitly says so.
It is not a claim of total link bitrate or proof that the STCTS codec was selected.
Use English-to-English private speech between compatible updated civilian apps.
Typed messages have no audio duration and therefore show no invented speech rate.
Counters are current-process diagnostics and are not persisted across app restarts.

## Scope

Independent English content-plus-prosody adaptation, not a complete upstream STCTS
port. Exact transcript is Brotli-compressed; signed sparse pitch/energy deltas and
actual recording duration are transmitted separately. Receiver reconstructs these
features and uses bundled eSpeak SSML pitch, volume and rate controls. Speaker
cloning/ECAPA-to-XTTS reconstruction is not implemented. Existing text transport,
translation and normal speech synthesis remain fallback paths.

See STCTS_INTEGRATION_ANALYSIS.md for source inspection and licensing limitations.
No upstream STCTS Python code or model weights were copied. Native Brotli is MIT
licensed; its license is bundled in the APK.

## First successful Narzo Android run

Device RMX3998, Android 16. Test: StctsAndroidTest.
Fixture: unchanged whisper.cpp JFK WAV, mono PCM16 at 16 kHz.
SHA256: 59DFB9A4ACB36FE2A2AFFC14BACBEE2920FF435CB13CC314A08C13F66BA7860E
Duration parsed from actual PCM samples: 11,000 ms, not assumed.

| Measurement | Observed value |
| --- | ---: |
| Offline STT wall time | 9,702 ms |
| STCTS plaintext payload | 247 bytes |
| Brotli content | 71 bytes |
| Sparse prosody | 23 bytes |
| Metadata | 141 bytes |
| STCTS header | 12 bytes |
| AES-GCM IV / authentication tag | 12 / 16 bytes |
| First encoding / decoding | 11.52 / 1.75 ms |
| TTS streamed synthesis including playback | 9,860 ms |
| Reconstructed audio duration | 10,012 ms |
| Process cumulative CPU delta across cores | 41,848 ms |
| PSS snapshot during recognition | 1,041,274 KiB |
| Final process PSS | 114,771 KiB |

Recognition output: “And so, my fellow Americans, ask not what your country can do
for you. Ask what you can do for your country.” Exact codec/encryption roundtrip,
authentication-tamper rejection and speaker playback completion passed. This is
one clean English recording, not an emergency-noise, accent or subjective voice
quality evaluation. PSS snapshots are not peak RAM. Cumulative CPU milliseconds
are not CPU percentage. TTS timing is not isolated neural inference latency.

Revalidation after installing the final speech-completion build also passed the
recorded path: STT 10,235 ms, payload 247 bytes, TTS streaming 9,818 ms, output
10,012 ms, cumulative CPU 43,688 ms, final PSS 808,899 KiB. The substantially
different final PSS shows why one snapshot must not be reported as stable or peak
memory consumption. Simulated baseline framing was 1,195 bytes on this run and
STCTS remained 835 bytes; live network results were null.

## Network measurements: still pending

The first test simulated application framing locally: baseline 1,193 bytes versus
STCTS 835 bytes including simulated hello exchanges and ACK. These are NOT actual
Wi-Fi Direct measurements and do not establish a measured network bitrate.

The optional `wifi=true` instrumentation mode uses the same recording for both
paths, obtains the P2P owner IP from Android requestConnectionInfo, sends over the
real TCP connection and waits for ACK and receiver speech completion. It records
application TX/RX bytes, control/retry counters and latency. TCP/IP ACKs, kernel
retransmissions and radio overhead are not included in application counters.
Do not describe these counters as full over-the-air bitrate.

Actual Wi-Fi Direct bitrate, full link overhead and live retransmission behavior
remain unmeasured. No Android 58.5 bps or 80 bps claim is supported. No existing
Android Opus path was found, so a same-recording Opus comparison remains pending.

## Reproduction

Install the complete APK and debug Android test APK without uninstalling app data.
Run `adb shell am instrument -w -e class org.itantra.stcts.StctsAndroidTest
org.itantra.app.test/androidx.test.runner.AndroidJUnitRunner` on the selected phone.
Result JSON is stored in app-private files/stcts-recorded-benchmark.json.

For the live comparison, install the updated app on both phones. Start the rescue
station on the host, join its Wi-Fi Direct group on the client, then run the same
instrumentation on the client with `-e wifi true`. The host app must remain active
for speaker playback. This sends clearly labelled benchmark chat messages.

## Models and remaining language work

English uses existing quantized Whisper Small ONNX via sherpa and bundled eSpeak;
no new speech model weights were downloaded. It does not use Whisper Large-v3-Turbo
or XTTS in this tested path. The dedicated capability is English-only and requires
both peers to support it; unsupported peers use the existing fallback.

Extending to Hindi, Gujarati, Marathi, Kannada, Malayalam, Tamil, Telugu, Odia and
Bengali requires validated offline STT/TTS models and licenses for each language,
language-specific speech-rate/alignment calibration, native-speaker reconstruction
tests, noisy emergency speech benchmarks, and negotiated language capabilities.
The binary content/prosody representation is separable from those model adapters.
