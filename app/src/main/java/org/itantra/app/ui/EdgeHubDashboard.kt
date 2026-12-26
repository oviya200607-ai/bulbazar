package org.itantra.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.itantra.app.transport.EdgeHubConfig
import org.itantra.app.transport.EdgeSsidState
import org.itantra.app.transport.HubConnectionPhase
import org.itantra.app.transport.HubDeviceRole
import org.itantra.app.transport.HubUiConnectionStatus
import org.itantra.app.transport.HubVerificationStatus
import org.itantra.app.transport.HubWireFramingMode

@Composable
internal fun EdgeHubSetupDashboard(
    state: AppUiState,
    modifier: Modifier,
    onReconnectHub: () -> Unit,
    onDisconnectHub: () -> Unit,
    onTestLink: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    onToggleEmergencyReady: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSaveEndpoint: (String, String, String, HubWireFramingMode, Boolean, String, String) -> Unit,
    onSaveHubRole: (HubDeviceRole, String) -> Unit,
    onClearTrustedHubs: () -> Unit,
    onOpenRescueChat: () -> Unit = {},
) {
    val hub = state.hubConnectionState
    var showDeveloperSettings by remember { mutableStateOf(false) }
    var hostInput by remember(state.hubSettings.overrideHost) { mutableStateOf(state.hubSettings.overrideHost) }
    var portInput by remember(state.hubSettings.overridePort) { mutableStateOf(state.hubSettings.overridePort.toString()) }
    var httpBaseUrlInput by remember(state.hubSettings.httpBaseUrl) { mutableStateOf(state.hubSettings.httpBaseUrl) }
    var httpPortInput by remember(state.hubSettings.httpApiPort) { mutableStateOf(state.hubSettings.httpApiPort.toString()) }
    var hubRoleInput by remember(state.hubSettings.hubRole) { mutableStateOf(state.hubSettings.hubRole) }
    var rescuerTokenInput by remember(state.hubSettings.rescuerToken) { mutableStateOf(state.hubSettings.rescuerToken) }
    var pinInput by remember(state.hubSettings.pinnedHubKeyOrFingerprint) {
        mutableStateOf(state.hubSettings.pinnedHubKeyOrFingerprint)
    }
    var framingModeInput by remember(state.hubSettings.framingMode) {
        mutableStateOf(state.hubSettings.framingMode)
    }
    var allowUnverifiedDevInput by remember(state.hubSettings.allowUnverifiedDevHub) {
        mutableStateOf(state.hubSettings.allowUnverifiedDevHub)
    }

    val uiStatus = hub.uiConnectionStatus
    val badgeColor = when (uiStatus) {
        HubUiConnectionStatus.CONNECTED -> Color(0xFF047857)
        HubUiConnectionStatus.HUB_UNAVAILABLE -> Color(0xFFB91C1C)
        HubUiConnectionStatus.DISCONNECTED -> Color(0xFF475569)
        HubUiConnectionStatus.CONNECTING -> Color(0xFFB45309)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xF0FFFFFF))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(badgeColor))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "iTantra Edge · ${uiStatus.label}",
                        color = badgeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.6.sp,
                    )
                }
                Text(
                    when (uiStatus) {
                        HubUiConnectionStatus.CONNECTED ->
                            "Arduino UNO Q (${hub.wifiSsid ?: EdgeHubConfig.HARDWARE_AP_SSID}) connected"
                        HubUiConnectionStatus.CONNECTING ->
                            "Wi-Fi ${hub.wifiSsid ?: EdgeHubConfig.HARDWARE_AP_SSID} detected · connecting to UNO Q..."
                        HubUiConnectionStatus.HUB_UNAVAILABLE ->
                            "Wi-Fi ${hub.wifiSsid ?: EdgeHubConfig.HARDWARE_AP_SSID} connected · UNO Q Hub API unavailable"
                        HubUiConnectionStatus.DISCONNECTED ->
                            "Not connected to ${EdgeHubConfig.HARDWARE_AP_SSID} Wi-Fi"
                    },
                    color = Color(0xFF0F172A),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Button(
                    onClick = if (state.hubSettings.hubRole == HubDeviceRole.VICTIM) onOpenRescueChat else onOpenContacts,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (uiStatus == HubUiConnectionStatus.CONNECTED) Color(0xFF047857) else Color(0xFF0F172A),
                    ),
                ) {
                    Text(
                        if (state.hubSettings.hubRole == HubDeviceRole.VICTIM) {
                            "Open Rescue Team Chat"
                        } else {
                            "Open Victim Chats (${hub.connectedPeers})"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiStatus != HubUiConnectionStatus.CONNECTED) {
                        OutlinedButton(onClick = onReconnectHub, modifier = Modifier.weight(1f)) {
                            Text(
                                if (hub.ssidState == EdgeSsidState.UNKNOWN_SSID && hub.gatewayIp != null) {
                                    "Probe ${hub.gatewayIp}"
                                } else {
                                    "Reconnect"
                                },
                                fontSize = 12.sp,
                            )
                        }
                        OutlinedButton(onClick = onOpenWifiSettings, modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi Settings", fontSize = 12.sp)
                        }
                    } else {
                        OutlinedButton(onClick = onDisconnectHub, modifier = Modifier.weight(1f)) {
                            Text("Disconnect", fontSize = 12.sp)
                        }
                    }
                }
                if (!state.hasWifiSsidPermission || !state.hasNotificationPermission || hub.ssidState == EdgeSsidState.UNKNOWN_SSID) {
                    OutlinedButton(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                        Text("Grant Location & Alert Permissions", fontSize = 11.sp)
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { showDeveloperSettings = !showDeveloperSettings },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (showDeveloperSettings) "Hide Administrator & Developer Settings" else "Administrator & Developer Settings",
                    fontSize = 12.sp,
                )
            }
        }

        if (showDeveloperSettings) {

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xF0FFFFFF),
                border = BorderStroke(1.dp, Color(0x1E0F172A)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "CONNECTION PIPELINE STAGES",
                        color = Color(0xFF475569),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                    StageRow(
                        label = "1. Wi-Fi Network",
                        value = when (hub.ssidState) {
                            EdgeSsidState.ITANTRA_EDGE -> "Connected to ${hub.wifiSsid ?: EdgeHubConfig.HARDWARE_AP_SSID}"
                            EdgeSsidState.UNKNOWN_SSID -> "<unknown ssid> (check Location/Permissions)"
                            EdgeSsidState.OTHER_WIFI -> "On ${hub.wifiSsid ?: "other Wi-Fi"} (waiting for ${EdgeHubConfig.HARDWARE_AP_SSID})"
                            EdgeSsidState.NOT_CONNECTED -> "Not connected"
                        },
                        ok = hub.ssidState == EdgeSsidState.ITANTRA_EDGE,
                    )
                    if (hub.unoPortalActive) {
                        StageRow(
                            label = "UNO Q SOS Portal (Port 80)",
                            value = hub.unoPortalSummary ?: "Reachable at 10.42.0.1:80 (one-way SQLite SOS)",
                            ok = true,
                        )
                    }
                    StageRow(
                        label = "2. Hub Discovery",
                        value = hub.discoveredHost?.let { "$it:${hub.discoveredPort} (${hub.discoverySource ?: "auto"})" }
                            ?: hub.gatewayIp?.let { "Gateway $it:${EdgeHubConfig.DEFAULT_PORT}" }
                            ?: "Not discovered yet",
                        ok = hub.discoveredHost != null,
                    )
                    StageRow(
                        label = "3. Device Role & Session",
                        value = when {
                            hub.roleVerified -> "Verified Role: ${hub.verifiedRole ?: state.hubSettings.hubRole.wireValue} (${hub.registeredNodeId ?: "local"} · ${hub.connectedPeers} peer(s))"
                            hub.verificationStatus == HubVerificationStatus.REJECTED -> hub.lastError ?: "Role/session rejected"
                            else -> "Pending registration (${hub.registeredNodeId ?: "local"} · ${state.hubSettings.hubRole.label})"
                        },
                        ok = hub.roleVerified,
                    )
                    StageRow(
                        label = "4. Hub Crypto & Transport Security",
                        value = when {
                            hub.verificationStatus == HubVerificationStatus.VERIFIED ->
                                "Verified EC P-256 (${hub.hubPublicKeyFingerprint ?: "E2EE active"})"
                            hub.verificationStatus == HubVerificationStatus.REJECTED ->
                                hub.lastError ?: "Hub cryptographic check failed"
                            hub.roleVerified ->
                                "Plain HTTP (port 8082 · hub key unverified, payloads not E2EE)"
                            hub.verificationStatus == HubVerificationStatus.PENDING ->
                                "Verifying hub identity..."
                            hub.isReady -> "Dev mode (unverified · no EC key)"
                            else -> "Not verified"
                        },
                        ok = hub.verificationStatus == HubVerificationStatus.VERIFIED,
                    )

                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hub.isReady) {
                            Button(
                                onClick = onOpenContacts,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF047857)),
                            ) { Text("Open Peers (${hub.connectedPeers})", fontSize = 12.sp) }
                            OutlinedButton(onClick = onTestLink, modifier = Modifier.weight(1f)) {
                                Text("Test Hub", fontSize = 12.sp)
                            }
                        } else {
                            Button(
                                onClick = onReconnectHub,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A)),
                            ) {
                                Text(
                                    if (hub.ssidState == EdgeSsidState.UNKNOWN_SSID && hub.gatewayIp != null) {
                                        "Probe Gateway (${hub.gatewayIp})"
                                    } else {
                                        "Reconnect Hub"
                                    },
                                    fontSize = 12.sp,
                                )
                            }
                            OutlinedButton(onClick = onOpenWifiSettings, modifier = Modifier.weight(1f)) {
                                Text("Wi-Fi Settings", fontSize = 12.sp)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!state.hasWifiSsidPermission || !state.hasNotificationPermission || hub.ssidState == EdgeSsidState.UNKNOWN_SSID) {
                            OutlinedButton(onClick = onRequestPermissions, modifier = Modifier.weight(1f)) {
                                Text("Grant Location & Alert Permissions", fontSize = 11.sp)
                            }
                        }
                        if (hub.wifiConnected) {
                            OutlinedButton(onClick = onDisconnectHub, modifier = Modifier.weight(1f)) {
                                Text("Disconnect Hub", fontSize = 11.sp)
                            }
                        }
                    }
                    if (!state.hasWifiSsidPermission || !state.hasNotificationPermission) {
                        Text(
                            buildString {
                                if (!state.hasWifiSsidPermission) append("Precise Location missing (SSID shows <unknown ssid>). ")
                                if (!state.hasNotificationPermission) append("Notification permission missing (auto-open banner won't show in background).")
                            },
                            color = Color(0xFFB45309),
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                    state.linkTestResult?.let { result ->
                        Text(result, color = Color(0xFF334155), fontSize = 11.sp)
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xF0FFFFFF),
                border = BorderStroke(1.dp, Color(0x1E0F172A)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Emergency Ready Mode", color = Color(0xFF0F172A), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Keeps foreground iTantra Edge Wi-Fi & speech service active with a persistent notification.",
                                color = Color(0xFF475569),
                                fontSize = 11.sp,
                            )
                        }
                        Switch(checked = state.emergencyReadyEnabled, onCheckedChange = onToggleEmergencyReady)
                    }
                    Text(
                        if (state.batteryOptimizationIgnored) {
                            "Battery Optimization: Unrestricted"
                        } else {
                            "Battery Optimization: Restricted (OEMs may pause background monitoring)"
                        },
                        color = if (state.batteryOptimizationIgnored) Color(0xFF047857) else Color(0xFFB45309),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!state.batteryOptimizationIgnored) {
                        OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.fillMaxWidth()) {
                            Text("Allow Unrestricted Battery Usage", fontSize = 12.sp)
                        }
                    }
                    Text(
                        "Note: Android prohibits apps from running after a manual Force Stop, and Android 14+ displays a high-priority Open iTantra alert instead of silent background popups.",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xF0FFFFFF),
                border = BorderStroke(1.dp, Color(0x1E0F172A)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "DEVICE ROLE ON UNO Q HUB (AUTHENTICATED)",
                        color = Color(0xFF475569),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                    Text(
                        "Persistent Device ID: ${hub.registeredNodeId ?: "generating..."}",
                        color = Color(0xFF0F172A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HubDeviceRole.entries.forEach { roleOption ->
                            val selected = hubRoleInput == roleOption
                            if (selected) {
                                Button(
                                    onClick = { hubRoleInput = roleOption },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (roleOption == HubDeviceRole.RESCUER) Color(0xFF0369A1) else Color(0xFF0F172A),
                                    ),
                                ) { Text(roleOption.label, fontSize = 12.sp) }
                            } else {
                                OutlinedButton(
                                    onClick = { hubRoleInput = roleOption },
                                    modifier = Modifier.weight(1f),
                                ) { Text(roleOption.label, fontSize = 12.sp) }
                            }
                        }
                    }
                    if (hubRoleInput == HubDeviceRole.RESCUER) {
                        OutlinedTextField(
                            value = rescuerTokenInput,
                            onValueChange = { rescuerTokenInput = it },
                            label = { Text("Rescuer Authorization Token (required by UNO Q)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Button(
                        onClick = { onSaveHubRole(hubRoleInput, rescuerTokenInput) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A)),
                    ) { Text("Apply Role & Register with UNO Q", fontSize = 12.sp) }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xF0FFFFFF),
                border = BorderStroke(1.dp, Color(0x1E0F172A)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "UNO Q HUB ENDPOINT & KEY OVERRIDE (OPTIONAL)",
                        color = Color(0xFF475569),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                    Text(
                        "Default Android HUB API: ${EdgeHubConfig.DEFAULT_HTTP_BASE_URL} (Port ${EdgeHubConfig.DEFAULT_HTTP_PORT}). Leave Host/URL blank to auto-use gateway:${EdgeHubConfig.DEFAULT_HTTP_PORT}.",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                    )
                    OutlinedTextField(
                        value = httpBaseUrlInput,
                        onValueChange = { httpBaseUrlInput = it },
                        label = { Text("HTTP Hub Base URL (blank = auto http://10.42.0.1:${EdgeHubConfig.DEFAULT_HTTP_PORT})", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = httpPortInput,
                        onValueChange = { httpPortInput = it },
                        label = { Text("HTTP API Port (default ${EdgeHubConfig.DEFAULT_HTTP_PORT})", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("UNO Q IP (blank = auto)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it },
                        label = { Text("TCP Port (default ${EdgeHubConfig.DEFAULT_PORT})", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it },
                        label = { Text("Pinned Hub Fingerprint or Base64 Public Key (optional)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Wire Framing Mode", color = Color(0xFF475569), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HubWireFramingMode.entries.forEach { mode ->
                            val selected = framingModeInput == mode
                            val shortLabel = when (mode) {
                                HubWireFramingMode.SNETRA_SESSION_WIRE -> "S-NeTRA"
                                HubWireFramingMode.UTF_JSON_RELAY -> "writeUTF"
                                HubWireFramingMode.NEWLINE_JSON -> "Line JSON"
                            }
                            if (selected) {
                                Button(
                                    onClick = { framingModeInput = mode },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A)),
                                ) { Text(shortLabel, fontSize = 10.sp) }
                            } else {
                                OutlinedButton(
                                    onClick = { framingModeInput = mode },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                ) { Text(shortLabel, fontSize = 10.sp) }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Dev Mode: Allow Unverified Hub", color = Color(0xFF0F172A), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "OFF by default. Only enable when testing a plain UNO Q prototype without EC P-256 keys.",
                                color = Color(0xFF64748B),
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                            )
                        }
                        Switch(checked = allowUnverifiedDevInput, onCheckedChange = { allowUnverifiedDevInput = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onSaveEndpoint(
                                    hostInput,
                                    portInput,
                                    pinInput,
                                    framingModeInput,
                                    allowUnverifiedDevInput,
                                    httpBaseUrlInput,
                                    httpPortInput,
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A)),
                        ) { Text("Save & Connect", fontSize = 12.sp) }
                        OutlinedButton(onClick = onClearTrustedHubs, modifier = Modifier.weight(1f)) {
                            Text("Reset Hub Trust", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun StageRow(label: String, value: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ok) Color(0xFF047857) else Color(0xFF94A3B8)),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = Color(0xFF475569), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Color(0xFF0F172A), fontSize = 11.sp)
        }
    }
}
