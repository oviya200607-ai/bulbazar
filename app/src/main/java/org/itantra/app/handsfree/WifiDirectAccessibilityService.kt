package org.itantra.app.handsfree

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import org.itantra.app.MainActivity

/**
 * Optional OEM compatibility helper. It only navigates Android Settings as far as
 * the Wi-Fi Direct peer page; pairing and app authentication remain with Android
 * and the existing WifiP2pManager/TCP implementation.
 */
class WifiDirectAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastActionAt = 0L
    private var returning = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isAssistPending(this) || returning) return
        if (event?.packageName?.toString() != SETTINGS_PACKAGE) return
        val now = System.currentTimeMillis()
        if (now - lastActionAt < ACTION_DEBOUNCE_MS) return
        val root = rootInActiveWindow ?: return

        val allNodes = root.flatten()
        val visibleLabels = allNodes.mapNotNull { node -> node.label }.map(::normalize)
        val directPageVisible = visibleLabels.any { it == "wi fi direct" || it == "wifi direct" } &&
            visibleLabels.any { label -> DEVICE_PAGE_MARKERS.any(label::contains) }

        if (directPageVisible) {
            scheduleReturnToITantra()
            return
        }

        val directControl = allNodes.firstOrNull { node ->
            val label = normalize(node.label.orEmpty())
            node.isVisibleToUser && node.clickableParent() != null &&
                (label == "wi fi direct" || label == "wifi direct")
        }
        if (directControl != null && clickNode(directControl)) {
            lastActionAt = now
            return
        }

        val navigationControl = allNodes.firstOrNull { node ->
            val label = normalize(node.label.orEmpty())
            node.isVisibleToUser && node.clickableParent() != null && NAVIGATION_LABELS.any { label == it || label.contains(it) }
        }
        if (navigationControl != null && clickNode(navigationControl)) {
            lastActionAt = now
            return
        }

        // Samsung commonly keeps Wi-Fi Direct inside the three-dot overflow menu.
        val overflow = allNodes.firstOrNull { node ->
            val label = normalize(node.label.orEmpty())
            node.isVisibleToUser && node.clickableParent() != null &&
                (label == "more options" || label == "more" || label == "menu")
        }
        if (overflow != null && clickNode(overflow)) lastActionAt = now
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Wi-Fi Direct accessibility helper enabled")
    }

    private fun scheduleReturnToITantra() {
        if (returning) return
        returning = true
        handler.postDelayed({
            markAssistComplete(this)
            val intent = Intent(this, MainActivity::class.java).apply {
                action = ACTION_WIFI_DIRECT_ASSIST_COMPLETE
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            runCatching { startActivity(intent) }
                .onFailure { Log.w(TAG, "Could not return to iTantra after Wi-Fi Direct wake-up", it) }
            returning = false
        }, RADIO_WAKE_SETTLE_MS)
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        val target = node.clickableParent() ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun AccessibilityNodeInfo.clickableParent(): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = this
        repeat(5) {
            val candidate = current ?: return null
            if (candidate.isClickable && candidate.isEnabled) return candidate
            current = candidate.parent
        }
        return null
    }

    private fun AccessibilityNodeInfo.flatten(): List<AccessibilityNodeInfo> = buildList {
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_TREE_DEPTH) return
            add(node)
            repeat(node.childCount) { index -> node.getChild(index)?.let { visit(it, depth + 1) } }
        }
        visit(this@flatten, 0)
    }

    private val AccessibilityNodeInfo.label: String?
        get() = text?.toString()?.takeIf(String::isNotBlank)
            ?: contentDescription?.toString()?.takeIf(String::isNotBlank)

    companion object {
        const val ACTION_WIFI_DIRECT_ASSIST_COMPLETE = "org.itantra.app.action.WIFI_DIRECT_ASSIST_COMPLETE"
        private const val SETTINGS_PACKAGE = "com.android.settings"
        private const val PREFERENCES = "itantra-wifi-direct-assist"
        private const val KEY_PENDING = "pending"
        private const val ACTION_DEBOUNCE_MS = 650L
        private const val RADIO_WAKE_SETTLE_MS = 7_000L
        private const val MAX_TREE_DEPTH = 18
        private const val TAG = "ITantraWifiAssist"
        private val NAVIGATION_LABELS = listOf(
            "advanced",
            "advanced settings",
            "advanced wi fi",
            "more settings",
            "additional settings",
        )
        private val DEVICE_PAGE_MARKERS = listOf(
            "available devices",
            "peer devices",
            "remembered groups",
            "search for devices",
            "device name",
        )

        fun isEnabled(context: Context): Boolean = true

        fun request(context: Context): Boolean {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }

        fun openEnableScreen(context: Context) {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        private fun isAssistPending(context: Context): Boolean =
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_PENDING, false)

        private fun markAssistComplete(context: Context) {
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean(KEY_PENDING, false).apply()
        }

        private fun normalize(value: String): String = value
            .lowercase(Locale.ROOT)
            .replace('-', ' ')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
