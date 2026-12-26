"""
iTantra Edge — Arduino UNO Q Bidirectional Hub SQLite Backend & Router.

Designed for deployment inside /home/arduino/itantra-edge/ alongside the existing
port 8080 dashboard (server_snapshots.py / snapshot_api.py) using only Python 3
standard library modules (no cloud or extra pip packages required).

Logical endpoints handled via HubApiService / dispatch_http_request:
  POST /api/devices/register
  POST /api/devices/heartbeat
  GET  /api/devices
  POST /api/messages
  POST /api/messages/{message_id}/ack
  POST /api/messages/{message_id}/read
  GET  /api/conversations
  GET  /api/conversations/{conversation_id}/messages
  POST /api/conversations/{conversation_id}/assign
  POST /api/conversations/{conversation_id}/status
  GET  /api/inbox
  GET  /api/events                     (SSE stream via open_event_stream)
  POST /api/media                      (raw bytes or JSON base64 upload)
  GET  /api/media/{attachment_id}
  GET  /api/dashboard/snapshot
  GET  /api/status
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import http.server
import json
import os
import re
import secrets
import shutil
import socketserver
import sqlite3
import threading
import time
import urllib.parse
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple


DEFAULT_STORAGE_DIR = os.environ.get("ITANTRA_STORAGE_DIR", "/home/arduino/itantra-edge/storage")
DEFAULT_DB_NAME = "itantra_hub.db"
DEVICE_OFFLINE_AFTER_SECONDS = int(os.environ.get("ITANTRA_DEVICE_OFFLINE_SEC", "45"))
VALID_ROLES = {"VICTIM", "RESCUER", "HUB_OPERATOR"}
VALID_PRIORITIES = {"NORMAL", "HIGH", "EMERGENCY"}
VALID_MESSAGE_TYPES = {"TEXT", "VOICE", "LOCATION", "SOS", "IMAGE", "FILE", "NOTE"}


def utc_iso(ts: Optional[float] = None) -> str:
    dt = datetime.fromtimestamp(ts if ts is not None else time.time(), tz=timezone.utc)
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def _safe_filename(name: str) -> str:
    cleaned = re.sub(r"[^A-Za-z0-9._-]", "_", name or "attachment.bin")
    return cleaned[:96] or "attachment.bin"


def _priority_rank(priority: str) -> int:
    p = (priority or "NORMAL").upper()
    if p == "EMERGENCY":
        return 0
    if p == "HIGH":
        return 1
    return 2


def _max_priority(a: str, b: str) -> str:
    return a if _priority_rank(a) <= _priority_rank(b) else b


@dataclass
class HttpResponseData:
    status: int
    body: bytes
    content_type: str = "application/json; charset=utf-8"
    headers: Optional[Dict[str, str]] = None


class HubApiService:
    """
    Thread-safe SQLite backend & centralized router for iTantra Edge UNO Q Hub.
    Can be mounted inside server_snapshots.py on port 8080 or run standalone.
    """

    def __init__(
        self,
        storage_dir: str = DEFAULT_STORAGE_DIR,
        db_path: Optional[str] = None,
        rescuer_enrollment_token: Optional[str] = None,
        operator_token: Optional[str] = None,
        allow_preauthorized_rescuers: Optional[List[str]] = None,
    ) -> None:
        self.storage_dir = Path(storage_dir)
        self.attachments_dir = self.storage_dir / "attachments"
        self.storage_dir.mkdir(parents=True, exist_ok=True)
        self.attachments_dir.mkdir(parents=True, exist_ok=True)

        self.db_path = Path(db_path) if db_path else (self.storage_dir / DEFAULT_DB_NAME)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)

        env_rescuer_token = os.environ.get("ITANTRA_RESCUER_TOKEN", "ITANTRA-RESCUE-2026")
        self.rescuer_enrollment_token = (
            env_rescuer_token if rescuer_enrollment_token is None else rescuer_enrollment_token
        )
        self.operator_token = (
            os.environ.get("ITANTRA_OPERATOR_TOKEN", "") if operator_token is None else operator_token
        )
        env_rescuers = os.environ.get("ITANTRA_AUTHORIZED_RESCUERS", "")
        preauth = set(allow_preauthorized_rescuers or [])
        preauth.update(x.strip() for x in env_rescuers.split(",") if x.strip())
        self.preauthorized_rescuers = preauth

        self._lock = threading.RLock()
        self._event_cond = threading.Condition(self._lock)
        self._server_secret = self._load_or_create_secret()
        self.migrate_db()

    def _load_or_create_secret(self) -> bytes:
        secret_file = self.storage_dir / ".hub_session_secret"
        if secret_file.exists():
            raw = secret_file.read_bytes().strip()
            if len(raw) >= 32:
                return raw
        secret = secrets.token_bytes(32)
        secret_file.write_bytes(secret)
        try:
            os.chmod(secret_file, 0o600)
        except OSError:
            pass
        return secret

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(str(self.db_path), check_same_thread=False, timeout=15.0)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON;")
        conn.execute("PRAGMA journal_mode = WAL;")
        conn.execute("PRAGMA synchronous = NORMAL;")
        return conn

    def _hash_token(self, token: str) -> str:
        return hmac.new(self._server_secret, token.encode("utf-8"), hashlib.sha256).hexdigest()

    def migrate_db(self) -> None:
        """Non-destructive schema initialization and forward migration."""
        with self._lock, self._connect() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS devices (
                    device_id TEXT PRIMARY KEY,
                    device_name TEXT NOT NULL,
                    user_name TEXT NOT NULL,
                    role TEXT NOT NULL CHECK (role IN ('VICTIM', 'RESCUER', 'HUB_OPERATOR')),
                    app_version TEXT NOT NULL DEFAULT '',
                    public_key TEXT,
                    language_code TEXT NOT NULL DEFAULT 'en',
                    registered_at TEXT NOT NULL,
                    last_seen TEXT NOT NULL,
                    last_seen_epoch REAL NOT NULL,
                    auth_token_hash TEXT NOT NULL,
                    connection_status TEXT NOT NULL DEFAULT 'ONLINE',
                    active_session_id TEXT,
                    ip_address TEXT
                );

                CREATE TABLE IF NOT EXISTS conversations (
                    conversation_id TEXT PRIMARY KEY,
                    victim_device_id TEXT NOT NULL,
                    assigned_rescuer_id TEXT,
                    incident_id TEXT,
                    emergency_priority TEXT NOT NULL DEFAULT 'NORMAL',
                    conversation_status TEXT NOT NULL DEFAULT 'OPEN',
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    FOREIGN KEY (victim_device_id) REFERENCES devices(device_id) ON DELETE CASCADE,
                    FOREIGN KEY (assigned_rescuer_id) REFERENCES devices(device_id) ON DELETE SET NULL
                );

                CREATE TABLE IF NOT EXISTS messages (
                    hub_seq INTEGER PRIMARY KEY AUTOINCREMENT,
                    message_id TEXT NOT NULL UNIQUE,
                    conversation_id TEXT NOT NULL,
                    sender_device_id TEXT NOT NULL,
                    sender_role TEXT NOT NULL,
                    recipient_device_id TEXT,
                    recipient_type TEXT NOT NULL DEFAULT 'RESCUE_TEAM',
                    message_type TEXT NOT NULL DEFAULT 'TEXT',
                    message_content TEXT NOT NULL,
                    original_text TEXT,
                    source_language TEXT NOT NULL DEFAULT 'en',
                    target_language TEXT NOT NULL DEFAULT 'en',
                    priority TEXT NOT NULL DEFAULT 'NORMAL',
                    attachment_id TEXT,
                    attachment_path TEXT,
                    metadata_json TEXT,
                    sent_at TEXT NOT NULL,
                    received_at TEXT NOT NULL,
                    delivery_status TEXT NOT NULL DEFAULT 'STORED_AT_HUB',
                    reply_to_message_id TEXT,
                    FOREIGN KEY (conversation_id) REFERENCES conversations(conversation_id) ON DELETE CASCADE,
                    FOREIGN KEY (sender_device_id) REFERENCES devices(device_id),
                    FOREIGN KEY (recipient_device_id) REFERENCES devices(device_id)
                );

                CREATE TABLE IF NOT EXISTS message_delivery (
                    message_id TEXT NOT NULL,
                    recipient_device_id TEXT NOT NULL,
                    delivery_status TEXT NOT NULL DEFAULT 'QUEUED_FOR_RECIPIENT',
                    delivery_attempts INTEGER NOT NULL DEFAULT 0,
                    delivered_at TEXT,
                    read_at TEXT,
                    last_attempt_at TEXT,
                    PRIMARY KEY (message_id, recipient_device_id),
                    FOREIGN KEY (message_id) REFERENCES messages(message_id) ON DELETE CASCADE,
                    FOREIGN KEY (recipient_device_id) REFERENCES devices(device_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS attachments (
                    attachment_id TEXT PRIMARY KEY,
                    message_id TEXT,
                    sender_device_id TEXT NOT NULL,
                    conversation_id TEXT,
                    original_file_name TEXT NOT NULL,
                    storage_path TEXT NOT NULL,
                    mime_type TEXT NOT NULL,
                    file_size INTEGER NOT NULL,
                    file_checksum TEXT NOT NULL,
                    upload_status TEXT NOT NULL DEFAULT 'COMMITTED',
                    created_at TEXT NOT NULL,
                    FOREIGN KEY (sender_device_id) REFERENCES devices(device_id)
                );

                CREATE TABLE IF NOT EXISTS hub_events (
                    seq INTEGER PRIMARY KEY AUTOINCREMENT,
                    target_device_id TEXT,
                    target_role TEXT,
                    event_type TEXT NOT NULL,
                    payload_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_devices_role_status ON devices(role, connection_status);
                CREATE INDEX IF NOT EXISTS idx_conv_victim ON conversations(victim_device_id, conversation_status);
                CREATE INDEX IF NOT EXISTS idx_conv_rescuer ON conversations(assigned_rescuer_id);
                CREATE INDEX IF NOT EXISTS idx_msg_conv ON messages(conversation_id, hub_seq);
                CREATE INDEX IF NOT EXISTS idx_msg_sender ON messages(sender_device_id, hub_seq);
                CREATE INDEX IF NOT EXISTS idx_msg_recipient ON messages(recipient_device_id, hub_seq);
                CREATE INDEX IF NOT EXISTS idx_msg_prio_status ON messages(priority, delivery_status);
                CREATE INDEX IF NOT EXISTS idx_delivery_rec_status ON message_delivery(recipient_device_id, delivery_status);
                CREATE INDEX IF NOT EXISTS idx_attachments_msg ON attachments(message_id);
                CREATE INDEX IF NOT EXISTS idx_events_seq ON hub_events(seq, target_device_id);
                """
            )
            conn.commit()

    def _emit_event(
        self,
        conn: sqlite3.Connection,
        event_type: str,
        payload: Dict[str, Any],
        target_device_id: Optional[str] = None,
        target_role: Optional[str] = None,
    ) -> int:
        cur = conn.execute(
            """
            INSERT INTO hub_events (target_device_id, target_role, event_type, payload_json, created_at)
            VALUES (?, ?, ?, ?, ?)
            """,
            (target_device_id, target_role, event_type, json.dumps(payload), utc_iso()),
        )
        return int(cur.lastrowid)

    def _refresh_offline_statuses(self, conn: sqlite3.Connection) -> None:
        cutoff = time.time() - DEVICE_OFFLINE_AFTER_SECONDS
        conn.execute(
            """
            UPDATE devices
            SET connection_status = 'OFFLINE'
            WHERE connection_status = 'ONLINE' AND last_seen_epoch < ?
            """,
            (cutoff,),
        )

    def authenticate_request(
        self, headers: Dict[str, str], query: Dict[str, List[str]]
    ) -> Optional[sqlite3.Row]:
        auth = ""
        for k, v in headers.items():
            lk = k.lower()
            if lk == "authorization" and v.lower().startswith("bearer "):
                auth = v[7:].strip()
                break
            if lk == "x-device-token" and v.strip():
                auth = v.strip()
                break
        if not auth and "token" in query and query["token"]:
            auth = query["token"][0].strip()
        if not auth:
            return None
        token_hash = self._hash_token(auth)
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM devices WHERE auth_token_hash = ?", (token_hash,)
            ).fetchone()
            return row

    def _is_operator_authorized(self, headers: Dict[str, str], auth_device: Optional[sqlite3.Row]) -> bool:
        if auth_device is not None:
            return auth_device["role"] in {"RESCUER", "HUB_OPERATOR"}
        if self.operator_token:
            for k, v in headers.items():
                if k.lower() == "x-operator-token" and hmac.compare_digest(v.strip(), self.operator_token):
                    return True
            return False
        # Without ITANTRA_OPERATOR_TOKEN configured, allow browser dashboard access on port 8080
        return True

    # ------------------------------------------------------------------
    # Device registration & lifecycle
    # ------------------------------------------------------------------
    def register_device(self, data: Dict[str, Any], client_ip: str = "") -> HttpResponseData:
        device_id = str(data.get("device_id") or "").strip()
        if not device_id or len(device_id) > 80:
            return self._json(400, {"ok": False, "error": "device_id is required"})

        device_name = str(data.get("device_name") or "iTantra phone").strip()[:80]
        user_name = str(data.get("user_name") or device_name).strip()[:80]
        requested_role = str(data.get("role") or "VICTIM").strip().upper()
        if requested_role not in {"VICTIM", "RESCUER"}:
            return self._json(400, {"ok": False, "error": "Unsupported role; must be VICTIM or RESCUER"})

        app_version = str(data.get("app_version") or "").strip()[:40]
        public_key = str(data.get("public_key") or "").strip() or None
        language_code = str(data.get("language_code") or "en").strip()[:12]
        rescuer_token = str(data.get("rescuer_token") or data.get("enrollment_token") or "").strip()

        now_iso = utc_iso()
        now_epoch = time.time()

        with self._lock, self._connect() as conn:
            existing = conn.execute("SELECT * FROM devices WHERE device_id = ?", (device_id,)).fetchone()
            if existing is not None and existing["public_key"]:
                if not public_key or not hmac.compare_digest(existing["public_key"], public_key):
                    return self._json(
                        403,
                        {
                            "ok": False,
                            "error": "Device public key mismatch; device impersonation rejected",
                        },
                    )
            if requested_role == "RESCUER":
                already_rescuer = existing is not None and existing["role"] == "RESCUER"
                token_valid = (
                    bool(self.rescuer_enrollment_token)
                    and bool(rescuer_token)
                    and hmac.compare_digest(rescuer_token, self.rescuer_enrollment_token)
                )
                preauth_valid = device_id in self.preauthorized_rescuers
                if not (already_rescuer or token_valid or preauth_valid):
                    return self._json(
                        403,
                        {
                            "ok": False,
                            "error": "Rescuer enrollment requires a valid rescuer authorization token",
                        },
                    )
                verified_role = "RESCUER"
            else:
                # Never silently downgrade an enrolled rescuer unless explicit rescuer check passes,
                # and never allow unverified elevation via self-asserted role switches.
                verified_role = existing["role"] if (existing and existing["role"] == "RESCUER") else "VICTIM"

            raw_token = f"{device_id}.{secrets.token_urlsafe(32)}"
            token_hash = self._hash_token(raw_token)
            session_id = f"SES-{uuid.uuid4().hex[:12].upper()}"

            if existing is None:
                conn.execute(
                    """
                    INSERT INTO devices (
                        device_id, device_name, user_name, role, app_version, public_key,
                        language_code, registered_at, last_seen, last_seen_epoch,
                        auth_token_hash, connection_status, active_session_id, ip_address
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ONLINE', ?, ?)
                    """,
                    (
                        device_id,
                        device_name,
                        user_name,
                        verified_role,
                        app_version,
                        public_key,
                        language_code,
                        now_iso,
                        now_iso,
                        now_epoch,
                        token_hash,
                        session_id,
                        client_ip,
                    ),
                )
            else:
                conn.execute(
                    """
                    UPDATE devices SET
                        device_name = ?,
                        user_name = ?,
                        role = ?,
                        app_version = ?,
                        public_key = COALESCE(?, public_key),
                        language_code = ?,
                        last_seen = ?,
                        last_seen_epoch = ?,
                        auth_token_hash = ?,
                        connection_status = 'ONLINE',
                        active_session_id = ?,
                        ip_address = ?
                    WHERE device_id = ?
                    """,
                    (
                        device_name,
                        user_name,
                        verified_role,
                        app_version,
                        public_key,
                        language_code,
                        now_iso,
                        now_epoch,
                        token_hash,
                        session_id,
                        client_ip,
                        device_id,
                    ),
                )

            self._emit_event(
                conn,
                "device_status",
                {
                    "device_id": device_id,
                    "user_name": user_name,
                    "device_name": device_name,
                    "role": verified_role,
                    "status": "ONLINE",
                    "at": now_iso,
                },
            )
            conn.commit()
            self._event_cond.notify_all()

        return self._json(
            200,
            {
                "ok": True,
                "device_id": device_id,
                "verified_role": verified_role,
                "session_id": session_id,
                "session_token": raw_token,
                "hub_id": "ITANTRA-UNO-Q-HUB",
                "hub_name": "Arduino UNO Q Hub",
                "registered_at": existing["registered_at"] if existing else now_iso,
                "server_time": now_iso,
            },
        )

    def heartbeat(self, auth_device: sqlite3.Row, client_ip: str = "") -> HttpResponseData:
        now_iso = utc_iso()
        now_epoch = time.time()
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                UPDATE devices
                SET last_seen = ?, last_seen_epoch = ?, connection_status = 'ONLINE', ip_address = COALESCE(NULLIF(?, ''), ip_address)
                WHERE device_id = ?
                """,
                (now_iso, now_epoch, client_ip, auth_device["device_id"]),
            )
            self._refresh_offline_statuses(conn)
            conn.commit()
        return self._json(200, {"ok": True, "device_id": auth_device["device_id"], "last_seen": now_iso})

    # ------------------------------------------------------------------
    # Message submission & centralized routing
    # ------------------------------------------------------------------
    def submit_message(self, auth_device: sqlite3.Row, data: Dict[str, Any]) -> HttpResponseData:
        auth_id = auth_device["device_id"]
        auth_role = auth_device["role"]

        declared_sender = str(data.get("sender_device_id") or auth_id).strip()
        if declared_sender != auth_id:
            return self._json(403, {"ok": False, "error": "sender_device_id does not match authenticated session"})

        message_id = str(data.get("message_id") or "").strip()
        if not message_id:
            message_id = f"MSG-{uuid.uuid4().hex[:12].upper()}"

        message_type = str(data.get("message_type") or "TEXT").strip().upper()
        if message_type not in VALID_MESSAGE_TYPES:
            message_type = "TEXT"

        priority = str(data.get("priority") or "NORMAL").strip().upper()
        if message_type == "SOS":
            priority = "EMERGENCY"
        if priority not in VALID_PRIORITIES:
            priority = "NORMAL"

        content = str(data.get("content") or "").strip()
        attachment_id = str(data.get("attachment_id") or "").strip() or None
        if not content and not attachment_id:
            return self._json(400, {"ok": False, "error": "Message content or attachment_id is required"})

        original_text = data.get("original_text")
        source_language = str(data.get("source_language") or auth_device["language_code"] or "en").strip()[:12]
        target_language = str(data.get("target_language") or "en").strip()[:12]
        sent_at = str(data.get("sent_at") or utc_iso())
        reply_to_id = str(data.get("reply_to_message_id") or "").strip() or None
        metadata = data.get("metadata")
        metadata_json = json.dumps(metadata) if isinstance(metadata, dict) else (str(metadata) if metadata else None)
        now_iso = utc_iso()
        now_epoch = time.time()

        with self._lock, self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            conn.execute(
                "UPDATE devices SET last_seen = ?, last_seen_epoch = ?, connection_status = 'ONLINE' WHERE device_id = ?",
                (now_iso, now_epoch, auth_id),
            )

            # Duplicate check (idempotent retry protection)
            existing_msg = conn.execute(
                "SELECT * FROM messages WHERE message_id = ?", (message_id,)
            ).fetchone()
            if existing_msg is not None:
                if existing_msg["sender_device_id"] != auth_id:
                    conn.rollback()
                    return self._json(409, {"ok": False, "error": "message_id conflict from another device"})
                conn.commit()
                return self._json(
                    200,
                    {
                        "ok": True,
                        "duplicate": True,
                        "status": "STORED_AT_HUB",
                        "message_id": existing_msg["message_id"],
                        "conversation_id": existing_msg["conversation_id"],
                        "delivery_status": existing_msg["delivery_status"],
                        "received_at": existing_msg["received_at"],
                    },
                )

            attachment_path = None
            if attachment_id:
                att_row = conn.execute(
                    "SELECT * FROM attachments WHERE attachment_id = ?", (attachment_id,)
                ).fetchone()
                if att_row is None or att_row["sender_device_id"] != auth_id:
                    conn.rollback()
                    return self._json(404, {"ok": False, "error": "Attachment not found for authenticated sender"})
                attachment_path = att_row["storage_path"]

            conversation_id = str(data.get("conversation_id") or "").strip() or None
            requested_recipient = str(data.get("recipient_device_id") or "").strip() or None

            if auth_role == "VICTIM":
                # Victims can only post to their own active conversation (never hijack another victim's thread)
                if conversation_id:
                    conv = conn.execute(
                        "SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)
                    ).fetchone()
                    if conv is not None and conv["victim_device_id"] != auth_id:
                        conn.rollback()
                        return self._json(403, {"ok": False, "error": "Cannot write to another victim's conversation"})
                    if conv is None:
                        conn.execute(
                            """
                            INSERT INTO conversations (
                                conversation_id, victim_device_id, assigned_rescuer_id, incident_id,
                                emergency_priority, conversation_status, created_at, updated_at
                            ) VALUES (?, ?, NULL, ?, ?, 'OPEN', ?, ?)
                            """,
                            (conversation_id, auth_id, str(data.get("incident_id") or ""), priority, now_iso, now_iso),
                        )
                        conv = conn.execute(
                            "SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)
                        ).fetchone()
                else:
                    conv = conn.execute(
                        """
                        SELECT * FROM conversations
                        WHERE victim_device_id = ? AND conversation_status != 'RESOLVED'
                        ORDER BY updated_at DESC LIMIT 1
                        """,
                        (auth_id,),
                    ).fetchone()
                    if conv is None:
                        conversation_id = f"CONV-{uuid.uuid4().hex[:10].upper()}"
                        conn.execute(
                            """
                            INSERT INTO conversations (
                                conversation_id, victim_device_id, assigned_rescuer_id, incident_id,
                                emergency_priority, conversation_status, created_at, updated_at
                            ) VALUES (?, ?, NULL, ?, ?, 'OPEN', ?, ?)
                            """,
                            (conversation_id, auth_id, str(data.get("incident_id") or ""), priority, now_iso, now_iso),
                        )
                        conv = conn.execute(
                            "SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)
                        ).fetchone()
                    else:
                        conversation_id = conv["conversation_id"]

                new_prio = _max_priority(conv["emergency_priority"], priority)
                conn.execute(
                    "UPDATE conversations SET emergency_priority = ?, updated_at = ? WHERE conversation_id = ?",
                    (new_prio, now_iso, conversation_id),
                )

                # Route victim message ONLY to authorized RESCUER devices (assigned rescuer or team)
                if conv["assigned_rescuer_id"]:
                    target_rescuers = [conv["assigned_rescuer_id"]]
                    recipient_type = "DEVICE"
                    stored_recipient = conv["assigned_rescuer_id"]
                else:
                    rescuers = conn.execute(
                        "SELECT device_id FROM devices WHERE role = 'RESCUER'"
                    ).fetchall()
                    target_rescuers = [r["device_id"] for r in rescuers]
                    recipient_type = "RESCUE_TEAM"
                    stored_recipient = None

                delivery_status = "QUEUED_FOR_RECIPIENT" if not target_rescuers else "QUEUED_FOR_RECIPIENT"
                cur = conn.execute(
                    """
                    INSERT INTO messages (
                        message_id, conversation_id, sender_device_id, sender_role,
                        recipient_device_id, recipient_type, message_type, message_content,
                        original_text, source_language, target_language, priority,
                        attachment_id, attachment_path, metadata_json, sent_at, received_at,
                        delivery_status, reply_to_message_id
                    ) VALUES (?, ?, ?, 'VICTIM', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        message_id,
                        conversation_id,
                        auth_id,
                        stored_recipient,
                        recipient_type,
                        message_type,
                        content,
                        original_text,
                        source_language,
                        target_language,
                        priority,
                        attachment_id,
                        attachment_path,
                        metadata_json,
                        sent_at,
                        now_iso,
                        delivery_status,
                        reply_to_id,
                    ),
                )
                hub_seq = int(cur.lastrowid)
                if attachment_id:
                    conn.execute(
                        "UPDATE attachments SET message_id = ?, conversation_id = ? WHERE attachment_id = ?",
                        (message_id, conversation_id, attachment_id),
                    )
                for rescuer_id in target_rescuers:
                    conn.execute(
                        """
                        INSERT INTO message_delivery (
                            message_id, recipient_device_id, delivery_status, delivery_attempts, last_attempt_at
                        ) VALUES (?, ?, 'QUEUED_FOR_RECIPIENT', 0, NULL)
                        """,
                        (message_id, rescuer_id),
                    )
                    self._emit_event(
                        conn,
                        "new_message",
                        {
                            "hub_seq": hub_seq,
                            "message_id": message_id,
                            "conversation_id": conversation_id,
                            "sender_device_id": auth_id,
                            "sender_role": "VICTIM",
                            "priority": priority,
                            "message_type": message_type,
                        },
                        target_device_id=rescuer_id,
                    )
                if not target_rescuers:
                    # Emit team-role notification so dashboard/future rescuers see stored event
                    self._emit_event(
                        conn,
                        "new_message",
                        {
                            "hub_seq": hub_seq,
                            "message_id": message_id,
                            "conversation_id": conversation_id,
                            "sender_device_id": auth_id,
                            "sender_role": "VICTIM",
                            "priority": priority,
                            "message_type": message_type,
                        },
                        target_role="RESCUER",
                    )

                conn.commit()
                self._event_cond.notify_all()
                return self._json(
                    201,
                    {
                        "ok": True,
                        "status": "STORED_AT_HUB",
                        "message_id": message_id,
                        "conversation_id": conversation_id,
                        "delivery_status": "QUEUED_FOR_RECIPIENT",
                        "queued_recipients": target_rescuers,
                        "hub_seq": hub_seq,
                        "received_at": now_iso,
                    },
                )

            elif auth_role in {"RESCUER", "HUB_OPERATOR"}:
                if not conversation_id:
                    conn.rollback()
                    return self._json(400, {"ok": False, "error": "conversation_id is required for rescuer replies"})
                conv = conn.execute(
                    "SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)
                ).fetchone()
                if conv is None:
                    conn.rollback()
                    return self._json(404, {"ok": False, "error": "Conversation not found"})

                expected_victim_id = conv["victim_device_id"]
                if requested_recipient and requested_recipient != expected_victim_id:
                    conn.rollback()
                    return self._json(
                        403,
                        {
                            "ok": False,
                            "error": "recipient_device_id does not match the victim bound to this conversation",
                        },
                    )
                if conv["assigned_rescuer_id"] and conv["assigned_rescuer_id"] != auth_id and auth_role != "HUB_OPERATOR":
                    conn.rollback()
                    return self._json(
                        403,
                        {
                            "ok": False,
                            "error": f"Conversation is assigned to {conv['assigned_rescuer_id']}",
                        },
                    )

                # Assign this conversation cleanly if unassigned & reply came from a rescuer
                if not conv["assigned_rescuer_id"] and auth_role == "RESCUER":
                    conn.execute(
                        "UPDATE conversations SET assigned_rescuer_id = ?, conversation_status = 'ACKNOWLEDGED', updated_at = ? WHERE conversation_id = ?",
                        (auth_id, now_iso, conversation_id),
                    )
                else:
                    conn.execute(
                        "UPDATE conversations SET updated_at = ? WHERE conversation_id = ?",
                        (now_iso, conversation_id),
                    )

                cur = conn.execute(
                    """
                    INSERT INTO messages (
                        message_id, conversation_id, sender_device_id, sender_role,
                        recipient_device_id, recipient_type, message_type, message_content,
                        original_text, source_language, target_language, priority,
                        attachment_id, attachment_path, metadata_json, sent_at, received_at,
                        delivery_status, reply_to_message_id
                    ) VALUES (?, ?, ?, ?, ?, 'DEVICE', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'QUEUED_FOR_RECIPIENT', ?)
                    """,
                    (
                        message_id,
                        conversation_id,
                        auth_id,
                        auth_role,
                        expected_victim_id,
                        message_type,
                        content,
                        original_text,
                        source_language,
                        target_language,
                        priority,
                        attachment_id,
                        attachment_path,
                        metadata_json,
                        sent_at,
                        now_iso,
                        reply_to_id,
                    ),
                )
                hub_seq = int(cur.lastrowid)
                if attachment_id:
                    conn.execute(
                        "UPDATE attachments SET message_id = ?, conversation_id = ? WHERE attachment_id = ?",
                        (message_id, conversation_id, attachment_id),
                    )
                conn.execute(
                    """
                    INSERT INTO message_delivery (
                        message_id, recipient_device_id, delivery_status, delivery_attempts
                    ) VALUES (?, ?, 'QUEUED_FOR_RECIPIENT', 0)
                    """,
                    (message_id, expected_victim_id),
                )
                self._emit_event(
                    conn,
                    "new_message",
                    {
                        "hub_seq": hub_seq,
                        "message_id": message_id,
                        "conversation_id": conversation_id,
                        "sender_device_id": auth_id,
                        "sender_role": auth_role,
                        "recipient_device_id": expected_victim_id,
                        "priority": priority,
                        "message_type": message_type,
                    },
                    target_device_id=expected_victim_id,
                )
                conn.commit()
                self._event_cond.notify_all()
                return self._json(
                    201,
                    {
                        "ok": True,
                        "status": "STORED_AT_HUB",
                        "message_id": message_id,
                        "conversation_id": conversation_id,
                        "recipient_device_id": expected_victim_id,
                        "delivery_status": "QUEUED_FOR_RECIPIENT",
                        "hub_seq": hub_seq,
                        "received_at": now_iso,
                    },
                )

            conn.rollback()
            return self._json(403, {"ok": False, "error": "Unsupported sender role"})

    # ------------------------------------------------------------------
    # Store-and-forward inbox, ACK, Read receipts, Conversations
    # ------------------------------------------------------------------
    def get_inbox(self, auth_device: sqlite3.Row, since_seq: int = 0) -> HttpResponseData:
        device_id = auth_device["device_id"]
        role = auth_device["role"]
        now_iso = utc_iso()
        now_epoch = time.time()

        with self._lock, self._connect() as conn:
            conn.execute(
                "UPDATE devices SET last_seen = ?, last_seen_epoch = ?, connection_status = 'ONLINE' WHERE device_id = ?",
                (now_iso, now_epoch, device_id),
            )
            self._refresh_offline_statuses(conn)

            # For late-joining rescuers, also auto-attach unassigned open conversations so offline team catch-up works seamlessly
            if role == "RESCUER":
                unassigned_open = conn.execute(
                    """
                    SELECT m.message_id FROM messages m
                    JOIN conversations c ON c.conversation_id = m.conversation_id
                    WHERE m.sender_role = 'VICTIM'
                      AND (c.assigned_rescuer_id IS NULL OR c.assigned_rescuer_id = ?)
                      AND NOT EXISTS (
                          SELECT 1 FROM message_delivery md
                          WHERE md.message_id = m.message_id AND md.recipient_device_id = ?
                      )
                    """,
                    (device_id, device_id),
                ).fetchall()
                for row in unassigned_open:
                    conn.execute(
                        """
                        INSERT OR IGNORE INTO message_delivery (
                            message_id, recipient_device_id, delivery_status, delivery_attempts
                        ) VALUES (?, ?, 'QUEUED_FOR_RECIPIENT', 0)
                        """,
                        (row["message_id"], device_id),
                    )

            rows = conn.execute(
                """
                SELECT m.*, md.delivery_status AS recipient_delivery_status, md.delivered_at, md.read_at,
                       sd.user_name AS sender_user_name, sd.device_name AS sender_device_name,
                       c.victim_device_id, c.assigned_rescuer_id, c.emergency_priority, c.conversation_status
                FROM message_delivery md
                JOIN messages m ON m.message_id = md.message_id
                JOIN conversations c ON c.conversation_id = m.conversation_id
                JOIN devices sd ON sd.device_id = m.sender_device_id
                WHERE md.recipient_device_id = ?
                  AND (
                      md.delivery_status = 'QUEUED_FOR_RECIPIENT'
                      OR m.hub_seq > ?
                  )
                ORDER BY
                    CASE m.priority WHEN 'EMERGENCY' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,
                    m.hub_seq ASC
                """,
                (device_id, since_seq),
            ).fetchall()

            msg_ids = [r["message_id"] for r in rows]
            if msg_ids:
                placeholders = ",".join("?" for _ in msg_ids)
                conn.execute(
                    f"""
                    UPDATE message_delivery
                    SET delivery_attempts = delivery_attempts + 1, last_attempt_at = ?
                    WHERE recipient_device_id = ? AND message_id IN ({placeholders})
                    """,
                    [now_iso, device_id, *msg_ids],
                )

            # Also report status updates on messages sent BY this device
            sent_updates = conn.execute(
                """
                SELECT m.message_id, m.conversation_id, m.delivery_status, m.hub_seq,
                       COUNT(md.recipient_device_id) AS total_targets,
                       SUM(CASE WHEN md.delivery_status IN ('DELIVERED','READ') THEN 1 ELSE 0 END) AS delivered_count,
                       SUM(CASE WHEN md.delivery_status = 'READ' THEN 1 ELSE 0 END) AS read_count
                FROM messages m
                LEFT JOIN message_delivery md ON md.message_id = m.message_id
                WHERE m.sender_device_id = ?
                GROUP BY m.message_id
                ORDER BY m.hub_seq DESC
                LIMIT 100
                """,
                (device_id,),
            ).fetchall()

            max_seq_row = conn.execute("SELECT COALESCE(MAX(seq), 0) AS max_seq FROM hub_events").fetchone()
            conn.commit()

        return self._json(
            200,
            {
                "ok": True,
                "device_id": device_id,
                "role": role,
                "latest_event_seq": int(max_seq_row["max_seq"]) if max_seq_row else 0,
                "messages": [self._row_to_message_dict(r) for r in rows],
                "sent_statuses": [dict(r) for r in sent_updates],
            },
        )

    def ack_message(self, auth_device: sqlite3.Row, message_id: str, mark_read: bool = False) -> HttpResponseData:
        device_id = auth_device["device_id"]
        now_iso = utc_iso()
        new_status = "READ" if mark_read else "DELIVERED"
        with self._lock, self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            msg = conn.execute("SELECT * FROM messages WHERE message_id = ?", (message_id,)).fetchone()
            if msg is None:
                conn.rollback()
                return self._json(404, {"ok": False, "error": "Message not found"})

            delivery = conn.execute(
                "SELECT * FROM message_delivery WHERE message_id = ? AND recipient_device_id = ?",
                (message_id, device_id),
            ).fetchone()
            if delivery is None:
                conn.rollback()
                return self._json(403, {"ok": False, "error": "Device is not an intended recipient of this message"})

            if mark_read:
                conn.execute(
                    """
                    UPDATE message_delivery
                    SET delivery_status = 'READ',
                        delivered_at = COALESCE(delivered_at, ?),
                        read_at = COALESCE(read_at, ?)
                    WHERE message_id = ? AND recipient_device_id = ?
                    """,
                    (now_iso, now_iso, message_id, device_id),
                )
            else:
                conn.execute(
                    """
                    UPDATE message_delivery
                    SET delivery_status = CASE WHEN delivery_status = 'READ' THEN 'READ' ELSE 'DELIVERED' END,
                        delivered_at = COALESCE(delivered_at, ?)
                    WHERE message_id = ? AND recipient_device_id = ?
                    """,
                    (now_iso, message_id, device_id),
                )

            # Aggregate parent message status across intended recipients
            agg = conn.execute(
                """
                SELECT
                    COUNT(*) AS total,
                    SUM(CASE WHEN delivery_status IN ('DELIVERED', 'READ') THEN 1 ELSE 0 END) AS delivered_n,
                    SUM(CASE WHEN delivery_status = 'READ' THEN 1 ELSE 0 END) AS read_n
                FROM message_delivery WHERE message_id = ?
                """,
                (message_id,),
            ).fetchone()
            if agg and agg["read_n"] and agg["read_n"] > 0:
                msg_status = "READ"
            elif agg and agg["delivered_n"] and agg["delivered_n"] > 0:
                msg_status = "DELIVERED"
            else:
                msg_status = msg["delivery_status"]

            conn.execute(
                "UPDATE messages SET delivery_status = ? WHERE message_id = ?",
                (msg_status, message_id),
            )
            self._emit_event(
                conn,
                "read" if mark_read else "ack",
                {
                    "message_id": message_id,
                    "conversation_id": msg["conversation_id"],
                    "recipient_device_id": device_id,
                    "delivery_status": new_status,
                    "aggregate_status": msg_status,
                    "at": now_iso,
                },
                target_device_id=msg["sender_device_id"],
            )
            conn.commit()
            self._event_cond.notify_all()

        return self._json(
            200,
            {
                "ok": True,
                "message_id": message_id,
                "delivery_status": new_status,
                "aggregate_status": msg_status,
                "at": now_iso,
            },
        )

    def get_conversations(self, auth_device: sqlite3.Row) -> HttpResponseData:
        device_id = auth_device["device_id"]
        role = auth_device["role"]
        with self._lock, self._connect() as conn:
            self._refresh_offline_statuses(conn)
            where_clause = "" if role in {"RESCUER", "HUB_OPERATOR"} else "WHERE c.victim_device_id = ?"
            params: Tuple[Any, ...] = () if role in {"RESCUER", "HUB_OPERATOR"} else (device_id,)
            convs = conn.execute(
                f"""
                SELECT c.*, vd.user_name AS victim_name, vd.device_name AS victim_device_name,
                       vd.language_code AS victim_language, vd.public_key AS victim_public_key,
                       vd.connection_status AS victim_status, vd.last_seen AS victim_last_seen,
                       rd.user_name AS rescuer_name,
                       (
                           SELECT m.message_content FROM messages m
                           WHERE m.conversation_id = c.conversation_id
                           ORDER BY m.hub_seq DESC LIMIT 1
                       ) AS latest_message,
                       (
                           SELECT m.received_at FROM messages m
                           WHERE m.conversation_id = c.conversation_id
                           ORDER BY m.hub_seq DESC LIMIT 1
                       ) AS latest_timestamp,
                       (
                           SELECT COUNT(*) FROM message_delivery md
                           JOIN messages m ON m.message_id = md.message_id
                           WHERE m.conversation_id = c.conversation_id
                             AND md.recipient_device_id = ?
                             AND md.delivery_status != 'READ'
                       ) AS unread_count
                FROM conversations c
                JOIN devices vd ON vd.device_id = c.victim_device_id
                LEFT JOIN devices rd ON rd.device_id = c.assigned_rescuer_id
                {where_clause}
                ORDER BY
                    CASE c.emergency_priority WHEN 'EMERGENCY' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,
                    c.updated_at DESC
                """,
                (device_id, *params),
            ).fetchall()
            conn.commit()
        return self._json(200, {"ok": True, "conversations": [dict(c) for c in convs]})

    def get_conversation_messages(self, auth_device: sqlite3.Row, conversation_id: str) -> HttpResponseData:
        device_id = auth_device["device_id"]
        role = auth_device["role"]
        with self._lock, self._connect() as conn:
            conv = conn.execute(
                "SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)
            ).fetchone()
            if conv is None:
                return self._json(404, {"ok": False, "error": "Conversation not found"})
            if role == "VICTIM" and conv["victim_device_id"] != device_id:
                return self._json(403, {"ok": False, "error": "Unauthorized conversation access"})

            rows = conn.execute(
                """
                SELECT m.*, sd.user_name AS sender_user_name, sd.device_name AS sender_device_name,
                       c.victim_device_id, c.assigned_rescuer_id, c.emergency_priority, c.conversation_status,
                       NULL AS delivered_at, NULL AS read_at, m.delivery_status AS recipient_delivery_status
                FROM messages m
                JOIN conversations c ON c.conversation_id = m.conversation_id
                JOIN devices sd ON sd.device_id = m.sender_device_id
                WHERE m.conversation_id = ?
                ORDER BY m.hub_seq ASC
                """,
                (conversation_id,),
            ).fetchall()
        return self._json(
            200,
            {
                "ok": True,
                "conversation": dict(conv),
                "messages": [self._row_to_message_dict(r) for r in rows],
            },
        )

    def assign_conversation(self, auth_device: sqlite3.Row, conversation_id: str, data: Dict[str, Any]) -> HttpResponseData:
        if auth_device["role"] not in {"RESCUER", "HUB_OPERATOR"}:
            return self._json(403, {"ok": False, "error": "Only authorized rescuers or operators can assign conversations"})
        target_rescuer = str(data.get("rescuer_device_id") or auth_device["device_id"]).strip()
        new_status = str(data.get("conversation_status") or "ACKNOWLEDGED").strip().upper()
        now_iso = utc_iso()
        with self._lock, self._connect() as conn:
            conv = conn.execute("SELECT * FROM conversations WHERE conversation_id = ?", (conversation_id,)).fetchone()
            if conv is None:
                return self._json(404, {"ok": False, "error": "Conversation not found"})
            if target_rescuer:
                res = conn.execute("SELECT * FROM devices WHERE device_id = ? AND role = 'RESCUER'", (target_rescuer,)).fetchone()
                if res is None:
                    return self._json(404, {"ok": False, "error": "Target rescuer device not registered"})
            conn.execute(
                "UPDATE conversations SET assigned_rescuer_id = ?, conversation_status = ?, updated_at = ? WHERE conversation_id = ?",
                (target_rescuer or None, new_status, now_iso, conversation_id),
            )
            conn.commit()
        return self._json(200, {"ok": True, "conversation_id": conversation_id, "assigned_rescuer_id": target_rescuer, "conversation_status": new_status})

    # ------------------------------------------------------------------
    # Media / attachments (voice audio, photos, files)
    # ------------------------------------------------------------------
    def upload_media(
        self,
        auth_device: sqlite3.Row,
        raw_body: bytes,
        headers: Dict[str, str],
        query: Dict[str, List[str]],
    ) -> HttpResponseData:
        content_type = ""
        for k, v in headers.items():
            if k.lower() == "content-type":
                content_type = v
                break

        attachment_id = f"ATT-{uuid.uuid4().hex[:12].upper()}"
        conversation_id = (query.get("conversation_id") or [None])[0]
        message_id = (query.get("message_id") or [None])[0]
        file_name = (query.get("file_name") or [headers.get("X-File-Name") or "media.bin"])[0]
        mime_type = (query.get("mime_type") or [headers.get("X-Mime-Type") or "application/octet-stream"])[0]

        if "application/json" in content_type.lower():
            try:
                payload = json.loads(raw_body.decode("utf-8"))
            except Exception:
                return self._json(400, {"ok": False, "error": "Invalid JSON media payload"})
            b64 = payload.get("data_base64") or payload.get("content_base64") or ""
            try:
                file_bytes = base64.b64decode(b64)
            except Exception:
                return self._json(400, {"ok": False, "error": "Invalid base64 data"})
            file_name = str(payload.get("file_name") or file_name)
            mime_type = str(payload.get("mime_type") or mime_type)
            conversation_id = payload.get("conversation_id") or conversation_id
            message_id = payload.get("message_id") or message_id
        else:
            file_bytes = raw_body

        if not file_bytes:
            return self._json(400, {"ok": False, "error": "Empty attachment payload"})

        safe_name = _safe_filename(file_name)
        stored_name = f"{attachment_id}_{safe_name}"
        dest = self.attachments_dir / stored_name
        dest.write_bytes(file_bytes)
        checksum = hashlib.sha256(file_bytes).hexdigest()
        now_iso = utc_iso()

        with self._lock, self._connect() as conn:
            conn.execute(
                """
                INSERT INTO attachments (
                    attachment_id, message_id, sender_device_id, conversation_id,
                    original_file_name, storage_path, mime_type, file_size,
                    file_checksum, upload_status, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'COMMITTED', ?)
                """,
                (
                    attachment_id,
                    message_id,
                    auth_device["device_id"],
                    conversation_id,
                    safe_name,
                    str(dest),
                    mime_type,
                    len(file_bytes),
                    checksum,
                    now_iso,
                ),
            )
            conn.commit()

        return self._json(
            201,
            {
                "ok": True,
                "attachment_id": attachment_id,
                "file_name": safe_name,
                "mime_type": mime_type,
                "file_size": len(file_bytes),
                "file_checksum": checksum,
                "url": f"/api/media/{attachment_id}",
                "created_at": now_iso,
            },
        )

    def download_media(self, auth_device: sqlite3.Row, attachment_id: str) -> HttpResponseData:
        with self._lock, self._connect() as conn:
            att = conn.execute("SELECT * FROM attachments WHERE attachment_id = ?", (attachment_id,)).fetchone()
            if att is None:
                return self._json(404, {"ok": False, "error": "Attachment not found"})

            role = auth_device["role"]
            device_id = auth_device["device_id"]
            allowed = role in {"RESCUER", "HUB_OPERATOR"} or att["sender_device_id"] == device_id
            if not allowed and att["conversation_id"]:
                conv = conn.execute(
                    "SELECT victim_device_id FROM conversations WHERE conversation_id = ?",
                    (att["conversation_id"],),
                ).fetchone()
                if conv is not None and conv["victim_device_id"] == device_id:
                    allowed = True
            if not allowed:
                return self._json(403, {"ok": False, "error": "Forbidden attachment access"})

        path = Path(att["storage_path"])
        if not path.exists():
            return self._json(404, {"ok": False, "error": "Attachment file missing on storage"})
        data = path.read_bytes()
        return HttpResponseData(
            status=200,
            body=data,
            content_type=att["mime_type"] or "application/octet-stream",
            headers={
                "X-Attachment-Id": attachment_id,
                "X-Checksum-Sha256": att["file_checksum"],
                "Content-Disposition": f'inline; filename="{att["original_file_name"]}"',
            },
        )

    # ------------------------------------------------------------------
    # Dashboard & device inspection
    # ------------------------------------------------------------------
    def list_devices(self) -> HttpResponseData:
        with self._lock, self._connect() as conn:
            self._refresh_offline_statuses(conn)
            rows = conn.execute(
                """
                SELECT device_id, device_name, user_name, role, app_version, public_key,
                       language_code, registered_at, last_seen, connection_status, active_session_id
                FROM devices
                ORDER BY connection_status DESC, role ASC, last_seen DESC
                """
            ).fetchall()
            conn.commit()
        return self._json(200, {"ok": True, "devices": [dict(r) for r in rows]})

    def dashboard_snapshot(self) -> HttpResponseData:
        with self._lock, self._connect() as conn:
            self._refresh_offline_statuses(conn)
            devices = conn.execute(
                """
                SELECT device_id, device_name, user_name, role, app_version, language_code,
                       registered_at, last_seen, connection_status
                FROM devices ORDER BY connection_status DESC, last_seen DESC
                """
            ).fetchall()
            conversations = conn.execute(
                """
                SELECT c.*, vd.user_name AS victim_name, vd.connection_status AS victim_status,
                       rd.user_name AS rescuer_name
                FROM conversations c
                JOIN devices vd ON vd.device_id = c.victim_device_id
                LEFT JOIN devices rd ON rd.device_id = c.assigned_rescuer_id
                ORDER BY
                    CASE c.emergency_priority WHEN 'EMERGENCY' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,
                    c.updated_at DESC
                """
            ).fetchall()
            messages = conn.execute(
                """
                SELECT m.*, sd.user_name AS sender_user_name, a.original_file_name, a.mime_type, a.file_size
                FROM messages m
                JOIN devices sd ON sd.device_id = m.sender_device_id
                LEFT JOIN attachments a ON a.attachment_id = m.attachment_id
                ORDER BY m.hub_seq DESC LIMIT 200
                """
            ).fetchall()
            pending_count = conn.execute(
                "SELECT COUNT(*) AS n FROM message_delivery WHERE delivery_status = 'QUEUED_FOR_RECIPIENT'"
            ).fetchone()["n"]
            sos_active = conn.execute(
                "SELECT COUNT(*) AS n FROM conversations WHERE emergency_priority = 'EMERGENCY' AND conversation_status != 'RESOLVED'"
            ).fetchone()["n"]
            max_seq = conn.execute("SELECT COALESCE(MAX(seq), 0) AS s FROM hub_events").fetchone()["s"]
            conn.commit()

        return self._json(
            200,
            {
                "ok": True,
                "hub_id": "ITANTRA-UNO-Q-HUB",
                "server_time": utc_iso(),
                "latest_event_seq": int(max_seq),
                "stats": {
                    "devices_total": len(devices),
                    "devices_online": sum(1 for d in devices if d["connection_status"] == "ONLINE"),
                    "victims_online": sum(1 for d in devices if d["role"] == "VICTIM" and d["connection_status"] == "ONLINE"),
                    "rescuers_online": sum(1 for d in devices if d["role"] == "RESCUER" and d["connection_status"] == "ONLINE"),
                    "conversations_total": len(conversations),
                    "pending_deliveries": int(pending_count),
                    "active_sos": int(sos_active),
                },
                "devices": [dict(d) for d in devices],
                "conversations": [dict(c) for c in conversations],
                "messages": [dict(m) for m in reversed(messages)],
            },
        )

    def fetch_events_for_device(self, auth_device: Optional[sqlite3.Row], after_seq: int, limit: int = 50) -> List[sqlite3.Row]:
        device_id = auth_device["device_id"] if auth_device else None
        role = auth_device["role"] if auth_device else "HUB_OPERATOR"
        with self._lock, self._connect() as conn:
            if device_id and role == "VICTIM":
                return conn.execute(
                    """
                    SELECT * FROM hub_events
                    WHERE seq > ? AND (target_device_id = ? OR target_device_id IS NULL)
                    ORDER BY seq ASC LIMIT ?
                    """,
                    (after_seq, device_id, limit),
                ).fetchall()
            if device_id and role == "RESCUER":
                return conn.execute(
                    """
                    SELECT * FROM hub_events
                    WHERE seq > ? AND (target_device_id = ? OR target_role = 'RESCUER' OR target_device_id IS NULL)
                    ORDER BY seq ASC LIMIT ?
                    """,
                    (after_seq, device_id, limit),
                ).fetchall()
            return conn.execute(
                "SELECT * FROM hub_events WHERE seq > ? ORDER BY seq ASC LIMIT ?",
                (after_seq, limit),
            ).fetchall()

    def wait_for_events(self, after_seq: int, auth_device: Optional[sqlite3.Row], timeout: float = 15.0) -> List[sqlite3.Row]:
        events = self.fetch_events_for_device(auth_device, after_seq)
        if events:
            return events
        with self._event_cond:
            self._event_cond.wait(timeout=timeout)
        return self.fetch_events_for_device(auth_device, after_seq)

    # ------------------------------------------------------------------
    # Unified HTTP dispatcher (for embedding in server_snapshots.py / tornado / etc.)
    # ------------------------------------------------------------------
    def dispatch_http_request(
        self,
        method: str,
        raw_path: str,
        headers: Dict[str, str],
        body: bytes = b"",
        client_ip: str = "",
    ) -> HttpResponseData:
        parsed = urllib.parse.urlsplit(raw_path)
        path = parsed.path.rstrip("/") or "/"
        query = urllib.parse.parse_qs(parsed.query)
        upper_method = method.upper()

        if upper_method == "GET" and path == "/api/status":
            return self._json(
                200,
                {
                    "ok": True,
                    "system": "iTantra EDGE UNO Q Hub",
                    "mode": "offline",
                    "portal": "online",
                    "sos_enabled": True,
                    "remote_dispatch_enabled": True,
                    "gateway_ip": "10.42.0.1",
                    "hub_api_version": 2,
                },
            )

        if upper_method == "POST" and path == "/api/devices/register":
            try:
                data = json.loads(body.decode("utf-8") or "{}")
            except Exception:
                return self._json(400, {"ok": False, "error": "Invalid JSON body"})
            return self.register_device(data, client_ip=client_ip)

        auth_device = self.authenticate_request(headers, query)

        if upper_method == "GET" and path == "/api/dashboard/snapshot":
            if not self._is_operator_authorized(headers, auth_device):
                return self._json(401, {"ok": False, "error": "Unauthorized dashboard snapshot request"})
            return self.dashboard_snapshot()

        if upper_method == "GET" and path == "/api/devices":
            if auth_device is None and not self._is_operator_authorized(headers, auth_device):
                return self._json(401, {"ok": False, "error": "Authentication required"})
            return self.list_devices()

        if auth_device is None:
            return self._json(401, {"ok": False, "error": "Missing or invalid device session token"})

        if upper_method == "POST" and path == "/api/devices/heartbeat":
            return self.heartbeat(auth_device, client_ip=client_ip)

        if upper_method == "POST" and path == "/api/messages":
            try:
                data = json.loads(body.decode("utf-8") or "{}")
            except Exception:
                return self._json(400, {"ok": False, "error": "Invalid JSON message payload"})
            return self.submit_message(auth_device, data)

        if upper_method == "GET" and path == "/api/inbox":
            since_seq = int((query.get("since_seq") or ["0"])[0] or "0")
            return self.get_inbox(auth_device, since_seq=since_seq)

        if upper_method == "GET" and path == "/api/conversations":
            return self.get_conversations(auth_device)

        m_conv_msgs = re.fullmatch(r"/api/conversations/([^/]+)/messages", path)
        if upper_method == "GET" and m_conv_msgs:
            return self.get_conversation_messages(auth_device, urllib.parse.unquote(m_conv_msgs.group(1)))

        m_conv_assign = re.fullmatch(r"/api/conversations/([^/]+)/assign", path)
        if upper_method == "POST" and m_conv_assign:
            try:
                data = json.loads(body.decode("utf-8") or "{}")
            except Exception:
                data = {}
            return self.assign_conversation(auth_device, urllib.parse.unquote(m_conv_assign.group(1)), data)

        m_conv_status = re.fullmatch(r"/api/conversations/([^/]+)/status", path)
        if upper_method == "POST" and m_conv_status:
            try:
                data = json.loads(body.decode("utf-8") or "{}")
            except Exception:
                data = {}
            return self.assign_conversation(auth_device, urllib.parse.unquote(m_conv_status.group(1)), data)

        m_ack = re.fullmatch(r"/api/messages/([^/]+)/ack", path)
        if upper_method == "POST" and m_ack:
            return self.ack_message(auth_device, urllib.parse.unquote(m_ack.group(1)), mark_read=False)

        m_read = re.fullmatch(r"/api/messages/([^/]+)/read", path)
        if upper_method == "POST" and m_read:
            return self.ack_message(auth_device, urllib.parse.unquote(m_read.group(1)), mark_read=True)

        if upper_method == "POST" and path == "/api/media":
            return self.upload_media(auth_device, body, headers, query)

        m_media_get = re.fullmatch(r"/api/media/([^/]+)", path)
        if upper_method == "GET" and m_media_get:
            return self.download_media(auth_device, urllib.parse.unquote(m_media_get.group(1)))

        return self._json(404, {"ok": False, "error": f"Unknown API endpoint: {path}"})

    def _row_to_message_dict(self, row: sqlite3.Row) -> Dict[str, Any]:
        d = dict(row)
        if d.get("metadata_json"):
            try:
                d["metadata"] = json.loads(d["metadata_json"])
            except Exception:
                d["metadata"] = {}
        else:
            d["metadata"] = {}
        return d

    def _json(self, status: int, obj: Dict[str, Any]) -> HttpResponseData:
        return HttpResponseData(
            status=status,
            body=json.dumps(obj, ensure_ascii=False).encode("utf-8"),
            content_type="application/json; charset=utf-8",
        )


