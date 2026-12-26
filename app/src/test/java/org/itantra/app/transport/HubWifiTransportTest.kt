package org.itantra.app.transport

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.itantra.app.EdgeAutoAction
import org.itantra.app.EdgeAutoLaunchPolicy
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.wire.SessionWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubWifiTransportTest {

    @Test
    fun ssidMatcherHandlesQuotesUnknownAndOtherNetworks() {
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "\"iTantra Edge\""))
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "iTantra Edge"))
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "\"iTantra-EDGE\""))
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "iTantra-EDGE"))
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "\"itantra-offline\""))
        assertEquals(EdgeSsidState.ITANTRA_EDGE, EdgeSsidMatcher.classify(true, "itantra-offline"))
        assertEquals(EdgeSsidState.UNKNOWN_SSID, EdgeSsidMatcher.classify(true, "<unknown ssid>"))
        assertEquals(EdgeSsidState.UNKNOWN_SSID, EdgeSsidMatcher.classify(true, "\"<UNKNOWN SSID>\""))
        assertEquals(EdgeSsidState.UNKNOWN_SSID, EdgeSsidMatcher.classify(true, null))
        assertEquals(EdgeSsidState.OTHER_WIFI, EdgeSsidMatcher.classify(true, "\"HomeWifi\""))
        assertEquals(EdgeSsidState.NOT_CONNECTED, EdgeSsidMatcher.classify(false, "\"iTantra Edge\""))
        assertEquals(null, EdgeSsidMatcher.normalizeBssid("02:00:00:00:00:00"))
        assertEquals(null, EdgeSsidMatcher.normalizeBssid("<unknown bssid>"))
        assertEquals("AA:BB:CC:DD:EE:FF", EdgeSsidMatcher.normalizeBssid(" aa:bb:cc:dd:ee:ff "))
    }

    @Test
    fun endpointPlannerPrioritizesConfiguredMdnsThenGateway() {
        val candidates = HubEndpointPlanner.buildCandidates(
            configuredHost = "192.168.4.10",
            configuredPort = 29000,
            mdnsCandidates = listOf(HubEndpointCandidate("192.168.4.2", 28973, "mdns")),
            gatewayIp = "192.168.4.1",
        )
        assertEquals(3, candidates.size)
        assertEquals("configured", candidates[0].source)
        assertEquals("192.168.4.10", candidates[0].host)
        assertEquals(29000, candidates[0].port)
        assertEquals("mdns", candidates[1].source)
        assertEquals("gateway", candidates[2].source)
    }

    @Test
    fun identityVerifierRejectsUnkeyedOrMismatchedHubEvenOnEdgeSsid() {
        val hubCrypto = NodeCrypto()
        val unkeyed = WireFrame.Hello("uno-hub-1", "UNO Q Hub", "en", publicKey = null)
        assertFalse(HubIdentityVerifier.verify(unkeyed).accepted)

        val valid = WireFrame.Hello("uno-hub-1", "UNO Q Hub", "en", publicKey = hubCrypto.publicKey)
        val ok = HubIdentityVerifier.verify(valid)
        assertTrue(ok.accepted)
        assertNotNull(ok.fingerprint)

        // Matching pin succeeds; altered hub key (TOFU mismatch) fails.
        assertTrue(HubIdentityVerifier.verify(valid, pinnedKeyOrFingerprint = ok.fingerprint).accepted)
        assertFalse(
            HubIdentityVerifier.verify(
                valid,
                knownFingerprintForNode = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55",
            ).accepted,
        )
    }

    @Test
    fun autoLaunchPolicyFollowsAndroidBackgroundLaunchRules() {
        assertEquals(
            EdgeAutoAction.IN_APP_NAVIGATE,
            EdgeAutoLaunchPolicy.decideAction(
                isAppForeground = true,
                sdkInt = 35,
                previousEdgeActive = false,
                currentEdgeActive = true,
                phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
                previousPhase = HubConnectionPhase.DISCONNECTED,
            ),
        )
        assertEquals(
            EdgeAutoAction.HIGH_PRIORITY_NOTIFICATION_ONLY,
            EdgeAutoLaunchPolicy.decideAction(
                isAppForeground = false,
                sdkInt = 35,
                previousEdgeActive = false,
                currentEdgeActive = true,
                phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
                previousPhase = HubConnectionPhase.DISCONNECTED,
            ),
        )
        assertEquals(
            EdgeAutoAction.ATTEMPT_LAUNCH_AND_NOTIFY,
            EdgeAutoLaunchPolicy.decideAction(
                isAppForeground = false,
                sdkInt = 33,
                previousEdgeActive = false,
                currentEdgeActive = true,
                phase = HubConnectionPhase.EDGE_WIFI_DETECTED,
                previousPhase = HubConnectionPhase.DISCONNECTED,
            ),
        )
        assertEquals(
            EdgeAutoAction.CLEAR,
            EdgeAutoLaunchPolicy.decideAction(
                isAppForeground = false,
                sdkInt = 35,
                previousEdgeActive = true,
                currentEdgeActive = false,
                phase = HubConnectionPhase.DISCONNECTED,
                previousPhase = HubConnectionPhase.READY,
            ),
        )
    }

    @Test
    fun survivorAndRescuerAutoConnectAndExchangeBidirectionalMessagesThroughUnoQHub(): Unit = runBlocking {
        val mockHub = MockUnoQHubServer(presentCrypto = true)
        mockHub.start()
        val port = mockHub.port

        val survivorTrust = InMemoryTrustPersistence(overridePort = port)
        val rescuerTrust = InMemoryTrustPersistence(overridePort = port)
        val survivor = HubWifiTransport(
            overrideNodeId = "surv-101",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = survivorTrust,
        )
        val rescuer = HubWifiTransport(
            overrideNodeId = "resc-202",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = rescuerTrust,
        )

        try {
            val edgeWifi = EdgeWifiSnapshot(
                wifiConnected = true,
                rawSsid = "\"iTantra Edge\"",
                normalizedSsid = "iTantra Edge",
                ssidState = EdgeSsidState.ITANTRA_EDGE,
                gatewayIp = "127.0.0.1",
            )
            survivor.onWifiSnapshot(edgeWifi)
            rescuer.onWifiSnapshot(edgeWifi)

            withTimeout(8_000) {
                survivor.hubState.first { it.phase == HubConnectionPhase.READY }
                rescuer.hubState.first { it.phase == HubConnectionPhase.READY }
                survivor.contacts.first { list -> list.any { it.id == "resc-202" } }
                rescuer.contacts.first { list -> list.any { it.id == "surv-101" } }
            }

            assertEquals("surv-101", survivor.hubState.value.registeredNodeId)
            assertEquals("resc-202", rescuer.hubState.value.registeredNodeId)
            assertEquals(HubVerificationStatus.VERIFIED, survivor.hubState.value.verificationStatus)
            assertEquals(HubVerificationStatus.VERIFIED, rescuer.hubState.value.verificationStatus)

            // 1. Survivor -> UNO Q -> Rescuer (private encrypted S-NeTRA packet)
            val incomingOnRescuer = async {
                withTimeout(5_000) { rescuer.incoming.first() }
            }
            val ackOnSurvivor = async {
                withTimeout(5_000) { survivor.acknowledged.first() }
            }
            val sosMessage = RadioMessage(
                id = "msg-sos-1",
                text = "Need water near gate 3",
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.EMERGENCY,
                direction = MessageDirection.SENT,
                recipientId = "resc-202",
                recipientName = "Rescuer",
            )
            assertTrue(survivor.send(sosMessage))
            val deliveredToRescuer = incomingOnRescuer.await()
            assertEquals("msg-sos-1", deliveredToRescuer.id)
            assertEquals("Need water near gate 3", deliveredToRescuer.text)
            assertEquals("surv-101", deliveredToRescuer.originId)
            assertEquals("msg-sos-1", ackOnSurvivor.await())
            withTimeout(2_000) {
                survivor.messageTxBytes.first { (it["msg-sos-1"] ?: 0L) > 0L }
            }

            // 2. Rescuer -> UNO Q -> Survivor (reply)
            val incomingOnSurvivor = async {
                withTimeout(5_000) { survivor.incoming.first() }
            }
            val reply = RadioMessage(
                id = "msg-reply-2",
                text = "Rescuer reaching you now",
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.NORMAL,
                direction = MessageDirection.SENT,
                recipientId = "surv-101",
                recipientName = "Survivor",
            )
            assertTrue(rescuer.send(reply))
            val deliveredReply = incomingOnSurvivor.await()
            assertEquals("msg-reply-2", deliveredReply.id)
            assertEquals("Rescuer reaching you now", deliveredReply.text)
            assertEquals("resc-202", deliveredReply.originId)

            // 2b. When rescuer disconnects from hub, empty peer Directory clears offline contact
            rescuer.disconnect(userInitiated = true)
            withTimeout(5_000) {
                survivor.contacts.first { list -> list.none { it.id == "resc-202" } }
            }

            // 3. Disconnecting off iTantra Edge transitions cleanly to DISCONNECTED
            survivor.onWifiSnapshot(EdgeWifiSnapshot(wifiConnected = false, ssidState = EdgeSsidState.NOT_CONNECTED))
            withTimeout(3_000) {
                survivor.hubState.first { it.phase == HubConnectionPhase.DISCONNECTED && !it.isHubConnected }
            }
        } finally {
            survivor.shutdown()
            rescuer.shutdown()
            mockHub.stop()
        }
    }

    @Test
    fun rejectsUnauthenticatedServerEvenWhenConnectedToEdgeSsid(): Unit = runBlocking {
        val rogueServer = MockUnoQHubServer(presentCrypto = false)
        rogueServer.start()
        val client = HubWifiTransport(
            overrideNodeId = "surv-999",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = rogueServer.port),
        )
        try {
            client.onWifiSnapshot(
                EdgeWifiSnapshot(
                    wifiConnected = true,
                    normalizedSsid = "iTantra Edge",
                    ssidState = EdgeSsidState.ITANTRA_EDGE,
                    gatewayIp = "127.0.0.1",
                ),
            )
            withTimeout(8_000) {
                client.hubState.first { it.verificationStatus == HubVerificationStatus.REJECTED }
            }
            assertFalse(client.hubState.value.isReady)
            assertTrue(client.hubState.value.isWifiOnlyNotReady)
        } finally {
            client.shutdown()
            rogueServer.stop()
        }
    }

    @Test
    fun bssidRoamingTriggersCleanPoleReconnect(): Unit = runBlocking {
        val mockHub = MockUnoQHubServer(presentCrypto = true)
        mockHub.start()
        val survivor = HubWifiTransport(
            overrideNodeId = "surv-roam",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = mockHub.port),
        )
        try {
            val pole1 = EdgeWifiSnapshot(
                wifiConnected = true,
                rawSsid = "\"iTantra Edge\"",
                normalizedSsid = "iTantra Edge",
                bssid = "AA:11:22:33:44:55",
                ssidState = EdgeSsidState.ITANTRA_EDGE,
                gatewayIp = "127.0.0.1",
                localIp = "192.168.4.2",
            )
            survivor.onWifiSnapshot(pole1)
            withTimeout(5_000) { survivor.hubState.first { it.phase == HubConnectionPhase.READY } }
            val initialConnections = mockHub.acceptedCount

            // Roaming onto next streetlight pole changes BSSID while SSID stays "iTantra Edge".
            survivor.onWifiSnapshot(pole1.copy(bssid = "BB:11:22:33:44:66"))
            withTimeout(5_000) {
                survivor.hubState.first { it.phase == HubConnectionPhase.READY && mockHub.acceptedCount > initialConnections }
            }
            assertTrue(mockHub.acceptedCount > initialConnections)
        } finally {
            survivor.shutdown()
            mockHub.stop()
        }
    }

    @Test
    fun utfJsonRelayAndNewlineJsonFramingModesExchangeMessages(): Unit = runBlocking {
        for (mode in listOf(HubWireFramingMode.UTF_JSON_RELAY, HubWireFramingMode.NEWLINE_JSON)) {
            val mockHub = MockUnoQHubServer(presentCrypto = true, framingMode = mode)
            mockHub.start()
            val trust = InMemoryTrustPersistence(overridePort = mockHub.port, framingMode = mode)
            val survivor = HubWifiTransport(
                overrideNodeId = "surv-${mode.name}",
                crypto = NodeCrypto(),
                socketConnector = DirectTcpConnector,
                mdnsDiscoverer = null,
                trustPersistence = trust,
            )
            val rescuer = HubWifiTransport(
                overrideNodeId = "resc-${mode.name}",
                crypto = NodeCrypto(),
                socketConnector = DirectTcpConnector,
                mdnsDiscoverer = null,
                trustPersistence = trust,
            )
            try {
                val edgeWifi = EdgeWifiSnapshot(
                    wifiConnected = true,
                    normalizedSsid = "iTantra Edge",
                    ssidState = EdgeSsidState.ITANTRA_EDGE,
                    gatewayIp = "127.0.0.1",
                )
                survivor.onWifiSnapshot(edgeWifi)
                rescuer.onWifiSnapshot(edgeWifi)
                withTimeout(6_000) {
                    survivor.hubState.first { it.phase == HubConnectionPhase.READY }
                    rescuer.hubState.first { it.phase == HubConnectionPhase.READY }
                }
                val incomingOnRescuer = async { withTimeout(5_000) { rescuer.incoming.first() } }
                assertTrue(
                    survivor.send(
                        RadioMessage(
                            id = "msg-${mode.name}",
                            text = "Test message via ${mode.name}",
                            sourceLanguage = "en",
                            targetLanguage = "en",
                            priority = MessagePriority.NORMAL,
                            direction = MessageDirection.SENT,
                        ),
                    ),
                )
                val packet = incomingOnRescuer.await()
                assertEquals("msg-${mode.name}", packet.id)
                assertEquals("Test message via ${mode.name}", packet.text)
            } finally {
                survivor.shutdown()
                rescuer.shutdown()
                mockHub.stop()
            }
        }
    }

    @Test
    fun unoPortalProbeDetectsPort80StatusAndSubmitsIdempotentSosWhenRelayPortIsClosed(): Unit = runBlocking {
        val unusedPort = ServerSocket(0).use { it.localPort }
        var capturedRequestId: java.util.UUID? = null
        var capturedCategory: String? = null
        val fakePortal = object : UnoPortalProbe {
            override fun probeStatus(host: String, port: Int, network: android.net.Network?): UnoPortalStatus =
                UnoPortalStatus(
                    system = "iTantra EDGE",
                    mode = "offline",
                    portalOnline = true,
                    sosEnabled = true,
                    gatewayIp = host,
                    remoteDispatchEnabled = false,
                )

            override fun submitSos(
                host: String,
                port: Int,
                network: android.net.Network?,
                requestId: java.util.UUID,
                category: String,
                name: String,
                location: String,
                description: String,
            ): UnoSosSubmissionResult {
                capturedRequestId = requestId
                capturedCategory = category
                return UnoSosSubmissionResult(ok = true, httpStatus = 201, incidentId = "SOS-ABCDEF1234567890")
            }
        }
        val survivor = HubWifiTransport(
            overrideNodeId = "surv-uno-portal",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = unusedPort),
            portalClient = fakePortal,
        )
        try {
            survivor.onWifiSnapshot(
                EdgeWifiSnapshot(
                    wifiConnected = true,
                    normalizedSsid = "iTantra-EDGE",
                    ssidState = EdgeSsidState.ITANTRA_EDGE,
                    gatewayIp = "127.0.0.1",
                ),
            )
            val snapshot = withTimeout(5_000) {
                survivor.hubState.first { it.unoPortalActive }
            }
            assertFalse(snapshot.isReady)
            assertTrue(snapshot.detail.contains("HTTP portal reachable"))

            val sos = RadioMessage(
                id = "sos-msg-77",
                text = "Need medical help urgently",
                sourceLanguage = "en",
                targetLanguage = "en",
                priority = MessagePriority.EMERGENCY,
                direction = MessageDirection.SENT,
                semantic = org.itantra.app.model.SemanticPayload(
                    intent = org.itantra.app.model.SemanticIntent.MEDICAL_ASSISTANCE,
                    confidence = 0.9f,
                ),
            )
            val result = survivor.submitEmergencyToUnoPortal(sos)
            assertNotNull(result)
            assertTrue(result!!.ok)
            assertEquals("SOS-ABCDEF1234567890", result.incidentId)
            assertEquals("medical", capturedCategory)
            assertEquals(DefaultUnoPortalClient.deterministicRequestUuid("sos-msg-77"), capturedRequestId)
        } finally {
            survivor.shutdown()
        }
    }

    @Test
    fun privateMessageWithoutEncryptionKeyFailsClosedWithoutPlaintextFallback(): Unit = runBlocking {
        val mockHub = MockUnoQHubServer(presentCrypto = true)
        mockHub.start()
        val victim = HubWifiTransport(
            overrideNodeId = "VICTIM-7F3A92B1",
            crypto = NodeCrypto(),
            socketConnector = DirectTcpConnector,
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = mockHub.port),
        )
        try {
            victim.onWifiSnapshot(
                EdgeWifiSnapshot(
                    wifiConnected = true,
                    normalizedSsid = "iTantra-EDGE",
                    ssidState = EdgeSsidState.ITANTRA_EDGE,
                    gatewayIp = "127.0.0.1",
                ),
            )
            withTimeout(5_000) {
                victim.hubState.first { it.phase == HubConnectionPhase.READY }
            }
            val errDeferred = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                withTimeout(3_000) { victim.sendErrors.first() }
            }
            val blocked = victim.send(
                RadioMessage(
                    id = "MSG-A102",
                    text = "Secret trapped location",
                    sourceLanguage = "en",
                    targetLanguage = "en",
                    priority = MessagePriority.NORMAL,
                    direction = MessageDirection.SENT,
                    recipientId = "resc-no-key",
                    recipientName = "Rescuer Unit",
                ),
            )
            assertFalse(blocked)
            val err = errDeferred.await()
            assertTrue(err.contains("E2EE", ignoreCase = true) || err.contains("key", ignoreCase = true))
            assertTrue(victim.messageTxBytes.value["MSG-A102"] == null)

            // Generated IDs follow MSG- prefix and Hello carries role=victim
            val generated = org.itantra.app.model.generateUniqueMessageId()
            assertTrue(generated.startsWith("MSG-"))
            val hello = MessageCodec.decodeFrame(
                MessageCodec.encodeHello("VICTIM-7F3A92B1", "Victim", "en", NodeCrypto().publicKey, role = "victim"),
            ) as WireFrame.Hello
            assertEquals("victim", hello.role)
            assertEquals("VICTIM-7F3A92B1", hello.nodeId)
        } finally {
            victim.shutdown()
            mockHub.stop()
        }
    }

    private object DirectTcpConnector : HubSocketConnector {
        override fun connect(host: String, port: Int, network: android.net.Network?, timeoutMs: Int): Socket =
            Socket().apply { connect(InetSocketAddress(host, port), timeoutMs) }
    }

    private class InMemoryTrustPersistence(
        private val overridePort: Int,
        private val pinned: String = "",
        private val framingMode: HubWireFramingMode = HubWireFramingMode.SNETRA_SESSION_WIRE,
        private val allowUnverifiedDevHub: Boolean = false,
        private val httpBaseUrl: String = "",
        private val httpApiPort: Int = EdgeHubConfig.DEFAULT_HTTP_PORT,
        private val hubRole: HubDeviceRole = HubDeviceRole.VICTIM,
        private val rescuerToken: String = "",
    ) : HubTrustPersistence {
        private val known = ConcurrentHashMap<String, String>()
        private val credentials = ConcurrentHashMap<String, String>()
        private val roles = ConcurrentHashMap<String, String>()
        override fun loadSettings(): EdgeHubSettings = EdgeHubSettings(
            overrideHost = "127.0.0.1",
            overridePort = overridePort,
            pinnedHubKeyOrFingerprint = pinned,
            framingMode = framingMode,
            allowUnverifiedDevHub = allowUnverifiedDevHub,
            httpBaseUrl = httpBaseUrl,
            httpApiPort = httpApiPort,
            hubRole = hubRole,
            rescuerToken = rescuerToken,
        )
        override fun getKnownFingerprint(hubNodeId: String): String? = known[hubNodeId]
        override fun rememberFingerprint(hubNodeId: String, fingerprint: String) {
            known[hubNodeId] = fingerprint
        }
        override fun loadHubCredential(hubUrl: String): String? = credentials[hubUrl]
        override fun saveHubCredential(hubUrl: String, credential: String, verifiedRole: String?) {
            credentials[hubUrl] = credential
            if (!verifiedRole.isNullOrBlank()) roles[hubUrl] = verifiedRole
        }
        override fun loadVerifiedRole(hubUrl: String): String? = roles[hubUrl]
    }

    @Test
    fun httpPort8082DefaultsAndBidirectionalConversationIsolationWorkEndToEnd(): Unit = runBlocking {
        assertEquals(8082, EdgeHubConfig.DEFAULT_HTTP_PORT)
        assertEquals("http://10.42.0.1:8082", EdgeHubConfig.DEFAULT_HTTP_BASE_URL)

        val inboxByDevice = ConcurrentHashMap<String, CopyOnWriteArrayList<HubInboxMessage>>()
        val ackedByMsg = ConcurrentHashMap<String, MutableSet<String>>()
        val conversations = ConcurrentHashMap<String, String>()
        val registeredRoles = ConcurrentHashMap<String, String>()
        val tokens = ConcurrentHashMap<String, String>()
        val seqCounter = java.util.concurrent.atomic.AtomicLong(0L)
        val listeners = CopyOnWriteArrayList<() -> Unit>()

        val fakeHttpApi = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?): UnoPortalStatus =
                UnoPortalStatus("iTantra EDGE UNO Q Hub", "offline", true, true, "127.0.0.1", true)

            override fun registerDevice(
                baseUrl: String,
                network: android.net.Network?,
                deviceId: String,
                deviceName: String,
                userName: String,
                role: String,
                appVersion: String,
                publicKey: String?,
                languageCode: String,
                rescuerToken: String,
            ): HubRegistrationResult {
                if (role == "RESCUER" && rescuerToken != "TEAM-8082") {
                    return HubRegistrationResult(false, 403, error = "Invalid rescuer authorization token")
                }
                val tok = "tok-$deviceId"
                tokens[tok] = deviceId
                registeredRoles[deviceId] = role
                inboxByDevice.putIfAbsent(deviceId, CopyOnWriteArrayList())
                return HubRegistrationResult(
                    ok = true,
                    httpStatus = 200,
                    deviceId = deviceId,
                    verifiedRole = role,
                    sessionId = "SES-$deviceId",
                    sessionToken = tok,
                    hubId = "ITANTRA-UNO-Q-HUB",
                    hubName = "Arduino UNO Q Hub",
                )
            }

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String): Boolean =
                tokens.containsKey(token)

            override fun sendMessage(
                baseUrl: String,
                network: android.net.Network?,
                token: String,
                payload: org.json.JSONObject,
            ): HubSendMessageResult {
                val authDev = tokens[token] ?: return HubSendMessageResult(false, 401, error = "Unauthorized")
                val msgId = payload.getString("message_id")
                val role = registeredRoles[authDev] ?: "VICTIM"
                val seq = seqCounter.incrementAndGet()
                val convId = if (role == "VICTIM") {
                    conversations.getOrPut(authDev) { "CONV-$authDev" }
                } else {
                    payload.getString("conversation_id")
                }
                val targets = if (role == "VICTIM") {
                    registeredRoles.filterValues { it == "RESCUER" }.keys.toList()
                } else {
                    listOf(payload.getString("recipient_device_id"))
                }
                val metaJson = payload.optJSONObject("metadata")
                val metaMap = buildMap {
                    val keys = metaJson?.keys()
                    while (keys != null && keys.hasNext()) {
                        val k = keys.next()
                        put(k, metaJson.optString(k))
                    }
                }
                val inboxMsg = HubInboxMessage(
                    messageId = msgId,
                    conversationId = convId,
                    senderDeviceId = authDev,
                    senderName = authDev,
                    senderRole = role,
                    recipientDeviceId = targets.firstOrNull(),
                    recipientType = payload.optString("recipient_type", "DEVICE"),
                    messageType = payload.optString("message_type", "TEXT"),
                    content = payload.getString("content"),
                    originalText = payload.optString("original_text").takeIf { it.isNotBlank() && it != "null" },
                    sourceLanguage = payload.optString("source_language", "en"),
                    targetLanguage = payload.optString("target_language", "en"),
                    priority = payload.optString("priority", "NORMAL"),
                    attachmentId = null,
                    metadata = metaMap,
                    sentAtIso = payload.optString("sent_at"),
                    receivedAtIso = payload.optString("sent_at"),
                    deliveryStatus = "QUEUED_FOR_RECIPIENT",
                    replyToMessageId = null,
                    hubSeq = seq,
                )
                targets.forEach { t -> inboxByDevice[t]?.add(inboxMsg) }
                listeners.forEach { it() }
                return HubSendMessageResult(
                    ok = true,
                    httpStatus = 201,
                    messageId = msgId,
                    conversationId = convId,
                    deliveryStatus = "QUEUED_FOR_RECIPIENT",
                    queuedRecipients = targets,
                    hubSeq = seq,
                )
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String): List<HubConversationSummary> {
                val authDev = tokens[token] ?: return emptyList()
                return conversations.entries.mapNotNull { (victimId, convId) ->
                    if (registeredRoles[authDev] == "RESCUER" || victimId == authDev) {
                        HubConversationSummary(convId, victimId, victimId, "en", victimOnline = true)
                    } else null
                }
            }

            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String): List<DirectContact> =
                registeredRoles.map { (id, role) -> DirectContact(id, id, "en", connected = true, role = role) }

            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long): HubInboxPollResult {
                val authDev = tokens[token] ?: return HubInboxPollResult(false, error = "Unauthorized")
                val msgs = inboxByDevice[authDev]?.toList().orEmpty()
                val statuses = ackedByMsg.mapNotNull { (id, devs) ->
                    if (devs.isNotEmpty()) HubSentStatus(id, "", "DELIVERED", devs.size, 0, seqCounter.get()) else null
                }
                return HubInboxPollResult(true, seqCounter.get(), msgs, statuses)
            }

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean {
                val authDev = tokens[token] ?: return false
                ackedByMsg.getOrPut(messageId) { ConcurrentHashMap.newKeySet() }.add(authDev)
                inboxByDevice[authDev]?.removeIf { it.messageId == messageId }
                listeners.forEach { it() }
                return true
            }

            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean = true

            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?): HubMediaUploadResult =
                HubMediaUploadResult(false, 501)

            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null

            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                val notify = { onEvent(HubSseEvent(seqCounter.get(), "new_message", "{}")) }
                listeners += notify
                try {
                    while (shouldContinue()) {
                        Thread.sleep(50)
                    }
                } finally {
                    listeners -= notify
                }
            }
        }

        val baseUrl = EdgeHubConfig.DEFAULT_HTTP_BASE_URL
        val badRescuer = HubWifiTransport(
            overrideNodeId = "IT-BAD-RESCUER",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = 28973, httpBaseUrl = baseUrl, hubRole = HubDeviceRole.RESCUER, rescuerToken = "WRONG"),
            httpHubApi = fakeHttpApi,
        )
        val victimA = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440001",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = 28973, httpBaseUrl = baseUrl, hubRole = HubDeviceRole.VICTIM),
            httpHubApi = fakeHttpApi,
        )
        val victimB = HubWifiTransport(
            overrideNodeId = "IT-550e8400-e29b-41d4-a716-446655440002",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = 28973, httpBaseUrl = baseUrl, hubRole = HubDeviceRole.VICTIM),
            httpHubApi = fakeHttpApi,
        )
        val rescuer = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = NodeCrypto(),
            mdnsDiscoverer = null,
            trustPersistence = InMemoryTrustPersistence(overridePort = 28973, httpBaseUrl = baseUrl, hubRole = HubDeviceRole.RESCUER, rescuerToken = "TEAM-8082"),
            httpHubApi = fakeHttpApi,
        )
        try {
            val edgeWifi = EdgeWifiSnapshot(wifiConnected = true, normalizedSsid = "iTantra-EDGE", ssidState = EdgeSsidState.ITANTRA_EDGE, gatewayIp = "10.42.0.1")
            badRescuer.onWifiSnapshot(edgeWifi)
            withTimeout(5_000) { badRescuer.hubState.first { it.verificationStatus == HubVerificationStatus.REJECTED } }

            victimA.onWifiSnapshot(edgeWifi)
            victimB.onWifiSnapshot(edgeWifi)
            rescuer.onWifiSnapshot(edgeWifi)
            withTimeout(6_000) {
                victimA.hubState.first { it.phase == HubConnectionPhase.READY }
                victimB.hubState.first { it.phase == HubConnectionPhase.READY }
                rescuer.hubState.first { it.phase == HubConnectionPhase.READY }
            }

            // Victim A sends SOS -> Hub confirms STORED_AT_HUB / QUEUED_FOR_RECIPIENT; Rescuer receives it & ACKs
            val storedDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { victimA.hubStored.first { it.messageId == "MSG-VA-1" } } }
            val ackDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(6_000) { victimA.acknowledged.first { it == "MSG-VA-1" } } }
            val rescRecvDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(6_000) { rescuer.incoming.first { it.id == "MSG-VA-1" } } }

            assertTrue(victimA.send(RadioMessage(id = "MSG-VA-1", text = "Help Victim A", sourceLanguage = "en", targetLanguage = "en", priority = MessagePriority.EMERGENCY, direction = MessageDirection.SENT)))
            val storeAck = storedDef.await()
            assertEquals(DeliveryState.QUEUED_FOR_RECIPIENT, storeAck.state)
            assertEquals("CONV-IT-550e8400-e29b-41d4-a716-446655440001", rescRecvDef.await().conversationId)
            assertEquals("MSG-VA-1", ackDef.await())

            // Rescuer replies ONLY to Victim A; Victim B must NOT receive it
            val vaRecvDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(6_000) { victimA.incoming.first { it.id == "MSG-R-VA1" } } }
            assertTrue(rescuer.send(RadioMessage(
                id = "MSG-R-VA1",
                text = "Help is on the way to A",
                sourceLanguage = "en",
                targetLanguage = "en",
                direction = MessageDirection.SENT,
                recipientId = "IT-550e8400-e29b-41d4-a716-446655440001",
                conversationId = storeAck.conversationId,
            )))
            val vaReply = vaRecvDef.await()
            assertEquals("Help is on the way to A", vaReply.text)
            assertEquals(0, inboxByDevice["IT-550e8400-e29b-41d4-a716-446655440002"]?.size ?: 0)
        } finally {
            badRescuer.shutdown()
            victimA.shutdown()
            victimB.shutdown()
            rescuer.shutdown()
        }
    }

    @Test
    fun reconciliationAuthProofSeparateCursorsDeferredAck409AndAttachmentLimitWork(): Unit = runBlocking {
        // 1. Verify 10 MiB media cap & SHA-256 helper
        val oversized = ByteArray(DefaultUnoHttpHubClient.MAX_ATTACHMENT_BYTES + 1)
        val limitResult = DefaultUnoHttpHubClient.uploadMedia(
            baseUrl = EdgeHubConfig.DEFAULT_HTTP_BASE_URL,
            network = null,
            token = "tok-test",
            bytes = oversized,
            fileName = "too-big.bin",
            mimeType = "application/octet-stream",
        )
        assertFalse(limitResult.ok)
        assertEquals(413, limitResult.httpStatus)
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            DefaultUnoHttpHubClient.sha256Hex(ByteArray(0)),
        )

        val crypto = NodeCrypto()
        val seenAuthCreds = CopyOnWriteArrayList<String?>()
        val ackedIds = CopyOnWriteArrayList<String>()
        val seenSinceSeqs = CopyOnWriteArrayList<Long>()
        val seenAfterSeqs = CopyOnWriteArrayList<Long>()
        val deliveredInbox = CopyOnWriteArrayList<HubInboxMessage>()
        val regCount = java.util.concurrent.atomic.AtomicInteger(0)

        val fakeApi = object : UnoHttpHubApi {
            override fun probeStatus(baseUrl: String, network: android.net.Network?) =
                UnoPortalStatus("iTantra EDGE UNO Q Hub", "offline", true, true, "10.42.0.1", true)

            override fun registerDevice(
                baseUrl: String,
                network: android.net.Network?,
                deviceId: String,
                deviceName: String,
                userName: String,
                role: String,
                appVersion: String,
                publicKey: String?,
                languageCode: String,
                rescuerToken: String,
            ): HubRegistrationResult = error("Must use registerDeviceWithProof")

            override fun registerDeviceWithProof(
                baseUrl: String,
                network: android.net.Network?,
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
            ): HubRegistrationResult {
                val payload = "$deviceId|$role|$authTimestamp|$authNonce"
                assertTrue(crypto.verifyAuthProof(payload, authSignature.orEmpty(), publicKey.orEmpty()))
                seenAuthCreds.add(authCredential)
                val attempt = regCount.incrementAndGet()
                return HubRegistrationResult(
                    ok = true,
                    httpStatus = 200,
                    deviceId = deviceId,
                    verifiedRole = "RESCUER",
                    sessionId = "SES-$attempt",
                    sessionToken = "ses-tok-$attempt",
                    deviceCredential = "cred-persistent-xyz",
                )
            }

            override fun heartbeat(baseUrl: String, network: android.net.Network?, token: String): Boolean = true

            override fun sendMessage(baseUrl: String, network: android.net.Network?, token: String, payload: org.json.JSONObject): HubSendMessageResult {
                return if (payload.getString("message_id") == "MSG-CONFLICT") {
                    HubSendMessageResult(false, 409, error = "Modified retry with same message_id rejected")
                } else {
                    HubSendMessageResult(true, 201, messageId = payload.getString("message_id"))
                }
            }

            override fun fetchConversations(baseUrl: String, network: android.net.Network?, token: String) = emptyList<HubConversationSummary>()
            override fun fetchDevices(baseUrl: String, network: android.net.Network?, token: String) = emptyList<DirectContact>()

            override fun fetchInbox(baseUrl: String, network: android.net.Network?, token: String, sinceSeq: Long): HubInboxPollResult {
                seenSinceSeqs.add(sinceSeq)
                val msgs = if (sinceSeq < 7L) listOf(
                    HubInboxMessage(
                        messageId = "MSG-PERSIST-CHECK",
                        conversationId = "CONV-1",
                        senderDeviceId = "IT-550e8400-e29b-41d4-a716-446655440001",
                        senderName = "Victim",
                        senderRole = "VICTIM",
                        recipientDeviceId = "IT-660e8400-e29b-41d4-a716-446655440009",
                        recipientType = "DEVICE",
                        messageType = "TEXT",
                        content = "SOS",
                        originalText = "SOS",
                        sourceLanguage = "en",
                        targetLanguage = "en",
                        priority = "EMERGENCY",
                        attachmentId = null,
                        metadata = emptyMap(),
                        sentAtIso = "2026-12-03T10:00:00Z",
                        receivedAtIso = "2026-12-03T10:00:00Z",
                        deliveryStatus = "QUEUED_FOR_RECIPIENT",
                        replyToMessageId = null,
                        hubSeq = 7L,
                    ),
                ) else emptyList()
                return HubInboxPollResult(
                    ok = true,
                    latestEventSeq = 99L,
                    latestInboxSeq = 7L,
                    messages = msgs,
                    sentStatuses = listOf(HubSentStatus("MSG-TEAM-1", "CONV-1", "DELIVERED", deliveredCount = 2, readCount = 1, hubSeq = 8L, totalTargets = 3)),
                )
            }

            override fun ackMessage(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean {
                ackedIds.add(messageId)
                return true
            }

            override fun markRead(baseUrl: String, network: android.net.Network?, token: String, messageId: String): Boolean = true
            override fun uploadMedia(baseUrl: String, network: android.net.Network?, token: String, bytes: ByteArray, fileName: String, mimeType: String, conversationId: String?, messageId: String?) =
                HubMediaUploadResult(false, 501)
            override fun downloadMedia(baseUrl: String, network: android.net.Network?, token: String, urlOrPath: String): ByteArray? = null

            override fun streamEvents(baseUrl: String, network: android.net.Network?, token: String, afterSeq: Long, shouldContinue: () -> Boolean, onEvent: (HubSseEvent) -> Unit) {
                seenAfterSeqs.add(afterSeq)
                onEvent(HubSseEvent(99L, "heartbeat", "{}"))
                while (shouldContinue()) {
                    Thread.sleep(40)
                }
            }
        }

        val trustStore = InMemoryTrustPersistence(overridePort = 28973, httpBaseUrl = EdgeHubConfig.DEFAULT_HTTP_BASE_URL, hubRole = HubDeviceRole.RESCUER, rescuerToken = "TEAM-8082")
        val transport = HubWifiTransport(
            overrideNodeId = "IT-660e8400-e29b-41d4-a716-446655440009",
            crypto = crypto,
            mdnsDiscoverer = null,
            trustPersistence = trustStore,
            httpHubApi = fakeApi,
            deferHttpAckUntilPersisted = true,
        )
        try {
            val edgeWifi = EdgeWifiSnapshot(wifiConnected = true, normalizedSsid = "iTantra-EDGE", ssidState = EdgeSsidState.ITANTRA_EDGE, gatewayIp = "10.42.0.1")
            val incomingDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { transport.incoming.first { it.id == "MSG-PERSIST-CHECK" } } }
            val statusDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { transport.messageDeliveryUpdates.first { it.messageId == "MSG-TEAM-1" } } }
            val rejectedDef = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { transport.rejectedMessageIds.first { it.first == "MSG-CONFLICT" } } }

            transport.onWifiSnapshot(edgeWifi)
            withTimeout(5_000) { transport.hubState.first { it.phase == HubConnectionPhase.READY } }

            val pkt = incomingDef.await()
            assertEquals("MSG-PERSIST-CHECK", pkt.id)
            // ACK must NOT have been sent before local persistence confirmation
            delay(150)
            assertTrue(ackedIds.isEmpty())

            // Now simulate SQLite ChatStore.saveMessage() completion
            transport.confirmIncomingPersisted("MSG-PERSIST-CHECK")
            withTimeout(3_000) {
                while (!ackedIds.contains("MSG-PERSIST-CHECK")) delay(20)
            }
            assertEquals(3, statusDef.await().totalTargets)

            // Verify SSE cursor (99) did NOT contaminate inbox since_seq (0 -> 7)
            assertTrue(seenSinceSeqs.first() == 0L)
            assertTrue(seenSinceSeqs.none { it >= 99L })

            // Verify HTTP 409 surfaces through rejectedMessageIds cleanly
            assertTrue(transport.send(RadioMessage(id = "MSG-CONFLICT", text = "mutated", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT)))
            assertEquals("MSG-CONFLICT", rejectedDef.await().first)

            // Reconnect must send persisted credential ("cred-persistent-xyz") + fresh ECDSA signature
            transport.reconnectNow()
            withTimeout(5_000) {
                while (seenAuthCreds.size < 2) delay(30)
            }
            assertEquals(null, seenAuthCreds[0])
            assertEquals("cred-persistent-xyz", seenAuthCreds[1])
            assertTrue(seenAfterSeqs.any { it == 99L })
            assertEquals(0, deliveredInbox.size)
        } finally {
            transport.shutdown()
        }
    }

    private class MockUnoQHubServer(
        private val presentCrypto: Boolean,
        private val framingMode: HubWireFramingMode = HubWireFramingMode.SNETRA_SESSION_WIRE,
    ) {
        private val hubCrypto = NodeCrypto()
        private val server = ServerSocket(0)
        private val clients = CopyOnWriteArrayList<ClientHandle>()
        @Volatile private var running = true
        @Volatile var acceptedCount: Int = 0
        val port: Int get() = server.localPort

        private data class ClientHandle(
            val socket: Socket,
            val output: DataOutputStream,
            var nodeId: String? = null,
            var contact: DirectContact? = null,
        )

        fun start() {
            Thread {
                while (running && !server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    acceptedCount += 1
                    val handle = ClientHandle(socket, DataOutputStream(socket.getOutputStream()))
                    clients += handle
                    Thread { serve(handle) }.start()
                }
            }.start()
        }

        private fun writeFrame(output: DataOutputStream, wireSession: SessionWire, wire: String) {
            synchronized(output) {
                when (framingMode) {
                    HubWireFramingMode.SNETRA_SESSION_WIRE -> wireSession.write(output, wire, compact = false, enabled = false, json = wire)
                    HubWireFramingMode.UTF_JSON_RELAY -> output.writeUTF(wire)
                    HubWireFramingMode.NEWLINE_JSON -> output.write((wire + "\n").toByteArray(Charsets.UTF_8))
                }
                output.flush()
            }
        }

        private fun readFrame(input: DataInputStream, wireSession: SessionWire): String = when (framingMode) {
            HubWireFramingMode.SNETRA_SESSION_WIRE -> wireSession.read(input, enabled = false)
            HubWireFramingMode.UTF_JSON_RELAY -> input.readUTF()
            HubWireFramingMode.NEWLINE_JSON -> {
                val buf = java.io.ByteArrayOutputStream()
                while (true) {
                    val c = input.read()
                    if (c < 0) throw java.io.EOFException()
                    if (c == '\n'.code) break
                    if (c != '\r'.code) buf.write(c)
                }
                buf.toString(Charsets.UTF_8.name())
            }
        }

        private fun serve(handle: ClientHandle) {
            val wireSession = SessionWire()
            try {
                val input = DataInputStream(handle.socket.getInputStream())
                val first = readFrame(input, wireSession)
                val firstFrame = MessageCodec.decodeFrame(first)
                if (firstFrame is WireFrame.Hello) {
                    handle.nodeId = firstFrame.nodeId
                    handle.contact = DirectContact(
                        id = firstFrame.nodeId,
                        name = firstFrame.name,
                        languageCode = firstFrame.languageCode,
                        connected = true,
                        publicKey = firstFrame.publicKey,
                        binarySpeech = firstFrame.binarySpeech,
                        stcts = firstFrame.stcts,
                    )
                }
                val hubHello = MessageCodec.encodeHello(
                    nodeId = "uno-q-hub",
                    name = "Arduino UNO Q",
                    languageCode = "en",
                    publicKey = if (presentCrypto) hubCrypto.publicKey else null,
                )
                writeFrame(handle.output, wireSession, hubHello)
                if (!presentCrypto) {
                    delayAndClose(handle)
                    return
                }
                broadcastDirectory()
                while (running && !handle.socket.isClosed) {
                    val raw = readFrame(input, wireSession)
                    val frame = MessageCodec.decodeFrame(raw)
                    if (frame is WireFrame.Directory) {
                        frame.contacts.firstOrNull()?.let { c ->
                            handle.nodeId = c.id
                            handle.contact = c.copy(connected = true)
                        }
                        broadcastDirectory()
                        continue
                    }
                    if (frame is WireFrame.Probe) {
                        val reply = MessageCodec.encodeProbeReply(frame.id, frame.sentAtMs)
                        writeFrame(handle.output, wireSession, reply)
                        continue
                    }
                    clients.filter { it !== handle }.forEach { target ->
                        runCatching { writeFrame(target.output, wireSession, raw) }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                val removed = clients.remove(handle)
                runCatching { handle.socket.close() }
                if (removed && running) broadcastDirectory()
            }
        }

        private fun delayAndClose(handle: ClientHandle) {
            runBlocking { delay(150) }
            runCatching { handle.socket.close() }
        }

        private fun broadcastDirectory() {
            val contacts = clients.mapNotNull { it.contact }
            val dirWire = MessageCodec.encodeDirectory(contacts)
            val senderSession = SessionWire()
            clients.forEach { target ->
                runCatching { writeFrame(target.output, senderSession, dirWire) }
            }
        }

        fun stop() {
            running = false
            clients.forEach { runCatching { it.socket.close() } }
            clients.clear()
            runCatching { server.close() }
        }
    }
}
