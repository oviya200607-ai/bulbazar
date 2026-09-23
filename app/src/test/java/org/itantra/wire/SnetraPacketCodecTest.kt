package org.itantra.wire

import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.app.model.SpeechBitrate
import org.itantra.app.transport.MessageCodec
import org.itantra.app.transport.SealedPayload
import org.itantra.app.transport.WireFrame
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.UUID

class SnetraPacketCodecTest {

    @Test
    fun testTamilDistressMessageLosslessRoundTrip() {
        val tamilDistressText = "எனக்கு நெஞ்சு வலி அதிகமாக உள்ளது, உடனடியாக மருத்துவ உதவி தேவை"
        val messageId = UUID.randomUUID().toString()
        val sentAt = System.currentTimeMillis()

        val semantic = SemanticPayload(
            schemaVersion = 1,
            intent = SemanticIntent.MEDICAL_ASSISTANCE,
            confidence = 0.98f,
            entities = mapOf("condition" to "heartattack", "urgency" to "immediate"),
            safetyFlags = setOf("life_safety"),
            compactBytes = 8
        )

        val radioMessage = RadioMessage(
            id = messageId,
            text = tamilDistressText,
            sourceLanguage = "ta",
            targetLanguage = "ta",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = sentAt,
            semantic = semantic,
            recipientId = "rescue-base-01",
            recipientName = "Station Commander"
        )

        val encodedBytes = SnetraPacketCodec.encodeMessage(
            message = radioMessage,
            originId = "phone-sender-tamil",
            originName = "Kavitha",
            hopCount = 0,
            maxHops = 4
        )

        assertTrue("Encoded S-NeTRA packet must have magic bytes", SnetraPacketCodec.isSnetraBinary(encodedBytes))
        val frame = SnetraPacketCodec.decodeFrame(encodedBytes) as WireFrame.Message

        assertEquals("Message ID must match exactly", messageId, frame.packet.id)
        assertEquals("Tamil text must be 100% losslessly preserved", tamilDistressText, frame.packet.text)
        assertEquals("Source language must be Tamil", "ta", frame.packet.sourceLanguage)
        assertEquals("Target language must be Tamil", "ta", frame.packet.targetLanguage)
        assertEquals("Priority must be EMERGENCY", MessagePriority.EMERGENCY, frame.packet.priority)
        assertEquals("Origin ID must match", "phone-sender-tamil", frame.packet.originId)
        assertEquals("Origin Name must match", "Kavitha", frame.packet.originName)
        assertEquals("Recipient ID must match", "rescue-base-01", frame.packet.recipientId)
        assertEquals("Recipient Name must match", "Station Commander", frame.packet.recipientName)
        assertNotNull("Semantic payload must be preserved", frame.packet.semantic)
        assertEquals("Semantic intent must match", SemanticIntent.MEDICAL_ASSISTANCE, frame.packet.semantic?.intent)
    }

    @Test
    fun testMultilingualDistressLosslessRoundTrip() {
        val testPhrases = listOf(
            Triple("en", "I am having a heart attack, I need help immediately", "en"),
            Triple("ta", "எனக்கு மாரடைப்பு ஏற்பட்டுள்ளது எனக்கு உடனடியாக உதவி வேண்டும்", "ta"),
            Triple("hi", "मुझे दिल का दौरा पड़ रहा है मुझे तुरंत मदद चाहिए", "hi"),
            Triple("te", "నాకు గుండెపోటు వచ్చింది నాకు వెంటనే సహాయం కావాలి", "te"),
            Triple("kn", "ನನಗೆ ಹೃದಯಾಘಾತವಾಗಿದೆ ನನಗೆ ತುರ್ತು ಸಹಾಯ ಬೇಕು", "kn"),
            Triple("ml", "എനിക്ക് ഹൃദയാഘാതം ഉണ്ടായി ഉടൻ സഹായം വേണം", "ml")
        )

        for ((srcLang, text, dstLang) in testPhrases) {
            val msgId = UUID.randomUUID().toString()
            val encoded = SnetraPacketCodec.encodeMessage(
                id = msgId,
                text = text,
                sourceLanguage = srcLang,
                targetLanguage = dstLang,
                priority = MessagePriority.EMERGENCY,
                sentAtMs = System.currentTimeMillis(),
                originId = "node-alpha",
                originName = "Responder",
                hopCount = 0,
                maxHops = 3,
                semantic = null,
                recipientId = null,
                recipientName = "Everyone"
            )

            val frame = SnetraPacketCodec.decodeFrame(encoded) as WireFrame.Message
            assertEquals("Lossless text match for $srcLang", text, frame.packet.text)
            assertEquals("Language code preserved for $srcLang", srcLang, frame.packet.sourceLanguage)
        }
    }

