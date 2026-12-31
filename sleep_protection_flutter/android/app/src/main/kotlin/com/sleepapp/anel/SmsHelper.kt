package com.sleepapp.anel

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicInteger

class SmsHelper(private val context: Context) {

    companion object {
        private const val TAG = "SmsHelper"
        private val requestCodeCounter = AtomicInteger((System.currentTimeMillis() and 0x3FFFFFFF).toInt())
    }

    private fun resolveSmsManager(): SmsManager {
        return try {
            val defaultSubId = SubscriptionManager.getDefaultSmsSubscriptionId()
            val subId = if (defaultSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                defaultSubId
            } else {
                // Fallback for single-SIM / SIM1 / SIM2 when no default SMS SIM is explicitly selected
                val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    subManager?.activeSubscriptionInfoList?.firstOrNull()?.subscriptionId
                        ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
                } else {
                    SubscriptionManager.INVALID_SUBSCRIPTION_ID
                }
            }

            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getSmsManagerForSubscriptionId(subId)
                }
            } else {
                defaultSmsManager()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Falling back to default SmsManager: ${e.message}")
            defaultSmsManager()
        }
    }

    private fun defaultSmsManager(): SmsManager {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
    }

    private fun createSentIntent(phoneNumber: String, message: String): PendingIntent {
        val intent = Intent(context, SmsSentReceiver::class.java).apply {
            action = SmsSentReceiver.ACTION_SMS_SENT
            putExtra(SmsSentReceiver.EXTRA_PHONE_NUMBER, phoneNumber)
            putExtra(SmsSentReceiver.EXTRA_MESSAGE, message)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, requestCodeCounter.incrementAndGet(), intent, flags)
    }

    fun sendSms(phoneNumber: String, message: String): Boolean {
        return try {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                Log.e(TAG, "SEND_SMS permission not granted")
                return false
            }

            val cleanNumber = SleepDecisionHelper.normalizePhoneNumber(phoneNumber).ifEmpty { phoneNumber.trim() }
            if (cleanNumber.isEmpty()) {
                Log.e(TAG, "Cannot send SMS to empty number")
                return false
            }

            val smsManager = resolveSmsManager()
            val parts = smsManager.divideMessage(message)

            if (parts.size <= 1) {
                val sentIntent = createSentIntent(cleanNumber, message)
                smsManager.sendTextMessage(cleanNumber, null, message, sentIntent, null)
            } else {
                val sentIntents = ArrayList<PendingIntent?>()
                sentIntents.add(createSentIntent(cleanNumber, message))
                for (i in 1 until parts.size) {
                    sentIntents.add(null)
                }
                smsManager.sendMultipartTextMessage(cleanNumber, null, parts, sentIntents, null)
            }
            Log.d(TAG, "SMS queued to $cleanNumber (${parts.size} part(s))")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send SMS to $phoneNumber", e)
            false
        }
    }
}
