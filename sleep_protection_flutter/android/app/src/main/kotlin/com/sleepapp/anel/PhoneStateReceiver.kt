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
        private const val RING_DEDUP_MS = 2_500L
        private const val PREFS_NAME = "settings_prefs"
        private const val KEY_SAVED_RING_VOLUME = "saved_ring_volume"
        private const val KEY_LAST_RING_NUMBER = "last_ring_number"
        private const val KEY_LAST_RING_AT = "last_ring_at"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == null) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            @Suppress("DEPRECATION")
            val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (incomingNumber.isNullOrBlank()) {
                Log.w(TAG, "Incoming call detected, but number was not available")
                // Deduplicate rapid blank broadcasts (Android 9+ emits twice)
                val nowMs = System.currentTimeMillis()
                val lastAt = prefs.getLong("last_unknown_ring_at", 0L)
                if (nowMs - lastAt >= RING_DEDUP_MS) {
                    prefs.edit().putLong("last_unknown_ring_at", nowMs).apply()
                    SleepDecisionHelper.logInteraction(
                        context,
                        "Unknown number",
                        "call",
                        "number_unavailable",
                        "Grant Phone and Call Log permissions so Android can expose incoming numbers."
                    )
                }
                return
            }

            val decision = SleepDecisionHelper.evaluate(context, incomingNumber)
            val displayNumber = decision.normalizedNumber.ifEmpty { incomingNumber }

            // Deduplicate identical RINGING broadcasts (static + dynamic receiver / dual emissions)
            val nowMs = System.currentTimeMillis()
            val lastRingNum = prefs.getString(KEY_LAST_RING_NUMBER, null)
            val lastRingAt = prefs.getLong(KEY_LAST_RING_AT, 0L)
            if (lastRingNum != null &&
                SleepDecisionHelper.matchesPhoneNumber(lastRingNum, displayNumber) &&
                (nowMs - lastRingAt) < RING_DEDUP_MS
            ) {
                return
            }
            prefs.edit()
                .putString(KEY_LAST_RING_NUMBER, displayNumber)
                .putLong(KEY_LAST_RING_AT, nowMs)
                .apply()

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
                Log.d(TAG, "Allowed caller $displayNumber ($allowType). Bypassing DND and ensuring audible ringer.")
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val prevVol = audioManager.getStreamVolume(AudioManager.STREAM_RING)
                prefs.edit()
                    .putBoolean("temp_dnd_bypass", true)
                    .putInt(KEY_SAVED_RING_VOLUME, prevVol)
                    .apply()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        if (notificationManager.isNotificationPolicyAccessGranted) {
                            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        }
                        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                        if (prevVol == 0) {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_RING)
                            val targetVol = (maxVol * 0.7).toInt().coerceAtLeast(1)
                            audioManager.setStreamVolume(AudioManager.STREAM_RING, targetVol, 0)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to bypass DND for whitelisted caller", e)
                    }
                }
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", allowType)
                return
            }

            val lastReplyKey = "last_call_reply_$displayNumber"
            if (nowMs - prefs.getLong(lastReplyKey, 0L) < AUTO_REPLY_COOLDOWN_MS) {
                SleepDecisionHelper.logInteraction(context, displayNumber, "call", "auto_reply_cooldown")
                return
            }

            val settings = SettingsManager(context)
            val ownerName = settings.getOwnerName()
            // Keep <= 160 chars so it sends as 1 single reliable GSM SMS segment
            val autoReply = "$ownerName's bot: He is sleeping right now. Still want to call? " +
                "Reply YES to be allow-listed for this sleep window, or NO."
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
                    "Could not queue SMS. Check SEND_SMS permission and SIM state."
                )
            }
        } else if (state == TelephonyManager.EXTRA_STATE_IDLE || state == TelephonyManager.EXTRA_STATE_OFFHOOK) {
            val wasBypassed = prefs.getBoolean("temp_dnd_bypass", false)
            if (wasBypassed) {
                Log.d(TAG, "Call ended/answered. Restoring DND state.")
                val savedVol = prefs.getInt(KEY_SAVED_RING_VOLUME, -1)
                prefs.edit()
                    .putBoolean("temp_dnd_bypass", false)
                    .remove(KEY_SAVED_RING_VOLUME)
                    .apply()

                // Re-enable DND if protection is still enabled and we are in sleep hours
                val decision = SleepDecisionHelper.evaluate(context, "")
                if (decision.enabled && decision.sleeping) {
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        try {
                            if (notificationManager.isNotificationPolicyAccessGranted) {
                                notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                if (savedVol >= 0) {
                                    audioManager.setStreamVolume(AudioManager.STREAM_RING, savedVol, 0)
                                }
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
