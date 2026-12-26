package org.itantra.app.locate

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Low-latency BLE proximity ranger used during active Locate sessions.
 *
 * Advertises a small session-scoped beacon frame and scans for the peer phone's
 * matching session beacon, yielding true hardware phone-to-phone RSSI regardless of
 * whether data flows over Wi-Fi Direct, UNO Q Hub Wi-Fi, or Bluetooth Classic.
 * Gracefully no-ops when Bluetooth is turned off or runtime permissions are absent.
 */
class BleProximityRanger(
    private val context: Context,
    private val onRssiSample: (Float) -> Unit,
) {
    companion object {
        private const val TAG = "ITantraBleRange"
        private const val MANUFACTURER_ID = 0xFFFF
        private const val MAGIC_0: Byte = 'i'.code.toByte()
        private const val MAGIC_1: Byte = 'T'.code.toByte()
        private val SERVICE_UUID = UUID.fromString("0000FD9A-0000-1000-8000-00805F9B34FB")
    }

    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var activeSessionTag: Int? = null
    private var advertisingActive = false
    private var scanningActive = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            advertisingActive = true
            Log.i(TAG, "BLE proximity advertising started for session tag=$activeSessionTag")
        }

        override fun onStartFailure(errorCode: Int) {
            advertisingActive = false
            Log.w(TAG, "BLE proximity advertising failed: errorCode=$errorCode")
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach(::handleResult)
        }

        override fun onScanFailed(errorCode: Int) {
            scanningActive = false
            Log.w(TAG, "BLE proximity scan failed: errorCode=$errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    fun start(sessionId: String) {
        stop()
        val bluetoothManager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Log.d(TAG, "BLE proximity ranger skipped: Bluetooth adapter unavailable or disabled")
            return
        }
        val tag = sessionTag(sessionId)
        activeSessionTag = tag

        if (hasAdvertisePermission()) {
            val leAdvertiser = runCatching { adapter.bluetoothLeAdvertiser }.getOrNull()
            if (leAdvertiser != null) {
                advertiser = leAdvertiser
                val settings = AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(false)
                    .setTimeout(0)
                    .build()
                val payload = ByteBuffer.allocate(6)
                    .put(MAGIC_0)
                    .put(MAGIC_1)
                    .putInt(tag)
                    .array()
                val data = AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .addServiceUuid(ParcelUuid(SERVICE_UUID))
                    .addManufacturerData(MANUFACTURER_ID, payload)
                    .build()
                runCatching { leAdvertiser.startAdvertising(settings, data, advertiseCallback) }
                    .onFailure { Log.w(TAG, "Failed to start BLE advertising: ${it.message}") }
            }
        }

        if (hasScanPermission()) {
            val leScanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
            if (leScanner != null) {
                scanner = leScanner
                val filter = ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(SERVICE_UUID))
                    .build()
                val scanSettings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0L)
                    .build()
                runCatching {
                    leScanner.startScan(listOf(filter), scanSettings, scanCallback)
                    scanningActive = true
                    Log.i(TAG, "BLE proximity scanning started for session tag=$tag")
                }.onFailure {
                    scanningActive = false
                    Log.w(TAG, "Failed to start BLE scan: ${it.message}")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val currentAdvertiser = advertiser
        val currentScanner = scanner
        advertiser = null
        scanner = null
        activeSessionTag = null

        if (currentAdvertiser != null && advertisingActive && hasAdvertisePermission()) {
            runCatching { currentAdvertiser.stopAdvertising(advertiseCallback) }
        }
        advertisingActive = false

        if (currentScanner != null && scanningActive && hasScanPermission()) {
            runCatching { currentScanner.stopScan(scanCallback) }
        }
        scanningActive = false
    }

    private fun handleResult(result: ScanResult) {
        val expectedTag = activeSessionTag ?: return
        val record = result.scanRecord ?: return
        val mfg = record.getManufacturerSpecificData(MANUFACTURER_ID) ?: return
        if (mfg.size < 6 || mfg[0] != MAGIC_0 || mfg[1] != MAGIC_1) return
        val advertisedTag = ByteBuffer.wrap(mfg, 2, 4).int
        if (advertisedTag != expectedTag) return
        val rssi = result.rssi
        if (rssi in -110..-10) {
            onRssiSample(rssi.toFloat())
        }
    }

    private fun sessionTag(sessionId: String): Int = sessionId.hashCode()

    private fun hasAdvertisePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                (
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    )
        }
    }
}
