package org.itantra.app.transport

import android.net.Network
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.conversationWith
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VictimSimplifiedChatTest {

    @Test
    fun uiConnectionStatusDistinguishesWifiConnectingConnectedHubUnavailableAndDisconnected() {
        assertEquals(
            HubUiConnectionStatus.DISCONNECTED,
            HubConnectionSnapshot(phase = HubConnectionPhase.DISCONNECTED, wifiConnected = false).uiConnectionStatus,
        )
        // SSID detected alone must never report CONNECTED
        for (phase in listOf(
            HubConnectionPhase.EDGE_WIFI_DETECTED,
            HubConnectionPhase.DISCOVERING_HUB,
            HubConnectionPhase.CONNECTING,
            HubConnectionPhase.AUTHENTICATING,
            HubConnectionPhase.REGISTERING_NODE,
            HubConnectionPhase.RECONNECTING,
        )) {
            assertEquals(
                HubUiConnectionStatus.CONNECTING,
                HubConnectionSnapshot(
                    phase = phase,
                    wifiConnected = true,
                    ssidState = EdgeSsidState.ITANTRA_EDGE,
                ).uiConnectionStatus,
            )
        }
        // Wi-Fi attached + port 8082 unreachable -> HUB_UNAVAILABLE
        assertEquals(
            HubUiConnectionStatus.HUB_UNAVAILABLE,
            HubConnectionSnapshot(
                phase = HubConnectionPhase.LINK_LOST,
                wifiConnected = true,
                ssidState = EdgeSsidState.ITANTRA_EDGE,
            ).uiConnectionStatus,
        )
        // Only READY reports CONNECTED
        assertEquals(
            HubUiConnectionStatus.CONNECTED,
            HubConnectionSnapshot(
                phase = HubConnectionPhase.READY,
                wifiConnected = true,
                ssidState = EdgeSsidState.ITANTRA_EDGE,
                roleVerified = true,
            ).uiConnectionStatus,
        )
    }

    @Test
    fun victimRescueTeamConversationMatchesRepliesAndDoesNotRelyOnEveryone() {
        val victimId = "IT-11111111-1111-4111-8111-111111111111"
        val rescuerId = "IT-22222222-2222-4222-8222-222222222222"
        val convId = "CONV-RESCUE-001"

        val sent = RadioMessage(
            id = "MSG-1",
            text = "Need water near gate 2",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.SENT,
            state = DeliveryState.QUEUED_FOR_RECIPIENT,
            recipientId = EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
            recipientName = EdgeHubConfig.RESCUE_TEAM_DISPLAY_NAME,
            senderId = victimId,
            conversationId = convId,
        )
        val rescuerReply = RadioMessage(
            id = "MSG-2",
            text = "Team on the way",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.RECEIVED,
            state = DeliveryState.ACKNOWLEDGED,
            recipientId = victimId,
            recipientName = "Victim",
            senderId = rescuerId,
            senderName = "Rescuer A",
            senderRole = "RESCUER",
            conversationId = convId,
        )
        val all = listOf(sent, rescuerReply)

        val rescueThread = all.conversationWith(
            EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
            conversationId = convId,
        )
        assertEquals(listOf("MSG-1", "MSG-2"), rescueThread.map { it.id })

        // Broadcast Everyone filter must NOT be relied on for private victim replies
        val everyoneThread = all.conversationWith(null)
        assertTrue(everyoneThread.isEmpty())
    }

    @Test
    fun disconnectReconnectDeliversPendingWithoutDuplicatesAndTestLinkProbesHttp() = runBlocking {
        val apiReachable = AtomicBoolean(true)
        val sentPayloads = CopyOnWriteArrayList<String>()
        val deliveredToVictim = CopyOnWriteArrayList<HubInboxMessage>()
        val probeCount = AtomicInteger(0)

        val fakeApi = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: Network?): UnoPortalStatus? {
                probeCount.incrementAndGet()
                return if (apiReachable.get()) {
                    UnoPortalStatus("iTantra EDGE", "offline", true, true, "10.42.0.1", true)
                } else null
            }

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
            ): HubRegistrationResult = HubRegistrationResult(
                ok = true,
                httpStatus = 200,
                deviceId = deviceId,
                verifiedRole = "VICTIM",
                sessionId = "SES-1",
                sessionToken = "tok-1",
                deviceCredential = "cred-1",
            )

            override fun heartbeat(baseUrl: String, network: Network?, token: String): Boolean = apiReachable.get()

            override fun sendMessage(
                baseUrl: String,
                network: Network?,
                token: String,
                payload: JSONObject,
            ): HubSendMessageResult {
                sentPayloads.add(payload.optString("message_id"))
                return HubSendMessageResult(
                    ok = true,
                    httpStatus = 201,
                    messageId = payload.optString("message_id"),
                    conversationId = "CONV-VICTIM-1",
                    deliveryStatus = "QUEUED_FOR_RECIPIENT",
                )
            }

            override fun fetchConversations(baseUrl: String, network: Network?, token: String): List<HubConversationSummary> =
                emptyList()

            override fun fetchDevices(baseUrl: String, network: Network?, token: String): List<DirectContact> =
                emptyList()

            override fun fetchInbox(baseUrl: String, network: Network?, token: String, sinceSeq: Long): HubInboxPollResult {
                val pending = deliveredToVictim.filter { it.hubSeq > sinceSeq }
                return HubInboxPollResult(
                    ok = apiReachable.get(),
                    messages = pending,
                    latestInboxSeq = pending.maxOfOrNull { it.hubSeq } ?: sinceSeq.coerceAtLeast(0L),
                    httpStatus = if (apiReachable.get()) 200 else 0,
                )
            }

            override fun ackMessage(baseUrl: String, network: Network?, token: String, messageId: String): Boolean = true
            override fun markRead(baseUrl: String, network: Network?, token: String, messageId: String): Boolean = true
            override fun uploadMedia(
                baseUrl: String,
                network: Network?,
                token: String,
                bytes: ByteArray,
                fileName: String,
                mimeType: String,
                conversationId: String?,
                messageId: String?,
            ): HubMediaUploadResult = HubMediaUploadResult(false, 404)

            override fun downloadMedia(baseUrl: String, network: Network?, token: String, urlOrPath: String): ByteArray? = null
            override fun streamEvents(
                baseUrl: String,
                network: Network?,
                token: String,
                afterSeq: Long,
                shouldContinue: () -> Boolean,
                onEvent: (HubSseEvent) -> Unit,
            ) = Unit
        }

        val inMemoryOutbox = linkedMapOf<String, PersistedHttpOutboxItem>()
        val persistence = object : HubHttpOutboxPersistence {
            override fun saveOutboxItem(item: PersistedHttpOutboxItem) { inMemoryOutbox[item.messageId] = item }
            override fun updateOutboxAttachment(messageId: String, attachmentId: String, payloadJson: String) = Unit
            override fun loadOutboxItems(): List<PersistedHttpOutboxItem> = inMemoryOutbox.values.toList()
            override fun removeOutboxItem(messageId: String) { inMemoryOutbox.remove(messageId) }
            override fun enqueuePendingAck(messageId: String, kind: String) = Unit
            override fun loadPendingAcks(): List<PersistedAckItem> = emptyList()
            override fun removePendingAck(messageId: String, kind: String) = Unit
            override fun hasCommittedMessage(messageId: String): Boolean = false
        }

        val transport = HubWifiTransport(
            context = null,
            overrideNodeId = "IT-33333333-3333-4333-8333-333333333333",
            crypto = NodeCrypto(),
            httpHubApi = fakeApi,
            outboxPersistence = persistence,
            deferHttpAckUntilPersisted = false,
        )
        transport.setProfile("Victim", "en")

        val edgeWifi = EdgeWifiSnapshot(
            wifiConnected = true,
            rawSsid = "\"iTantra-EDGE\"",
            normalizedSsid = "iTantra-EDGE",
            ssidState = EdgeSsidState.ITANTRA_EDGE,
            gatewayIp = "10.42.0.1",
            localIp = "10.42.0.22",
        )

        try {
            transport.onWifiSnapshot(edgeWifi)
            withTimeout(5_000) {
                while (transport.hubState.value.phase != HubConnectionPhase.READY) delay(25)
            }
            assertEquals(HubUiConnectionStatus.CONNECTED, transport.hubState.value.uiConnectionStatus)

            val probeDeferred = launch {
                val rtt = withTimeout(3_000) { transport.probeResults.first() }
                assertTrue(rtt >= 1L)
            }
            assertTrue(transport.testLink())
            probeDeferred.join()
            assertTrue(probeCount.get() >= 2)

            // Disconnect Wi-Fi -> immediately DISCONNECTED
            transport.onWifiSnapshot(EdgeWifiSnapshot(wifiConnected = false, ssidState = EdgeSsidState.NOT_CONNECTED))
            assertEquals(HubUiConnectionStatus.DISCONNECTED, transport.hubState.value.uiConnectionStatus)

            // Queue message offline in persistent outbox
            val offlineMsg = RadioMessage(
                id = "MSG-OFFLINE-1",
                text = "Help please",
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.NORMAL,
                direction = MessageDirection.SENT,
                state = DeliveryState.QUEUED,
                recipientId = EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
            )
            assertTrue(transport.queueHttpOutboxOffline(offlineMsg))
            assertEquals(1, inMemoryOutbox.size)

            // Reconnect Wi-Fi while port 8082 API is unavailable -> HUB_UNAVAILABLE
            apiReachable.set(false)
            transport.onWifiSnapshot(edgeWifi)
            withTimeout(5_000) {
                while (transport.hubState.value.uiConnectionStatus != HubUiConnectionStatus.HUB_UNAVAILABLE) delay(25)
            }
            assertFalse(transport.isHttpModeActive())

            // Bring API back online -> reconnects, flushes queued message once, receives rescuer reply
            deliveredToVictim.add(
                HubInboxMessage(
                    messageId = "MSG-REPLY-1",
                    conversationId = "CONV-VICTIM-1",
                    senderDeviceId = "IT-44444444-4444-4444-8444-444444444444",
                    senderName = "Rescuer",
                    senderRole = "RESCUER",
                    recipientDeviceId = transport.nodeId,
                    recipientType = "DEVICE",
                    messageType = "TEXT",
                    content = "Copy that",
                    originalText = null,
                    sourceLanguage = "en",
                    targetLanguage = "en",
                    priority = "NORMAL",
                    attachmentId = null,
                    metadata = emptyMap(),
                    sentAtIso = "2026-12-03T13:30:00Z",
                    receivedAtIso = "2026-12-03T13:30:00Z",
                    deliveryStatus = "QUEUED_FOR_RECIPIENT",
                    replyToMessageId = "MSG-OFFLINE-1",
                    hubSeq = 10L,
                ),
            )
            val incomingJob = launch {
                val pkt = withTimeout(5_000) { transport.incoming.first() }
                assertEquals("MSG-REPLY-1", pkt.id)
                assertEquals("CONV-VICTIM-1", pkt.conversationId)
            }
            apiReachable.set(true)
            transport.reconnectNow()
            withTimeout(5_000) {
                while (transport.hubState.value.uiConnectionStatus != HubUiConnectionStatus.CONNECTED) delay(25)
                while (sentPayloads.isEmpty()) delay(25)
            }
            incomingJob.join()
            delay(200)
            assertEquals(listOf("MSG-OFFLINE-1"), sentPayloads)
            assertTrue(inMemoryOutbox.isEmpty())
            assertEquals("CONV-VICTIM-1", transport.activeVictimConversationId())
        } finally {
            transport.shutdown()
        }
    }
}
