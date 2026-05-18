package com.sleepapp.anel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootCompletedReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootCompleted"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.d(TAG, "Device booted, checking if protection should be active")

            val settings = SettingsManager(context)
            val enabled = settings.isProtectionEnabled()

            if (enabled) {
                // Always start service when protection is enabled - the service will handle sleep window check
                Log.d(TAG, "Protection enabled, starting DND service")
                val serviceIntent = SleepDndService.createIntent(context, SleepDndService.ACTION_ENABLE_DND)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
        }
    }
}
