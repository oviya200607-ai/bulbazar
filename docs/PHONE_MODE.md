# Phone Mode — v0.28.0 experimental first release

## v0.28.6 quiet call notifications

While incoming/outgoing/active call UI is present, incoming iTantra message
notifications (7302) and in-app snackbars are suppressed. An existing message
notification is cleared when entering a call. Normal notification behavior resumes
in IDLE. Speech playback, including emergency speech, is unchanged. The required
foreground connection notification (7301) remains; other apps' notifications are
not modified. This does not change PTT or the transport.
Built and installed v0.28.6-complete on Narzo. All 80 JVM tests passed, including
CallNotificationPolicyTest. BackgroundRuntimeTest passed on-device (3.019s).
Live two-phone notification suppression has not yet been observed in a call.

## v0.28.5 language selection fix

Accepting a call reselected the peer and reapplied its advertised language,
overwriting the user's output choice. Explicit input/output selections are now
saved per contact and restored ahead of peer defaults. The call screen exposes
I speak / They hear selectors after acceptance. Changing language cancels the
current capture to avoid mixed-language phrases; call input-model switching runs
off the UI thread and blocks capture restart until preparation is dispatched.
PTT's hold/release, recognition models and S_NeTRA transport are unchanged.
Complete build and 79 JVM tests passed. Installed v0.28.5-complete on Narzo;
ConversationLanguagePreferencesTest and PhoneCallLayoutTest passed on-device
(2 tests, 4.601s). Call layout visually checked with simulated call state;
live two-phone language switching has not yet been verified.

## Latest: v0.28.3 continuous capture

For negotiated simultaneous calls, `ContinuousCallCapture` keeps AudioRecord open
while a separate `CallPhraseProcessor` performs sequential offline inference.
There is no remote-turn or playback lock in this mode. VAD uses a 600ms endpoint
and an 8s phrase cap. Three pending phrases are allowed; overload ends the call
with an explicit error instead of silently dropping speech or growing RAM forever.
Mute/hangup discard pending work and invalidate late results. PTT and old-peer
turn-taking retain their original capture path and 900ms endpoint.

This removes intentional capture/turn pauses, NOT STT/translation/TTS latency.
Speakerphone echo rejection and simultaneous two-phone speech require hardware
testing. No zero-delay, gapless word-boundary recognition, or total-call bitrate
claim is made. Both phones should use this build; old peers still use turn-taking.

Verification: complete APK built, all 79 JVM tests passed. v0.28.3-complete installed
on Narzo (HQKZPJ5TE685YPGI). PhoneCallLayoutTest and ContinuousCallCaptureTest passed
on-device (7.665s total). Live mic capture reported `aec=true`, queued a 1240ms
phrase without stopping the microphone, then released it. The microphone test uses
a dummy decoder and sends nothing: it is NOT an end-to-end speech accuracy test.
No Samsung was connected for installation; two-phone overlap/echo/latency remains
unverified. Bounded-queue tests simulate blocked inference and verify continued
enqueue, ordered results, overflow reporting, and suppression after cancellation.

The sections below record earlier versions and their limits.

Complete build and unit-test task passed. Three session tests passed: explicit
acceptance, matching peer/session checks, mute/turn handoff, and declining without
cancelling existing PTT. Samsung installation was declined by the user, so actual
two-phone Phone Mode audio remains unverified. Existing PTT/group chat is retained.
Narzo's pre-update APK was backed up at artifacts/iTantra-v0.27.0-installed-backup.apk.
v0.28.0-complete was installed on Narzo. BackgroundRuntimeTest passed on-device
in 3.128 seconds. The private-chat screen was visually inspected: separate Phone
call action and the original PRESS AND HOLD control are both present. No actual
two-phone call, call-panel audio timing, or Bluetooth call is claimed as tested.

Push-to-talk is preserved. A separate Phone call button appears in an online private
contact's conversation. The other user must accept. Both peers need this version.
There is no automatic microphone activation from an invitation.

This first release is **automatic turn-taking, not full duplex**. The caller speaks
first. A natural pause triggers the existing offline recognition, normal compact
text transport, receiver translation and TTS. A session turn signal lets the other
phone speak next; microphone capture waits while local TTS is playing. Silence
eventually passes the turn. Mute and End call are available in the call panel.

Current limits:
- One private peer per call; group calls are not implemented.
- Keep both call screens open. Leaving an active app ends the call; normal background
  message reception remains separate and unchanged.
- Uses existing Wi-Fi Direct or Bluetooth transport; it does not create a radio link
  automatically if the contact is offline.
- Existing recognizer is batch-per-phrase, not streaming. There are recording gaps
  during inference and playback. This is not conventional simultaneous telephony.
- Recognition model, translation and TTS packs are unchanged. No speed or accuracy
  improvement is claimed without hardware testing.
- Invitation/control signals travel as private message payload metadata. Older
  clients may show a plain session invitation message and cannot accept calls.
- Invitation timeout / missing heartbeat timeout: 30 seconds. Active sessions send
  heartbeat controls every 5 seconds. Interrupted or failed sessions must be redialled.
- Phone Mode's text messages still use the existing chat and retry path. A queued
  transcript can remain in chat after hang-up; hang-up is not message deletion.
  Already queued message playback may finish after hang-up.
- Per-message speech bitrate excludes call-control/heartbeat traffic. Do not present
  it as the total call bitrate or promise the same bitrate as push-to-talk.

## v0.28.2: expanded chat and simultaneous phrase calls

The new call screen is full-screen, with contact identity and large call controls.
Private chat removes the duplicate app header, uses 18sp message text, collapses
language options and puts byte-accounting explanations behind the App TX info label.
PTT remains available outside calls.

Upgraded peers negotiate `phoneDuplex=1` in invite/accept. Both may capture speech
independently; incoming playback no longer cancels capture in this mode. Old peers
retain the turn-taking behavior described above. Capture uses VOICE_COMMUNICATION
with existing AEC; playback uses voice-communication attributes. Audio mode is
restored when the call ends. Hardware AEC is device-dependent; headphones are
recommended when testing overlap. Reference: https://developer.android.com/reference/android/media/audiofx/AcousticEchoCanceler

This remains batch-per-phrase STT, not gapless streaming: each phone still pauses
its own recording during inference. No claim of interruption-free full duplex or
verified speakerphone echo rejection is made. Real two-phone overlapping-speech
and audio-route testing remains required. Build and all 75 JVM unit tests passed,
including simultaneous-mode negotiation and old-peer fallback tests. Do not infer
total-call bitrate from individual message counters.

Verification checklist: invite, decline, accept, alternate phrases, receiver TTS,
mute, unmute, hang-up on either side, link loss, app background, PTT after hang-up,
and both Wi-Fi Direct and Bluetooth. Unit tests are not a two-phone audio test.
