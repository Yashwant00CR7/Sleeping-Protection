package com.sleepapp.anel

import android.content.Context
import android.media.AudioManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RingerHelper(private val context: Context) {

    companion object {
        private const val TAG = "RingerHelper"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var currentRingerModeBeforeSilence: Int? = null

    fun silenceRinger() {
        try {
            currentRingerModeBeforeSilence = audioManager.ringerMode
            audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
            Log.d(TAG, "Ringer silenced")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to silence ringer", e)
        }
    }

    fun restoreRinger(durationSec: Int = 120) {
        try {
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
            Log.d(TAG, "Ringer restored (normal mode)")

            // If duration > 0, schedule re-silence after that time
            if (durationSec > 0) {
                scheduleReSilence(durationSec * 1000L)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore ringer", e)
        }
    }

    private fun scheduleReSilence(delayMillis: Long) {
        CoroutineScope(Dispatchers.Default).launch {
            try {
                delay(delayMillis)

                // Only re-silence if the protection is still enabled, service is running, and we are within sleep window
                val decision = SleepDecisionHelper.evaluate(context, "")
                if (!decision.enabled || !decision.sleeping || !SleepDndService.isRunning) {
                    Log.d(TAG, "Protection toggled off, outside sleep window, or service stopped. Skipping re-silence.")
                    return@launch
                }

                // Only re-silence if the ringer is still normal (user didn't manually change it)
                if (audioManager.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                    audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                    Log.d(TAG, "Ringer re-silenced after $delayMillis ms")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to schedule re-silence", e)
            }
        }
    }

    fun isSilent(): Boolean {
        return audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT
    }
}
