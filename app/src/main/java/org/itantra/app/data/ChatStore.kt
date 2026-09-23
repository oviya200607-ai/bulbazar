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
import org.itantra.app.translation.TranslationMethod

/** Fully local chat history. Relay devices use a different APK and never open this database. */
class ChatStore(private val context: Context) : SQLiteOpenHelper(context, "itantra-chats.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE contacts(
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                language TEXT NOT NULL,
                public_key TEXT,
                last_seen INTEGER NOT NULL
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
                translation_confidence REAL NOT NULL DEFAULT 1
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX messages_recipient ON messages(recipient_id, sent_at)")
        db.execSQL("CREATE INDEX messages_sender ON messages(sender_id, sent_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN original_text TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN translation_method TEXT NOT NULL DEFAULT 'NONE'")
            db.execSQL("ALTER TABLE messages ADD COLUMN translation_confidence REAL NOT NULL DEFAULT 1")
        }
    }

    @Synchronized
    fun upsertContact(contact: DirectContact) {
        if (contact.name.isNotBlank()) {
            writableDatabase.execSQL("UPDATE messages SET recipient_id = ? WHERE recipient_name = ?", arrayOf(contact.id, contact.name))
            writableDatabase.execSQL("UPDATE messages SET sender_id = ? WHERE sender_name = ?", arrayOf(contact.id, contact.name))
            writableDatabase.delete("contacts", "name = ? AND id != ?", arrayOf(contact.name, contact.id))
        }
        writableDatabase.insertWithOnConflict("contacts", null, ContentValues().apply {
            put("id", contact.id)
            put("name", contact.name)
            put("language", contact.languageCode)
            put("public_key", contact.publicKey)
            put("last_seen", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun loadContacts(): List<DirectContact> = readableDatabase.query(
        "contacts", arrayOf("id", "name", "language", "public_key"),
        null, null, null, null, "last_seen DESC",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(DirectContact(
                id = cursor.getString(0),
                name = cursor.getString(1),
                languageCode = cursor.getString(2),
                connected = false,
                publicKey = cursor.getString(3),
            ))
        }
    }

    @Synchronized
    fun saveMessage(message: RadioMessage) {
        writableDatabase.insertWithOnConflict("messages", null, ContentValues().apply {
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
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun updateDelivery(id: String, state: DeliveryState) {
        writableDatabase.update("messages", ContentValues().apply { put("delivery_state", state.name) }, "id = ?", arrayOf(id))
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
    fun loadMessages(limit: Int = 1000): List<RadioMessage> = readableDatabase.query(
        "messages", null, null, null, null, null, "sent_at DESC", limit.toString(),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                fun text(name: String) = cursor.getString(cursor.getColumnIndexOrThrow(name))
                fun nullableText(name: String) = cursor.getColumnIndexOrThrow(name).let { if (cursor.isNull(it)) null else cursor.getString(it) }
                fun long(name: String) = cursor.getLong(cursor.getColumnIndexOrThrow(name))
                fun nullableLong(name: String) = cursor.getColumnIndexOrThrow(name).let { if (cursor.isNull(it)) null else cursor.getLong(it) }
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
                ))
            }
        }.asReversed()
    }

    fun profileName(defaultName: String): String = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", defaultName) ?: defaultName

    fun saveProfileName(name: String) {
        context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE).edit().putString("display-name", name).apply()
    }

    fun profileLanguage(defaultCode: String = "hi"): String = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("listening-language", defaultCode) ?: defaultCode

    fun saveProfileLanguage(languageCode: String) {
        context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE).edit().putString("listening-language", languageCode).apply()
    }
}
