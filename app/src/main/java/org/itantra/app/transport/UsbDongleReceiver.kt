package org.itantra.app.transport

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import org.itantra.app.MainActivity

/**
 * BroadcastReceiver for USB dongle attachment, detachment, and permission events.
 * Posts high-priority notification when the XIAO ESP32S3 LoRa dongle is plugged in.
 */
class UsbDongleReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "ITantraUsbReceiver"
        private const val CHANNEL_ID = "itantra-dongle"
        private const val NOTIFICATION_ID = 26174

        var onDongleAttachedListener: ((UsbDevice) -> Unit)? = null
        var onDongleDetachedListener: ((UsbDevice) -> Unit)? = null

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "iTantra LoRa Dongle",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifications for iTantra SX1262 LoRa hardware connection"
                    enableVibration(true)
                }
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(channel)
            }
        }

        fun showConnectedNotification(context: Context, deviceName: String = "XIAO ESP32S3 (SX1262)") {
            createNotificationChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context, 0, intent,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth) // standard radio icon
                .setContentTitle("📡 iTantra LoRa Dongle Connected")
                .setContentText("Wio SX1262 Active · IN865 (865.2 MHz) · Ready for long-range radio")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("Wio SX1262 Active on IN865 band (865.20 MHz). Long-range (5–10 km) tactical off-grid communication is now enabled.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(false)
                .setOngoing(true)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, notification)
        }

        fun dismissNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        Log.i(TAG, "Received USB broadcast action: $action")

        when (action) {
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }

                if (device != null && UsbCdcDriver.isCompatible(device)) {
                    Log.i(TAG, "Compatible LoRa dongle attached: ${device.deviceName} (VID: ${device.vendorId})")
                    showConnectedNotification(context, device.productName ?: "XIAO ESP32S3")
                    onDongleAttachedListener?.invoke(device)
                }
            }

            UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }

                if (device != null) {
                    Log.i(TAG, "USB device detached: ${device.deviceName}")
                    dismissNotification(context)
                    onDongleDetachedListener?.invoke(device)
                }
            }

            LoraTransport.ACTION_USB_PERMISSION -> {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Log.i(TAG, "USB permission result for ${device?.deviceName}: granted=$granted")
                if (granted && device != null) {
                    showConnectedNotification(context, device.productName ?: "XIAO ESP32S3")
                    onDongleAttachedListener?.invoke(device)
                }
            }
        }
    }
}
