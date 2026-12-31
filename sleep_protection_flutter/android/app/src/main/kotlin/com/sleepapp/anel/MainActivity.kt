package com.sleepapp.anel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.content.Context
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.sleepapp.anel/bridge"
    private val REQUEST_CODE_PICK_CONTACT = 2001
    private var pickContactResult: MethodChannel.Result? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        createNotificationChannels()

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getSettings" -> {
                    try {
                        val settingsManager = SettingsManager(this)
                        val settings = mapOf(
                            "protectionEnabled" to settingsManager.isProtectionEnabled(),
                            "sleepStart" to settingsManager.getSleepStart(),
                            "sleepEnd" to settingsManager.getSleepEnd(),
                            "whitelist" to settingsManager.getWhitelist().toList(),
                            "tempAllowlist" to settingsManager.getTempAllowlist().keys.toList(),
                            "ownerName" to settingsManager.getOwnerName(),
                        )
                        result.success(settings)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "setProtectionEnabled" -> {
                    try {
                        val enabled = call.argument<Boolean>("enabled") ?: false
                        val settingsManager = SettingsManager(this)
                        settingsManager.setProtectionEnabled(enabled)

                        // Start/stop DND service based on protection state
                        if (enabled) {
                            startSleepService()
                        } else {
                            stopSleepService()
                        }
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "setSleepSchedule" -> {
                    try {
                        val start = call.argument<String>("start") ?: "23:00"
                        val end = call.argument<String>("end") ?: "08:00"
                        val settingsManager = SettingsManager(this)
                        settingsManager.setSleepStart(start)
                        settingsManager.setSleepEnd(end)

                        // Immediately update running service with new schedule transitions
                        if (SleepDndService.isRunning) {
                            val dndIntent = SleepDndService.createIntent(this, SleepDndService.ACTION_SCHEDULE_DND)
                            startService(dndIntent)
                        }
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "addToWhitelist" -> {
                    try {
                        val number = call.argument<String>("number") ?: ""
                        if (number.isEmpty()) {
                            result.success(null)
                            return@setMethodCallHandler
                        }
                        val settingsManager = SettingsManager(this)
                        settingsManager.addToWhitelist(number)
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "removeFromWhitelist" -> {
                    try {
                        val number = call.argument<String>("number") ?: ""
                        if (number.isEmpty()) {
                            result.success(null)
                            return@setMethodCallHandler
                        }
                        val settingsManager = SettingsManager(this)
                        settingsManager.removeFromWhitelist(number)
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "removeFromTempAllowlist" -> {
                    try {
                        val number = call.argument<String>("number") ?: ""
                        if (number.isEmpty()) {
                            result.success(null)
                            return@setMethodCallHandler
                        }
                        val settingsManager = SettingsManager(this)
                        settingsManager.removeTempAllowlisted(number)
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "getLog" -> {
                    try {
                        val interactionLog = InteractionLog(this)
                        val entries = interactionLog.getLog()
                        val logList = entries.map { entry ->
                            mapOf(
                                "timestamp" to entry.timestamp,
                                "callerId" to entry.callerId,
                                "eventType" to entry.eventType,
                                "decision" to entry.decision,
                                "message" to entry.message
                            )
                        }
                        result.success(logList)
                    } catch (e: Exception) {
                        result.error("LOG_ERROR", e.message, null)
                    }
                }
                "clearLog" -> {
                    try {
                        val interactionLog = InteractionLog(this)
                        interactionLog.clearLog()
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("LOG_ERROR", e.message, null)
                    }
                }
                "isDndEnabled" -> {
                    try {
                        result.success(SleepDndService.isRunning)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "canAccessDnd" -> {
                    try {
                        val notificationManager = getSystemService(NotificationManager::class.java)
                        result.success(notificationManager.isNotificationPolicyAccessGranted)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "openDndAccessSettings" -> {
                    try {
                        // Open DND access settings
                        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "canAccessNotifications" -> {
                    try {
                        result.success(VoipCallNotificationService.isEnabled(this))
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "openNotificationAccessSettings" -> {
                    try {
                        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        result.success(null)
                    } catch (e: Exception) {
                        result.error("SETTINGS_ERROR", e.message, null)
                    }
                }
                "hasCallLogPermission" -> {
                    try {
                        val granted = ContextCompat.checkSelfPermission(
                            this,
                            android.Manifest.permission.READ_CALL_LOG
                        ) == PackageManager.PERMISSION_GRANTED
                        result.success(granted)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "isSystemDndActive" -> {
                    try {
                        result.success(DndHelper.isSystemDndActive(this))
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "disableDndNow" -> {
                    try {
                        result.success(DndHelper.disableDndNow(this))
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "openBatteryOptimizationSettings" -> {
                    try {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        result.success(null)
                    } catch (e: Exception) {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        intent.data = Uri.parse("package:$packageName")
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        result.success(null)
                    }
                }
                "pickContact" -> {
                    try {
                        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                            result.error("PERMISSION_DENIED", "Contacts permission is not granted", null)
                            return@setMethodCallHandler
                        }
                        pickContactResult = result
                        val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                        startActivityForResult(intent, REQUEST_CODE_PICK_CONTACT)
                    } catch (e: Exception) {
                        result.error("PICK_ERROR", e.message, null)
                    }
                }
                "getContactName" -> {
                    try {
                        val number = call.argument<String>("number") ?: ""
                        if (number.isEmpty()) {
                            result.success(null)
                            return@setMethodCallHandler
                        }
                        val name = getContactName(this, number)
                        result.success(name)
                    } catch (e: Exception) {
                        result.error("CONTACT_ERROR", e.message, null)
                    }
                }
                "getContacts" -> {
                    try {
                        val contacts = getContacts(this)
                        result.success(contacts)
                    } catch (e: Exception) {
                        result.error("CONTACTS_ERROR", e.message, null)
                    }
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun startSleepService() {
        try {
            val dndIntent = SleepDndService.createIntent(this, SleepDndService.ACTION_ENABLE_DND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(dndIntent)
            } else {
                startService(dndIntent)
            }
            android.util.Log.d("MainActivity", "DND service started successfully")
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Failed to start DND service", e)
            // Don't throw - service may have partially started
        }
    }

    private fun stopSleepService() {
        // Synchronously turn off system DND so it never stays stuck ON if startService fails
        DndHelper.disableDndNow(this)
        try {
            val dndIntent = SleepDndService.createIntent(this, SleepDndService.ACTION_DISABLE_DND)
            startService(dndIntent)
        } catch (e: Exception) {
            android.util.Log.w("MainActivity", "stopSleepService startService failed: ${e.message}")
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java)

            val serviceChannel = NotificationChannel(
                "sleep_protection_service",
                "Sleep Protection Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps call blocking active during sleep"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(serviceChannel)

            val alertChannel = NotificationChannel(
                "sms_alerts",
                "Sleep Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts for SMS auto-replies and emergency overrides"
                setShowBadge(true)
            }
            notificationManager.createNotificationChannel(alertChannel)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE_PICK_CONTACT) {
            val result = pickContactResult
            pickContactResult = null
            if (result == null) return

            if (resultCode == RESULT_OK && data != null) {
                val contactUri: Uri = data.data ?: run {
                    result.error("PICK_FAILED", "No URI returned", null)
                    return
                }
                val projection = arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                )
                try {
                    contentResolver.query(contactUri, projection, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                            val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                            val rawNumber = cursor.getString(numberIndex)
                            val name = cursor.getString(nameIndex)

                            val response = mapOf(
                                "number" to rawNumber,
                                "name" to name
                            )
                            result.success(response)
                        } else {
                            result.error("PICK_FAILED", "No contact details found", null)
                        }
                    }
                } catch (e: Exception) {
                    result.error("PICK_FAILED", e.message, null)
                }
            } else {
                result.success(null) // Cancelled
            }
        }
    }

    private fun getContactName(context: Context, phoneNumber: String): String? {
        try {
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return null
            }
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0)
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error looking up contact name", e)
        }
        return null
    }

    private fun getContacts(context: Context): List<Map<String, String>> {
        val contactsList = mutableListOf<Map<String, String>>()
        try {
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return emptyList()
            }
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC")?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex)
                    val number = cursor.getString(numberIndex)
                    if (!name.isNullOrEmpty() && !number.isNullOrEmpty()) {
                        contactsList.add(mapOf("name" to name, "number" to number))
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error fetching all contacts", e)
        }
        return contactsList
    }
}
