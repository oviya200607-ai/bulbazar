package org.itantra.app.transport

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Android USB CDC-ACM driver for ESP32-S3 / XIAO ESP32S3.
 * Uses only android.hardware.usb.* with zero external dependencies.
 */
class UsbCdcDriver(
    private val usbManager: UsbManager,
    val device: UsbDevice,
    private val onLineReceived: (String) -> Unit,
    private val onDisconnect: () -> Unit,
) {
    companion object {
        private const val TAG = "ITantraUsbCdc"
        private const val SET_LINE_CODING = 0x20
        private const val SET_CONTROL_LINE_STATE = 0x22
        private const val USB_REQ_TYPE_INTERFACE = 0x21

        fun isCompatible(device: UsbDevice): Boolean {
            // Check known Vendor IDs
            if (device.vendorId == 0x303A || device.vendorId == 0x2886) return true
            // Check CDC ACM class
            if (device.deviceClass == UsbConstants.USB_CLASS_COMM) return true
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == UsbConstants.USB_CLASS_COMM ||
                    iface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA
                ) return true
            }
            return false
        }
    }

    private var connection: UsbDeviceConnection? = null
    private var controlInterface: UsbInterface? = null
    private var dataInterface: UsbInterface? = null
    private var inEndpoint: UsbEndpoint? = null
    private var outEndpoint: UsbEndpoint? = null
    private var readJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO)

    @Volatile
    var isConnected: Boolean = false
        private set

    fun open(): Boolean {
        try {
            val conn = usbManager.openDevice(device) ?: run {
                Log.e(TAG, "Failed to open USB device connection (permission granted?)")
                return false
            }
            connection = conn

            // 1. Locate CDC Control and Data interfaces
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                when (iface.interfaceClass) {
                    UsbConstants.USB_CLASS_COMM -> controlInterface = iface
                    UsbConstants.USB_CLASS_CDC_DATA -> dataInterface = iface
                }
            }

            // 2. If no dedicated CDC_DATA interface, find interface with bulk IN and OUT
            if (dataInterface == null) {
                for (i in 0 until device.interfaceCount) {
                    val iface = device.getInterface(i)
                    if (iface == controlInterface) continue
                    var hasIn = false
                    var hasOut = false
                    for (e in 0 until iface.endpointCount) {
                        val ep = iface.getEndpoint(e)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true
                            if (ep.direction == UsbConstants.USB_DIR_OUT) hasOut = true
                        }
                    }
                    if (hasIn && hasOut) {
                        dataInterface = iface
                        break
                    }
                }
            }

            val dataIface = dataInterface ?: run {
                Log.e(TAG, "No suitable USB CDC data interface found")
                close()
                return false
            }

            if (controlInterface != null && controlInterface != dataIface) {
                conn.claimInterface(controlInterface, true)
            }
            conn.claimInterface(dataIface, true)

            // Locate Bulk IN and OUT endpoints specifically on dataIface
            for (i in 0 until dataIface.endpointCount) {
                val ep = dataIface.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) {
                        inEndpoint = ep
                    } else {
                        outEndpoint = ep
                    }
                }
            }

            if (inEndpoint == null || outEndpoint == null) {
                Log.e(TAG, "Missing Bulk IN or OUT endpoint on data interface")
                close()
                return false
            }

            // Set DTR & RTS active (Control line state = 0x03)
            val ctrlIfaceId = controlInterface?.id ?: 0
            conn.controlTransfer(USB_REQ_TYPE_INTERFACE, SET_CONTROL_LINE_STATE, 0x03, ctrlIfaceId, null, 0, 500)

            // Set Line Coding: 115200 baud, 1 stop bit, no parity, 8 data bits
            val lineCoding = ByteBuffer.allocate(7).apply {
                order(ByteOrder.LITTLE_ENDIAN)
                putInt(115200) // Baud rate
                put(0.toByte()) // 1 stop bit
                put(0.toByte()) // No parity
                put(8.toByte()) // 8 data bits
            }.array()
            conn.controlTransfer(USB_REQ_TYPE_INTERFACE, SET_LINE_CODING, 0, ctrlIfaceId, lineCoding, lineCoding.size, 500)

            isConnected = true
            startReading()
            Log.i(TAG, "USB CDC-ACM connection established with ${device.productName ?: "ESP32-S3"}")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Error opening USB CDC driver", e)
            close()
            return false
        }
    }

    private fun startReading() {
        val inEp = inEndpoint ?: return
        val conn = connection ?: return

        readJob = scope.launch {
            val buffer = ByteArray(inEp.maxPacketSize.coerceAtLeast(64))
            val lineBuffer = ByteArrayOutputStream()

            while (isActive && isConnected) {
                val bytesRead = conn.bulkTransfer(inEp, buffer, buffer.size, 500)
                if (bytesRead > 0) {
                    for (i in 0 until bytesRead) {
                        val byte = buffer[i]
                        if (byte == '\n'.code.toByte() || byte == '\r'.code.toByte()) {
                            if (lineBuffer.size() > 0) {
                                val line = lineBuffer.toString(Charsets.UTF_8.name()).trim()
                                lineBuffer.reset()
                                if (line.isNotEmpty()) {
                                    onLineReceived(line)
                                }
                            }
                        } else {
                            lineBuffer.write(byte.toInt())
                            // Prevent buffer explosion if no newline received
                            if (lineBuffer.size() > 4096) {
                                val line = lineBuffer.toString(Charsets.UTF_8.name())
                                lineBuffer.reset()
                                onLineReceived(line)
                            }
                        }
                    }
                } else if (bytesRead < 0) {
                    // Timeout or disconnect
                }
            }
        }
    }

    fun writeLine(text: String): Boolean {
        return try {
            val data = (text + "\n").toByteArray(Charsets.UTF_8)
            write(data)
        } catch (e: Exception) {
            Log.e(TAG, "Error in writeLine: $text", e)
            false
        }
    }

    fun write(data: ByteArray): Boolean {
        return try {
            val outEp = outEndpoint ?: return false
            val conn = connection ?: return false
            if (!isConnected) return false

            val result = conn.bulkTransfer(outEp, data, data.size, 1000)
            result >= 0
        } catch (e: Exception) {
            Log.e(TAG, "Error writing data to USB CDC", e)
            false
        }
    }

    fun close() {
        isConnected = false
        readJob?.cancel()
        readJob = null
        try {
            connection?.let { conn ->
                if (controlInterface != null && controlInterface != dataInterface) {
                    conn.releaseInterface(controlInterface)
                }
                dataInterface?.let { conn.releaseInterface(it) }
                conn.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error closing USB connection", e)
        }
        connection = null
        controlInterface = null
        dataInterface = null
        inEndpoint = null
        outEndpoint = null
        onDisconnect()
    }
}
