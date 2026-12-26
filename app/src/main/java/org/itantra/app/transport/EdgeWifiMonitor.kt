package org.itantra.app.transport

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Event-driven monitor for the "iTantra Edge" Wi-Fi network using ConnectivityManager + NetworkCallback.
 * Avoids polling loops, handles `<unknown ssid>` across Android 8-15 (`targetSdk = 35`),
 * and reports raw Wi-Fi attachment distinctly from UNO Q hub session readiness.
 */
class EdgeWifiMonitor(
    context: Context,
    private val targetSsid: String = EdgeHubConfig.DEFAULT_SSID,
) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _snapshot = MutableStateFlow(EdgeWifiSnapshot())
    val snapshot: StateFlow<EdgeWifiSnapshot> = _snapshot.asStateFlow()

    @Volatile private var started = false
    @Volatile private var currentWifiNetwork: Network? = null
    @Volatile private var currentCapabilities: NetworkCapabilities? = null
    @Volatile private var callbackCapabilities: NetworkCapabilities? = null
    @Volatile private var currentLinkProperties: LinkProperties? = null

    private val networkCallback: ConnectivityManager.NetworkCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) = handleNetworkUpdate(network, null, null)
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
                handleNetworkUpdate(network, networkCapabilities, null)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                handleNetworkUpdate(network, null, linkProperties)
            override fun onLost(network: Network) = handleNetworkLost(network)
        }
    } else {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = handleNetworkUpdate(network, null, null)
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
                handleNetworkUpdate(network, networkCapabilities, null)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                handleNetworkUpdate(network, null, linkProperties)
            override fun onLost(network: Network) = handleNetworkLost(network)
        }
    }

    private val locationModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshNow()
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching {
            connectivity.registerNetworkCallback(request, networkCallback)
        }.onFailure { error ->
            Log.w(TAG, "Unable to register Wi-Fi NetworkCallback: ${error.message}")
        }
        runCatching {
            val filter = IntentFilter(LocationManager.MODE_CHANGED_ACTION)
            ContextCompat.registerReceiver(appContext, locationModeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        refreshNow()
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        runCatching { appContext.unregisterReceiver(locationModeReceiver) }
        currentWifiNetwork = null
        currentCapabilities = null
        callbackCapabilities = null
        currentLinkProperties = null
        _snapshot.value = EdgeWifiSnapshot()
    }

    /** Event-triggered refresh after runtime permission grants or foreground transitions. */
    @Synchronized
    fun refreshNow() {
        val activeNetwork = connectivity.activeNetwork
        val activeCaps = activeNetwork?.let { runCatching { connectivity.getNetworkCapabilities(it) }.getOrNull() }
        val activeIsWifi = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val trackedNetwork = currentWifiNetwork
        val wifiNetwork = when {
            activeIsWifi -> activeNetwork
            trackedNetwork != null -> trackedNetwork
            else -> findConnectedWifiNetwork()
        }
        if (wifiNetwork == null) {
            publishDisconnected()
            return
        }
        val sameNetwork = wifiNetwork == trackedNetwork
        val syncedCaps = (if (wifiNetwork == activeNetwork) activeCaps else runCatching { connectivity.getNetworkCapabilities(wifiNetwork) }.getOrNull())
            ?: if (sameNetwork) currentCapabilities else null
        if (syncedCaps == null || !syncedCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            publishDisconnected()
            return
        }
        val props = runCatching { connectivity.getLinkProperties(wifiNetwork) }.getOrNull()
            ?: if (sameNetwork) currentLinkProperties else null
        if (!sameNetwork) {
            callbackCapabilities = null
        }
        // Preserve location-unredacted NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) caps when
        // synchronous connectivity.getNetworkCapabilities() returns <unknown ssid> on Android 12+.
        val effectiveCaps = selectBestCapabilities(
            incoming = syncedCaps,
            existingCallbackCaps = if (sameNetwork) callbackCapabilities else null,
        )
        currentWifiNetwork = wifiNetwork
        currentCapabilities = effectiveCaps
        currentLinkProperties = props
        publishConnected(wifiNetwork, effectiveCaps, props)
    }

    @Synchronized
    private fun handleNetworkUpdate(
        network: Network,
        capabilities: NetworkCapabilities?,
        linkProperties: LinkProperties?,
    ) {
        val sameNetwork = network == currentWifiNetwork
        val resolvedCaps = capabilities ?: runCatching { connectivity.getNetworkCapabilities(network) }.getOrNull()
        if (resolvedCaps != null && !resolvedCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
        val resolvedProps = linkProperties ?: runCatching { connectivity.getLinkProperties(network) }.getOrNull()
        if (!sameNetwork) {
            callbackCapabilities = null
        }
        if (capabilities != null && !hasRedactedSsid(capabilities)) {
            callbackCapabilities = capabilities
        }
        currentWifiNetwork = network
        val effectiveCaps = selectBestCapabilities(
            incoming = resolvedCaps,
            existingCallbackCaps = callbackCapabilities,
        )
        if (effectiveCaps != null) currentCapabilities = effectiveCaps
        if (resolvedProps != null) currentLinkProperties = resolvedProps
        publishConnected(network, currentCapabilities ?: effectiveCaps, currentLinkProperties ?: resolvedProps)
    }

    @Synchronized
    private fun handleNetworkLost(network: Network) {
        if (currentWifiNetwork != null && currentWifiNetwork != network) return
        callbackCapabilities = null
        val replacement = findConnectedWifiNetwork(excluding = network)
        if (replacement != null) {
            currentWifiNetwork = replacement
            currentCapabilities = runCatching { connectivity.getNetworkCapabilities(replacement) }.getOrNull()
            currentLinkProperties = runCatching { connectivity.getLinkProperties(replacement) }.getOrNull()
            publishConnected(replacement, currentCapabilities, currentLinkProperties)
        } else {
            publishDisconnected()
        }
    }

    private fun publishDisconnected() {
        currentWifiNetwork = null
        currentCapabilities = null
        callbackCapabilities = null
        currentLinkProperties = null
        val next = EdgeWifiSnapshot(
            wifiConnected = false,
            ssidState = EdgeSsidState.NOT_CONNECTED,
            permissionMissingForSsid = !hasWifiSsidPermission(appContext),
            detail = "Not connected to $targetSsid Wi-Fi",
        )
        if (_snapshot.value != next) {
            _snapshot.value = next
        }
    }

    private fun publishConnected(
        network: Network,
        capabilities: NetworkCapabilities?,
        linkProperties: LinkProperties?,
    ) {
        val rawSsid = extractRawSsid(capabilities)
        val normalizedSsid = EdgeSsidMatcher.normalizeSsid(rawSsid)
        val bssid = extractBssid(capabilities)
        val ssidState = EdgeSsidMatcher.classify(wifiConnected = true, rawSsid = rawSsid, targetSsid = targetSsid)
        val gatewayIp = extractGatewayIp(linkProperties)
        val localIp = extractLocalIpv4(linkProperties)
        val missingPermission = !hasWifiSsidPermission(appContext)
        val locationDisabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            locationManager?.isLocationEnabled == false
        val detail = when (ssidState) {
            EdgeSsidState.ITANTRA_EDGE ->
                "Connected to $targetSsid Wi-Fi${gatewayIp?.let { " · gateway $it" } ?: ""} (hub verification pending)"
            EdgeSsidState.UNKNOWN_SSID -> when {
                missingPermission -> "Wi-Fi active, but SSID is <unknown ssid> · grant Location permission to verify $targetSsid"
                locationDisabled -> "Wi-Fi active, but SSID is <unknown ssid> · turn on device Location to verify $targetSsid"
                else -> "Wi-Fi active, but Android reported <unknown ssid>"
            }
            EdgeSsidState.OTHER_WIFI ->
                "Connected to Wi-Fi \"${normalizedSsid ?: "unknown"}\" (waiting for $targetSsid)"
            EdgeSsidState.NOT_CONNECTED ->
                "Not connected to $targetSsid Wi-Fi"
        }
        val nextSnapshot = EdgeWifiSnapshot(
            wifiConnected = true,
            rawSsid = rawSsid,
            normalizedSsid = normalizedSsid,
            bssid = bssid,
            ssidState = ssidState,
            gatewayIp = gatewayIp,
            localIp = localIp,
            network = network,
            permissionMissingForSsid = missingPermission || locationDisabled,
            detail = detail,
        )
        if (_snapshot.value != nextSnapshot) {
            Log.i(TAG, "wifi_update ssidState=$ssidState ssid=${normalizedSsid ?: "<none>"} bssid=${bssid ?: "<none>"} gateway=${gatewayIp ?: "<none>"} local=${localIp ?: "<none>"}")
            _snapshot.value = nextSnapshot
        }
    }

    private fun hasRedactedSsid(capabilities: NetworkCapabilities?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val ssid = (capabilities?.transportInfo as? WifiInfo)?.ssid
        return EdgeSsidMatcher.isUnknownSsid(ssid)
    }

    private fun selectBestCapabilities(
        incoming: NetworkCapabilities?,
        existingCallbackCaps: NetworkCapabilities?,
    ): NetworkCapabilities? {
        if (incoming == null) return existingCallbackCaps
        if (!hasRedactedSsid(incoming)) return incoming
        return if (existingCallbackCaps != null && !hasRedactedSsid(existingCallbackCaps)) {
            existingCallbackCaps
        } else {
            incoming
        }
    }

    @Suppress("DEPRECATION")
    private fun extractRawSsid(capabilities: NetworkCapabilities?): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val transportSsid = (capabilities?.transportInfo as? WifiInfo)?.ssid
            if (!transportSsid.isNullOrBlank()) return transportSsid
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hasWifiSsidPermission(appContext)) {
            val legacy = runCatching { wifiManager.connectionInfo?.ssid }.getOrNull()
            if (!legacy.isNullOrBlank()) return legacy
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun extractBssid(capabilities: NetworkCapabilities?): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val transportBssid = EdgeSsidMatcher.normalizeBssid((capabilities?.transportInfo as? WifiInfo)?.bssid)
            if (transportBssid != null) return transportBssid
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hasWifiSsidPermission(appContext)) {
            val legacy = EdgeSsidMatcher.normalizeBssid(runCatching { wifiManager.connectionInfo?.bssid }.getOrNull())
            if (legacy != null) return legacy
        }
        return null
    }

    private fun extractGatewayIp(linkProperties: LinkProperties?): String? {
        if (linkProperties == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dhcp = linkProperties.dhcpServerAddress?.hostAddress
            if (!dhcp.isNullOrBlank() && dhcp != "0.0.0.0") return dhcp
        }
        val routeGateway = linkProperties.routes.firstOrNull { route ->
            route.isDefaultRoute && route.gateway is Inet4Address && route.gateway?.isAnyLocalAddress == false
        }?.gateway?.hostAddress
            ?: linkProperties.routes.firstOrNull { route ->
                route.gateway is Inet4Address && route.gateway?.isAnyLocalAddress == false
            }?.gateway?.hostAddress
        if (!routeGateway.isNullOrBlank()) return routeGateway

        // Fallback if OS omits DHCP gateway route in no-internet AP mode: derive .1 on /24 IPv4 subnet
        val local = linkProperties.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val bytes = (local.address as? Inet4Address)?.address ?: return null
        if (bytes.size == 4 && local.prefixLength in 16..30) {
            val derived = byteArrayOf(bytes[0], bytes[1], bytes[2], 1)
            val candidate = runCatching { InetAddress.getByAddress(derived).hostAddress }.getOrNull()
            if (candidate != null && candidate != local.address.hostAddress) return candidate
        }
        return null
    }

    private fun extractLocalIpv4(linkProperties: LinkProperties?): String? =
        linkProperties?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress

    @Suppress("DEPRECATION")
    private fun findConnectedWifiNetwork(excluding: Network? = null): Network? =
        connectivity.allNetworks.firstOrNull { candidate ->
            candidate != excluding &&
                runCatching {
                    connectivity.getNetworkCapabilities(candidate)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                }.getOrDefault(false)
        }

    companion object {
        private const val TAG = "iTantraEdgeWifi"

        fun hasWifiSsidPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val nearby = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                PackageManager.PERMISSION_GRANTED
            return fine && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || nearby)
        }
    }
}
