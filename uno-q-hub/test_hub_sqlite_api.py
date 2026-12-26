import http.client
import json
import tempfile
import threading
import unittest

from hub_sqlite_api import HubApiService, ThreadingHubHttpServer, make_http_handler


class HubSqliteApiTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmpdir = tempfile.TemporaryDirectory()
        self.service = HubApiService(
            storage_dir=self.tmpdir.name,
            rescuer_enrollment_token="SECRET-RESCUE-99",
        )
        self.server = ThreadingHubHttpServer(("127.0.0.1", 0), make_http_handler(self.service))
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.tmpdir.cleanup()

    def _req(self, method: str, path: str, body=None, token: str = None, raw: bytes = None, headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        hdrs = dict(headers or {})
        if token:
            hdrs["Authorization"] = f"Bearer {token}"
        payload = raw
        if body is not None:
            payload = json.dumps(body).encode("utf-8")
            hdrs.setdefault("Content-Type", "application/json")
        conn.request(method, path, body=payload, headers=hdrs)
        resp = conn.getresponse()
        data = resp.read()
        conn.close()
        parsed = None
        if resp.getheader("Content-Type", "").startswith("application/json"):
            parsed = json.loads(data.decode("utf-8"))
        return resp.status, parsed, data

    def _register(self, device_id: str, user_name: str, role: str = "VICTIM", pubkey: str = "PK", rescuer_token: str = ""):
        status, data, _ = self._req(
            "POST",
            "/api/devices/register",
            {
                "device_id": device_id,
                "device_name": user_name,
                "user_name": user_name,
                "role": role,
                "app_version": "0.28.6",
                "public_key": pubkey,
                "rescuer_token": rescuer_token,
            },
        )
        return status, data

    def test_security_rejects_unverified_rescuer_and_impersonation(self):
        st, _ = self._register("IT-VICTIM-BAD", "Attacker", role="RESCUER", pubkey="PK-ATT", rescuer_token="WRONG")
        self.assertEqual(403, st)

        st, v = self._register("IT-VICTIM-A", "Victim A", role="VICTIM", pubkey="PK-VA")
        self.assertEqual(200, st)
        self.assertEqual("VICTIM", v["verified_role"])

        # Re-registering same UUID with a different key is rejected
        st_spoof, _ = self._register("IT-VICTIM-A", "Spoofer", role="VICTIM", pubkey="PK-EVIL")
        self.assertEqual(403, st_spoof)

        # Sending message spoofing another sender_device_id is rejected
        st_imp, _, _ = self._req(
            "POST",
            "/api/messages",
            {"message_id": "MSG-SPOOF", "sender_device_id": "IT-VICTIM-B", "content": "hi"},
            token=v["session_token"],
        )
        self.assertEqual(403, st_imp)

        # CORS OPTIONS preflight and /api/status respond cleanly
        st_opt, _, _ = self._req("OPTIONS", "/api/dashboard/snapshot")
        self.assertEqual(204, st_opt)
        st_status, status_json, _ = self._req("GET", "/api/status")
        self.assertEqual(200, st_status)
        self.assertTrue(status_json["remote_dispatch_enabled"])

    def test_full_bidirectional_isolation_store_forward_and_restart(self):
        # Register Victim A, Victim B, Rescuer A
        _, va = self._register("IT-VICTIM-A", "Victim A", "VICTIM", "PK-A")
        _, vb = self._register("IT-VICTIM-B", "Victim B", "VICTIM", "PK-B")
        _, ra = self._register("IT-RESCUER-A", "Rescuer A", "RESCUER", "PK-R", rescuer_token="SECRET-RESCUE-99")

        # Test A + C: Both victims send messages -> separate conversations
        st1, m1, _ = self._req(
            "POST",
            "/api/messages",
            {
                "message_id": "MSG-A1",
                "sender_device_id": "IT-VICTIM-A",
                "sender_role": "VICTIM",
                "recipient_type": "RESCUE_TEAM",
                "message_type": "SOS",
                "content": "Trapped on 2nd floor",
                "priority": "EMERGENCY",
                "metadata": {"latitude": "12.9716", "longitude": "77.5946"},
            },
            token=va["session_token"],
        )
        self.assertEqual(201, st1)
        self.assertEqual("STORED_AT_HUB", m1["status"])
        conv_a = m1["conversation_id"]

        # Duplicate retry returns idempotent 200 without duplicating row
        st1_dup, m1_dup, _ = self._req(
            "POST",
            "/api/messages",
            {
                "message_id": "MSG-A1",
                "sender_device_id": "IT-VICTIM-A",
                "content": "Trapped on 2nd floor",
            },
            token=va["session_token"],
        )
        self.assertEqual(200, st1_dup)
        self.assertTrue(m1_dup["duplicate"])

        _, m2, _ = self._req(
            "POST",
            "/api/messages",
            {
                "message_id": "MSG-B1",
                "sender_device_id": "IT-VICTIM-B",
                "content": "Need water at gate 2",
                "priority": "HIGH",
            },
            token=vb["session_token"],
        )
        conv_b = m2["conversation_id"]
        self.assertNotEqual(conv_a, conv_b)

        # Rescuer sees 2 separate conversations & receives both messages
        _, conv_list, _ = self._req("GET", "/api/conversations", token=ra["session_token"])
        self.assertEqual(2, len(conv_list["conversations"]))
        _, inbox_r, _ = self._req("GET", "/api/inbox", token=ra["session_token"])
        self.assertEqual({"MSG-A1", "MSG-B1"}, {m["message_id"] for m in inbox_r["messages"]})
        self._req("POST", "/api/messages/MSG-A1/ack", {}, token=ra["session_token"])
        self._req("POST", "/api/messages/MSG-A1/read", {}, token=ra["session_token"])

        # Test B + C: Rescuer replies to Victim A; Victim B MUST NOT see it
        # Mismatched recipient_device_id is rejected
        st_mis, _, _ = self._req(
            "POST",
            "/api/messages",
            {
                "message_id": "MSG-R-MIS",
                "conversation_id": conv_a,
                "sender_device_id": "IT-RESCUER-A",
                "sender_role": "RESCUER",
                "recipient_device_id": "IT-VICTIM-B",
                "content": "Wrong target",
            },
            token=ra["session_token"],
        )
        self.assertEqual(403, st_mis)

        # Correct reply to Victim A
        st_rep, _, _ = self._req(
            "POST",
            "/api/messages",
            {
                "message_id": "MSG-R1",
                "conversation_id": conv_a,
                "sender_device_id": "IT-RESCUER-A",
                "sender_role": "RESCUER",
                "recipient_type": "DEVICE",
                "recipient_device_id": "IT-VICTIM-A",
                "reply_to_message_id": "MSG-A1",
                "content": "Team dispatched to 2nd floor",
                "priority": "HIGH",
            },
            token=ra["session_token"],
        )
        self.assertEqual(201, st_rep)

        _, inbox_va, _ = self._req("GET", "/api/inbox", token=va["session_token"])
        _, inbox_vb, _ = self._req("GET", "/api/inbox", token=vb["session_token"])
        self.assertEqual(["MSG-R1"], [m["message_id"] for m in inbox_va["messages"]])
        self.assertEqual([], inbox_vb["messages"])
        self.assertEqual(["DELIVERED", "READ"][1], next(s["delivery_status"] for s in inbox_va["sent_statuses"] if s["message_id"] == "MSG-A1"))

        # Test F: Media upload + authorized access control
        st_up, up, _ = self._req(
            "POST",
            "/api/media?file_name=voice.wav&mime_type=audio/wav",
            raw=b"RIFF-TEST-AUDIO",
            token=va["session_token"],
        )
        self.assertEqual(201, st_up)
        att_url = up["url"]
        _, _, dl_r = self._req("GET", att_url, token=ra["session_token"])
        self.assertEqual(b"RIFF-TEST-AUDIO", dl_r)
        st_vb_dl, _, _ = self._req("GET", att_url, token=vb["session_token"])
        self.assertEqual(403, st_vb_dl)

        # Restart persistence check (new HubApiService instance on same SQLite directory)
        restarted = HubApiService(storage_dir=self.tmpdir.name, rescuer_enrollment_token="SECRET-RESCUE-99")
        snap = json.loads(restarted.dashboard_snapshot().body.decode("utf-8"))
        self.assertEqual(2, snap["stats"]["conversations_total"])
        self.assertGreaterEqual(len(snap["messages"]), 3)


if __name__ == "__main__":
    unittest.main()
