package com.sleepapp.anel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.LocalTime
import java.time.format.DateTimeParseException

class SMSInterceptorReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SMSInterceptor"
        private const val CHANNEL_ID = "sms_alerts"
        private const val NOTIFICATION_ID = 1002
        private const val PREFS_NAME = "settings_prefs"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_SLEEP_START = "sleep_start"
        private const val KEY_SLEEP_END = "sleep_end"
        private const val KEY_PROTECTION_ENABLED = "protection_enabled"
        private const val KEY_LAST_AUTO_REPLY = "last_auto_reply"
        private const val KEY_LAST_AUTO_REPLY_TIME = "last_auto_reply_time"

        private const val AUTO_REPLY_COOLDOWN_MS = 300_000L // 5 minutes
        private const val EMERGENCY_WINDOW_MS = 3_600_000L // 1 hour - EMERGENCY only valid within 1 hour of auto-reply


        private fun isWithinSleepWindow(now: LocalTime, start: LocalTime, end: LocalTime): Boolean {
            return if (start.isBefore(end)) {
                !now.isBefore(start) && now.isBefore(end)
            } else {
                !now.isBefore(start) || now.isBefore(end)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sms = messages[0]
        val sender = sms.originatingAddress ?: return
        val body = sms.messageBody ?: ""

        Log.d(TAG, "SMS from $sender: $body")

        // Read settings synchronously
        val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_PROTECTION_ENABLED, false)
        val sleepStartStr = prefs.getString(KEY_SLEEP_START, "23:00") ?: "23:00"
        val sleepEndStr = prefs.getString(KEY_SLEEP_END, "08:00") ?: "08:00"
        val whitelistStr = prefs.getString(KEY_WHITELIST, "[]") ?: "[]"
        val whitelist = try {
            val jsonArray = org.json.JSONArray(whitelistStr)
            (0 until jsonArray.length()).map { jsonArray.getString(it) }
        } catch (e: Exception) {
            // Fallback for old pipe-delimited format
            if (whitelistStr.isEmpty()) emptyList() else whitelistStr.split("|").filter { it.isNotEmpty() }
        }

        val isWhitelisted = whitelist.any { SleepDecisionHelper.matchesPhoneNumber(sender, it) }
        val now = LocalTime.now()
        val sleepStart = parseTime(sleepStartStr, LocalTime.of(23, 0))
        val sleepEnd = parseTime(sleepEndStr, LocalTime.of(8, 0))
        val isSleeping = isWithinSleepWindow(now, sleepStart, sleepEnd)

        Log.d(TAG, "Protection: enabled=$enabled, sleeping=$isSleeping, whitelisted=$isWhitelisted")
        logSmsEvent(context, sender, body, "received")

        // Handle EMERGENCY keyword - must be whitelisted AND recently auto-replied
        if (body.contains("EMERGENCY", ignoreCase = true)) {
            Log.d(TAG, "EMERGENCY keyword detected from $sender")

            // Check if sender was recently auto-replied (within last hour)
            val lastAutoReply = prefs.getString(KEY_LAST_AUTO_REPLY, null)
            val lastAutoReplyTime = prefs.getLong(KEY_LAST_AUTO_REPLY_TIME, 0L)
            val nowMs = System.currentTimeMillis()
            val isRecentContact = lastAutoReply != null &&
                    SleepDecisionHelper.matchesPhoneNumber(sender, lastAutoReply) &&
                    (nowMs - lastAutoReplyTime) < EMERGENCY_WINDOW_MS

            if (isWhitelisted && isRecentContact) {
                Log.d(TAG, "Emergency override triggered - whitelisted AND recent contact")
                val ringerHelper = RingerHelper(context)
                ringerHelper.restoreRinger(120)
                logSmsEvent(context, sender, body, "emergency_override")
                showNotification(context, "Emergency Override Active", "Calls allowed for 2 minutes")
            } else if (isWhitelisted && !isRecentContact) {
                Log.d(TAG, "EMERGENCY ignored - whitelisted but not recently contacted")
                logSmsEvent(context, sender, body, "emergency_ignored_not_recent")
            } else {
                Log.d(TAG, "EMERGENCY ignored - sender not in whitelist: $sender")
                logSmsEvent(context, sender, body, "emergency_ignored_not_whitelisted")
            }
            // Still abort to prevent auto-reply loop
            safeAbortBroadcast()
            Log.d(TAG, "Broadcast aborted (EMERGENCY)")
            return
        }

        // Log status and let standard SMS pass through normally without auto-reply
        if (enabled && isSleeping) {
            logSmsEvent(context, sender, body, "received_during_sleep")
        } else if (!enabled) {
            logSmsEvent(context, sender, body, "protection_disabled")
        } else {
            logSmsEvent(context, sender, body, "outside_sleep_hours")
        }
    }

    private fun parseTime(value: String, fallback: LocalTime): LocalTime {
        return try {
            LocalTime.parse(value)
        } catch (e: DateTimeParseException) {
            Log.e(TAG, "Invalid sleep schedule time: $value", e)
            fallback
        }
    }

    private fun safeAbortBroadcast() {
        try {
            abortBroadcast()
        } catch (e: Exception) {
            Log.d(TAG, "SMS broadcast could not be aborted on this Android version")
        }
    }

    private fun logSmsEvent(
        context: Context,
        callerId: String,
        body: String,
        event: String
    ) {
        try {
            val log = InteractionLog(context)
            log.addEntry(
                InteractionLog.LogEntry(
                    timestamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    callerId = callerId,
                    eventType = "sms",
                    decision = event,
                    message = body
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log SMS", e)
        }
    }

    private fun showNotification(context: Context, title: String, text: String) {
        createNotificationChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, "android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED) {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.notify(NOTIFICATION_ID, notification)
            }
        } else {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Sleep Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts for SMS auto-replies and emergency overrides"
                setShowBadge(true)
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun cleanupOldCooldownKeys(prefs: SharedPreferences) {
        val nowMs = System.currentTimeMillis()
        val editor = prefs.edit()
        var removedCount = 0
        prefs.all.keys
            .filter { it.startsWith("last_reply_") && nowMs - prefs.getLong(it, 0L) > 86400000L }
            .forEach {
                editor.remove(it)
                removedCount++
            }
        if (removedCount > 0) {
            Log.d(TAG, "Cleaned up $removedCount old cooldown keys")
        }
        editor.apply()
    }
}
