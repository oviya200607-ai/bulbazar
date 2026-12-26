package org.itantra.app.transport

/** Selects the actual Wi-Fi Direct Group Owner when group members are also visible. */
internal object RescuePeerSelector {
    fun isForbiddenDeviceName(rawName: String?, primaryDeviceType: String? = null): Boolean {
        val name = rawName?.lowercase() ?: ""
        if (name.contains("[tv]") || name.contains("smart tv") || name.contains("bravia") ||
            name.contains("roku") || name.contains("firetv") || name.contains("chromecast") ||
            name.contains("printer") || name.contains("epson") || name.contains("deskjet") ||
            name.contains("laserjet") || name.contains("webos") || name.contains("tizen") ||
            name.contains("display") || name.contains("screen") || name.contains("sink") ||
            name.contains("media") || name.contains("renderer") ||
            (name.startsWith("direct-") && !name.contains("itantra"))
        ) {
            return true
        }
        val type = primaryDeviceType ?: ""
        return type.startsWith("7-") || type.startsWith("3-") || type.startsWith("4-") || type.startsWith("8-")
    }

    fun isCompatiblePhonePeer(rawName: String?, primaryDeviceType: String? = null): Boolean =
        !isForbiddenDeviceName(rawName, primaryDeviceType)

    /**
     * Symmetric tie-breaker so both phones never claim GO preference simultaneously
     * when DNS-SD hasn't exchanged node IDs yet.
     */
    fun isPreferredInitiator(
        localNodeId: String,
        peerNodeId: String?,
        localDeviceAddress: String?,
        peerAddress: String,
    ): Boolean {
        val cleanPeerNode = peerNodeId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanPeerNode != null) {
            return localNodeId.uppercase().compareTo(cleanPeerNode.uppercase()) > 0
        }
        val cleanLocalMac = localDeviceAddress?.trim()?.takeIf {
            it.isNotBlank() && it != "02:00:00:00:00:00"
        }
        val cleanPeerMac = peerAddress.trim().takeIf {
            it.isNotBlank() && it != "02:00:00:00:00:00"
        }
        if (cleanLocalMac != null && cleanPeerMac != null && !cleanLocalMac.equals(cleanPeerMac, ignoreCase = true)) {
            return cleanLocalMac.lowercase().compareTo(cleanPeerMac.lowercase()) > 0
        }
        return localNodeId.lowercase().compareTo(peerAddress.lowercase()) > 0
    }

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