    @Test
    fun testUltraLowBitrateOverheadReduction() {
        val tamilDistressText = "எனக்கு நெஞ்சு வலி அதிகமாக உள்ளது, உடனடியாக மருத்துவ உதவி தேவை"
        val messageId = UUID.randomUUID().toString()
        val sentAt = System.currentTimeMillis()

        // S-NeTRA Binary encoding
        val snetraBytes = SnetraPacketCodec.encodeMessage(
            id = messageId,
            text = tamilDistressText,
            sourceLanguage = "ta",
            targetLanguage = "ta",
            priority = MessagePriority.EMERGENCY,
            sentAtMs = sentAt,
            originId = "phone-sender-tamil",
            originName = "Kavitha",
            hopCount = 0,
            maxHops = 4,
            semantic = SemanticPayload(
                schemaVersion = 1,
                intent = SemanticIntent.MEDICAL_ASSISTANCE,
                confidence = 0.98f,
                entities = mapOf("condition" to "heartattack"),
                safetyFlags = setOf("life_safety"),
                compactBytes = 8
            ),
            recipientId = "rescue-base-01",
            recipientName = "Station Commander"
        )

        // Legacy JSON encoding
        val legacyJson = JSONObject().apply {
            put("v", 3)
            put("type", "message")
            put("id", messageId)
            put("text", tamilDistressText)
            put("src", "ta")
            put("dst", "ta")
            put("priority", "EMERGENCY")
            put("sentAt", sentAt)
            put("origin", "phone-sender-tamil")
            put("originName", "Kavitha")
            put("hop", 0)
            put("maxHops", 4)
            put("to", "rescue-base-01")
            put("toName", "Station Commander")
            put("semantic", JSONObject().apply {
                put("schema", 1)
                put("intent", 2)
                put("confidence", 0.98)
                put("entities", JSONObject(mapOf("condition" to "heartattack")))
                put("flags", org.json.JSONArray(listOf("life_safety")))
                put("compactBytes", 8)
            })
        }.toString()

        val jsonBytesCount = legacyJson.toByteArray(Charsets.UTF_8).size

        // 1. Concise distress message: "மாரடைப்பு! உதவி தேவை" (Heart attack! Need help)
        val conciseText = "மாரடைப்பு! உதவி தேவை"
        val conciseSnetra = SnetraPacketCodec.encodeMessage(
            id = UUID.randomUUID().toString(),
            text = conciseText,
            sourceLanguage = "ta",
            targetLanguage = "ta",
            priority = MessagePriority.EMERGENCY,
            sentAtMs = sentAt,
            originId = "node-1",
            originName = "Kavitha",
            hopCount = 0,
            maxHops = 3,
            semantic = null,
            recipientId = null,
            recipientName = "Everyone"
        )
        val conciseSize = conciseSnetra.size
        println("Concise S-NeTRA bytes: $conciseSize B")
        assertTrue("Concise S-NeTRA frame must be < 125 bytes (was $conciseSize B)", conciseSize < 125)

        val snetraBitrate3s = SpeechBitrate.bitsPerSecond(conciseSize.toLong(), 3000)!!
        println("Calculated Bitrate (3s voice): S-NeTRA = ${snetraBitrate3s.toInt()} bps")
        assertTrue("S-NeTRA must achieve low bitrate (< 350 bps, was: $snetraBitrate3s bps)", snetraBitrate3s < 350.0)

        val snetraBitrate5s = SpeechBitrate.bitsPerSecond(conciseSize.toLong(), 5000)!!
        println("Calculated Bitrate (5s voice): S-NeTRA = ${snetraBitrate5s.toInt()} bps")
        assertTrue("S-NeTRA for 5s voice must be < 200 bps", snetraBitrate5s < 200.0)

        // 2. Full detailed sentence comparison with JSON
        val snetraBytesCount = snetraBytes.size
        println("Detailed S-NeTRA bytes: $snetraBytesCount B vs JSON bytes: $jsonBytesCount B")
        assertTrue(
            "S-NeTRA wire size ($snetraBytesCount B) must be significantly smaller than JSON ($jsonBytesCount B)",
            snetraBytesCount < jsonBytesCount / 2
        )
    }

