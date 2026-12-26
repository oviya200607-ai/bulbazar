package org.itantra.app.transport

import android.net.Network
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.json.JSONObject

data class UnoPortalStatus(
    val system: String,
    val mode: String,
    val portalOnline: Boolean,
    val sosEnabled: Boolean,
    val gatewayIp: String,
    val remoteDispatchEnabled: Boolean,
)

data class UnoSosSubmissionResult(
    val ok: Boolean,
    val httpStatus: Int,
    val incidentId: String? = null,
    val error: String? = null,
)

interface UnoPortalProbe {
    fun probeStatus(host: String, port: Int, network: Network?): UnoPortalStatus?
    fun submitSos(
        host: String,
        port: Int,
        network: Network?,
        requestId: UUID,
        category: String,
        name: String,
        location: String,
        description: String,
    ): UnoSosSubmissionResult
}

/**
 * Adapter for the verified UNO Q `sos_server.py` HTTP SOS portal running at `10.42.0.1:80`:
 * - `GET /api/status`
 * - `POST /api/sos` (`application/x-www-form-urlencoded`, fields: `request_id`, `category`,
 *   `name`, `location`, `description`)
 *
 * Note: `sos_server.py` currently saves incidents to SQLite on the UNO Q only (`LOCAL_ONLY`,
 * `remote_dispatch_enabled: false`) and does NOT relay chat between Victim and Rescuer apps.
 */
object DefaultUnoPortalClient : UnoPortalProbe {
    private val INCIDENT_ID_REGEX = Regex("SOS-[0-9A-F]{16,}")
    private const val TIMEOUT_MS = 2_000

    override fun probeStatus(host: String, port: Int, network: Network?): UnoPortalStatus? = runCatching {
        val cleanHost = host.trim().ifBlank { return null }
        val url = URL("http://$cleanHost:$port/api/status")
        val conn = ((network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Host", if (port == 80) cleanHost else "$cleanHost:$port")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            UnoPortalStatus(
                system = json.optString("system", "iTantra EDGE"),
                mode = json.optString("mode", "offline"),
                portalOnline = json.optString("portal").equals("online", ignoreCase = true),
                sosEnabled = json.optBoolean("sos_enabled", false),
                gatewayIp = json.optString("gateway_ip", cleanHost),
                remoteDispatchEnabled = json.optBoolean("remote_dispatch_enabled", false),
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    override fun submitSos(
        host: String,
        port: Int,
        network: Network?,
        requestId: UUID,
        category: String,
        name: String,
        location: String,
        description: String,
    ): UnoSosSubmissionResult = runCatching {
        val cleanHost = host.trim().ifBlank {
            return UnoSosSubmissionResult(false, 0, error = "No UNO Q portal host available")
        }
        val url = URL("http://$cleanHost:$port/api/sos")
        val body = listOf(
            "request_id" to requestId.toString(),
            "category" to category,
            "name" to name.take(80),
            "location" to location.take(250),
            "description" to description.take(1000),
        ).joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val conn = ((network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Host", if (port == 80) cleanHost else "$cleanHost:$port")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
                writer.flush()
            }
            val status = conn.responseCode
            val stream = if (status in 200..399) conn.inputStream else conn.errorStream
            val html = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val incidentId = INCIDENT_ID_REGEX.find(html)?.value
            if (status in 200..299 && incidentId != null) {
                UnoSosSubmissionResult(ok = true, httpStatus = status, incidentId = incidentId)
            } else {
                UnoSosSubmissionResult(ok = false, httpStatus = status, error = "Portal HTTP $status")
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { error ->
        UnoSosSubmissionResult(ok = false, httpStatus = 0, error = error.message ?: error.javaClass.simpleName)
    }

    fun categoryForMessage(message: RadioMessage): String = when (message.semantic?.intent) {
        SemanticIntent.MEDICAL_ASSISTANCE -> "medical"
        SemanticIntent.WATER_REQUIRED, SemanticIntent.FOOD_REQUIRED -> "supplies"
        SemanticIntent.EVACUATE -> "shelter"
        else -> "rescue"
    }

    fun formatLocationForMessage(message: RadioMessage): String {
        val entities = message.semantic?.entities.orEmpty()
        val lat = entities["latitude"]?.takeIf { it.isNotBlank() }
        val lon = entities["longitude"]?.takeIf { it.isNotBlank() }
        val acc = entities["accuracy"]?.takeIf { it.isNotBlank() }
        return if (lat != null && lon != null) {
            if (acc != null) "$lat, $lon (±${acc}m)" else "$lat, $lon"
        } else {
            "GPS unavailable (sent from iTantra Android)"
        }
    }

    fun deterministicRequestUuid(messageId: String): UUID =
        UUID.nameUUIDFromBytes("itantra-uno-sos:$messageId".toByteArray(Charsets.UTF_8))

    /** Port 8082 is primary when active; port 80 portal SOS is an explicit fallback only (never duplicate). */
    fun shouldFallbackToPort80(
        isHubWifiLink: Boolean,
        http8082Active: Boolean,
        wifiConnected: Boolean,
        unoPortalActive: Boolean,
    ): Boolean = !(isHubWifiLink && http8082Active) && wifiConnected && unoPortalActive
}
