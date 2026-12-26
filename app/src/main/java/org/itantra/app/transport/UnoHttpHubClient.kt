package org.itantra.app.transport

import android.net.Network
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

data class HubRegistrationResult(
    val ok: Boolean,
    val httpStatus: Int,
    val deviceId: String = "",
    val verifiedRole: String = "VICTIM",
    val sessionId: String = "",
    val sessionToken: String = "",
    val hubId: String = "",
    val hubName: String = "Arduino UNO Q Hub",
    val error: String? = null,
    val deviceCredential: String = "",
)

data class HubSendMessageResult(
    val ok: Boolean,
    val httpStatus: Int,
    val duplicate: Boolean = false,
    val messageId: String = "",
    val conversationId: String? = null,
    val recipientDeviceId: String? = null,
    val deliveryStatus: String = "STORED_AT_HUB",
    val queuedRecipients: List<String> = emptyList(),
    val hubSeq: Long = 0L,
    val error: String? = null,
)

data class HubConversationSummary(
    val conversationId: String,
    val victimDeviceId: String,
    val victimName: String,
    val victimLanguage: String,
    val victimPublicKey: String? = null,
    val victimOnline: Boolean = false,
    val assignedRescuerId: String? = null,
    val emergencyPriority: String = "NORMAL",
    val status: String = "OPEN",
    val latestMessage: String? = null,
    val latestTimestamp: String? = null,
    val unreadCount: Int = 0,
)

data class HubInboxMessage(
    val messageId: String,
    val conversationId: String,
    val senderDeviceId: String,
    val senderName: String,
    val senderRole: String,
    val recipientDeviceId: String?,
    val recipientType: String,
    val messageType: String,
    val content: String,
    val originalText: String?,
    val sourceLanguage: String,
    val targetLanguage: String,
    val priority: String,
    val attachmentId: String?,
    val metadata: Map<String, String>,
    val sentAtIso: String,
    val receivedAtIso: String,
    val deliveryStatus: String,
    val replyToMessageId: String?,
    val hubSeq: Long,
)

data class HubSentStatus(
    val messageId: String,
    val conversationId: String,
    val deliveryStatus: String,
    val deliveredCount: Int,
    val readCount: Int,
    val hubSeq: Long,
    val totalTargets: Int = 0,
)

data class HubInboxPollResult(
    val ok: Boolean,
    val latestEventSeq: Long = 0L,
    val messages: List<HubInboxMessage> = emptyList(),
    val sentStatuses: List<HubSentStatus> = emptyList(),
    val error: String? = null,
    val latestInboxSeq: Long = -1L,
    val httpStatus: Int = 0,
)

data class HubMediaUploadResult(
    val ok: Boolean,
    val httpStatus: Int,
    val attachmentId: String? = null,
    val url: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val fileSize: Long = 0L,
    val checksum: String? = null,
    val error: String? = null,
)

data class HubSseEvent(
    val seq: Long,
    val eventType: String,
    val payloadJson: String,
)

interface UnoHttpHubApi {
    fun probeStatus(baseUrl: String, network: Network?): UnoPortalStatus?
    fun registerDevice(
        baseUrl: String,
        network: Network?,
        deviceId: String,
        deviceName: String,
        userName: String,
        role: String,
        appVersion: String,
        publicKey: String?,
        languageCode: String,
        rescuerToken: String,
    ): HubRegistrationResult

    fun registerDeviceWithProof(
        baseUrl: String,
        network: Network?,
        deviceId: String,
        deviceName: String,
        userName: String,
        role: String,
        appVersion: String,
        publicKey: String?,
        languageCode: String,
        rescuerToken: String,
        authCredential: String? = null,
        authTimestamp: String? = null,
        authNonce: String? = null,
        authSignature: String? = null,
    ): HubRegistrationResult = registerDevice(
        baseUrl = baseUrl,
        network = network,
        deviceId = deviceId,
        deviceName = deviceName,
        userName = userName,
        role = role,
        appVersion = appVersion,
        publicKey = publicKey,
        languageCode = languageCode,
        rescuerToken = rescuerToken,
    )

    fun heartbeat(baseUrl: String, network: Network?, token: String): Boolean
    fun heartbeatStatus(baseUrl: String, network: Network?, token: String): Int =
        if (heartbeat(baseUrl, network, token)) 200 else 0

    fun sendMessage(baseUrl: String, network: Network?, token: String, payload: JSONObject): HubSendMessageResult
    fun sendMessageRaw(baseUrl: String, network: Network?, token: String, payloadJson: String): HubSendMessageResult =
        sendMessage(baseUrl, network, token, JSONObject(payloadJson))

