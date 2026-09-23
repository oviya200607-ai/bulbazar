# iTantra — Offline Indic Neural Radio

Android prototype for SIH Problem Statement 26173. iTantra converts local speech into compact text packets, moves those packets over a direct low-bitrate link, then recreates speech on the receiving phone.

The same encrypted message protocol now runs over either Wi-Fi Direct or Bluetooth Classic RFCOMM. See the [two-phone connection guide](docs/CONNECTION_GUIDE.md).

## What currently works

- Native Android UI in Kotlin and Jetpack Compose
- All 10 requested languages exposed in the route selector
- Phone-optimized Whisper Small INT8 for interactive English speech recognition, plus AI4Bharat IndicConformer 600M INT8 for Hindi, Tamil, Telugu, Kannada and Malayalam
- The external Whisper Large-v3-Turbo Q5 pack is preserved for workstation/benchmark use but is not auto-loaded on mid-range phones
- Unified 20 ms capture, adaptive room-noise detection, quiet-voice normalization and natural-pause endpointing
- Conversation mode streams completed speech segments without sending voice audio
- Premium light glass UI with morphing push-to-talk, live waveform feedback and compact-phone layout
- Tap-to-start automatic conversation mode that transmits pause-delimited segments when linked
- Wi‑Fi Direct peer discovery, group negotiation, persistent multi-client TCP sockets and graceful unsupported-device handling
- Bluetooth Classic discovery, Android pairing, secure RFCOMM socket transport and a guided one-to-one fallback workflow
- Contact directory with persistent device identity, preferred listening language and A-to-B private addressing
- Two-stage link verification that distinguishes Android Wi-Fi pairing from the iTantra identity handshake
- In-app protocol probe/reply test with measured round-trip latency
- Independent private conversation page for every connected contact
- Persistent offline Chats inbox with saved disconnected contacts, recent-message previews, timestamps, unread badges and full-text search
- Editable local user profile identity with no cloud account
- Preferred listening language advertised as a contact hint; the sender retains explicit control of receiver output language
- Bilingual received-message bubbles that retain original speech and label translation method/confidence
- Fully offline safety-intent translation across all ten languages plus a bounded conversational phrase fallback
- Queued, sent, delivered and read indicators backed by protocol acknowledgements and read receipts
- Offline outbox automatically retries private messages when a saved contact reconnects
- Bounded message history and an internal reconnecting outbox; transient link loss never launches another app
- Compatibility host mode for older-to-newer Android Wi-Fi Direct pairing
- One-button guided connection UX, with compatibility hosting hidden under contextual troubleshooting
- Opt-in “Hey iTantra” on-device wake phrase with spoken rescue/navigation commands and no cloud listener
- Optional, explicitly enabled accessibility helper that opens an OEM Wi-Fi Direct peer screen when normal Android discovery is suppressed
- Group-owner relay, destination acknowledgements, hop limits, duplicate suppression and emergency-first queues
- Separate lightweight blind-relay APK with no inbox, speech model, composer, or message renderer
- Protocol v4 private-message sealing with ECDH key agreement and AES-256-GCM authenticated encryption
- Protocol v3 semantic core: offline intent/entity extraction, confidence and safety flags, ten-language reconstruction
- Compact binary semantic encoding designed for future IN865 LoRa/serial framing
- No surprise app switching: link failures retain packets inside iTantra instead of opening the phone's SMS application
- Emergency preset path with Hindi/English local templates
- Bundled eSpeak NG 1.52.0 waveform synthesis and pronunciation data for all ten required languages; no installed Android voice or network service is needed
- Emergency TTS uses exclusive alarm audio focus, maximum alarm-stream volume during playback, priority interruption and automatic volume restoration
- Diagnostics voice laboratory synthesizes all ten languages and records TTS generation latency plus real-time factor
- Transport abstraction designed to accept an ESP32/SX1262 LoRa bridge later

## Honest prototype boundary

Six STT languages are real and fully local. English runs the bundled Whisper Small INT8 model through sherpa-onnx because physical-device testing showed Large-v3-Turbo exceeded the Narzo's practical RAM and latency limits. Hindi, Tamil, Telugu, Kannada and Malayalam run one shared AI4Bharat IndicConformer 600M INT8 CTC model through ONNX Runtime. All six use the same 16 kHz microphone path with fixed 20 ms frames, conservative hardware noise suppression, adaptive voice detection, peak-safe quiet-speech normalization and protected natural-pause endpointing. Known profile and contact names receive a conservative local phonetic correction after decoding. Decoding begins after the user releases push-to-talk or an automatic endpoint is confirmed. Gujarati, Marathi, Odia and Bengali deliberately request typed input rather than fabricating a transcript. Accuracy still varies by language, accent, noise and phone; neither model should be described as equal to Google Assistant until a representative physical-device WER benchmark proves it. Recognized emergency/safety intents are reconstructed in all ten languages. Ordinary translation abstains and shows the original when neural or verified phrase coverage is unavailable. Speech playback is generated locally using the installed neural voice packs, with bundled eSpeak NG as the compact fallback.

