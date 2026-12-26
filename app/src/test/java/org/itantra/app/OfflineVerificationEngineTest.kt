package org.itantra.app

import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.verification.OfflineVerificationEngine
import org.itantra.app.verification.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class OfflineVerificationEngineTest {

    @Test
    fun testScenario1_PlaceOnly_Suspicious() {
        val msg = RadioMessage(
            id = "msg1",
            text = "Adayar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = System.currentTimeMillis()
        )
        val result = OfflineVerificationEngine.verify(msg, listOf(msg))
        assertNotNull(result)
        assertEquals(VerificationStatus.SUSPICIOUS, result?.status)
    }

    @Test
    fun testScenario2_IssueOnly_Suspicious() {
        val msg = RadioMessage(
            id = "msg2",
            text = "Severe flood water rising",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = System.currentTimeMillis()
        )
        val result = OfflineVerificationEngine.verify(msg, listOf(msg))
        assertNotNull(result)
        assertEquals(VerificationStatus.SUSPICIOUS, result?.status)
    }

    @Test
    fun testScenario3_P2PVerified_PhotoAndText_DirectCaption() {
        val msg = RadioMessage(
            id = "msg3",
            text = "?? Photo: Flood is there in Adayar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            imageUri = "file:///sdcard/photo.jpg",
            sentAtMs = System.currentTimeMillis()
        )
        val result = OfflineVerificationEngine.verify(msg, listOf(msg))
        assertNotNull(result)
        assertEquals(VerificationStatus.CREDIBLE, result?.status)
    }

    @Test
    fun testScenario3_P2PVerified_PhotoAndSeparateText_BothVerified() {
        val now = System.currentTimeMillis()
        val textMsg = RadioMessage(
            id = "msg_text",
            text = "Flood is there in Adayar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = now - 2000
        )
        val photoMsg = RadioMessage(
            id = "msg_photo",
            text = "?? Photo",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            imageUri = "file:///sdcard/recv_photo.jpg",
            sentAtMs = now
        )
        val messages = listOf(textMsg, photoMsg)
        val textResult = OfflineVerificationEngine.verify(textMsg, messages)
        val photoResult = OfflineVerificationEngine.verify(photoMsg, messages)

        assertNotNull(textResult)
        assertNotNull(photoResult)
        assertEquals("Text message must be VERIFIED with accompanying photo", VerificationStatus.CREDIBLE, textResult?.status)
        assertEquals("Photo message must be VERIFIED paired with situation report", VerificationStatus.CREDIBLE, photoResult?.status)
    }

    @Test
    fun testScenario3_PhotoOnlyWithoutContext_Suspicious() {
        val now = System.currentTimeMillis()
        val photoMsg = RadioMessage(
            id = "msg_photo_lonely",
            text = "?? Photo",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "node2",
            recipientName = "Phone 2",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            imageUri = "file:///sdcard/recv_photo.jpg",
            sentAtMs = now
        )
        val result = OfflineVerificationEngine.verify(photoMsg, listOf(photoMsg))
        assertNotNull(result)
        assertEquals("Photo without situation or location must be SUSPICIOUS", VerificationStatus.SUSPICIOUS, result?.status)
    }

    @Test
    fun testScenario4_Broadcast1stPhone_Unverified() {
        val msg = RadioMessage(
            id = "msg4",
            text = "Flood is there in Adayar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "*",
            recipientName = "Everyone",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = System.currentTimeMillis()
        )
        val result = OfflineVerificationEngine.verify(msg, listOf(msg))
        assertNotNull(result)
        assertEquals(VerificationStatus.UNVERIFIED, result?.status)
    }

    @Test
    fun testScenario5_Broadcast2ndPhone_Corroborated() {
        val now = System.currentTimeMillis()
        val msg1 = RadioMessage(
            id = "msg1",
            text = "Flood is there in Adayar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node1",
            senderName = "Phone 1",
            recipientId = "*",
            recipientName = "Everyone",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = now - 5000
        )
        val msg2 = RadioMessage(
            id = "msg2",
            text = "I got stuck in flood in adyar",
            sourceLanguage = "en",
            targetLanguage = "en",
            senderId = "node2",
            senderName = "Phone 2",
            recipientId = "*",
            recipientName = "Everyone",
            direction = MessageDirection.RECEIVED,
            priority = MessagePriority.NORMAL,
            sentAtMs = now
        )
        val messages = listOf(msg1, msg2)
        val result1 = OfflineVerificationEngine.verify(msg1, messages)
        val result2 = OfflineVerificationEngine.verify(msg2, messages)

        assertNotNull(result1)
        assertNotNull(result2)
        assertEquals(VerificationStatus.CORROBORATED, result1?.status)
        assertEquals(VerificationStatus.CORROBORATED, result2?.status)
    }
}
