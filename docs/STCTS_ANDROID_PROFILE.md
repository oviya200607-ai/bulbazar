# iTantra Android semantic speech profile — implementation status

> Historical text-only fallback profile. The newer English content-plus-prosody
> implementation is described in [STCTS_INTEGRATION_ANALYSIS.md](../STCTS_INTEGRATION_ANALYSIS.md)
> and [LOW_BITRATE_BENCHMARK.md](../LOW_BITRATE_BENCHMARK.md). This document does not
> describe the current experimental STCTS speech path.

This is an independently implemented **text-only STCTS-inspired adaptation**,
not a port of the entire STCTS paper and not a new speech recognition model.

## Working path

Local microphone → existing offline ASR → exact transcript and routing metadata →
lossless compression before encryption → existing AES-GCM for private messages →
negotiated compact Wi-Fi Direct/TCP framing → decrypt and decompress →
existing receiver translation and offline TTS in the civilian app.

The rescue app receives and replies to the text through its Chats page; its chat
page is not claimed here to include the civilian app's complete offline TTS stack.

The shared SemanticTextCodec tests raw DEFLATE levels 1 and 9 and uncompressed
text, choosing the shortest UTF-8 representation including its legacy envelope.
It preserves numbers, names, punctuation, negation and all scripts. There are
no English substitutions, summaries or discarded words. Existing ~z1 receivers
remain compatible. The decoder rejects truncated, trailing and oversized data.
The 320-byte threshold has been removed. Rescue replies now compress before
encryption; ciphertext itself cannot usefully be text-compressed.

## Deliberate boundaries

- Fixed local receiver voices: no speaker embeddings or identity cloning.
- No transmitted prosody or claim of matching the sender's original intonation.
- No STCTS source code or model weights copied.
- No internet inference calls added; installed Android speech engines retained.
- No claimed universal 80 bps, improved ASR accuracy, or narrowband radio proof.
- Text compression is not the full text/prosody/timbre decomposition in STCTS.

## Verification and next architectural milestones

1. Validate exact six-language encrypted round trips and count actual bytes.
2. Reconnect both phones and confirm compactPeer=true. New Android debug logs
   expose application byte counts but never message contents. ASR decode_start
   already reports actual captured audio duration.
3. Measure a controlled utterance with one sender, all transmitted application
   frames, acknowledgements and retries. Report audio duration separately from
   wall-clock decoding and delivery latency. TCP/IP and Wi-Fi overhead is extra.
4. A future expressiveness profile requires bounded prosody extraction from PCM,
   a versioned descriptor and a receiver synthesizer proven to consume it.
   It will increase bytes, so compare it separately with the text-only profile.
5. Speaker reconstruction requires a compatible Android speaker-conditioned
   synthesizer, explicit consent and multilingual/device benchmarks. Do not
   substitute a voice label and call it speaker-identity reconstruction.

The defensible differentiator is a tested offline Indian-language rescue system
with measured semantic speech transport, not an unverified uniqueness claim.

## Results on 2026-09-05

- Narzo verified on civilian 0.25.1 before updating; Android reported Samsung M31
  as a client of its Wi-Fi Direct group, GO address 192.168.49.1.
- Civilian 0.25.2 complete build and unit tests passed.
- Rescue 1.2.1 build/unit tests passed; all four instrumentation tests passed on
  Narzo, including multilingual encryption round trips.
- Short encrypted fixtures (180–240 UTF-8 bytes before encryption) did not shrink
  with the compatible ~z1 representation. The raw fallback was correctly used.
  Ciphertext base64 lengths were identical (264–344 bytes). This is not an
  additional measured gain over version 0.25.1.
- Real two-phone application-message delivery and speech-normalized bitrate
  remain unverified for this build. Wi-Fi Direct association alone is insufficient.

### Subsequent live verification, 15:34 local time

- Installed civilian 0.25.2-complete (code 62) on Samsung M30s SM-M307F,
  upgrading 0.24.16 while retaining data.
- Samsung connected to Narzo at 192.168.49.1:28973 over Wi-Fi Direct;
  its logs confirmed compactPeer=true after the hello exchange.
- Sent private test text "Connectivity test only. No emergency."; sender UI
  showed delivered. Its actual outgoing application frame was 735 bytes.
- The UI displayed 386 B for that message; this is NOT the full encrypted wire
  size. Use wire counters/logs for measurements until that label is corrected.
- Repeated 43-byte control frames were also observed at roughly three-second
  intervals. Include control traffic when reporting session cost.
- This was typed text, not captured speech: no speech bitrate or receiver audio
  quality is established by this test. Receiver playback was not directly observed.
