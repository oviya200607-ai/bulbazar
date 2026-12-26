# iTantra Edge — Complete Android ↔ Arduino UNO Q API Contract (`10.42.0.1:8082`)

- **Wi-Fi SSID:** `iTantra-EDGE` (WPA-PSK)
- **Default HTTP Base URL:** `http://10.42.0.1:8082` (configurable in the Android app)
- **Transport:** HTTP REST (`application/json`, `application/octet-stream`) + SSE (`text/event-stream`) with `/api/inbox` polling fallback; optional legacy S-NeTRA TCP on port `28973`.
- **Auth:** `POST /api/devices/register` issues a device-bound `session_token` returned as `Authorization: Bearer <session_token>` on all protected calls.

## 1. Status Probe
`GET /api/status`
Response `200 OK`:
```json
{
  "ok": true,
  "system": "iTantra EDGE UNO Q Hub",
  "mode": "offline",
  "portal": "online",
  "sos_enabled": true,
  "remote_dispatch_enabled": true,
  "gateway_ip": "10.42.0.1",
  "hub_api_version": 2
}
```

## 2. Device Registration & Heartbeat
`POST /api/devices/register`
```json
{
  "device_id": "IT-550e8400-e29b-41d4-a716-446655440000",
  "device_name": "OnePlus CPH2467",
  "user_name": "Victim A",
  "role": "VICTIM",
  "app_version": "0.28.6",
  "public_key": "<Base64 X.509 EC P-256 key>",
  "language_code": "en",
  "rescuer_token": ""
}
```
Response `200 OK` (or `403` if `role="RESCUER"` without valid `rescuer_token`/allowlist, or `public_key` mismatch):
```json
{
  "ok": true,
  "device_id": "IT-550e8400-e29b-41d4-a716-446655440000",
  "verified_role": "VICTIM",
  "session_id": "SES-A1B2C3D4E5F6",
  "session_token": "<device-bound bearer token>",
  "hub_id": "ITANTRA-UNO-Q-HUB",
  "hub_name": "Arduino UNO Q Hub",
  "registered_at": "2026-12-03T12:00:00Z",
  "server_time": "2026-12-03T12:00:00Z"
}
```

- `POST /api/devices/heartbeat` (Bearer) -> updates `last_seen` and keeps status `ONLINE`.
- `GET /api/devices` (Bearer or Operator) -> lists registered devices with `role`, `connection_status`, `last_seen`.

## 3. Sending Messages (Victim → Hub & Rescuer → Victim)
`POST /api/messages` (Bearer required; `sender_device_id` must match authenticated session)
```json
{
  "message_id": "MSG-A1B2C3D4E5F6",
  "conversation_id": "CONV-001",
  "sender_device_id": "IT-550e8400-e29b-41d4-a716-446655440000",
  "sender_role": "VICTIM",
  "recipient_type": "RESCUE_TEAM",
  "recipient_device_id": null,
  "reply_to_message_id": null,
  "message_type": "TEXT",
  "content": "Trapped inside building",
  "original_text": null,
  "source_language": "en",
  "target_language": "en",
  "priority": "EMERGENCY",
  "attachment_id": null,
  "metadata": {
    "latitude": "12.971600",
    "longitude": "77.594600",
    "accuracy": "12",
    "battery": "82",
    "srcText": "Trapped inside building"
  },
  "sent_at": "2026-12-03T12:01:00Z"
}
```
Response `201 Created` (`200 OK` with `"duplicate": true` on retry of same `message_id`):
```json
{
  "ok": true,
  "status": "STORED_AT_HUB",
  "message_id": "MSG-A1B2C3D4E5F6",
  "conversation_id": "CONV-8F12A3C4B5",
  "delivery_status": "QUEUED_FOR_RECIPIENT",
  "queued_recipients": ["IT-660e8400-e29b-41d4-a716-446655440001"],
  "hub_seq": 1,
  "received_at": "2026-12-03T12:01:00Z"
}
```
Routing rules enforced on UNO Q:
- `VICTIM` sender: creates/reuses active `conversation_id` bound to `victim_device_id`; queues in `message_delivery` for assigned rescuer or authorized `RESCUER` devices.
- `RESCUER` reply: requires `conversation_id`, validates `recipient_device_id == conversation.victim_device_id` (`403` on mismatch), and queues ONLY for that victim device.

## 4. Inbox, Real-Time Events, Conversations & Delivery Receipts
- `GET /api/inbox?since_seq=0` (Bearer) -> returns pending `QUEUED_FOR_RECIPIENT` / new messages addressed ONLY to authenticated device + `sent_statuses` (`QUEUED_FOR_RECIPIENT`, `DELIVERED`, `READ`) for messages sent by this device.
- `GET /api/events?after_seq=0` (Bearer, SSE `text/event-stream`) -> real-time events `new_message`, `ack`, `read`, `device_status`.
- `GET /api/conversations` (Bearer) -> all conversations with `victim_device_id`, `victim_name`, `emergency_priority`, `unread_count`, `latest_message`, `assigned_rescuer_id`, `conversation_status` (victims see only their own).
- `GET /api/conversations/{conversation_id}/messages` (Bearer) -> ordered history for that conversation (403 for unrelated victims).
- `POST /api/conversations/{conversation_id}/assign` (Rescuer/Operator) -> assign rescuer / update status.
- `POST /api/messages/{message_id}/ack` (Bearer recipient) -> marks recipient `DELIVERED` and notifies sender.
- `POST /api/messages/{message_id}/read` (Bearer recipient) -> marks recipient `READ` and notifies sender.

## 5. Media & Dashboard
- `POST /api/media?file_name=voice.wav&mime_type=audio/wav&conversation_id=...&message_id=...` (Bearer raw bytes or JSON `data_base64`) -> `201 { attachment_id, url: "/api/media/ATT-...", file_checksum, file_size }`.
- `GET /api/media/{attachment_id}` (Bearer authorized participant / rescuer / operator) -> binary stream with SHA-256 header.
- `GET /api/dashboard/snapshot` (Rescuer / Operator / Port 8080 Dashboard) -> full SQLite stats, devices, conversations, and chronological messages.
