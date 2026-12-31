package com.sleepapp.anel

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * Synchronous single source of truth for enabling/disabling system DND
 * so toggling protection OFF never leaves system DND stuck ON.
 */
object DndHelper {
    private const val TAG = "DndHelper"
    private const val PREFS_NAME = "settings_prefs"
    private const val KEY_TEMP_BYPASS = "temp_dnd_bypass"
    private const val KEY_SAVED_RING_VOLUME = "saved_ring_volume"

    fun isSystemDndActive(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    fun disableDndNow(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedVol = prefs.getInt(KEY_SAVED_RING_VOLUME, -1)
        prefs.edit()
            .putBoolean(KEY_TEMP_BYPASS, false)
            .remove(KEY_SAVED_RING_VOLUME)
            .commit()

        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (savedVol > 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_RING, savedVol, 0)
                }
                if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) {
                    audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                }
                Log.d(TAG, "System DND disabled synchronously (INTERRUPTION_FILTER_ALL)")
                true
            } else {
                Log.w(TAG, "Cannot disable DND: notification policy access not granted")
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to disable system DND", e)
            false
        }
    }

    fun enablePriorityDndIfAllowed(context: Context): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                Log.d(TAG, "System DND enabled (INTERRUPTION_FILTER_PRIORITY)")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enable priority DND", e)
            false
        }
    }
}
