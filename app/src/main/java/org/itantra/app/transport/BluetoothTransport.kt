package org.itantra.app.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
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
import android.os.ParcelUuid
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
import org.itantra.wire.SessionWire
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** One-to-one offline Bluetooth Classic RFCOMM bearer for the iTantra wire protocol. */
class BluetoothTransport(private val context: Context) {
    companion object {
        private const val TAG = "ITantraBluetooth"
        val SERVICE_UUID: UUID = UUID.fromString("f04b7d2e-3181-4f31-9e36-26173000a11e")
        private const val SERVICE_NAME = "iTantra Offline Link"
    }

    var onBluetoothEnableRequired: (() -> Unit)? = null

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val nodeId = HubWifiTransport.loadPersistentNodeId(context)
    private var nodeName = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", null)?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra phone" }
    private var preferredLanguage = "en"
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
    private val _messageTxBytes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val messageTxBytes = _messageTxBytes.asStateFlow()
    private val _incomingImageChunks = MutableSharedFlow<ImageChunkPacket>(extraBufferCapacity = 1024)
    val incomingImageChunks = _incomingImageChunks.asSharedFlow()
    private val _imageAcks = MutableSharedFlow<ImageAckPacket>(extraBufferCapacity = 1024)
    val imageAcks = _imageAcks.asSharedFlow()
    private val _locateEvents = MutableSharedFlow<WireFrame.LocateControl>(extraBufferCapacity = 32)
    val locateEvents = _locateEvents.asSharedFlow()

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

    private var registered = false
    private var serverSocket: BluetoothServerSocket? = null
    private var serverJob: Job? = null
    private var connectJob: Job? = null
    private var session: Session? = null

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

    private inner class Session(val socket: BluetoothSocket) {
        private val queue = PriorityBlockingQueue<OutboundFrame>()
        private var writerJob: Job? = null
        private var readerJob: Job? = null
        var remoteNodeId: String? = null
        var remoteName: String = safeDeviceName(socket.remoteDevice)
        var remoteLanguage: String = "en"
        var remotePublicKey: String? = null
        @Volatile var compactWire = false
        @Volatile var sessionWire = false
        @Volatile var binarySpeech = false
        @Volatile var stcts = false
        private val wire = SessionWire()

        fun start() {
            enqueue(MessageCodec.encodeHello(nodeId, nodeName, preferredLanguage, crypto.publicKey), true)
            writerJob = scope.launch {
                try {
                    val output = DataOutputStream(socket.outputStream)
                    while (isActive && socket.isConnected) {
                        val frame = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        synchronized(output) {
                            val bytes = wire.write(output, frame.raw, compactWire, sessionWire, PacketCompression.decode(frame.raw))
                            output.flush()
                            recordMessageWrite(frame.raw, bytes, frame.messageId)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    onSessionClosed(this@Session)
                }
            }
            readerJob = scope.launch {
                try {
                    val input = DataInputStream(socket.inputStream)
                    while (isActive && socket.isConnected) {
                        val wireBytes = try {
                            wire.read(input, sessionWire)
                        } catch (e: IOException) {
                            throw e // Genuine socket closure/stream drop
                        } catch (e: Exception) {
                            Log.w(TAG, "Bluetooth wire sequence/format error: ${e.message}; resetting session wire and requesting hello")
                            wire.reset()
                            sendHello()
                            continue
                        }
                        try {
                            handleFrame(this@Session, MessageCodec.decodeFrame(wireBytes))
                        } catch (error: Exception) {
                            Log.w(TAG, "Bluetooth frame decode/handling warning: ${error.message ?: error.javaClass.simpleName}")
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    onSessionClosed(this@Session)
                }
            }
        }

        fun enqueue(raw: String, emergency: Boolean, messageId: String? = null) {
            queue.offer(OutboundFrame(raw, emergency, sequence.incrementAndGet(), messageId))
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
                BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED -> {
                    intent.bluetoothDevice()?.let { device ->
                        val extraName = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                        @Suppress("DEPRECATION")
                        val extraUuids = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableArrayListExtra(BluetoothDevice.EXTRA_UUID, ParcelUuid::class.java)
                        } else {
                            intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)?.filterIsInstance<ParcelUuid>()
                        }
                        addPeer(device, extraName, extraUuids)
                    }
                }
                BluetoothDevice.ACTION_UUID -> {
                    intent.bluetoothDevice()?.let { device ->
                        @Suppress("DEPRECATION")
                        val extraUuids = if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableArrayListExtra(BluetoothDevice.EXTRA_UUID, ParcelUuid::class.java)
                        } else {
                            intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)?.filterIsInstance<ParcelUuid>()
                        }
                        addPeer(device, uuids = extraUuids)
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> if (_state.value.status == DirectLinkStatus.DISCOVERING) {
                    _state.value = _state.value.copy(
                        detail = if (_peers.value.isEmpty()) "No compatible iTantra phones found · make Phone B visible, then scan again"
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
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothDevice.ACTION_UUID)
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
        if (!currentAdapter.isEnabled) {
            onBluetoothEnableRequired?.invoke()
            return fail("Turn on Bluetooth, then scan again")
        }
        start()
        discovered.clear()
        currentAdapter.bondedDevices.orEmpty().forEach { addPeer(it) }
        currentAdapter.cancelDiscovery()
        _state.value = DirectLinkState(DirectLinkStatus.DISCOVERING, detail = "Scanning for visible and paired iTantra phones…")
        if (!currentAdapter.startDiscovery()) fail("Bluetooth scan could not start")
    }

    @SuppressLint("MissingPermission")
    fun host() {
        val currentAdapter = adapter ?: return unsupported()
        if (!hasPermission()) return fail("Nearby Bluetooth permission missing")
        if (!currentAdapter.isEnabled) {
            onBluetoothEnableRequired?.invoke()
            return fail("Turn on Bluetooth before waiting for a connection")
        }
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
            while (isActive) {
                try {
                    val server = currentAdapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                    serverSocket = server
                    val accepted = server.accept() ?: break
                    server.close()
                    serverSocket = null
                    attach(accepted, isHost = true)
                    break
                } catch (error: Exception) {
                    if (!isActive) break
                    Log.w(TAG, "Bluetooth receive retry: ${error.message ?: error.javaClass.simpleName}")
                    kotlinx.coroutines.delay(1200L)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(peer: DirectPeer) {
        val currentAdapter = adapter ?: return unsupported()
        if (!hasPermission()) return fail("Nearby Bluetooth permission missing")
        if (!currentAdapter.isEnabled) {
            onBluetoothEnableRequired?.invoke()
            return fail("Turn on Bluetooth before connecting")
        }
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
            var connectedSocket: BluetoothSocket? = null
            var lastError: Exception? = null
            for (attempt in 1..4) {
                if (!isActive) return@launch
                runCatching { currentAdapter.cancelDiscovery() }
                var candidateSocket: BluetoothSocket? = null
                val result = runCatching {
                    val device = currentAdapter.getRemoteDevice(peer.address)
                    val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                    candidateSocket = socket
                    socket.connect()
                    socket
                }
                if (result.isSuccess) {
                    connectedSocket = result.getOrNull()
                    break
                }
                runCatching { candidateSocket?.close() }
                lastError = result.exceptionOrNull() as? Exception
                Log.w(TAG, "Bluetooth connect attempt $attempt failed: ${lastError?.message}")
                if (attempt < 4) {
                    _state.value = _state.value.copy(
                        detail = "Connecting (attempt ${attempt + 1}/4) · approve pairing on both phones",
                    )
                    kotlinx.coroutines.delay(1500L)
                }
            }
            if (connectedSocket != null) {
                attach(connectedSocket, isHost = false)
            } else {
                fail("Could not connect · make Phone B visible and tap Wait on Phone B first")
            }
        }
    }

    fun send(message: RadioMessage): Boolean {
        val active = session ?: return false
        deduplicator.markIfNew(message.id)
        val targetRecipientId = message.recipientId ?: active.remoteNodeId
        val raw = if (targetRecipientId != null && active.remotePublicKey != null) {
            runCatching {
                MessageCodec.encodeSealed(
                    message.copy(recipientId = targetRecipientId),
                    nodeId,
                    nodeName,
                    active.remotePublicKey!!,
                    crypto,
                    maxHops = 1,
                    binarySpeech = active.binarySpeech,
                    stcts = active.stcts
                )
            }.getOrElse {
                Log.w(TAG, "Failed to encode sealed message, falling back to unsealed: ${it.message}")
                MessageCodec.encode(message, nodeId, nodeName, maxHops = 1)
            }
        } else {
            MessageCodec.encode(message, nodeId, nodeName, maxHops = 1)
        }
        active.enqueue(raw, message.priority == MessagePriority.EMERGENCY, message.id)
        return true
    }

    fun sendImageChunk(chunk: ImageChunkPacket): Boolean {
        val active = session ?: return false
        active.enqueue(RescueImageCodec.encodeChunkToWire(chunk), false)
        return true
    }

    fun sendImageAck(ack: ImageAckPacket): Boolean {
        val active = session ?: return false
        active.enqueue(RescueImageCodec.encodeAckToWire(ack), false)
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

    fun sendLocateControl(
        action: String,
        sessionId: String,
        rssi: Int? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val active = session ?: return false
        val raw = MessageCodec.encodeLocateControl(action, sessionId, nodeId, rssi, timestampMs)
        active.enqueue(raw, emergency = true)
        return true
    }

    private var gattClient: android.bluetooth.BluetoothGatt? = null

    @SuppressLint("MissingPermission")
    fun startRssiSampling(onRssi: (Int) -> Unit) {
        val device = session?.socket?.remoteDevice ?: return
        if (gattClient == null) {
            val callback = object : android.bluetooth.BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: android.bluetooth.BluetoothGatt?, status: Int, newState: Int) {
                    if (newState == android.bluetooth.BluetoothProfile.STATE_CONNECTED) {
                        gatt?.readRemoteRssi()
                    }
                }
                override fun onReadRemoteRssi(gatt: android.bluetooth.BluetoothGatt?, rssi: Int, status: Int) {
                    if (status == android.bluetooth.BluetoothGatt.GATT_SUCCESS) {
                        onRssi(rssi)
                    }
                }
            }
            gattClient = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_AUTO)
                } else {
                    device.connectGatt(context, false, callback)
                }
            }.getOrNull()
        }
        runCatching { gattClient?.readRemoteRssi() }
    }

    @SuppressLint("MissingPermission")
    fun requestRssiSample() {
        runCatching { gattClient?.readRemoteRssi() }
    }

    @SuppressLint("MissingPermission")
    fun stopRssiSampling() {
        runCatching {
            gattClient?.disconnect()
            gattClient?.close()
        }
        gattClient = null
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
        val existing = session
        if (existing != null && runCatching { existing.socket.isConnected }.getOrDefault(false) && _state.value.status == DirectLinkStatus.CONNECTED) {
            if (socket != existing.socket) {
                runCatching { socket.close() }
            }
            return
        }
        existing?.close()
        val newSession = Session(socket)
        session = newSession
        adapter?.let { runCatching { it.cancelDiscovery() } }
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
                source.compactWire = frame.compactWire
                source.sessionWire = frame.sessionWire
                source.binarySpeech = frame.binarySpeech
                source.stcts = frame.stcts
                source.remoteNodeId = frame.nodeId
                source.remoteName = frame.name
                source.remoteLanguage = frame.languageCode
                source.remotePublicKey = frame.publicKey
                adapter?.let { runCatching { it.cancelDiscovery() } }
                _contacts.value = listOf(
                    DirectContact(
                        frame.nodeId,
                        frame.name,
                        frame.languageCode,
                        true,
                        frame.publicKey,
                        frame.binarySpeech,
                        frame.stcts
                    )
                )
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
            is WireFrame.SpeechCompletion -> Unit
            is WireFrame.ImageChunk -> {
                _incomingImageChunks.tryEmit(frame.packet)
                source.enqueue(RescueImageCodec.encodeAckToWire(ImageAckPacket(frame.packet.transferId, frame.packet.chunkIndex, nodeId, frame.packet.senderId)), false)
            }
            is WireFrame.ImageAck -> _imageAcks.tryEmit(frame.packet)
            is WireFrame.LocateControl -> _locateEvents.emit(frame)
            is WireFrame.Disconnect -> {
                Log.i(TAG, "Remote requested disconnect: ${frame.reason}")
                source.close()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun isCompatibleITantraDevice(
        device: BluetoothDevice,
        extraName: String?,
        extraUuids: List<ParcelUuid>?,
    ): Boolean {
        val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        if (majorClass != null) {
            when (majorClass) {
                BluetoothClass.Device.Major.AUDIO_VIDEO,
                BluetoothClass.Device.Major.WEARABLE,
                BluetoothClass.Device.Major.PERIPHERAL,
                BluetoothClass.Device.Major.IMAGING -> return false
            }
        }

        val name = extraName ?: runCatching { device.name }.getOrNull()
        if (name != null && name.contains("iTantra", ignoreCase = true)) {
            return true
        }

        val targetUuid = ParcelUuid(SERVICE_UUID)
        if (extraUuids?.any { it == targetUuid } == true) return true
        val deviceUuids = runCatching { device.uuids }.getOrNull()
        if (deviceUuids?.any { it == targetUuid } == true) return true

        val address = runCatching { device.address }.getOrNull()
        if (address != null && _contacts.value.any { it.id == address || it.name.equals(name, ignoreCase = true) }) {
            return true
        }

        return false
    }

    @SuppressLint("MissingPermission")
    private fun addPeer(
        device: BluetoothDevice,
        extraName: String? = null,
        uuids: List<ParcelUuid>? = null,
    ) {
        val address = runCatching { device.address }.getOrNull() ?: return
        if (!isCompatibleITantraDevice(device, extraName, uuids)) {
            val hasUuids = uuids?.isNotEmpty() == true || runCatching { device.uuids?.isNotEmpty() == true }.getOrDefault(false)
            if (!hasUuids) {
                runCatching { device.fetchUuidsWithSdp() }
            }
            return
        }

        val bonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        val name = extraName?.takeIf { it.isNotBlank() } ?: safeDeviceName(device)
        val existing = discovered[address]
        val resolvedName = if (existing != null && existing.name != "Bluetooth phone" && name == "Bluetooth phone") {
            existing.name
        } else name
        discovered[address] = DirectPeer(
            name = resolvedName,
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
        stopRssiSampling()
        _locateEvents.tryEmit(WireFrame.LocateControl(action = "STOP", sessionId = "", originId = "system"))
        _contacts.value = emptyList()
        _state.value = DirectLinkState(detail = "Bluetooth disconnected · reconnect from the Link page")
    }

    @SuppressLint("MissingPermission")
    private fun disconnect(reason: String) {
        stopRssiSampling()
        _locateEvents.tryEmit(WireFrame.LocateControl(action = "STOP", sessionId = "", originId = "system"))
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
