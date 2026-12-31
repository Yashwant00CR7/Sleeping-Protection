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
import java.time.LocalDateTime
import java.time.LocalTime

class SMSInterceptorReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SMSInterceptor"
        private const val CHANNEL_ID = "sms_alerts"
        private const val NOTIFICATION_ID = 1002
        private const val EMERGENCY_WINDOW_MS = SettingsManager.AUTO_REPLY_WINDOW_MS

        private val YES_REGEX = Regex("^\\s*yes\\b[!.,?]*\\s*$", RegexOption.IGNORE_CASE)
        private val NO_REGEX = Regex("^\\s*no\\b[!.,?]*\\s*$", RegexOption.IGNORE_CASE)

        fun isYesReply(body: String): Boolean = YES_REGEX.matches(body)

        fun isNoReply(body: String): Boolean = NO_REGEX.matches(body)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sms = messages[0]
        val sender = sms.originatingAddress ?: return
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }.trim()

        Log.d(TAG, "SMS from $sender: $body")

        val settings = SettingsManager(context)
        val decision = SleepDecisionHelper.evaluate(context, sender)
        val displayNumber = decision.normalizedNumber.ifEmpty { sender }
        val enabled = decision.enabled
        val isSleeping = decision.sleeping

        Log.d(
            TAG,
            "Protection: enabled=$enabled, sleeping=$isSleeping, permanent=${decision.permanentWhitelisted}, temp=${decision.tempWhitelisted}"
        )
        logSmsEvent(context, displayNumber, body, "received")

        if (!enabled) {
            logSmsEvent(context, displayNumber, body, "protection_disabled")
            return
        }

        if (!isSleeping) {
            logSmsEvent(context, displayNumber, body, "outside_sleep_hours")
            return
        }

        val isYes = isYesReply(body)
        val isNo = isNoReply(body)

        if (isYes || isNo) {
            val hasRecentReply = settings.hasRecentAutoReply(displayNumber, EMERGENCY_WINDOW_MS)
            val sleepStart = SleepDecisionHelper.parseTime(settings.getSleepStart(), LocalTime.of(23, 0))
            val sleepEnd = SleepDecisionHelper.parseTime(settings.getSleepEnd(), LocalTime.of(8, 0))
            val endDisplay = SleepDecisionHelper.formatTimeDisplay(sleepEnd)
            val ownerName = settings.getOwnerName()

            if (!hasRecentReply) {
                Log.d(TAG, "YES/NO reply ignored - no recent auto-reply sent to $displayNumber")
                logSmsEvent(context, displayNumber, body, "reply_ignored_no_recent_call")
                return
            }

            if (isYes) {
                val expiresAtMs = SleepDecisionHelper.getCurrentSleepWindowEndMillis(
                    now = LocalDateTime.now(),
                    start = sleepStart,
                    end = sleepEnd,
                )
                settings.addTempAllowlisted(displayNumber, expiresAtMs)
                settings.clearPendingAutoReply(displayNumber)

                val confirmMessage = "You are now allow-listed until $endDisplay. Please call again to reach $ownerName."
                val sent = SmsHelper(context).sendSms(displayNumber, confirmMessage)
                if (sent) {
                    logSmsEvent(context, displayNumber, confirmMessage, "temp_allowlist_confirmed")
                } else {
                    logSmsEvent(context, displayNumber, body, "temp_allowlist_confirm_failed")
                }

                logSmsEvent(context, displayNumber, body, "temp_allowlisted")
                showNotification(
                    context,
                    "Caller Temporarily Allow-Listed",
                    "$displayNumber can call through until $endDisplay"
                )
                safeAbortBroadcast()
                return
            } else {
                settings.clearPendingAutoReply(displayNumber)
                val declineAck = "Okay, $ownerName won't be disturbed. Please try again after $endDisplay."
                val sent = SmsHelper(context).sendSms(displayNumber, declineAck)
                if (sent) {
                    logSmsEvent(context, displayNumber, declineAck, "caller_declined_ack")
                }
                logSmsEvent(context, displayNumber, body, "caller_declined")
                safeAbortBroadcast()
                return
            }
        }

        // Standard SMS received during sleep hours
        logSmsEvent(context, displayNumber, body, "received_during_sleep")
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
