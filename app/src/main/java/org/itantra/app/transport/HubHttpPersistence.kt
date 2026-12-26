package org.itantra.app.transport

data class PersistedHttpOutboxItem(
    val messageId: String,
    val payloadJson: String,
    val mediaPath: String? = null,
    val mediaFileName: String? = null,
    val mediaMimeType: String? = null,
    val mediaSha256: String? = null,
    val attachmentId: String? = null,
    val emergency: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class PersistedAckItem(
    val messageId: String,
    val kind: String, // "ACK" or "READ"
    val createdAtMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
)

/**
 * Durable SQLite-backed store for serialized HTTP outbox payloads, media upload metadata/attachment IDs,
 * pending ACK/read-receipt confirmations, and committed incoming-message deduplication.
 */
interface HubHttpOutboxPersistence {
    fun saveOutboxItem(item: PersistedHttpOutboxItem)
    fun updateOutboxAttachment(messageId: String, attachmentId: String, payloadJson: String)
    fun loadOutboxItems(): List<PersistedHttpOutboxItem>
    fun removeOutboxItem(messageId: String)
    fun enqueuePendingAck(messageId: String, kind: String)
    fun loadPendingAcks(): List<PersistedAckItem>
    fun removePendingAck(messageId: String, kind: String)
    fun hasCommittedMessage(messageId: String): Boolean
}

class InMemoryHubHttpOutboxPersistence : HubHttpOutboxPersistence {
    private val outbox = java.util.concurrent.ConcurrentHashMap<String, PersistedHttpOutboxItem>()
    private val acks = java.util.concurrent.ConcurrentHashMap<String, PersistedAckItem>()
    private val committedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    override fun saveOutboxItem(item: PersistedHttpOutboxItem) {
        outbox[item.messageId] = item
    }

    override fun updateOutboxAttachment(messageId: String, attachmentId: String, payloadJson: String) {
        outbox.computeIfPresent(messageId) { _, prev ->
            prev.copy(attachmentId = attachmentId, payloadJson = payloadJson)
        }
    }

    override fun loadOutboxItems(): List<PersistedHttpOutboxItem> =
        outbox.values.sortedWith(compareByDescending<PersistedHttpOutboxItem> { it.emergency }.thenBy { it.createdAtMs })

    override fun removeOutboxItem(messageId: String) {
        outbox.remove(messageId)
    }

    override fun enqueuePendingAck(messageId: String, kind: String) {
        acks.putIfAbsent("$messageId|$kind", PersistedAckItem(messageId, kind))
    }

    override fun loadPendingAcks(): List<PersistedAckItem> =
        acks.values.sortedBy { it.createdAtMs }

    override fun removePendingAck(messageId: String, kind: String) {
        acks.remove("$messageId|$kind")
    }

    fun markCommitted(messageId: String) {
        committedIds.add(messageId)
    }

    override fun hasCommittedMessage(messageId: String): Boolean = messageId in committedIds
}
