package org.itantra.app.transport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueServiceIdentityTest {
    @Test
    fun `accepts iTantra rescue service identity`() {
        assertTrue(RescueServiceIdentity.matchesService("iTantraRescue-a1b2", "_itantra._tcp.local."))
        assertTrue(RescueServiceIdentity.matchesService("iTantraNode", "_itantra._tcp.local."))
        assertTrue(
            RescueServiceIdentity.matchesTxtRecord(
                "iTantraRescue-a1b2._itantra._tcp.local.",
                mapOf("role" to "rescue-station", "protocol" to "itantra-v1"),
            )
        )
        assertTrue(
            RescueServiceIdentity.matchesTxtRecord(
                "iTantraNode._itantra._tcp.local.",
                mapOf("app" to "itantra", "nodeId" to "node123", "name" to "Oppo Phone"),
            )
        )
    }

    @Test
    fun `rejects unrelated or incomplete services`() {
        assertFalse(RescueServiceIdentity.matchesService("WirelessPrinter", "_ipp._tcp.local."))
        assertFalse(
            RescueServiceIdentity.matchesTxtRecord(
                "Other._itantra._tcp.local.",
                mapOf("role" to "rescue-station", "protocol" to "other"),
            )
        )
    }
}
