# Internal-round execution plan

## The one-line pitch

**iTantra transmits meaning instead of audio:** it converts speech to compact Indic text locally, carries it over a weak direct radio link, and recreates speech locally for the receiver.

## What the live demo must prove

1. Put three phones in airplane mode, then enable only Wi‑Fi.
2. Connect them into one Wi‑Fi Direct relay group with no router or cloud service.
3. Show the sender microphone/endpoint flow.
4. Transmit a UTF‑8 text packet and show its exact byte size.
5. Show an acknowledgement on the sender and duplicate suppression on the relay.
6. Speak the received text on the other two phones.
7. Trigger a priority emergency preset.
8. Show measured end-to-end latency in Metrics.

Until open model integration is complete, use typed text for the reliable live transport demonstration and separately show model-ready PCM capture. Never present Android system TTS as the final open-source inference engine.

## Evaluation alignment

| Metric | Evidence to prepare |
|---|---|
| Accuracy | WER by language, noisy/clean samples, emergency vocabulary set |
| Efficiency | APK size, model-pack size, peak RAM, idle CPU, battery drain |
| Latency | Endpoint, ASR, transport, TTS-first-audio and total sentence delay |
| Robustness | Packet-loss test, retry count, disconnect/reconnect, duplicate suppression |
| Offline compliance | Airplane-mode recording, dependency/model licence table, no server logs |

## Development order

1. Stabilize typed Wi‑Fi Direct relay communication on three physical phones.
2. Add Hindi and English ASR/TTS model packs.
3. Add VAD/endpointing and partial-result strategy.
4. Benchmark and quantize before adding more languages.
5. Add remaining language packs behind the same interfaces.
6. Add optional translation only after the required STT→text→TTS loop is reliable.
7. Connect the LoRa bridge after internal selection.

## Questions judges may ask

**Are you transmitting audio?**  
No. Normal speech is converted to UTF‑8 text. Critical presets may be reduced further to an alert ID and metadata.

**Does Wi‑Fi Direct mean internet?**  
No. Android creates a local peer-to-peer group and the app opens a socket inside that group.

**Is this a true multi-hop radio mesh?**  
Not yet. Android selects one Wi‑Fi Direct group owner and iTantra relays packets between every client in that group. Hop metadata and deduplication prepare the same packet for a later LoRa or delay-tolerant multi-hop adapter.

**Why not use Android speech APIs?**  
They do not guarantee an open, reproducible, fully offline model stack. The final adapters use packaged open model weights and ONNX inference.

**How will ten models fit?**  
Language packs stay on storage and only the selected model is loaded into RAM. Packs can be installed offline from the submission bundle.

**Where does LoRa fit?**  
It replaces only the transport adapter. The message schema, recognition, translation option, speech synthesis and UI remain unchanged.
