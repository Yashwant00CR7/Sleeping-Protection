package com.sleepapp.anel

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log

/**
 * Receives real carrier send results for outgoing auto-reply SMS messages
 * so History Log shows actual success/failure instead of a false positive.
 */
class SmsSentReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SMS_SENT = "com.sleepapp.anel.ACTION_SMS_SENT"
        const val EXTRA_PHONE_NUMBER = "phone_number"
        const val EXTRA_MESSAGE = "message"
        private const val TAG = "SmsSentReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SMS_SENT) return
        val number = intent.getStringExtra(EXTRA_PHONE_NUMBER) ?: "Unknown"
        val message = intent.getStringExtra(EXTRA_MESSAGE)

        when (resultCode) {
            Activity.RESULT_OK -> {
                Log.d(TAG, "Carrier confirmed SMS sent to $number")
                SleepDecisionHelper.logInteraction(context, number, "sms", "sms_delivered_to_carrier", message)
            }
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> {
                Log.e(TAG, "SMS failed (GENERIC_FAILURE) to $number")
                SleepDecisionHelper.logInteraction(
                    context,
                    number,
                    "sms",
                    "sms_send_failed",
                    "Carrier error: GENERIC_FAILURE (check SIM SMS balance / default SIM / number format)"
                )
            }
            SmsManager.RESULT_ERROR_NO_SERVICE -> {
                Log.e(TAG, "SMS failed (NO_SERVICE) to $number")
                SleepDecisionHelper.logInteraction(context, number, "sms", "sms_send_failed", "Carrier error: NO_SERVICE")
            }
            SmsManager.RESULT_ERROR_RADIO_OFF -> {
                Log.e(TAG, "SMS failed (RADIO_OFF) to $number")
                SleepDecisionHelper.logInteraction(context, number, "sms", "sms_send_failed", "Carrier error: RADIO_OFF (airplane mode?)")
            }
            SmsManager.RESULT_ERROR_NULL_PDU -> {
                Log.e(TAG, "SMS failed (NULL_PDU) to $number")
                SleepDecisionHelper.logInteraction(context, number, "sms", "sms_send_failed", "Carrier error: NULL_PDU")
            }
            else -> {
                Log.e(TAG, "SMS failed (code=$resultCode) to $number")
                SleepDecisionHelper.logInteraction(
                    context,
                    number,
                    "sms",
                    "sms_send_failed",
                    "Carrier error code: $resultCode"
                )
            }
        }
    }
}
