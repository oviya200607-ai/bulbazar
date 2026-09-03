package org.itantra.app.transport

import org.junit.Assert.assertEquals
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
}
