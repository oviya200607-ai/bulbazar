package org.itantra.app.transport

import android.content.Context

enum class HubDeviceRole(val wireValue: String, val label: String) {
    VICTIM("VICTIM", "Victim"),
    RESCUER("RESCUER", "Rescue Team"),
}

data class EdgeHubSettings(
    val overrideHost: String = "",
    val overridePort: Int = EdgeHubConfig.DEFAULT_PORT,
    val pinnedHubKeyOrFingerprint: String = "",
    val emergencyReadyEnabled: Boolean = false,
    val framingMode: HubWireFramingMode = HubWireFramingMode.SNETRA_SESSION_WIRE,
    val allowUnverifiedDevHub: Boolean = false,
    val httpBaseUrl: String = "",
    val httpApiPort: Int = EdgeHubConfig.DEFAULT_HTTP_PORT,
    val hubRole: HubDeviceRole = HubDeviceRole.VICTIM,
    val rescuerToken: String = "",
    val preferLegacyTcp: Boolean = false,
)

class EdgeHubConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): EdgeHubSettings {
        val modeName = prefs.getString(KEY_FRAMING_MODE, HubWireFramingMode.SNETRA_SESSION_WIRE.name)
        val framingMode = HubWireFramingMode.entries.firstOrNull { it.name == modeName }
            ?: HubWireFramingMode.SNETRA_SESSION_WIRE
        val roleName = prefs.getString(KEY_HUB_ROLE, HubDeviceRole.VICTIM.name)
        val hubRole = HubDeviceRole.entries.firstOrNull { it.name == roleName } ?: HubDeviceRole.VICTIM
        val rawRescuerToken = prefs.getString(KEY_RESCUER_TOKEN, null)
        val rescuerToken = KeystoreSecretBox.unwrap(rawRescuerToken)?.trim().orEmpty()
        if (rescuerToken.isNotBlank() && !KeystoreSecretBox.isWrapped(rawRescuerToken) && KeystoreSecretBox.isHardwareKeystoreAvailable()) {
            prefs.edit().putString(KEY_RESCUER_TOKEN, KeystoreSecretBox.wrap(rescuerToken)).apply()
        }
        return EdgeHubSettings(
            overrideHost = prefs.getString(KEY_OVERRIDE_HOST, "")?.trim().orEmpty(),
            overridePort = prefs.getInt(KEY_OVERRIDE_PORT, EdgeHubConfig.DEFAULT_PORT)
                .takeIf { it in 1..65535 } ?: EdgeHubConfig.DEFAULT_PORT,
            pinnedHubKeyOrFingerprint = prefs.getString(KEY_PINNED_HUB, "")?.trim().orEmpty(),
            emergencyReadyEnabled = prefs.getBoolean(KEY_EMERGENCY_READY, false),
            framingMode = framingMode,
            allowUnverifiedDevHub = prefs.getBoolean(KEY_ALLOW_UNVERIFIED_DEV_HUB, false),
            httpBaseUrl = prefs.getString(KEY_HTTP_BASE_URL, "")?.trim().orEmpty(),
            httpApiPort = prefs.getInt(KEY_HTTP_PORT, EdgeHubConfig.DEFAULT_HTTP_PORT)
                .takeIf { it in 1..65535 } ?: EdgeHubConfig.DEFAULT_HTTP_PORT,
            hubRole = hubRole,
            rescuerToken = rescuerToken,
            preferLegacyTcp = prefs.getBoolean(KEY_PREFER_LEGACY_TCP, false),
        )
    }

    fun saveEndpoint(
        host: String,
        port: Int,
        pinnedKeyOrFingerprint: String,
        framingMode: HubWireFramingMode = load().framingMode,
        allowUnverifiedDevHub: Boolean = load().allowUnverifiedDevHub,
        httpBaseUrl: String = load().httpBaseUrl,
        httpApiPort: Int = load().httpApiPort,
        preferLegacyTcp: Boolean = load().preferLegacyTcp,
    ) {
        val normalizedPort = port.takeIf { it in 1..65535 } ?: EdgeHubConfig.DEFAULT_PORT
        val normalizedHttpPort = httpApiPort.takeIf { it in 1..65535 } ?: EdgeHubConfig.DEFAULT_HTTP_PORT
        prefs.edit()
            .putString(KEY_OVERRIDE_HOST, host.trim())
            .putInt(KEY_OVERRIDE_PORT, normalizedPort)
            .putString(KEY_PINNED_HUB, pinnedKeyOrFingerprint.trim())
            .putString(KEY_FRAMING_MODE, framingMode.name)
            .putBoolean(KEY_ALLOW_UNVERIFIED_DEV_HUB, allowUnverifiedDevHub)
            .putString(KEY_HTTP_BASE_URL, httpBaseUrl.trim().trimEnd('/'))
            .putInt(KEY_HTTP_PORT, normalizedHttpPort)
            .putBoolean(KEY_PREFER_LEGACY_TCP, preferLegacyTcp)
            .apply()
    }

    fun saveHubRole(role: HubDeviceRole, rescuerToken: String = load().rescuerToken) {
        val trimmed = rescuerToken.trim()
        prefs.edit()
            .putString(KEY_HUB_ROLE, role.name)
            .putString(KEY_RESCUER_TOKEN, if (trimmed.isBlank()) "" else KeystoreSecretBox.wrap(trimmed))
            .apply()
    }

    fun setEmergencyReadyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EMERGENCY_READY, enabled).apply()
    }

    fun isEmergencyReadyEnabled(): Boolean = prefs.getBoolean(KEY_EMERGENCY_READY, false)

    fun getKnownHubFingerprint(hubNodeId: String): String? =
        prefs.getString("$KEY_KNOWN_FP_PREFIX$hubNodeId", null)?.trim()?.takeIf { it.isNotBlank() }

    fun rememberHubFingerprint(hubNodeId: String, fingerprint: String) {
        if (hubNodeId.isBlank() || fingerprint.isBlank()) return
        prefs.edit().putString("$KEY_KNOWN_FP_PREFIX$hubNodeId", fingerprint).apply()
    }

    fun clearTrustedHubs() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_KNOWN_FP_PREFIX) }.forEach { editor.remove(it) }
        editor.remove(KEY_PINNED_HUB)
        editor.apply()
    }

    fun getHubCredential(hubUrl: String): String? {
        val key = credentialKey(hubUrl) ?: return null
        val raw = prefs.getString("$KEY_HUB_CRED_PREFIX$key", null)
        val unwrapped = KeystoreSecretBox.unwrap(raw)?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!KeystoreSecretBox.isWrapped(raw) && KeystoreSecretBox.isHardwareKeystoreAvailable()) {
            prefs.edit().putString("$KEY_HUB_CRED_PREFIX$key", KeystoreSecretBox.wrap(unwrapped)).apply()
        }
        return unwrapped
    }

    fun getLastVerifiedRole(hubUrl: String): String? {
        val key = credentialKey(hubUrl) ?: return null
        return prefs.getString("$KEY_HUB_ROLE_PREFIX$key", null)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun saveHubCredential(hubUrl: String, credential: String, verifiedRole: String? = null) {
        val key = credentialKey(hubUrl) ?: return
        val editor = prefs.edit()
        if (credential.isNotBlank()) {
            editor.putString("$KEY_HUB_CRED_PREFIX$key", KeystoreSecretBox.wrap(credential.trim()))
        }
        if (!verifiedRole.isNullOrBlank()) {
            editor.putString("$KEY_HUB_ROLE_PREFIX$key", verifiedRole.trim().uppercase())
        }
        editor.apply()
    }

    fun clearHubCredential(hubUrl: String) {
        val key = credentialKey(hubUrl) ?: return
        prefs.edit()
            .remove("$KEY_HUB_CRED_PREFIX$key")
            .remove("$KEY_HUB_ROLE_PREFIX$key")
            .apply()
    }

    private fun credentialKey(hubUrl: String): String? =
        hubUrl.trim().trimEnd('/').lowercase().takeIf { it.isNotBlank() }

    private companion object {
        const val PREFS_NAME = "itantra-edge-hub"
        const val KEY_OVERRIDE_HOST = "override-host"
        const val KEY_OVERRIDE_PORT = "override-port"
        const val KEY_PINNED_HUB = "pinned-hub-key"
        const val KEY_EMERGENCY_READY = "emergency-ready"
        const val KEY_KNOWN_FP_PREFIX = "known-fp-"
        const val KEY_HUB_CRED_PREFIX = "hub-cred-"
        const val KEY_HUB_ROLE_PREFIX = "hub-role-"
        const val KEY_FRAMING_MODE = "framing-mode"
        const val KEY_ALLOW_UNVERIFIED_DEV_HUB = "allow-unverified-dev-hub"
        const val KEY_HTTP_BASE_URL = "http-base-url"
        const val KEY_HTTP_PORT = "http-api-port"
        const val KEY_HUB_ROLE = "hub-device-role"
        const val KEY_RESCUER_TOKEN = "rescuer-token"
        const val KEY_PREFER_LEGACY_TCP = "prefer-legacy-tcp"
    }
}
