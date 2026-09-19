#!/usr/bin/env python3
"""
Unit tests for S-NeTRA Python Reference Implementation.
"""

import unittest
import uuid
from snetra import (
    SnetraPacketCodec,
    SemanticCompactCodec,
    SemanticPayload,
    SemanticIntent,
    MessagePriority,
    crc16_ccitt,
)


class TestSnetra(unittest.TestCase):

    def test_multilingual_lossless_roundtrip(self):
        samples = [
            ("en", "I am having a heart attack, I need help immediately", "en"),
            ("ta", "எனக்கு மாரடைப்பு ஏற்பட்டுள்ளது எனக்கு உடனடியாக உதவி வேண்டும்", "ta"),
            ("hi", "मुझे दिल का दौरा पड़ रहा है मुझे तुरंत मदद चाहिए", "hi"),
            ("te", "నాకు గుండెపోటు వచ్చింది నాకు వెంటనే సహాయం కావాలి", "te"),
            ("kn", "ನನಗೆ ಹೃದಯಾಘಾತವಾಗಿದೆ ನನಗೆ ತುರ್ತು ಸಹಾಯ ಬೇಕು", "kn"),
            ("ml", "എനിക്ക് ഹൃദയാഘാതം ഉണ്ടായി ഉടൻ സഹായം വേണം", "ml"),
            ("bn", "আমার হার্ট অ্যাটাক হয়েছে, আমার অবিলম্বে সাহায্য দরকার", "bn"),
        ]

        for src, text, dst in samples:
            msg_id = str(uuid.uuid4())
            encoded = SnetraPacketCodec.encode_message(
                msg_id=msg_id,
                text=text,
                source_lang=src,
                target_lang=dst,
                priority=MessagePriority.EMERGENCY,
                origin_id="base-station-1",
                origin_name="Commander",
                recipient_id="responder-2",
                recipient_name="Team Alpha"
            )
            self.assertTrue(SnetraPacketCodec.is_snetra_binary(encoded))

            decoded = SnetraPacketCodec.decode_message(encoded)
            self.assertEqual(decoded["id"], msg_id)
            self.assertEqual(decoded["text"], text)
            self.assertEqual(decoded["source_language"], src)
            self.assertEqual(decoded["target_language"], dst)
            self.assertEqual(decoded["priority"], MessagePriority.EMERGENCY)
            self.assertEqual(decoded["origin_id"], "base-station-1")
            self.assertEqual(decoded["origin_name"], "Commander")
            self.assertEqual(decoded["recipient_id"], "responder-2")
            self.assertEqual(decoded["recipient_name"], "Team Alpha")

    def test_ack_packet(self):
        msg_id = str(uuid.uuid4())
        ts = 1787670000123
        ack_bytes = SnetraPacketCodec.encode_ack(msg_id, ts)
        dec_id, dec_ts = SnetraPacketCodec.decode_ack(ack_bytes)
        self.assertEqual(dec_id, msg_id)
        self.assertEqual(dec_ts, ts)

    def test_semantic_compact_codec_crc16(self):
        payload = SemanticPayload(
            intent=SemanticIntent.RESCUE_TRAPPED,
            confidence=0.96,
            entities={"people": "3", "location": "Bridge 4", "severity": "critical"},
            safety_flags={"VERIFY_NUMBER", "LOCATION_MISSING"}
        )
        compact = SemanticCompactCodec.encode(payload)
        self.assertTrue(len(compact) > 7)

        decoded = SemanticCompactCodec.decode(compact)
        self.assertEqual(decoded.intent, SemanticIntent.RESCUE_TRAPPED)
        self.assertAlmostEqual(decoded.confidence, 0.96, places=2)
        self.assertEqual(decoded.entities["people"], "3")
        self.assertEqual(decoded.entities["location"], "Bridge 4")
        self.assertEqual(decoded.entities["severity"], "critical")
        self.assertIn("VERIFY_NUMBER", decoded.safety_flags)

        # Corrupt 1 byte and verify rejection by CRC
        corrupted = bytearray(compact)
        corrupted[1] ^= 0xFF
        with self.assertRaises(ValueError):
            SemanticCompactCodec.decode(bytes(corrupted))

    def test_string_framing_prefix(self):
        msg_id = str(uuid.uuid4())
        text = "Water required at sector 7"
        encoded = SnetraPacketCodec.encode_message(
            msg_id=msg_id,
            text=text,
            source_lang="en",
            target_lang="hi"
        )
        str_frame = SnetraPacketCodec.to_prefix_string(encoded)
        self.assertTrue(str_frame.startswith("~sn1:"))

        bin_roundtrip = SnetraPacketCodec.to_binary(str_frame)
        self.assertEqual(bin_roundtrip, encoded)
        dec = SnetraPacketCodec.decode_message(bin_roundtrip)
        self.assertEqual(dec["text"], text)


if __name__ == "__main__":
    unittest.main()
