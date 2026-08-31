package org.itantra.app.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerSessionIndexTest {
    @Test
    fun `newer socket replaces older socket for the same phone`() {
        val index = PeerSessionIndex<Any>()
        val oldSocket = Any()
        val newSocket = Any()

        assertTrue(index.claim("phone-a", oldSocket, order = 1).accepted)
        val replacement = index.claim("phone-a", newSocket, order = 2)

        assertTrue(replacement.accepted)
        assertSame(oldSocket, replacement.displaced)
        assertEquals(listOf(newSocket), index.values())
    }

    @Test
    fun `delayed hello from older socket cannot reclaim phone identity`() {
        val index = PeerSessionIndex<Any>()
        val oldSocket = Any()
        val newSocket = Any()

        index.claim("phone-a", newSocket, order = 2)
        val stale = index.claim("phone-a", oldSocket, order = 1)

        assertFalse(stale.accepted)
        assertNull(stale.displaced)
        assertEquals(listOf(newSocket), index.values())
    }

    @Test
    fun `different phones remain independent and removal is identity safe`() {
        val index = PeerSessionIndex<Any>()
        val phoneA = Any()
        val phoneB = Any()
        val staleA = Any()

        index.claim("phone-a", phoneA, order = 2)
        index.claim("phone-b", phoneB, order = 3)

        assertFalse(index.remove("phone-a", staleA))
        assertEquals(2, index.values().size)
        assertTrue(index.remove("phone-a", phoneA))
        assertEquals(listOf(phoneB), index.values())
    }
}
