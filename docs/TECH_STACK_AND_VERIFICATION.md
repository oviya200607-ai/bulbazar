# iTantra v0.27.0: implementation and verification

## User-confirmed two-phone result — 2026-09-06

Final complete APK: 1,325,798,854 bytes.
SHA-256: `27DBB1B716F721EECCB719BEAECA4956DB757A206EEAB82F788FA128BE8D2262`.
Final complete build, unit-test task and instrumentation APK build passed.
Installed on Narzo; BackgroundRuntimeTest passed again on the final APK in 2.062
seconds. No AndroidRuntime error appeared in the immediate post-test log check.

The user answered **yes** to: “send a message from Samsung after swiping iTantra
away on Narzo (not Force stop). Does Narzo show a notification and speak the
message?” This is user-verified success on the installed v0.27.0 main build,
before the final launcher/wake-lock refinements. It is not an instrumented
latency/bitrate result, a Force-stop result, or a test across all manufacturers.
Earlier pending-test notes below describe the narrower automated-test scope.

This update builds on the current workspace, not a recovered v0.25.1 source tree.
Normal speech remains the compact-text path. The original APK is preserved.

## Stack actually present

| Layer | Implementation |
| --- | --- |
| Android app | Kotlin, Android API 26+, target API 35, Java 17 |
| UI | Jetpack Compose, Material 3, custom Canvas navigation icons, pale-green translucent surfaces |
| State | Android ViewModel, Kotlin coroutines and StateFlow; process-scoped runtime shared by Activity and listening service |
| Background | Android foreground service, connectedDevice + mediaPlayback, notification channels, explicit Stop action |
| Microphone | Android AudioRecord PCM16, level tracking, speech sample preparation, name correction |
| English STT | Quantized Whisper Small ONNX via sherpa-onnx; CPU greedy decoding, 2–4 threads |
| Indic STT | AI4Bharat IndicConformer adapter when its local pack exists; Whisper fallback. Current app selector: en/hi/ta/te/kn/ml |
| Translation | AI4Bharat IndicTrans2 distilled 200M dynamic INT8 ONNX; local English↔Indic models; Indic↔Indic via English; semantic safety templates / phrase fallback |
| Inference | ONNX Runtime Android 1.22.0, sherpa-onnx 1.13.6 AAR, DJL/HuggingFace native tokenizers 0.33.0 |
| Speech output | Local manifest-selected VITS neural voices through sherpa; bundled eSpeak fallback; Android AudioTrack/audio focus |
| Wake word | Separate microphone foreground service and bundled sherpa keyword assets; Android accessibility helper is optional, user-enabled |
| Direct network | Android WifiP2pManager group/discovery/connection; owner address from connection information; TCP sockets, TCP_NODELAY, multi-peer forwarding |
| Alternate network | Bluetooth transport; LoRa-related UI/protocol hooks are not proof of deployed radio hardware |
| Payload | MessageCodec internal JSON model; CompactWire binary fields, negotiated session field reuse; lossless text compression; ACK/read receipts and retry scheduling |
| Private encryption | Per-install EC keypair, ECDH-derived key, AES-GCM, random 12-byte IV, 16-byte tag, message context authentication. Group messages do not use the private-message sealing path |
| Storage | Civilian SQLiteOpenHelper chat DB v2, SharedPreferences, app-private/external-private model packs; not Room in this civilian app |
| Packaging | Gradle 8.11.1, Android NDK/CMake JNI, embedded complete model-pack APK |
| Experimental only | Independent STCTS content+Brotli+sparse pitch/energy profile; native MIT Brotli. Normal recordings opt out; no speaker cloning, no claim of full upstream STCTS |

No external inference API is required. Native Android APIs are still used for
microphone, networking and notifications. Runtime model choice depends on packs
installed on that phone; the code containing an adapter does not prove it is active.
Whisper Large-v3-Turbo code exists but is not the default English model. Ten-language
end-to-end quality is not established. No deployed Android Opus benchmark exists.

The workspace voice bundle contains `en_US-lessac-medium.onnx`,
`hi_IN-priyamvada-medium.onnx` and `vits-rasa-13.onnx`, with language manifests and
token files. The runtime validates the selected manifest and loads one voice engine
at a time; a particular phone's active voice still depends on its installed pack.

## Verification inside the app

Health → Transmission proof shows the most recent measured outgoing recorded
message. Formula: socket message bytes × 8000 / actual PCM duration in milliseconds.
The same per-message diagnostic is visible beneath speech messages in chat.
No duration is assumed, no 382 bps/58.5 bps target is hardcoded. Queued messages have
no measured rate. Typed messages and unaligned auto-conversation tails have no
speech duration. Diagnostic counts/duration reset with the process.

Scope: application message TX, including framing, private encryption and repeated
app writes. Excludes incoming ACKs, controls, session setup, TCP/IP ACKs/retries and
Wi-Fi radio overhead. This cannot validate full-link bitrate or an Opus advantage.
An ACK proves protocol delivery, not correct recognition. Human transcription
comparison is still required for word error rate and intelligibility. A real
same-recording audio codec comparison remains unimplemented.

## Background delivery boundaries

Opening the prepared app starts a visible offline-listening foreground service.
The Activity no longer owns the speech player or the rescue runtime. Swiping the
task away should leave that service/link running; receiving speech produces a
generic notification (no text on lock screen by default) and local speech.
Stop in the ongoing notification disconnects the local link and stops the player.
This intentionally does not restart after a Force stop, reboot or OS process kill.
Wi-Fi range, permissions, notification/audio settings and OEM power controls still
apply. This is not satellite/cellular delivery. Spoken content can be overheard.

While connected, the listener renews a bounded 60-second partial CPU wake lock
every 30 seconds and releases it when disconnected or stopped. This uses more
battery; it does not bypass Force stop or OEM network restrictions.

Narzo Android 16 passed BackgroundRuntimeTest (2.612 seconds): the foreground
service survived Activity finish and reused the same runtime. This is not a
screen-off or task-swipe two-phone delivery test. Chats was visually inspected.

Generated build outputs and intermediates were relocated to
Z:/codex-build/itantra-v027-outputs and Z:/codex-build/itantra-v027-intermediates,
with junctions from app/build, because C: ran out of space. Source, model
packs and backup APKs were not removed. One regenerable APK output was deleted
before relocation; rebuilding recreates it.

Android references:
- https://developer.android.com/develop/background-work/services/fgs/service-types
- https://developer.android.com/develop/background-work/services/fgs/stop-fgs

## Speed changes and honest limits

The selected receiving neural voice is preloaded once after handshake/language
change to remove model-load work from the first incoming reply. The runtime/player
survive Activity recreation, avoiding repeated model initialization and duplicate
speech consumers. Recognition model/decoder accuracy settings remain unchanged;
TCP_NODELAY was already enabled. Preloading costs RAM and may contend with ASR.
No percentage improvement, maximum speed, or accuracy gain is claimed without
on-device before/after measurements. Playback is labelled completed only after its
completion callback, not merely when a message arrives.

## Required two-phone acceptance test

1. Install matching builds, enable notifications, connect via Wi-Fi Direct.
2. Record a timed phrase; confirm text, chat bytes, duration, proof-panel arithmetic.
3. Press Home on receiver; send another message and check notification + audio.
4. Swipe receiver task away (do not Force stop); repeat with screen locked.
5. Reopen: confirm history retained and no duplicate player/connection.
6. Use Stop notification action: verify disconnection and no further background speech.
7. Repeat on each manufacturer; record STT/TTS timing and missing/mistaken words.

Build, visual and on-device results are reported separately; this checklist is not
evidence that every step has passed.
