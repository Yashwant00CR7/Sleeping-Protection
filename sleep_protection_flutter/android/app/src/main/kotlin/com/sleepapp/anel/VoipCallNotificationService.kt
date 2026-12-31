package com.sleepapp.anel

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap

/**
 * Intercepts VoIP call and message notifications from apps such as
 * WhatsApp, WhatsApp Business, Instagram, Snapchat, Telegram, Messenger, and Signal.
 *
 * - Allow-listed callers (permanent or temporary YES-reply allow-list) bypass DND so
 *   their VoIP calls ring through normally.
 * - Non-allow-listed VoIP calls during sleep hours are silenced/dismissed, logged, and
 *   recorded so the caller can reply YES/NO via the app's chat notification (RemoteInput)
 *   to get temporarily allow-listed for the current sleep window.
 */
class VoipCallNotificationService : NotificationListenerService() {

    companion object {
        private const val TAG = "VoipCallNotifService"
        private const val PREFS_NAME = "settings_prefs"
        private const val COOLDOWN_MS = 300_000L // 5 minutes
        private const val REPLY_ACTION_TTL_MS = 3_600_000L // 1 hour

        val SUPPORTED_APPS: Map<String, String> = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.instagram.android" to "Instagram",
            "com.snapchat.android" to "Snapchat",
            "org.telegram.messenger" to "Telegram",
            "com.facebook.orca" to "Messenger",
            "org.thoughtcrime.securesms" to "Signal",
        )

        private val CALL_KEYWORDS = listOf(
            "incoming voice call",
            "incoming video call",
            "incoming call",
            "incoming audio call",
            "voice call",
            "video call",
            "audio call",
            "is calling",
            "calling you",
            "ringing",
            "missed voice call",
            "missed video call",
            "missed call",
        )

        private val MISSED_CALL_KEYWORDS = listOf(
            "missed voice call",
            "missed video call",
            "missed call",
        )

        private val CALL_ACTION_KEYWORDS = listOf(
            "answer",
            "accept",
            "decline",
            "reject",
            "hang up",
        )

