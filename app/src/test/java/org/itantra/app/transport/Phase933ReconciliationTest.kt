package org.itantra.app.transport

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.conversationWith
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MiniHttpServer(
    private val handler: (path: String, query: String, headers: Map<String, String>) -> MiniHttpResponse,
) {
    data class MiniHttpResponse(
        val status: Int = 200,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private val server = ServerSocket(0)
    val port: Int get() = server.localPort
    @Volatile private var running = true
    private val thread = Thread {
        while (running && !server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            Thread {
                runCatching {
                    socket.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@runCatching
                        val target = requestLine.split(" ").getOrNull(1) ?: "/"
                        val path = target.substringBefore("?")
                        val query = target.substringAfter("?", "")
                        val reqHeaders = mutableMapOf<String, String>()
                        var contentLen = 0
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            val idx = h.indexOf(':')
                            if (idx > 0) {
                                val k = h.substring(0, idx).trim().lowercase()
                                val v = h.substring(idx + 1).trim()
                                reqHeaders[k] = v
                                if (k == "content-length") contentLen = v.toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val chars = CharArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val n = reader.read(chars, read, contentLen - read)
                                if (n <= 0) break
                                read += n
                            }
                        }
                        val resp = handler(path, query, reqHeaders)
                        val sb = StringBuilder("HTTP/1.1 ${resp.status} OK\r\n")
                        sb.append("Content-Length: ${resp.body.size}\r\n")
                        sb.append("Connection: close\r\n")
                        resp.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
                        sb.append("\r\n")
                        val out = sock.getOutputStream()
                        out.write(sb.toString().toByteArray(Charsets.UTF_8))
                        out.write(resp.body)
                        out.flush()
                    }
                }
            }.start()
        }
    }.apply { isDaemon = true; start() }

    fun stop() {
        running = false
        runCatching { server.close() }
        runCatching { thread.join(300) }
    }
}

/**
 * Comprehensive regression suite covering all 16 Phase 9.3.3 reconciliation requirements
 * and all 11 mandatory UNO Q interoperability test scenarios.
 */
class Phase933ReconciliationTest {

    private class TestTrustPersistence(
        private val overridePort: Int = EdgeHubConfig.DEFAULT_PORT,
        private val httpBaseUrl: String = EdgeHubConfig.DEFAULT_HTTP_BASE_URL,
        private val hubRole: HubDeviceRole = HubDeviceRole.VICTIM,
        private val rescuerToken: String = "",
        private val preferLegacyTcp: Boolean = false,
        private val overrideHost: String = "127.0.0.1",
    ) : HubTrustPersistence {
        private val knownFp = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val creds = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val roles = java.util.concurrent.ConcurrentHashMap<String, String>()

        override fun loadSettings(): EdgeHubSettings = EdgeHubSettings(
            overrideHost = overrideHost,
            overridePort = overridePort,
            httpBaseUrl = httpBaseUrl,
            hubRole = hubRole,
            rescuerToken = rescuerToken,
            preferLegacyTcp = preferLegacyTcp,
        )

        override fun getKnownFingerprint(hubNodeId: String): String? = knownFp[hubNodeId]
        override fun rememberFingerprint(hubNodeId: String, fingerprint: String) {
            knownFp[hubNodeId] = fingerprint
        }

        override fun loadHubCredential(hubUrl: String): String? = creds[hubUrl]
        override fun saveHubCredential(hubUrl: String, credential: String, verifiedRole: String?) {
            if (credential.isNotBlank()) creds[hubUrl] = credential
            if (!verifiedRole.isNullOrBlank()) roles[hubUrl] = verifiedRole
        }

        override fun loadVerifiedRole(hubUrl: String): String? = roles[hubUrl]
    }

    private fun edgeWifi() = EdgeWifiSnapshot(
        wifiConnected = true,
        normalizedSsid = "iTantra-EDGE",
        ssidState = EdgeSsidState.ITANTRA_EDGE,
        gatewayIp = "10.42.0.1",
    )

