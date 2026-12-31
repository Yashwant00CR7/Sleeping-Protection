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

        private val dedupLock = Any()
        @Volatile private var lastRingNumber: String? = null
        @Volatile private var lastRingAtMs: Long = 0L
        @Volatile private var lastUnknownRingAtMs: Long = 0L
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == null) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            @Suppress("DEPRECATION")
            var incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            val nowMs = System.currentTimeMillis()
            if (incomingNumber.isNullOrBlank()) {
                val hasCallLog = androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.READ_CALL_LOG
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasCallLog) {
                    val shouldLog = synchronized(dedupLock) {
                        if (nowMs - lastUnknownRingAtMs >= RING_DEDUP_MS) {
                            lastUnknownRingAtMs = nowMs
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldLog) {
                        Log.w(TAG, "Incoming call detected, READ_CALL_LOG denied")
                        SleepDecisionHelper.logInteraction(
                            context,
                            "Unknown number",
                            "call",
                            "number_unavailable",
                            "Grant Call Log permission so Android can display and check incoming numbers."
                        )
                    }
                    return
                }

                // Android 9+ often emits a first RINGING broadcast with a blank number right
                // before the second broadcast carrying the real number. Try CallLog fallback first.
                incomingNumber = lookupRecentCallLogNumber(context)
                if (incomingNumber.isNullOrBlank()) {
                    Log.d(TAG, "First blank RINGING broadcast received; waiting for broadcast with number.")
                    return
                }
            }

            val decision = SleepDecisionHelper.evaluate(context, incomingNumber)
            val displayNumber = decision.normalizedNumber.ifEmpty { incomingNumber }

            // Thread-safe in-memory dedup prevents double-handling across static + dynamic receivers
            val isDuplicate = synchronized(dedupLock) {
                val dup = lastRingNumber != null &&
                    SleepDecisionHelper.matchesPhoneNumber(lastRingNumber!!, displayNumber) &&
                    (nowMs - lastRingAtMs) < RING_DEDUP_MS
                if (!dup) {
                    lastRingNumber = displayNumber
                    lastRingAtMs = nowMs
                }
                dup
            }
            if (isDuplicate) return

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
                val alreadyBypassed = prefs.getBoolean("temp_dnd_bypass", false)
                val prevVol = audioManager.getStreamVolume(AudioManager.STREAM_RING)
                if (!alreadyBypassed) {
                    prefs.edit()
                        .putBoolean("temp_dnd_bypass", true)
                        .putInt(KEY_SAVED_RING_VOLUME, prevVol)
                        .commit()
                }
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
                    .commit()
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
                    .commit()

                // Re-enable DND priority mode (do NOT force RINGER_MODE_SILENT so alarms keep ringing)
                val decision = SleepDecisionHelper.evaluate(context, "")
                if (decision.enabled && decision.sleeping) {
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        try {
                            if (notificationManager.isNotificationPolicyAccessGranted) {
                                notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                                if (savedVol > 0) {
                                    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                    audioManager.setStreamVolume(AudioManager.STREAM_RING, savedVol, 0)
                                }
                                Log.d(TAG, "DND restored to priority mode")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to restore DND", e)
                        }
                    }
                }
            }
        }
    }

    private fun lookupRecentCallLogNumber(context: Context): String? {
        return try {
            val cutoffMs = System.currentTimeMillis() - 15_000L
            val projection = arrayOf(
                android.provider.CallLog.Calls.NUMBER,
                android.provider.CallLog.Calls.DATE,
                android.provider.CallLog.Calls.TYPE,
            )
            val selection = "${android.provider.CallLog.Calls.DATE} >= ?"
            val selectionArgs = arrayOf(cutoffMs.toString())
            val sortOrder = "${android.provider.CallLog.Calls.DATE} DESC"
            context.contentResolver.query(
                android.provider.CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val number = cursor.getString(0)?.trim()
                    if (!number.isNullOrEmpty()) number else null
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "CallLog fallback lookup failed: ${e.message}")
            null
        }
    }
}
