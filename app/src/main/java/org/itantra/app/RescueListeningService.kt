package org.itantra.app

import android.app.*
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.itantra.app.speech.OfflineSpeechPlayer
import org.itantra.app.model.CallNotificationPolicy

/** Keeps the existing offline link and speech consumer alive after task dismissal. */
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
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, RescueListeningService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(7301, NotificationCompat.Builder(this, "rescue-listening")
            .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("iTantra · offline listening active")
            .setContentText("Keeps your local link available. Tap to open; Stop disconnects.")
            .setContentIntent(open).setOngoing(true).addAction(0, "Stop", stop).build())
        player = OfflineSpeechPlayer(this, model::updateTtsState)
        connectionWakeLock = getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "iTantra:connected-listener").apply { setReferenceCounted(false) }
        scope.launch {
            while (isActive) {
                val lock = connectionWakeLock
                if (model.uiState.value.appHandshakeComplete) lock?.acquire(60_000L)
                else if (lock?.isHeld == true) lock.release()
                delay(30_000L)
            }
        }
        scope.launch {
            model.uiState.map { it.appHandshakeComplete to it.listeningLanguage.code }.distinctUntilChanged()
                .collect { (connected, language) -> if (connected) player.prewarm(language) }
        }
        scope.launch {
            model.uiState.map { it.phoneCall.phase }.distinctUntilChanged().collect { phase ->
                if (!CallNotificationPolicy.showMessageAlerts(phase)) manager.cancel(7302)
            }
        }
        scope.launch {
            model.speechRequests.collect { request ->
                // No message content is exposed on the lock screen by default.
                if (CallNotificationPolicy.showMessageAlerts(model.uiState.value.phoneCall.phase)) {
                    runCatching { manager.notify(7302, NotificationCompat.Builder(this@RescueListeningService, "rescue-messages")
                    .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("New iTantra message")
                    .setContentText("Open your rescue conversation")
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open)
                    .setAutoCancel(true).build()) }
                }
                // Only the notification is suppressed. Incoming speech still plays.
                player.speak(request.text, request.languageCode, request.emergency, request.stctsProsody, request.messageId, request.playbackSpeed)
            }
        }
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
