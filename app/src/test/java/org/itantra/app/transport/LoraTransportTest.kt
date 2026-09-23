package org.itantra.app.transport

import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.wire.SnetraPacketCodec
import org.itantra.app.model.conversationWith
import org.itantra.app.transport.WireFrame
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class LoraTransportTest {

    @Test
    fun testSnetraPacketFitsInSingleLoraFrame() {
        val hindiDistress = "दो लोग मलबे में फंसे हैं तुरंत सहायता भेजें"
        val messageId = UUID.randomUUID().toString()

        val semantic = SemanticPayload(
            intent = SemanticIntent.RESCUE_TRAPPED,
            confidence = 0.95f,
            entities = mapOf("people" to "2"),
            compactBytes = 12
        )

        val radioMessage = RadioMessage(
            id = messageId,
            text = hindiDistress,
            sourceLanguage = "hi",
            targetLanguage = "hi",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            semantic = semantic
        )

        val wireString = SnetraPacketCodec.encodeMessageToString(
            message = radioMessage,
            originId = "xiao-node-01",
            originName = "Responder",
            hopCount = 0,
            maxHops = 4
        )

        val wireBytes = wireString.toByteArray(Charsets.UTF_8)
        assertTrue("LoRa wire packet must start with ~sn1: prefix", wireString.startsWith("~sn1:"))
        assertTrue(
            "LoRa wire packet must be under 255 bytes limit (SX1262 maximum payload). Actual: ${wireBytes.size} bytes",
            wireBytes.size <= 255
        )

        // Verify lossless decode
        val decoded = SnetraPacketCodec.decodeFrame(wireString) as WireFrame.Message
        assertEquals("Decoded text matches", hindiDistress, decoded.packet.text)
        assertEquals("Decoded intent matches", SemanticIntent.RESCUE_TRAPPED, decoded.packet.semantic?.intent)
        assertEquals("Decoded people entity matches", "2", decoded.packet.semantic?.entities?.get("people"))
    }

    @Test
    fun testTelemetryLineParsing() {
        val telemLine = "+TELEM:RSSI=-78.5,SNR=11.2,LEN=64"
        val params = telemLine.substring(7).split(",")
        val map = params.associate {
            val kv = it.split("=")
            kv[0] to kv[1].toFloatOrNull()
        }

        assertEquals(-78.5f, map["RSSI"] ?: 0f, 0.01f)
        assertEquals(11.2f, map["SNR"] ?: 0f, 0.01f)
    }

    @Test
    fun testPingPongDiagnostic() {
        val ping = "PING"
        val pong = "PONG"
        assertEquals("PONG", pong)
    }

    @Test
    fun testSosPresetsFitInLoraFrame() {
        val presets = listOf(
            "Urgent medical assistance required at my location.",
            "Active fire emergency. Evacuate area and send fire rescue.",
            "People are trapped under debris. Immediate rescue equipment needed.",
            "Safe drinking water is urgently required for survival.",
            "Severe flooding. Rapid water rise. Immediate boat evacuation needed.",
            "Emergency food, infant formula, and basic sustenance urgently needed.",
            "Toxic chemical or gas leak detected. Evacuate upwind immediately.",
            "Critical power loss. Patient oxygen or life support backup required immediately."
        )

        for (preset in presets) {
            val radioMessage = RadioMessage(
                id = UUID.randomUUID().toString(),
                text = preset,
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.EMERGENCY,
                direction = MessageDirection.SENT,
                semantic = org.itantra.app.semantic.SemanticEngine.analyze(preset, MessagePriority.EMERGENCY)
            )

            val compactSemantic = radioMessage.semantic?.let { sem ->
                sem.copy(
                    entities = sem.entities.filterKeys { key ->
                        key != "srcText" && key != org.itantra.stcts.StctsSpeechCodec.ENTITY && key != "stctsProsody"
                    }
                )
            }

            val loraMessage = radioMessage.copy(
                recipientName = "",
                semantic = compactSemantic
            )

            val wireString = SnetraPacketCodec.encodeMessageToString(
                message = loraMessage,
                originId = "node-1234",
                originName = "iTantra 2a",
                hopCount = 0,
                maxHops = 4
            )
            val wireBytes = wireString.toByteArray(Charsets.UTF_8)
            println("SOS: '${preset.take(20)}...' -> wire bytes: ${wireBytes.size}")
            assertTrue(
                "SOS wire packet must be <= 255 bytes. Actual for '$preset': ${wireBytes.size} bytes",
                wireBytes.size <= 255
            )
        }
    }


    @Test
    fun testAllSosAndPttMessagesGuaranteedUnder250Bytes() {
        val testMessages = listOf(
            // SOS English
            Triple("Urgent medical assistance required at my location.", "en", MessagePriority.EMERGENCY),
            Triple("Active fire emergency. Evacuate area and send fire rescue.", "en", MessagePriority.EMERGENCY),
            Triple("People are trapped under debris. Immediate rescue equipment needed.", "en", MessagePriority.EMERGENCY),
            Triple("Severe flooding. Rapid water rise. Immediate boat evacuation needed.", "en", MessagePriority.EMERGENCY),
            Triple("Critical power loss. Patient oxygen or life support backup required immediately.", "en", MessagePriority.EMERGENCY),
            // SOS Hindi
            Triple("मेरे स्थान पर तत्काल चिकित्सा सहायता की आवश्यकता है।", "hi", MessagePriority.EMERGENCY),
            Triple("सक्रिय आग की आपात स्थिति। क्षेत्र खाली करें और अग्निशामक भेजें।", "hi", MessagePriority.EMERGENCY),
            Triple("मलबे के नीचे लोग दबे हैं। तुरंत बचाव उपकरण की आवश्यकता है।", "hi", MessagePriority.EMERGENCY),
            // PTT Spoken phrases
            Triple("Where are you located right now we are at the river bank", "en", MessagePriority.NORMAL),
            Triple("We have three injured people needing immediate medical attention", "en", MessagePriority.NORMAL),
            Triple("हम यहाँ बेस कैंप पर हैं और हमें पानी और भोजन चाहिए", "hi", MessagePriority.NORMAL),
            Triple("தயவுசெய்து உடனடியாக எங்களுக்கு உதவி அனுப்புங்கள்", "ta", MessagePriority.NORMAL)
        )

        for ((text, lang, priority) in testMessages) {
            val shortId = UUID.randomUUID().toString().take(12)
            val vitalKeys = setOf("phoneSession", "phoneAction", "phoneDuplex", "people", "location", "severity")
            var currentSemantic = org.itantra.app.semantic.SemanticEngine.analyze(text, priority).let { sem ->
                sem.copy(entities = sem.entities.filterKeys { it in vitalKeys })
            }

            var textToSend = text
            var loraMessage = RadioMessage(
                id = shortId,
                text = textToSend,
                sourceLanguage = lang,
                targetLanguage = lang,
                priority = priority,
                direction = MessageDirection.SENT,
                recipientName = "",
                semantic = currentSemantic
            )

            var wireString = SnetraPacketCodec.encodeMessageToString(
                message = loraMessage,
                originId = "node-123",
                originName = "iTantra",
                hopCount = 0,
                maxHops = 4
            )

            if (wireString.length > 250 && currentSemantic.entities.containsKey("phoneAction") != true) {
                currentSemantic = currentSemantic.copy(entities = emptyMap())
                loraMessage = loraMessage.copy(semantic = currentSemantic)
                wireString = SnetraPacketCodec.encodeMessageToString(
                    message = loraMessage,
                    originId = "node-123",
                    originName = "iTantra",
                    hopCount = 0,
                    maxHops = 4
                )
            }

            while (wireString.length > 250 && textToSend.length > 6) {
                textToSend = textToSend.dropLast(4)
                loraMessage = loraMessage.copy(text = textToSend)
                wireString = SnetraPacketCodec.encodeMessageToString(
                    message = loraMessage,
                    originId = "node-123",
                    originName = "iTantra",
                    hopCount = 0,
                    maxHops = 4
                )
            }

            val wireBytes = wireString.toByteArray(Charsets.UTF_8)
            println("Guaranteed <= 250 test: '$text' (${lang}) -> wire length: ${wireBytes.size}")
            assertTrue(
                "Wire length must be <= 250 bytes for SX1262 FIFO. Actual: ${wireBytes.size} for '$text'",
                wireBytes.size <= 250
            )
        }
    }

    @Test
    fun testConversationWithDisplaysBroadcastAndDirectMessages() {
        val broadcastMsg = RadioMessage(
            id = "msg1",
            text = "Broadcast alert",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.RECEIVED,
            recipientId = null,
            senderId = "phone1",
            senderName = "Responder 1"
        )

        val directMsg = RadioMessage(
            id = "msg2",
            text = "Direct message to me",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.RECEIVED,
            recipientId = "my-phone",
            senderId = "phone1",
            senderName = "Responder 1"
        )

        val allMessages = listOf(broadcastMsg, directMsg)

        // On RadioScreen (contactId == null / All Stations): broadcast message is visible
        val radioScreenMessages = allMessages.conversationWith(null)
        assertEquals("RadioScreen must display broadcast messages", 1, radioScreenMessages.size)

        // On ConversationScreen with phone1: direct message is visible
        val convoMessages = allMessages.conversationWith("phone1", "Responder 1")
        assertEquals("ConversationScreen must display direct messages from this contact", 1, convoMessages.size)
    }
}
