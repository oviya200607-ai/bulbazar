package org.itantra.app.transport

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.itantra.app.data.ChatStore
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.wire.SessionWire
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

fun interface HubSocketConnector {
    fun connect(host: String, port: Int, network: Network?, timeoutMs: Int): Socket
}

fun interface HubMdnsDiscoverer {
    suspend fun discover(network: Network?, timeoutMs: Long): List<HubEndpointCandidate>
}

interface HubTrustPersistence {
    fun loadSettings(): EdgeHubSettings
    fun getKnownFingerprint(hubNodeId: String): String?
    fun rememberFingerprint(hubNodeId: String, fingerprint: String)
    fun loadHubCredential(hubUrl: String): String? = null
    fun saveHubCredential(hubUrl: String, credential: String, verifiedRole: String? = null) = Unit
    fun loadVerifiedRole(hubUrl: String): String? = null
}

/**
 * Infrastructure Wi-Fi S-NeTRA & HTTP/SSE transport connecting both Victim and Rescuer phones
 * to an Arduino UNO Q hub on iTantra-EDGE (default HTTP backend http://10.42.0.1:8082, plus
 * optional legacy TCP port 28973).
 */
class HubWifiTransport(
    private val context: Context? = null,
    overrideNodeId: String? = null,
    private val crypto: NodeCrypto = NodeCrypto(context ?: error("Context or crypto required")),
    private val socketConnector: HubSocketConnector = DefaultHubSocketConnector,
    private val mdnsDiscoverer: HubMdnsDiscoverer? = context?.let { AndroidNsdHubDiscoverer(it) },
    private val trustPersistence: HubTrustPersistence? = context?.let { PrefsHubTrustPersistence(EdgeHubConfigStore(it)) },
    private val portalClient: UnoPortalProbe? = DefaultUnoPortalClient,
    private val httpHubApi: UnoHttpHubApi? = DefaultUnoHttpHubClient,
    private val deferHttpAckUntilPersisted: Boolean = false,
    private val outboxPersistence: HubHttpOutboxPersistence? = context?.let { ChatStore(it) },
) {
    private val deduplicator = MessageDeduplicator()
    val nodeId: String = overrideNodeId ?: loadPersistentNodeId(context)

    @Volatile private var nodeName: String = context
        ?.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        ?.getString("profile-name", null)
        ?.takeIf { it.isNotBlank() }
        ?: "iTantra user"

    @Volatile private var preferredLanguage: String = context
        ?.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        ?.getString("source-lang", "en")
        ?.takeIf { it.isNotBlank() }
        ?: "en"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _hubState = MutableStateFlow(HubConnectionSnapshot(registeredNodeId = nodeId))
    val hubState: StateFlow<HubConnectionSnapshot> = _hubState.asStateFlow()

    private val _state = MutableStateFlow(
        DirectLinkState(
            status = DirectLinkStatus.IDLE,
            peerName = "UNO Q Hub",
            detail = _hubState.value.detail,
        ),
    )
    val state: StateFlow<DirectLinkState> = _state.asStateFlow()

    private val _messageTxBytes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val messageTxBytes: StateFlow<Map<String, Long>> = _messageTxBytes.asStateFlow()

    private val _peers = MutableStateFlow<List<DirectPeer>>(emptyList())
    val peers: StateFlow<List<DirectPeer>> = _peers.asStateFlow()

    private val _contacts = MutableStateFlow<List<DirectContact>>(emptyList())
    val contacts: StateFlow<List<DirectContact>> = _contacts.asStateFlow()

    private val _incoming = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 64)
    val incoming = _incoming.asSharedFlow()

    private val _acknowledged = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val acknowledged = _acknowledged.asSharedFlow()

    private val _readReceipts = MutableSharedFlow<Pair<String, Long>>(extraBufferCapacity = 64)
    val readReceipts = _readReceipts.asSharedFlow()

    private val _probeResults = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    val probeResults = _probeResults.asSharedFlow()

    private val _locateEvents = MutableSharedFlow<WireFrame.LocateControl>(extraBufferCapacity = 16)
    val locateEvents = _locateEvents.asSharedFlow()

    private val _incomingImageChunks = MutableSharedFlow<ImageChunkPacket>(extraBufferCapacity = 64)
    val incomingImageChunks = _incomingImageChunks.asSharedFlow()

    private val _imageAcks = MutableSharedFlow<ImageAckPacket>(extraBufferCapacity = 64)
    val imageAcks = _imageAcks.asSharedFlow()

    private val _sendErrors = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val sendErrors = _sendErrors.asSharedFlow()

    private val _hubStored = MutableSharedFlow<HubMessageStoreAck>(extraBufferCapacity = 64)
    val hubStored = _hubStored.asSharedFlow()

    private val _rejectedMessageIds = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val rejectedMessageIds = _rejectedMessageIds.asSharedFlow()

    private val _messageDeliveryUpdates = MutableSharedFlow<HubSentStatus>(extraBufferCapacity = 64)
    val messageDeliveryUpdates = _messageDeliveryUpdates.asSharedFlow()

    private val _downloadedMedia = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val downloadedMedia = _downloadedMedia.asSharedFlow()

    private val cachedPublicKeys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val activeConversationsByVictim = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pendingPersistenceAcks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val frameSequence = AtomicLong()
    private val sendQueue = PriorityBlockingQueue<QueuedHubFrame>()
    private val httpOutbox = PriorityBlockingQueue<QueuedHttpMessage>()
    private val httpOutboxTrigger = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    @Volatile private var latestWifiSnapshot = EdgeWifiSnapshot()
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeSessionJob: Job? = null
    @Volatile private var userDisconnected = false
    @Volatile private var manualUnknownSsidProbe = false
    @Volatile private var emergencyLocationSharing = false
    @Volatile private var lastPortalStatus: UnoPortalStatus? = null
    @Volatile private var activeHttpBaseUrl: String? = null
    @Volatile private var activeHttpSessionToken: String? = null
    @Volatile private var activeHttpNetwork: Network? = null
    @Volatile private var activeVerifiedRole: String? = null
    @Volatile private var activeVictimConversationId: String? = null
    @Volatile private var lastSseEventSeq: Long = 0L
    @Volatile private var lastInboxMessageSeq: Long = 0L
    private val sessionGeneration = AtomicInteger()

    /**
     * Enqueues a persistent delivery ACK (after local SQLite persistence succeeded) and dispatches it.
     * The ACK remains in SQLite `pending_acks` until the hub returns HTTP 2xx.
     */
    fun confirmIncomingPersisted(messageId: String) {
        pendingPersistenceAcks.remove(messageId)
        outboxPersistence?.enqueuePendingAck(messageId, "ACK")
        val baseUrl = activeHttpBaseUrl ?: return
        val token = activeHttpSessionToken ?: return
        val net = activeHttpNetwork
        val api = httpHubApi ?: return
        scope.launch {
            val status = runCatching { api.ackMessageWithStatus(baseUrl, net, token, messageId) }.getOrDefault(0)
            if (status in 200..299) {
                outboxPersistence?.removePendingAck(messageId, "ACK")
            } else if (status == 401) {
                activeSessionUnauthorized.set(true)
            }
        }
    }

    @Volatile private var activeSessionUnauthorized = AtomicBoolean(false)

    private fun flushPendingAcksBlocking(baseUrl: String, net: Network?, token: String, api: UnoHttpHubApi): Boolean {
        val pending = outboxPersistence?.loadPendingAcks().orEmpty()
        for (item in pending) {
            val status = runCatching {
                when (item.kind) {
                    "READ" -> api.markReadWithStatus(baseUrl, net, token, item.messageId)
                    else -> api.ackMessageWithStatus(baseUrl, net, token, item.messageId)
                }
            }.getOrDefault(0)
            if (status in 200..299) {
                outboxPersistence?.removePendingAck(item.messageId, item.kind)
            } else if (status == 401) {
                activeSessionUnauthorized.set(true)
                return false
            }
        }
        return true
    }

    private fun reloadPersistedOutboxIntoMemory() {
        val persisted = outboxPersistence?.loadOutboxItems().orEmpty()
        if (persisted.isEmpty()) return
        val existingIds = httpOutbox.mapTo(hashSetOf()) { it.message.id }
        persisted.forEach { item ->
            if (item.messageId !in existingIds) {
                val parsed = runCatching { JSONObject(item.payloadJson) }.getOrNull()
                val stubMsg = RadioMessage(
                    id = item.messageId,
                    text = parsed?.optString("content").orEmpty(),
                    originalText = parsed?.optString("original_text")?.takeIf { it.isNotBlank() && it != "null" },
                    sourceLanguage = parsed?.optString("source_language", "en") ?: "en",
                    targetLanguage = parsed?.optString("target_language", "en") ?: "en",
                    priority = if (item.emergency) MessagePriority.EMERGENCY else MessagePriority.NORMAL,
                    direction = org.itantra.app.model.MessageDirection.SENT,
                    sentAtMs = item.createdAtMs,
                    recipientId = parsed?.optString("recipient_device_id")?.takeIf { it.isNotBlank() && it != "null" },
                    conversationId = parsed?.optString("conversation_id")?.takeIf { it.isNotBlank() && it != "null" },
                    attachmentId = item.attachmentId,
                    messageType = parsed?.optString("message_type")?.takeIf { it.isNotBlank() && it != "null" },
                )
                httpOutbox.offer(
                    QueuedHttpMessage(
                        message = stubMsg,
                        emergency = item.emergency,
                        sequence = frameSequence.incrementAndGet(),
                        mediaBytes = null,
                        mediaFileName = item.mediaFileName,
                        mediaMimeType = item.mediaMimeType,
                        persistedPayloadJson = item.payloadJson,
                        mediaPath = item.mediaPath,
                        mediaSha256 = item.mediaSha256,
                        attachmentId = item.attachmentId,
                    ),
                )
            }
        }
    }

    fun setEmergencyLocationSharing(enabled: Boolean) {
        emergencyLocationSharing = enabled
    }

    fun rememberKnownContacts(knownContacts: Collection<DirectContact>) {
        knownContacts.forEach { contact ->
            val key = contact.publicKey?.trim()
            if (contact.id.isNotBlank() && !key.isNullOrBlank()) {
                cachedPublicKeys[contact.id] = key
            }
        }
    }

    fun isHttpModeActive(): Boolean =
        _hubState.value.phase == HubConnectionPhase.READY &&
            activeHttpBaseUrl != null &&
            activeHttpSessionToken != null

    fun activeVictimConversationId(): String? = activeVictimConversationId

    fun recordVictimConversationId(conversationId: String?) {
        if (!conversationId.isNullOrBlank()) {
            activeVictimConversationId = conversationId
        }
    }

    fun conversationIdForPeer(peerId: String?): String? {
        if (peerId.isNullOrBlank() || peerId == EdgeHubConfig.RESCUE_TEAM_CONTACT_ID) {
            return activeVictimConversationId
        }
        return activeConversationsByVictim[peerId]
    }

    fun hasEncryptionKeyFor(recipientId: String?): Boolean {
        if (recipientId.isNullOrBlank() || recipientId == "*") return true
        if (isHttpModeActive()) return true
        val liveKey = _contacts.value.firstOrNull { it.id == recipientId }?.publicKey
        return !liveKey.isNullOrBlank() || !cachedPublicKeys[recipientId].isNullOrBlank()
    }

    fun setProfile(name: String, languageCode: String) {
        if (name.isNotBlank()) nodeName = name.trim()
        if (languageCode.isNotBlank()) preferredLanguage = languageCode.trim()
        if (_hubState.value.phase == HubConnectionPhase.READY) {
            enqueueFrame(helloPayload(), emergency = true, isControlFrame = true)
        }
    }

    /** Called by EdgeWifiMonitor updates whenever Wi-Fi transport state changes. */
    fun onWifiSnapshot(wifi: EdgeWifiSnapshot) {
        val previous = latestWifiSnapshot
        latestWifiSnapshot = wifi
        val activeWifiEligible = isWifiEligible(wifi)
        if (!activeWifiEligible) {
            userDisconnected = false
            manualUnknownSsidProbe = false
            lastPortalStatus = null
            closeActiveSession(clearContacts = true)
            val detail = wifi.detail
            publishPhase(
                phase = HubConnectionPhase.DISCONNECTED,
                wifi = wifi,
                detail = detail,
                lastError = if (wifi.ssidState == EdgeSsidState.UNKNOWN_SSID) detail else null,
            )
            return
        }

        if (userDisconnected) {
            publishPhase(
                phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
                wifi = wifi,
                detail = "Connected to ${wifi.normalizedSsid ?: EdgeHubConfig.DEFAULT_SSID} Wi-Fi · tap Reconnect to join hub",
            )
            return
        }

        val phase = _hubState.value.phase
        val networkSwitched = previous.network != null && wifi.network != null && previous.network != wifi.network
        val bssidRoamed = previous.bssid != null && wifi.bssid != null && previous.bssid != wifi.bssid
        val gatewayChanged = previous.gatewayIp != null && wifi.gatewayIp != null && previous.gatewayIp != wifi.gatewayIp
        val localIpChanged = previous.localIp != null && wifi.localIp != null && previous.localIp != wifi.localIp
        val linkChanged = networkSwitched || bssidRoamed || gatewayChanged || localIpChanged
        if (linkChanged || phase == HubConnectionPhase.DISCONNECTED || phase == HubConnectionPhase.EDGE_WIFI_DETECTED || phase == HubConnectionPhase.LINK_LOST) {
            if (linkChanged) {
                closeActiveSession(clearContacts = false)
            }
            publishPhase(
                phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
                wifi = wifi,
                detail = if (bssidRoamed || gatewayChanged) {
                    "AP handoff detected · reconnecting to pole UNO Q hub"
                } else {
                    "iTantra Edge Wi-Fi detected · discovering UNO Q hub"
                },
            )
            startAutoConnectLoop()
        } else {
            _hubState.value = _hubState.value.copy(
                wifiConnected = true,
                wifiSsid = wifi.normalizedSsid,
                ssidState = wifi.ssidState,
                gatewayIp = wifi.gatewayIp ?: _hubState.value.gatewayIp,
            )
        }
    }

    fun reconnectNow() {
        userDisconnected = false
        val wifi = latestWifiSnapshot
        if (wifi.wifiConnected && wifi.ssidState == EdgeSsidState.UNKNOWN_SSID && wifi.gatewayIp != null) {
            manualUnknownSsidProbe = true
        }
        if (!isWifiEligible(wifi)) {
            publishPhase(
                phase = HubConnectionPhase.DISCONNECTED,
                wifi = wifi,
                detail = wifi.detail,
            )
            return
        }
        closeActiveSession(clearContacts = false)
        publishPhase(
            phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
            wifi = wifi,
            detail = if (wifi.isEdgeWifi) {
                "Retrying UNO Q hub connection on ${EdgeHubConfig.DEFAULT_SSID}"
            } else {
                "Probing gateway ${wifi.gatewayIp} for verified UNO Q hub..."
            },
        )
        startAutoConnectLoop()
    }

    private fun isWifiEligible(wifi: EdgeWifiSnapshot): Boolean =
        wifi.isEdgeWifi || (manualUnknownSsidProbe && wifi.wifiConnected && wifi.ssidState == EdgeSsidState.UNKNOWN_SSID && wifi.gatewayIp != null)

    fun disconnect(userInitiated: Boolean = true) {
        userDisconnected = userInitiated
        closeActiveSession(clearContacts = true)
        val wifi = latestWifiSnapshot
        publishPhase(
            phase = if (wifi.isEdgeWifi) HubConnectionPhase.EDGE_WIFI_DETECTED else HubConnectionPhase.DISCONNECTED,
            wifi = wifi,
            detail = if (wifi.isEdgeWifi) {
                "Hub disconnected · still attached to ${EdgeHubConfig.DEFAULT_SSID} Wi-Fi"
            } else {
                "Disconnected from UNO Q hub"
            },
        )
    }

    fun shutdown() {
        closeActiveSession(clearContacts = true)
        scope.cancel()
    }

    fun send(original: RadioMessage): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY) return false

        val isLocationMessage = original.priority == MessagePriority.EMERGENCY ||
            original.text.startsWith("📍") ||
            original.semantic?.entities?.get("isLocation") == "true"
        val hasCoordinates = original.semantic?.entities?.containsKey("latitude") == true &&
            original.semantic.entities.containsKey("longitude")
        val location = if (isLocationMessage && !hasCoordinates) {
            context?.let { runCatching { RescueLocation.snapshot(it) }.getOrNull() }
        } else {
            null
        }
        val semantic = original.semantic ?: org.itantra.app.model.SemanticPayload(
            intent = org.itantra.app.model.SemanticIntent.UNKNOWN,
            confidence = 0f,
        )
        val message = if (location == null) {
            original
        } else {
            original.copy(
                semantic = semantic.copy(
                    entities = semantic.entities + mapOf(
                        "latitude" to location.latitude.toString(),
                        "longitude" to location.longitude.toString(),
                        "accuracy" to location.accuracy.toString(),
                        "locationAt" to location.time.toString(),
                    ),
                ),
            )
        }

        if (isHttpModeActive()) {
            return enqueueHttpTextInternal(message)
        }

        val socket = activeSocket
        if (socket == null || socket.isClosed || !socket.isConnected) return false

        val wire = if (message.recipientId != null && message.recipientId != "*") {
            val recipient = _contacts.value.firstOrNull { it.id == message.recipientId }
            val recipientKey = recipient?.publicKey?.takeIf { it.isNotBlank() }
                ?: cachedPublicKeys[message.recipientId]
            if (recipientKey.isNullOrBlank()) {
                val targetLabel = message.recipientName.ifBlank { message.recipientId }
                val err = "Missing E2EE encryption key for $targetLabel; private message held safely in outbox"
                logWarn(err)
                _sendErrors.tryEmit(err)
                return false
            }
            MessageCodec.encodeSealed(
                message = message,
                originId = nodeId,
                originName = nodeName,
                recipientPublicKey = recipientKey,
                crypto = crypto,
                binarySpeech = recipient?.binarySpeech ?: true,
                stcts = (recipient?.stcts ?: false) && org.itantra.stcts.BrotliNative.available,
            )
        } else {
            MessageCodec.encode(
                message = message,
                originId = nodeId,
                originName = nodeName,
            )
        }
        deduplicator.markIfNew(message.id)
        return enqueueFrame(
            wire = wire,
            emergency = message.priority == org.itantra.app.model.MessagePriority.EMERGENCY,
            messageId = message.id,
        )
    }

    /** Persists an outgoing HTTP message payload to SQLite outbox even while offline so restart retries keep identical JSON. */
    fun queueHttpOutboxOffline(
        message: RadioMessage,
        mediaBytes: ByteArray? = null,
        fileName: String? = null,
        mimeType: String? = null,
    ): Boolean {
        if (mediaBytes != null && fileName != null && mimeType != null) {
            return enqueueHttpMediaInternal(message, mediaBytes, fileName, mimeType)
        }
        return enqueueHttpTextInternal(message)
    }

    private fun enqueueHttpTextInternal(message: RadioMessage): Boolean {
        deduplicator.markIfNew(message.id)
        val existing = outboxPersistence?.loadOutboxItems()?.firstOrNull { it.messageId == message.id }
        val payloadJson = existing?.payloadJson ?: buildSerializedHttpPayload(message, attachmentId = message.attachmentId)
        val item = PersistedHttpOutboxItem(
            messageId = message.id,
            payloadJson = payloadJson,
            mediaPath = existing?.mediaPath,
            mediaFileName = existing?.mediaFileName,
            mediaMimeType = existing?.mediaMimeType,
            mediaSha256 = existing?.mediaSha256,
            attachmentId = existing?.attachmentId ?: message.attachmentId,
            emergency = message.priority == MessagePriority.EMERGENCY,
            createdAtMs = existing?.createdAtMs ?: message.sentAtMs,
        )
        outboxPersistence?.saveOutboxItem(item)
        if (httpOutbox.none { it.message.id == message.id }) {
            httpOutbox.offer(
                QueuedHttpMessage(
                    message = message,
                    emergency = item.emergency,
                    sequence = frameSequence.incrementAndGet(),
                    mediaFileName = item.mediaFileName,
                    mediaMimeType = item.mediaMimeType,
                    persistedPayloadJson = item.payloadJson,
                    mediaPath = item.mediaPath,
                    mediaSha256 = item.mediaSha256,
                    attachmentId = item.attachmentId,
                ),
            )
        }
        httpOutboxTrigger.trySend(Unit)
        return true
    }

    fun sendMediaMessage(
        message: RadioMessage,
        mediaBytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY || !isHttpModeActive()) return false
        return enqueueHttpMediaInternal(message, mediaBytes, fileName, mimeType)
    }

    private fun enqueueHttpMediaInternal(
        message: RadioMessage,
        mediaBytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): Boolean {
        if (mediaBytes.size > DefaultUnoHttpHubClient.MAX_ATTACHMENT_BYTES) {
            _sendErrors.tryEmit("Attachment exceeds 10 MiB limit (${mediaBytes.size} bytes)")
            return false
        }
        deduplicator.markIfNew(message.id)
        val existing = outboxPersistence?.loadOutboxItems()?.firstOrNull { it.messageId == message.id }
        val sha256 = existing?.mediaSha256 ?: DefaultUnoHttpHubClient.sha256Hex(mediaBytes)
        val persistedFile = existing?.mediaPath?.takeIf { File(it).exists() } ?: persistOutboxMediaFile(message.id, fileName, mediaBytes)
        val payloadJson = existing?.payloadJson ?: buildSerializedHttpPayload(
            message = message,
            attachmentId = existing?.attachmentId ?: message.attachmentId,
            mediaFileName = fileName,
            mediaMimeType = mimeType,
            mediaSha256 = sha256,
        )
        val item = PersistedHttpOutboxItem(
            messageId = message.id,
            payloadJson = payloadJson,
            mediaPath = persistedFile,
            mediaFileName = fileName,
            mediaMimeType = mimeType,
            mediaSha256 = sha256,
            attachmentId = existing?.attachmentId ?: message.attachmentId,
            emergency = message.priority == MessagePriority.EMERGENCY,
            createdAtMs = existing?.createdAtMs ?: message.sentAtMs,
        )
        outboxPersistence?.saveOutboxItem(item)
        if (httpOutbox.none { it.message.id == message.id }) {
            httpOutbox.offer(
                QueuedHttpMessage(
                    message = message,
                    emergency = item.emergency,
                    sequence = frameSequence.incrementAndGet(),
                    mediaBytes = mediaBytes,
                    mediaFileName = fileName,
                    mediaMimeType = mimeType,
                    persistedPayloadJson = item.payloadJson,
                    mediaPath = item.mediaPath,
                    mediaSha256 = sha256,
                    attachmentId = item.attachmentId,
                ),
            )
        }
        httpOutboxTrigger.trySend(Unit)
        return true
    }

    private fun persistOutboxMediaFile(messageId: String, fileName: String, bytes: ByteArray): String? {
        val ctx = context ?: return null
        return runCatching {
            val dir = File(ctx.filesDir, "outbox_media").apply { mkdirs() }
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val file = File(dir, "${messageId}_$safeName")
            file.writeBytes(bytes)
            file.absolutePath
        }.getOrNull()
    }

    private fun buildSerializedHttpPayload(
        message: RadioMessage,
        attachmentId: String? = message.attachmentId,
        mediaFileName: String? = null,
        mediaMimeType: String? = message.mediaMimeType,
        mediaSha256: String? = null,
    ): String {
        val role = activeVerifiedRole ?: (trustPersistence?.loadSettings()?.hubRole?.wireValue ?: "VICTIM")
        val targetConvId = message.conversationId ?: conversationIdForPeer(message.recipientId)
        val hubId = _hubState.value.hubNodeId
        val toSpecificDevice = !message.recipientId.isNullOrBlank() &&
            message.recipientId != "*" &&
            message.recipientId != hubId &&
            (role == "RESCUER" || activeVerifiedRole == "RESCUER")

        val msgType = message.messageType ?: when {
            message.priority == MessagePriority.EMERGENCY -> "SOS"
            message.text.startsWith("📍") || message.semantic?.entities?.get("isLocation") == "true" -> "LOCATION"
            (attachmentId != null || mediaMimeType != null) && (mediaMimeType?.startsWith("image/") == true || message.imageUri != null) -> "IMAGE"
            (attachmentId != null || mediaMimeType != null) && (mediaMimeType?.startsWith("audio/") == true || message.recordedDurationMs > 0) -> "VOICE"
            attachmentId != null || mediaFileName != null -> "FILE"
            message.recordedDurationMs > 0 -> "VOICE"
            else -> "TEXT"
        }

        val metaJson = JSONObject().apply {
            message.semantic?.entities?.forEach { (k, v) -> put(k, v) }
            message.semantic?.intent?.let { put("intent", it.name) }
            if (message.recordedDurationMs > 0) put("recordedDurationMs", message.recordedDurationMs)
            if (!mediaFileName.isNullOrBlank()) put("fileName", mediaFileName)
            if (!mediaMimeType.isNullOrBlank()) put("mimeType", mediaMimeType)
            if (!mediaSha256.isNullOrBlank()) put("fileChecksum", mediaSha256)
        }
        return JSONObject().apply {
            put("message_id", message.id)
            if (!targetConvId.isNullOrBlank()) put("conversation_id", targetConvId)
            put("sender_device_id", nodeId)
            put("sender_role", role)
            put("recipient_type", if (toSpecificDevice) "DEVICE" else "RESCUE_TEAM")
            if (toSpecificDevice) put("recipient_device_id", message.recipientId) else put("recipient_device_id", JSONObject.NULL)
            if (!message.replyToMessageId.isNullOrBlank()) put("reply_to_message_id", message.replyToMessageId)
            put("message_type", msgType)
            put("content", message.text)
            if (!message.originalText.isNullOrBlank()) put("original_text", message.originalText)
            put("source_language", message.sourceLanguage)
            put("target_language", message.targetLanguage)
            put("priority", if (message.priority == MessagePriority.EMERGENCY) "EMERGENCY" else "NORMAL")
            if (!attachmentId.isNullOrBlank()) put("attachment_id", attachmentId)
            put("metadata", metaJson)
            put("sent_at", formatIsoUtc(message.sentAtMs))
        }.toString()
    }

    fun sendReadReceipts(messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val distinctIds = messageIds.distinct()
        val settings = trustPersistence?.loadSettings() ?: EdgeHubSettings()
        val isExplicitTcp = settings.preferLegacyTcp ||
            (settings.httpBaseUrl.isBlank() && settings.overrideHost.isNotBlank() && settings.overridePort != EdgeHubConfig.DEFAULT_PORT)
        if (!isExplicitTcp || isHttpModeActive()) {
            distinctIds.forEach { id -> outboxPersistence?.enqueuePendingAck(id, "READ") }
            if (_hubState.value.phase == HubConnectionPhase.READY && isHttpModeActive()) {
                val baseUrl = activeHttpBaseUrl ?: return
                val token = activeHttpSessionToken ?: return
                val net = activeHttpNetwork
                val api = httpHubApi ?: return
                scope.launch {
                    distinctIds.forEach { id ->
                        val status = runCatching { api.markReadWithStatus(baseUrl, net, token, id) }.getOrDefault(0)
                        if (status in 200..299) {
                            outboxPersistence?.removePendingAck(id, "READ")
                        } else if (status == 401) {
                            activeSessionUnauthorized.set(true)
                        }
                    }
                }
            }
            return
        }
        if (_hubState.value.phase != HubConnectionPhase.READY) return
        distinctIds.forEach { id ->
            enqueueFrame(MessageCodec.encodeReadReceipt(id), emergency = true)
        }
    }

    fun testLink(): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY) return false
        if (isHttpModeActive()) {
            val baseUrl = activeHttpBaseUrl ?: return false
            val net = activeHttpNetwork
            val api = httpHubApi ?: return false
            scope.launch {
                val startedAt = System.currentTimeMillis()
                val status = runCatching { api.probeStatus(baseUrl, net) }.getOrNull()
                if (status != null) {
                    _probeResults.emit((System.currentTimeMillis() - startedAt).coerceAtLeast(1L))
                }
            }
            return true
        }
        val frame = MessageCodec.encodeProbe(UUID.randomUUID().toString(), System.currentTimeMillis())
        return enqueueFrame(frame, emergency = true, isControlFrame = true)
    }

    fun sendImageChunk(chunk: ImageChunkPacket): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY) return false
        return enqueueFrame(RescueImageCodec.encodeChunkToWire(chunk), emergency = false)
    }

    fun sendImageAck(ack: ImageAckPacket): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY) return false
        return enqueueFrame(RescueImageCodec.encodeAckToWire(ack), emergency = false)
    }

    fun sendLocateControl(
        action: String,
        sessionId: String,
        rssi: Int? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (_hubState.value.phase != HubConnectionPhase.READY) return false
        val raw = MessageCodec.encodeLocateControl(action, sessionId, nodeId, rssi, timestampMs)
        return enqueueFrame(raw, emergency = true, isControlFrame = true)
    }

    private fun startAutoConnectLoop() {
        val generation = sessionGeneration.incrementAndGet()
        activeSessionJob?.cancel()
        activeSessionJob = scope.launch {
            var attempt = 0
            while (isActive && !userDisconnected && isWifiEligible(latestWifiSnapshot) && sessionGeneration.get() == generation) {
                attempt += 1
                val wifi = latestWifiSnapshot
                if (!isWifiEligible(wifi)) break

                if (attempt > 1) {
                    val backoffMs = (1_000L * (1 shl (attempt - 2).coerceAtMost(3))).coerceAtMost(8_000L)
                    delay(backoffMs)
                    if (!isActive || userDisconnected || !isWifiEligible(latestWifiSnapshot) || sessionGeneration.get() != generation) break
                    publishPhase(
                        phase = HubConnectionPhase.RECONNECTING,
                        wifi = latestWifiSnapshot,
                        detail = "Reconnecting to UNO Q hub (attempt $attempt)...",
                    )
                }

                val currentWifi = latestWifiSnapshot
                val settings = trustPersistence?.loadSettings() ?: EdgeHubSettings()
                publishPhase(
                    phase = HubConnectionPhase.DISCOVERING_HUB,
                    wifi = currentWifi,
                    detail = "Discovering UNO Q hub on ${currentWifi.normalizedSsid ?: EdgeHubConfig.DEFAULT_SSID}...",
                )

                val httpBaseUrl = resolveHttpBaseUrl(settings, currentWifi)
                val legacyTcpExplicit = settings.preferLegacyTcp ||
                    (settings.httpBaseUrl.isBlank() &&
                        settings.overrideHost.isNotBlank() &&
                        settings.overridePort != EdgeHubConfig.DEFAULT_PORT)

                var failureMessage: String? = null
                var droppedAfterReady = false

                if (!legacyTcpExplicit && httpHubApi != null && httpBaseUrl != null) {
                    val httpOutcome = connectAndRunHttpSession(httpBaseUrl, currentWifi, settings, generation)
                    if (httpOutcome.rejectedByAuth) {
                        publishPhase(
                            phase = HubConnectionPhase.LINK_LOST,
                            wifi = latestWifiSnapshot,
                            verificationStatus = HubVerificationStatus.REJECTED,
                            roleVerified = false,
                            lastError = httpOutcome.reason,
                            detail = httpOutcome.reason,
                        )
                        break
                    }
                    if (httpOutcome.wasReady) {
                        if (!isActive || userDisconnected || !isWifiEligible(latestWifiSnapshot) || sessionGeneration.get() != generation) {
                            break
                        }
                        publishPhase(
                            phase = HubConnectionPhase.LINK_LOST,
                            wifi = latestWifiSnapshot,
                            lastError = httpOutcome.reason,
                            detail = httpOutcome.reason,
                        )
                        continue
                    }
                    // Port 8082 integration mode: NEVER silently fall back to legacy TCP 28973.
                    failureMessage = httpOutcome.reason
                } else {
                    val mdnsBudgetMs = if (currentWifi.gatewayIp.isNullOrBlank()) MDNS_TIMEOUT_MS else MDNS_WITH_GATEWAY_TIMEOUT_MS
                    val mdnsCandidates = if (settings.overrideHost.isBlank() && mdnsDiscoverer != null) {
                        withTimeoutOrNull(mdnsBudgetMs) {
                            mdnsDiscoverer.discover(currentWifi.network, mdnsBudgetMs)
                        }.orEmpty()
                    } else {
                        emptyList()
                    }
                    val candidates = HubEndpointPlanner.buildCandidates(
                        configuredHost = settings.overrideHost,
                        configuredPort = settings.overridePort,
                        mdnsCandidates = mdnsCandidates,
                        gatewayIp = currentWifi.gatewayIp,
                    )
                    if (candidates.isEmpty() && httpBaseUrl == null) {
                        publishPhase(
                            phase = HubConnectionPhase.LINK_LOST,
                            wifi = currentWifi,
                            lastError = "Connected to Wi-Fi, but no UNO Q IP or mDNS endpoint found",
                            detail = "No UNO Q server address resolved yet · retrying...",
                        )
                        continue
                    }

                    for (endpoint in candidates) {
                        if (!isActive || userDisconnected || !isWifiEligible(latestWifiSnapshot) || sessionGeneration.get() != generation) break
                        val outcome = connectAndRunSession(endpoint, currentWifi, settings, generation)
                        if (outcome.wasReady) {
                            droppedAfterReady = true
                            failureMessage = outcome.reason
                            break
                        }
                        failureMessage = outcome.reason
                    }
                }

                if (!isActive || userDisconnected || !isWifiEligible(latestWifiSnapshot) || sessionGeneration.get() != generation) {
                    break
                }
                val portalHost = settings.overrideHost.trim()
                    .ifBlank { currentWifi.gatewayIp ?: EdgeHubConfig.HARDWARE_PORTAL_HOST }
                val portalStatus = portalClient?.probeStatus(
                    host = portalHost,
                    port = EdgeHubConfig.HARDWARE_PORTAL_PORT,
                    network = currentWifi.network,
                )
                lastPortalStatus = portalStatus
                val portalSummary = portalStatus?.takeIf { it.portalOnline }?.let { status ->
                    val modeText = if (status.remoteDispatchEnabled) "dispatch active" else "local SQLite SOS only"
                    "${status.system} HTTP portal reachable on $portalHost:80 ($modeText)"
                }
                val detailMessage = if (portalSummary != null) {
                    if (!legacyTcpExplicit && httpBaseUrl != null) {
                        "$portalSummary · UNO Q Hub API (${httpBaseUrl}) unreachable"
                    } else {
                        "$portalSummary · S-NeTRA relay port ${settings.overridePort} not listening on UNO Q"
                    }
                } else {
                    failureMessage ?: "Hub connection lost · retrying automatically"
                }
                publishPhase(
                    phase = HubConnectionPhase.LINK_LOST,
                    wifi = latestWifiSnapshot,
                    unoPortalActive = portalStatus?.portalOnline == true,
                    unoPortalSummary = portalSummary,
                    lastError = failureMessage ?: if (droppedAfterReady) "UNO Q hub TCP connection dropped" else "Unable to reach UNO Q hub",
                    detail = detailMessage,
                )
            }
        }
    }

    fun submitEmergencyToUnoPortal(message: RadioMessage): UnoSosSubmissionResult? {
        val wifi = latestWifiSnapshot
        if (!wifi.wifiConnected) return null
        val settings = trustPersistence?.loadSettings() ?: EdgeHubSettings()
        val portalHost = settings.overrideHost.trim().ifBlank { wifi.gatewayIp ?: EdgeHubConfig.HARDWARE_PORTAL_HOST }
        val description = buildString {
            append(message.originalText?.takeIf { it.isNotBlank() } ?: message.text)
            if (!message.originalText.isNullOrBlank() && message.originalText != message.text) {
                append(" | Translated: ")
                append(message.text)
            }
        }.trim().ifBlank { "Emergency SOS from iTantra victim app" }
        return portalClient?.submitSos(
            host = portalHost,
            port = EdgeHubConfig.HARDWARE_PORTAL_PORT,
            network = wifi.network,
            requestId = DefaultUnoPortalClient.deterministicRequestUuid(message.id),
            category = DefaultUnoPortalClient.categoryForMessage(message),
            name = nodeName.ifBlank { "iTantra Survivor" },
            location = DefaultUnoPortalClient.formatLocationForMessage(message),
            description = description,
        )
    }

    private fun resolveHttpBaseUrl(settings: EdgeHubSettings, wifi: EdgeWifiSnapshot): String? {
        val explicit = DefaultUnoHttpHubClient.normalizeBaseUrl(settings.httpBaseUrl)
        if (explicit != null) return explicit
        val host = settings.overrideHost.trim().ifBlank { wifi.gatewayIp?.trim().orEmpty() }
            .ifBlank { EdgeHubConfig.HARDWARE_PORTAL_HOST }
        val port = settings.httpApiPort.takeIf { it in 1..65535 } ?: EdgeHubConfig.DEFAULT_HTTP_PORT
        return "http://$host:$port"
    }

    private suspend fun connectAndRunHttpSession(
        baseUrl: String,
        wifi: EdgeWifiSnapshot,
        settings: EdgeHubSettings,
        generation: Int,
    ): SessionOutcome {
        val api = httpHubApi ?: return SessionOutcome(false, "HTTP hub client unavailable")
        val uri = runCatching { java.net.URI(baseUrl) }.getOrNull()
        val host = uri?.host ?: wifi.gatewayIp ?: EdgeHubConfig.HARDWARE_PORTAL_HOST
        val port = uri?.port?.takeIf { it > 0 } ?: settings.httpApiPort

        publishPhase(
            phase = HubConnectionPhase.CONNECTING,
            wifi = wifi,
            host = host,
            port = port,
            discoverySource = "http-${port}",
            verificationStatus = HubVerificationStatus.PENDING,
            detail = "Connecting to UNO Q Hub backend ($baseUrl)...",
        )

        val status = api.probeStatus(baseUrl, wifi.network)
        if (status == null) {
            return SessionOutcome(false, "UNO Q HTTP API at $baseUrl is unreachable")
        }

        publishPhase(
            phase = HubConnectionPhase.REGISTERING_NODE,
            wifi = wifi,
            host = host,
            port = port,
            discoverySource = "http-${port}",
            verificationStatus = HubVerificationStatus.PENDING,
            detail = "Registering ${settings.hubRole.label} node $nodeId with UNO Q...",
        )

        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra phone" }
        val authTs = formatIsoUtc(System.currentTimeMillis())
        val authNonce = UUID.randomUUID().toString()
        val authPayload = "$nodeId|${settings.hubRole.wireValue}|$authTs|$authNonce"
        val authSignature = crypto.signAuthProof(authPayload)
        val storedCredential = trustPersistence?.loadHubCredential(baseUrl)
        val reg = api.registerDeviceWithProof(
            baseUrl = baseUrl,
            network = wifi.network,
            deviceId = nodeId,
            deviceName = deviceName,
            userName = nodeName,
            role = settings.hubRole.wireValue,
            appVersion = runCatching {
                context?.packageManager?.getPackageInfo(context.packageName, 0)?.versionName ?: "0.28.6"
            }.getOrDefault("0.28.6"),
            publicKey = crypto.publicKey,
            languageCode = preferredLanguage,
            rescuerToken = settings.rescuerToken,
            authCredential = storedCredential,
            authTimestamp = authTs,
            authNonce = authNonce,
            authSignature = authSignature,
        )

        if (!reg.ok || reg.sessionToken.isBlank()) {
            val rejected = reg.httpStatus == 403 || reg.httpStatus == 401
            return SessionOutcome(
                wasReady = false,
                reason = reg.error ?: "Hub registration rejected (HTTP ${reg.httpStatus})",
                rejectedByAuth = rejected,
            )
        }

        if (reg.deviceCredential.isNotBlank()) {
            trustPersistence?.saveHubCredential(baseUrl, reg.deviceCredential, reg.verifiedRole)
        } else {
            trustPersistence?.saveHubCredential(baseUrl, storedCredential.orEmpty(), reg.verifiedRole)
        }

        activeHttpBaseUrl = baseUrl
        activeHttpSessionToken = reg.sessionToken
        activeHttpNetwork = wifi.network
        activeVerifiedRole = reg.verifiedRole
        lastPortalStatus = status
        activeSessionUnauthorized.set(false)
        reloadPersistedOutboxIntoMemory()

        var txJob: Job? = null
        var sseJob: Job? = null
        var heartbeatJob: Job? = null
        val syncTrigger = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

        return try {
            syncHttpInboxAndContacts(baseUrl, wifi.network, reg.sessionToken, api, includeDirectory = true)
            publishPhase(
                phase = HubConnectionPhase.READY,
                wifi = wifi,
                host = host,
                port = port,
                discoverySource = "http-${port}",
                hubNodeId = reg.hubId.ifBlank { "ITANTRA-UNO-Q-HUB" },
                hubName = reg.hubName.ifBlank { "Arduino UNO Q Hub" },
                hubFingerprint = null,
                // Plain HTTP verifies the device role & session only; it does NOT verify hub crypto keys or encrypt messages.
                verificationStatus = HubVerificationStatus.NONE,
                roleVerified = true,
                unoPortalActive = true,
                unoPortalSummary = "$baseUrl · ${reg.verifiedRole}",
                verifiedRole = reg.verifiedRole,
                transportProtocol = "HTTP_${port}",
                detail = "HTTP Role Verified (${reg.verifiedRole} · $baseUrl · plain HTTP)",
            )

            // Dedicated instant TX writer so outgoing messages never wait for inbox polling or SSE loops.
            txJob = scope.launch {
                while (isActive && !userDisconnected && sessionGeneration.get() == generation &&
                    isWifiEligible(latestWifiSnapshot) && !activeSessionUnauthorized.get()
                ) {
                    var drained = 0
                    while (drained < 16 && !activeSessionUnauthorized.get()) {
                        val queued = httpOutbox.poll() ?: break
                        drained += 1
                        val outcome = runCatching {
                            dispatchHttpOutboxItem(baseUrl, wifi.network, reg.sessionToken, queued, api)
                        }.getOrElse { err ->
                            logWarn("HTTP outbox dispatch failed: ${err.message}")
                            httpOutbox.offer(queued)
                            DispatchOutcome.RETRY_TRANSIENT
                        }
                        if (outcome == DispatchOutcome.SESSION_EXPIRED) {
                            activeSessionUnauthorized.set(true)
                            syncTrigger.trySend(Unit)
                            break
                        }
                        if (outcome == DispatchOutcome.RETRY_TRANSIENT) {
                            break
                        }
                    }
                    flushPendingAcksBlocking(baseUrl, wifi.network, reg.sessionToken, api)
                    if (activeSessionUnauthorized.get()) {
                        syncTrigger.trySend(Unit)
                        break
                    }
                    if (httpOutbox.isEmpty()) {
                        withTimeoutOrNull(400L) { httpOutboxTrigger.receive() }
                    } else {
                        delay(250L)
                    }
                }
            }

            sseJob = scope.launch {
                while (isActive && sessionGeneration.get() == generation &&
                    isWifiEligible(latestWifiSnapshot) && !activeSessionUnauthorized.get()
                ) {
                    runCatching {
                        api.streamEvents(
                            baseUrl = baseUrl,
                            network = wifi.network,
                            token = reg.sessionToken,
                            afterSeq = lastSseEventSeq,
                            shouldContinue = {
                                isActive && sessionGeneration.get() == generation &&
                                    isWifiEligible(latestWifiSnapshot) && !activeSessionUnauthorized.get()
                            },
                            onEvent = { ev ->
                                if (ev.seq > lastSseEventSeq) lastSseEventSeq = ev.seq
                                // SSE signals (e.g. new_message, ack, read) always trigger an /api/inbox retrieval.
                                syncTrigger.trySend(Unit)
                            },
                        )
                    }
                    delay(300L)
                }
            }

            heartbeatJob = scope.launch {
                while (isActive && sessionGeneration.get() == generation &&
                    isWifiEligible(latestWifiSnapshot) && !activeSessionUnauthorized.get()
                ) {
                    delay(HTTP_HEARTBEAT_INTERVAL_MS)
                    val hbStatus = api.heartbeatStatus(baseUrl, wifi.network, reg.sessionToken)
                    if (hbStatus == 401) {
                        activeSessionUnauthorized.set(true)
                        syncTrigger.trySend(Unit)
                        break
                    }
                }
            }

            var lastSyncAtMs = System.currentTimeMillis()
            var lastDirectorySyncAtMs = lastSyncAtMs
            while (kotlinx.coroutines.currentCoroutineContext().isActive && !userDisconnected &&
                sessionGeneration.get() == generation && isWifiEligible(latestWifiSnapshot)
            ) {
                if (activeSessionUnauthorized.get()) {
                    return SessionOutcome(wasReady = true, reason = "Session expired (HTTP 401) · recovering session...")
                }
                val signaled = withTimeoutOrNull(HTTP_POLL_FALLBACK_MS) { syncTrigger.receive() } != null
                if (activeSessionUnauthorized.get()) {
                    return SessionOutcome(wasReady = true, reason = "Session expired (HTTP 401) · recovering session...")
                }
                val now = System.currentTimeMillis()
                val refreshDirectory = (now - lastDirectorySyncAtMs) >= HTTP_POLL_FALLBACK_MS
                if (signaled || now - lastSyncAtMs >= HTTP_POLL_FALLBACK_MS) {
                    lastSyncAtMs = now
                    if (refreshDirectory) lastDirectorySyncAtMs = now
                    val synced = syncHttpInboxAndContacts(baseUrl, wifi.network, reg.sessionToken, api, includeDirectory = refreshDirectory)
                    if (activeSessionUnauthorized.get()) {
                        return SessionOutcome(wasReady = true, reason = "Session expired (HTTP 401) · recovering session...")
                    }
                    if (!synced) {
                        return SessionOutcome(true, "Lost reachability to UNO Q HTTP API ($baseUrl)")
                    }
                }
            }
            SessionOutcome(true, "HTTP Hub session ended")
        } catch (err: Throwable) {
            SessionOutcome(true, err.message ?: err.javaClass.simpleName)
        } finally {
            txJob?.cancel()
            sseJob?.cancel()
            heartbeatJob?.cancel()
            activeHttpBaseUrl = null
            activeHttpSessionToken = null
            activeHttpNetwork = null
        }
    }

    private enum class DispatchOutcome { SENT, RETRY_TRANSIENT, SESSION_EXPIRED, REJECTED }

    private fun dispatchHttpOutboxItem(
        baseUrl: String,
        network: Network?,
        token: String,
        queued: QueuedHttpMessage,
        api: UnoHttpHubApi,
    ): DispatchOutcome {
        val message = queued.message
        var attachmentId = queued.attachmentId ?: message.attachmentId
        var payloadJson = queued.persistedPayloadJson ?: buildSerializedHttpPayload(message, attachmentId = attachmentId)

        val mediaBytesToUpload = if (attachmentId.isNullOrBlank()) {
            queued.mediaBytes ?: queued.mediaPath?.let { path -> runCatching { File(path).takeIf { it.exists() }?.readBytes() }.getOrNull() }
        } else null

        if (mediaBytesToUpload != null && attachmentId.isNullOrBlank()) {
            val upload = api.uploadMedia(
                baseUrl = baseUrl,
                network = network,
                token = token,
                bytes = mediaBytesToUpload,
                fileName = queued.mediaFileName ?: "media.bin",
                mimeType = queued.mediaMimeType ?: "application/octet-stream",
                conversationId = message.conversationId ?: conversationIdForPeer(message.recipientId),
                messageId = message.id,
            )
            if (upload.httpStatus == 401) {
                httpOutbox.offer(queued)
                return DispatchOutcome.SESSION_EXPIRED
            }
            if (!upload.ok || upload.attachmentId.isNullOrBlank()) {
                if (upload.httpStatus == 0 || upload.httpStatus >= 500) {
                    httpOutbox.offer(queued)
                    return DispatchOutcome.RETRY_TRANSIENT
                }
                outboxPersistence?.removeOutboxItem(message.id)
                val err = upload.error ?: "Attachment upload failed (${upload.httpStatus})"
                _rejectedMessageIds.tryEmit(message.id to err)
                _sendErrors.tryEmit(err)
                return DispatchOutcome.REJECTED
            }
            attachmentId = upload.attachmentId
            // Persist attachment_id into the serialized outbox payload immediately so crash/retry never re-uploads media.
            payloadJson = runCatching {
                JSONObject(payloadJson).apply { put("attachment_id", attachmentId) }.toString()
            }.getOrDefault(payloadJson)
            outboxPersistence?.updateOutboxAttachment(message.id, attachmentId, payloadJson)
        }

        val res = api.sendMessageRaw(baseUrl, network, token, payloadJson)
        if (res.httpStatus == 401) {
            httpOutbox.offer(queued.copy(attachmentId = attachmentId, persistedPayloadJson = payloadJson, mediaBytes = null))
            return DispatchOutcome.SESSION_EXPIRED
        }
        if (!res.ok) {
            if (res.httpStatus == 0 || res.httpStatus >= 500) {
                httpOutbox.offer(queued.copy(attachmentId = attachmentId, persistedPayloadJson = payloadJson, mediaBytes = null))
                return DispatchOutcome.RETRY_TRANSIENT
            }
            outboxPersistence?.removeOutboxItem(message.id)
            val errMsg = res.error ?: if (res.httpStatus == 409) {
                "Message ID conflict (HTTP 409): modified retry rejected"
            } else {
                "Hub rejected message (${res.httpStatus})"
            }
            _rejectedMessageIds.tryEmit(message.id to errMsg)
            _sendErrors.tryEmit(errMsg)
            return DispatchOutcome.REJECTED
        }

        outboxPersistence?.removeOutboxItem(message.id)
        val role = activeVerifiedRole ?: (trustPersistence?.loadSettings()?.hubRole?.wireValue ?: "VICTIM")
        res.conversationId?.let { cid ->
            if (role == "VICTIM") activeVictimConversationId = cid
            if (!message.recipientId.isNullOrBlank()) activeConversationsByVictim[message.recipientId] = cid
        }
        val txBytes = payloadJson.toByteArray(Charsets.UTF_8).size
        recordMessageWrite("{}", txBytes, message.id)
        val storedState = if (res.queuedRecipients.isNotEmpty() || res.deliveryStatus == "QUEUED_FOR_RECIPIENT") {
            DeliveryState.QUEUED_FOR_RECIPIENT
        } else {
            DeliveryState.HUB_RECEIVED
        }
        _hubStored.tryEmit(HubMessageStoreAck(message.id, storedState, res.conversationId))
        return DispatchOutcome.SENT
    }

    private suspend fun syncHttpInboxAndContacts(
        baseUrl: String,
        network: Network?,
        token: String,
        api: UnoHttpHubApi,
        includeDirectory: Boolean = true,
    ): Boolean {
        // Fetch pending inbox messages FIRST using the dedicated `latest_inbox_seq` cursor.
        val poll = api.fetchInbox(baseUrl, network, token, lastInboxMessageSeq)
        if (poll.httpStatus == 401) {
            activeSessionUnauthorized.set(true)
            return false
        }
        if (!poll.ok) return false
        val maxMsgSeq = poll.messages.maxOfOrNull { it.hubSeq } ?: 0L
        lastInboxMessageSeq = maxOf(lastInboxMessageSeq, poll.latestInboxSeq.coerceAtLeast(0L), maxMsgSeq)

        var hasNewSender = false
        val knownIds = _contacts.value.map { it.id }.toSet()
        for (msg in poll.messages) {
            if (msg.senderDeviceId == nodeId) continue
            activeConversationsByVictim[msg.senderDeviceId] = msg.conversationId
            if (msg.senderDeviceId !in knownIds) hasNewSender = true

            // SQLite committed-record deduplication: if already saved on disk, re-ACK without re-inserting or re-speaking.
            val committedLocally = outboxPersistence?.hasCommittedMessage(msg.messageId) == true
            if (committedLocally) {
                confirmIncomingPersisted(msg.messageId)
                continue
            }
            if (!deduplicator.markIfNew(msg.messageId)) {
                if (!deferHttpAckUntilPersisted && msg.messageId !in pendingPersistenceAcks) {
                    confirmIncomingPersisted(msg.messageId)
                }
                continue
            }

            val appContext = context
            val metaFileName = msg.metadata["fileName"]?.takeIf { it.isNotBlank() }
            val metaMimeType = msg.metadata["mimeType"]?.takeIf { it.isNotBlank() }
            val localMediaFile = if (!msg.attachmentId.isNullOrBlank() && appContext != null) {
                val bytes = api.downloadMedia(baseUrl, network, token, "/api/media/${msg.attachmentId}")
                if (bytes != null) {
                    runCatching {
                        val dir = File(appContext.cacheDir, "hub_media").apply { mkdirs() }
                        val ext = when {
                            metaFileName?.contains('.') == true -> ".${metaFileName.substringAfterLast('.').replace(Regex("[^a-zA-Z0-9]"), "").take(8)}"
                            msg.messageType == "IMAGE" -> ".jpg"
                            msg.messageType == "VOICE" -> ".wav"
                            else -> ".bin"
                        }
                        val outFile = File(dir, "${msg.attachmentId}$ext")
                        outFile.writeBytes(bytes)
                        outFile.toURI().toString()
                    }.getOrNull()
                } else null
            } else null

            val intent = runCatching {
                msg.metadata["intent"]?.let { SemanticIntent.valueOf(it) }
            }.getOrNull() ?: when (msg.messageType) {
                "SOS" -> SemanticIntent.GENERAL_ASSISTANCE
                "LOCATION" -> SemanticIntent.LOCATION_UPDATE
                else -> SemanticIntent.UNKNOWN
            }
            val entities = msg.metadata.toMutableMap().apply {
                if (!msg.originalText.isNullOrBlank() && "srcText" !in this) {
                    put("srcText", msg.originalText)
                }
                if (localMediaFile != null) {
                    put("localMediaUri", localMediaFile)
                }
            }
            val semantic = if (entities.isNotEmpty() || intent != SemanticIntent.UNKNOWN) {
                SemanticPayload(intent = intent, confidence = 0.9f, entities = entities)
            } else null

            val pkt = IncomingPacket(
                id = msg.messageId,
                text = msg.content,
                sourceLanguage = msg.sourceLanguage,
                targetLanguage = msg.targetLanguage,
                priority = if (msg.priority.equals("EMERGENCY", ignoreCase = true) || msg.messageType == "SOS") {
                    MessagePriority.EMERGENCY
                } else {
                    MessagePriority.NORMAL
                },
                sentAtMs = parseIsoUtcMs(msg.sentAtIso),
                packetBytes = msg.content.toByteArray(Charsets.UTF_8).size + 64,
                originId = msg.senderDeviceId,
                originName = msg.senderName,
                hopCount = 0,
                maxHops = 1,
                semantic = semantic,
                recipientId = msg.recipientDeviceId ?: nodeId,
                recipientName = nodeName,
                conversationId = msg.conversationId,
                replyToMessageId = msg.replyToMessageId,
                attachmentId = msg.attachmentId,
                mediaUrl = localMediaFile ?: msg.attachmentId?.let { "/api/media/$it" },
                mediaMimeType = metaMimeType ?: when (msg.messageType) {
                    "IMAGE" -> "image/jpeg"
                    "VOICE" -> "audio/wav"
                    "FILE" -> "application/octet-stream"
                    else -> null
                },
                messageType = msg.messageType,
                senderRole = msg.senderRole,
            )
            if (deferHttpAckUntilPersisted) {
                pendingPersistenceAcks.add(msg.messageId)
                _incoming.emit(pkt)
            } else {
                _incoming.emit(pkt)
                confirmIncomingPersisted(msg.messageId)
            }
        }

        poll.sentStatuses.forEach { st ->
            _messageDeliveryUpdates.emit(st)
            when (st.deliveryStatus.uppercase()) {
                "DELIVERED" -> _acknowledged.emit(st.messageId)
                "READ" -> _readReceipts.emit(st.messageId to System.currentTimeMillis())
                "QUEUED_FOR_RECIPIENT" -> _hubStored.emit(HubMessageStoreAck(st.messageId, DeliveryState.QUEUED_FOR_RECIPIENT, st.conversationId))
                "STORED_AT_HUB" -> _hubStored.emit(HubMessageStoreAck(st.messageId, DeliveryState.HUB_RECEIVED, st.conversationId))
            }
        }
        flushPendingAcksBlocking(baseUrl, network, token, api)

        if (includeDirectory || hasNewSender || _contacts.value.isEmpty()) {
            val (conversations, devices) = coroutineScope {
                val convDef = async { api.fetchConversations(baseUrl, network, token) }
                val devDef = async { api.fetchDevices(baseUrl, network, token) }
                convDef.await() to devDef.await()
            }
            conversations.forEach { conv ->
                activeConversationsByVictim[conv.victimDeviceId] = conv.conversationId
                if (conv.victimDeviceId == nodeId) {
                    activeVictimConversationId = conv.conversationId
                }
            }

            val role = activeVerifiedRole ?: (trustPersistence?.loadSettings()?.hubRole?.wireValue ?: "VICTIM")
            val nextContacts = if (role == "RESCUER") {
                val convContacts = conversations.map { conv ->
                    DirectContact(
                        id = conv.victimDeviceId,
                        name = conv.victimName,
                        languageCode = conv.victimLanguage,
                        connected = conv.victimOnline,
                        publicKey = conv.victimPublicKey,
                        binarySpeech = true,
                        stcts = false,
                        role = "VICTIM",
                        conversationId = conv.conversationId,
                        unreadCount = conv.unreadCount,
                        emergencyPriority = conv.emergencyPriority,
                    )
                }
                val existingIds = convContacts.map { it.id }.toSet()
                val extraOnlineVictims = devices.filter { it.role == "VICTIM" && it.id != nodeId && it.id !in existingIds }
                convContacts + extraOnlineVictims
            } else {
                val rescuers = devices.filter { it.id != nodeId && it.role == "RESCUER" }.map {
                    it.copy(conversationId = activeVictimConversationId)
                }
                val rescueTeamEntry = DirectContact(
                    id = _hubState.value.hubNodeId ?: EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
                    name = EdgeHubConfig.RESCUE_TEAM_DISPLAY_NAME,
                    languageCode = "en",
                    connected = true,
                    binarySpeech = true,
                    role = "RESCUER",
                    conversationId = activeVictimConversationId,
                )
                (rescuers + rescueTeamEntry).distinctBy { it.id }
            }
            rememberKnownContacts(nextContacts)
            _contacts.value = nextContacts
            updatePeerMetrics()
        }
        return true
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(java.util.Date(epochMs))
    }

    private fun parseIsoUtcMs(iso: String): Long {
        if (iso.isBlank()) return System.currentTimeMillis()
        return runCatching {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            sdf.parse(iso)?.time ?: System.currentTimeMillis()
        }.getOrDefault(System.currentTimeMillis())
    }

    private data class SessionOutcome(
        val wasReady: Boolean,
        val reason: String,
        val rejectedByAuth: Boolean = false,
    )

    private suspend fun connectAndRunSession(
        endpoint: HubEndpointCandidate,
        wifi: EdgeWifiSnapshot,
        settings: EdgeHubSettings,
        generation: Int,
    ): SessionOutcome {
        var socket: Socket? = null
        var writerJob: Job? = null
        var probeJob: Job? = null
        var reachedReady = false
        return try {
            publishPhase(
                phase = HubConnectionPhase.CONNECTING,
                wifi = wifi,
                host = endpoint.host,
                port = endpoint.port,
                discoverySource = endpoint.source,
                verificationStatus = HubVerificationStatus.PENDING,
                detail = "Connecting TCP to UNO Q (${endpoint.host}:${endpoint.port} via ${endpoint.source})",
            )
            socket = socketConnector.connect(endpoint.host, endpoint.port, wifi.network, CONNECT_TIMEOUT_MS)
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            activeSocket = socket

            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())
            val wireSession = SessionWire()
            val framingMode = settings.framingMode

            publishPhase(
                phase = HubConnectionPhase.REGISTERING_NODE,
                wifi = wifi,
                host = endpoint.host,
                port = endpoint.port,
                discoverySource = endpoint.source,
                verificationStatus = HubVerificationStatus.PENDING,
                detail = "Registering S-NeTRA node $nodeId and awaiting hub cryptographic identity...",
            )
            pruneStaleControlFrames()
            val hello = helloPayload()
            writeHubFrame(output, wireSession, hello, framingMode)
            output.flush()

            publishPhase(
                phase = HubConnectionPhase.AUTHENTICATING,
                wifi = wifi,
                host = endpoint.host,
                port = endpoint.port,
                discoverySource = endpoint.source,
                verificationStatus = HubVerificationStatus.PENDING,
                detail = "Authenticating UNO Q hub identity...",
            )

            // Authenticate hub Hello before marking READY or accepting/sending app traffic.
            val verifiedHub = awaitVerifiedHubHello(wireSession, input, settings, framingMode)
                ?: return SessionOutcome(false, "UNO Q hub did not present a valid S-NeTRA identity")
            if (!verifiedHub.accepted) {
                publishPhase(
                    phase = HubConnectionPhase.LINK_LOST,
                    wifi = wifi,
                    host = endpoint.host,
                    port = endpoint.port,
                    discoverySource = endpoint.source,
                    hubNodeId = verifiedHub.hubNodeId,
                    hubName = verifiedHub.hubName,
                    hubFingerprint = verifiedHub.fingerprint,
                    verificationStatus = HubVerificationStatus.REJECTED,
                    lastError = verifiedHub.failureReason,
                    detail = verifiedHub.failureReason ?: "Hub identity verification failed",
                )
                return SessionOutcome(false, verifiedHub.failureReason ?: "Hub authentication rejected")
            }

            val devUnverifiedMode = verifiedHub.publicKeyBase64.isNullOrBlank() && settings.allowUnverifiedDevHub
            val verificationStatus = if (devUnverifiedMode) HubVerificationStatus.NONE else HubVerificationStatus.VERIFIED

            if (!devUnverifiedMode && settings.pinnedHubKeyOrFingerprint.isBlank() && verifiedHub.fingerprint != null) {
                trustPersistence?.rememberFingerprint(verifiedHub.hubNodeId, verifiedHub.fingerprint)
            }

            // Publish local directory/node registration confirmation once hub is accepted.
            val registrationDir = MessageCodec.encodeDirectory(
                listOf(
                    DirectContact(
                        id = nodeId,
                        name = nodeName,
                        languageCode = preferredLanguage,
                        connected = true,
                        publicKey = crypto.publicKey,
                        binarySpeech = true,
                        stcts = org.itantra.stcts.BrotliNative.available,
                    ),
                ),
            )
            writeHubFrame(output, wireSession, registrationDir, framingMode)
            output.flush()

            socket.soTimeout = READ_IDLE_TIMEOUT_MS
            reachedReady = true

            val initialPeer = DirectContact(
                id = verifiedHub.hubNodeId,
                name = verifiedHub.hubName,
                languageCode = "en",
                connected = true,
                publicKey = verifiedHub.publicKeyBase64,
                binarySpeech = true,
                stcts = org.itantra.stcts.BrotliNative.available,
            )
            if (_contacts.value.none { it.id == initialPeer.id }) {
                _contacts.value = (_contacts.value + initialPeer).distinctBy { it.id }
            }

            publishPhase(
                phase = HubConnectionPhase.READY,
                wifi = wifi,
                host = endpoint.host,
                port = endpoint.port,
                discoverySource = endpoint.source,
                hubNodeId = verifiedHub.hubNodeId,
                hubName = verifiedHub.hubName,
                hubFingerprint = verifiedHub.fingerprint,
                verificationStatus = verificationStatus,
                roleVerified = !devUnverifiedMode,
                detail = if (devUnverifiedMode) {
                    "UNO Q Hub READY [DEV UNVERIFIED] (${verifiedHub.hubName} · ${endpoint.host}:${endpoint.port})"
                } else {
                    "UNO Q Hub READY (${verifiedHub.hubName} · ${endpoint.host}:${endpoint.port})"
                },
            )

            val pendingProbeSentAtMs = AtomicLong(0L)

            writerJob = scope.launch {
                try {
                    while (isActive && !socket.isClosed && sessionGeneration.get() == generation) {
                        val queued = withTimeoutOrNull(1_000L) {
                            while (sendQueue.isEmpty() && isActive && !socket.isClosed) {
                                delay(40L)
                            }
                            sendQueue.poll()
                        } ?: continue
                        val writtenBytes = writeHubFrame(output, wireSession, queued.wire, framingMode)
                        output.flush()
                        recordMessageWrite(queued.wire, writtenBytes, queued.messageId)
                    }
                } catch (ignored: Throwable) {
                    runCatching { socket.close() }
                }
            }

            probeJob = scope.launch {
                while (isActive && !socket.isClosed && sessionGeneration.get() == generation) {
                    delay(KEEPALIVE_PROBE_MS)
                    if (_hubState.value.phase == HubConnectionPhase.READY) {
                        val now = System.currentTimeMillis()
                        val unansweredAt = pendingProbeSentAtMs.get()
                        if (unansweredAt != 0L && now - unansweredAt >= PROBE_TIMEOUT_MS) {
                            logWarn("UNO Q hub keepalive probe timed out after ${now - unansweredAt} ms; reconnecting")
                            runCatching { socket.close() }
                            break
                        }
                        pendingProbeSentAtMs.compareAndSet(0L, now)
                        enqueueFrame(
                            wire = MessageCodec.encodeProbe(UUID.randomUUID().toString(), now),
                            emergency = true,
                            isControlFrame = true,
                        )
                    }
                }
            }

            while (sessionGeneration.get() == generation && !socket.isClosed && isWifiEligible(latestWifiSnapshot)) {
                val rawFrame = try {
                    readHubFrame(input, wireSession, framingMode)
                } catch (timeout: java.net.SocketTimeoutException) {
                    if (socket.isClosed || !isWifiEligible(latestWifiSnapshot)) throw timeout
                    continue
                }
                pendingProbeSentAtMs.set(0L)
                val parsed = runCatching { MessageCodec.decodeFrame(rawFrame) }.getOrNull() ?: continue
                handleIncomingFrame(parsed)
            }
            SessionOutcome(reachedReady, "Hub session ended")
        } catch (error: Throwable) {
            logWarn("Hub session error on ${endpoint.host}:${endpoint.port}: ${error.message}")
            SessionOutcome(reachedReady, error.message ?: error.javaClass.simpleName)
        } finally {
            writerJob?.cancel()
            probeJob?.cancel()
            if (activeSocket == socket) activeSocket = null
            runCatching { socket?.close() }
        }
    }

    private suspend fun awaitVerifiedHubHello(
        wireSession: SessionWire,
        input: DataInputStream,
        settings: EdgeHubSettings,
        framingMode: HubWireFramingMode,
    ): HubIdentityVerificationResult? {
        val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val raw = readHubFrame(input, wireSession, framingMode)
            val parsed = runCatching { MessageCodec.decodeFrame(raw) }.getOrNull() ?: continue
            if (parsed is WireFrame.Hello) {
                if (parsed.publicKey.isNullOrBlank() && settings.allowUnverifiedDevHub) {
                    val hubNodeId = parsed.nodeId.trim()
                    if (hubNodeId.isBlank()) {
                        return HubIdentityVerificationResult(false, "", parsed.name, failureReason = "Hub did not provide a node ID")
                    }
                    logWarn("Accepting unverified dev UNO Q hub $hubNodeId because allowUnverifiedDevHub=true")
                    return HubIdentityVerificationResult(
                        accepted = true,
                        hubNodeId = hubNodeId,
                        hubName = parsed.name.trim().ifBlank { "UNO Q Hub (Dev)" },
                        publicKeyBase64 = null,
                        fingerprint = null,
                    )
                }
                val known = trustPersistence?.getKnownFingerprint(parsed.nodeId)
                return HubIdentityVerifier.verify(
                    hello = parsed,
                    pinnedKeyOrFingerprint = settings.pinnedHubKeyOrFingerprint,
                    knownFingerprintForNode = known,
                )
            }
        }
        return null
    }

    private suspend fun handleIncomingFrame(frame: WireFrame) {
        when (frame) {
            is WireFrame.Hello -> {
                if (frame.nodeId == nodeId || frame.nodeId.isBlank()) return
                val updated = DirectContact(
                    id = frame.nodeId,
                    name = frame.name.ifBlank { "Node ${frame.nodeId.take(4)}" },
                    languageCode = frame.languageCode,
                    connected = true,
                    publicKey = frame.publicKey,
                    binarySpeech = frame.binarySpeech,
                    stcts = frame.stcts,
                )
                rememberKnownContacts(listOf(updated))
                _contacts.value = (_contacts.value.filterNot { it.id == updated.id } + updated)
                updatePeerMetrics()
            }
            is WireFrame.Directory -> {
                val directoryContacts = frame.contacts
                    .filterNot { it.id == nodeId || it.id.isBlank() }
                    .map { it.copy(connected = true) }
                rememberKnownContacts(directoryContacts)
                val hubId = _hubState.value.hubNodeId
                val hubFallback = _contacts.value.filter { it.id == hubId }
                _contacts.value = (directoryContacts + hubFallback).distinctBy { it.id }
                updatePeerMetrics()
            }
            is WireFrame.Message -> {
                if (frame.packet.originId == nodeId) return
                val addressedToMe = frame.packet.recipientId == null || frame.packet.recipientId == nodeId
                if (!addressedToMe) return
                enqueueFrame(MessageCodec.encodeAcknowledgement(frame.packet.id), emergency = true)
                if (!deduplicator.markIfNew(frame.packet.id)) return
                _incoming.emit(frame.packet)
            }
            is WireFrame.SealedMessage -> {
                if (frame.originId == nodeId || frame.recipientId != nodeId) return
                val opened = runCatching { MessageCodec.open(frame, crypto) }.getOrNull() ?: return
                enqueueFrame(MessageCodec.encodeAcknowledgement(frame.id), emergency = true)
                if (!deduplicator.markIfNew(frame.id)) return
                _incoming.emit(opened.packet)
            }
            is WireFrame.Acknowledgement -> _acknowledged.emit(frame.messageId)
            is WireFrame.ReadReceipt -> _readReceipts.emit(frame.messageId to frame.readAtMs)
            is WireFrame.Probe -> enqueueFrame(
                wire = MessageCodec.encodeProbeReply(frame.id, frame.sentAtMs),
                emergency = true,
                isControlFrame = true,
            )
            is WireFrame.ProbeReply -> _probeResults.emit((System.currentTimeMillis() - frame.sentAtMs).coerceAtLeast(0))
            is WireFrame.ImageChunk -> {
                if (frame.packet.senderId == nodeId) return
                val dest = frame.packet.recipientId
                if (dest != null && dest != "*" && dest != nodeId) return
                _incomingImageChunks.tryEmit(frame.packet)
                enqueueFrame(
                    RescueImageCodec.encodeAckToWire(
                        ImageAckPacket(frame.packet.transferId, frame.packet.chunkIndex, nodeId, frame.packet.senderId),
                    ),
                    emergency = false,
                )
            }
            is WireFrame.ImageAck -> {
                val dest = frame.packet.recipientId
                if (dest != null && dest != "*" && dest != nodeId) return
                _imageAcks.tryEmit(frame.packet)
            }
            is WireFrame.LocateControl -> _locateEvents.emit(frame)
            is WireFrame.Disconnect -> {
                logInfo("Hub sent disconnect: ${frame.reason}")
                runCatching { activeSocket?.close() }
            }
            is WireFrame.SpeechCompletion -> Unit
        }
    }

    private fun updatePeerMetrics() {
        val currentHub = _hubState.value
        val peerCount = _contacts.value.count { it.connected }
        _hubState.value = currentHub.copy(connectedPeers = peerCount)
        _peers.value = _contacts.value.map { c ->
            DirectPeer(name = c.name, address = c.id, state = DirectPeerState.CONNECTED)
        }
        _state.value = _state.value.copy(
            connectedPeers = peerCount,
            peerName = currentHub.hubName ?: "UNO Q Hub",
        )
    }

    private fun enqueueFrame(
        wire: String,
        emergency: Boolean,
        messageId: String? = null,
        isControlFrame: Boolean = false,
    ): Boolean {
        val socket = activeSocket
        if (socket == null || socket.isClosed || !socket.isConnected) return false
        sendQueue.offer(QueuedHubFrame(wire, emergency, frameSequence.incrementAndGet(), messageId, isControlFrame))
        return true
    }

    private fun pruneStaleControlFrames() {
        val iterator = sendQueue.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().isControlFrame) {
                iterator.remove()
            }
        }
    }

    private fun writeHubFrame(
        output: DataOutputStream,
        wireSession: SessionWire,
        wire: String,
        mode: HubWireFramingMode,
    ): Int = when (mode) {
        HubWireFramingMode.SNETRA_SESSION_WIRE -> {
            wireSession.write(output, wire, compact = false, enabled = false, json = wire)
            wire.toByteArray(Charsets.UTF_8).size
        }
        HubWireFramingMode.UTF_JSON_RELAY -> {
            output.writeUTF(wire)
            wire.toByteArray(Charsets.UTF_8).size + 2
        }
        HubWireFramingMode.NEWLINE_JSON -> {
            val bytes = (wire.replace('\n', ' ').replace('\r', ' ') + "\n").toByteArray(Charsets.UTF_8)
            output.write(bytes)
            bytes.size
        }
    }

    private fun readHubFrame(
        input: DataInputStream,
        wireSession: SessionWire,
        mode: HubWireFramingMode,
    ): String = when (mode) {
        HubWireFramingMode.SNETRA_SESSION_WIRE -> wireSession.read(input, enabled = false)
        HubWireFramingMode.UTF_JSON_RELAY -> input.readUTF()
        HubWireFramingMode.NEWLINE_JSON -> readUtf8Line(input)
    }

    private fun readUtf8Line(input: DataInputStream): String {
        val buffer = java.io.ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) {
                if (buffer.size() == 0) throw java.io.EOFException("Hub closed stream")
                break
            }
            if (next == '\n'.code) break
            if (next != '\r'.code) buffer.write(next)
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    @Synchronized
    private fun recordMessageWrite(raw: String, bytes: Int, messageId: String? = null) {
        val id = messageId ?: if (org.itantra.wire.SnetraPacketCodec.isSnetraPacket(raw)) {
            org.itantra.wire.SnetraPacketCodec.extractId(raw)
        } else {
            val json = runCatching { org.json.JSONObject(PacketCompression.decode(raw)) }.getOrNull() ?: return
            if (json.optString("type") !in setOf("message", "sealed-message")) return
            json.optString("id")
        }
        if (id.isNullOrBlank()) return
        val counts = _messageTxBytes.value.toMutableMap()
        counts[id] = (counts[id] ?: 0L) + bytes
        while (counts.size > 4096) counts.remove(counts.keys.first())
        _messageTxBytes.value = counts
    }

    private fun helloPayload(): String {
        val role = trustPersistence?.loadSettings()?.hubRole?.wireValue?.lowercase() ?: "victim"
        val base = MessageCodec.encodeHello(nodeId, nodeName, preferredLanguage, crypto.publicKey, role = role)
        return if (emergencyLocationSharing) {
            context?.let { runCatching { RescueLocation.hello(base, it) }.getOrNull() } ?: base
        } else {
            base
        }
    }

    private fun closeActiveSession(clearContacts: Boolean) {
        sessionGeneration.incrementAndGet()
        activeSessionJob?.cancel()
        activeSessionJob = null
        sendQueue.clear()
        if (outboxPersistence != null) {
            httpOutbox.clear()
        }
        activeHttpBaseUrl = null
        activeHttpSessionToken = null
        activeHttpNetwork = null
        activeVerifiedRole = null
        activeSessionUnauthorized.set(false)
        runCatching { activeSocket?.close() }
        activeSocket = null
        if (clearContacts) {
            _contacts.value = emptyList()
            _peers.value = emptyList()
        }
    }

    private fun publishPhase(
        phase: HubConnectionPhase,
        wifi: EdgeWifiSnapshot,
        host: String? = _hubState.value.discoveredHost,
        port: Int = _hubState.value.discoveredPort,
        discoverySource: String? = _hubState.value.discoverySource,
        hubNodeId: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else _hubState.value.hubNodeId,
        hubName: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else _hubState.value.hubName,
        hubFingerprint: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else _hubState.value.hubPublicKeyFingerprint,
        verificationStatus: HubVerificationStatus = if (phase == HubConnectionPhase.DISCONNECTED) HubVerificationStatus.NONE else _hubState.value.verificationStatus,
        roleVerified: Boolean = if (phase == HubConnectionPhase.DISCONNECTED || phase == HubConnectionPhase.LINK_LOST) false else _hubState.value.roleVerified,
        unoPortalActive: Boolean = if (phase == HubConnectionPhase.DISCONNECTED) false else (lastPortalStatus?.portalOnline == true),
        unoPortalSummary: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else _hubState.value.unoPortalSummary,
        verifiedRole: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else (_hubState.value.verifiedRole ?: activeVerifiedRole),
        transportProtocol: String? = if (phase == HubConnectionPhase.DISCONNECTED) null else _hubState.value.transportProtocol,
        lastError: String? = null,
        detail: String,
    ) {
        val connectedCount = if (phase == HubConnectionPhase.READY) _contacts.value.count { it.connected } else 0
        val next = HubConnectionSnapshot(
            phase = phase,
            ssidState = wifi.ssidState,
            wifiConnected = wifi.wifiConnected,
            wifiSsid = wifi.normalizedSsid,
            gatewayIp = wifi.gatewayIp,
            discoveredHost = host,
            discoveredPort = port,
            discoverySource = discoverySource,
            hubNodeId = hubNodeId,
            hubName = hubName,
            hubPublicKeyFingerprint = hubFingerprint,
            verificationStatus = verificationStatus,
            registeredNodeId = nodeId,
            connectedPeers = connectedCount,
            unoPortalActive = unoPortalActive,
            unoPortalSummary = unoPortalSummary,
            verifiedRole = verifiedRole,
            roleVerified = roleVerified,
            transportProtocol = transportProtocol,
            lastError = lastError,
            detail = detail,
        )
        _hubState.value = next
        _state.value = DirectLinkState(
            status = when (phase) {
                HubConnectionPhase.READY -> DirectLinkStatus.CONNECTED
                HubConnectionPhase.DISCOVERING_HUB,
                HubConnectionPhase.CONNECTING,
                HubConnectionPhase.AUTHENTICATING,
                HubConnectionPhase.REGISTERING_NODE,
                HubConnectionPhase.RECONNECTING -> DirectLinkStatus.CONNECTING
                HubConnectionPhase.EDGE_WIFI_DETECTED,
                HubConnectionPhase.LINK_LOST,
                HubConnectionPhase.DISCONNECTED -> DirectLinkStatus.IDLE
            },
            peerName = hubName ?: if (wifi.isEdgeWifi) "UNO Q Hub (${EdgeHubConfig.DEFAULT_SSID})" else "UNO Q Hub",
            detail = detail,
            connectedPeers = connectedCount,
            isRelayOwner = false,
            activePeerAddress = host?.let { "$it:$port" },
            wifiGroupFormed = wifi.isEdgeWifi,
            appHandshakeComplete = phase == HubConnectionPhase.READY,
        )
        logInfo("hub_phase=$phase ssid=${wifi.ssidState} host=${host ?: "-"}:$port verified=$verificationStatus peers=$connectedCount")
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    data class HubMessageStoreAck(
        val messageId: String,
        val state: DeliveryState,
        val conversationId: String? = null,
    )

    private data class QueuedHttpMessage(
        val message: RadioMessage,
        val emergency: Boolean,
        val sequence: Long,
        val mediaBytes: ByteArray? = null,
        val mediaFileName: String? = null,
        val mediaMimeType: String? = null,
        val persistedPayloadJson: String? = null,
        val mediaPath: String? = null,
        val mediaSha256: String? = null,
        val attachmentId: String? = null,
    ) : Comparable<QueuedHttpMessage> {
        override fun compareTo(other: QueuedHttpMessage): Int {
            if (emergency != other.emergency) return if (emergency) -1 else 1
            return sequence.compareTo(other.sequence)
        }
    }

    private data class QueuedHubFrame(
        val wire: String,
        val emergency: Boolean,
        val sequence: Long,
        val messageId: String? = null,
        val isControlFrame: Boolean = false,
    ) : Comparable<QueuedHubFrame> {
        override fun compareTo(other: QueuedHubFrame): Int {
            if (emergency != other.emergency) return if (emergency) -1 else 1
            return sequence.compareTo(other.sequence)
        }
    }

    private class PrefsHubTrustPersistence(private val store: EdgeHubConfigStore) : HubTrustPersistence {
        override fun loadSettings(): EdgeHubSettings = store.load()
        override fun getKnownFingerprint(hubNodeId: String): String? = store.getKnownHubFingerprint(hubNodeId)
        override fun rememberFingerprint(hubNodeId: String, fingerprint: String) =
            store.rememberHubFingerprint(hubNodeId, fingerprint)
        override fun loadHubCredential(hubUrl: String): String? = store.getHubCredential(hubUrl)
        override fun saveHubCredential(hubUrl: String, credential: String, verifiedRole: String?) =
            store.saveHubCredential(hubUrl, credential, verifiedRole)
        override fun loadVerifiedRole(hubUrl: String): String? = store.getLastVerifiedRole(hubUrl)
    }

    private object DefaultHubSocketConnector : HubSocketConnector {
        override fun connect(host: String, port: Int, network: Network?, timeoutMs: Int): Socket {
            val socket = network?.socketFactory?.createSocket() ?: Socket()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            return socket
        }
    }

    private class AndroidNsdHubDiscoverer(context: Context) : HubMdnsDiscoverer {
        private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

        @Suppress("DEPRECATION")
        override suspend fun discover(network: Network?, timeoutMs: Long): List<HubEndpointCandidate> {
            val manager = nsd ?: return emptyList()
            return suspendCancellableCoroutine { cont ->
                val resolved = mutableListOf<HubEndpointCandidate>()
                val settled = java.util.concurrent.atomic.AtomicBoolean(false)
                var discoveryListenerRef: NsdManager.DiscoveryListener? = null

                fun completeDiscovery() {
                    if (settled.compareAndSet(false, true)) {
                        discoveryListenerRef?.let { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
                        val snapshot = synchronized(resolved) { resolved.toList() }
                        if (cont.isActive) cont.resume(snapshot)
                    }
                }

                val discoveryListener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) = Unit
                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        val name = serviceInfo.serviceName.orEmpty()
                        if (!name.contains("itantra", ignoreCase = true) &&
                            !name.contains("uno", ignoreCase = true) &&
                            !name.contains("hub", ignoreCase = true)
                        ) {
                            return
                        }
                        runCatching {
                            manager.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                                    override fun onServiceResolved(info: NsdServiceInfo) {
                                        val host = info.host?.hostAddress
                                        val port = info.port
                                        if (!host.isNullOrBlank() && port in 1..65535) {
                                            synchronized(resolved) {
                                                resolved += HubEndpointCandidate(host, port, "mdns")
                                            }
                                            completeDiscovery()
                                        }
                                    }
                                },
                            )
                        }
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = completeDiscovery()
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = completeDiscovery()
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = completeDiscovery()
                }
                discoveryListenerRef = discoveryListener
                val startedOk = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && network != null) {
                        manager.discoverServices(EdgeHubConfig.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, network, Runnable::run, discoveryListener)
                    } else {
                        manager.discoverServices(EdgeHubConfig.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                    }
                }.isSuccess
                if (!startedOk && settled.compareAndSet(false, true)) {
                    if (cont.isActive) cont.resume(emptyList())
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation {
                    if (settled.compareAndSet(false, true)) {
                        runCatching { manager.stopServiceDiscovery(discoveryListener) }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "iTantraHubWifi"
        private const val CONNECT_TIMEOUT_MS = 3_500
        private const val HANDSHAKE_TIMEOUT_MS = 4_500
        private const val READ_IDLE_TIMEOUT_MS = 30_000
        private const val KEEPALIVE_PROBE_MS = 12_000L
        private const val PROBE_TIMEOUT_MS = 6_000L
        private const val MDNS_TIMEOUT_MS = 1_800L
        private const val MDNS_WITH_GATEWAY_TIMEOUT_MS = 650L
        private const val HTTP_HEARTBEAT_INTERVAL_MS = 15_000L
        private const val HTTP_POLL_FALLBACK_MS = 4_000L
        private val IT_UUID_V4_REGEX = Regex(
            "^IT-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
            RegexOption.IGNORE_CASE,
        )

        internal fun loadPersistentNodeId(context: Context?): String {
            if (context == null) return "IT-${UUID.randomUUID()}"
            val preferences = context.applicationContext.getSharedPreferences("itantra-node", Context.MODE_PRIVATE)
            val existing = preferences.getString("node-id", null)?.trim()
            val normalized = if (existing != null && IT_UUID_V4_REGEX.matches(existing)) {
                "IT-${existing.substring(3).lowercase()}"
            } else {
                "IT-${UUID.randomUUID()}"
            }
            if (normalized != existing) {
                preferences.edit().putString("node-id", normalized).apply()
            }
            return normalized
        }
    }
}