        fun isEnabled(context: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ) ?: return false
                val target = ComponentName(context, VoipCallNotificationService::class.java).flattenToString()
                val shortTarget = ComponentName(context, VoipCallNotificationService::class.java).flattenToShortString()
                flat.split(":").any { it == target || it == shortTarget }
            } catch (e: Exception) {
                Log.e(TAG, "Error checking notification listener access", e)
                false
            }
        }
    }

    private data class CachedReplyAction(
        val pendingIntent: PendingIntent,
        val remoteInput: RemoteInput,
        val savedAtMs: Long,
    )

    private val cachedReplyActions = ConcurrentHashMap<String, CachedReplyAction>()
    private val activeAllowedCallKeys = ConcurrentHashMap.newKeySet<String>()
    private val lastPromptSentAt = ConcurrentHashMap<String, Long>()
    private val awaitingPromptDelivery = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val appName = SUPPORTED_APPS[pkg] ?: return
        val notification = sbn.notification ?: return

        // Skip group summaries so we process individual notifications
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val callerName = extractCallerName(extras, appName)
        if (callerName.isBlank()) return

        val text = extractMessageText(extras)
        val voipKey = "$appName:$callerName"
        val normalizedCacheKey = "$pkg:${callerName.trim().lowercase()}"

        // Always cache inline reply actions when present so we can send replies to VoIP callers
        findReplyAction(notification)?.let { action ->
            pruneReplyCaches()
            cachedReplyActions[normalizedCacheKey] = action
        }

        val settings = SettingsManager(this)
        if (!settings.isProtectionEnabled()) return

        val start = SleepDecisionHelper.parseTime(settings.getSleepStart(), LocalTime.of(23, 0))
        val end = SleepDecisionHelper.parseTime(settings.getSleepEnd(), LocalTime.of(8, 0))
        if (!SleepDecisionHelper.isWithinSleepWindow(LocalTime.now(), start, end)) return

        // Ignore our own bot's outgoing echoes (some apps briefly echo sent replies)
        if (isBotEcho(text)) return

        val isCall = isIncomingCallNotification(notification, extras, text)
        val isMissedCall = isMissedCallText(text)

        if (isCall || isMissedCall) {
            handleVoipCall(
                sbn = sbn,
                appName = appName,
                callerName = callerName,
                voipKey = voipKey,
                cacheKey = normalizedCacheKey,
                notification = notification,
                extras = extras,
                text = text,
                isMissedOnly = isMissedCall && !isCall,
                settings = settings,
            )
            return
        }

        // Message notification: check YES/NO reply or deliver a pending VoIP prompt
        val replyAction = findReplyAction(notification) ?: cachedReplyActions[normalizedCacheKey]
        handleVoipMessage(
            appName = appName,
            callerName = callerName,
            voipKey = voipKey,
            cacheKey = normalizedCacheKey,
            text = text,
            replyAction = replyAction,
            settings = settings,
            sleepStart = start,
            sleepEnd = end,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (activeAllowedCallKeys.remove(sbn.key) && activeAllowedCallKeys.isEmpty()) {
            restoreDndIfSleeping()
        }
    }

    private fun handleVoipCall(
        sbn: StatusBarNotification,
        appName: String,
        callerName: String,
        voipKey: String,
        cacheKey: String,
        notification: Notification,
        extras: Bundle,
        text: String,
        isMissedOnly: Boolean,
        settings: SettingsManager,
    ) {
        val extraCandidates = extractExtraCallerCandidates(extras)
        val (permanentAllowed, tempAllowed) = SleepDecisionHelper.isVoipCallerAllowlisted(
            this,
            appName,
            callerName,
            extraCandidates,
        )
        val allowed = permanentAllowed || tempAllowed

        if (allowed) {
            if (!isMissedOnly) {
                if (activeAllowedCallKeys.contains(sbn.key)) {
                    // Already bypassed and logged; skip per-second timer updates
                    return
                }
                activeAllowedCallKeys.add(sbn.key)
                bypassDndTemporarily()
            }
            val decision = if (tempAllowed) "voip_temp_allowlisted_allowed" else "voip_whitelisted_allowed"
            SleepDecisionHelper.logInteraction(this, voipKey, "voip_call", decision, text.ifBlank { null })
            return
        }

        val nowMs = System.currentTimeMillis()
        val lastSent = lastPromptSentAt[cacheKey] ?: 0L
        val onCooldown = nowMs - lastSent < COOLDOWN_MS

        // Record pending auto-reply so a YES/NO reply on this app allow-lists the caller
        settings.recordAutoReplySent(voipKey, nowMs)

        // Silence/dismiss active incoming VoIP call notification
        if (!isMissedOnly) {
            try {
                cancelNotification(sbn.key)
                Log.d(TAG, "Dismissed incoming VoIP call notification from $voipKey")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cancel VoIP notification for $voipKey", e)
            }
        }

        if (onCooldown) {
            SleepDecisionHelper.logInteraction(this, voipKey, "voip_call", "voip_silenced_cooldown", text.ifBlank { null })
            return
        }

        val ownerName = settings.getOwnerName()
        val autoReply = "$ownerName's bot: He is sleeping right now. Still want to call? " +
            "Reply YES to be allow-listed for this sleep window, or NO."

        val replyAction = findReplyAction(notification) ?: cachedReplyActions[cacheKey]
        val sent = if (replyAction != null) {
            sendInlineReply(replyAction, autoReply)
        } else {
            false
        }

        if (sent) {
            lastPromptSentAt[cacheKey] = nowMs
            awaitingPromptDelivery.remove(cacheKey)
            SleepDecisionHelper.logInteraction(this, voipKey, "voip_call", "voip_silenced_auto_replied", autoReply)
        } else {
            // Remember to send the prompt as soon as we see a chat message with RemoteInput
            awaitingPromptDelivery[cacheKey] = nowMs
            SleepDecisionHelper.logInteraction(
                this,
                voipKey,
                "voip_call",
                "voip_silenced",
                text.ifBlank { "Incoming $appName call silenced. Waiting for chat reply channel to send prompt." }
            )
        }
    }

    private fun handleVoipMessage(
        appName: String,
        callerName: String,
        voipKey: String,
        cacheKey: String,
        text: String,
        replyAction: CachedReplyAction?,
        settings: SettingsManager,
        sleepStart: LocalTime,
        sleepEnd: LocalTime,
    ) {
        if (text.isBlank()) return
        val isYes = SMSInterceptorReceiver.isYesReply(text)
        val isNo = SMSInterceptorReceiver.isNoReply(text)

        if (isYes || isNo) {
            val hasRecentPrompt = settings.hasRecentAutoReply(voipKey) ||
                settings.hasRecentAutoReply(callerName)
            if (!hasRecentPrompt) return

            val endDisplay = SleepDecisionHelper.formatTimeDisplay(sleepEnd)
            val ownerName = settings.getOwnerName()

            if (isYes) {
                val expiresAtMs = SleepDecisionHelper.getCurrentSleepWindowEndMillis(
                    now = LocalDateTime.now(),
                    start = sleepStart,
                    end = sleepEnd,
                )
                settings.addTempAllowlisted(voipKey, expiresAtMs)
                settings.clearPendingAutoReply(voipKey)
                awaitingPromptDelivery.remove(cacheKey)

                val confirm = "You are now allow-listed until $endDisplay. Please call again on $appName to reach $ownerName."
                val sent = replyAction != null && sendInlineReply(replyAction, confirm)
                SleepDecisionHelper.logInteraction(
                    this,
                    voipKey,
                    "voip_msg",
                    if (sent) "voip_temp_allowlisted" else "voip_temp_allowlisted_no_reply",
                    text
                )
            } else {
                settings.clearPendingAutoReply(voipKey)
                awaitingPromptDelivery.remove(cacheKey)

                val declineAck = "Okay, $ownerName won't be disturbed. Please try again after $endDisplay."
                if (replyAction != null) {
                    sendInlineReply(replyAction, declineAck)
                }
                SleepDecisionHelper.logInteraction(this, voipKey, "voip_msg", "voip_caller_declined", text)
            }
            return
        }

        // If a VoIP call came in earlier without a RemoteInput, deliver the prompt now
        val pendingCallAt = awaitingPromptDelivery[cacheKey] ?: return
        val nowMs = System.currentTimeMillis()
        if (nowMs - pendingCallAt > REPLY_ACTION_TTL_MS) {
            awaitingPromptDelivery.remove(cacheKey)
            return
        }
        val lastSent = lastPromptSentAt[cacheKey] ?: 0L
        if (replyAction != null && nowMs - lastSent >= COOLDOWN_MS) {
            val ownerName = settings.getOwnerName()
            val autoReply = "$ownerName's bot: He is sleeping right now. Still want to call? " +
                "Reply YES to be allow-listed for this sleep window, or NO."
            if (sendInlineReply(replyAction, autoReply)) {
                lastPromptSentAt[cacheKey] = nowMs
                awaitingPromptDelivery.remove(cacheKey)
                settings.recordAutoReplySent(voipKey, nowMs)
                SleepDecisionHelper.logInteraction(this, voipKey, "voip_msg", "voip_auto_reply_sent", autoReply)
            }
        }
    }

    private fun extractCallerName(extras: Bundle, appName: String): String {
        val rawTitle = SleepDecisionHelper.cleanDisplayName(
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        )
        val convTitle = SleepDecisionHelper.cleanDisplayName(
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
        )
        val candidate = when {
            rawTitle.isNotEmpty() && !rawTitle.equals(appName, ignoreCase = true) -> rawTitle
            convTitle.isNotEmpty() && !convTitle.equals(appName, ignoreCase = true) -> convTitle
            else -> ""
        }
        return candidate
            .replace(Regex("\\s*\\(\\d+\\s+messages?\\)\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(WhatsApp\\)\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun extractExtraCallerCandidates(extras: Bundle): List<String> {
        val results = mutableListOf<String>()
        extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.let {
            if (it.isNotBlank()) results.add(it)
        }
        extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.let {
            if (it.isNotBlank()) results.add(it)
        }
        extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.let {
            if (it.isNotBlank()) results.add(it)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                @Suppress("DEPRECATION")
                val people = extras.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)
                people?.forEach { person ->
                    person.name?.toString()?.takeIf { it.isNotBlank() }?.let { results.add(it) }
                    person.uri?.takeIf { it.isNotBlank() }?.let { results.add(it) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not inspect EXTRA_PEOPLE_LIST: ${e.message}")
            }
        }
        return results
    }

    private fun extractMessageText(extras: Bundle): String {
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        return text.ifEmpty { bigText }
    }

    private fun isIncomingCallNotification(
        notification: Notification,
        extras: Bundle,
        text: String,
    ): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true

        val lowerText = text.lowercase()
        val lowerSubText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.lowercase().orEmpty()
        if (lowerText.contains("ongoing") ||
            lowerText.contains("call in progress") ||
            lowerText.contains("return to call")
        ) {
            return false
        }
        if (CALL_KEYWORDS.any { lowerText.contains(it) || lowerSubText.contains(it) } &&
            !isMissedCallText(text)
        ) {
            return true
        }

        val actions = notification.actions ?: return false
        var hasAnswerOrDecline = false
        for (action in actions) {
            val label = action.title?.toString()?.lowercase() ?: continue
            if (CALL_ACTION_KEYWORDS.any { label.contains(it) }) {
                hasAnswerOrDecline = true
                break
            }
        }
        return hasAnswerOrDecline && (notification.fullScreenIntent != null ||
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
    }

    private fun isMissedCallText(text: String): Boolean {
        val lower = text.lowercase()
        return MISSED_CALL_KEYWORDS.any { lower.contains(it) }
    }

    private fun isBotEcho(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("'s bot: he is sleeping right now") ||
            lower.contains("'s bot says that he is sleeping") ||
            lower.contains("you are now allow-listed until") ||
            lower.contains("won't be disturbed. please try again after")
    }

    private fun findReplyAction(notification: Notification): CachedReplyAction? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val pendingIntent = action.actionIntent ?: continue
            val textInput = inputs.firstOrNull { it.allowFreeFormInput } ?: continue
            return CachedReplyAction(
                pendingIntent = pendingIntent,
                remoteInput = textInput,
                savedAtMs = System.currentTimeMillis(),
            )
        }
        return null
    }

    private fun sendInlineReply(action: CachedReplyAction, message: String): Boolean {
        return try {
            val intent = Intent()
            val bundle = Bundle()
            bundle.putCharSequence(action.remoteInput.resultKey, message)
            RemoteInput.addResultsToIntent(arrayOf(action.remoteInput), intent, bundle)
            action.pendingIntent.send(this, 0, intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send inline VoIP reply", e)
            false
        }
    }

    private fun bypassDndTemporarily() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val alreadyBypassed = prefs.getBoolean("temp_dnd_bypass", false)
        val prevVol = audioManager.getStreamVolume(AudioManager.STREAM_RING)
        if (!alreadyBypassed) {
            prefs.edit()
                .putBoolean("temp_dnd_bypass", true)
                .putInt("saved_ring_volume", prevVol)
                .commit()
        }
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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
                Log.e(TAG, "Failed to bypass DND for allow-listed VoIP caller", e)
            }
        }
    }

    private fun restoreDndIfSleeping() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedVol = prefs.getInt("saved_ring_volume", -1)
        prefs.edit()
            .putBoolean("temp_dnd_bypass", false)
            .remove("saved_ring_volume")
            .commit()
        val decision = SleepDecisionHelper.evaluate(this, "")
        if (decision.enabled && decision.sleeping) {
            DndHelper.enablePriorityDndIfAllowed(this)
            if (savedVol > 0) {
                try {
                    val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    audioManager.setStreamVolume(AudioManager.STREAM_RING, savedVol, 0)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to restore ring volume after VoIP call: ${e.message}")
                }
            }
        }
    }

    private fun pruneReplyCaches() {
        val nowMs = System.currentTimeMillis()
        cachedReplyActions.entries.removeIf { nowMs - it.value.savedAtMs > REPLY_ACTION_TTL_MS }
        awaitingPromptDelivery.entries.removeIf { nowMs - it.value > REPLY_ACTION_TTL_MS }
        lastPromptSentAt.entries.removeIf { nowMs - it.value > 86_400_000L }
    }
}
