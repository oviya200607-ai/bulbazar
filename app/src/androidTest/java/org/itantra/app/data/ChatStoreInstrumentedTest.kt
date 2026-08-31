package org.itantra.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.RadioMessage
import org.itantra.app.transport.DirectContact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatStoreInstrumentedTest {
    @Test
    fun contactMessageUnreadAndDeliverySurviveStoreReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("itantra-chats.db")
        val store = ChatStore(context)
        try {
            store.upsertContact(DirectContact("node-b", "Rescue B", "hi", connected = true, publicKey = "key"))
            store.saveMessage(RadioMessage(
                id = "persisted-message",
                text = "Need medical support",
                sourceLanguage = "en",
                targetLanguage = "hi",
                direction = MessageDirection.RECEIVED,
                state = DeliveryState.ACKNOWLEDGED,
                senderId = "node-b",
                senderName = "Rescue B",
            ))
        } finally { store.close() }

        val reopened = ChatStore(context)
        try {
            assertEquals("Rescue B", reopened.loadContacts().single().name)
            assertEquals("Need medical support", reopened.loadMessages().single().text)
            val readIds = reopened.markConversationRead("node-b", 7_000L)
            assertEquals(listOf("persisted-message"), readIds)
            assertTrue(reopened.loadMessages().single().readAtMs != null)
            assertFalse(reopened.markConversationRead("node-b", 8_000L).isNotEmpty())
        } finally { reopened.close() }
        context.deleteDatabase("itantra-chats.db")
    }
}