    fun fetchConversations(baseUrl: String, network: Network?, token: String): List<HubConversationSummary>
    fun fetchDevices(baseUrl: String, network: Network?, token: String): List<DirectContact>
    fun fetchInbox(baseUrl: String, network: Network?, token: String, sinceSeq: Long): HubInboxPollResult
    fun ackMessage(baseUrl: String, network: Network?, token: String, messageId: String): Boolean
    fun ackMessageWithStatus(baseUrl: String, network: Network?, token: String, messageId: String): Int =
        if (ackMessage(baseUrl, network, token, messageId)) 200 else 0

    fun markRead(baseUrl: String, network: Network?, token: String, messageId: String): Boolean
    fun markReadWithStatus(baseUrl: String, network: Network?, token: String, messageId: String): Int =
        if (markRead(baseUrl, network, token, messageId)) 200 else 0
    fun uploadMedia(
        baseUrl: String,
        network: Network?,
        token: String,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String? = null,
        messageId: String? = null,
    ): HubMediaUploadResult

    fun downloadMedia(baseUrl: String, network: Network?, token: String, urlOrPath: String): ByteArray?

    fun streamEvents(
        baseUrl: String,
        network: Network?,
        token: String,
        afterSeq: Long,
        shouldContinue: () -> Boolean,
        onEvent: (HubSseEvent) -> Unit,
    )
}

/**
 * HTTP REST + SSE client for the independent Arduino UNO Q Android communication backend
 * running on http://10.42.0.1:8082 by default. Every request is bound explicitly to the
 * active Wi-Fi Network handle so cellular mobile data does not hijack 10.42.0.1 traffic.
 */
object DefaultUnoHttpHubClient : UnoHttpHubApi {
    private const val CONNECT_TIMEOUT_MS = 1_500
    private const val READ_TIMEOUT_MS = 4_000
    private const val SSE_READ_TIMEOUT_MS = 25_000
    const val MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024

