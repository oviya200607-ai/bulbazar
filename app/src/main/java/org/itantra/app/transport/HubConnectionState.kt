package org.itantra.app.transport

import android.net.Network
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Explicit UNO Q edge hub lifecycle state machine so the app never mistakes Wi-Fi
 * association for a verified and registered S-NeTRA hub session.
 */
enum class HubConnectionPhase {
    DISCONNECTED,
    EDGE_WIFI_DETECTED,
    DISCOVERING_HUB,
    CONNECTING,
    AUTHENTICATING,
    REGISTERING_NODE,
    READY,
    LINK_LOST,
    RECONNECTING,
}

enum class EdgeSsidState {
    NOT_CONNECTED,
    OTHER_WIFI,
    UNKNOWN_SSID,
    ITANTRA_EDGE,
}

enum class HubVerificationStatus {
    NONE,
    PENDING,
    VERIFIED,
    REJECTED,
}

/**
 * Selectable TCP wire framing adapter so the victim app can switch cleanly once the
 * UNO Q teammate confirms the final hub wire protocol without rewriting app code.
 */
enum class HubWireFramingMode(val label: String) {
    SNETRA_SESSION_WIRE("S-NeTRA Framed (SessionWire)"),
    UTF_JSON_RELAY("DataStream writeUTF JSON (RelayService)"),
    NEWLINE_JSON("Newline-Delimited UTF-8 JSON"),
}

data class EdgeWifiSnapshot(
    val wifiConnected: Boolean = false,
    val rawSsid: String? = null,
    val normalizedSsid: String? = null,
    val bssid: String? = null,
    val ssidState: EdgeSsidState = EdgeSsidState.NOT_CONNECTED,
    val gatewayIp: String? = null,
    val localIp: String? = null,
    val network: Network? = null,
    val permissionMissingForSsid: Boolean = false,
    val detail: String = "Not connected to iTantra Edge Wi-Fi",
) {
    val isEdgeWifi: Boolean get() = wifiConnected && ssidState == EdgeSsidState.ITANTRA_EDGE
}

data class HubConnectionSnapshot(
    val phase: HubConnectionPhase = HubConnectionPhase.DISCONNECTED,
    val ssidState: EdgeSsidState = EdgeSsidState.NOT_CONNECTED,
    val wifiConnected: Boolean = false,
    val wifiSsid: String? = null,
    val gatewayIp: String? = null,
    val discoveredHost: String? = null,
    val discoveredPort: Int = EdgeHubConfig.DEFAULT_PORT,
    val discoverySource: String? = null,
    val hubNodeId: String? = null,
    val hubName: String? = null,
    val hubPublicKeyFingerprint: String? = null,
    val verificationStatus: HubVerificationStatus = HubVerificationStatus.NONE,
    val registeredNodeId: String? = null,
    val connectedPeers: Int = 0,
    val unoPortalActive: Boolean = false,
    val unoPortalSummary: String? = null,
    val verifiedRole: String? = null,
    val roleVerified: Boolean = false,
    val transportProtocol: String? = null,
    val lastError: String? = null,
    val detail: String = "Connect Wi-Fi to iTantra-EDGE to auto-join the UNO Q hub",
) {
    val isHubConnected: Boolean
        get() = phase == HubConnectionPhase.READY ||
            phase == HubConnectionPhase.AUTHENTICATING ||
            phase == HubConnectionPhase.REGISTERING_NODE

    val isReady: Boolean get() = phase == HubConnectionPhase.READY

    /** Distinguishes Wi-Fi attachment from a fully authenticated S-NeTRA hub link. */
    val isWifiOnlyNotReady: Boolean get() = wifiConnected && phase != HubConnectionPhase.READY

    /** Victim-facing connection status derived strictly from Wi-Fi + UNO Q HTTP health + registration. */
    val uiConnectionStatus: HubUiConnectionStatus
        get() = when {
            phase == HubConnectionPhase.READY -> HubUiConnectionStatus.CONNECTED
            !wifiConnected || phase == HubConnectionPhase.DISCONNECTED -> HubUiConnectionStatus.DISCONNECTED
            phase == HubConnectionPhase.LINK_LOST -> HubUiConnectionStatus.HUB_UNAVAILABLE
            phase in CONNECTING_PHASES -> HubUiConnectionStatus.CONNECTING
            else -> HubUiConnectionStatus.DISCONNECTED
        }

    companion object {
        private val CONNECTING_PHASES = setOf(
            HubConnectionPhase.EDGE_WIFI_DETECTED,
            HubConnectionPhase.DISCOVERING_HUB,
            HubConnectionPhase.CONNECTING,
            HubConnectionPhase.AUTHENTICATING,
            HubConnectionPhase.REGISTERING_NODE,
            HubConnectionPhase.RECONNECTING,
        )
    }
}

