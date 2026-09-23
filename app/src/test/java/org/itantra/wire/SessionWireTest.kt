package org.itantra.wire

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class SessionWireTest {
    @Test fun compactAckAndDuplicateRetryKeepMessageIdentity() {
        val sender = SessionWire(); val receiver = SessionWire()
        val json = message("12dabceb-2284-45d3-bae7-4bcc6068660d", "Test")
        transmit(sender, receiver, json)
        val ack = JSONObject().put("v", 3).put("type", "ack")
            .put("id", JSONObject(json).getString("id")).put("receivedAt", 1788570000000L).toString()
        val firstAck = transmit(receiver, sender, ack)
        assertEquals(17, firstAck.second)
        assertTrue(JSONObject(ack).similar(JSONObject(firstAck.first)))
        transmit(sender, receiver, json)
        assertTrue(sender.retransmittedTx.get() > 0)
        assertTrue(JSONObject(ack).similar(JSONObject(transmit(receiver, sender, ack).first)))
    }

    private fun hello() = JSONObject().put("type", "hello").put("node", "sender-node")
        .put("publicKey", java.util.Base64.getEncoder().encodeToString(ByteArray(91) { it.toByte() })).toString()
    private fun message(id: String, text: String) = JSONObject().put("v", 4).put("type", "sealed-message")
        .put("id", id).put("origin", "sender-node").put("to", "recipient-node")
        .put("senderKey", JSONObject(hello()).getString("publicKey"))
        .put("iv", java.util.Base64.getEncoder().encodeToString(ByteArray(12) { it.toByte() }))
        .put("ciphertext", java.util.Base64.getEncoder().encodeToString(text.toByteArray())).toString()
    private fun transmit(sender: SessionWire, receiver: SessionWire, json: String, v2: Boolean = true): Pair<String, Int> {
        val output = ByteArrayOutputStream()
        val n = sender.write(DataOutputStream(output), json, true, v2, json)
        return receiver.read(DataInputStream(ByteArrayInputStream(output.toByteArray())), v2) to n
    }

    @Test fun sixLanguagesAndSessionMetadataAreExactAcrossUpdates() {
        val tx = SessionWire(); val rx = SessionWire()
        transmit(tx, rx, hello(), false)
        listOf("Do NOT move Asha 12.5", "हिन्दी १२", "தமிழ்", "తెలుగు", "മലയാളം", "ಕನ್ನಡ").forEachIndexed { i, text ->
            val json = message("id-$i", text)
            assertTrue(JSONObject(json).similar(JSONObject(transmit(tx, rx, json).first)))
        }
        val updated = JSONObject(hello()).put("publicKey", "a-changed-key").toString()
        transmit(tx, rx, updated)
        val json = JSONObject(message("last", "unchanged")).put("senderKey", "a-changed-key").toString()
        assertTrue(JSONObject(json).similar(JSONObject(transmit(tx, rx, json).first)))
        assertEquals(tx.tx.get(), rx.rx.get())
    }

    @Test fun v1FallbackRemainsReadable() {
        val tx = SessionWire()
        val json = message("legacy", "Test")
        val output = ByteArrayOutputStream()
        tx.write(DataOutputStream(output), json, true, false, json)
        assertTrue(JSONObject(json).similar(JSONObject(CompactWire.read(DataInputStream(ByteArrayInputStream(output.toByteArray()))))))
    }

    @Test fun lostFrameRejectsReferencesThenFreshConnectionRecovers() {
        val sender = SessionWire()
        val receiver = SessionWire()
        transmit(sender, receiver, hello(), false)
        val discarded = ByteArrayOutputStream()
        val first = message("first", "a".repeat(128))
        sender.write(DataOutputStream(discarded), first, true, true, first)
        val next = ByteArrayOutputStream()
        val second = message("second", "b".repeat(128))
        sender.write(DataOutputStream(next), second, true, true, second)
        assertTrue(runCatching { receiver.read(DataInputStream(ByteArrayInputStream(next.toByteArray())), true) }.isFailure)
        val freshTx = SessionWire(); val freshRx = SessionWire()
        transmit(freshTx, freshRx, hello(), false)
        assertTrue(JSONObject(second).similar(JSONObject(transmit(freshTx, freshRx, second).first)))
    }

    @Test fun binaryPlaintextIsExactAndNeverLarger() {
        val raw = JSONObject().put("type", "message").put("text", "Three people under the north side. தமிழ் हिन्दी 12.5")
            .put("src", "en").put("dst", "ta").put("id", "12dabceb-2284-45d3-bae7-4bcc6068660d").toString()
        val binary = BinarySpeechPayload.encode(raw, true)
        assertTrue(binary.size <= raw.toByteArray().size)
        assertTrue(JSONObject(raw).similar(JSONObject(BinarySpeechPayload.decode(binary))))
        assertArrayEquals(raw.toByteArray(), BinarySpeechPayload.encode(raw, false))
    }

    @Test fun benchmarkCompleteSyntheticApplicationFrames() {
        val oldTx = SessionWire(); val oldRx = SessionWire()
        val newTx = SessionWire(); val newRx = SessionWire()
        transmit(oldTx, oldRx, hello(), false); transmit(newTx, newRx, hello(), false)
        repeat(6) { i ->
            val json = message("12dabceb-2284-45d3-bae7-4bcc6068660${i}", "Fixture ciphertext bytes with exact multilingual content தமிழ் हिन्दी")
            val old = transmit(oldTx, oldRx, json, false).second
            val new = transmit(newTx, newRx, json).second
            println("fixture=$i v1=$old v2=$new")
            assertTrue(new <= old)
        }
        println("v1 total including hello=${oldTx.tx.get()} v2 total including hello=${newTx.tx.get()}")
    }

    @Test fun helloAndDeltaResilience() {
        val tx = SessionWire()
        val rx = SessionWire()
        // Send initial hello as legacy frame (v2 = false)
        transmit(tx, rx, hello(), v2 = false)
        // Ensure receiver remembers hello fields so next delta message works
        val msg = message("msg-1", "Testing handshake resilience")
        val received = transmit(tx, rx, msg, v2 = true)
        assertTrue(JSONObject(msg).similar(JSONObject(received.first)))
    }
}