    override fun probeStatus(baseUrl: String, network: Network?): UnoPortalStatus? = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return null
        val conn = openConn("$clean/api/status", "GET", network, null, CONNECT_TIMEOUT_MS, 2_000)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = readText(conn)
            val json = JSONObject(body)
            UnoPortalStatus(
                system = json.optString("system", "iTantra EDGE UNO Q Hub"),
                mode = json.optString("mode", "offline"),
                portalOnline = json.optBoolean("ok", false) || json.optString("portal").equals("online", ignoreCase = true),
                sosEnabled = json.optBoolean("sos_enabled", true),
                gatewayIp = json.optString("gateway_ip", "10.42.0.1"),
                remoteDispatchEnabled = json.optBoolean("remote_dispatch_enabled", false),
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    override fun registerDevice(
        baseUrl: String,
        network: Network?,
        deviceId: String,
        deviceName: String,
        userName: String,
        role: String,
        appVersion: String,
        publicKey: String?,
        languageCode: String,
        rescuerToken: String,
    ): HubRegistrationResult = registerDeviceWithProof(
        baseUrl = baseUrl,
        network = network,
        deviceId = deviceId,
        deviceName = deviceName,
        userName = userName,
        role = role,
        appVersion = appVersion,
        publicKey = publicKey,
        languageCode = languageCode,
        rescuerToken = rescuerToken,
    )

    override fun registerDeviceWithProof(
        baseUrl: String,
        network: Network?,
        deviceId: String,
        deviceName: String,
        userName: String,
        role: String,
        appVersion: String,
        publicKey: String?,
        languageCode: String,
        rescuerToken: String,
        authCredential: String?,
        authTimestamp: String?,
        authNonce: String?,
        authSignature: String?,
    ): HubRegistrationResult = runCatching {
        val clean = normalizeBaseUrl(baseUrl)
            ?: return HubRegistrationResult(false, 0, error = "Invalid UNO Q Hub URL")
        val payload = JSONObject().apply {
            put("device_id", deviceId)
            put("device_name", deviceName)
            put("user_name", userName)
            put("role", role)
            put("app_version", appVersion)
            publicKey?.let { put("public_key", it) }
            put("language_code", languageCode)
            if (rescuerToken.isNotBlank()) put("rescuer_token", rescuerToken)
            if (!authCredential.isNullOrBlank()) {
                put("device_credential", authCredential)
                put("reconnect_token", authCredential)
            }
            if (!authTimestamp.isNullOrBlank()) put("auth_timestamp", authTimestamp)
            if (!authNonce.isNullOrBlank()) put("auth_nonce", authNonce)
            if (!authSignature.isNullOrBlank()) put("auth_signature", authSignature)
        }
        val conn = openConn("$clean/api/devices/register", "POST", network, null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS).apply {
            if (!authCredential.isNullOrBlank()) {
                setRequestProperty("X-Device-Credential", authCredential)
            }
        }
        try {
            writeJson(conn, payload)
            val code = conn.responseCode
            val text = readText(conn)
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            if (code in 200..299 && json.optBoolean("ok", true) && json.optString("session_token").isNotBlank()) {
                val sessionTok = json.optString("session_token")
                val returnedCred = json.optString("device_credential").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optString("device_secret").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optString("reconnect_token").takeIf { it.isNotBlank() && it != "null" }
                    ?: authCredential?.takeIf { it.isNotBlank() }
                    ?: ""
                HubRegistrationResult(
                    ok = true,
                    httpStatus = code,
                    deviceId = json.optString("device_id", deviceId),
                    verifiedRole = json.optString("verified_role", role),
                    sessionId = json.optString("session_id"),
                    sessionToken = sessionTok,
                    hubId = json.optString("hub_id", "ITANTRA-UNO-Q-HUB"),
                    hubName = json.optString("hub_name", "Arduino UNO Q Hub"),
                    deviceCredential = returnedCred,
                )
            } else {
                HubRegistrationResult(
                    ok = false,
                    httpStatus = code,
                    error = json.optString("error").ifBlank { "HTTP $code registration failed" },
                )
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { err ->
        HubRegistrationResult(false, 0, error = err.message ?: err.javaClass.simpleName)
    }

    override fun heartbeat(baseUrl: String, network: Network?, token: String): Boolean =
        heartbeatStatus(baseUrl, network, token) in 200..299

    override fun heartbeatStatus(baseUrl: String, network: Network?, token: String): Int = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return 0
        val conn = openConn("$clean/api/devices/heartbeat", "POST", network, token, CONNECT_TIMEOUT_MS, 2_500)
        try {
            writeJson(conn, JSONObject())
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0)

    override fun sendMessage(
        baseUrl: String,
        network: Network?,
        token: String,
        payload: JSONObject,
    ): HubSendMessageResult = sendMessageRaw(baseUrl, network, token, payload.toString())

    override fun sendMessageRaw(
        baseUrl: String,
        network: Network?,
        token: String,
        payloadJson: String,
    ): HubSendMessageResult = runCatching {
        val clean = normalizeBaseUrl(baseUrl)
            ?: return HubSendMessageResult(false, 0, error = "Invalid UNO Q Hub URL")
        val fallbackId = runCatching { JSONObject(payloadJson).optString("message_id") }.getOrDefault("")
        val conn = openConn("$clean/api/messages", "POST", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            writeRawJson(conn, payloadJson)
            val code = conn.responseCode
            val text = readText(conn)
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            if (code in 200..299 && json.optBoolean("ok", true)) {
                val recArray = json.optJSONArray("queued_recipients") ?: JSONArray()
                val recipients = buildList {
                    for (i in 0 until recArray.length()) {
                        recArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                HubSendMessageResult(
                    ok = true,
                    httpStatus = code,
                    duplicate = json.optBoolean("duplicate", false),
                    messageId = json.optString("message_id", fallbackId),
                    conversationId = json.optString("conversation_id").takeIf { it.isNotBlank() },
                    recipientDeviceId = json.optString("recipient_device_id").takeIf { it.isNotBlank() },
                    deliveryStatus = json.optString("delivery_status", "STORED_AT_HUB"),
                    queuedRecipients = recipients,
                    hubSeq = json.optLong("hub_seq", 0L),
                )
            } else {
                HubSendMessageResult(
                    ok = false,
                    httpStatus = code,
                    error = json.optString("error").ifBlank { "HTTP $code message store failed" },
                )
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { err ->
        HubSendMessageResult(false, 0, error = err.message ?: err.javaClass.simpleName)
    }

    override fun fetchConversations(baseUrl: String, network: Network?, token: String): List<HubConversationSummary> = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return emptyList()
        val conn = openConn("$clean/api/conversations", "GET", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val json = JSONObject(readText(conn))
            val arr = json.optJSONArray("conversations") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    add(
                        HubConversationSummary(
                            conversationId = item.getString("conversation_id"),
                            victimDeviceId = item.getString("victim_device_id"),
                            victimName = item.optString("victim_name", item.getString("victim_device_id")),
                            victimLanguage = item.optString("victim_language", "en"),
                            victimPublicKey = item.optString("victim_public_key").takeIf { it.isNotBlank() && it != "null" },
                            victimOnline = item.optString("victim_status").equals("ONLINE", ignoreCase = true),
                            assignedRescuerId = item.optString("assigned_rescuer_id").takeIf { it.isNotBlank() && it != "null" },
                            emergencyPriority = item.optString("emergency_priority", "NORMAL"),
                            status = item.optString("conversation_status", "OPEN"),
                            latestMessage = item.optString("latest_message").takeIf { it.isNotBlank() && it != "null" },
                            latestTimestamp = item.optString("latest_timestamp").takeIf { it.isNotBlank() && it != "null" },
                            unreadCount = item.optInt("unread_count", 0),
                        ),
                    )
                }
            }
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())

    override fun fetchDevices(baseUrl: String, network: Network?, token: String): List<DirectContact> = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return emptyList()
        val conn = openConn("$clean/api/devices", "GET", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val json = JSONObject(readText(conn))
            val arr = json.optJSONArray("devices") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val id = d.optString("device_id")
                    if (id.isBlank()) continue
                    add(
                        DirectContact(
                            id = id,
                            name = d.optString("user_name").ifBlank { d.optString("device_name", id) },
                            languageCode = d.optString("language_code", "en"),
                            connected = d.optString("connection_status").equals("ONLINE", ignoreCase = true),
                            publicKey = d.optString("public_key").takeIf { it.isNotBlank() && it != "null" },
                            binarySpeech = true,
                            stcts = false,
                            role = d.optString("role").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())

    override fun fetchInbox(baseUrl: String, network: Network?, token: String, sinceSeq: Long): HubInboxPollResult = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return HubInboxPollResult(false, error = "Invalid URL")
        val conn = openConn("$clean/api/inbox?since_seq=$sinceSeq", "GET", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                return@runCatching HubInboxPollResult(false, error = "HTTP $code", httpStatus = code)
            }
            val json = JSONObject(readText(conn))
            val msgsJson = json.optJSONArray("messages") ?: JSONArray()
            val messages = buildList {
                for (i in 0 until msgsJson.length()) {
                    val m = msgsJson.optJSONObject(i) ?: continue
                    val metaObj = m.optJSONObject("metadata") ?: JSONObject()
                    val metaMap = buildMap {
                        val keys = metaObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            put(k, metaObj.optString(k))
                        }
                    }
                    add(
                        HubInboxMessage(
                            messageId = m.getString("message_id"),
                            conversationId = m.getString("conversation_id"),
                            senderDeviceId = m.getString("sender_device_id"),
                            senderName = m.optString("sender_user_name").ifBlank { m.optString("sender_device_name", "iTantra peer") },
                            senderRole = m.optString("sender_role", "VICTIM"),
                            recipientDeviceId = m.optString("recipient_device_id").takeIf { it.isNotBlank() && it != "null" },
                            recipientType = m.optString("recipient_type", "DEVICE"),
                            messageType = m.optString("message_type", "TEXT"),
                            content = m.optString("message_content"),
                            originalText = m.optString("original_text").takeIf { it.isNotBlank() && it != "null" },
                            sourceLanguage = m.optString("source_language", "en"),
                            targetLanguage = m.optString("target_language", "en"),
                            priority = m.optString("priority", "NORMAL"),
                            attachmentId = m.optString("attachment_id").takeIf { it.isNotBlank() && it != "null" },
                            metadata = metaMap,
                            sentAtIso = m.optString("sent_at"),
                            receivedAtIso = m.optString("received_at"),
                            deliveryStatus = m.optString("recipient_delivery_status", m.optString("delivery_status", "STORED_AT_HUB")),
                            replyToMessageId = m.optString("reply_to_message_id").takeIf { it.isNotBlank() && it != "null" },
                            hubSeq = m.optLong("hub_seq", 0L),
                        ),
                    )
                }
            }
            val statusesJson = json.optJSONArray("sent_statuses") ?: JSONArray()
            val sentStatuses = buildList {
                for (i in 0 until statusesJson.length()) {
                    val s = statusesJson.optJSONObject(i) ?: continue
                    add(
                        HubSentStatus(
                            messageId = s.getString("message_id"),
                            conversationId = s.optString("conversation_id"),
                            deliveryStatus = s.optString("delivery_status", "STORED_AT_HUB"),
                            deliveredCount = s.optInt("delivered_count", 0),
                            readCount = s.optInt("read_count", 0),
                            hubSeq = s.optLong("hub_seq", 0L),
                            totalTargets = s.optInt("total_targets", 0),
                        ),
                    )
                }
            }
            val latestEventSeq = json.optLong("latest_event_seq", 0L)
            // Backend Phase 9.3.3 strictly separates inbox message cursor (`latest_inbox_seq`) from SSE cursor.
            val latestInboxSeq = if (json.has("latest_inbox_seq")) json.optLong("latest_inbox_seq", -1L) else -1L
            HubInboxPollResult(
                ok = true,
                latestEventSeq = latestEventSeq,
                messages = messages,
                sentStatuses = sentStatuses,
                latestInboxSeq = latestInboxSeq,
                httpStatus = 200,
            )
        } finally {
            conn.disconnect()
        }
    }.getOrElse { err ->
        HubInboxPollResult(false, error = err.message ?: err.javaClass.simpleName)
    }

    override fun ackMessage(baseUrl: String, network: Network?, token: String, messageId: String): Boolean =
        ackMessageWithStatus(baseUrl, network, token, messageId) in 200..299

    override fun ackMessageWithStatus(baseUrl: String, network: Network?, token: String, messageId: String): Int = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return 0
        val encoded = URLEncoder.encode(messageId, "UTF-8")
        val conn = openConn("$clean/api/messages/$encoded/ack", "POST", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            writeJson(conn, JSONObject())
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0)

    override fun markRead(baseUrl: String, network: Network?, token: String, messageId: String): Boolean =
        markReadWithStatus(baseUrl, network, token, messageId) in 200..299

    override fun markReadWithStatus(baseUrl: String, network: Network?, token: String, messageId: String): Int = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return 0
        val encoded = URLEncoder.encode(messageId, "UTF-8")
        val conn = openConn("$clean/api/messages/$encoded/read", "POST", network, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            writeJson(conn, JSONObject())
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0)

    override fun uploadMedia(
        baseUrl: String,
        network: Network?,
        token: String,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String?,
        messageId: String?,
    ): HubMediaUploadResult = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return HubMediaUploadResult(false, 0, error = "Invalid URL")
        if (bytes.size > MAX_ATTACHMENT_BYTES) {
            return HubMediaUploadResult(
                ok = false,
                httpStatus = 413,
                error = "Attachment exceeds 10 MiB limit (${bytes.size} bytes)",
            )
        }
        val sha256Hex = sha256Hex(bytes)
        val params = buildList {
            add("file_name=${URLEncoder.encode(fileName, "UTF-8")}")
            add("mime_type=${URLEncoder.encode(mimeType, "UTF-8")}")
            add("file_checksum=${URLEncoder.encode(sha256Hex, "UTF-8")}")
            if (!conversationId.isNullOrBlank()) add("conversation_id=${URLEncoder.encode(conversationId, "UTF-8")}")
            if (!messageId.isNullOrBlank()) add("message_id=${URLEncoder.encode(messageId, "UTF-8")}")
        }.joinToString("&")
        val conn = openConn("$clean/api/media?$params", "POST", network, token, CONNECT_TIMEOUT_MS, 15_000).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/octet-stream")
            setRequestProperty("X-File-Name", fileName)
            setRequestProperty("X-Mime-Type", mimeType)
            setRequestProperty("X-File-Checksum", sha256Hex)
            setRequestProperty("X-File-Sha256", sha256Hex)
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { os ->
                os.write(bytes)
                os.flush()
            }
            val code = conn.responseCode
            val text = readText(conn)
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            if (code in 200..299 && json.optBoolean("ok", true)) {
                HubMediaUploadResult(
                    ok = true,
                    httpStatus = code,
                    attachmentId = json.optString("attachment_id"),
                    url = json.optString("url"),
                    fileName = json.optString("file_name", fileName),
                    mimeType = json.optString("mime_type", mimeType),
                    fileSize = json.optLong("file_size", bytes.size.toLong()),
                    checksum = json.optString("file_checksum").ifBlank { sha256Hex },
                )
            } else {
                HubMediaUploadResult(false, code, error = json.optString("error").ifBlank { "HTTP $code media upload failed" })
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { err ->
        HubMediaUploadResult(false, 0, error = err.message ?: err.javaClass.simpleName)
    }

    override fun downloadMedia(baseUrl: String, network: Network?, token: String, urlOrPath: String): ByteArray? = runCatching {
        val clean = normalizeBaseUrl(baseUrl) ?: return null
        val fullUrl = resolveSameOriginMediaUrl(clean, urlOrPath) ?: return null
        val conn = openConn(fullUrl, "GET", network, token, CONNECT_TIMEOUT_MS, 15_000)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_ATTACHMENT_BYTES) return@runCatching null
            val headerChecksum = conn.getHeaderField("X-File-Checksum")?.trim()?.takeIf { it.isNotBlank() }
            val headerSha256 = conn.getHeaderField("X-File-Sha256")?.trim()?.takeIf { it.isNotBlank() }
            if (headerChecksum != null && headerSha256 != null && !headerChecksum.equals(headerSha256, ignoreCase = true)) {
                return@runCatching null
            }
            val expectedChecksum = headerSha256 ?: headerChecksum ?: return@runCatching null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_ATTACHMENT_BYTES) return@runCatching null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            if (!expectedChecksum.equals(sha256Hex(bytes), ignoreCase = true)) {
                return@runCatching null
            }
            bytes
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Restricts authenticated media downloads strictly to the configured Hub origin. */
    internal fun resolveSameOriginMediaUrl(hubBaseUrl: String, urlOrPath: String): String? = runCatching {
        val clean = normalizeBaseUrl(hubBaseUrl) ?: return null
        val baseUri = java.net.URI(clean)
        val baseScheme = baseUri.scheme?.lowercase() ?: return null
        val baseHost = baseUri.host?.lowercase() ?: return null
        val basePort = if (baseUri.port > 0) baseUri.port else if (baseScheme == "https") 443 else 80

        val candidate = if (urlOrPath.startsWith("http://", ignoreCase = true) || urlOrPath.startsWith("https://", ignoreCase = true)) {
            java.net.URI(urlOrPath)
        } else {
            val normalizedPath = if (urlOrPath.startsWith("/")) urlOrPath else "/api/media/$urlOrPath"
            java.net.URI("$clean$normalizedPath")
        }
        val candScheme = candidate.scheme?.lowercase() ?: return null
        val candHost = candidate.host?.lowercase() ?: return null
        val candPort = if (candidate.port > 0) candidate.port else if (candScheme == "https") 443 else 80
        if (candScheme != baseScheme || candHost != baseHost || candPort != basePort) return null
        candidate.toString()
    }.getOrNull()

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    override fun streamEvents(
        baseUrl: String,
        network: Network?,
        token: String,
        afterSeq: Long,
        shouldContinue: () -> Boolean,
        onEvent: (HubSseEvent) -> Unit,
    ) {
        val clean = normalizeBaseUrl(baseUrl) ?: return
        val conn = openConn("$clean/api/events?after_seq=$afterSeq", "GET", network, token, CONNECT_TIMEOUT_MS, SSE_READ_TIMEOUT_MS).apply {
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (conn.responseCode !in 200..299) return
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var currentId = afterSeq
                var currentEvent = "message"
                val dataBuf = StringBuilder()
                while (shouldContinue()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            if (dataBuf.isNotEmpty()) {
                                onEvent(HubSseEvent(currentId, currentEvent, dataBuf.toString()))
                                dataBuf.setLength(0)
                                currentEvent = "message"
                            }
                        }
                        line.startsWith(":") -> Unit
                        line.startsWith("id:") -> currentId = line.removePrefix("id:").trim().toLongOrNull() ?: currentId
                        line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                            dataBuf.append(line.removePrefix("data:").trim())
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    internal fun normalizeBaseUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: return null
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
    }

    private fun openConn(
        urlStr: String,
        method: String,
        network: Network?,
        token: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val url = URL(urlStr)
        val conn = ((network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection)
        conn.requestMethod = method
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = false
        val hostHeader = if (url.port == -1 || url.port == url.defaultPort) url.host else "${url.host}:${url.port}"
        conn.setRequestProperty("Host", hostHeader)
        conn.setRequestProperty("Connection", "keep-alive")
        if (!token.isNullOrBlank()) {
            conn.setRequestProperty("Authorization", "Bearer $token")
        }
        return conn
    }

    private fun writeJson(conn: HttpURLConnection, body: JSONObject) =
        writeRawJson(conn, body.toString())

    private fun writeRawJson(conn: HttpURLConnection, payloadJson: String) {
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val bytes = payloadJson.toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { os: OutputStream ->
            os.write(bytes)
            os.flush()
        }
    }

    private fun readText(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..399) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }
}
