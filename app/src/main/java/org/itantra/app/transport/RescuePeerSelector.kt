package org.itantra.app.transport

/** Selects the actual Wi-Fi Direct Group Owner when group members are also visible. */
internal object RescuePeerSelector {
    fun rank(
        candidates: Collection<DirectPeer>,
        trustedName: String?,
        trustFresh: Boolean,
        serviceVerifiedAddresses: Set<String> = emptySet(),
    ): List<DirectPeer> = candidates.sortedByDescending { peer ->
        var score = when (peer.state) {
            DirectPeerState.CONNECTED -> 1_000
            DirectPeerState.AVAILABLE -> 400
            else -> 0
        }
        // A client must join the existing Group Owner, never another survivor
        // already attached to that group.
        if (peer.isGroupOwner) score += 4_000
        // A pre-association iTantra DNS-SD response proves that this device is
        // actually running Rescue Station, independent of its OEM device name.
        if (peer.address in serviceVerifiedAddresses) score += 8_000
        if (trustFresh && peer.name == trustedName) score += 800
        if (peer.name.contains("relay", ignoreCase = true)) score += 300
        if (peer.name.contains("itantra", ignoreCase = true)) score += 3_500
        if (peer.name.startsWith("DIRECT-", ignoreCase = true)) score += 3_000
        score
    }
}
