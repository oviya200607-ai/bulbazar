package org.itantra.app.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.semantic.SemanticEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageCodecInstrumentedTest {
    @Test
    fun v3PacketKeepsRelayAndRecipientMetadataAcrossAHop() {
        val message = RadioMessage(
            id = "mesh-packet-1",
            text = "सहायता आवश्यक है",
            sourceLanguage = "hi",
            targetLanguage = "hi",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = 1234L,
            semantic = SemanticEngine.analyze("तीन घायल लोगों के लिए चिकित्सा सहायता चाहिए", MessagePriority.EMERGENCY),
            recipientId = "node-b",
            recipientName = "Pixel B",
        )

        val firstFrame = MessageCodec.decodeFrame(
            MessageCodec.encode(message, originId = "node-a", originName = "Phone A", maxHops = 4),
        ) as WireFrame.Message
        val relayedFrame = MessageCodec.decodeFrame(
            MessageCodec.encode(firstFrame.packet, hopCount = firstFrame.packet.hopCount + 1),
        ) as WireFrame.Message

        assertEquals("mesh-packet-1", relayedFrame.packet.id)
        assertEquals("node-a", relayedFrame.packet.originId)
        assertEquals("Phone A", relayedFrame.packet.originName)
        assertEquals(1, relayedFrame.packet.hopCount)
        assertEquals(4, relayedFrame.packet.maxHops)
        assertEquals(MessagePriority.EMERGENCY, relayedFrame.packet.priority)
        assertEquals("node-b", relayedFrame.packet.recipientId)
        assertEquals("Pixel B", relayedFrame.packet.recipientName)
        assertEquals("MEDICAL_ASSISTANCE", relayedFrame.packet.semantic?.intent?.name)
        assertEquals("3", relayedFrame.packet.semantic?.entities?.get("people"))
        assertTrue((relayedFrame.packet.semantic?.compactBytes ?: 0) > 0)
        assertTrue(relayedFrame.packet.packetBytes > message.text.toByteArray().size)
    }

    @Test
    fun contactHandshakeAndDirectoryRoundTripAllLanguages() {
        val hello = MessageCodec.decodeFrame(
            MessageCodec.encodeHello("node-b", "Rescue Phone B", "ta"),
        ) as WireFrame.Hello
        assertEquals("node-b", hello.nodeId)
        assertEquals("Rescue Phone B", hello.name)
        assertEquals("ta", hello.languageCode)

        val contacts = listOf(
            DirectContact("node-a", "Phone A", "hi"),
            DirectContact("node-b", "Phone B", "ta"),
            DirectContact("node-c", "Phone C", "bn"),
        )
        val directory = MessageCodec.decodeFrame(MessageCodec.encodeDirectory(contacts)) as WireFrame.Directory
        assertEquals(contacts, directory.contacts)
    }

    @Test
    fun diagnosticProbeKeepsItsIdentityAndTimestamp() {
        val sentAt = 1_787_670_001_234L
        val probe = MessageCodec.decodeFrame(MessageCodec.encodeProbe("probe-1", sentAt)) as WireFrame.Probe
        assertEquals("probe-1", probe.id)
        assertEquals(sentAt, probe.sentAtMs)

        val reply = MessageCodec.decodeFrame(MessageCodec.encodeProbeReply(probe.id, probe.sentAtMs)) as WireFrame.ProbeReply
        assertEquals(probe.id, reply.id)
        assertEquals(probe.sentAtMs, reply.sentAtMs)
    }

    @Test
    fun readReceiptKeepsMessageIdentityAndReadTime() {
        val receipt = MessageCodec.decodeFrame(MessageCodec.encodeReadReceipt("message-9", 8_765L)) as WireFrame.ReadReceipt
        assertEquals("message-9", receipt.messageId)
        assertEquals(8_765L, receipt.readAtMs)
    }

    @Test
    fun repeatedPrivateMessagesRemainAddressedAndDecodable() {
        repeat(100) { index ->
            val message = RadioMessage(
                id = "stress-$index",
                text = "message $index",
                sourceLanguage = "en",
                targetLanguage = "hi",
                direction = MessageDirection.SENT,
                recipientId = "node-b",
                recipientName = "Phone B",
            )
            val packet = (MessageCodec.decodeFrame(
                MessageCodec.encode(message, originId = "node-a", originName = "Phone A"),
            ) as WireFrame.Message).packet
            assertEquals("stress-$index", packet.id)
            assertEquals("node-b", packet.recipientId)
            assertEquals("Phone A", packet.originName)
        }
    }

    @Test
    fun sealedPrivatePacketSurvivesAnOpaqueRelayHopAndOnlyRecipientCanOpenIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sender = NodeCrypto(context, "test-sender")
        val recipient = NodeCrypto(context, "test-recipient")
        val stranger = NodeCrypto(context, "test-stranger")
        val message = RadioMessage(
            id = "sealed-1",
            text = "Medical help needed at sector seven",
            sourceLanguage = "en",
            targetLanguage = "hi",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = 9_000L,
            recipientId = "node-d",
            recipientName = "Phone D",
        )

        val sealed = MessageCodec.decodeFrame(
            MessageCodec.encodeSealed(message, "node-a", "Phone A", recipient.publicKey, sender),
        ) as WireFrame.SealedMessage
        val relayed = MessageCodec.decodeFrame(MessageCodec.encode(sealed, 1)) as WireFrame.SealedMessage

        assertEquals(1, relayed.hopCount)
        assertTrue(relayed.payload.ciphertext.contains("Medical help").not())
        assertEquals(message.text, MessageCodec.open(relayed, recipient).packet.text)
        assertTrue(runCatching { MessageCodec.open(relayed, stranger) }.isFailure)
    }
}
