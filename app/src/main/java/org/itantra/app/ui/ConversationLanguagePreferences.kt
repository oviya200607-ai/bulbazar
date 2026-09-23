package org.itantra.app.ui

import android.content.SharedPreferences

/** Explicit user choices take precedence over the peer's advertised default. */
internal class ConversationLanguagePreferences(private val preferences: SharedPreferences) {
    private fun key(peer: String?, field: String) = "${peer ?: "*group*"}:$field"
    fun source(peer: String?, fallback: String) = preferences.getString(key(peer, "source"), fallback) ?: fallback
    fun target(peer: String?, fallback: String) = preferences.getString(key(peer, "target"), fallback) ?: fallback
    fun saveSource(peer: String?, code: String) { preferences.edit().putString(key(peer, "source"), code).apply() }
    fun saveTarget(peer: String?, code: String) { preferences.edit().putString(key(peer, "target"), code).apply() }
}
