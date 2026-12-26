package org.itantra.app

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import org.itantra.app.transport.EdgeHubConfig
import org.itantra.app.transport.HubConnectionPhase
import org.itantra.app.transport.HubConnectionSnapshot

/** Pure launch decision policy derived from Android BAL restrictions (`targetSdk = 35`). */
enum class AutoLaunchOutcome {
    NONE,
    NAVIGATED_IN_FOREGROUND,
    LAUNCHED_ACTIVITY_FROM_BACKGROUND,
    NOTIFICATION_FALLBACK_REQUIRED,
}

object EdgeAutoLaunchPolicy {
    fun decideAction(
        isAppForeground: Boolean,
        sdkInt: Int,
        previousEdgeActive: Boolean,
        currentEdgeActive: Boolean,
        phase: HubConnectionPhase,
        previousPhase: HubConnectionPhase,
    ): EdgeAutoAction {
        if (!currentEdgeActive) return EdgeAutoAction.CLEAR
        val justDetectedEdge = !previousEdgeActive && currentEdgeActive
        val justBecameReady = phase == HubConnectionPhase.READY && previousPhase != HubConnectionPhase.READY
        if (!justDetectedEdge && !justBecameReady) return EdgeAutoAction.NONE

        return when {
            isAppForeground -> EdgeAutoAction.IN_APP_NAVIGATE
            // Android 14+ (API 34+) blocks background activity starts without an explicit privilege;
            // always surface a high-priority notification with an "Open iTantra" action, and only
            // attempt direct background launch on older SDKs where Android permits it.
            sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> EdgeAutoAction.ATTEMPT_LAUNCH_AND_NOTIFY
            else -> EdgeAutoAction.HIGH_PRIORITY_NOTIFICATION_ONLY
        }
    }
}

enum class EdgeAutoAction {
    NONE,
    CLEAR,
    IN_APP_NAVIGATE,
    ATTEMPT_LAUNCH_AND_NOTIFY,
    HIGH_PRIORITY_NOTIFICATION_ONLY,
}

/**
 * Coordinates Android-compliant foreground navigation, permitted background activity launch,
 * and high-priority heads-up notifications when the phone joins "iTantra Edge".
 * Never uses SYSTEM_ALERT_WINDOW overlays, Accessibility clicks, hidden APIs, or root.
 */
class EdgeAutoLauncher(private val context: Context) {
    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "iTantra Edge Hub Auto-Connect",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts when the phone joins ${EdgeHubConfig.DEFAULT_SSID} so you can open iTantra Hub in one tap."
            enableVibration(true)
        }
        notificationManager.createNotificationChannel(channel)
    }

    fun buildOpenHubIntent(): Intent =
        Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_OPEN_EDGE_HUB
            putExtra(EXTRA_ENTRY_SOURCE, "edge-wifi-auto")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
        }

    fun handleTransition(
        isAppForeground: Boolean,
        previousEdgeActive: Boolean,
        currentEdgeActive: Boolean,
        snapshot: HubConnectionSnapshot,
        previousPhase: HubConnectionPhase,
        onNavigateForeground: () -> Unit,
    ): AutoLaunchOutcome {
        val action = EdgeAutoLaunchPolicy.decideAction(
            isAppForeground = isAppForeground,
            sdkInt = Build.VERSION.SDK_INT,
            previousEdgeActive = previousEdgeActive,
            currentEdgeActive = currentEdgeActive,
            phase = snapshot.phase,
            previousPhase = previousPhase,
        )
        return when (action) {
            EdgeAutoAction.NONE -> AutoLaunchOutcome.NONE
            EdgeAutoAction.CLEAR -> {
                notificationManager.cancel(NOTIFICATION_ID)
                AutoLaunchOutcome.NONE
            }
            EdgeAutoAction.IN_APP_NAVIGATE -> {
                notificationManager.cancel(NOTIFICATION_ID)
                onNavigateForeground()
                AutoLaunchOutcome.NAVIGATED_IN_FOREGROUND
            }
            EdgeAutoAction.ATTEMPT_LAUNCH_AND_NOTIFY -> {
                showHighPriorityNotification(snapshot)
                val attempted = attemptPermittedBackgroundLaunch()
                if (attempted) AutoLaunchOutcome.LAUNCHED_ACTIVITY_FROM_BACKGROUND
                else AutoLaunchOutcome.NOTIFICATION_FALLBACK_REQUIRED
            }
            EdgeAutoAction.HIGH_PRIORITY_NOTIFICATION_ONLY -> {
                showHighPriorityNotification(snapshot)
                AutoLaunchOutcome.NOTIFICATION_FALLBACK_REQUIRED
            }
        }
    }

    fun clearNotification() {
        notificationManager.cancel(NOTIFICATION_ID)
    }

    private fun attemptPermittedBackgroundLaunch(): Boolean {
        if (!hasRunningForegroundProcess()) return false
        return runCatching {
            appContext.startActivity(buildOpenHubIntent())
            Log.i(TAG, "Started MainActivity cleanly for iTantra Edge")
            true
        }.getOrElse { error ->
            Log.i(TAG, "OS blocked background launch (${error.message}); high-priority notification shown instead")
            false
        }
    }

    private fun hasRunningForegroundProcess(): Boolean {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val pid = android.os.Process.myPid()
        val info = am.runningAppProcesses?.firstOrNull { it.pid == pid } ?: return false
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    }

    private fun showHighPriorityNotification(snapshot: HubConnectionSnapshot) {
        ensureChannel()
        val openPending = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID,
            buildOpenHubIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (snapshot.phase == HubConnectionPhase.READY) {
            "iTantra Edge · Rescue Team Ready"
        } else {
            "Connected to ${snapshot.wifiSsid ?: EdgeHubConfig.OFFLINE_HOTSPOT_SSID} Wi-Fi"
        }
        val body = if (snapshot.phase == HubConnectionPhase.READY) {
            "UNO Q Hub connected · Tap to open Rescue Team chat."
        } else {
            "${snapshot.detail} · Tap to open Rescue Team chat."
        }
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Open iTantra", openPending)
            .build()
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }.onFailure { error ->
            Log.w(TAG, "Unable to show iTantra Edge notification: ${error.message}")
        }
    }

    companion object {
        private const val TAG = "iTantraAutoLaunch"
        private const val CHANNEL_ID = "edge-hub-alert"
        private const val NOTIFICATION_ID = 7309
        const val ACTION_OPEN_EDGE_HUB = "org.itantra.app.action.OPEN_EDGE_HUB"
        const val EXTRA_ENTRY_SOURCE = "edge-entry-source"
    }
}
