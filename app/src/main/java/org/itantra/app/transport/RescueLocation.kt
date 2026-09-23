package org.itantra.app.transport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import org.json.JSONObject

/** Permission-gated GPS snapshot; never fabricates a position or delays sending SOS. */
object RescueLocation {
    private var lastRequest = 0L
    @android.annotation.SuppressLint("MissingPermission")
    @Synchronized
    fun refresh(context: Context, ready: () -> Unit) {
        if (System.currentTimeMillis() - lastRequest < 30_000L || ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) return
        lastRequest = System.currentTimeMillis()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val listener = object : android.location.LocationListener {
            override fun onLocationChanged(location: Location) { manager.removeUpdates(this); ready() }
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) { }
        }
        runCatching { manager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, android.os.Looper.getMainLooper()) }
        handler.postDelayed({ manager.removeUpdates(listener) }, 30_000L)
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun snapshot(context: Context): Location? {
        if (listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).none {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        return manager.getProviders(true).mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time in 0..86_400_000L }
            .maxByOrNull { it.time }
    }

    fun hello(raw: String, context: Context): String = JSONObject(raw).apply {
        snapshot(context)?.let { location -> put("location", JSONObject().apply {
            put("latitude", location.latitude); put("longitude", location.longitude)
            put("accuracy", location.accuracy); put("timestamp", location.time)
        }) }
    }.toString()
}
