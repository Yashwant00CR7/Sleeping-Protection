package com.sleepapp.anel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Foreground service that manages DND scheduling and monitors sleep hours.
 * This replaces CallScreeningService for devices without Call Screening support.
 */
class SleepDndService : Service() {

    companion object {
        private const val TAG = "SleepDndService"
        private const val CHANNEL_ID = "sleep_dnd_service"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_ENABLE_DND = "com.sleepapp.anel.ENABLE_DND"
        const val ACTION_DISABLE_DND = "com.sleepapp.anel.DISABLE_DND"
        const val ACTION_SCHEDULE_DND = "com.sleepapp.anel.SCHEDULE_DND"

        @Volatile var isRunning: Boolean = false
            private set

        fun createIntent(context: Context, action: String): Intent {
            return Intent(context, SleepDndService::class.java).apply {
                this.action = action
            }
        }
    }

    private var phoneStateReceiver: PhoneStateReceiver? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        try {
            createNotificationChannel()
            startForeground(NOTIFICATION_ID, buildForegroundNotification())
            Log.d(TAG, "SleepDndService started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground service: ${e.message}", e)
            // Don't crash - try to continue without foreground notification
            try {
                // Try with a simpler notification
                val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("Sleep Protection")
                    .setContentText("Running in background")
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()
                startForeground(NOTIFICATION_ID, notification)
            } catch (e2: Exception) {
                Log.e(TAG, "Even simple notification failed: ${e2.message}", e2)
                // Just continue without notification - service will still run
            }
        }
        registerPhoneStateReceiver()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        unregisterPhoneStateReceiver()
        Log.d(TAG, "SleepDndService destroyed")
    }

    private fun registerPhoneStateReceiver() {
        try {
            phoneStateReceiver = PhoneStateReceiver()
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(phoneStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(phoneStateReceiver, filter)
            }
            Log.d(TAG, "Dynamic PhoneStateReceiver registered")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register PhoneStateReceiver dynamically", e)
        }
    }

    private fun unregisterPhoneStateReceiver() {
        try {
            phoneStateReceiver?.let {
                unregisterReceiver(it)
                phoneStateReceiver = null
                Log.d(TAG, "Dynamic PhoneStateReceiver unregistered")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister PhoneStateReceiver", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENABLE_DND -> {
                checkAndUpdateDndState()
                scheduleNextTransitionAlarm()
            }
            ACTION_DISABLE_DND -> {
                cancelDndCheck()
                disableDndMode()
                stopSelf()
            }
            ACTION_SCHEDULE_DND -> {
                checkAndUpdateDndState()
                scheduleNextTransitionAlarm()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?) = null

    private fun enableDndMode() {
        try {
            val notificationManager = getSystemService(NotificationManager::class.java)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Check if DND access was revoked
                if (!notificationManager.isNotificationPolicyAccessGranted) {
                    Log.w(TAG, "DND access has been revoked")
                    updateNotification("DND Access Revoked", "Tap to re-enable Do Not Disturb access")
                    return
                }

                // On Android 6+, we can only enter DND if the user has granted access
                // via ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                val policy = notificationManager.currentInterruptionFilter
                if (policy == NotificationManager.INTERRUPTION_FILTER_NONE) {
                    Log.d(TAG, "DND already enabled")
                } else {
                    // Set to "priority only" which silences calls but allows alarms
                    notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    Log.d(TAG, "DND enabled (INTERRUPTION_FILTER_PRIORITY - alarms still work)")
                }
            }

            // Update notification
            updateNotification("Sleep Protection Active", "Calls silenced during sleep hours")

        } catch (e: SecurityException) {
            Log.e(TAG, "DND access not granted. User must enable it in Settings.", e)
            updateNotification("DND Permission Required", "Tap to enable Do Not Disturb access")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enable DND", e)
        }
    }

    private fun disableDndMode() {
        try {
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            Log.d(TAG, "DND disabled (INTERRUPTION_FILTER_ALL)")
            updateNotification("Sleep Protection Inactive", "Calls will ring normally")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to disable DND", e)
        }
    }

    private fun checkAndUpdateDndState() {
        val settings = SettingsManager(this)
        val enabled = settings.isProtectionEnabled()
        val sleepStart = settings.getSleepStart()
        val sleepEnd = settings.getSleepEnd()

        val now = java.time.LocalTime.now()
        val start = try {
            java.time.LocalTime.parse(sleepStart)
        } catch (e: DateTimeParseException) {
            Log.e(TAG, "Invalid sleep start time: $sleepStart", e)
            java.time.LocalTime.of(23, 0)
        }
        val end = try {
            java.time.LocalTime.parse(sleepEnd)
        } catch (e: DateTimeParseException) {
            Log.e(TAG, "Invalid sleep end time: $sleepEnd", e)
            java.time.LocalTime.of(8, 0)
        }

        val isSleeping = if (start.isBefore(end)) {
            !now.isBefore(start) && now.isBefore(end)
        } else {
            !now.isBefore(start) || now.isBefore(end)
        }

        if (enabled && isSleeping) {
            enableDndMode()
        } else {
            settings.clearTempAllowlist()
            disableDndMode()
            if (enabled) {
                updateNotification("Sleep Protection Scheduled", "Waiting for sleep hours")
            }
        }

        Log.d(TAG, "DND check: enabled=$enabled, sleeping=$isSleeping, now=$now")
    }

    private fun scheduleNextTransitionAlarm() {
        val settings = SettingsManager(this)
        val enabled = settings.isProtectionEnabled()
        if (!enabled) {
            cancelDndCheck()
            return
        }

        val sleepStart = settings.getSleepStart()
        val sleepEnd = settings.getSleepEnd()

        val now = LocalDateTime.now()
        val nowDate = now.toLocalDate()
        val nowTime = now.toLocalTime()

        val start = try {
            LocalTime.parse(sleepStart)
        } catch (e: DateTimeParseException) {
            LocalTime.of(23, 0)
        }
        val end = try {
            LocalTime.parse(sleepEnd)
        } catch (e: DateTimeParseException) {
            LocalTime.of(8, 0)
        }

        val isSleeping = if (start.isBefore(end)) {
            !nowTime.isBefore(start) && nowTime.isBefore(end)
        } else {
            !nowTime.isBefore(start) || nowTime.isBefore(end)
        }

        val nextTransitionDateTime = if (isSleeping) {
            if (nowTime.isBefore(end)) {
                end.atDate(nowDate)
            } else {
                end.atDate(nowDate.plusDays(1))
            }
        } else {
            if (nowTime.isBefore(start)) {
                start.atDate(nowDate)
            } else {
                start.atDate(nowDate.plusDays(1))
            }
        }

        val zonedDateTime = nextTransitionDateTime.atZone(ZoneId.systemDefault())
        val triggerAtMillis = zonedDateTime.toInstant().toEpochMilli()

        val intent = createIntent(this, ACTION_SCHEDULE_DND)
        val pendingIntent = android.app.PendingIntent.getService(
            this,
            0,
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val alarmManager = getSystemService(ALARM_SERVICE) as android.app.AlarmManager

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    android.app.AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                alarmManager.setExact(
                    android.app.AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.set(
                    android.app.AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
            Log.d(TAG, "Scheduled exact DND transition alarm for $nextTransitionDateTime")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException scheduling exact alarm. Falling back to non-exact: ${e.message}")
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(
                        android.app.AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.set(
                        android.app.AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
            } catch (fallbackEx: Exception) {
                Log.e(TAG, "Even fallback scheduling failed", fallbackEx)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule transition alarm", e)
        }
    }

    private fun cancelDndCheck() {
        val pendingIntent = android.app.PendingIntent.getService(
            this,
            0,
            createIntent(this, ACTION_SCHEDULE_DND),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val alarmManager = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
        alarmManager.cancel(pendingIntent)
        Log.d(TAG, "Cancelled DND check")
    }

    fun canAccessDnd(): Boolean {
        val notificationManager = getSystemService(NotificationManager::class.java)
        return notificationManager.isNotificationPolicyAccessGranted
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Sleep Protection Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Manages Do Not Disturb during sleep hours"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sleep Protection Active")
            .setContentText("Calls silenced during sleep hours")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }
}
