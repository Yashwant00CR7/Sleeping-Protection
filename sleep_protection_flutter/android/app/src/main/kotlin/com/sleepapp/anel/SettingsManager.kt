package com.sleepapp.anel

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

private const val PREFS_NAME = "settings_prefs"

class SettingsManager(private val context: Context) {

    companion object {
        private const val KEY_SLEEP_START = "sleep_start"
        private const val KEY_SLEEP_END = "sleep_end"
        private const val KEY_PROTECTION_ENABLED = "protection_enabled"
        private const val KEY_WHITELIST = "whitelist"
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getSleepStart(): String = prefs.getString(KEY_SLEEP_START, "23:00") ?: "23:00"

    fun getSleepEnd(): String = prefs.getString(KEY_SLEEP_END, "08:00") ?: "08:00"

    fun isProtectionEnabled(): Boolean = prefs.getBoolean(KEY_PROTECTION_ENABLED, false)

    fun getWhitelist(): Set<String> {
        val raw = prefs.getString(KEY_WHITELIST, null) ?: return emptySet()
        return try {
            val jsonArray = JSONArray(raw)
            val result = mutableSetOf<String>()
            for (i in 0 until jsonArray.length()) {
                result.add(jsonArray.getString(i))
            }
            result
        } catch (e: Exception) {
            // Fallback for old pipe-delimited format
            raw.split("|").filter { it.isNotEmpty() }.toSet()
        }
    }

    private fun saveWhitelist(whitelist: Set<String>) {
        val jsonArray = JSONArray()
        whitelist.forEach { jsonArray.put(it) }
        prefs.edit().putString(KEY_WHITELIST, jsonArray.toString()).apply()
    }

    fun setSleepStart(time: String) {
        prefs.edit().putString(KEY_SLEEP_START, time).apply()
    }

    fun setSleepEnd(time: String) {
        prefs.edit().putString(KEY_SLEEP_END, time).apply()
    }

    fun setProtectionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PROTECTION_ENABLED, enabled).apply()
    }

    fun addToWhitelist(phoneNumber: String) {
        val current = getWhitelist().toMutableSet()
        current.add(phoneNumber)
        saveWhitelist(current)
    }

    fun removeFromWhitelist(phoneNumber: String) {
        val current = getWhitelist().toMutableSet()
        current.remove(phoneNumber)
        saveWhitelist(current)
    }

    fun clearWhitelist() {
        prefs.edit().putString(KEY_WHITELIST, "[]").apply()
    }
}