    @Test
    fun testSealedMessageSnetraRoundTrip() {
        val messageId = UUID.randomUUID().toString()
        val senderKey = "04" + "A".repeat(128)
        val iv = Base64.getEncoder().encodeToString(ByteArray(12) { 5 })
        val ciphertext = Base64.getEncoder().encodeToString("Tamil distress encrypted payload".toByteArray(Charsets.UTF_8))
        val payload = SealedPayload(iv = iv, ciphertext = ciphertext)

        val wireString = SnetraPacketCodec.encodeSealedToString(
            id = messageId,
            sentAtMs = System.currentTimeMillis(),
            originId = "sender-node-01",
            recipientId = "receiver-node-01",
            hopCount = 0,
            maxHops = 3,
            senderPublicKey = senderKey,
            payload = payload
        )

        assertTrue("Sealed message must start with prefix", wireString.startsWith(SnetraPacketCodec.PREFIX))

        val decoded = MessageCodec.decodeFrame(wireString) as WireFrame.SealedMessage
        assertEquals("Message ID must match", messageId, decoded.id)
        assertEquals("Sender public key must match", senderKey, decoded.senderPublicKey)
        assertEquals("Origin must match", "sender-node-01", decoded.originId)
        assertEquals("Recipient must match", "receiver-node-01", decoded.recipientId)
        assertEquals("IV must match", iv, decoded.payload.iv)
        assertEquals("Ciphertext must match", ciphertext, decoded.payload.ciphertext)
    }

    @Test
    fun testSessionWireSocketTransmission() {
        val txWire = SessionWire()
        val rxWire = SessionWire()

        val testMessage = RadioMessage(
            id = UUID.randomUUID().toString(),
            text = "Flood rescue required at bridge checkpoint",
            sourceLanguage = "en",
            targetLanguage = "hi",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = System.currentTimeMillis()
        )

        val wireString = MessageCodec.encode(testMessage, originId = "node-1", originName = "Phone 1")
        assertTrue("Wire string must use S-NeTRA format", SnetraPacketCodec.isSnetraPacket(wireString))

        // Transmit across TCP socket mock
        val socketOut = ByteArrayOutputStream()
        val writtenBytes = txWire.write(
            out = DataOutputStream(socketOut),
            legacy = wireString,
            compact = true,
            enabled = true,
            json = wireString
        )

        val receivedRaw = rxWire.read(
            input = DataInputStream(ByteArrayInputStream(socketOut.toByteArray())),
            enabled = true
        )

        assertTrue("Received wire string must be S-NeTRA packet", SnetraPacketCodec.isSnetraPacket(receivedRaw))
        val decoded = MessageCodec.decodeFrame(receivedRaw) as WireFrame.Message
        assertEquals("Decoded text must match perfectly", testMessage.text, decoded.packet.text)
        assertEquals("Decoded message ID must match", testMessage.id, decoded.packet.id)
        assertTrue("Wire TX bytes ($writtenBytes) must be ultra-compact (< 130 bytes, vs ~350 B JSON)", writtenBytes < 130)
    }

    @Test
    fun testControlFramesRoundTrip() {
        val ackWire = MessageCodec.encodeAcknowledgement("msg-test-1234")
        assertTrue(SnetraPacketCodec.isSnetraPacket(ackWire))
        val decodedAck = MessageCodec.decodeFrame(ackWire) as WireFrame.Acknowledgement
        assertEquals("msg-test-1234", decodedAck.messageId)

        val readWire = MessageCodec.encodeReadReceipt("msg-test-5678", 1725960000000L)
        assertTrue(SnetraPacketCodec.isSnetraPacket(readWire))
        val decodedRead = MessageCodec.decodeFrame(readWire) as WireFrame.ReadReceipt
        assertEquals("msg-test-5678", decodedRead.messageId)
        assertEquals(1725960000000L, decodedRead.readAtMs)

        val speechDoneWire = SnetraPacketCodec.encodeSpeechDoneToString("msg-speech-999", 45L, 3200L)
        assertTrue(SnetraPacketCodec.isSnetraPacket(speechDoneWire))
        val decodedDone = MessageCodec.decodeFrame(speechDoneWire) as WireFrame.SpeechCompletion
        assertEquals("msg-speech-999", decodedDone.id)

        val probeWire = MessageCodec.encodeProbe("probe-01", 1725961000000L)
        assertTrue(SnetraPacketCodec.isSnetraPacket(probeWire))
        val decodedProbe = MessageCodec.decodeFrame(probeWire) as WireFrame.Probe
        assertEquals("probe-01", decodedProbe.id)

        val replyWire = MessageCodec.encodeProbeReply("probe-01", 1725961000500L)
        assertTrue(SnetraPacketCodec.isSnetraPacket(replyWire))
        val decodedReply = MessageCodec.decodeFrame(replyWire) as WireFrame.ProbeReply
        assertEquals("probe-01", decodedReply.id)
    }