    @Test
    fun twoVictimsWithIdenticalDisplayNamesKeepSeparateDeviceIdsAndConversations() {
        val victim1Id = "IT-550e8400-e29b-41d4-a716-446655440001"
        val victim2Id = "IT-550e8400-e29b-41d4-a716-446655440002"
        val rescuerId = "IT-660e8400-e29b-41d4-a716-446655440009"
        val messages = listOf(
            RadioMessage(
                id = "MSG-V1-IN",
                text = "Victim 1 trapped at East Wing",
                sourceLanguage = "en",
                targetLanguage = "en",
                direction = MessageDirection.RECEIVED,
                senderId = victim1Id,
                senderName = "Ravi Kumar",
                recipientId = rescuerId,
                conversationId = "CONV-1",
            ),
            RadioMessage(
                id = "MSG-V1-OUT",
                text = "Team on way to East Wing",
                sourceLanguage = "en",
                targetLanguage = "en",
                direction = MessageDirection.SENT,
                senderId = rescuerId,
                recipientId = victim1Id,
                recipientName = "Ravi Kumar",
                conversationId = "CONV-1",
            ),
            RadioMessage(
                id = "MSG-V2-IN",
                text = "Victim 2 needs water at West Gate",
                sourceLanguage = "en",
                targetLanguage = "en",
                direction = MessageDirection.RECEIVED,
                senderId = victim2Id,
                senderName = "Ravi Kumar",
                recipientId = rescuerId,
                conversationId = "CONV-2",
            ),
        )

        val conv1 = messages.conversationWith(victim1Id, contactName = "Ravi Kumar", conversationId = "CONV-1")
        val conv2 = messages.conversationWith(victim2Id, contactName = "Ravi Kumar", conversationId = "CONV-2")

        assertEquals(listOf("MSG-V1-IN", "MSG-V1-OUT"), conv1.map { it.id })
        assertEquals(listOf("MSG-V2-IN"), conv2.map { it.id })
    }

