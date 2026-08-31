# iTantra transport protocol v3

The transport carries UTF-8 frames, never microphone audio. Wi‑Fi Direct uses Java `writeUTF` framing; the LoRa bridge will encode the same logical fields into CBOR or a compact binary form.

The repository retains a human-readable system-message formatter for a future explicit, consent-led
fallback. The current UI never launches the SMS application automatically: when the radio link
drops, packets remain queued inside iTantra and retry after the application handshake recovers.

Message frame:

```json
{
  "v": 3,
  "type": "message",
  "id": "uuid",
  "text": "मुझे सहायता चाहिए",
  "src": "hi",
  "dst": "hi",
  "priority": "EMERGENCY",
  "sentAt": 1787670000000,
  "origin": "a13f29c0",
  "originName": "Rescue Phone A",
  "hop": 0,
  "maxHops": 4,
  "to": "node-b",
  "toName": "Rescue Phone B",
  "semantic": {
    "schema": 1,
    "intent": 2,
    "confidence": 0.96,
    "entities": { "people": "3", "location": "Bridge 4" },
    "flags": ["VERIFY_NUMBER"],
    "compactBytes": 22
  }
}
```

Identity and directory frames allow the UI to build contacts without an internet account or cloud
address book. Every socket first exchanges a persistent random node ID, device display name and its
preferred listening language. The group owner distributes the resulting directory to all clients.
`to: "*"` is a group broadcast; a node ID is a private destination.

The UI treats Android's Wi-Fi Direct group state and the application protocol as separate stages.
An Android peer can be paired while iTantra is absent or closed. `LINK ACTIVE` is published only
after a valid `hello` identity frame arrives. A user-triggered `probe` frame is immediately answered
with `probe-reply`; the originating phone reports the measured round-trip latency or a five-second
timeout. These diagnostic frames never enter the conversation or TTS pipeline.

`origin` is a persistent sender identity and `originName` is its display label. Receivers use these
fields to place a private incoming packet in the correct contact conversation. Outgoing packets use
`to` for the same purpose. A bounded local timeline prevents unbounded UI memory growth, while
packets interrupted by a transient socket loss remain in an in-app outbox and retry after handshake
recovery; the transport never launches an external messaging application automatically.

Acknowledgement frame:

```json
{
  "v": 3,
  "type": "ack",
  "id": "uuid",
  "receivedAt": 1787670000500
}
```

The group owner accepts multiple sockets. For every new message it:

1. acknowledges only when it is itself a destination;
2. rejects duplicate message IDs through a bounded cache;
3. delivers the packet locally only for a broadcast or matching node ID;
4. increments `hop` and forwards a private packet only to its selected destination;
5. relays the destination's acknowledgement back across the group so the sender sees end-to-end delivery.

Each peer has a priority queue. `EMERGENCY` frames are written before waiting normal frames. Version 1 and 2 message frames remain readable for backward compatibility.

## Language-independent semantic core

Version 3 optionally carries an explainable semantic core alongside the verbatim transcript. The core
contains a language-neutral safety intent, confidence, extracted entities and review flags. A receiver
reconstructs recognized safety intents in its selected language. Unknown speech is never guessed and
falls back to the original transcript.

The JSON form is used over Wi-Fi for inspectability. `SemanticCompactCodec` generates a binary form
for constrained serial/LoRa links: magic/version, intent code, quantized confidence, safety flags,
entity TLVs and a CRC-16-CCITT corruption check. The transcript remains the authoritative fallback
and can follow when capacity permits.

## Synchronization and delivery semantics

- TCP preserves frame integrity and write order on each active peer connection.
- A monotonic local sequence number preserves FIFO order within each priority class. Emergency traffic may intentionally overtake normal traffic.
- UUID message IDs are the synchronization key across relay hops. A bounded 512-ID cache prevents a relayed or repeated frame from being delivered twice.
- `hop` and `maxHops` prevent forwarding loops. The current Wi-Fi Direct owner is the only application-level fan-out relay.
- For a private packet, an acknowledgement means that the selected destination accepted it. Broadcast acknowledgements remain per receiver; the current UI marks the packet acknowledged after the first destination response.
- Frames queued when a socket fails are not persisted. Protocol v3 does not yet provide application-level resend after reconnect.
- `sentAt` is a wall-clock timestamp. The current receive delta is approximate unless the phones' clocks are aligned; it is not clock synchronization.

Before field use, a future protocol revision must add authenticated payload encryption, packet fragmentation and persistent retry counters. The compact semantic core already includes CRC-16 corruption detection. Wi‑Fi Direct supplies link encryption, but that is not a substitute for end-to-end authenticated encryption.