enum class HubUiConnectionStatus(val label: String) {
    CONNECTING("CONNECTING"),
    CONNECTED("CONNECTED"),
    DISCONNECTED("DISCONNECTED"),
    HUB_UNAVAILABLE("HUB UNAVAILABLE"),
}

object EdgeHubConfig {
    const val DEFAULT_SSID = "iTantra Edge"
    const val HARDWARE_AP_SSID = "iTantra-EDGE"
    const val OFFLINE_HOTSPOT_SSID = "itantra-offline"
    val ACCEPTED_SSIDS = setOf(OFFLINE_HOTSPOT_SSID, HARDWARE_AP_SSID, DEFAULT_SSID)
    const val DEFAULT_PORT = 28973
    const val DEFAULT_HTTP_PORT = 8082
    const val DEFAULT_HTTP_BASE_URL = "http://10.42.0.1:8082"
    const val HARDWARE_PORTAL_HOST = "10.42.0.1"
    const val HARDWARE_PORTAL_PORT = 80
    const val MDNS_SERVICE_TYPE = "_itantra._tcp."
    const val RESCUE_TEAM_CONTACT_ID = "ITANTRA-UNO-Q-HUB"
    const val RESCUE_TEAM_DISPLAY_NAME = "Rescue Team"
}

data class HubEndpointCandidate(
    val host: String,
    val port: Int,
    val source: String,
)

object EdgeSsidMatcher {
    private const val UNKNOWN_SSID_MARKER = "<unknown ssid>"
    private const val PLACEHOLDER_BSSID = "02:00:00:00:00:00"

    fun normalizeSsid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = raw.trim().let {
            if (it.length >= 2 && it.startsWith("\"") && it.endsWith("\"")) it.substring(1, it.length - 1) else it
        }.trim()
        return stripped.ifBlank { null }
    }

    fun normalizeBssid(raw: String?): String? {
        val clean = raw?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        if (clean == PLACEHOLDER_BSSID || clean.contains("UNKNOWN", ignoreCase = true)) return null
        return clean
    }

    fun isUnknownSsid(raw: String?): Boolean {
        val normalized = normalizeSsid(raw) ?: return true
        return normalized.equals(UNKNOWN_SSID_MARKER, ignoreCase = true)
    }

    fun classify(wifiConnected: Boolean, rawSsid: String?, targetSsid: String = EdgeHubConfig.DEFAULT_SSID): EdgeSsidState {
        if (!wifiConnected) return EdgeSsidState.NOT_CONNECTED
        val normalized = normalizeSsid(rawSsid)
        if (normalized == null || normalized.equals(UNKNOWN_SSID_MARKER, ignoreCase = true)) {
            return EdgeSsidState.UNKNOWN_SSID
        }
        val matchesTarget = if (targetSsid in EdgeHubConfig.ACCEPTED_SSIDS) {
            normalized in EdgeHubConfig.ACCEPTED_SSIDS
        } else {
            normalized == targetSsid
        }
        return if (matchesTarget) EdgeSsidState.ITANTRA_EDGE else EdgeSsidState.OTHER_WIFI
    }
}

