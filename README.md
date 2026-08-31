# iTantra — Offline Indic Neural Radio

Android prototype for SIH Problem Statement 26173. iTantra converts local speech into compact text packets, moves those packets over a direct low-bitrate link, then recreates speech on the receiving phone.

The same encrypted message protocol now runs over either Wi-Fi Direct or Bluetooth Classic RFCOMM. See the [two-phone connection guide](docs/CONNECTION_GUIDE.md).

## What currently works

- Native Android UI in Kotlin and Jetpack Compose
- All 10 requested languages exposed in the route selector
- Fully offline speech recognition for six languages: streaming Vosk for Hindi/Indian English and quantized multilingual Whisper for Tamil, Telugu, Kannada and Malayalam
- Live partial transcripts plus Vosk pause/endpoint detection; PTT sends the final utterance on release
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

Six STT languages are real and fully local: Hindi and Indian English use the Apache-2.0 Vosk runtime and bundled small models; Tamil, Telugu, Kannada and Malayalam share an int8 Whisper Tiny multilingual model through sherpa-onnx. Whisper decoding begins after the user releases push-to-talk, so these four languages do not show streaming partial words. Gujarati, Marathi, Odia and Bengali deliberately request typed input rather than fabricating a transcript. Recognition accuracy varies by language and device and must be benchmarked before claiming competition metrics. Recognized emergency/safety intents are reconstructed in all ten languages. Ordinary English speech uses a compact offline phrase/dictionary fallback, currently strongest for English-to-Hindi; it abstains and shows the original when coverage is low and is not presented as a general neural translator. Speech playback is generated inside iTantra by bundled eSpeak NG 1.52.0 code and data for English, Hindi, Gujarati, Marathi, Kannada, Malayalam, Tamil, Telugu, Odia and Bengali. It is compact and intelligible but formant-based rather than neural-natural; MOS and pronunciation testing remain required.

The debug APK includes two Vosk packs plus one shared quantized multilingual model. Only the selected engine is loaded at a time to bound runtime memory on lower-end phones. The v0.20.9 model-pack store defines exactly the ten SIH languages and keeps STT, translation and neural-TTS packs in separate per-language directories; activating a language replaces the active engine rather than retaining multiple models in RAM.

Microphone capture now enables Android acoustic echo cancellation, noise suppression and automatic gain where the handset exposes them. A 90 Hz high-pass filter removes handling rumble, adaptive voice detection tracks the ambient floor, and automatic-conversation mode closes a sentence after 700 ms of post-speech silence. Push-to-talk remains controlled by the user's press/release gesture.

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
Microphone -> Vosk / Whisper ASR -> Message protocol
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

Open the repository in Android Studio with JDK 17, install Android SDK 35, and run the `app` configuration. Command-line builds use:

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