def make_http_handler(service: HubApiService):
    class HubRequestHandler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A003
            pass

        def _read_body(self) -> bytes:
            length = int(self.headers.get("Content-Length") or "0")
            if length <= 0:
                return b""
            return self.rfile.read(length)

        def _headers_dict(self) -> Dict[str, str]:
            return {k: v for k, v in self.headers.items()}

        def _send_cors_headers(self) -> None:
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header(
                "Access-Control-Allow-Headers",
                "Authorization, Content-Type, X-Device-Token, X-Operator-Token, Last-Event-ID, X-File-Name, X-Mime-Type",
            )
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")

        def do_OPTIONS(self) -> None:  # noqa: N802
            self.send_response(204)
            self._send_cors_headers()
            self.send_header("Content-Length", "0")
            self.end_headers()

        def _send_resp(self, resp: HttpResponseData) -> None:
            self.send_response(resp.status)
            self._send_cors_headers()
            self.send_header("Content-Type", resp.content_type)
            self.send_header("Content-Length", str(len(resp.body)))
            self.send_header("Cache-Control", "no-store")
            if resp.headers:
                for k, v in resp.headers.items():
                    self.send_header(k, v)
            self.end_headers()
            self.wfile.write(resp.body)

        def do_GET(self) -> None:  # noqa: N802
            parsed = urllib.parse.urlsplit(self.path)
            if parsed.path.rstrip("/") == "/api/events":
                self._serve_sse(parsed)
                return
            resp = service.dispatch_http_request(
                "GET",
                self.path,
                self._headers_dict(),
                client_ip=self.client_address[0] if self.client_address else "",
            )
            self._send_resp(resp)

        def do_POST(self) -> None:  # noqa: N802
            resp = service.dispatch_http_request(
                "POST",
                self.path,
                self._headers_dict(),
                body=self._read_body(),
                client_ip=self.client_address[0] if self.client_address else "",
            )
            self._send_resp(resp)

        def _serve_sse(self, parsed: urllib.parse.SplitResult) -> None:
            query = urllib.parse.parse_qs(parsed.query)
            headers = self._headers_dict()
            auth_device = service.authenticate_request(headers, query)
            if auth_device is None and not service._is_operator_authorized(headers, None):
                self._send_resp(service._json(401, {"ok": False, "error": "Unauthorized SSE stream"}))
                return
            raw_after = (query.get("after_seq") or [None])[0]
            if raw_after is None:
                for k, v in headers.items():
                    if k.lower() == "last-event-id":
                        raw_after = v
                        break
            try:
                after_seq = int(raw_after or "0")
            except ValueError:
                after_seq = 0

            self.send_response(200)
            self._send_cors_headers()
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "keep-alive")
            self.end_headers()
            try:
                self.wfile.write(b": connected\n\n")
                self.wfile.flush()
                while True:
                    events = service.wait_for_events(after_seq, auth_device, timeout=10.0)
                    if not events:
                        self.wfile.write(b": heartbeat\n\n")
                        self.wfile.flush()
                        continue
                    for ev in events:
                        after_seq = int(ev["seq"])
                        frame = (
                            f"id: {after_seq}\n"
                            f"event: {ev['event_type']}\n"
                            f"data: {ev['payload_json']}\n\n"
                        ).encode("utf-8")
                        self.wfile.write(frame)
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, OSError):
                return

    return HubRequestHandler


class ThreadingHubHttpServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def main() -> None:
    host = os.environ.get("ITANTRA_HUB_HOST", "0.0.0.0")
    port = int(os.environ.get("ITANTRA_HUB_PORT", "8082"))
    service = HubApiService()
    server = ThreadingHubHttpServer((host, port), make_http_handler(service))
    print(f"iTantra UNO Q SQLite Hub API listening on http://{host}:{port} (DB={service.db_path})")
    server.serve_forever()


if __name__ == "__main__":
    main()