    @Test
    fun appTerminationDuringMessagePersistencePreventsAckAndAllowsRedelivery(): Unit = runBlocking {
        val ackCalls = CopyOnWriteArrayList<String>()
        val deliveredToClient = CopyOnWriteArrayList<String>()
        val persistence = InMemoryHubHttpOutboxPersistence()

        val api = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1", deviceCredential = "cred-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) =
                HubSendMessageResult(true, 201)

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) = HubInboxPollResult(
                ok = true,
                httpStatus = 200,
                latestInboxSeq = 1L,
                messages = listOf(
                    HubInboxMessage(
                        messageId = "MSG-CRASH-DURING-SAVE",
                        conversationId = "CONV-1",
                        senderDeviceId = "IT-550e8400-e29b-41d4-a716-446655440001",
                        senderName = "Victim",
                        senderRole = "VICTIM",
                        recipientDeviceId = "IT-660e8400-e29b-41d4-a716-446655440009",
                        recipientType = "DEVICE",
                        messageType = "TEXT",
                        content = "Help",
                        originalText = "Help",
                        sourceLanguage = "en",
                        targetLanguage = "en",
                        priority = "EMERGENCY",
                        attachmentId = null,
                        metadata = emptyMap(),
                        sentAtIso = "2026-12-03T10:00:00Z",
                        receivedAtIso = "2026-12-03T10:00:00Z",
                        deliveryStatus = "QUEUED_FOR_RECIPIENT",
                        replyToMessageId = null,
                        hubSeq = 1L,
                    ),
                ),
            )

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean {
                ackCalls.add(messageId)
                return true
            }

            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        // Run 1: process terminates BEFORE saveMessage() commits, so confirmIncomingPersisted() is never called
        val run1 = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(hubRole = HubDeviceRole.RESCUER, rescuerToken = "TEAM"),
            httpHubApi = api,
            deferHttpAckUntilPersisted = true,
            outboxPersistence = persistence,
        )
        try {
            val inc = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { run1.incoming.first() } }
            run1.onWifiSnapshot(edgeWifi())
            deliveredToClient.add(inc.await().id)
            delay(150)
            assertTrue("ACK must NOT be sent before SQLite saveMessage succeeds", ackCalls.isEmpty())
            assertTrue("pending_acks must stay empty when saveMessage never completed", persistence.loadPendingAcks().isEmpty())
        } finally {
            run1.shutdown()
        }

        // Run 2: restart after crash cleanly redelivers the un-acked message, then saves and ACKs
        val run2 = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(hubRole = HubDeviceRole.RESCUER, rescuerToken = "TEAM"),
            httpHubApi = api,
            deferHttpAckUntilPersisted = true,
            outboxPersistence = persistence,
        )
        try {
            val inc2 = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { run2.incoming.first() } }
            run2.onWifiSnapshot(edgeWifi())
            val pkt = inc2.await()
            assertEquals("MSG-CRASH-DURING-SAVE", pkt.id)
            persistence.markCommitted(pkt.id)
            run2.confirmIncomingPersisted(pkt.id)
            withTimeout(3_000) {
                while (!ackCalls.contains("MSG-CRASH-DURING-SAVE")) delay(20)
            }
        } finally {
            run2.shutdown()
        }
    }

    @Test
    fun terminationBeforeDeliveryAckReacksCommittedMessageOnRedeliveryWithoutDuplicating(): Unit = runBlocking {
        val ackCalls = CopyOnWriteArrayList<String>()
        val deliveredEmissions = CopyOnWriteArrayList<String>()
        val persistence = InMemoryHubHttpOutboxPersistence().apply {
            markCommitted("MSG-ALREADY-SAVED")
        }

        val api = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) =
                HubSendMessageResult(true, 201)

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) = HubInboxPollResult(
                ok = true,
                httpStatus = 200,
                latestInboxSeq = 1L,
                messages = listOf(
                    HubInboxMessage(
                        messageId = "MSG-ALREADY-SAVED",
                        conversationId = "CONV-1",
                        senderDeviceId = "IT-550e8400-e29b-41d4-a716-446655440001",
                        senderName = "Victim",
                        senderRole = "VICTIM",
                        recipientDeviceId = "IT-660e8400-e29b-41d4-a716-446655440009",
                        recipientType = "DEVICE",
                        messageType = "TEXT",
                        content = "Already committed",
                        originalText = "Already committed",
                        sourceLanguage = "en",
                        targetLanguage = "en",
                        priority = "NORMAL",
                        attachmentId = null,
                        metadata = emptyMap(),
                        sentAtIso = "2026-12-03T10:00:00Z",
                        receivedAtIso = "2026-12-03T10:00:00Z",
                        deliveryStatus = "QUEUED_FOR_RECIPIENT",
                        replyToMessageId = null,
                        hubSeq = 1L,
                    ),
                ),
            )

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean {
                ackCalls.add(messageId)
                return true
            }

            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val transport = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(hubRole = HubDeviceRole.RESCUER, rescuerToken = "TEAM"),
            httpHubApi = api,
            deferHttpAckUntilPersisted = true,
            outboxPersistence = persistence,
        )
        try {
            val collectJob = async(start = CoroutineStart.UNDISPATCHED) {
                transport.incoming.collect { deliveredEmissions.add(it.id) }
            }
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) {
                while (!ackCalls.contains("MSG-ALREADY-SAVED")) delay(20)
            }
            collectJob.cancel()
            assertTrue("Committed SQLite message must NOT re-emit duplicate incoming event", deliveredEmissions.isEmpty())
            assertTrue("Retransmitted committed message must be ACKed", ackCalls.contains("MSG-ALREADY-SAVED"))
        } finally {
            transport.shutdown()
        }
    }

    @Test
    fun lostDeliveryAckResponsePersistsInQueueAndRetriesUntilConfirmed(): Unit = runBlocking {
        val persistence = InMemoryHubHttpOutboxPersistence()
        val ackAttempts = AtomicInteger(0)

        val api = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) =
                HubSendMessageResult(true, 201)

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) =
                HubInboxPollResult(true, latestInboxSeq = 0L, httpStatus = 200)

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = false
            override fun ackMessageWithStatus(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Int {
                val n = ackAttempts.incrementAndGet()
                return if (n < 3) 500 else 200 // First two ACKs fail/lost, 3rd succeeds
            }

            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val transport = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = api,
            deferHttpAckUntilPersisted = true,
            outboxPersistence = persistence,
        )
        try {
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) { transport.hubState.first { it.phase == HubConnectionPhase.READY } }
            transport.confirmIncomingPersisted("MSG-LOST-ACK")
            withTimeout(3_000) {
                while (ackAttempts.get() < 1) delay(20)
            }
            // Still in pending_acks after 1st failed response
            assertEquals(1, persistence.loadPendingAcks().size)

            // Wait for subsequent flush retries until 3rd succeeds and removes it cleanly
            withTimeout(5_000) {
                while (persistence.loadPendingAcks().isNotEmpty()) delay(50)
            }
            assertTrue(ackAttempts.get() >= 3)
        } finally {
            transport.shutdown()
        }
    }

    @Test
    fun offlineRetryAfterRestartReusesIdenticalSerializedPayloadAndMessageId(): Unit = runBlocking {
        val persistence = InMemoryHubHttpOutboxPersistence()
        val sentPayloads = CopyOnWriteArrayList<String>()

        val originalMsg = RadioMessage(
            id = "MSG-OFFLINE-RESTART-1",
            text = "Trapped under staircase",
            originalText = "Trapped under staircase",
            sourceLanguage = "en",
            targetLanguage = "en",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = 1764758400000L,
            conversationId = "CONV-IT-550e8400",
        )

        // Instance 1 (offline): saves exact serialized JSON before app dies
        val offlineClient = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = null,
            outboxPersistence = persistence,
        )
        assertTrue(offlineClient.queueHttpOutboxOffline(originalMsg))
        val persistedBeforeRestart = persistence.loadOutboxItems().single().payloadJson
        offlineClient.shutdown()

        // Instance 2 (restarted app comes online): sends IDENTICAL payloadJson
        val onlineApi = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject): HubSendMessageResult = error("use raw")
            override fun sendMessageRaw(baseUrl: String, network: android.net.Network?, token: String, payloadJson: String): HubSendMessageResult {
                sentPayloads.add(payloadJson)
                return HubSendMessageResult(true, 201, messageId = JSONObject(payloadJson).getString("message_id"))
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) =
                HubInboxPollResult(true, latestInboxSeq = 0L, httpStatus = 200)

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val restartedClient = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = onlineApi,
            outboxPersistence = persistence,
        )
        try {
            restartedClient.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) {
                while (sentPayloads.isEmpty()) delay(20)
            }
            assertEquals(persistedBeforeRestart, sentPayloads.single())
            withTimeout(3_000) {
                while (persistence.loadOutboxItems().isNotEmpty()) delay(20)
            }
        } finally {
            restartedClient.shutdown()
        }
    }

    @Test
    fun attachmentUploadRetryReusesPersistedAttachmentIdWithoutReuploading(): Unit = runBlocking {
        val tempFile = java.io.File.createTempFile("itantra-att-", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
            deleteOnExit()
        }
        val persistence = InMemoryHubHttpOutboxPersistence()
        val uploadCalls = AtomicInteger(0)
        val sendCalls = AtomicInteger(0)
        val sentPayloads = CopyOnWriteArrayList<String>()

        val msg = RadioMessage(
            id = "MSG-ATT-RETRY",
            text = "📷 Photo",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.SENT,
            messageType = "IMAGE",
            mediaMimeType = "image/jpeg",
        )
        val sha = DefaultUnoHttpHubClient.sha256Hex(tempFile.readBytes())
        persistence.saveOutboxItem(
            PersistedHttpOutboxItem(
                messageId = "MSG-ATT-RETRY",
                payloadJson = """{"message_id":"MSG-ATT-RETRY","message_type":"IMAGE","content":"📷 Photo","source_language":"en","target_language":"en","priority":"NORMAL","metadata":{"fileChecksum":"$sha"},"sent_at":"2026-12-03T10:00:00Z"}""",
                mediaPath = tempFile.absolutePath,
                mediaFileName = "photo.jpg",
                mediaMimeType = "image/jpeg",
                mediaSha256 = sha,
                attachmentId = null,
            ),
        )

        val api = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) = error("use raw")
            override fun sendMessageRaw(baseUrl: String, network: android.net.Network?, token: String, payloadJson: String): HubSendMessageResult {
                sentPayloads.add(payloadJson)
                val attempt = sendCalls.incrementAndGet()
                return if (attempt == 1) {
                    HubSendMessageResult(false, 503, error = "Hub temporarily unavailable")
                } else {
                    HubSendMessageResult(true, 201, messageId = "MSG-ATT-RETRY")
                }
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) =
                HubInboxPollResult(true, latestInboxSeq = 0L, httpStatus = 200)

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?): HubMediaUploadResult {
                uploadCalls.incrementAndGet()
                return HubMediaUploadResult(true, 201, attachmentId = "ATT-PERSIST-99", checksum = sha)
            }

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val t1 = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = api,
            outboxPersistence = persistence,
        )
        t1.onWifiSnapshot(edgeWifi())
        withTimeout(5_000) {
            while (sendCalls.get() < 1) delay(20)
        }
        assertEquals("ATT-PERSIST-99", persistence.loadOutboxItems().single().attachmentId)
        t1.shutdown()

        // Restart client after POST /api/messages 503 failure
        val t2 = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = api,
            outboxPersistence = persistence,
        )
        try {
            t2.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) {
                while (sendCalls.get() < 2) delay(20)
            }
            assertEquals("Media binary must be uploaded only once across retry", 1, uploadCalls.get())
            assertEquals("ATT-PERSIST-99", JSONObject(sentPayloads.last()).getString("attachment_id"))
        } finally {
            t2.shutdown()
        }
    }

    @Test
    fun expiredSession401RecoversSessionAndPreservesUnsentOutbox(): Unit = runBlocking {
        val persistence = InMemoryHubHttpOutboxPersistence()
        val regCount = AtomicInteger(0)
        val delivered = CopyOnWriteArrayList<String>()
        val rejected = CopyOnWriteArrayList<String>()

        val api = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String): HubRegistrationResult {
                val n = regCount.incrementAndGet()
                return HubRegistrationResult(true, 200, deviceId, role, "SES-$n", "tok-$n", deviceCredential = "cred-stable")
            }

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) = error("use raw")
            override fun sendMessageRaw(baseUrl: String, network: android.net.Network?, token: String, payloadJson: String): HubSendMessageResult {
                return if (token == "tok-1") {
                    HubSendMessageResult(false, 401, error = "Session expired")
                } else {
                    delivered.add(JSONObject(payloadJson).getString("message_id"))
                    HubSendMessageResult(true, 201, messageId = JSONObject(payloadJson).getString("message_id"))
                }
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) =
                HubInboxPollResult(true, latestInboxSeq = 0L, httpStatus = 200)

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val transport = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = api,
            outboxPersistence = persistence,
        )
        try {
            val rejJob = async(start = CoroutineStart.UNDISPATCHED) {
                transport.rejectedMessageIds.collect { rejected.add(it.first) }
            }
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) { transport.hubState.first { it.phase == HubConnectionPhase.READY } }
            assertTrue(transport.send(RadioMessage(id = "MSG-401-SURVIVE", text = "Still here", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT)))
            withTimeout(8_000) {
                while (!delivered.contains("MSG-401-SURVIVE")) delay(30)
            }
            rejJob.cancel()
            assertTrue("HTTP 401 must recover session instead of emitting rejection", rejected.isEmpty())
            assertTrue("Client must have re-authenticated at least once", regCount.get() >= 2)
        } finally {
            transport.shutdown()
        }
    }

    @Test
    fun separateSseAndInboxCursorsIgnoreLatestEventSeqFallback(): Unit = runBlocking {
        val inboxSinceQueries = CopyOnWriteArrayList<String>()
        val sseAfterQueries = CopyOnWriteArrayList<String>()
        val server = MiniHttpServer { path, query, _ ->
            when (path) {
                "/api/status" -> MiniHttpServer.MiniHttpResponse(body = """{"ok":true,"portal":"online","sos_enabled":true}""".toByteArray())
                "/api/devices/register" -> MiniHttpServer.MiniHttpResponse(body = """{"ok":true,"device_id":"IT-550e8400-e29b-41d4-a716-446655440001","verified_role":"VICTIM","session_id":"S1","session_token":"t1","device_credential":"c1"}""".toByteArray())
                "/api/conversations" -> MiniHttpServer.MiniHttpResponse(body = """{"conversations":[]}""".toByteArray())
                "/api/devices" -> MiniHttpServer.MiniHttpResponse(body = """{"devices":[]}""".toByteArray())
                "/api/inbox" -> {
                    inboxSinceQueries.add(query)
                    val body = if (inboxSinceQueries.size == 1) {
                        """{"messages":[],"sent_statuses":[],"latest_event_seq":999,"latest_inbox_seq":3}""".toByteArray()
                    } else {
                        """{"messages":[],"sent_statuses":[],"latest_event_seq":999}""".toByteArray()
                    }
                    MiniHttpServer.MiniHttpResponse(body = body)
                }
                "/api/events" -> {
                    sseAfterQueries.add(query)
                    MiniHttpServer.MiniHttpResponse(
                        headers = mapOf("Content-Type" to "text/event-stream"),
                        body = "id: 500\nevent: heartbeat\ndata: {}\n\n".toByteArray(),
                    )
                }
                else -> MiniHttpServer.MiniHttpResponse(status = 404)
            }
        }
        val baseUrl = "http://127.0.0.1:${server.port}"

        val directPoll = DefaultUnoHttpHubClient.fetchInbox(baseUrl, null, "t1", 0L)
        assertEquals(3L, directPoll.latestInboxSeq)
        val noFallbackPoll = DefaultUnoHttpHubClient.fetchInbox(baseUrl, null, "t1", 3L)
        assertEquals(-1L, noFallbackPoll.latestInboxSeq)

        val transport = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(httpBaseUrl = baseUrl),
        )
        try {
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) { transport.hubState.first { it.phase == HubConnectionPhase.READY } }
            withTimeout(5_000) {
                while (sseAfterQueries.size < 2 || inboxSinceQueries.size < 4) delay(30)
            }
            assertTrue("SSE cursor must advance to 500", sseAfterQueries.any { it == "after_seq=500" })
            assertTrue("Inbox cursor must NEVER use SSE/latest_event_seq 500 or 999", inboxSinceQueries.none { it.contains("500") || it.contains("999") })
            assertFalse("Plain HTTP must keep crypto verification NONE while marking roleVerified=true", transport.hubState.value.verificationStatus == HubVerificationStatus.VERIFIED)
            assertTrue(transport.hubState.value.roleVerified)
        } finally {
            transport.shutdown()
            server.stop()
        }
    }

    @Test
    fun voiceImageAndGeneralFileTransfersEnforceSha256AndSameOriginDownload(): Unit = runBlocking {
        val voiceBytes = ByteArray(128) { 0x11 }
        val imgBytes = ByteArray(128) { 0x22 }
        val fileBytes = ByteArray(128) { 0x33 }
        val uploadedTypes = CopyOnWriteArrayList<Triple<String, String, String>>()
        val validSha = DefaultUnoHttpHubClient.sha256Hex(fileBytes)
        val seenAuthOnValid = CopyOnWriteArrayList<String?>()

        val server = MiniHttpServer { path, _, headers ->
            when (path) {
                "/api/media/ATT-GOOD" -> {
                    seenAuthOnValid.add(headers["authorization"])
                    MiniHttpServer.MiniHttpResponse(
                        headers = mapOf("X-File-Checksum" to validSha, "X-File-Sha256" to validSha),
                        body = fileBytes,
                    )
                }
                "/api/media/ATT-NO-SUM" -> MiniHttpServer.MiniHttpResponse(body = fileBytes)
                "/api/media/ATT-BAD-SUM" -> MiniHttpServer.MiniHttpResponse(
                    headers = mapOf("X-File-Checksum" to "0000000000000000000000000000000000000000000000000000000000000000"),
                    body = fileBytes,
                )
                else -> MiniHttpServer.MiniHttpResponse(status = 404)
            }
        }
        val baseUrl = "http://127.0.0.1:${server.port}"

        val rogueHits = AtomicInteger(0)
        val rogueServer = MiniHttpServer { _, _, _ ->
            rogueHits.incrementAndGet()
            MiniHttpServer.MiniHttpResponse(headers = mapOf("X-File-Checksum" to validSha), body = fileBytes)
        }

        try {
            // Item 9: Download checksum required and verified
            val okDownload = DefaultUnoHttpHubClient.downloadMedia(baseUrl, null, "bearer-secret", "/api/media/ATT-GOOD")
            assertNotNull(okDownload)
            assertEquals("Bearer bearer-secret", seenAuthOnValid.single())
            assertNull("Missing X-File-Checksum/X-File-Sha256 must fail", DefaultUnoHttpHubClient.downloadMedia(baseUrl, null, "bearer-secret", "/api/media/ATT-NO-SUM"))
            assertNull("Mismatched checksum must fail", DefaultUnoHttpHubClient.downloadMedia(baseUrl, null, "bearer-secret", "/api/media/ATT-BAD-SUM"))

            // Item 14: External origin must NEVER be contacted with bearer token
            val blockedExternal = DefaultUnoHttpHubClient.downloadMedia(baseUrl, null, "bearer-secret", "http://127.0.0.1:${rogueServer.port}/steal")
            assertNull(blockedExternal)
            assertEquals("External origin must never receive HTTP request/Bearer token", 0, rogueHits.get())
        } finally {
            server.stop()
            rogueServer.stop()
        }

        // Item 12: Voice, image, and general file queuing + upload through HubWifiTransport
        val mockApi = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("UNO Q", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(true, 200, deviceId, role, "SES-1", "tok-1")

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = true
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject): HubSendMessageResult {
                uploadedTypes.add(Triple(payload.getString("message_type"), payload.getString("attachment_id"), payload.getJSONObject("metadata").optString("fileChecksum")))
                return HubSendMessageResult(true, 201, messageId = payload.getString("message_id"))
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) =
                HubInboxPollResult(true, latestInboxSeq = 0L, httpStatus = 200)

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(true, 201, attachmentId = "ATT-$fileName", checksum = DefaultUnoHttpHubClient.sha256Hex(bytes))

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                while (shouldContinue()) Thread.sleep(40)
            }
        }

        val transport = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(),
            httpHubApi = mockApi,
            outboxPersistence = InMemoryHubHttpOutboxPersistence(),
        )
        try {
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) { transport.hubState.first { it.phase == HubConnectionPhase.READY } }
            assertTrue(transport.sendMediaMessage(RadioMessage(id = "MSG-VOICE", text = "Need water", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, messageType = "VOICE", mediaMimeType = "audio/wav", recordedDurationMs = 2000), voiceBytes, "voice.wav", "audio/wav"))
            assertTrue(transport.sendMediaMessage(RadioMessage(id = "MSG-IMG", text = "Photo", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, messageType = "IMAGE", mediaMimeType = "image/jpeg"), imgBytes, "photo.jpg", "image/jpeg"))
            assertTrue(transport.sendMediaMessage(RadioMessage(id = "MSG-FILE", text = "Map PDF", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, messageType = "FILE", mediaMimeType = "application/pdf"), fileBytes, "map.pdf", "application/pdf"))

            withTimeout(5_000) {
                while (uploadedTypes.size < 3) delay(20)
            }
            assertEquals(setOf("VOICE", "IMAGE", "FILE"), uploadedTypes.map { it.first }.toSet())
            assertTrue(uploadedTypes.all { it.third.length == 64 })
        } finally {
            transport.shutdown()
        }
    }

    @Test
    fun noUnintendedTcpDowngradeWhenHttp8082IsUnavailable(): Unit = runBlocking {
        val tcpAccepted = AtomicInteger(0)
        val serverSocket = ServerSocket(0)
        val acceptThread = Thread {
            while (!serverSocket.isClosed) {
                runCatching {
                    serverSocket.accept().use { tcpAccepted.incrementAndGet() }
                }
            }
        }.apply { start() }

        val failingHttp = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?): UnoPortalStatus? = null
            override fun registerDevice(baseUrl: String, network: android.net.Network?, deviceId: String, deviceName: String, userName: String, role: String, appVersion: String, publicKey: String?, languageCode: String, rescuerToken: String) =
                HubRegistrationResult(false, 0)
            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String) = false
            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: JSONObject) = HubSendMessageResult(false, 0)
            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()
            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long) = HubInboxPollResult(false)
            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = false
            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String) = false
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) = HubMediaUploadResult(false, 0)
            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) = Unit
        }

        // Default port 8082 HTTP mode (`preferLegacyTcp = false`): MUST NOT connect to legacy TCP even if port is open!
        val transport = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            socketConnector = { host, _, _, _ -> java.net.Socket(host, serverSocket.localPort) },
            mdnsDiscoverer = null,
            trustPersistence = TestTrustPersistence(
                overridePort = EdgeHubConfig.DEFAULT_PORT,
                httpBaseUrl = "http://127.0.0.1:18082",
                preferLegacyTcp = false,
            ),
            httpHubApi = failingHttp,
            portalClient = object : UnoPortalProbe {
                override fun probeStatus(host: String, port: Int, network: android.net.Network?): UnoPortalStatus? = null
                override fun submitSos(host: String, port: Int, network: android.net.Network?, requestId: java.util.UUID, category: String, name: String, location: String, description: String) =
                    UnoSosSubmissionResult(false, 0)
            },
        )
        try {
            transport.onWifiSnapshot(edgeWifi())
            withTimeout(5_000) {
                transport.hubState.first { it.phase == HubConnectionPhase.LINK_LOST }
            }
            delay(300)
            assertEquals("Default port 8082 mode must never downgrade automatically to TCP", 0, tcpAccepted.get())
        } finally {
            transport.shutdown()
            runCatching { serverSocket.close() }
            acceptThread.join(300)
        }
    }

    @Test
    fun sosDuplicationPreventionUsesPort8082PrimaryAndPort80FallbackOnly() {
        assertFalse(
            "When port 8082 is active, port 80 SOS portal must NOT be called (prevents duplicate incident)",
            DefaultUnoPortalClient.shouldFallbackToPort80(
                isHubWifiLink = true,
                http8082Active = true,
                wifiConnected = true,
                unoPortalActive = true,
            ),
        )
        assertTrue(
            "When port 8082 is inactive and port 80 portal is online, fallback to port 80 SOS is permitted",
            DefaultUnoPortalClient.shouldFallbackToPort80(
                isHubWifiLink = true,
                http8082Active = false,
                wifiConnected = true,
                unoPortalActive = true,
            ),
        )
        assertFalse(
            "When disconnected from Wi-Fi, port 80 SOS must not be called",
            DefaultUnoPortalClient.shouldFallbackToPort80(
                isHubWifiLink = true,
                http8082Active = false,
                wifiConnected = false,
                unoPortalActive = false,
            ),
        )
    }
}
