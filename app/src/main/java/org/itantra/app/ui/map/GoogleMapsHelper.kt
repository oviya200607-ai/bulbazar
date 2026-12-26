package org.itantra.app.ui.map

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

object GoogleMapsHelper {
    private const val TAG = "GoogleMapsHelper"

    /**
     * Opens Google Maps centered on the received latitude and longitude.
     * 1. Attempts to open the official Google Maps Android app.
     * 2. Passes the coordinates directly to Google Maps with an emergency label.
     * 3. Falls back to opening the browser with the Google Maps search URL if the app is not installed.
     */
    fun open(context: Context, latitude: Double, longitude: Double, label: String = "Distress Location") {
        val uriString = String.format(
            java.util.Locale.US,
            "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
            latitude, longitude, latitude, longitude, Uri.encode(label)
        )
        val geoUri = Uri.parse(uriString)

        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val pm = context.packageManager
        val hasGoogleMapsApp = runCatching {
            mapIntent.resolveActivity(pm) != null
        }.getOrDefault(false)

        if (hasGoogleMapsApp) {
            runCatching {
                context.startActivity(mapIntent)
                return
            }.onFailure {
                Log.w(TAG, "Failed to launch Google Maps app, trying browser fallback", it)
            }
        }

        // Browser fallback
        openInBrowser(context, latitude, longitude)
    }

    private fun openInBrowser(context: Context, latitude: Double, longitude: Double) {
        val browserUrl = String.format(
            java.util.Locale.US,
            "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f",
            latitude, longitude
        )
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(browserUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(browserIntent)
        }.onFailure {
            Log.e(TAG, "Failed to open browser maps URL, trying generic geo intent", it)
            val genericGeo = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(String.format(java.util.Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", latitude, longitude, latitude, longitude))
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(genericGeo) }
        }
    }
}