object HubEndpointPlanner {
    /**
     * Orders candidate hub TCP endpoints cleanly:
     * explicit override > mDNS resolved services > active Wi-Fi DHCP gateway.
     */
    fun buildCandidates(
        configuredHost: String?,
        configuredPort: Int,
        mdnsCandidates: List<HubEndpointCandidate>,
        gatewayIp: String?,
        defaultPort: Int = EdgeHubConfig.DEFAULT_PORT,
    ): List<HubEndpointCandidate> {
        val result = linkedMapOf<String, HubEndpointCandidate>()
        val port = configuredPort.takeIf { it in 1..65535 } ?: defaultPort
        val override = configuredHost?.trim()?.takeIf { it.isNotBlank() }
        if (override != null) {
            val candidate = HubEndpointCandidate(override, port, "configured")
            result["${candidate.host}:${candidate.port}"] = candidate
        }
        mdnsCandidates.forEach { candidate ->
            if (candidate.host.isNotBlank() && candidate.port in 1..65535) {
                result.putIfAbsent("${candidate.host.trim()}:${candidate.port}", candidate.copy(host = candidate.host.trim()))
            }
        }
        val gw = gatewayIp?.trim()?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
        if (gw != null) {
            result.putIfAbsent("$gw:$port", HubEndpointCandidate(gw, port, "gateway"))
        }
        return result.values.toList()
    }
}

data class HubIdentityVerificationResult(
    val accepted: Boolean,
    val hubNodeId: String,
    val hubName: String,
    val publicKeyBase64: String? = null,
    val fingerprint: String? = null,
    val failureReason: String? = null,
)

object HubIdentityVerifier {
    /**
     * Verifies the UNO Q hub using its X.509 EC P-256 public key from the S-NeTRA Hello frame,
     * optionally enforcing an explicit pinned public key / SHA-256 fingerprint or TOFU key match.
     * Never accepts a hub solely because of Wi-Fi SSID.
     */
    fun verify(
        hello: WireFrame.Hello,
        pinnedKeyOrFingerprint: String? = null,
        knownFingerprintForNode: String? = null,
    ): HubIdentityVerificationResult {
        val nodeId = hello.nodeId.trim()
        val hubName = hello.name.trim().ifBlank { "UNO Q Hub" }
        if (nodeId.isBlank()) {
            return HubIdentityVerificationResult(false, "", hubName, failureReason = "Hub did not provide a node ID")
        }
        val rawKey = hello.publicKey?.trim()?.takeIf { it.isNotBlank() }
            ?: return HubIdentityVerificationResult(
                false,
                nodeId,
                hubName,
                failureReason = "Hub did not present a persistent S-NeTRA cryptographic public key",
            )
        val fingerprint = parseAndFingerprintEcPublicKey(rawKey)
            ?: return HubIdentityVerificationResult(
                false,
                nodeId,
                hubName,
                failureReason = "Hub cryptographic public key is invalid",
            )

        val expectedPin = pinnedKeyOrFingerprint?.trim()?.takeIf { it.isNotBlank() }
        if (expectedPin != null) {
            val expectedPinNormalized = normalizePin(expectedPin)
            val keyMatchesRaw = rawKey == expectedPin
            val fingerprintMatches = fingerprint.equals(expectedPinNormalized, ignoreCase = true)
            if (!keyMatchesRaw && !fingerprintMatches) {
                return HubIdentityVerificationResult(
                    accepted = false,
                    hubNodeId = nodeId,
                    hubName = hubName,
                    publicKeyBase64 = rawKey,
                    fingerprint = fingerprint,
                    failureReason = "Hub cryptographic key fingerprint ($fingerprint) does not match configured pin",
                )
            }
        } else if (!knownFingerprintForNode.isNullOrBlank() &&
            !fingerprint.equals(knownFingerprintForNode.trim(), ignoreCase = true)
        ) {
            return HubIdentityVerificationResult(
                accepted = false,
                hubNodeId = nodeId,
                hubName = hubName,
                publicKeyBase64 = rawKey,
                fingerprint = fingerprint,
                failureReason = "Hub key changed for node $nodeId (possible rogue AP); clear pin to re-trust",
            )
        }

        return HubIdentityVerificationResult(
            accepted = true,
            hubNodeId = nodeId,
            hubName = hubName,
            publicKeyBase64 = rawKey,
            fingerprint = fingerprint,
        )
    }

    fun parseAndFingerprintEcPublicKey(base64X509Key: String): String? = runCatching {
        val decoded = Base64.getDecoder().decode(base64X509Key)
        val parsed = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoded))
        val digest = MessageDigest.getInstance("SHA-256").digest(parsed.encoded)
        digest.take(12).joinToString(":") { "%02X".format(it) }
    }.getOrNull()

    private fun normalizePin(value: String): String =
        value.trim().uppercase().let { clean ->
            if (!clean.contains(":") && clean.length == 24) clean.chunked(2).joinToString(":") else clean
        }
}
