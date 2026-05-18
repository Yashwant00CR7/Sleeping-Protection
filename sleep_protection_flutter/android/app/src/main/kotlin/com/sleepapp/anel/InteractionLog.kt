package com.sleepapp.anel

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

class InteractionLog(private val context: Context) {

    companion object {
        private const val MAX_LOG_ENTRIES = 100
        private const val PREFS_NAME = "interaction_log_prefs"
        private const val KEY_LOG_JSON = "log_json"
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    data class LogEntry(
        val timestamp: String,
        val callerId: String,
        val eventType: String,
        val decision: String,
        val message: String?
    ) {
        fun toJsonObject(): JSONObject {
            return JSONObject().apply {
                put("timestamp", timestamp)
                put("callerId", callerId)
                put("eventType", eventType)
                put("decision", decision)
                put("message", message)
            }
        }
    }

    fun getLog(): List<LogEntry> {
        val json = prefs.getString(KEY_LOG_JSON, "[]") ?: "[]"
        return parseLogJson(json)
    }

    fun addEntry(entry: LogEntry) {
        val currentJson = prefs.getString(KEY_LOG_JSON, "[]") ?: "[]"
        val currentList = parseLogJson(currentJson).toMutableList()
        currentList.add(0, entry)
        if (currentList.size > MAX_LOG_ENTRIES) {
            currentList.subList(MAX_LOG_ENTRIES, currentList.size).clear()
        }
        prefs.edit().putString(KEY_LOG_JSON, serializeLogJson(currentList)).apply()
    }

    fun clearLog() {
        prefs.edit().putString(KEY_LOG_JSON, "[]").apply()
    }

    private fun parseLogJson(json: String): List<LogEntry> {
        return try {
            val entries = mutableListOf<LogEntry>()
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                entries.add(
                    LogEntry(
                        timestamp = obj.optString("timestamp"),
                        callerId = obj.optString("callerId"),
                        eventType = obj.optString("eventType"),
                        decision = obj.optString("decision"),
                        message = if (obj.isNull("message")) null else obj.optString("message")
                    )
                )
            }
            entries
        } catch (e: Exception) {
            Log.e("InteractionLog", "Failed to parse log", e)
            emptyList()
        }
    }

    private fun serializeLogJson(entries: List<LogEntry>): String {
        val array = JSONArray()
        entries.forEach { array.put(it.toJsonObject()) }
        return array.toString()
    }
}
