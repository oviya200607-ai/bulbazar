package org.itantra.app.transport

/** Pure routing rule shared by public group messages and sealed private packets. */
internal object PeerRelayRoute {
    fun <T> select(
        candidates: Collection<T>,
        sourceConnectionId: String,
        recipientNodeId: String?,
        connectionId: (T) -> String,
        nodeId: (T) -> String?,
    ): List<T> = candidates.filter { candidate ->
        connectionId(candidate) != sourceConnectionId &&
            (recipientNodeId == null || nodeId(candidate) == recipientNodeId)
    }
}
