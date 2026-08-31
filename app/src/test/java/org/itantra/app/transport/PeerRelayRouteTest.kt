package org.itantra.app.transport

import org.junit.Assert.assertEquals
import org.junit.Test

class PeerRelayRouteTest {
    private data class Session(val connectionId: String, val nodeId: String)

    private val sessions = listOf(
        Session("socket-a", "phone-a"),
        Session("socket-b", "phone-b"),
        Session("socket-c", "phone-c"),
        Session("socket-d", "phone-d"),
    )

    @Test
    fun `global message reaches every other phone`() {
        val recipients = select(source = "socket-b", recipient = null)

        assertEquals(listOf("phone-a", "phone-c", "phone-d"), recipients)
    }

    @Test
    fun `private message reaches only its selected phone`() {
        val recipients = select(source = "socket-b", recipient = "phone-d")

        assertEquals(listOf("phone-d"), recipients)
    }

    @Test
    fun `private message is not echoed when sender selects itself`() {
        val recipients = select(source = "socket-b", recipient = "phone-b")

        assertEquals(emptyList<String>(), recipients)
    }

    private fun select(source: String, recipient: String?): List<String> = PeerRelayRoute.select(
        candidates = sessions,
        sourceConnectionId = source,
        recipientNodeId = recipient,
        connectionId = { it.connectionId },
        nodeId = { it.nodeId },
    ).map { it.nodeId }
}
