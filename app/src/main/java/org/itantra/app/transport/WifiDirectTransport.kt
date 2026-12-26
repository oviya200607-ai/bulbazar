package org.itantra.app.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.MacAddress
import android.net.NetworkInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.net.wifi.WpsInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class DirectPeerState { CONNECTED, CONNECTING, AVAILABLE, UNAVAILABLE, FAILED, UNKNOWN }

data class DirectPeer(
    val name: String,
    val address: String,
    val state: DirectPeerState,
    val isGroupOwner: Boolean = false,
)
data class DirectContact(
    val id: String,
    val name: String,
    val languageCode: String,
    val connected: Boolean = true,
    val publicKey: String? = null,
    val binarySpeech: Boolean = false,
    val stcts: Boolean = false,
    val role: String? = null,
    val conversationId: String? = null,
    val unreadCount: Int = 0,
    val emergencyPriority: String? = null,
)

enum class DirectLinkStatus {
    IDLE, DISCOVERING, CONNECTING, CONNECTED, ERROR, UNSUPPORTED
}

data class DirectLinkState(
    val status: DirectLinkStatus = DirectLinkStatus.IDLE,
    val peerName: String = "No peer connected",
    val detail: String = "Wi‑Fi Direct ready",
    val connectedPeers: Int = 0,
    val isRelayOwner: Boolean = false,
    val activePeerAddress: String? = null,
    val wifiGroupFormed: Boolean = false,
    val appHandshakeComplete: Boolean = false,
)

internal class MessageDeduplicator(private val capacity: Int = 512) {
    private val entries = LinkedHashMap<String, Unit>()

    @Synchronized
    fun markIfNew(messageId: String): Boolean {
        if (entries.containsKey(messageId)) return false
        entries[messageId] = Unit
        if (entries.size > capacity) entries.remove(entries.keys.first())
        return true
    }
}

