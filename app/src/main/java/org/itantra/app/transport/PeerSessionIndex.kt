package org.itantra.app.transport

/**
 * Keeps one live application session for each stable iTantra node identity.
 *
 * TCP source ports change on every reconnect, so a socket address cannot be used
 * as a peer identity. The most recently created session wins and an older socket
 * cannot reclaim the node if its delayed hello arrives later.
 */
internal class PeerSessionIndex<T : Any> {
    data class Claim<T>(
        val accepted: Boolean,
        val displaced: T? = null,
    )

    private data class Entry<T>(
        val session: T,
        val order: Long,
    )

    private val byNodeId = linkedMapOf<String, Entry<T>>()

    @Synchronized
    fun claim(nodeId: String, session: T, order: Long): Claim<T> {
        val current = byNodeId[nodeId]
        if (current?.session === session) return Claim(accepted = true)
        if (current != null && current.order >= order) return Claim(accepted = false)
        byNodeId[nodeId] = Entry(session, order)
        return Claim(accepted = true, displaced = current?.session)
    }

    @Synchronized
    fun remove(nodeId: String, session: T): Boolean {
        val current = byNodeId[nodeId] ?: return false
        if (current.session !== session) return false
        byNodeId.remove(nodeId)
        return true
    }

    @Synchronized
    fun values(): List<T> = byNodeId.values.map { it.session }

    @Synchronized
    fun clear() = byNodeId.clear()
}
