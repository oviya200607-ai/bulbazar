package org.itantra.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.transport.DirectContact
import org.itantra.app.transport.HubHttpOutboxPersistence
import org.itantra.app.transport.PersistedAckItem
import org.itantra.app.transport.PersistedHttpOutboxItem
import org.itantra.app.translation.TranslationMethod

/** Fully local chat history, durable HTTP outbox, and pending ACK queue. */
class ChatStore(private val context: Context) : SQLiteOpenHelper(context, "itantra-chats.db", null, 5), HubHttpOutboxPersistence {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE contacts(
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                language TEXT NOT NULL,
                public_key TEXT,
                last_seen INTEGER NOT NULL,
                role TEXT,
                conversation_id TEXT
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE messages(
                id TEXT PRIMARY KEY,
                text TEXT NOT NULL,
                source_language TEXT NOT NULL,
                target_language TEXT NOT NULL,
                priority TEXT NOT NULL,
                direction TEXT NOT NULL,
                delivery_state TEXT NOT NULL,
                sent_at INTEGER NOT NULL,
                latency INTEGER,
                packet_bytes INTEGER NOT NULL,
                recipient_id TEXT,
                recipient_name TEXT NOT NULL,
                sender_id TEXT,
                sender_name TEXT NOT NULL,
                read_at INTEGER,
                original_text TEXT,
                translation_method TEXT NOT NULL DEFAULT 'NONE',
                translation_confidence REAL NOT NULL DEFAULT 1,
                image_uri TEXT,
                conversation_id TEXT,
                reply_to_message_id TEXT,
                attachment_id TEXT,
                media_url TEXT,
                media_mime_type TEXT,
                message_type TEXT,
                sender_role TEXT,
                delivered_count INTEGER NOT NULL DEFAULT 0,
                read_count INTEGER NOT NULL DEFAULT 0,
                total_targets INTEGER NOT NULL DEFAULT 0
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX messages_recipient ON messages(recipient_id, sent_at)")
        db.execSQL("CREATE INDEX messages_sender ON messages(sender_id, sent_at)")
        createOutboxAndAckTables(db)
    }

    private fun createOutboxAndAckTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS http_outbox(
                message_id TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                media_path TEXT,
                media_file_name TEXT,
                media_mime_type TEXT,
                media_sha256 TEXT,
                attachment_id TEXT,
                priority_emergency INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS pending_acks(
                message_id TEXT NOT NULL,
                ack_kind TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (message_id, ack_kind)
            )""".trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN original_text TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN translation_method TEXT NOT NULL DEFAULT 'NONE'")
            db.execSQL("ALTER TABLE messages ADD COLUMN translation_confidence REAL NOT NULL DEFAULT 1")
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN image_uri TEXT") }
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("ALTER TABLE contacts ADD COLUMN role TEXT") }
            runCatching { db.execSQL("ALTER TABLE contacts ADD COLUMN conversation_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN conversation_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN reply_to_message_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN attachment_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN media_url TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN media_mime_type TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN message_type TEXT") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN sender_role TEXT") }
        }
        if (oldVersion < 5) {
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN delivered_count INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN read_count INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN total_targets INTEGER NOT NULL DEFAULT 0") }
            createOutboxAndAckTables(db)
        }
    }

    /** Upserts contacts strictly by device_id so identical display names never merge or rewrite threads. */
    @Synchronized
    fun upsertContact(contact: DirectContact) {
        writableDatabase.insertWithOnConflict("contacts", null, ContentValues().apply {
            put("id", contact.id)
            put("name", contact.name)
            put("language", contact.languageCode)
            put("public_key", contact.publicKey)
            put("last_seen", System.currentTimeMillis())
            put("role", contact.role)
            put("conversation_id", contact.conversationId)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadContacts(): List<DirectContact> = readableDatabase.query(
        "contacts", arrayOf("id", "name", "language", "public_key", "role", "conversation_id"),
        null, null, null, null, "last_seen DESC",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(DirectContact(
                id = cursor.getString(0),
                name = cursor.getString(1),
                languageCode = cursor.getString(2),
                connected = false,
                publicKey = cursor.getString(3),
                role = if (cursor.isNull(4)) null else cursor.getString(4),
                conversationId = if (cursor.isNull(5)) null else cursor.getString(5),
            ))
        }
    }

    @Synchronized
    fun saveMessage(message: RadioMessage): Boolean = runCatching {
        val rowId = writableDatabase.insertWithOnConflict("messages", null, ContentValues().apply {
            put("id", message.id)
            put("text", message.text)
            put("source_language", message.sourceLanguage)
            put("target_language", message.targetLanguage)
            put("priority", message.priority.name)
            put("direction", message.direction.name)
            put("delivery_state", message.state.name)
            put("sent_at", message.sentAtMs)
            message.latencyMs?.let { put("latency", it) }
            put("packet_bytes", message.packetBytes)
            put("recipient_id", message.recipientId)
            put("recipient_name", message.recipientName)
            put("sender_id", message.senderId)
            put("sender_name", message.senderName)
            message.readAtMs?.let { put("read_at", it) }
            put("original_text", message.originalText)
            put("translation_method", message.translationMethod.name)
            put("translation_confidence", message.translationConfidence)
            put("image_uri", message.imageUri)
            put("conversation_id", message.conversationId)
            put("reply_to_message_id", message.replyToMessageId)
            put("attachment_id", message.attachmentId)
            put("media_url", message.mediaUrl)
            put("media_mime_type", message.mediaMimeType)
            put("message_type", message.messageType)
            put("sender_role", message.senderRole)
            put("delivered_count", message.deliveredCount)
            put("read_count", message.readCount)
            put("total_targets", message.totalTargets)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        rowId != -1L
    }.getOrDefault(false)

    @Synchronized
    override fun hasCommittedMessage(messageId: String): Boolean = runCatching {
        readableDatabase.rawQuery("SELECT 1 FROM messages WHERE id = ? LIMIT 1", arrayOf(messageId)).use { c ->
            c.moveToFirst()
        }
    }.getOrDefault(false)

    @Synchronized
    fun updateDelivery(id: String, state: DeliveryState) {
        writableDatabase.update("messages", ContentValues().apply { put("delivery_state", state.name) }, "id = ?", arrayOf(id))
    }

    @Synchronized
    fun updateDeliveryCounts(id: String, deliveredCount: Int, readCount: Int, totalTargets: Int) {
        writableDatabase.update(
            "messages",
            ContentValues().apply {
                put("delivered_count", deliveredCount)
                put("read_count", readCount)
                put("total_targets", totalTargets)
            },
            "id = ?",
            arrayOf(id),
        )
    }

    @Synchronized
    override fun saveOutboxItem(item: PersistedHttpOutboxItem) {
        writableDatabase.insertWithOnConflict("http_outbox", null, ContentValues().apply {
            put("message_id", item.messageId)
            put("payload_json", item.payloadJson)
            put("media_path", item.mediaPath)
            put("media_file_name", item.mediaFileName)
            put("media_mime_type", item.mediaMimeType)
            put("media_sha256", item.mediaSha256)
            put("attachment_id", item.attachmentId)
            put("priority_emergency", if (item.emergency) 1 else 0)
            put("created_at", item.createdAtMs)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    override fun updateOutboxAttachment(messageId: String, attachmentId: String, payloadJson: String) {
        writableDatabase.update(
            "http_outbox",
            ContentValues().apply {
                put("attachment_id", attachmentId)
                put("payload_json", payloadJson)
            },
            "message_id = ?",
            arrayOf(messageId),
        )
        writableDatabase.update(
            "messages",
            ContentValues().apply { put("attachment_id", attachmentId) },
            "id = ?",
            arrayOf(messageId),
        )
    }

    @Synchronized
    override fun loadOutboxItems(): List<PersistedHttpOutboxItem> = readableDatabase.query(
        "http_outbox",
        arrayOf("message_id", "payload_json", "media_path", "media_file_name", "media_mime_type", "media_sha256", "attachment_id", "priority_emergency", "created_at"),
        null, null, null, null, "priority_emergency DESC, created_at ASC",
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    PersistedHttpOutboxItem(
                        messageId = c.getString(0),
                        payloadJson = c.getString(1),
                        mediaPath = if (c.isNull(2)) null else c.getString(2),
                        mediaFileName = if (c.isNull(3)) null else c.getString(3),
                        mediaMimeType = if (c.isNull(4)) null else c.getString(4),
                        mediaSha256 = if (c.isNull(5)) null else c.getString(5),
                        attachmentId = if (c.isNull(6)) null else c.getString(6),
                        emergency = c.getInt(7) != 0,
                        createdAtMs = c.getLong(8),
                    ),
                )
            }
        }
    }

    @Synchronized
    override fun removeOutboxItem(messageId: String) {
        writableDatabase.delete("http_outbox", "message_id = ?", arrayOf(messageId))
    }

    @Synchronized
    override fun enqueuePendingAck(messageId: String, kind: String) {
        writableDatabase.execSQL(
            "INSERT OR IGNORE INTO pending_acks(message_id, ack_kind, created_at, attempts) VALUES(?, ?, ?, 0)",
            arrayOf<Any>(messageId, kind, System.currentTimeMillis()),
        )
    }

    @Synchronized
    override fun loadPendingAcks(): List<PersistedAckItem> = readableDatabase.query(
        "pending_acks",
        arrayOf("message_id", "ack_kind", "created_at", "attempts"),
        null, null, null, null, "created_at ASC",
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(PersistedAckItem(c.getString(0), c.getString(1), c.getLong(2), c.getInt(3)))
            }
        }
    }

    @Synchronized
    override fun removePendingAck(messageId: String, kind: String) {
        writableDatabase.delete("pending_acks", "message_id = ? AND ack_kind = ?", arrayOf(messageId, kind))
    }

    @Synchronized
    fun updateDeliveryIfNotRead(id: String, state: DeliveryState) {
        if (state == DeliveryState.READ || state == DeliveryState.FAILED) {
            updateDelivery(id, state)
            return
        }
        writableDatabase.update(
            "messages",
            ContentValues().apply { put("delivery_state", state.name) },
            "id = ? AND delivery_state NOT IN (?, ?)",
            arrayOf(id, DeliveryState.READ.name, DeliveryState.SPOKEN.name),
        )
    }

    @Synchronized
    fun updateDeliveryIfPending(id: String, state: DeliveryState, conversationId: String? = null) {
        writableDatabase.update(
            "messages",
            ContentValues().apply {
                put("delivery_state", state.name)
                if (!conversationId.isNullOrBlank()) {
                    put("conversation_id", conversationId)
                }
            },
            "id = ? AND delivery_state IN (?, ?, ?, ?)",
            arrayOf(id, DeliveryState.QUEUED.name, DeliveryState.SENT.name, DeliveryState.HUB_RECEIVED.name, DeliveryState.QUEUED_FOR_RECIPIENT.name),
        )
    }

    @Synchronized
    fun updateContactConversationId(contactId: String, conversationId: String) {
        if (contactId.isBlank() || conversationId.isBlank()) return
        writableDatabase.update(
            "contacts",
            ContentValues().apply { put("conversation_id", conversationId) },
            "id = ?",
            arrayOf(contactId),
        )
    }

    @Synchronized
    fun markConversationRead(contactId: String, readAtMs: Long): List<String> {
        val ids = readableDatabase.query(
            "messages", arrayOf("id"),
            "sender_id = ? AND direction = ? AND read_at IS NULL",
            arrayOf(contactId, MessageDirection.RECEIVED.name), null, null, null,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        if (ids.isNotEmpty()) writableDatabase.update(
            "messages", ContentValues().apply { put("read_at", readAtMs) },
            "sender_id = ? AND direction = ? AND read_at IS NULL",
            arrayOf(contactId, MessageDirection.RECEIVED.name),
        )
        return ids
    }

    @Synchronized
    fun markMessagesRead(messageIds: Collection<String>, readAtMs: Long) {
        val distinct = messageIds.distinct()
        if (distinct.isEmpty()) return
        val placeholders = distinct.joinToString(",") { "?" }
        val args = arrayOf<Any>(readAtMs, *distinct.toTypedArray())
        writableDatabase.execSQL(
            "UPDATE messages SET read_at = COALESCE(read_at, ?) WHERE id IN ($placeholders)",
            args,
        )
    }

    @Synchronized
    fun loadMessages(limit: Int = 1000): List<RadioMessage> = readableDatabase.query(
        "messages", null, null, null, null, null, "sent_at DESC", limit.toString(),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                fun text(name: String) = cursor.getString(cursor.getColumnIndexOrThrow(name))
                fun nullableText(name: String) = cursor.getColumnIndexOrThrow(name).let { if (cursor.isNull(it)) null else cursor.getString(it) }
                fun long(name: String) = cursor.getLong(cursor.getColumnIndexOrThrow(name))
                fun nullableLong(name: String) = cursor.getColumnIndexOrThrow(name).let { if (cursor.isNull(it)) null else cursor.getLong(it) }
                fun optionalText(name: String): String? {
                    val idx = cursor.getColumnIndex(name)
                    return if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
                }
                fun optionalInt(name: String): Int {
                    val idx = cursor.getColumnIndex(name)
                    return if (idx >= 0 && !cursor.isNull(idx)) cursor.getInt(idx) else 0
                }
                val imageUri = optionalText("image_uri")
                add(RadioMessage(
                    id = text("id"),
                    text = text("text"),
                    sourceLanguage = text("source_language"),
                    targetLanguage = text("target_language"),
                    priority = runCatching { MessagePriority.valueOf(text("priority")) }.getOrDefault(MessagePriority.NORMAL),
                    direction = runCatching { MessageDirection.valueOf(text("direction")) }.getOrDefault(MessageDirection.SYSTEM),
                    state = runCatching { DeliveryState.valueOf(text("delivery_state")) }.getOrDefault(DeliveryState.QUEUED),
                    sentAtMs = long("sent_at"),
                    latencyMs = nullableLong("latency"),
                    packetBytes = long("packet_bytes").toInt(),
                    recipientId = nullableText("recipient_id"),
                    recipientName = text("recipient_name"),
                    senderId = nullableText("sender_id"),
                    senderName = text("sender_name"),
                    readAtMs = nullableLong("read_at"),
                    originalText = nullableText("original_text"),
                    translationMethod = runCatching { TranslationMethod.valueOf(text("translation_method")) }.getOrDefault(TranslationMethod.NONE),
                    translationConfidence = cursor.getFloat(cursor.getColumnIndexOrThrow("translation_confidence")),
                    imageUri = imageUri,
                    conversationId = optionalText("conversation_id"),
                    replyToMessageId = optionalText("reply_to_message_id"),
                    attachmentId = optionalText("attachment_id"),
                    mediaUrl = optionalText("media_url"),
                    mediaMimeType = optionalText("media_mime_type"),
                    messageType = optionalText("message_type"),
                    senderRole = optionalText("sender_role"),
                    deliveredCount = optionalInt("delivered_count"),
                    readCount = optionalInt("read_count"),
                    totalTargets = optionalInt("total_targets"),
                ))
            }
        }.asReversed()
    }

    fun profileName(defaultName: String): String = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", defaultName) ?: defaultName

    fun saveProfileName(name: String) {
        context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE).edit().putString("display-name", name).apply()
    }

    fun profileLanguage(defaultCode: String = "en"): String = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("listening-language", defaultCode) ?: defaultCode

    fun profileLanguageExplicit(): Boolean = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getBoolean("listening-language-explicit", false)

    fun saveProfileLanguage(languageCode: String, explicit: Boolean = true) {
        context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE).edit()
            .putString("listening-language", languageCode)
            .putBoolean("listening-language-explicit", explicit)
            .apply()
    }
}
