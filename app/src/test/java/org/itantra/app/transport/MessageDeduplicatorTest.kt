package org.itantra.app.transport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDeduplicatorTest {
    @Test
    fun rejectsARepeatedMessageId() {
        val deduplicator = MessageDeduplicator()

        assertTrue(deduplicator.markIfNew("packet-1"))
        assertFalse(deduplicator.markIfNew("packet-1"))
    }

    @Test
    fun evictsTheOldestIdAtCapacity() {
        val deduplicator = MessageDeduplicator(capacity = 2)

        assertTrue(deduplicator.markIfNew("packet-1"))
        assertTrue(deduplicator.markIfNew("packet-2"))
        assertTrue(deduplicator.markIfNew("packet-3"))
        assertTrue(deduplicator.markIfNew("packet-1"))
    }
}