/** Wi‑Fi Direct group transport with an application-level multi-client relay. */
class WifiDirectTransport(private val context: Context) {
    companion object {
        private const val TAG = "ITantraWifiDirect"
        private const val PORT = 28973
        private const val TEMPORARY_NETWORK_ID = -1
        private const val MAX_RELAY_HOPS = 4
        private const val PAIRING_TIMEOUT_MS = 45_000L
        private const val CONNECTION_POLL_MS = 1_000L
        private const val MAX_SYSTEM_RECOVERY_ATTEMPTS = 3
        private const val RECOVERY_BASE_DELAY_MS = 900L
        private const val OEM_NEGOTIATION_GRACE_MS = 12_000L
        private const val AUTO_CONNECT_DELAY_MS = 450L
        private const val DISCOVERY_RECHECK_MS = 3_000L
        private const val DISCOVERY_FULL_PASS_MS = 120_000L
        private const val TRUST_TTL_MS = 10 * 60_000L
        private const val FAST_REUSE_HANDSHAKE_MS = 10_000L
        private const val HEARTBEAT_INTERVAL_MS = 3_000L
        private const val EMERGENCY_RECONNECT_DELAY_MS = 1_200L
        private const val DISCOVERY_STOPPED_RESTART_MS = 900L
        private const val SERVICE_DISCOVERY_FALLBACK_MS = 15_000L
        private const val RESCUE_SERVICE_INSTANCE_PREFIX = "iTantraRescue"
        private const val RESCUE_SERVICE_TYPE = "_itantra._tcp"
        private const val RESCUE_SERVICE_ROLE = "rescue-station"
        private const val RESCUE_PROTOCOL = "itantra-v1"
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel = createChannel()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val nodeId = HubWifiTransport.loadPersistentNodeId(context)
    private var nodeName = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", null)
        ?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra phone" }
    private val deduplicator = MessageDeduplicator()
    private val crypto = NodeCrypto(context)
    private val trustedPeerStore = context.getSharedPreferences("itantra-wifi-trust", Context.MODE_PRIVATE)
    private val rescueGroupPassphrase = context.getSharedPreferences("itantra-wifi-group", Context.MODE_PRIVATE).let { preferences ->
        preferences.getString("passphrase", null) ?: UUID.randomUUID().toString().replace("-", "").take(16).also {
            preferences.edit().putString("passphrase", it).apply()
        }
    }
    private val sequence = AtomicLong()
    private val sessionSequence = AtomicLong()
    private val connections = ConcurrentHashMap<String, PeerConnection>()
    private val peerSessions = PeerSessionIndex<PeerConnection>()
    private val serviceVerifiedRescueAddresses = ConcurrentHashMap.newKeySet<String>()
    private val peerNodeIds = ConcurrentHashMap<String, String>()
    private val peerDisplayNames = ConcurrentHashMap<String, String>()
    var allowRawPeers: Boolean = false

    private val _state = MutableStateFlow(
        if (manager == null || channel == null) unsupportedState() else DirectLinkState()
    )
    val state = _state.asStateFlow()
    private val _messageTxBytes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val messageTxBytes = _messageTxBytes.asStateFlow()

    @Synchronized private fun recordMessageWrite(raw: String, bytes: Int, messageId: String? = null) {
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
    private val _peers = MutableStateFlow<List<DirectPeer>>(emptyList())
    val peers = _peers.asStateFlow()
    private val _incoming = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 32)
    val incoming = _incoming.asSharedFlow()
    private val _acknowledged = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val acknowledged = _acknowledged.asSharedFlow()
    private val _readReceipts = MutableSharedFlow<Pair<String, Long>>(extraBufferCapacity = 32)
    val readReceipts = _readReceipts.asSharedFlow()
    private val _probeResults = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val probeResults = _probeResults.asSharedFlow()
    private val _incomingImageChunks = MutableSharedFlow<ImageChunkPacket>(extraBufferCapacity = 1024)
    val incomingImageChunks = _incomingImageChunks.asSharedFlow()
    private val _imageAcks = MutableSharedFlow<ImageAckPacket>(extraBufferCapacity = 1024)
    val imageAcks = _imageAcks.asSharedFlow()
    private val _locateEvents = MutableSharedFlow<WireFrame.LocateControl>(extraBufferCapacity = 32)
    val locateEvents = _locateEvents.asSharedFlow()
    private val _contacts = MutableStateFlow<List<DirectContact>>(emptyList())
    val contacts = _contacts.asStateFlow()
    private var preferredLanguage = "en"
    private var selectedPeerAddress: String? = null
    private var selectedPeerName: String? = null
    @Volatile private var localDeviceAddress: String? = null

    private var registered = false
    private var closed = false
    private var groupOwner = false
    private var serverSocket: ServerSocket? = null
    @Volatile private var serverStartInFlight = false
    private var connectionJob: Job? = null
    private var pairingTimeoutJob: Job? = null
    private var autoConnectJob: Job? = null
    private var discoveryWatchdogJob: Job? = null
    private var discoveryRestartJob: Job? = null
    private var serviceFallbackJob: Job? = null
    private var emergencyAutoConnect = false
    private var rescueStationMode = false
    private var emergencyRecoveryJob: Job? = null
    private var fastReuseJob: Job? = null
    private var negotiationGeneration = 0L
    private var discoveryStartedAt = 0L
    @Volatile private var discoveryCommandInFlight = false
    @Volatile private var activeGroupNetworkName: String? = null
    @Volatile private var activeGroupOwnerBssid: String? = null
    @Volatile private var lastWifiScanRequestedAtMs = 0L

    private data class OutboundFrame(
        val raw: String,
        val emergency: Boolean,
        val sequence: Long,
        val messageId: String? = null,
    ) : Comparable<OutboundFrame> {
        override fun compareTo(other: OutboundFrame): Int {
            if (emergency != other.emergency) return if (emergency) -1 else 1
            return sequence.compareTo(other.sequence)
        }
    }

    private inner class PeerConnection(
        val id: String,
        val socket: Socket,
        val order: Long,
    ) {
        private val queue = PriorityBlockingQueue<OutboundFrame>()
        private val output = DataOutputStream(socket.getOutputStream())
        private var writerJob: Job? = null
        private var readerJob: Job? = null
        private var heartbeatJob: Job? = null
        var remoteNodeId: String? = null
        var remoteName: String = "iTantra phone"
        var remoteLanguage: String = "en"
        var remotePublicKey: String? = null
        @Volatile var compactWire = false
        @Volatile var sessionWire = false
        @Volatile var binarySpeech = false
        @Volatile var stcts = false
        private val wire = org.itantra.wire.SessionWire()
        @Volatile private var lastWriteMs = android.os.SystemClock.elapsedRealtime()

        fun start() {
            enqueue(rescueHello(), emergency = true)
            writerJob = scope.launch {
                try {
                    while (isActive && !socket.isClosed) {
                        val frame = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        synchronized(output) {
                            val bytes = wire.write(output, frame.raw, compactWire, sessionWire, PacketCompression.decode(frame.raw))
                            lastWriteMs = android.os.SystemClock.elapsedRealtime()
                            Log.d(TAG, "Wire TX appBytes=$bytes compactPeer=$compactWire")
                            Log.d(TAG, "Session counters: ${wire.snapshot()}")
                            output.flush()
                            recordMessageWrite(frame.raw, bytes, frame.messageId)
                        }
                    }
                } catch (_: IOException) {
                    // A peer leaving or a Wi-Fi group being rebuilt closes the socket normally.
                } finally {
                    removeConnection(this@PeerConnection)
                }
            }
            readerJob = scope.launch {
                try {
                    val input = DataInputStream(socket.getInputStream())
                    while (isActive && !socket.isClosed) {
                        val frameText = try {
                            wire.read(input, sessionWire)
                        } catch (e: IOException) {
                            throw e // Genuine socket disconnection
                        } catch (e: Exception) {
                            Log.w(TAG, "Transient wire frame/sequence error: ${e.message}; resetting session wire and requesting state refresh")
                            wire.reset()
                            enqueue(rescueHello(), emergency = true)
                            continue
                        }
                        try {
                            handleFrame(this@PeerConnection, MessageCodec.decodeFrame(frameText))
                        } catch (e: Exception) {
                            Log.w(TAG, "Frame handling error: ${e.message}")
                        }
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Peer frame rejected or connection ended: ${error.javaClass.simpleName}")
                } finally {
                    removeConnection(this@PeerConnection)
                }
            }
            heartbeatJob = scope.launch {
                while (isActive && !socket.isClosed) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    if (sessionWire && android.os.SystemClock.elapsedRealtime() - lastWriteMs < 30_000L) continue
                    enqueue(
                        MessageCodec.encodeProbe(UUID.randomUUID().toString(), System.currentTimeMillis()),
                        emergency = true,
                    )
                }
            }
        }

        fun enqueue(raw: String, emergency: Boolean, messageId: String? = null) {
            queue.offer(OutboundFrame(raw, emergency, sequence.incrementAndGet(), messageId))
        }

        fun close() {
            Log.i(TAG, "Session totals: ${wire.snapshot()}")
            writerJob?.cancel()
            readerJob?.cancel()
            heartbeatJob?.cancel()
            runCatching { socket.close() }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    if (!enabled) resetConnection("Wi‑Fi Direct is disabled", DirectLinkStatus.ERROR)
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeerList()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val networkInfo = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    }
                    val p2pInfo = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO, WifiP2pInfo::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    }
                    Log.d(TAG, "WIFI_P2P_CONNECTION_CHANGED_ACTION: networkInfo=${networkInfo?.isConnected}, p2pInfoGroupFormed=${p2pInfo?.groupFormed}")
                    if (p2pInfo != null && p2pInfo.groupFormed) {
                        onConnectionInfo(p2pInfo)
                    } else {
                        if (p2pInfo != null && !p2pInfo.groupFormed) {
                            requestPeerList()
                        }
                        requestConnectionInfo()
                    }
                }
                WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION -> {
                    val discoveryState = intent.getIntExtra(WifiP2pManager.EXTRA_DISCOVERY_STATE, -1)
                    when (discoveryState) {
                        WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED -> {
                            discoveryRestartJob?.cancel()
                            discoveryRestartJob = null
                        }
                        WifiP2pManager.WIFI_P2P_DISCOVERY_STOPPED -> restartUnexpectedlyStoppedDiscovery()
                    }
                }
                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    val selfDevice = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE, WifiP2pDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                    }
                    selfDevice?.deviceAddress?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }?.let {
                        localDeviceAddress = it
                    }
                    Log.d(TAG, "Local Wi-Fi Direct identity changed: ${selfDevice?.deviceName} (${selfDevice?.deviceAddress})")
                }
            }
        }
    }

    fun start() {
        closed = false
        if (registered) return
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            _state.value = unsupportedState()
            return
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        // Wi-Fi P2P broadcasts originate from a privileged system component. Some OEM
        // Android builds do not deliver them to a NOT_EXPORTED dynamic receiver.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        registered = true
        if (Build.VERSION.SDK_INT >= 29 && hasNearbyPermission()) {
            runCatching {
                @SuppressLint("MissingPermission")
                mgr.requestDeviceInfo(ch) { selfDevice ->
                    selfDevice?.deviceAddress?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }?.let {
                        localDeviceAddress = it
                    }
                }
            }
        }
        deletePersistentGroups(mgr, ch)
        setP2pDeviceName("iTantra-$nodeName")
    }

    private fun deletePersistentGroups(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        runCatching {
            val requestMethod = WifiP2pManager::class.java.methods.firstOrNull {
                it.name == "requestPersistentGroupInfo" && it.parameterTypes.size == 2
            } ?: return
            val listenerType = requestMethod.parameterTypes[1]
            val deleteMethod = WifiP2pManager::class.java.methods.firstOrNull {
                it.name == "deletePersistentGroup" && it.parameterTypes.size == 3
            } ?: return
            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                listenerType.classLoader,
                arrayOf(listenerType),
            ) { _, method, args ->
                if (method.name == "onPersistentGroupInfoAvailable") {
                    val groupListObj = args?.firstOrNull()
                    val groups = runCatching {
                        groupListObj?.javaClass?.methods?.firstOrNull { it.name == "getGroupList" }
                            ?.invoke(groupListObj) as? Collection<*>
                    }.getOrNull().orEmpty()
                    groups.forEach { group ->
                        val netId = runCatching {
                            group?.javaClass?.methods?.firstOrNull { it.name == "getNetworkId" }
                                ?.invoke(group) as? Int
                        }.getOrNull()
                        if (netId != null && netId >= 0) {
                            runCatching { deleteMethod.invoke(manager, channel, netId, silentActionListener()) }
                        }
                    }
                }
                null
            }
            requestMethod.invoke(manager, channel, proxy)
        }
    }

    fun setP2pDeviceName(name: String) {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            val method = manager.javaClass.getMethod(
                "setDeviceName",
                WifiP2pManager.Channel::class.java,
                String::class.java,
                WifiP2pManager.ActionListener::class.java,
            )
            method.invoke(manager, channel, name, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "Wi-Fi Direct device name set to: $name")
                }
                override fun onFailure(reason: Int) {
                    Log.w(TAG, "setDeviceName failed: ${reasonLabel(reason)}")
                }
            })
        } catch (e: Throwable) {
            Log.d(TAG, "setDeviceName reflection call omitted: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun discover() {
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            _state.value = unsupportedState()
            return
        }
        if (!hasNearbyPermission()) {
            fail("Nearby-device permission missing")
            return
        }
        if (!isLocationReady()) {
            fail("Turn on Location, then try discovery again")
            return
        }
        start()
        negotiationGeneration += 1
        discoveryStartedAt = System.currentTimeMillis()
        autoConnectJob?.cancel()
        _state.value = DirectLinkState(DirectLinkStatus.DISCOVERING, detail = "Fast Mesh · checking the existing relay path")
        runCatching {
            manager.requestConnectionInfo(channel) { info ->
                if (info.groupFormed) {
                    onConnectionInfo(info)
                    _state.value = _state.value.copy(detail = "Fast Mesh · existing Wi-Fi relay reused")
                    fastReuseJob?.cancel()
                    val reuseGeneration = negotiationGeneration
                    fastReuseJob = scope.launch {
                        delay(FAST_REUSE_HANDSHAKE_MS)
                        if (
                            reuseGeneration == negotiationGeneration &&
                            !rescueStationMode &&
                            identifiedConnections().isEmpty() &&
                            _state.value.status != DirectLinkStatus.CONNECTED
                        ) {
                            recoverStaleGroupAndDiscover(manager, channel)
                        }
                    }
                } else beginFreshDiscovery(manager, channel)
            }
        }.onFailure { fail("Discovery could not start: ${it.message ?: it.javaClass.simpleName}") }
    }

    /** A survivor searches and joins without choosing a technical Wi-Fi role. */
    fun seekEmergencyNetwork() {
        emergencyAutoConnect = true
        rescueStationMode = false
        discover()
    }

    /** A rescue phone remains a stable receiver for approaching survivor phones. */
    @SuppressLint("MissingPermission")
    fun startRescueStation() {
        emergencyAutoConnect = true
        rescueStationMode = true
        // A pending client-side reuse timeout must never tear down a newly
        // selected Rescue Station group (observed as GO_ENDING_SESSION).
        fastReuseJob?.cancel()
        fastReuseJob = null
        autoConnectJob?.cancel()
        autoConnectJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            _state.value = unsupportedState()
            return
        }
        if (!hasNearbyPermission()) {
            fail("Nearby-device permission missing")
            return
        }
        if (!isLocationReady()) {
            fail("Turn on Location, then try hosting again")
            return
        }
        start()
        runCatching { advertiseRescueService(manager, channel) }.onFailure {
            Log.w(TAG, "Could not initialize rescue-service advertisement", it)
        }
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            "Rescue station",
            "Restoring the fastest available offline rescue link",
            isRelayOwner = true,
        )
        // App processes are often killed while Android deliberately keeps the P2P
        // group alive. Reattach the server to that group instead of deleting it and
        // forcing both phones through another invitation/consent cycle.
        runCatching {
            manager.requestConnectionInfo(channel) { info ->
                if (info.groupFormed && info.isGroupOwner) {
                    onConnectionInfo(info)
                    _state.value = _state.value.copy(detail = "Rescue station restored · ready for SOS traffic")
                } else {
                    hostRelay()
                }
            }
        }.onFailure { hostRelay() }
    }

    @SuppressLint("MissingPermission")
    private fun beginFreshDiscovery(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        resetConnection("Searching for the nearest relay", DirectLinkStatus.DISCOVERING)
        serviceVerifiedRescueAddresses.clear()
        val proceed = {
            manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = startAppropriateDiscovery(manager, channel, 0)
                override fun onFailure(reason: Int) = startAppropriateDiscovery(manager, channel, 0)
            })
        }
        runCatching {
            manager.requestGroupInfo(channel) { group ->
                if (group != null) {
                    Log.i(TAG, "Removing lingering P2P group: ${group.networkName}")
                    manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() = proceed()
                        override fun onFailure(reason: Int) = proceed()
                    })
                } else {
                    proceed()
                }
            }
        }.onFailure { proceed() }
    }

    @SuppressLint("MissingPermission")
    private fun startAppropriateDiscovery(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        attempt: Int = 0,
    ) {
        // Always register and advertise this phone's iTantra DNS-SD service
        runCatching { advertiseRescueService(manager, channel) }.onFailure {
            Log.w(TAG, "Could not initialize rescue-service advertisement", it)
        }
        // Always start DNS-SD service discovery so we only see other iTantra devices
        if (!rescueStationMode) {
            runCatching { discoverRescueServices(manager, channel, attempt) }.onFailure {
                Log.w(TAG, "P2P rescue-service discovery could not initialize; peer discovery active", it)
            }
        }
        // Immediately start active raw P2P probe discovery so radio hardware scans over the air
        discoverPeersNow(manager, channel, attempt)
    }

    /**
     * Advertised P2P DNS-SD is available before association, unlike ordinary LAN
     * NSD. It lets a seeker identify an iTantra node without depending
     * on an OEM device name or opening the vendor Wi-Fi Direct settings screen.
     */
    @SuppressLint("MissingPermission")
    private fun discoverRescueServices(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        attempt: Int = 0,
    ) {
        if (_state.value.status != DirectLinkStatus.DISCOVERING) return
        discoveryCommandInFlight = true
        manager.setDnsSdResponseListeners(
            channel,
            { instanceName, registrationType, device ->
                if (RescueServiceIdentity.matchesService(instanceName, registrationType)) {
                    recordVerifiedRescuePeer(device, null)
                }
            },
            { fullDomainName, record, device ->
                if (RescueServiceIdentity.matchesTxtRecord(fullDomainName, record)) {
                    recordVerifiedRescuePeer(device, record)
                }
            },
        )
        val request = WifiP2pDnsSdServiceRequest.newInstance(RESCUE_SERVICE_TYPE)
        val startRequest: () -> Unit = startRequest@{
            if (_state.value.status != DirectLinkStatus.DISCOVERING) {
                discoveryCommandInFlight = false
                return@startRequest
            }
            runCatching {
                manager.addServiceRequest(channel, request, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        runCatching {
                            manager.discoverServices(channel, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    discoveryCommandInFlight = false
                                    _state.value = _state.value.copy(
                                        detail = "Searching for nearby iTantra nodes (_itantra._tcp)",
                                    )
                                    startDiscoveryWatchdog(manager, channel)
                                    val generation = negotiationGeneration
                                    serviceFallbackJob?.cancel()
                                    serviceFallbackJob = scope.launch {
                                        delay(SERVICE_DISCOVERY_FALLBACK_MS)
                                        if (
                                            generation == negotiationGeneration &&
                                            _state.value.status == DirectLinkStatus.DISCOVERING &&
                                            serviceVerifiedRescueAddresses.isEmpty()
                                        ) {
                                            Log.i(TAG, "No DNS-SD answer yet; continuing peer discovery sweep")
                                            discoverPeersNow(manager, channel)
                                        }
                                    }
                                }

                                override fun onFailure(reason: Int) {
                                    discoveryCommandInFlight = false
                                    Log.w(TAG, "P2P rescue-service discovery failed: ${reasonLabel(reason)}")
                                    discoverPeersNow(manager, channel, attempt)
                                }
                            })
                        }.onFailure {
                            discoveryCommandInFlight = false
                            Log.w(TAG, "P2P service scan was rejected; using peer discovery", it)
                            discoverPeersNow(manager, channel, attempt)
                        }
                    }

                    override fun onFailure(reason: Int) {
                        discoveryCommandInFlight = false
                        Log.w(TAG, "P2P rescue-service request failed: ${reasonLabel(reason)}")
                        discoverPeersNow(manager, channel, attempt)
                    }
                })
            }.onFailure {
                discoveryCommandInFlight = false
                Log.w(TAG, "P2P service request was rejected; using peer discovery", it)
                discoverPeersNow(manager, channel, attempt)
            }
        }
        runCatching {
            manager.clearServiceRequests(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = startRequest()
                override fun onFailure(reason: Int) = startRequest()
            })
        }.onFailure { startRequest() }
    }

    private fun recordVerifiedRescuePeer(device: WifiP2pDevice, record: Map<String, String>? = null) {
        val directPeer = device.toDirectPeer()
        serviceVerifiedRescueAddresses += directPeer.address
        record?.get("nodeId")?.takeIf { it.isNotBlank() }?.let { peerNodeIds[directPeer.address] = it }
        val customName = record?.get("name")?.takeIf { it.isNotBlank() }
        if (customName != null) {
            peerDisplayNames[directPeer.address] = customName
        }
        val existing = _peers.value.firstOrNull { it.address == directPeer.address }
        val liveState = when {
            existing != null && existing.state in setOf(DirectPeerState.AVAILABLE, DirectPeerState.CONNECTING, DirectPeerState.CONNECTED) -> existing.state
            directPeer.state in setOf(DirectPeerState.AVAILABLE, DirectPeerState.CONNECTING, DirectPeerState.CONNECTED) -> directPeer.state
            else -> DirectPeerState.AVAILABLE
        }
        val resolvedName = customName
            ?: existing?.name?.takeUnless { it.isBlank() || it == "Android device" }
            ?: directPeer.name
        val peer = directPeer.copy(
            name = resolvedName,
            state = liveState,
            isGroupOwner = (existing?.isGroupOwner == true) || directPeer.isGroupOwner,
        )
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        _peers.value = (_peers.value.filterNot { it.address == peer.address } + peer)
        Log.i(TAG, "Verified iTantra rescue service from ${peer.name} (${peer.address}) state=${peer.state}")
        if (_state.value.status == DirectLinkStatus.DISCOVERING) scheduleAutomaticConnection()
    }

    @SuppressLint("MissingPermission")
    private fun advertiseRescueService(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(
            "iTantraNode",
            RESCUE_SERVICE_TYPE,
            mapOf(
                "app" to "itantra",
                "nodeId" to nodeId,
                "name" to nodeName,
                "lang" to preferredLanguage,
                "role" to RESCUE_SERVICE_ROLE,
                "protocol" to RESCUE_PROTOCOL,
                "port" to PORT.toString(),
            ),
        )
        val addService: () -> Unit = {
            runCatching {
                manager.addLocalService(channel, serviceInfo, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        Log.i(TAG, "Pre-association iTantra rescue service is advertised (_itantra._tcp)")
                    }

                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "Rescue-service advertisement failed: ${reasonLabel(reason)}")
                    }
                })
            }.onFailure { Log.w(TAG, "Rescue-service advertisement was rejected", it) }
        }
        runCatching {
            manager.clearLocalServices(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = addService()
                override fun onFailure(reason: Int) = addService()
            })
        }.onFailure { addService() }
    }

    private fun restartUnexpectedlyStoppedDiscovery() {
        if (discoveryCommandInFlight || _state.value.status != DirectLinkStatus.DISCOVERING) return
        val manager = manager ?: return
        val channel = channel ?: return
        val generation = negotiationGeneration
        discoveryRestartJob?.cancel()
        discoveryRestartJob = scope.launch {
            delay(DISCOVERY_STOPPED_RESTART_MS)
            if (
                generation == negotiationGeneration &&
                _state.value.status == DirectLinkStatus.DISCOVERING &&
                !_state.value.wifiGroupFormed
            ) {
                Log.i(TAG, "OEM stopped P2P discovery; restarting it programmatically")
                startAppropriateDiscovery(manager, channel)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recoverStaleGroupAndDiscover(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        resetConnection("Fast Mesh · stale Android group removed", DirectLinkStatus.DISCOVERING)
        runCatching {
            manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = removeStaleGroupBeforeDiscovery(manager, channel)
                override fun onFailure(reason: Int) = removeStaleGroupBeforeDiscovery(manager, channel)
            })
        }.onFailure { removeStaleGroupBeforeDiscovery(manager, channel) }
    }

    @SuppressLint("MissingPermission")
    private fun removeStaleGroupBeforeDiscovery(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = discoverPeersNow(manager, channel)
            override fun onFailure(reason: Int) = discoverPeersNow(manager, channel)
        })
    }

    @SuppressLint("MissingPermission")
    private fun clearOldGroupThenDiscover(manager: WifiP2pManager, channel: WifiP2pManager.Channel, attempt: Int) {
        val discover = { discoverPeersNow(manager, channel, attempt) }
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = discover()
            override fun onFailure(reason: Int) = discover()
        })
    }

    @SuppressLint("MissingPermission")
    private fun discoverPeersNow(manager: WifiP2pManager, channel: WifiP2pManager.Channel, attempt: Int = 0) {
        _peers.value = emptyList()
        discoveryCommandInFlight = true
        runCatching {
            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    discoveryCommandInFlight = false
                    _state.value = DirectLinkState(
                        DirectLinkStatus.DISCOVERING,
                        detail = "Fast Mesh · scanning for an automatic relay path",
                    )
                    startDiscoveryWatchdog(manager, channel)
                }

                override fun onFailure(reason: Int) {
                    discoveryCommandInFlight = false
                    if (isRecoverable(reason) && attempt < MAX_SYSTEM_RECOVERY_ATTEMPTS) {
                        val next = attempt + 1
                        _state.value = DirectLinkState(
                            DirectLinkStatus.DISCOVERING,
                            detail = "Android Wi‑Fi service was busy · recovery $next/$MAX_SYSTEM_RECOVERY_ATTEMPTS",
                        )
                        scope.launch {
                            delay(RECOVERY_BASE_DELAY_MS * next)
                            clearOldGroupThenDiscover(manager, channel, next)
                        }
                    } else fail(finalFailureText("Discovery", reason))
                }
            })
        }.onFailure {
            discoveryCommandInFlight = false
            fail("Discovery could not start: ${it.message ?: it.javaClass.simpleName}")
        }
    }

    /**
     * Full P2P discovery is channel-hopping. A single pass is unreliable when two
     * single-radio OEM phones start on different infrastructure channels (or on no
     * infrastructure network at all). Recheck the framework cache and start another
     * pass until a peer is found or group negotiation begins.
     */
    @SuppressLint("MissingPermission")
    private fun startDiscoveryWatchdog(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = scope.launch {
            var passStartedAt = System.currentTimeMillis()
            while (isActive) {
                delay(DISCOVERY_RECHECK_MS)
                if (_state.value.status != DirectLinkStatus.DISCOVERING || _state.value.wifiGroupFormed) return@launch
                // Reading the cache does not interrupt the radio's channel sweep.
                // On the Sony/Narzo pair a routerless peer first appeared after 36s;
                // stopping discovery every few seconds prevented that from happening.
                requestPeerList()
                if (System.currentTimeMillis() - passStartedAt >= DISCOVERY_FULL_PASS_MS) {
                    passStartedAt = System.currentTimeMillis()
                    startAppropriateDiscovery(manager, channel)
                }
            }
        }
    }

    private fun isForbiddenDisplayOrPrinter(device: WifiP2pDevice): Boolean =
        RescuePeerSelector.isForbiddenDeviceName(device.deviceName, device.primaryDeviceType)

    fun isItantraDevice(device: WifiP2pDevice): Boolean {
        if (isForbiddenDisplayOrPrinter(device)) {
            Log.d(TAG, "Ignoring display/printer Wi-Fi Direct device: ${device.deviceName} (${device.deviceAddress})")
            return false
        }
        if (device.deviceAddress in serviceVerifiedRescueAddresses) return true
        val name = device.deviceName ?: ""
        if (name.contains("itantra", ignoreCase = true)) return true
        // Allow peer mobile phones not named "itantra" (e.g. "[Phone] Galaxy F15 5G", "OPPO A78") while blacklisting TVs/printers
        return true
    }

    fun isItantraPeer(peer: DirectPeer): Boolean {
        if (!RescuePeerSelector.isCompatiblePhonePeer(peer.name)) return false
        if (peer.address in serviceVerifiedRescueAddresses) return true
        return true
    }

    private fun isLocalPreferredGroupOwner(peerAddress: String): Boolean =
        RescuePeerSelector.isPreferredInitiator(
            localNodeId = nodeId,
            peerNodeId = peerNodeIds[peerAddress],
            localDeviceAddress = localDeviceAddress,
            peerAddress = peerAddress,
        )

    @SuppressLint("MissingPermission")
    fun connect(peer: DirectPeer) {
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            _state.value = unsupportedState()
            return
        }
        if (!hasNearbyPermission()) {
            fail("Nearby-device permission missing")
            return
        }
        if (!isItantraPeer(peer)) {
            Log.w(TAG, "Refusing connection to non-iTantra device: ${peer.name} (${peer.address})")
            _state.value = _state.value.copy(detail = "Cannot connect to non-iTantra device: ${peer.name}")
            return
        }
        selectedPeerAddress = peer.address
        selectedPeerName = peer.name
        autoConnectJob?.cancel()
        autoConnectJob = null
        fastReuseJob?.cancel()
        fastReuseJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        discoveryCommandInFlight = false
        val generation = ++negotiationGeneration
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peer.name,
            "Request sent · this phone should wait; Android controls the receiving phone",
            activePeerAddress = peer.address,
        )
        val config = freshConnectionConfig(peer)
        // Connect directly without calling stopPeerDiscovery so Android does not flush its
        // internal mPeers scan cache, which would cause manager.connect to immediately fail.
        connectNow(manager, channel, config, peer, 0, generation)
    }

    /**
     * Always negotiate a fresh temporary group. The legacy WifiP2pConfig constructor
     * defaults to persistent-network reuse on several Android/OEM releases. When that
     * cached credential is stale, wpa_supplicant emits `reinvoke(<old network id>)`, no
     * consent UI appears on the peer, and the invitation eventually fails with status -1.
     *
     * The public Builder works on current Android releases, but Samsung's Android 10
     * implementation throws `network name must be non-empty` even when a peer device
     * address is supplied. Fall back to the legacy PBC configuration on affected OEMs.
     * Reflection forces netId = -1 (TEMPORARY_NETWORK_ID) on all Android versions so Android
     * never reinvokes stale persistent credentials.
     */
    @SuppressLint("SoonBlockedPrivateApi")
    private fun freshConnectionConfig(peer: DirectPeer): WifiP2pConfig {
        val goIntent = if (peer.isGroupOwner) {
            Log.i(TAG, "Target peer ${peer.name} is already Group Owner; setting groupOwnerIntent = 0 (Client join)")
            0
        } else {
            val isPreferredGo = isLocalPreferredGroupOwner(peer.address)
            val intent = if (isPreferredGo) 14 else 1
            Log.i(TAG, "Target peer ${peer.name} is not Group Owner; localPreferredGO=$isPreferredGo, groupOwnerIntent=$intent")
            intent
        }
        @Suppress("DEPRECATION")
        return WifiP2pConfig().apply legacyConfig@{
            deviceAddress = peer.address
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = goIntent
            runCatching {
                WifiP2pConfig::class.java.getDeclaredField("netId").apply {
                    isAccessible = true
                    setInt(this@legacyConfig, TEMPORARY_NETWORK_ID)
                }
            }.onFailure {
                Log.w(TAG, "Could not force a temporary legacy P2P group", it)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectNow(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
        peer: DirectPeer,
        attempt: Int,
        generation: Long,
    ) {
        if (generation != negotiationGeneration) return
        Log.i(TAG, "connectNow: Connecting to ${peer.name} (${peer.address}), isGO=${peer.isGroupOwner}, intent=${config.groupOwnerIntent}, wpsSetup=${config.wps.setup}")
        runCatching {
            manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "manager.connect onSuccess for ${peer.name}")
                    _state.value = DirectLinkState(
                        DirectLinkStatus.CONNECTING,
                        peer.name,
                        "Waiting for the receiving phone · no action is needed here",
                        activePeerAddress = peer.address,
                    )
                    pairingTimeoutJob?.cancel()
                    pairingTimeoutJob = scope.launch {
                        var secondsElapsed = 0
                        while (isActive && secondsElapsed < 25) {
                            val waitMs = if (secondsElapsed == 0) 2000L else 1000L
                            delay(waitMs)
                            secondsElapsed += (waitMs / 1000).toInt()
                            if (_state.value.wifiGroupFormed) return@launch
                            Log.d(TAG, "Fallback poll: requesting connection info ($secondsElapsed s elapsed)...")
                            requestConnectionInfo()
                            // 8-second fallback: if GO negotiation hangs and we are the preferred GO, createGroup directly
                            if (!peer.isGroupOwner && secondsElapsed >= 8 && !_state.value.wifiGroupFormed && isLocalPreferredGroupOwner(peer.address)) {
                                Log.i(TAG, "GO negotiation timed out after ${secondsElapsed}s; falling back to createGroup() as preferred host")
                                val fallbackListener = object : WifiP2pManager.ActionListener {
                                    override fun onSuccess() {
                                        Log.i(TAG, "Fallback createGroup succeeded")
                                        requestConnectionInfo()
                                    }
                                    override fun onFailure(reason: Int) {
                                        Log.w(TAG, "Fallback createGroup failed: ${reasonLabel(reason)}")
                                    }
                                }
                                manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                                    override fun onSuccess() = createPreferredGroup(manager, channel, fallbackListener)
                                    override fun onFailure(reason: Int) = createPreferredGroup(manager, channel, silentActionListener())
                                })
                                break
                            }
                        }
                        if (!_state.value.wifiGroupFormed) {
                            fail("Pairing timed out · restart Rescue Station on the receiving phone and try once more")
                        }
                    }
                }
                override fun onFailure(reason: Int) {
                    Log.w(TAG, "manager.connect onFailure for ${peer.name}: reason=${reasonLabel(reason)} ($reason), attempt=$attempt")
                    if (reason == WifiP2pManager.ERROR && attempt < MAX_SYSTEM_RECOVERY_ATTEMPTS) {
                        waitForOemNegotiation(manager, channel, config, peer, attempt, generation, reason)
                    } else if (isRecoverable(reason) && attempt < MAX_SYSTEM_RECOVERY_ATTEMPTS) {
                        recoverAndRetryConnection(manager, channel, config, peer, attempt + 1, generation, reason)
                    } else fail(finalFailureText("Connection", reason))
                }
            })
        }.onFailure { fail("Connection could not start: ${it.message ?: it.javaClass.simpleName}") }
    }

    /**
     * Some Android 15/16 OEM services return ERROR immediately after accepting the
     * CONNECT command into their state machine. Cancelling at that point destroys the
     * still-pending invitation before the receiver UI can display it. Observe the real
     * group state first and recover only when the grace period genuinely expires.
     */
    private fun waitForOemNegotiation(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
        peer: DirectPeer,
        attempt: Int,
        generation: Long,
        reason: Int,
    ) {
        if (generation != negotiationGeneration) return
        pairingTimeoutJob?.cancel()
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peer.name,
            "Invitation handed to Android · waiting for Phone B (do not retry yet)",
            activePeerAddress = peer.address,
        )
        pairingTimeoutJob = scope.launch {
            val polls = (OEM_NEGOTIATION_GRACE_MS / CONNECTION_POLL_MS).toInt()
            repeat(polls) {
                if (generation != negotiationGeneration || _state.value.wifiGroupFormed) return@launch
                requestConnectionInfo()
                delay(CONNECTION_POLL_MS)
            }
            if (generation == negotiationGeneration && !_state.value.wifiGroupFormed) {
                recoverAndRetryConnection(manager, channel, config, peer, attempt + 1, generation, reason)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recoverAndRetryConnection(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
        peer: DirectPeer,
        attempt: Int,
        generation: Long,
        reason: Int,
    ) {
        if (generation != negotiationGeneration) return
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peer.name,
            "Android ${reasonLabel(reason)} · clearing stale group · retry $attempt/$MAX_SYSTEM_RECOVERY_ATTEMPTS",
            activePeerAddress = peer.address,
        )
        val removeStaleGroup: () -> Unit = {
            runCatching {
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = scheduleConnectionRetry(manager, channel, config, peer, attempt, generation)
                    override fun onFailure(reason: Int) = scheduleConnectionRetry(manager, channel, config, peer, attempt, generation)
                })
            }.onFailure { scheduleConnectionRetry(manager, channel, config, peer, attempt, generation) }
            Unit
        }
        runCatching {
            manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { removeStaleGroup() }
                override fun onFailure(reason: Int) { removeStaleGroup() }
            })
        }.onFailure { removeStaleGroup() }
    }

    @SuppressLint("MissingPermission")
    private fun scheduleConnectionRetry(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
        peer: DirectPeer,
        attempt: Int,
        generation: Long,
    ) {
        scope.launch {
            delay(RECOVERY_BASE_DELAY_MS * attempt)
            if (generation != negotiationGeneration) return@launch
            connectNow(manager, channel, config, peer, attempt, generation)
        }
    }

    @SuppressLint("MissingPermission")
    fun hostRelay() {
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            _state.value = unsupportedState()
            return
        }
        if (!hasNearbyPermission()) {
            fail("Nearby-device permission missing")
            return
        }
        if (!isLocationReady()) {
            fail("Turn on Location, then try hosting again")
            return
        }
        start()
        if (!rescueStationMode) {
            runCatching { advertiseRescueService(manager, channel) }.onFailure {
                Log.w(TAG, "Could not initialize relay-service advertisement", it)
            }
        }
        fastReuseJob?.cancel()
        fastReuseJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        val generation = ++negotiationGeneration
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            "This phone will host",
            "Creating a compatibility relay group",
            isRelayOwner = true,
        )
        runCatching {
            manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = removeOldGroupThenHost(manager, channel, 0, generation)
                override fun onFailure(reason: Int) = removeOldGroupThenHost(manager, channel, 0, generation)
            })
        }.onFailure { fail("Relay group could not start: ${it.message ?: it.javaClass.simpleName}") }
    }

    @SuppressLint("MissingPermission")
    private fun removeOldGroupThenHost(manager: WifiP2pManager, channel: WifiP2pManager.Channel, attempt: Int, generation: Long) {
        if (generation != negotiationGeneration) return
        val create = { createHostedGroup(manager, channel, attempt, generation) }
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = create()
            override fun onFailure(reason: Int) = create()
        })
    }

    @SuppressLint("MissingPermission")
    private fun createHostedGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel, attempt: Int, generation: Long) {
        if (generation != negotiationGeneration) return
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                groupOwner = true
                _state.value = DirectLinkState(
                    DirectLinkStatus.CONNECTING,
                    "Relay group owner",
                    "2.4 GHz rescue group ready · discover from the other phone",
                    isRelayOwner = true,
                    wifiGroupFormed = true,
                )
                Log.i(TAG, "Rescue Group Owner created on the 2.4 GHz compatibility band")
                requestConnectionInfo()
            }

            override fun onFailure(reason: Int) {
                if (isRecoverable(reason) && attempt < MAX_SYSTEM_RECOVERY_ATTEMPTS) {
                    val next = attempt + 1
                    _state.value = DirectLinkState(
                        DirectLinkStatus.CONNECTING,
                        "This phone will host",
                        "Android ${reasonLabel(reason)} · rebuilding relay · retry $next/$MAX_SYSTEM_RECOVERY_ATTEMPTS",
                        isRelayOwner = true,
                    )
                    scope.launch {
                        delay(RECOVERY_BASE_DELAY_MS * next)
                        removeOldGroupThenHost(manager, channel, next, generation)
                    }
                } else fail(finalFailureText("Host relay", reason))
            }
        }
        createPreferredGroup(manager, channel, listener)
    }

    @SuppressLint("MissingPermission")
    private fun createPreferredGroup(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        listener: WifiP2pManager.ActionListener,
    ) {
        // Use standard WPS-PBC createGroup first so ColorOS/One UI/Android 11-16 clients can
        // join via Provision Discovery PBC without autonomous SoftAP REINVOKE failures.
        val triedStandard = runCatching {
            manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = listener.onSuccess()
                override fun onFailure(reason: Int) {
                    if (reason == WifiP2pManager.ERROR && Build.VERSION.SDK_INT >= 29) {
                        Log.w(TAG, "Standard createGroup returned ERROR; trying explicit 2.4 GHz builder")
                        create24GhzBuilderGroup(manager, channel, listener, fallbackErrorReason = reason)
                    } else {
                        listener.onFailure(reason)
                    }
                }
            })
        }
        if (triedStandard.isSuccess) return
        Log.w(TAG, "Standard createGroup threw; trying explicit 2.4 GHz builder", triedStandard.exceptionOrNull())
        if (Build.VERSION.SDK_INT >= 29) {
            create24GhzBuilderGroup(manager, channel, listener, fallbackErrorReason = WifiP2pManager.ERROR)
        } else {
            val err = triedStandard.exceptionOrNull()
            fail("Rescue group could not start: ${err?.message ?: err?.javaClass?.simpleName}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun create24GhzBuilderGroup(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        listener: WifiP2pManager.ActionListener,
        fallbackErrorReason: Int,
    ) {
        if (Build.VERSION.SDK_INT < 29) {
            listener.onFailure(fallbackErrorReason)
            return
        }
        val shortId = nodeId.replace("-", "").take(8).ifBlank { "node" }
        val passphrase = rescueGroupPassphrase.padEnd(8, '0').take(63)
        runCatching {
            val config = WifiP2pConfig.Builder()
                .setNetworkName("DIRECT-iT-iTantra-$shortId")
                .setPassphrase(passphrase)
                .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
                .enablePersistentMode(false)
                .build()
            manager.createGroup(channel, config, listener)
        }.onFailure { error ->
            Log.e(TAG, "Could not create the rescue group", error)
            fail("Rescue group could not start: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun rescueHello() = RescueLocation.hello(MessageCodec.encodeHello(nodeId, nodeName, preferredLanguage, crypto.publicKey), context)

    fun send(original: RadioMessage): Boolean {
        val location = RescueLocation.snapshot(context)
        val semantic = original.semantic ?: org.itantra.app.model.SemanticPayload(intent = org.itantra.app.model.SemanticIntent.UNKNOWN, confidence = 0f)
        val message = if (location == null) original else original.copy(semantic = semantic.copy(entities = semantic.entities + mapOf(
            "latitude" to location.latitude.toString(), "longitude" to location.longitude.toString(),
            "accuracy" to location.accuracy.toString(), "locationAt" to location.time.toString())))
        val targets = if (groupOwner && message.recipientId != null) {
            val direct = identifiedConnections().filter { it.remoteNodeId == message.recipientId }
            if (direct.isNotEmpty()) direct else identifiedConnections()
        } else identifiedConnections()
        val finalTargets = if (targets.isNotEmpty()) targets else activeConnections()
        if (finalTargets.isEmpty()) return false
        deduplicator.markIfNew(message.id)
        val raw = if (message.recipientId != null) {
            val recipient = _contacts.value.firstOrNull { it.id == message.recipientId }
            val recipientKey = recipient?.publicKey
            if (recipientKey != null) {
                runCatching {
                    MessageCodec.encodeSealed(
                        message, nodeId, nodeName, recipientKey, crypto, MAX_RELAY_HOPS,
                        binarySpeech = recipient.binarySpeech,
                        stcts = recipient.stcts
                    )
                }.getOrElse {
                    Log.w(TAG, "Failed to encode sealed message, falling back to unsealed: ${it.message}")
                    MessageCodec.encode(message, originId = nodeId, originName = nodeName, maxHops = MAX_RELAY_HOPS)
                }
            } else {
                Log.w(TAG, "No public key for recipient ${message.recipientId}, falling back to unsealed")
                MessageCodec.encode(message, originId = nodeId, originName = nodeName, maxHops = MAX_RELAY_HOPS)
            }
        } else {
            MessageCodec.encode(message, originId = nodeId, originName = nodeName, maxHops = MAX_RELAY_HOPS)
        }
        finalTargets.forEach { it.enqueue(raw, message.priority == MessagePriority.EMERGENCY, message.id) }
        return true
    }

    fun updatePreferredLanguage(languageCode: String) {
        preferredLanguage = languageCode
        identifiedConnections().forEach {
            it.enqueue(rescueHello(), emergency = true)
        }
        if (groupOwner) broadcastDirectory()
    }

    fun updateNodeName(name: String) {
        nodeName = name.trim().take(40).ifBlank { nodeName }
        setP2pDeviceName("iTantra-$nodeName")
        identifiedConnections().forEach {
            it.enqueue(rescueHello(), emergency = true)
        }
        if (groupOwner) broadcastDirectory()
    }

    fun sendReadReceipts(messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val targets = identifiedConnections()
        messageIds.distinct().forEach { id ->
            val raw = MessageCodec.encodeReadReceipt(id)
            targets.forEach { it.enqueue(raw, emergency = true) }
        }
    }

    fun testLink(): Boolean {
        val targets = identifiedConnections()
        if (targets.isEmpty()) return false
        val frame = MessageCodec.encodeProbe(UUID.randomUUID().toString(), System.currentTimeMillis())
        targets.forEach { it.enqueue(frame, emergency = true) }
        return true
    }

    /** Diagnostic completion receipt only for peers that advertised STCTS support. */
    fun sendSpeechCompletion(id: String, recipient: String, ttsMs: Long, audioMs: Long) {
        identifiedConnections().filter { it.remoteNodeId == recipient && it.stcts }.forEach {
            it.enqueue(
                org.itantra.wire.SnetraPacketCodec.encodeSpeechDoneToString(id, ttsMs, audioMs),
                emergency = true
            )
        }
    }

    fun sendImageChunk(chunk: ImageChunkPacket): Boolean {
        val targets = identifiedConnections().takeIf { it.isNotEmpty() } ?: activeConnections()
        val target = targets.firstOrNull { it.remoteNodeId == chunk.recipientId } ?: targets.firstOrNull() ?: return false
        target.enqueue(RescueImageCodec.encodeChunkToWire(chunk), false)
        return true
    }

    fun sendImageAck(ack: ImageAckPacket): Boolean {
        val targets = identifiedConnections().takeIf { it.isNotEmpty() } ?: activeConnections()
        val target = targets.firstOrNull { it.remoteNodeId == ack.recipientId } ?: targets.firstOrNull() ?: return false
        target.enqueue(RescueImageCodec.encodeAckToWire(ack), false)
        return true
    }

    fun sendLocateControl(
        action: String,
        sessionId: String,
        rssi: Int? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val targets = identifiedConnections().takeIf { it.isNotEmpty() } ?: activeConnections()
        if (targets.isEmpty()) return false
        val raw = MessageCodec.encodeLocateControl(action, sessionId, nodeId, rssi, timestampMs)
        targets.forEach { it.enqueue(raw, emergency = true) }
        return true
    }

    @SuppressLint("MissingPermission")
    fun sampleRssi(): Int? {
        val groupSsid = activeGroupNetworkName
        val groupBssid = activeGroupOwnerBssid
        if (groupSsid.isNullOrBlank() && groupBssid.isNullOrBlank()) return null
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val connectionInfo = runCatching { wifiManager.connectionInfo }.getOrNull()
        val connectedSsid = connectionInfo?.ssid?.removeSurrounding("\"")?.takeIf { it != "<unknown ssid>" }
        val connectedBssid = connectionInfo?.bssid?.takeIf { it != "02:00:00:00:00:00" }
        val matchesConnectedGroup =
            (!groupSsid.isNullOrBlank() && connectedSsid == groupSsid) ||
                (!groupBssid.isNullOrBlank() && connectedBssid.equals(groupBssid, ignoreCase = true))
        if (matchesConnectedGroup) {
            val rssi = connectionInfo?.rssi
            if (rssi != null && rssi in -110..-10) return rssi
        }
        if (groupOwner || !hasNearbyPermission()) return null
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastWifiScanRequestedAtMs >= 4_000L) {
            lastWifiScanRequestedAtMs = nowMs
            @Suppress("DEPRECATION")
            runCatching { wifiManager.startScan() }
        }
        val scanResults = runCatching { wifiManager.scanResults }.getOrNull().orEmpty()
        val nowUs = nowMs * 1_000L
        val match = scanResults.firstOrNull { result ->
            val ageUs = nowUs - result.timestamp
            val fresh = ageUs in 0L..15_000_000L
            fresh && (
                (!groupSsid.isNullOrBlank() && result.SSID == groupSsid) ||
                    (!groupBssid.isNullOrBlank() && result.BSSID.equals(groupBssid, ignoreCase = true))
                )
        }
        return match?.level?.takeIf { it in -110..-10 }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        emergencyAutoConnect = false
        rescueStationMode = false
        emergencyRecoveryJob?.cancel()
        emergencyRecoveryJob = null
        pairingTimeoutJob?.cancel()
        pairingTimeoutJob = null
        autoConnectJob?.cancel()
        autoConnectJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        negotiationGeneration += 1
        serviceVerifiedRescueAddresses.clear()
        peerNodeIds.clear()
        peerDisplayNames.clear()
        _peers.value = emptyList()
        runCatching {
            val frame = MessageCodec.encodeDisconnect(nodeId, "User requested disconnect")
            activeConnections().forEach { it.enqueue(frame, emergency = true) }
        }
        val manager = manager
        val channel = channel
        resetConnection("Session ended · choose Create or Join to connect again")
        if (manager == null || channel == null || !hasNearbyPermission()) return
        runCatching {
            manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) = Unit
            })
            manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) = Unit
            })
            manager.clearServiceRequests(channel, silentActionListener())
            manager.clearLocalServices(channel, silentActionListener())
            deletePersistentGroups(manager, channel)
        }
    }

    fun close() {
        closed = true
        negotiationGeneration += 1
        resetConnection("Transport closed")
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    private fun requestPeerList() {
        val manager = manager ?: return
        val channel = channel ?: return
        if (!hasNearbyPermission()) return
        runCatching {
            manager.requestPeers(channel) { list ->
                val itantraDevices = list.deviceList.filter { device -> isItantraDevice(device) }
                Log.d(TAG, "requestPeers returned ${list.deviceList.size} devices. Filtered iTantra devices=${itantraDevices.size}: ${itantraDevices.joinToString { "${it.deviceName} (${it.deviceAddress}) isGO=${it.isGroupOwner}" }}")
                _peers.value = itantraDevices.map { device ->
                    val customName = peerDisplayNames[device.deviceAddress]
                    if (customName != null) {
                        device.toDirectPeer().copy(name = customName)
                    } else {
                        device.toDirectPeer()
                    }
                }
                if (_peers.value.isEmpty() && _state.value.status == DirectLinkStatus.DISCOVERING) {
                    _state.value = _state.value.copy(detail = "Active P2P scan running · looking for iTantra nodes")
                } else if (_peers.value.isNotEmpty() && _state.value.status == DirectLinkStatus.DISCOVERING) {
                    scheduleAutomaticConnection()
                }
            }
        }.onFailure { fail("Could not read peer list: ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun scheduleAutomaticConnection() {
        val candidates = _peers.value.filter { it.state == DirectPeerState.AVAILABLE || it.state == DirectPeerState.CONNECTED }
        Log.d(TAG, "scheduleAutomaticConnection: Total peers=${_peers.value.size}, Candidates=${candidates.size}. Candidates: ${candidates.joinToString { it.name }}")
        if (candidates.isEmpty() || _state.value.status != DirectLinkStatus.DISCOVERING) return
        val trustedName = trustedPeerStore.getString("name", null)
        val trustedAt = trustedPeerStore.getLong("seenAt", 0L)
        val trustFresh = System.currentTimeMillis() - trustedAt in 0..TRUST_TTL_MS
        val ranked = RescuePeerSelector.rank(
            candidates,
            trustedName,
            trustFresh,
            serviceVerifiedRescueAddresses,
        )
        val best = ranked.first()
        ranked.forEachIndexed { index, peer ->
            Log.d(TAG, "scheduleAutomaticConnection: Peer ${peer.name} rank=$index groupOwner=${peer.isGroupOwner}")
        }
        val verified = best.isGroupOwner ||
            best.address in serviceVerifiedRescueAddresses ||
            best.name.contains("itantra", ignoreCase = true) ||
            (trustFresh && best.name == trustedName) ||
            candidates.size == 1
        if (!verified && !emergencyAutoConnect) {
            Log.d(TAG, "Candidate ${best.name} (${best.address}) is not verified via _itantra._tcp; awaiting verification")
            return
        }
        _state.value = _state.value.copy(
            detail = if (emergencyAutoConnect) {
                "SOS search · ${best.name} selected automatically"
            } else "Fast Mesh · ${best.name} selected automatically in ${System.currentTimeMillis() - discoveryStartedAt} ms",
        )
        val connectDelay = when {
            best.isGroupOwner || emergencyAutoConnect -> AUTO_CONNECT_DELAY_MS
            isLocalPreferredGroupOwner(best.address) -> AUTO_CONNECT_DELAY_MS + 600L
            else -> AUTO_CONNECT_DELAY_MS + 3_200L
        }
        autoConnectJob?.cancel()
        autoConnectJob = scope.launch {
            delay(connectDelay)
            if (_state.value.status == DirectLinkStatus.DISCOVERING) connect(best)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfo() {
        val manager = manager ?: return
        val channel = channel ?: return
        if (!hasNearbyPermission()) return
        runCatching {
            manager.requestConnectionInfo(channel) { info -> onConnectionInfo(info) }
        }.onFailure { fail("Could not read connection state: ${it.message ?: it.javaClass.simpleName}") }
    }

    @SuppressLint("MissingPermission")
    private fun requestActiveGroupMetadata() {
        val manager = manager ?: return
        val channel = channel ?: return
        if (!hasNearbyPermission()) return
        runCatching {
            manager.requestGroupInfo(channel) { group ->
                activeGroupNetworkName = group?.networkName?.takeIf { it.isNotBlank() }
                activeGroupOwnerBssid = group?.owner?.deviceAddress?.takeIf {
                    it.isNotBlank() && it != "02:00:00:00:00:00"
                }
            }
        }
    }

    private fun onConnectionInfo(info: WifiP2pInfo) {
        if (!info.groupFormed) {
            val linkWasActive = connections.isNotEmpty() || connectionJob?.isActive == true || _state.value.wifiGroupFormed
            if (linkWasActive) resetConnection("Rescue link interrupted · reconnecting automatically")
            if (linkWasActive && emergencyAutoConnect && emergencyRecoveryJob?.isActive != true) {
                emergencyRecoveryJob = scope.launch {
                    delay(EMERGENCY_RECONNECT_DELAY_MS)
                    if (!emergencyAutoConnect || _state.value.appHandshakeComplete) return@launch
                    if (rescueStationMode) hostRelay() else discover()
                }
            }
            return
        }
        emergencyRecoveryJob?.cancel()
        emergencyRecoveryJob = null
        autoConnectJob?.cancel()
        autoConnectJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        discoveryCommandInFlight = false
        groupOwner = info.isGroupOwner
        requestActiveGroupMetadata()
        pairingTimeoutJob?.cancel()
        pairingTimeoutJob = null
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            selectedPeerName ?: if (groupOwner) "Wi‑Fi Direct group" else "Paired device",
            "Android Wi‑Fi Direct is paired · waiting for iTantra on the other phone",
            isRelayOwner = groupOwner,
            activePeerAddress = selectedPeerAddress,
            wifiGroupFormed = true,
        )
        val groupOwnerHost = info.groupOwnerAddress?.hostAddress
        Log.i(
            TAG,
            "P2P group formed: owner=$groupOwner host=$groupOwnerHost; opening TCP only on the Wi-Fi Direct path",
        )
        if (groupOwner) {
            // Start wildcard ServerSocket immediately even if groupOwnerAddress is null on the first broadcast.
            if (connectionJob?.isActive != true) {
                startServer(groupOwnerHost ?: "0.0.0.0")
            } else {
                publishConnectionState()
            }
        } else if (groupOwnerHost == null) {
            Log.d(TAG, "P2P group formed as client before Group Owner IP arrived; polling connection info")
            val generation = negotiationGeneration
            scope.launch {
                delay(350L)
                if (generation == negotiationGeneration && connections.isEmpty() && connectionJob?.isActive != true) {
                    requestConnectionInfo()
                }
            }
        } else if (connections.isEmpty() && connectionJob?.isActive != true) {
            startClient(groupOwnerHost)
        } else {
            publishConnectionState()
        }
    }

    private fun startServer(groupOwnerHost: String) {
        if (serverStartInFlight || serverSocket?.let { it.isBound && !it.isClosed } == true) {
            Log.i(TAG, "P2P relay is already starting or listening; reusing it")
            publishConnectionState()
            return
        }
        serverStartInFlight = true
        connectionJob = scope.launch {
            try {
                serverSocket = ServerSocket().apply {
                    reuseAddress = true
                    // Bind to wildcard PORT so ServerSocket starts listening immediately
                    // without waiting for the kernel interface IPv4 assignment delay.
                    bind(InetSocketAddress(PORT))
                }
                Log.i(TAG, "P2P relay listening on ${serverSocket!!.localSocketAddress}")
                publishConnectionState()
                while (isActive) registerConnection(serverSocket!!.accept())
            } catch (error: Exception) {
                if (isActive) fail("Relay server failed: ${error.message ?: error.javaClass.simpleName}")
            } finally {
                serverStartInFlight = false
            }
        }
    }

    private fun startClient(host: String?) {
        if (host == null) {
            fail("Relay owner address is unavailable")
            return
        }
        connectionJob = scope.launch {
            val groupOwnerAddress = runCatching { InetAddress.getByName(host) }.getOrElse {
                fail("Invalid Wi-Fi Direct Group Owner IP")
                return@launch
            }
            repeat(20) { attempt ->
                val localP2pAddress = p2pAddressFor(groupOwnerAddress)
                if (localP2pAddress == null && attempt < 10) {
                    if (attempt == 0 || attempt == 5) {
                        Log.d(TAG, "Waiting for local P2P subnet IPv4 before TCP dial (GO=$host, attempt=${attempt + 1})")
                    }
                    delay(200L)
                } else {
                    var candidate: Socket? = null
                    val result = runCatching {
                        candidate = Socket().apply {
                            keepAlive = true
                            tcpNoDelay = true
                            // Bind strictly to the P2P subnet IPv4 when assigned so Wi-Fi STA never hijacks the route.
                            localP2pAddress?.let { p2pAddr ->
                                runCatching { bind(InetSocketAddress(p2pAddr, 0)) }
                            }
                            connect(InetSocketAddress(groupOwnerAddress, PORT), 1500)
                        }
                        Log.i(TAG, "P2P socket connected ${candidate!!.localSocketAddress} -> ${candidate!!.remoteSocketAddress}")
                        registerConnection(candidate!!)
                    }
                    if (result.isSuccess) return@launch
                    runCatching { candidate?.close() }
                    Log.w(TAG, "P2P socket attempt ${attempt + 1} failed: ${result.exceptionOrNull()?.message}")
                    delay(150L + 100L * attempt.coerceAtMost(5))
                }
            }
            fail("Could not open relay socket")
        }
    }

    /** Returns only an interface address on the Group Owner's IPv4 subnet. */
    private fun p2pAddressFor(groupOwnerAddress: InetAddress): Inet4Address? {
        val owner = groupOwnerAddress as? Inet4Address ?: return null
        return NetworkInterface.getNetworkInterfaces()?.toList()
            ?.asSequence()
            ?.filter { it.isUp }
            ?.flatMap { it.inetAddresses.toList().asSequence() }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { candidate ->
                !candidate.isLoopbackAddress && sameIpv4Subnet(candidate, owner)
            }
    }

    private fun sameIpv4Subnet(left: Inet4Address, right: Inet4Address): Boolean {
        val a = left.address
        val b = right.address
        // Android Wi-Fi Direct DHCP uses a /24 link subnet across supported API levels.
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2]
    }

    private fun registerConnection(connectedSocket: Socket) {
        // A real TCP attachment proves the reused group is live.
        fastReuseJob?.cancel()
        fastReuseJob = null
        connectedSocket.keepAlive = true
        connectedSocket.tcpNoDelay = true
        val id = connectedSocket.remoteSocketAddress.toString()
        val connection = PeerConnection(id, connectedSocket, sessionSequence.incrementAndGet())
        connections.put(id, connection)?.close()
        connection.start()
        publishConnectionState()
    }

    private suspend fun handleFrame(source: PeerConnection, frame: WireFrame) {
        when (frame) {
            is WireFrame.SpeechCompletion -> Unit
            is WireFrame.Message -> {
                val isDirect1on1 = activeConnections().size == 1
                val addressedToThisPhone = frame.packet.recipientId == null ||
                    frame.packet.recipientId == nodeId ||
                    (isDirect1on1 && !groupOwner) ||
                    (isDirect1on1 && groupOwner && frame.packet.recipientId != null)
                if (addressedToThisPhone) {
                    source.enqueue(MessageCodec.encodeAcknowledgement(frame.packet.id), emergency = true)
                }
                if (!deduplicator.markIfNew(frame.packet.id)) return
                if (addressedToThisPhone) {
                    _incoming.emit(frame.packet)
                }
                if (groupOwner && frame.packet.hopCount < frame.packet.maxHops && !addressedToThisPhone) {
                    val relayed = MessageCodec.encode(frame.packet, hopCount = frame.packet.hopCount + 1)
                    PeerRelayRoute.select(
                        candidates = identifiedConnections(),
                        sourceConnectionId = source.id,
                        recipientNodeId = frame.packet.recipientId,
                        connectionId = { it.id },
                        nodeId = { it.remoteNodeId },
                    ).forEach {
                        it.enqueue(relayed, frame.packet.priority == MessagePriority.EMERGENCY)
                    }
                }
            }
            is WireFrame.SealedMessage -> {
                val isDirect1on1 = activeConnections().size == 1
                val addressedToThisPhone = frame.recipientId == nodeId || isDirect1on1
                var opened: WireFrame.Message? = null
                if (addressedToThisPhone) {
                    opened = runCatching { MessageCodec.open(frame, crypto) }.getOrNull()
                    if (opened != null) {
                        source.enqueue(MessageCodec.encodeAcknowledgement(frame.id), emergency = true)
                        if (deduplicator.markIfNew(frame.id)) _incoming.emit(opened.packet)
                    }
                }
                if (groupOwner && opened == null && frame.hopCount < frame.maxHops) {
                    val relayed = MessageCodec.encode(frame, frame.hopCount + 1)
                    PeerRelayRoute.select(
                        candidates = identifiedConnections(),
                        sourceConnectionId = source.id,
                        recipientNodeId = frame.recipientId,
                        connectionId = { it.id },
                        nodeId = { it.remoteNodeId },
                    ).forEach { it.enqueue(relayed, emergency = true) }
                }
            }
            is WireFrame.Acknowledgement -> {
                _acknowledged.emit(frame.messageId)
                if (groupOwner) {
                    val relayedAck = MessageCodec.encodeAcknowledgement(frame.messageId)
                    identifiedConnections().filterNot { it.id == source.id }.forEach {
                        it.enqueue(relayedAck, emergency = true)
                    }
                }
            }
            is WireFrame.ReadReceipt -> {
                _readReceipts.emit(frame.messageId to frame.readAtMs)
                if (groupOwner) {
                    val relayed = MessageCodec.encodeReadReceipt(frame.messageId, frame.readAtMs)
                    identifiedConnections().filterNot { it.id == source.id }.forEach {
                        it.enqueue(relayed, emergency = true)
                    }
                }
            }
            is WireFrame.Hello -> {
                source.compactWire = frame.compactWire
                source.sessionWire = frame.sessionWire
                source.binarySpeech = frame.binarySpeech
                source.stcts = frame.stcts
                Log.i(TAG, "STCTS reconstruction capability=${frame.stcts}")
                if (frame.sessionWire) source.socket.soTimeout = 90_000
                Log.i(TAG, "Low bitrate negotiation: session=${frame.sessionWire} binarySpeech=${frame.binarySpeech}")
                Log.i(TAG, "Peer hello accepted: compactPeer=${frame.compactWire}")
                if (frame.role == "rescue") RescueLocation.refresh(context) {
                    source.enqueue(rescueHello(), emergency = true)
                }
                fastReuseJob?.cancel()
                source.remoteNodeId = frame.nodeId
                source.remoteName = frame.name
                source.remoteLanguage = frame.languageCode
                source.remotePublicKey = frame.publicKey
                val claim = peerSessions.claim(frame.nodeId, source, source.order)
                if (!claim.accepted) {
                    Log.i(TAG, "Closing stale duplicate session for node ${frame.nodeId}")
                    removeConnection(source)
                    return
                }
                claim.displaced?.let { duplicate ->
                    Log.i(TAG, "Replacing duplicate session for node ${frame.nodeId}")
                    removeConnection(duplicate)
                }
                selectedPeerName?.let { name ->
                    trustedPeerStore.edit().putString("name", name).putLong("seenAt", System.currentTimeMillis()).apply()
                }
                val peerContact = DirectContact(
                    frame.nodeId,
                    frame.name,
                    frame.languageCode,
                    connected = true,
                    publicKey = frame.publicKey,
                    binarySpeech = frame.binarySpeech,
                    stcts = frame.stcts,
                )
                if (groupOwner) {
                    _contacts.value = (_contacts.value.filterNot { it.id == frame.nodeId } + peerContact)
                    broadcastDirectory()
                } else {
                    _contacts.value = listOf(peerContact)
                }
                publishConnectionState()
            }
            is WireFrame.Directory -> if (!groupOwner) {
                val directPeers = frame.contacts.filterNot { it.id == nodeId }
                if (directPeers.isNotEmpty()) {
                    _contacts.value = directPeers
                }
            }
            is WireFrame.Probe -> source.enqueue(
                MessageCodec.encodeProbeReply(frame.id, frame.sentAtMs),
                emergency = true,
            )
            is WireFrame.ProbeReply -> _probeResults.emit(
                (System.currentTimeMillis() - frame.sentAtMs).coerceAtLeast(0),
            )
            is WireFrame.Disconnect -> {
                Log.i(TAG, "Peer disconnected: ${frame.reason}")
                source.close()
            }
            is WireFrame.ImageChunk -> {
                _incomingImageChunks.tryEmit(frame.packet)
                source.enqueue(RescueImageCodec.encodeAckToWire(ImageAckPacket(frame.packet.transferId, frame.packet.chunkIndex, nodeId, frame.packet.senderId)), false)
            }
            is WireFrame.ImageAck -> _imageAcks.tryEmit(frame.packet)
            is WireFrame.LocateControl -> _locateEvents.emit(frame)
        }
    }

    private fun broadcastDirectory() {
        val directory = buildList {
            add(DirectContact(nodeId, nodeName, preferredLanguage, publicKey = crypto.publicKey, binarySpeech = true,
                stcts = org.itantra.stcts.BrotliNative.available))
            val peers = (peerSessions.values() + connections.values).distinctBy { it.id }
            peers.filter { it.socket.isConnected && !it.socket.isClosed && it.remoteNodeId != null }.forEach { connection ->
                connection.remoteNodeId?.let { rId ->
                    add(DirectContact(
                        rId,
                        connection.remoteName,
                        connection.remoteLanguage,
                        connected = true,
                        publicKey = connection.remotePublicKey,
                        binarySpeech = connection.binarySpeech,
                        stcts = connection.stcts,
                    ))
                }
            }
        }.distinctBy { it.id }
        val peerList = directory.filterNot { it.id == nodeId }
        if (peerList.isNotEmpty()) {
            _contacts.value = peerList
        }
        val frame = MessageCodec.encodeDirectory(directory)
        identifiedConnections().forEach { it.enqueue(frame, emergency = true) }
    }

    private fun activeConnections(): List<PeerConnection> = connections.values.filter {
        it.socket.isConnected && !it.socket.isClosed
    }

    private fun identifiedConnections(): List<PeerConnection> =
        (peerSessions.values() + connections.values)
            .distinctBy { it.id }
            .filter { it.socket.isConnected && !it.socket.isClosed && it.remoteNodeId != null }

    private fun removeConnection(connection: PeerConnection) {
        if (!connections.remove(connection.id, connection)) return
        connection.remoteNodeId?.let { peerSessions.remove(it, connection) }
        connection.close()
        if (groupOwner) broadcastDirectory()
        publishConnectionState()
    }

    private fun publishConnectionState() {
        val socketCount = activeConnections().size
        val identified = identifiedConnections()
        val count = identified.size
        if (identified.isNotEmpty() && _contacts.value.isEmpty()) {
            _contacts.value = identified.mapNotNull { conn ->
                conn.remoteNodeId?.let { rId ->
                    DirectContact(
                        rId,
                        conn.remoteName,
                        conn.remoteLanguage,
                        connected = true,
                        publicKey = conn.remotePublicKey,
                        binarySpeech = conn.binarySpeech,
                        stcts = conn.stcts,
                    )
                }
            }
        }
        _state.value = when {
            groupOwner && count == 0 -> DirectLinkState(
                DirectLinkStatus.CONNECTING,
                "Relay group owner",
                if (socketCount > 0) "Wi‑Fi peer attached · waiting for its iTantra handshake" else "Wi‑Fi group open · open iTantra on the other phone",
                connectedPeers = 0,
                isRelayOwner = true,
                activePeerAddress = selectedPeerAddress,
                wifiGroupFormed = true,
            )
            groupOwner -> DirectLinkState(
                DirectLinkStatus.CONNECTED,
                if (count == 1) identified.first().remoteName else "Relay group • $count peer${if (count == 1) "" else "s"}",
                if (count == 1) "${identified.first().remoteName} connected · ready to talk" else "Mesh relay active — emergency packets have priority",
                connectedPeers = count,
                isRelayOwner = true,
                activePeerAddress = selectedPeerAddress,
                wifiGroupFormed = true,
                appHandshakeComplete = true,
            )
            count > 0 -> DirectLinkState(
                DirectLinkStatus.CONNECTED,
                identified.firstOrNull()?.remoteName ?: selectedPeerName ?: "Connected to relay owner",
                "Secure local packet channel active · ready to talk",
                connectedPeers = 1,
                isRelayOwner = false,
                activePeerAddress = selectedPeerAddress,
                wifiGroupFormed = true,
                appHandshakeComplete = true,
            )
            else -> DirectLinkState(
                DirectLinkStatus.CONNECTING,
                selectedPeerName ?: "Connecting to relay owner",
                "Creating the application packet channel",
                activePeerAddress = selectedPeerAddress,
                wifiGroupFormed = true,
            )
        }
    }

    private fun fail(message: String) {
        _state.value = DirectLinkState(DirectLinkStatus.ERROR, detail = message)
    }

    private fun resetConnection(detail: String, status: DirectLinkStatus = DirectLinkStatus.IDLE) {
        autoConnectJob?.cancel()
        autoConnectJob = null
        discoveryWatchdogJob?.cancel()
        discoveryWatchdogJob = null
        discoveryRestartJob?.cancel()
        discoveryRestartJob = null
        serviceFallbackJob?.cancel()
        serviceFallbackJob = null
        discoveryCommandInFlight = false
        autoConnectJob?.cancel()
        autoConnectJob = null
        connectionJob?.cancel()
        connectionJob = null
        pairingTimeoutJob?.cancel()
        pairingTimeoutJob = null
        fastReuseJob?.cancel()
        fastReuseJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverStartInFlight = false
        connections.values.toList().forEach { it.close() }
        connections.clear()
        peerSessions.clear()
        selectedPeerAddress = null
        selectedPeerName = null
        _peers.value = emptyList()
        _contacts.value = emptyList()
        serviceVerifiedRescueAddresses.clear()
        groupOwner = false
        activeGroupNetworkName = null
        activeGroupOwnerBssid = null
        lastWifiScanRequestedAtMs = 0L
        _state.value = DirectLinkState(status, detail = detail)
    }

    private fun isLocationReady(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) return true
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return LocationManagerCompat.isLocationEnabled(locationManager)
    }

    private fun WifiP2pDevice.toDirectPeer() = DirectPeer(
        name = deviceName.ifBlank { "Android device" },
        address = deviceAddress,
        state = when (status) {
            WifiP2pDevice.CONNECTED -> DirectPeerState.CONNECTED
            WifiP2pDevice.INVITED -> DirectPeerState.CONNECTING
            WifiP2pDevice.AVAILABLE -> DirectPeerState.AVAILABLE
            WifiP2pDevice.UNAVAILABLE -> DirectPeerState.UNAVAILABLE
            WifiP2pDevice.FAILED -> DirectPeerState.FAILED
            else -> DirectPeerState.UNKNOWN
        },
        isGroupOwner = isGroupOwner,
    )

    private fun hasNearbyPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            val nearbyGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
            if (nearbyGranted) return true
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun reasonText(action: String, reason: Int): String = when (reason) {
        WifiP2pManager.BUSY -> "$action delayed: Wi‑Fi is busy; wait a moment and retry"
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi‑Fi Direct is not supported on this phone"
        WifiP2pManager.ERROR -> "$action failed due to a system error"
        else -> "$action failed ($reason)"
    }

    private fun isRecoverable(reason: Int): Boolean = reason == WifiP2pManager.BUSY || reason == WifiP2pManager.ERROR

    private fun reasonLabel(reason: Int): String = when (reason) {
        WifiP2pManager.BUSY -> "service busy"
        WifiP2pManager.ERROR -> "system error"
        else -> "error $reason"
    }

    private fun finalFailureText(action: String, reason: Int): String = when (reason) {
        WifiP2pManager.BUSY, WifiP2pManager.ERROR ->
            "$action could not recover from Android ${reasonLabel(reason)} · turn Wi‑Fi off/on on both phones, keep Location on, then use compatibility host mode"
        else -> reasonText(action, reason)
    }

    private fun silentActionListener() = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = Unit
        override fun onFailure(reason: Int) = Unit
    }

    private fun createChannel(): WifiP2pManager.Channel? = manager?.initialize(context, context.mainLooper) {
        if (closed) return@initialize
        negotiationGeneration += 1
        channel = createChannel()
        resetConnection(
            "Android restarted its Wi‑Fi Direct service · channel recovered; tap Start connection again",
            DirectLinkStatus.ERROR,
        )
    }

    private fun unsupportedState() = DirectLinkState(
        DirectLinkStatus.UNSUPPORTED,
        detail = "Wi‑Fi Direct is unavailable on this device (emulators normally do not support it)",
    )
}
