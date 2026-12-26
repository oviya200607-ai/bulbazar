package org.itantra.app.transport

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.wire.SnetraPacketCodec
import java.util.UUID

/**
 * LoRa SX1262 Transport layer via USB-C CDC serial to XIAO ESP32S3.
 * Supports long-range (5-10 km) S-NeTRA micro-packet transmission.
 */
class LoraTransport(private val context: Context) {
    companion object {
        private const val TAG = "ITantraLora"
        const val ACTION_USB_PERMISSION = "org.itantra.app.USB_PERMISSION"
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var driver: UsbCdcDriver? = null

    val nodeId: String = HubWifiTransport.loadPersistentNodeId(context)
    private var nodeName = context.getSharedPreferences("itantra-profile", Context.MODE_PRIVATE)
        .getString("display-name", null)?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra phone" }

    private val _state = MutableStateFlow(
        DirectLinkState(
            status = DirectLinkStatus.IDLE,
            detail = "Connect XIAO ESP32S3 LoRa dongle to USB-C port"
        )
    )
    val state = _state.asStateFlow()

    private val _peers = MutableStateFlow<List<DirectPeer>>(emptyList())
    val peers = _peers.asStateFlow()

    private val _contacts = MutableStateFlow<List<DirectContact>>(emptyList())
    val contacts = _contacts.asStateFlow()

    private var preferredLanguage: String = "en"

    fun updatePreferredLanguage(languageCode: String) {
        preferredLanguage = languageCode
    }

    fun updateNodeName(name: String) {
        nodeName = name
    }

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

    private val _rssi = MutableStateFlow<Float?>(null)
    val rssi = _rssi.asStateFlow()

    private val _snr = MutableStateFlow<Float?>(null)
    val snr = _snr.asStateFlow()

    private val _messageTxBytes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val messageTxBytes = _messageTxBytes.asStateFlow()

    private var lastProbeSentMs: Long = 0

    private val usbPermissionReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action == ACTION_USB_PERMISSION) {
                val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Log.i(TAG, "Dynamic USB permission result for ${dev?.deviceName}: granted=$granted")
                if (granted && dev != null) {
                    attachDevice(dev)
                }
            }
        }
    }

    init {
        val filter = android.content.IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(usbPermissionReceiver, filter)
        }
        // Check if a compatible device is already attached at launch
        checkForAttachedDevice()
    }

    fun checkForAttachedDevice() {
        val deviceList = usbManager.deviceList
        for (device in deviceList.values) {
            if (UsbCdcDriver.isCompatible(device)) {
                attachDevice(device)
                break
            }
        }
    }

    fun attachDevice(device: UsbDevice) {
        if (!UsbCdcDriver.isCompatible(device)) return

        if (!usbManager.hasPermission(device)) {
            Log.i(TAG, "Requesting USB permission for ${device.productName ?: "ESP32-S3"}")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            // Android 14+ (API 34) requires explicit Component for PendingIntent with FLAG_MUTABLE
            val permissionIntent = Intent(context, UsbDongleReceiver::class.java).apply {
                action = ACTION_USB_PERMISSION
                setPackage(context.packageName)
            }
            try {
                val intent = PendingIntent.getBroadcast(
                    context, 0, permissionIntent, flags
                )
                usbManager.requestPermission(device, intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to request USB permission", e)
            }
            _state.update {
                it.copy(
                    status = DirectLinkStatus.CONNECTING,
                    detail = "Awaiting USB permission for ${device.productName ?: "SX1262 dongle"}"
                )
            }
            return
        }

        // Open driver
        driver?.close()
        val cdc = UsbCdcDriver(
            usbManager = usbManager,
            device = device,
            onLineReceived = ::handleIncomingLine,
            onDisconnect = ::handleDongleDisconnected
        )

        if (cdc.open()) {
            driver = cdc
            _state.update {
                it.copy(
                    status = DirectLinkStatus.CONNECTED,
                    detail = "LoRa SX1262 Active · IN865 (865.2 MHz) · 22 dBm",
                    activePeerAddress = "USB-CDC (${device.deviceName})"
                )
            }
            // Add a virtual broadcast peer for LoRa
            val loraBroadcastPeer = DirectPeer(
                name = "LoRa Broadcast (All Stations)",
                address = "IN865:865.2MHz",
                state = DirectPeerState.CONNECTED,
                isGroupOwner = false
            )
            _peers.value = listOf(loraBroadcastPeer)
            Log.i(TAG, "LoRa transport ready on ${device.deviceName}")
            sendHello()
        } else {
            _state.update {
                it.copy(
                    status = DirectLinkStatus.IDLE,
                    detail = "Failed to open USB CDC port"
                )
            }
        }
    }

    fun detachDevice() {
        driver?.close()
        driver = null
        handleDongleDisconnected()
    }

    private fun handleDongleDisconnected() {
        _state.update {
            it.copy(
                status = DirectLinkStatus.IDLE,
                detail = "LoRa dongle disconnected",
                activePeerAddress = null
            )
        }
        _peers.value = emptyList()
        _contacts.value = emptyList()
        _rssi.value = null
        _snr.value = null
    }

    fun send(message: RadioMessage): Boolean {
        val drv = driver
        if (drv == null || !drv.isConnected) {
            Log.w(TAG, "Cannot send LoRa message: dongle not connected")
            return false
        }

        // Optimize message for SX1262 255-byte FIFO limit:
        // 1. Use short ID (12 chars max) to save up to 24 binary bytes (32 Base64 chars)
        val shortId = if (message.id.length > 12) message.id.take(12) else message.id

        // 2. Keep vital semantic entities (phone signaling, life safety, and GPS telemetry)
        val isLocationOrEmergency = message.priority == MessagePriority.EMERGENCY ||
            message.text.trimStart().startsWith("📍") ||
            message.semantic?.entities?.get("isLocation") == "true" ||
            message.semantic?.entities?.containsKey("latitude") == true
        val vitalKeys = buildSet {
            addAll(listOf("phoneSession", "phoneAction", "phoneDuplex", "people", "location", "severity"))
            if (isLocationOrEmergency) {
                addAll(listOf("latitude", "longitude", "accuracy", "locationAt", "battery", "isLastKnown", "locationUnavailable"))
            }
        }
        var currentSemantic = message.semantic?.let { sem ->
            sem.copy(
                entities = sem.entities.filterKeys { it in vitalKeys }
            )
        }

        // 3. Omit long recipient names
        var textToSend = message.text
        var loraMessage = message.copy(
            id = shortId,
            recipientName = "",
            semantic = currentSemantic,
            text = textToSend
        )

        var wireString = SnetraPacketCodec.encodeMessageToString(
            message = loraMessage,
            originId = nodeId.take(8),
            originName = nodeName.take(8),
            hopCount = 0,
            maxHops = 4
        )

        // 4. If still > 250 bytes, drop non-essential semantic entities (preserve SOS telemetry, location pin, and phone signaling)
        if (wireString.length > 250 && currentSemantic?.entities?.containsKey("phoneAction") != true) {
            val preservedKeys = if (isLocationOrEmergency) {
                setOf("latitude", "longitude", "accuracy", "locationAt", "battery", "isLastKnown", "locationUnavailable")
            } else emptySet()
            currentSemantic = currentSemantic?.copy(
                entities = currentSemantic.entities.filterKeys { it in preservedKeys }
            )
            loraMessage = loraMessage.copy(semantic = currentSemantic)
            wireString = SnetraPacketCodec.encodeMessageToString(
                message = loraMessage,
                originId = nodeId.take(8),
                originName = nodeName.take(8),
                hopCount = 0,
                maxHops = 4
            )
        }

        // 5. If still > 250 bytes, truncate text to strictly guarantee SX1262 FIFO compliance
        while (wireString.length > 250 && textToSend.length > 6) {
            textToSend = textToSend.dropLast(4)
            loraMessage = loraMessage.copy(text = textToSend)
            wireString = SnetraPacketCodec.encodeMessageToString(
                message = loraMessage,
                originId = nodeId.take(8),
                originName = nodeName.take(8),
                hopCount = 0,
                maxHops = 4
            )
        }

        val success = drv.writeLine(wireString)
        if (success) {
            val bytes = wireString.toByteArray(Charsets.UTF_8).size
            val counts = _messageTxBytes.value.toMutableMap()
            counts[message.id] = (counts[message.id] ?: 0L) + bytes
            _messageTxBytes.value = counts
            Log.i(TAG, "LoRa packet sent: ${shortId.take(8)} ($bytes bytes, len=${wireString.length})")
        }
        return success
    }

    fun sendImageChunk(chunk: ImageChunkPacket): Boolean {
        val drv = driver
        if (drv == null || !drv.isConnected) {
            Log.w(TAG, "Cannot send LoRa image chunk: dongle not connected")
            return false
        }
        val wireString = SnetraPacketCodec.encodeImageChunkToString(chunk)
        val success = drv.writeLine(wireString)
        if (success) {
            val bytes = wireString.toByteArray(Charsets.UTF_8).size
            val counts = _messageTxBytes.value.toMutableMap()
            counts[chunk.transferId] = (counts[chunk.transferId] ?: 0L) + bytes
            _messageTxBytes.value = counts
            Log.d(TAG, "LoRa image chunk sent: ${chunk.chunkIndex + 1}/${chunk.totalChunks} ($bytes bytes)")
        }
        return success
    }

    fun sendImageAck(ack: ImageAckPacket): Boolean {
        val drv = driver ?: return false
        val ackStr = SnetraPacketCodec.encodeImageAckToString(
            transferId = ack.transferId,
            chunkIndex = ack.chunkIndex,
            senderId = ack.senderId,
            recipientId = ack.recipientId
        )
        return drv.writeLine(ackStr)
    }

    fun sendReadReceipts(ids: Collection<String>) {
        val drv = driver ?: return
        ids.forEach { id ->
            val receiptStr = SnetraPacketCodec.encodeReadReceiptToString(id)
            drv.writeLine(receiptStr)
        }
    }

    fun sendHello() {
        val drv = driver ?: return
        val hello = SnetraPacketCodec.encodeHelloToString(
            nodeId = nodeId.take(8),
            name = nodeName.take(8),
            languageCode = preferredLanguage
        )
        drv.writeLine(hello)
        Log.i(TAG, "Sent LoRa Hello frame: $nodeId ($nodeName, $preferredLanguage)")
    }

    fun testLink(): Boolean {
        var drv = driver
        if (drv == null || !drv.isConnected) {
            checkForAttachedDevice()
            drv = driver
            if (drv == null || !drv.isConnected) {
                Log.w(TAG, "testLink failed: no connected USB CDC driver")
                return false
            }
        }
        lastProbeSentMs = System.currentTimeMillis()
        val success = drv.writeLine("PING")
        sendHello()
        Log.i(TAG, "Sent PING and HELLO over USB CDC, writeLine result=$success")
        return success
    }

    fun disconnect() {
        detachDevice()
    }

    private fun handleIncomingLine(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return

        // 1. Telemetry lines (+TELEM:RSSI=-72.0,SNR=9.2,LEN=48)
        if (trimmed.startsWith("+TELEM:")) {
            parseTelemetry(trimmed.substring(7))
            return
        }

        // 2. Status lines (+STATUS:READY,BAND=IN865,FREQ=865.2,PWR=22dBm)
        if (trimmed.startsWith("+STATUS:")) {
            Log.d(TAG, "Dongle status: $trimmed")
            return
        }

        // 3. Ping / Pong test
        if (trimmed == "PONG") {
            val rtt = System.currentTimeMillis() - lastProbeSentMs
            scope.launch { _probeResults.emit(rtt) }
            return
        }

        // 4. S-NeTRA Binary Packets (~sn1:... or +RX:~sn1:...)
        val packetStr = if (trimmed.startsWith("+RX:")) trimmed.substring(4).trim() else trimmed
        if (SnetraPacketCodec.isSnetraPacket(packetStr)) {
            val frame = SnetraPacketCodec.decodeFrame(packetStr) ?: return
            when (frame) {
                is WireFrame.Hello -> {
                    val alreadyKnown = _contacts.value.any { it.id == frame.nodeId && it.connected }
                    val peerContact = DirectContact(
                        id = frame.nodeId,
                        name = frame.name,
                        languageCode = frame.languageCode,
                        connected = true
                    )
                    _contacts.value = (_contacts.value.filterNot { it.id == frame.nodeId } + peerContact)
                    Log.i(TAG, "LoRa peer discovered via Hello: ${frame.nodeId} (${frame.name})")
                    if (!alreadyKnown) {
                        scope.launch {
                            delay(300L) // Small backoff to avoid half-duplex collision
                            sendHello()
                        }
                    }
                }
                is WireFrame.Message -> {
                    val peerContact = DirectContact(
                        id = frame.packet.originId,
                        name = frame.packet.originName,
                        languageCode = frame.packet.sourceLanguage,
                        connected = true
                    )
                    _contacts.value = (_contacts.value.filterNot { it.id == frame.packet.originId } + peerContact)
                    scope.launch {
                        _incoming.emit(frame.packet)
                        // Send automatic ACK back over LoRa only for unicast messages (not broadcasts)
                        if (frame.packet.recipientId != null && frame.packet.recipientId != "*") {
                            val ack = SnetraPacketCodec.encodeAckToString(frame.packet.id)
                            driver?.writeLine(ack)
                        }
                    }
                }
                is WireFrame.Acknowledgement -> {
                    scope.launch { _acknowledged.emit(frame.messageId) }
                }
                is WireFrame.ReadReceipt -> {
                    scope.launch { _readReceipts.emit(frame.messageId to frame.readAtMs) }
                }
                is WireFrame.Probe -> {
                    val reply = SnetraPacketCodec.encodeProbeReplyToString(frame.id, frame.sentAtMs)
                    driver?.writeLine(reply)
                }
                is WireFrame.ProbeReply -> {
                    val rtt = System.currentTimeMillis() - frame.sentAtMs
                    scope.launch { _probeResults.emit(rtt) }
                }
                is WireFrame.ImageChunk -> {
                    _incomingImageChunks.tryEmit(frame.packet)
                }
                is WireFrame.ImageAck -> {
                    _imageAcks.tryEmit(frame.packet)
                }
                else -> Unit
            }
        }
    }

    private fun parseTelemetry(params: String) {
        try {
            val parts = params.split(",")
            for (part in parts) {
                val kv = part.split("=")
                if (kv.size == 2) {
                    when (kv[0].trim().uppercase()) {
                        "RSSI" -> _rssi.value = kv[1].trim().toFloatOrNull()
                        "SNR" -> _snr.value = kv[1].trim().toFloatOrNull()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse telemetry: $params", e)
        }
    }
}
