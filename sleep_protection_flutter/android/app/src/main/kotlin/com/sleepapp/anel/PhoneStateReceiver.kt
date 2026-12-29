package com.sleepapp.anel

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log

class PhoneStateReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "PhoneStateReceiver"
        private const val AUTO_REPLY_COOLDOWN_MS = 300_000L
        private const val PREFS_NAME = "settings_prefs"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == null) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (incomingNumber.isNullOrBlank()) {
                Log.w(TAG, "Incoming call detected, but number was not available")
                SleepDecisionHelper.logInteraction(
                    context,
                    "Unknown number",
                    "call",
                    "number_unavailable",
                    "Grant Phone and Call Log permissions so Android can expose incoming numbers."
                )
                return
            }

            val decision = SleepDecisionHelper.evaluate(context, incomingNumber)
            val displayNumber = decision.normalizedNumber.ifEmpty { incomingNumber }

            Log.d(
                TAG,
                "Call from $displayNumber: enabled=${decision.enabled}, sleeping=${decision.sleeping}, whitelisted=${decision.whitelisted}"
            )

            if (!decision.enabled) {
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", "protection_disabled")
                return
            }

            if (!decision.sleeping) {
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", "outside_sleep_hours")
                return
            }

            if (decision.whitelisted) {
                val allowType = if (decision.tempWhitelisted) "temp_allowlisted_allowed" else "whitelisted_allowed"
                Log.d(TAG, "Allowed caller $displayNumber ($allowType). Temporarily bypassing DND to allow call.")
                prefs.edit().putBoolean("temp_dnd_bypass", true).apply()
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        if (notificationManager.isNotificationPolicyAccessGranted) {
                            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        }
                        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to bypass DND for whitelisted caller", e)
                    }
                }
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", allowType)
                return
            }

            val lastReplyKey = "last_call_reply_$displayNumber"
            val nowMs = System.currentTimeMillis()
            if (nowMs - prefs.getLong(lastReplyKey, 0L) < AUTO_REPLY_COOLDOWN_MS) {
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", "auto_reply_cooldown")
                return
            }

            val settings = SettingsManager(context)
            val ownerName = settings.getOwnerName()
            val autoReply = "$ownerName's bot says that he is sleeping, this is his sleep time. " +
                "Do you still want to call him? Reply YES to be allow-listed for this sleep window " +
                "so your next call can reach him, or reply NO."
            val sent = SmsHelper(context).sendSms(displayNumber, autoReply)

            if (sent) {
                settings.recordAutoReplySent(displayNumber, nowMs)
                prefs.edit()
                    .putLong(lastReplyKey, nowMs)
                    .putString("last_auto_reply", displayNumber)
                    .putLong("last_auto_reply_time", nowMs)
                    .apply()
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", "auto_reply_sent", autoReply)
            } else {
                SleepDecisionHelper.logInteraction(
                    context,
                    displayNumber,
                    "call",
                    "auto_reply_failed",
                    "Could not send SMS. Check SMS permission, SIM state, and default SMS support."
                )
            }
        } else if (state == TelephonyManager.EXTRA_STATE_IDLE || state == TelephonyManager.EXTRA_STATE_OFFHOOK) {
            val wasBypassed = prefs.getBoolean("temp_dnd_bypass", false)
            if (wasBypassed) {
                Log.d(TAG, "Call ended/answered. Restoring DND state.")
                prefs.edit().putBoolean("temp_dnd_bypass", false).apply()

                // Re-enable DND if protection is still enabled and we are in sleep hours
                val decision = SleepDecisionHelper.evaluate(context, "")
                if (decision.enabled && decision.sleeping && SleepDndService.isRunning) {
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        try {
                            if (notificationManager.isNotificationPolicyAccessGranted) {
                                notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                                Log.d(TAG, "DND restored to priority silence")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to restore DND", e)
                        }
                    }
                }
            }
        }
    }
}
