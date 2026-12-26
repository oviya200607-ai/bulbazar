package org.itantra.app.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescuePeerSelectorTest {
    @Test
    fun `active group owner outranks another visible group member`() {
        val sonyMember = DirectPeer("G2199_17df", "sony", DirectPeerState.AVAILABLE)
        val narzoOwner = DirectPeer("Narzo Relay", "narzo", DirectPeerState.AVAILABLE, isGroupOwner = true)

        val selected = RescuePeerSelector.rank(listOf(sonyMember, narzoOwner), null, false).first()

        assertEquals("narzo", selected.address)
    }

    @Test
    fun `group owner remains preferred over a previously trusted member`() {
        val trustedMember = DirectPeer("Old Phone", "member", DirectPeerState.CONNECTED)
        val owner = DirectPeer("Rescue Station", "owner", DirectPeerState.AVAILABLE, isGroupOwner = true)

        val selected = RescuePeerSelector.rank(listOf(trustedMember, owner), "Old Phone", true).first()

        assertEquals("owner", selected.address)
    }

    @Test
    fun `relay name remains fallback when no owner bit is available`() {
        val phone = DirectPeer("Nearby Phone", "phone", DirectPeerState.AVAILABLE)
        val relay = DirectPeer("Emergency Relay", "relay", DirectPeerState.AVAILABLE)

        val selected = RescuePeerSelector.rank(listOf(phone, relay), null, false).first()

        assertEquals("relay", selected.address)
    }

    @Test
    fun `verified rescue service outranks an unrelated group owner`() {
        val unrelatedOwner = DirectPeer("Nearby TV", "tv", DirectPeerState.AVAILABLE, isGroupOwner = true)
        val verifiedStation = DirectPeer("Narzo 70x", "narzo", DirectPeerState.AVAILABLE)

        val selected = RescuePeerSelector.rank(
            listOf(unrelatedOwner, verifiedStation),
            trustedName = null,
            trustFresh = false,
            serviceVerifiedAddresses = setOf("narzo"),
        ).first()

        assertEquals("narzo", selected.address)
    }

    @Test
    fun `accepts OEM phone names and blocks TVs or printers`() {
        assertTrue(RescuePeerSelector.isCompatiblePhonePeer("Narzo Relay"))
        assertTrue(RescuePeerSelector.isCompatiblePhonePeer("CPH2467"))
        assertTrue(RescuePeerSelector.isCompatiblePhonePeer("iTantra-Oppo"))
        assertTrue(RescuePeerSelector.isCompatiblePhonePeer("DIRECT-iT-iTantra-a1b2"))

        assertFalse(RescuePeerSelector.isCompatiblePhonePeer("[TV] Samsung QLED"))
        assertFalse(RescuePeerSelector.isCompatiblePhonePeer("HP LaserJet Printer"))
        assertFalse(RescuePeerSelector.isCompatiblePhonePeer("DIRECT-roku-123"))
        assertFalse(RescuePeerSelector.isCompatiblePhonePeer("Phone Display", primaryDeviceType = "7-0050F204-1"))
    }

    @Test
    fun `preferred initiator tie breaker is antisymmetric across phones`() {
        // With peer MAC addresses (before DNS-SD TXT arrives), exactly one phone leads
        assertTrue(
            RescuePeerSelector.isPreferredInitiator(
                localNodeId = "VICTIM-FB14C627",
                peerNodeId = null,
                localDeviceAddress = "b6:1e:4b:58:57:76",
                peerAddress = "38:2d:e8:11:22:33",
            )
        )
        assertFalse(
            RescuePeerSelector.isPreferredInitiator(
                localNodeId = "VICTIM-72B4754C",
                peerNodeId = null,
                localDeviceAddress = "38:2d:e8:11:22:33",
                peerAddress = "b6:1e:4b:58:57:76",
            )
        )
        // With node IDs known via DNS-SD, exactly one phone leads
        assertTrue(RescuePeerSelector.isPreferredInitiator("VICTIM-FB14C627", "VICTIM-72B4754C", null, "38:2d:e8:11:22:33"))
        assertFalse(RescuePeerSelector.isPreferredInitiator("VICTIM-72B4754C", "VICTIM-FB14C627", null, "b6:1e:4b:58:57:76"))
    }
}
