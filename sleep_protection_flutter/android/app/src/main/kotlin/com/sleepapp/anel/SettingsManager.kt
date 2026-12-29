package com.sleepapp.anel

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

private const val PREFS_NAME = "settings_prefs"

class SettingsManager(private val context: Context) {

    companion object {
        private const val KEY_SLEEP_START = "sleep_start"
        private const val KEY_SLEEP_END = "sleep_end"
        private const val KEY_PROTECTION_ENABLED = "protection_enabled"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_PENDING_AUTO_REPLIES = "pending_auto_replies"
        private const val KEY_TEMP_ALLOWLIST = "temp_allowlist"
        private const val KEY_OWNER_NAME = "owner_name"
        const val DEFAULT_OWNER_NAME = "Eshaan"
        const val AUTO_REPLY_WINDOW_MS = 3_600_000L // 1 hour
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getSleepStart(): String = prefs.getString(KEY_SLEEP_START, "23:00") ?: "23:00"

    fun getSleepEnd(): String = prefs.getString(KEY_SLEEP_END, "08:00") ?: "08:00"

    fun isProtectionEnabled(): Boolean = prefs.getBoolean(KEY_PROTECTION_ENABLED, false)

    fun getOwnerName(): String {
        val name = prefs.getString(KEY_OWNER_NAME, DEFAULT_OWNER_NAME)?.trim()
        return if (name.isNullOrEmpty()) DEFAULT_OWNER_NAME else name
    }

    fun setOwnerName(name: String) {
        val cleaned = name.trim().ifEmpty { DEFAULT_OWNER_NAME }
        prefs.edit().putString(KEY_OWNER_NAME, cleaned).apply()
    }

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

    // --- Per-caller pending auto-reply tracking (for YES/NO reply verification) ---

    private fun readLongMap(key: String): MutableMap<String, Long> {
        val raw = prefs.getString(key, null) ?: return mutableMapOf()
        return try {
            val json = JSONObject(raw)
            val map = mutableMapOf<String, Long>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = json.optLong(k, 0L)
            }
            map
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    private fun writeLongMap(key: String, map: Map<String, Long>) {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        prefs.edit().putString(key, json.toString()).apply()
    }

    fun recordAutoReplySent(phoneNumber: String, timestampMs: Long = System.currentTimeMillis()) {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val map = readLongMap(KEY_PENDING_AUTO_REPLIES)
        // Prune expired entries while updating
        map.entries.removeIf { timestampMs - it.value > AUTO_REPLY_WINDOW_MS }
        // Remove any prior matching key to avoid duplicates across formatting differences
        map.entries.removeIf { SleepDecisionHelper.matchesPhoneNumber(it.key, normalized) }
        map[normalized] = timestampMs
        writeLongMap(KEY_PENDING_AUTO_REPLIES, map)
    }

    fun hasRecentAutoReply(
        phoneNumber: String,
        windowMs: Long = AUTO_REPLY_WINDOW_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val map = readLongMap(KEY_PENDING_AUTO_REPLIES)
        val beforeSize = map.size
        map.entries.removeIf { nowMs - it.value > windowMs }
        if (map.size != beforeSize) {
            writeLongMap(KEY_PENDING_AUTO_REPLIES, map)
        }
        return map.entries.any { (number, sentAtMs) ->
            SleepDecisionHelper.matchesPhoneNumber(normalized, number) && (nowMs - sentAtMs) <= windowMs
        }
    }

    fun clearPendingAutoReply(phoneNumber: String) {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val map = readLongMap(KEY_PENDING_AUTO_REPLIES)
        val removed = map.entries.removeIf { SleepDecisionHelper.matchesPhoneNumber(it.key, normalized) }
        if (removed) {
            writeLongMap(KEY_PENDING_AUTO_REPLIES, map)
        }
    }

    // --- Temporary allow-list (expires at end of current sleep window) ---

    fun getTempAllowlist(nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val map = readLongMap(KEY_TEMP_ALLOWLIST)
        val beforeSize = map.size
        map.entries.removeIf { it.value <= nowMs }
        if (map.size != beforeSize) {
            writeLongMap(KEY_TEMP_ALLOWLIST, map)
        }
        return map
    }

    fun addTempAllowlisted(phoneNumber: String, expiresAtMs: Long) {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val map = getTempAllowlist().toMutableMap()
        map.entries.removeIf { SleepDecisionHelper.matchesPhoneNumber(it.key, normalized) }
        map[normalized] = expiresAtMs
        writeLongMap(KEY_TEMP_ALLOWLIST, map)
    }

    fun removeTempAllowlisted(phoneNumber: String) {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val map = readLongMap(KEY_TEMP_ALLOWLIST)
        val removed = map.entries.removeIf {
            it.key == phoneNumber || SleepDecisionHelper.matchesPhoneNumber(it.key, normalized)
        }
        if (removed) {
            writeLongMap(KEY_TEMP_ALLOWLIST, map)
        }
    }

    fun isTempAllowlisted(phoneNumber: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val normalized = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber }
        val active = getTempAllowlist(nowMs)
        return active.keys.any { SleepDecisionHelper.matchesPhoneNumber(normalized, it) }
    }

    fun clearTempAllowlist() {
        prefs.edit().putString(KEY_TEMP_ALLOWLIST, "{}").apply()
    }
}