package org.itantra.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.itantra.app.offline.EmbeddedOfflinePackInstaller
import org.itantra.app.offline.OfflinePackProgress
import org.itantra.app.speech.OfflineSpeechPlayer
import org.itantra.app.ui.ITantraApp
import org.itantra.app.ui.ITantraViewModel
import org.itantra.app.ui.OfflinePackPreparationScreen
import org.itantra.app.ui.theme.ITantraTheme

class MainActivity : ComponentActivity() {
    private val viewModel: ITantraViewModel by viewModels()
    private lateinit var speechPlayer: OfflineSpeechPlayer
    private var runtimeStarted = false
    private var packInstallJob: Job? = null
    private val offlinePacksReady = mutableStateOf(!BuildConfig.EMBEDDED_OFFLINE_PACKS)
    private val offlinePackProgress = mutableStateOf<OfflinePackProgress?>(null)
    private val offlinePackError = mutableStateOf<String?>(null)

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionState(showResult = true) }

    private val bluetoothDiscoverableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> viewModel.onBluetoothDiscoverabilityResult(result.resultCode > 0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Force DJL (the translation AI) into strict offline mode so it never pings for tokenizer updates
        System.setProperty("ai.djl.offline", "true")
        if (!BuildConfig.EMBEDDED_OFFLINE_PACKS) prepareRuntime()
        setContent {
            ITantraTheme {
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
        if (::speechPlayer.isInitialized) speechPlayer.shutdown()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (runtimeStarted) refreshPermissionState(showResult = false)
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
        speechPlayer = OfflineSpeechPlayer(this, viewModel::updateTtsState)
        refreshPermissionState(showResult = false)
        lifecycleScope.launch {
            viewModel.speechRequests.collect { request ->
                speechPlayer.speak(request.text, request.languageCode, request.emergency)
            }
        }
    }

    private fun refreshPermissionState(showResult: Boolean) {
        val microphoneGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val nearbyPermission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        val nearbyGranted = ContextCompat.checkSelfPermission(
            this,
            nearbyPermission,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val bluetoothGranted = if (Build.VERSION.SDK_INT >= 31) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            ).all { permission -> ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        } else nearbyGranted
        viewModel.updatePermissions(microphoneGranted, nearbyGranted, bluetoothGranted, showResult)
    }

    private fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        else {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
    }.toTypedArray()
}
