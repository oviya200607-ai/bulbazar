package org.itantra.app

import android.app.*
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.itantra.app.model.CallNotificationPolicy
import org.itantra.app.speech.OfflineSpeechPlayer
import org.itantra.app.transport.HubConnectionPhase

/** Keeps the existing offline link, iTantra Edge monitor, and speech consumer alive while running. */
class RescueListeningService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: OfflineSpeechPlayer
    private var connectionWakeLock: android.os.PowerManager.WakeLock? = null
    private val model by lazy { RescueRuntime.model(application) }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("rescue-listening", "Rescue connection", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("rescue-messages", "Incoming rescue messages", NotificationManager.IMPORTANCE_HIGH))
        val notification = buildStatusNotification(
            phase = model.uiState.value.hubConnectionState.phase,
            emergencyReady = model.uiState.value.emergencyReadyEnabled,
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                startForeground(
                    7301,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } catch (sec: SecurityException) {
                android.util.Log.w("ITantra", "Connected-device FGS rejected (${sec.message}); falling back to mediaPlayback")
                try {
                    startForeground(
                        7301,
                        notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                    )
                } catch (fallbackSec: SecurityException) {
                    android.util.Log.w("ITantra", "Unable to start RescueListeningService foreground (${fallbackSec.message})")
                    stopSelf()
                    return
                }
            }
        } else {
            startForeground(7301, notification)
        }
        player = OfflineSpeechPlayer(this, model::updateTtsState)
        connectionWakeLock = getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "iTantra:connected-listener").apply { setReferenceCounted(false) }
        scope.launch {
            while (isActive) {
                val lock = connectionWakeLock
                val hubReady = model.uiState.value.hubConnectionState.phase == HubConnectionPhase.READY
                if (model.uiState.value.appHandshakeComplete || hubReady) lock?.acquire(60_000L)
                else if (lock?.isHeld == true) lock.release()
                delay(30_000L)
            }
        }
        scope.launch {
            model.uiState
                .map { it.hubConnectionState.phase to it.emergencyReadyEnabled }
                .distinctUntilChanged()
                .collect { (phase, emergencyReady) ->
                    runCatching { manager.notify(7301, buildStatusNotification(phase, emergencyReady)) }
                }
        }
        scope.launch {
            model.uiState.map { it.listeningLanguage.code }.distinctUntilChanged()
                .collect { language -> player.prewarm(language) }
        }
        scope.launch {
            model.uiState.map { it.phoneCall.phase }.distinctUntilChanged().collect { phase ->
                if (!CallNotificationPolicy.showMessageAlerts(phase)) manager.cancel(7302)
            }
        }
        val openConversation = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        scope.launch {
            model.speechRequests.collect { request ->
                val notifLang = model.uiState.value.listeningLanguage.code.ifBlank { request.languageCode }
                // No message content is exposed on the lock screen by default.
                if (CallNotificationPolicy.showMessageAlerts(model.uiState.value.phoneCall.phase)) {
                    val title = if (request.emergency) {
                        "🚨 ${org.itantra.app.ui.UiStrings.emergencyLabel(notifLang)} · ${org.itantra.app.ui.UiStrings.incomingNotificationTitle(notifLang)}"
                    } else {
                        org.itantra.app.ui.UiStrings.incomingNotificationTitle(notifLang)
                    }
                    runCatching { manager.notify(7302, NotificationCompat.Builder(this@RescueListeningService, "rescue-messages")
                    .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(title)
                    .setContentText(org.itantra.app.ui.UiStrings.incomingNotificationBody(notifLang))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(openConversation)
                    .setAutoCancel(true).build()) }
                }
                // Only the notification is suppressed. Incoming speech still plays.
                player.speak(request.text, request.languageCode, request.emergency, request.stctsProsody, request.messageId, request.playbackSpeed)
            }
        }
    }

    private fun buildStatusNotification(phase: HubConnectionPhase, emergencyReady: Boolean): Notification {
        val targetIntent = if (emergencyReady || phase != HubConnectionPhase.DISCONNECTED) {
            EdgeAutoLauncher(this).buildOpenHubIntent()
        } else {
            Intent(this, MainActivity::class.java)
        }
        val open = PendingIntent.getActivity(this, 0, targetIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, RescueListeningService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val title = when (phase) {
            HubConnectionPhase.READY -> "iTantra · UNO Q Hub READY"
            HubConnectionPhase.EDGE_WIFI_DETECTED,
            HubConnectionPhase.DISCOVERING_HUB,
            HubConnectionPhase.CONNECTING,
            HubConnectionPhase.AUTHENTICATING,
            HubConnectionPhase.REGISTERING_NODE,
            HubConnectionPhase.RECONNECTING -> "iTantra · joining UNO Q Hub"
            HubConnectionPhase.LINK_LOST -> "iTantra Edge Wi-Fi · hub reconnecting"
            HubConnectionPhase.DISCONNECTED ->
                if (emergencyReady) "iTantra · Emergency Ready monitoring" else "iTantra · offline listening active"
        }
        val text = when {
            phase == HubConnectionPhase.READY -> "Connected to iTantra Edge UNO Q hub. Tap Open to communicate."
            emergencyReady -> "Watching for iTantra Edge Wi-Fi while active. Force-stopping app stops monitoring."
            else -> "Keeps your local link available. Tap to open; Stop disconnects."
        }
        return NotificationCompat.Builder(this, "rescue-listening")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Open Hub", open)
            .addAction(0, "Stop", stop)
            .build()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { model.disconnectLink(); stopSelf(); return START_NOT_STICKY }
        // Do not promise automatic reconnection after OS process termination.
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        connectionWakeLock?.let { if (it.isHeld) it.release() }
        if (::player.isInitialized) player.shutdown()
        super.onDestroy()
    }
}
