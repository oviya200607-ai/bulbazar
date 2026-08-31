package org.itantra.app.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.util.UUID
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** One-to-one offline Bluetooth Classic RFCOMM bearer for the iTantra wire protocol. */
class BluetoothTransport(private val context: Context) {
    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("f04b7d2e-3181-4f31-9e36-26173000a11e")
        private const val SERVICE_NAME = "iTantra Offline Link"
    }

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nodeId = context.getSharedPreferences("itantra-node", Context.MODE_PRIVATE).let { preferences ->
        preferences.getString("node-id", null) ?: UUID.randomUUID().toString().take(8).also {
            preferences.edit().putString("node-id", it).apply()
        }
    }
    private var nodeName = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", null)?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra phone" }
    private var preferredLanguage = "hi"
    private val crypto = NodeCrypto(context)
    private val deduplicator = MessageDeduplicator()
    private val sequence = AtomicLong()
    private val discovered = linkedMapOf<String, DirectPeer>()

    private val _state = MutableStateFlow(
        if (adapter == null) DirectLinkState(
            DirectLinkStatus.UNSUPPORTED,
            detail = "Bluetooth Classic is not available on this device",
        ) else DirectLinkState(detail = "Bluetooth ready")
    )
    val state = _state.asStateFlow()
    private val _peers = MutableStateFlow<List<DirectPeer>>(emptyList())
    val peers = _peers.asStateFlow()
    private val _contacts = MutableStateFlow<List<DirectContact>>(emptyList())
    val contacts = _contacts.asStateFlow()
    private val _incoming = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 32)
    val incoming = _incoming.asSharedFlow()
    private val _acknowledged = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val acknowledged = _acknowledged.asSharedFlow()
    private val _readReceipts = MutableSharedFlow<Pair<String, Long>>(extraBufferCapacity = 32)
    val readReceipts = _readReceipts.asSharedFlow()
    private val _probeResults = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val probeResults = _probeResults.asSharedFlow()

    private var registered = false
    private var serverSocket: BluetoothServerSocket? = null
    private var serverJob: Job? = null
    private var connectJob: Job? = null
    private var session: Session? = null

    private data class OutboundFrame(
        val raw: String,
        val emergency: Boolean,
        val sequence: Long,
    ) : Comparable<OutboundFrame> {
        override fun compareTo(other: OutboundFrame): Int {
            if (emergency != other.emergency) return if (emergency) -1 else 1
            return sequence.compareTo(other.sequence)
        }
    }

    private inner class Session(val socket: BluetoothSocket) {
        private val queue = PriorityBlockingQueue<OutboundFrame>()
        private var writerJob: Job? = null
        private var readerJob: Job? = null
        var remoteNodeId: String? = null
        var remoteName: String = safeDeviceName(socket.remoteDevice)
        var remoteLanguage: String = "hi"
        var remotePublicKey: String? = null

        fun start() {
            enqueue(MessageCodec.encodeHello(nodeId, nodeName, preferredLanguage, crypto.publicKey), true)
            writerJob = scope.launch {
                try {
                    val output = DataOutputStream(socket.outputStream)
                    while (isActive && socket.isConnected) {
                        val frame = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        output.writeUTF(frame.raw)
                        output.flush()
                    }
                } catch (_: Exception) {
                } finally {
                    onSessionClosed(this@Session)
                }
            }
            readerJob = scope.launch {
                try {
                    val input = DataInputStream(socket.inputStream)
                    while (isActive && socket.isConnected) handleFrame(this@Session, MessageCodec.decodeFrame(input.readUTF()))
                } catch (_: Exception) {
                } finally {
                    onSessionClosed(this@Session)
                }
            }
        }

        fun enqueue(raw: String, emergency: Boolean) {
            queue.offer(OutboundFrame(raw, emergency, sequence.incrementAndGet()))
        }

        fun close() {
            writerJob?.cancel()
            readerJob?.cancel()
            runCatching { socket.close() }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> intent.bluetoothDevice()?.let(::addPeer)
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> if (_state.value.status == DirectLinkStatus.DISCOVERING) {
                    _state.value = _state.value.copy(
                        detail = if (_peers.value.isEmpty()) "No phones found · make Phone B visible, then scan again"
                        else "Choose Phone B from the list",
                    )
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_OFF) {
                    disconnect("Bluetooth was turned off")
                }
            }
        }
    }

    fun start() {
        if (registered || adapter == null) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        registered = true
    }

    @SuppressLint("MissingPermission")
    fun discover() {
        val currentAdapter = adapter ?: return unsupported()
        if (!hasPermission()) return fail("Nearby Bluetooth permission missing")
        if (!currentAdapter.isEnabled) return fail("Turn on Bluetooth, then scan again")
        start()
        discovered.clear()
        currentAdapter.bondedDevices.orEmpty().forEach(::addPeer)
        currentAdapter.cancelDiscovery()
        _state.value = DirectLinkState(DirectLinkStatus.DISCOVERING, detail = "Scanning for visible and paired phones…")
        if (!currentAdapter.startDiscovery()) fail("Bluetooth scan could not start")
    }

    @SuppressLint("MissingPermission")
    fun host() {
        val currentAdapter = adapter ?: return unsupported()
        if (!hasPermission()) return fail("Nearby Bluetooth permission missing")
        if (!currentAdapter.isEnabled) return fail("Turn on Bluetooth before waiting for a connection")
        start()
        runCatching { serverSocket?.close() }
        serverSocket = null
        disconnectSocketOnly()
        serverJob?.cancel()
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peerName = "Waiting for Phone A",
            detail = "Bluetooth visible · iTantra service is listening",
            isRelayOwner = true,
        )
        serverJob = scope.launch {
            try {
                serverSocket = currentAdapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                val accepted = serverSocket?.accept() ?: return@launch
                serverSocket?.close()
                serverSocket = null
                attach(accepted, isHost = true)
            } catch (error: Exception) {
                if (isActive) fail("Bluetooth receive failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(peer: DirectPeer) {
        val currentAdapter = adapter ?: return unsupported()
        if (!hasPermission()) return fail("Nearby Bluetooth permission missing")
        if (!currentAdapter.isEnabled) return fail("Turn on Bluetooth before connecting")
        start()
        currentAdapter.cancelDiscovery()
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverJob?.cancel()
        disconnectSocketOnly()
        connectJob?.cancel()
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peerName = peer.name,
            detail = "Connecting · approve Android Bluetooth pairing if requested",
            activePeerAddress = peer.address,
        )
        connectJob = scope.launch {
            val socket = runCatching {
                currentAdapter.getRemoteDevice(peer.address).createRfcommSocketToServiceRecord(SERVICE_UUID).apply { connect() }
            }.getOrElse {
                fail("Could not connect · make Phone B visible and tap Wait on Phone B first")
                return@launch
            }
            attach(socket, isHost = false)
        }
    }

    fun send(message: RadioMessage): Boolean {
        val active = session?.takeIf { it.remoteNodeId != null } ?: return false
        if (message.recipientId != null && message.recipientId != active.remoteNodeId) return false
        deduplicator.markIfNew(message.id)
        val raw = if (message.recipientId != null) {
            val key = active.remotePublicKey ?: return false
            runCatching { MessageCodec.encodeSealed(message, nodeId, nodeName, key, crypto, maxHops = 1) }.getOrNull() ?: return false
        } else MessageCodec.encode(message, nodeId, nodeName, maxHops = 1)
        active.enqueue(raw, message.priority == MessagePriority.EMERGENCY)
        return true
    }

    fun sendReadReceipts(messageIds: Collection<String>) {
        val active = session ?: return
        messageIds.distinct().forEach { active.enqueue(MessageCodec.encodeReadReceipt(it), true) }
    }

    fun testLink(): Boolean {
        val active = session?.takeIf { it.remoteNodeId != null } ?: return false
        active.enqueue(MessageCodec.encodeProbe(UUID.randomUUID().toString(), System.currentTimeMillis()), true)
        return true
    }

    fun updatePreferredLanguage(languageCode: String) {
        preferredLanguage = languageCode
        sendHello()
    }

    fun updateNodeName(name: String) {
        nodeName = name.trim().take(40).ifBlank { nodeName }
        sendHello()
    }

    fun disconnect() = disconnect("Bluetooth session ended")

    fun close() {
        disconnect("Bluetooth transport closed")
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
        scope.cancel()
    }

    private fun sendHello() {
        session?.enqueue(MessageCodec.encodeHello(nodeId, nodeName, preferredLanguage, crypto.publicKey), true)
    }

    @SuppressLint("MissingPermission")
    private fun attach(socket: BluetoothSocket, isHost: Boolean) {
        session?.close()
        val newSession = Session(socket)
        session = newSession
        _state.value = DirectLinkState(
            DirectLinkStatus.CONNECTING,
            peerName = safeDeviceName(socket.remoteDevice),
            detail = "Bluetooth socket connected · verifying iTantra",
            connectedPeers = 1,
            isRelayOwner = isHost,
            activePeerAddress = socket.remoteDevice.address,
            wifiGroupFormed = true,
        )
        newSession.start()
    }

    private suspend fun handleFrame(source: Session, frame: WireFrame) {
        when (frame) {
            is WireFrame.Hello -> {
                source.remoteNodeId = frame.nodeId
                source.remoteName = frame.name
                source.remoteLanguage = frame.languageCode
                source.remotePublicKey = frame.publicKey
                _contacts.value = listOf(DirectContact(frame.nodeId, frame.name, frame.languageCode, true, frame.publicKey))
                _state.value = _state.value.copy(
                    status = DirectLinkStatus.CONNECTED,
                    peerName = frame.name,
                    detail = "Bluetooth + encrypted iTantra handshake verified",
                    connectedPeers = 1,
                    wifiGroupFormed = true,
                    appHandshakeComplete = true,
                )
            }
            is WireFrame.Message -> if (frame.packet.recipientId == null || frame.packet.recipientId == nodeId) {
                source.enqueue(MessageCodec.encodeAcknowledgement(frame.packet.id), true)
                if (deduplicator.markIfNew(frame.packet.id)) _incoming.emit(frame.packet)
            }
            is WireFrame.SealedMessage -> if (frame.recipientId == nodeId) {
                val opened = runCatching { MessageCodec.open(frame, crypto) }.getOrNull()
                if (opened != null && deduplicator.markIfNew(frame.id)) {
                    source.enqueue(MessageCodec.encodeAcknowledgement(frame.id), true)
                    _incoming.emit(opened.packet)
                }
            }
            is WireFrame.Acknowledgement -> _acknowledged.emit(frame.messageId)
            is WireFrame.ReadReceipt -> _readReceipts.emit(frame.messageId to frame.readAtMs)
            is WireFrame.Probe -> source.enqueue(MessageCodec.encodeProbeReply(frame.id, frame.sentAtMs), true)
            is WireFrame.ProbeReply -> _probeResults.emit((System.currentTimeMillis() - frame.sentAtMs).coerceAtLeast(0))
            is WireFrame.Directory -> Unit
        }
    }

    @SuppressLint("MissingPermission")
    private fun addPeer(device: BluetoothDevice) {
        val address = runCatching { device.address }.getOrNull() ?: return
        val bonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        discovered[address] = DirectPeer(
            name = safeDeviceName(device),
            address = address,
            state = if (bonded) DirectPeerState.CONNECTED else DirectPeerState.AVAILABLE,
        )
        _peers.value = discovered.values.toList()
        if (_state.value.status == DirectLinkStatus.DISCOVERING) _state.value = _state.value.copy(detail = "Choose Phone B from the list")
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String = runCatching { device.name }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: "Bluetooth phone"

    private fun onSessionClosed(closed: Session) {
        if (session !== closed) return
        session = null
        _contacts.value = emptyList()
        _state.value = DirectLinkState(detail = "Bluetooth disconnected · reconnect from the Link page")
    }

    @SuppressLint("MissingPermission")
    private fun disconnect(reason: String) {
        adapter?.let { runCatching { it.cancelDiscovery() } }
        connectJob?.cancel()
        serverJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        disconnectSocketOnly()
        _contacts.value = emptyList()
        _state.value = if (adapter == null) DirectLinkState(DirectLinkStatus.UNSUPPORTED, detail = reason)
        else DirectLinkState(detail = reason)
    }

    private fun disconnectSocketOnly() {
        val old = session
        session = null
        old?.close()
    }

    private fun fail(detail: String) {
        _state.value = DirectLinkState(DirectLinkStatus.ERROR, detail = detail)
    }

    private fun unsupported() {
        _state.value = DirectLinkState(DirectLinkStatus.UNSUPPORTED, detail = "Bluetooth Classic is unavailable")
    }

    private fun hasPermission(): Boolean = if (Build.VERSION.SDK_INT >= 31) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    } else ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun Intent.bluetoothDevice(): BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
}
