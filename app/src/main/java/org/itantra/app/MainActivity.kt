package org.itantra.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.itantra.app.offline.EmbeddedOfflinePackInstaller
import org.itantra.app.offline.OfflinePackProgress
import org.itantra.app.handsfree.HeyITantraService
import org.itantra.app.handsfree.WifiDirectAccessibilityService
import org.itantra.app.speech.OfflineSpeechPlayer
import org.itantra.app.ui.ITantraApp
import org.itantra.app.ui.ITantraViewModel
import org.itantra.app.ui.OfflinePackPreparationScreen
import org.itantra.app.ui.SystemUiRequest
import org.itantra.app.ui.theme.ITantraTheme

class MainActivity : ComponentActivity() {
    private val viewModel: ITantraViewModel by lazy { RescueRuntime.model(application) }
    private var runtimeStarted = false
    private var packInstallJob: Job? = null
    private val offlinePacksReady = mutableStateOf(!BuildConfig.EMBEDDED_OFFLINE_PACKS)
    private val offlinePackProgress = mutableStateOf<OfflinePackProgress?>(null)
    private val offlinePackError = mutableStateOf<String?>(null)
    private var handsFreeReceiverRegistered = false

    private val handsFreeStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent?.getStringExtra(HeyITantraService.EXTRA_DETAIL)?.let(viewModel::updateHandsFreeDetail)
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionState(showResult = true)
        org.itantra.app.transport.RescueLocation.init(this)
        HeyITantraService.restoreIfEnabled(this)
    }
    private val rescueLocationLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        org.itantra.app.transport.RescueLocation.init(this)
        refreshPermissionState(showResult = false)
    }

    private val bluetoothDiscoverableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> viewModel.onBluetoothDiscoverabilityResult(result.resultCode != RESULT_CANCELED) }

    private val bluetoothEnableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> viewModel.onBluetoothEnableResult(result.resultCode == RESULT_OK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        // Force DJL (the translation AI) into strict offline mode so it never pings for tokenizer updates
        System.setProperty("ai.djl.offline", "true")
        if (!BuildConfig.EMBEDDED_OFFLINE_PACKS) prepareRuntime()
        setContent {
            val uiState by viewModel.uiState.collectAsState()
            ITantraTheme(darkTheme = uiState.isDarkMode) {
                if (offlinePacksReady.value) {
                    ITantraApp(
                        viewModel = viewModel,
                        requestPermissions = { permissionsLauncher.launch(requiredPermissions()) },
                        requestBluetoothHost = {
                            bluetoothDiscoverableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                            })
                        },
                    )
                } else {
                    OfflinePackPreparationScreen(
                        progress = offlinePackProgress.value,
                        error = offlinePackError.value,
                        retry = ::startEmbeddedPackInstall,
                    )
                }
            }
        }
        if (BuildConfig.EMBEDDED_OFFLINE_PACKS) startEmbeddedPackInstall()
    }

    override fun onDestroy() {
        if (handsFreeReceiverRegistered) {
            unregisterReceiver(handsFreeStatusReceiver)
            handsFreeReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (runtimeStarted) handleSystemIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.phoneVisibility(true)
        viewModel.onAppForegroundChanged(true)
        if (runtimeStarted) {
            startListeningService()
            refreshPermissionState(showResult = false)
            viewModel.refreshEdgeWifiState()
            viewModel.refreshHandsFreeState()
            HeyITantraService.onAppForeground(this)
        }
    }

    override fun onPause() {
        HeyITantraService.onAppBackground(this)
        super.onPause()
    }

    override fun onStop() {
        viewModel.phoneVisibility(false)
        viewModel.onAppForegroundChanged(false)
        HeyITantraService.onAppBackground(this)
        super.onStop()
    }

    private fun startEmbeddedPackInstall() {
        if (packInstallJob?.isActive == true) return
        offlinePackError.value = null
        packInstallJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    EmbeddedOfflinePackInstaller(applicationContext).install { progress ->
                        runOnUiThread { offlinePackProgress.value = progress }
                    }
                }
            }
            result.fold(
                onSuccess = {
                    prepareRuntime()
                    offlinePacksReady.value = true
                },
                onFailure = { failure ->
                    offlinePackError.value = "Offline preparation stopped: ${failure.message ?: "unknown error"}"
                },
            )
        }
    }

    private fun prepareRuntime() {
        if (runtimeStarted) return
        runtimeStarted = true
        viewModel.onOfflinePacksInstalled()
        startListeningService()
        ContextCompat.registerReceiver(
            this,
            handsFreeStatusReceiver,
            IntentFilter(HeyITantraService.ACTION_STATUS_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        handsFreeReceiverRegistered = true
        refreshPermissionState(showResult = false)
        org.itantra.app.transport.RescueLocation.init(this)
        val locationPrefs = getSharedPreferences("rescue-location-consent", Context.MODE_PRIVATE)
        if (!locationPrefs.getBoolean("asked", false)) {
            locationPrefs.edit().putBoolean("asked", true).apply()
            rescueLocationLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
        HeyITantraService.restoreIfEnabled(this)
        lifecycleScope.launch {
            viewModel.systemUiRequests.collect { request ->
                when (request) {
                    SystemUiRequest.OpenAccessibilitySettings ->
                        WifiDirectAccessibilityService.openEnableScreen(this@MainActivity)
                    SystemUiRequest.OpenWifiDirectAssist -> {
                        if (!WifiDirectAccessibilityService.request(this@MainActivity)) {
                            viewModel.updateHandsFreeDetail("Enable the Wi-Fi Direct helper once, then retry")
                            WifiDirectAccessibilityService.openEnableScreen(this@MainActivity)
                        }
                    }
                    SystemUiRequest.RequestBluetoothEnable -> {
                        runCatching {
                            bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                        }.onFailure {
                            viewModel.onBluetoothEnableResult(false)
                        }
                    }
                    SystemUiRequest.OpenWifiSettings -> {
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
                        }
                    }
                    SystemUiRequest.OpenBatteryOptimizationSettings -> {
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                }
            }
        }
        handleSystemIntent(intent)
    }

    private fun startListeningService() {
        // Pack installation can finish while the user is elsewhere. Defer until visible.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        runCatching { ContextCompat.startForegroundService(this, Intent(this, RescueListeningService::class.java)) }
            .onFailure { android.util.Log.e("ITantra", "Background listener could not start", it) }
    }

    private fun handleSystemIntent(systemIntent: Intent?) {
        when (systemIntent?.action) {
            HeyITantraService.ACTION_CAPTURE_COMMAND -> viewModel.beginHandsFreeCommand()
            WifiDirectAccessibilityService.ACTION_WIFI_DIRECT_ASSIST_COMPLETE ->
                viewModel.onWifiDirectAssistComplete()
            EdgeAutoLauncher.ACTION_OPEN_EDGE_HUB ->
                viewModel.openEdgeHubCommunicationScreen()
        }
        if (systemIntent?.action != Intent.ACTION_MAIN) systemIntent?.action = Intent.ACTION_MAIN
    }

    private fun refreshPermissionState(showResult: Boolean) {
        val microphoneGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val nearbyGranted = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.NEARBY_WIFI_DEVICES) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        val bluetoothGranted = if (Build.VERSION.SDK_INT >= 31) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            ).all { permission -> ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        } else nearbyGranted
        val wifiSsidGranted = org.itantra.app.transport.EdgeWifiMonitor.hasWifiSsidPermission(this)
        val notificationGranted = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
        viewModel.updatePermissions(
            microphoneGranted = microphoneGranted,
            nearbyGranted = nearbyGranted,
            bluetoothGranted = bluetoothGranted,
            showResult = showResult,
            wifiSsidGranted = wifiSsidGranted,
            notificationGranted = notificationGranted,
        )
        viewModel.refreshEdgeWifiState()
    }

    private fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
}
