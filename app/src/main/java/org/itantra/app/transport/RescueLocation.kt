package org.itantra.app.transport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationListener
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume

data class EnhancedLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float,
    val timestamp: Long,
    val isLastKnown: Boolean = false,
)

/**
 * High-reliability GPS/GNSS location provider for emergency rescue.
 * Operates 100% offline, queries FUSED, NETWORK, and GPS providers concurrently,
 * and maintains a persistent cache so emergency messages and SOS never block.
 */
object RescueLocation {
    private var lastRequest = 0L
    @Volatile
    private var cachedLocation: EnhancedLocation? = null
    private var passiveListenerRegistered = false

    /**
     * Start background passive listener so location is always warm in cache
     * with zero battery impact.
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun init(context: Context) {
        if (passiveListenerRegistered) return
        if (listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).none {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }) return

        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                cachedLocation = EnhancedLocation(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracy = location.accuracy,
                    timestamp = location.time,
                    isLastKnown = false,
                )
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        // Try registering passive listener to receive OS-wide location updates
        runCatching {
            if (manager.allProviders.contains(LocationManager.PASSIVE_PROVIDER)) {
                manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 10_000L, 5f, listener, Looper.getMainLooper())
                passiveListenerRegistered = true
            }
        }
        // Also prime cachedLocation from last known snapshot immediately
        snapshot(context)?.let { loc ->
            if (cachedLocation == null) {
                cachedLocation = EnhancedLocation(
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracy = loc.accuracy,
                    timestamp = loc.time,
                    isLastKnown = true,
                )
            }
        }
    }

    fun isLocationEnabled(context: Context): Boolean {
        val manager = context.getSystemService(LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.isLocationEnabled
        } else {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    @Synchronized
    fun refresh(context: Context, ready: () -> Unit) {
        if (System.currentTimeMillis() - lastRequest < 10_000L || ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        lastRequest = System.currentTimeMillis()
        val handler = android.os.Handler(Looper.getMainLooper())
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                manager.removeUpdates(this)
                cachedLocation = EnhancedLocation(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracy = location.accuracy,
                    timestamp = location.time,
                    isLastKnown = false,
                )
                ready()
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        val targetProvider = when {
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> null
        }
        if (targetProvider != null) {
            runCatching { manager.requestLocationUpdates(targetProvider, 0L, 0f, listener, Looper.getMainLooper()) }
            handler.postDelayed({ manager.removeUpdates(listener) }, 15_000L)
        }
    }

    /**
     * Snapshot querying ALL providers without arbitrary expiration.
     * In an emergency, any known coordinate is infinitely better than "Location unavailable".
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun snapshot(context: Context): Location? {
        if (listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).none {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null

        val candidateProviders = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
            addAll(manager.allProviders)
        }.distinct()

        val validLocations = candidateProviders.mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.filter { it.latitude != 0.0 || it.longitude != 0.0 }

        if (validLocations.isEmpty()) return null

        // Return the most recent location across all providers
        return validLocations.maxByOrNull { it.time }
    }

    /**
     * Attempts to acquire a fresh GNSS/Network fix quickly within timeoutMs.
     * Concurrently polls FUSED, NETWORK, and GPS providers so indoor/cloudy/urban
     * conditions resolve within milliseconds instead of timing out.
     * If timeout expires, falls back to cachedLocation or snapshot.
     */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun acquireBestLocation(context: Context, timeoutMs: Long = 2500L): EnhancedLocation? {
        init(context)

        if (listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).none {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }) return null

        val manager = context.getSystemService(LocationManager::class.java) ?: return null

        // Check if cached location is fresh (< 20 seconds old)
        cachedLocation?.let { cached ->
            if (System.currentTimeMillis() - cached.timestamp < 20_000L) {
                return cached
            }
        }

        // Try getting fresh fix within timeout
        val freshFix: Location? = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val completed = java.util.concurrent.atomic.AtomicBoolean(false)
                val cancellationSignal = android.os.CancellationSignal()
                val listeners = mutableListOf<LocationListener>()

                fun finishWith(location: Location?) {
                    if (completed.compareAndSet(false, true)) {
                        cancellationSignal.cancel()
                        for (l in listeners) {
                            runCatching { manager.removeUpdates(l) }
                        }
                        if (continuation.isActive) continuation.resume(location)
                    }
                }

                val activeProviders = buildList {
                    if (Build.VERSION.SDK_INT >= 31 && runCatching { manager.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)) {
                        add(LocationManager.FUSED_PROVIDER)
                    }
                    if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        add(LocationManager.NETWORK_PROVIDER)
                    }
                    if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        add(LocationManager.GPS_PROVIDER)
                    }
                }.distinct()

                if (activeProviders.isEmpty()) {
                    finishWith(null)
                    return@suspendCancellableCoroutine
                }

                // If on Android 30+, getCurrentLocation is the fastest one-shot API
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    for (provider in activeProviders) {
                        runCatching {
                            manager.getCurrentLocation(
                                provider,
                                cancellationSignal,
                                ContextCompat.getMainExecutor(context)
                            ) { loc ->
                                if (loc != null) finishWith(loc)
                            }
                        }
                    }
                }

                // Also attach standard LocationListener fallback for maximum compatibility
                for (provider in activeProviders) {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            finishWith(location)
                        }
                        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                        override fun onProviderEnabled(p: String) {}
                        override fun onProviderDisabled(p: String) {}
                    }
                    listeners.add(listener)
                    runCatching {
                        manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    }
                }

                continuation.invokeOnCancellation {
                    cancellationSignal.cancel()
                    for (l in listeners) {
                        runCatching { manager.removeUpdates(l) }
                    }
                }
            }
        }

        if (freshFix != null) {
            val enhanced = EnhancedLocation(
                latitude = freshFix.latitude,
                longitude = freshFix.longitude,
                accuracy = freshFix.accuracy,
                timestamp = freshFix.time,
                isLastKnown = false,
            )
            cachedLocation = enhanced
            return enhanced
        }

        // Fallback to cached location or snapshot
        cachedLocation?.let { return it.copy(isLastKnown = true) }

        val lastKnown = snapshot(context)
        if (lastKnown != null) {
            val enhanced = EnhancedLocation(
                latitude = lastKnown.latitude,
                longitude = lastKnown.longitude,
                accuracy = lastKnown.accuracy,
                timestamp = lastKnown.time,
                isLastKnown = true,
            )
            cachedLocation = enhanced
            return enhanced
        }

        return null
    }

    /** Straight-line distance calculation using WGS84 geodesic distance (offline Haversine equivalent). */
    fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    /** Format distance string: e.g. "245 m" or "1.82 km". */
    fun formatDistance(meters: Float): String {
        return if (meters < 1000f) {
            "${meters.toInt().coerceAtLeast(0)} m"
        } else {
            String.format(Locale.US, "%.2f km", meters / 1000f)
        }
    }

    fun hello(raw: String, context: Context): String = JSONObject(raw).apply {
        snapshot(context)?.let { location -> put("location", JSONObject().apply {
            put("latitude", location.latitude); put("longitude", location.longitude)
            put("accuracy", location.accuracy); put("timestamp", location.time)
        }) }
    }.toString()
}
