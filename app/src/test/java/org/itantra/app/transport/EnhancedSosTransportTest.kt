package org.itantra.app.transport

import org.itantra.app.model.EmergencyPresets
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.app.semantic.SemanticCompactCodec
import org.itantra.wire.SnetraPacketCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class EnhancedSosTransportTest {

    @Test
    fun testDistanceFormatting() {
        assertEquals("245 m", RescueLocation.formatDistance(245f))
        assertEquals("0 m", RescueLocation.formatDistance(0f))
        assertEquals("999 m", RescueLocation.formatDistance(999f))
        assertEquals("1.00 km", RescueLocation.formatDistance(1000f))
        assertEquals("1.82 km", RescueLocation.formatDistance(1820f))
        assertEquals("12.50 km", RescueLocation.formatDistance(12500f))
    }

    @Test
    fun testSemanticCompactCodecWithLocationAndBattery() {
        val payload = SemanticPayload(
            intent = SemanticIntent.GENERAL_ASSISTANCE,
            confidence = 0.95f,
            entities = mapOf(
                "latitude" to "12.971598",
                "longitude" to "77.594562",
                "accuracy" to "8",
                "locationAt" to "1727683200000",
                "battery" to "73",
                "isLastKnown" to "false"
            ),
            safetyFlags = setOf("VERIFY_NUMBER")
        )

        val encoded = SemanticCompactCodec.encode(payload)
        assertTrue("Encoded compact binary must be compact (< 70 bytes)", encoded.size < 70)

        val decoded = SemanticCompactCodec.decode(encoded)
        assertEquals(SemanticIntent.GENERAL_ASSISTANCE, decoded.intent)
        assertEquals("12.971598", decoded.entities["latitude"])
        assertEquals("77.594562", decoded.entities["longitude"])
        assertEquals("8", decoded.entities["accuracy"])
        assertEquals("1727683200000", decoded.entities["locationAt"])
        assertEquals("73", decoded.entities["battery"])
        assertEquals("false", decoded.entities["isLastKnown"])
    }

    @Test
    fun testSnetraPacketLosslessRoundtripWithSosTelemetry() {
        val semantic = SemanticPayload(
            intent = SemanticIntent.GENERAL_ASSISTANCE,
            confidence = 0.96f,
            entities = mapOf(
                "latitude" to "13.082680",
                "longitude" to "80.270718",
                "accuracy" to "6",
                "locationAt" to "1727683200000",
                "battery" to "88"
            )
        )

        val message = RadioMessage(
            id = UUID.randomUUID().toString(),
            text = "EMERGENCY SOS: I AM IN DANGER. Immediate rescue required.",
            sourceLanguage = "en",
            targetLanguage = "en",
            priority = MessagePriority.EMERGENCY,
            direction = org.itantra.app.model.MessageDirection.SENT,
            semantic = semantic,
            recipientId = null,
            recipientName = "Everyone",
            senderId = "node-alpha",
            senderName = "Survivor Phone"
        )

        val wireString = SnetraPacketCodec.encodeMessageToString(
            message = message,
            originId = "node-alpha",
            originName = "Survivor Phone",
            hopCount = 0,
            maxHops = 4
        )

        assertTrue("S-NeTRA packet must start with prefix", SnetraPacketCodec.isSnetraPacket(wireString))

        val decodedFrame = SnetraPacketCodec.decodeFrame(wireString) as WireFrame.Message
        val packet = decodedFrame.packet

        assertEquals(message.id, packet.id)
        assertEquals(message.text, packet.text)
        assertEquals(MessagePriority.EMERGENCY, packet.priority)
        assertNotNull(packet.semantic)
        assertEquals("13.082680", packet.semantic?.entities?.get("latitude"))
        assertEquals("80.270718", packet.semantic?.entities?.get("longitude"))
        assertEquals("6", packet.semantic?.entities?.get("accuracy"))
        assertEquals("88", packet.semantic?.entities?.get("battery"))
    }

    @Test
    fun testAllEnhancedSosPresetsFitInLoraFrame() {
        // Every emergency preset with full location & battery telemetry MUST remain <= 255 bytes
        val testTelemetry = mapOf(
            "latitude" to "28.613939",
            "longitude" to "77.209021",
            "accuracy" to "9",
            "locationAt" to "1727683200000",
            "battery" to "73"
        )

        for (preset in EmergencyPresets) {
            val text = preset.text
            val semantic = SemanticPayload(
                intent = SemanticIntent.GENERAL_ASSISTANCE,
                confidence = 0.95f,
                entities = testTelemetry
            )

            val radioMessage = RadioMessage(
                id = UUID.randomUUID().toString(),
                text = text,
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.EMERGENCY,
                direction = org.itantra.app.model.MessageDirection.SENT,
                semantic = semantic,
                recipientName = ""
            )

            val wireString = SnetraPacketCodec.encodeMessageToString(
                message = radioMessage,
                originId = "node-77",
                originName = "iTantra 2a",
                hopCount = 0,
                maxHops = 4
            )

            val wireBytes = wireString.toByteArray(Charsets.UTF_8)
            println("Enhanced SOS '${preset.title}': ${wireBytes.size} bytes")
            assertTrue(
                "Enhanced SOS '${preset.title}' wire packet must be <= 255 bytes for SX1262 LoRa. Actual: ${wireBytes.size} bytes",
                wireBytes.size <= 255
            )
        }
    }
}