The debug APK contains one shared quantized Whisper Small multilingual model. External ASR files are copied once into Android's app-specific model directory by `tools/install-premium-offline-asr.ps1`; the phone does not download anything. The installer also performs and hash-verifies the required Android compatibility rewrite for the published IndicConformer INT8 encoder. Only the selected ASR engine is loaded, and it is released before another engine is activated. The model-pack store also keeps translation and neural TTS separate so a 1.3 GB installation does not become a 1.3 GB RAM process.

Microphone capture uses conservative Android noise suppression where available. A 90 Hz high-pass filter removes handling rumble, adaptive voice detection tracks the ambient floor, and automatic-conversation mode closes a sentence after 700 ms of post-speech silence. Push-to-talk remains controlled by the user's press/release gesture. The opt-in foreground “Hey iTantra” service keeps only a tiny sherpa-onnx keyword spotter active; the full selected recognizer is invoked after the phrase is detected. Spoken commands are deliberately allow-listed, including “I need rescue”, “start rescue station”, “open chats”, “open health”, and “recover Wi-Fi Direct”.

## Internal-round demo

1. Install the APK on two or more Wi‑Fi Direct-capable Android phones.
2. Open **Link** on every phone, grant microphone and nearby-device access, and tap **Start Connection**.
3. Connect one pair first. Android selects a group owner, which keeps accepting relay clients; connect additional phones to that owner one at a time.
   If an older phone's invitation does not appear on a newer phone, tap **Host relay** on the newer phone, then use **Discover** and connect from the older phone.
4. Wait until both Link stages show **Paired** and **Verified**, then tap **Test iTantra Link**. Continue only after a measured round-trip result appears.
5. Open **Chats**. Every linked phone exchanges its persistent identity and optional preferred-language hint; selecting Phone B opens a dedicated conversation that remains after disconnection and app restart.
6. Inside the private chat on A, set **I am speaking** to English and **Receiver will hear** to Hindi. B stores the translated Hindi plus the original English and speaks the Hindi locally. B's profile preference is only a suggestion and never overrides A's explicit choice.
7. Hold **PRESS AND HOLD**, speak, and release. The live partial transcript is finalized locally and the addressed compact packet is transmitted automatically.
8. Use **SOS** to demonstrate a priority emergency packet, then open **Diagnostics** to show measured packet size and peer latency.

Android emulators normally do not expose Wi‑Fi Direct hardware. The app runs there for UI verification and reports the transport as unsupported; use two physical phones for the link test.

## Blind Relay Agent demo (A → B → D)

The build produces two APKs:

- `app/build/outputs/apk/debug/app-debug.apk` — full iTantra for sender A and receiver D.
- `relay/build/outputs/apk/debug/relay-debug.apk` — relay-only runtime for phone B.

The relay creates the Wi‑Fi Direct group, accepts up to eight iTantra clients, exchanges routing identities, and forwards bounded packets using destination ID, message ID, expiry and hop limit. It retains only an in-memory duplicate cache and operational counters.

Private contact messages are sealed before leaving A. A and D exchange EC public keys through the contact directory, derive a shared secret with ECDH, and protect the original packet using AES-256-GCM. B routes the outer envelope without receiving the plaintext. Group broadcasts remain unsealed and must not be described as private.

1. Install the relay APK on B and the full APK on A and D.
2. On B grant Nearby devices (or Location on Android 12 and older), tap **Start Relay**, and wait for **Relay ready**.
3. On A and D open **Link**, tap **Start Connection**, select B, and wait for the verified handshake.
4. On A open **Contacts**, select D only after it is labelled **End-to-end sealed**, then transmit a typed or voice-transcribed message.
5. Show that B increments **packets relayed** but has no message UI, while D displays, acknowledges and speaks the message.

This is a multi-client blind relay within one Wi‑Fi Direct group, not a simultaneous multi-group A→B→C→D chain. Most Android phones cannot be a client in one Wi‑Fi Direct group and owner of a second group at the same time. A later store-carry-forward scheduler or the LoRa layer is required for that topology.

## Architecture

```text
Microphone -> mobile Whisper English / AI4Bharat Indic ASR -> known-name correction -> Message protocol
                                                    |
                                         +----------+----------+
                                         |                     |
                                Wi-Fi Direct relay         LoRa bridge
                                         |                     |
                                         +----------+----------+
                                                    |
                                      Offline translation (optional)
                                                    |
                                         Bundled eSpeak NG TTS
```

## Build

Open the repository in Android Studio with JDK 17, install Android SDK 35, NDK 29.0.14206865 and CMake 3.22.1, then run the `app` configuration. Clone with submodules, or initialize whisper.cpp once:

```powershell
git submodule update --init --recursive
```

Command-line builds use:

```powershell
./gradlew.bat assembleDebug
```

The generated APK is under `app/build/outputs/apk/debug/`.

## Next engineering milestones

1. Verify sealed private and broadcast Wi‑Fi Direct routing through the relay APK on three physical Android phones and harden reconnection.
2. Benchmark WER and real-time factor for the six bundled STT languages on the target low- and mid-range phones.
3. Conduct native-speaker pronunciation/MOS evaluation of all ten bundled eSpeak NG voices and train compact neural upgrades where scores are insufficient.
4. Add arbitrary-sentence offline Indic translation and measure WER, RTF, RAM, CPU and APK/model size on target phones.
5. Implement the ESP32/SX1262 serial/BLE bridge against the same message frames.