    @Test
    fun testLegacyJsonBackwardCompatibility() {
        // Ensure older devices sending legacy JSON can still be decoded without crashing
        val legacyJson = JSONObject().apply {
            put("v", 3)
            put("type", "message")
            put("id", "legacy-id-001")
            put("text", "Legacy distress message from older app version")
            put("src", "en")
            put("dst", "ta")
            put("priority", "NORMAL")
            put("sentAt", 1725960000000L)
            put("origin", "older-phone")
            put("originName", "Older Client")
        }.toString()

        val decoded = MessageCodec.decodeFrame(legacyJson) as WireFrame.Message
        assertEquals("legacy-id-001", decoded.packet.id)
        assertEquals("Legacy distress message from older app version", decoded.packet.text)
        assertEquals("older-phone", decoded.packet.originId)
    }

    @Test
    fun testSealedMessageEndToEndWithNodeCrypto() {
        val cryptoSender = org.itantra.app.transport.NodeCrypto()
        val cryptoRecipient = org.itantra.app.transport.NodeCrypto()

        val msg = RadioMessage(
            id = UUID.randomUUID().toString(),
            text = "Hello! Can you hear me over Wi-Fi Direct?",
            sourceLanguage = "en",
            targetLanguage = "hi",
            priority = MessagePriority.NORMAL,
            direction = MessageDirection.SENT,
            sentAtMs = System.currentTimeMillis(),
            recipientId = "recipient-phone-id",
            recipientName = "OnePlus CPH2467"
        )

        // Test with binarySpeech = true (the case that previously threw JSONException)
        val wireSealed = MessageCodec.encodeSealed(
            message = msg,
            originId = "sender-phone-id",
            originName = "realme RMX3998",
            recipientPublicKey = cryptoRecipient.publicKey,
            crypto = cryptoSender,
            maxHops = 4,
            binarySpeech = true,
            stcts = false
        )

        assertTrue("Must be S-NeTRA wire packet", SnetraPacketCodec.isSnetraPacket(wireSealed))

        // Recipient receives wire frame
        val frame = MessageCodec.decodeFrame(wireSealed) as WireFrame.SealedMessage
        assertEquals(msg.id, frame.id)
        assertEquals("sender-phone-id", frame.originId)
        assertEquals("recipient-phone-id", frame.recipientId)

        // Recipient opens the sealed envelope
        val opened = MessageCodec.open(frame, cryptoRecipient)
        assertEquals(msg.id, opened.packet.id)
        assertEquals(msg.text, opened.packet.text)
        assertEquals("sender-phone-id", opened.packet.originId)
        assertEquals("realme RMX3998", opened.packet.originName)

        // Recipient sends ACK back
        val ackWire = MessageCodec.encodeAcknowledgement(opened.packet.id)
        val ackFrame = MessageCodec.decodeFrame(ackWire) as WireFrame.Acknowledgement
        assertEquals(msg.id, ackFrame.messageId)

        // Test with binarySpeech = false as well
        val wireSealedLegacy = MessageCodec.encodeSealed(
            message = msg,
            originId = "sender-phone-id",
            originName = "realme RMX3998",
            recipientPublicKey = cryptoRecipient.publicKey,
            crypto = cryptoSender,
            maxHops = 4,
            binarySpeech = false,
            stcts = false
        )
        val frameLegacy = MessageCodec.decodeFrame(wireSealedLegacy) as WireFrame.SealedMessage
        val openedLegacy = MessageCodec.open(frameLegacy, cryptoRecipient)
        assertEquals(msg.text, openedLegacy.packet.text)
    }

    @Test
    fun testBinarySpeechPayloadDirectSnetraSupport() {
        val msg = RadioMessage(
            id = UUID.randomUUID().toString(),
            text = "Testing binary speech direct packing",
            sourceLanguage = "en",
            targetLanguage = "ta",
            priority = MessagePriority.NORMAL,
            direction = MessageDirection.SENT
        )
        val snetraString = SnetraPacketCodec.encodeMessageToString(msg, "origin-1", "Name 1")
        assertTrue(SnetraPacketCodec.isSnetraPacket(snetraString))

        // Encode via BinarySpeechPayload
        val packedBytes = BinarySpeechPayload.encode(snetraString, enabled = true)
        assertTrue("Packed bytes must be S-NeTRA binary", SnetraPacketCodec.isSnetraBinary(packedBytes))

        // Decode via BinarySpeechPayload
        val unpackedString = BinarySpeechPayload.decode(packedBytes)
        assertEquals(snetraString, unpackedString)
    }
}
