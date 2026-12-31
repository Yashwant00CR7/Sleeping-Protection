package com.sleepapp.anel

import android.content.Context
import android.util.Log
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

object SleepDecisionHelper {
    private const val TAG = "SleepDecisionHelper"

    data class Decision(
        val enabled: Boolean,
        val sleeping: Boolean,
        val whitelisted: Boolean,
        val normalizedNumber: String,
        val permanentWhitelisted: Boolean = false,
        val tempWhitelisted: Boolean = false,
    )

    fun evaluate(context: Context, rawNumber: String): Decision {
        val settings = SettingsManager(context)
        val now = LocalTime.now()
        val start = parseTime(settings.getSleepStart(), LocalTime.of(23, 0))
        val end = parseTime(settings.getSleepEnd(), LocalTime.of(8, 0))
        val normalizedNumber = normalizePhoneNumber(rawNumber)
        val permanentWhitelisted = settings.getWhitelist().any {
            matchesPhoneNumber(normalizedNumber, it)
        }
        val tempWhitelisted = !permanentWhitelisted && settings.isTempAllowlisted(normalizedNumber)

        return Decision(
            enabled = settings.isProtectionEnabled(),
            sleeping = isWithinSleepWindow(now, start, end),
            whitelisted = permanentWhitelisted || tempWhitelisted,
            normalizedNumber = normalizedNumber,
            permanentWhitelisted = permanentWhitelisted,
            tempWhitelisted = tempWhitelisted,
        )
    }

    fun normalizePhoneNumber(raw: String): String {
        return raw
            .removePrefix("tel:")
            .removePrefix("sip:")
            .replace(Regex("[^0-9+]"), "")
            .trim()
    }

    fun logInteraction(
        context: Context,
        callerId: String,
        eventType: String,
        decision: String,
        message: String? = null,
    ) {
        try {
            InteractionLog(context).addEntry(
                InteractionLog.LogEntry(
                    timestamp = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    callerId = callerId,
                    eventType = eventType,
                    decision = decision,
                    message = message,
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log interaction", e)
        }
    }

    fun parseTime(value: String, fallback: LocalTime): LocalTime {
        return try {
            LocalTime.parse(value)
        } catch (e: DateTimeParseException) {
            Log.e(TAG, "Invalid sleep schedule time: $value", e)
            fallback
        }
    }

    fun formatTimeDisplay(time: LocalTime): String {
        return time.format(DateTimeFormatter.ofPattern("hh:mm a"))
    }

    fun getCurrentSleepWindowEndMillis(
        now: LocalDateTime = LocalDateTime.now(),
        start: LocalTime,
        end: LocalTime,
    ): Long {
        val nowTime = now.toLocalTime()
        val endDateTime = if (nowTime.isBefore(end)) {
            end.atDate(now.toLocalDate())
        } else {
            end.atDate(now.toLocalDate().plusDays(1))
        }
        return endDateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun normalizeIdentifier(raw: String): String {
        val trimmed = raw.trim()
        val hasLetters = trimmed.any { it.isLetter() }
        return if (!hasLetters && trimmed.count { it.isDigit() } >= 7) {
            normalizePhoneNumber(trimmed)
        } else {
            trimmed
        }
    }

    fun matchesIdentifier(a: String, b: String): Boolean {
        val normA = a.trim()
        val normB = b.trim()
        if (normA.isEmpty() || normB.isEmpty()) return false
        if (normA.equals(normB, ignoreCase = true)) return true
        val digitsA = normA.count { it.isDigit() }
        val digitsB = normB.count { it.isDigit() }
        if (!normA.any { it.isLetter() } && !normB.any { it.isLetter() } && digitsA >= 7 && digitsB >= 7) {
            return matchesPhoneNumber(normA, normB)
        }
        return false
    }

    fun cleanDisplayName(raw: String): String {
        return raw
            .replace(Regex("[\\p{Cf}\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "")
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("~")
            .trim()
    }

    fun isVoipCallerAllowlisted(
        context: Context,
        appName: String,
        callerName: String,
        extraCandidates: List<String> = emptyList(),
    ): Pair<Boolean, Boolean> {
        val settings = SettingsManager(context)
        val candidates = (listOf(callerName) + extraCandidates)
            .map { cleanDisplayName(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) return Pair(false, false)

        val permList = settings.getWhitelist()

        val permanentMatch = permList.any { entry ->
            val trimmedEntry = cleanDisplayName(entry)
            val resolvedName = lookupContactName(context, entry)?.let { cleanDisplayName(it) }
            candidates.any { candidate ->
                val voipKey = "$appName:$candidate"
                trimmedEntry.equals(candidate, ignoreCase = true) ||
                    trimmedEntry.equals(voipKey, ignoreCase = true) ||
                    matchesPhoneNumber(candidate, trimmedEntry) ||
                    (resolvedName != null && (
                        resolvedName.equals(candidate, ignoreCase = true) ||
                            candidate.contains(resolvedName, ignoreCase = true) ||
                            resolvedName.contains(candidate, ignoreCase = true)
                        ))
            }
        }
        if (permanentMatch) return Pair(true, false)

        val tempMatch = candidates.any { candidate ->
            settings.isTempAllowlisted("$appName:$candidate") ||
                settings.isTempAllowlisted(candidate)
        }
        return Pair(false, tempMatch)
    }

    private fun lookupContactName(context: Context, phoneNumber: String): String? {
        return try {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.READ_CONTACTS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                return null
            }
            val uri = android.net.Uri.withAppendedPath(
                android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(phoneNumber)
            )
            val projection = arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun matchesPhoneNumber(caller: String, whitelistEntry: String): Boolean {
        val c = caller.replace(Regex("[^0-9]"), "")
        val w = whitelistEntry.replace(Regex("[^0-9]"), "")
        if (c.isEmpty() || w.isEmpty()) return false
        if (c == w) return true

        // Match last 10 digits
        val cLen = c.length
        val wLen = w.length
        val matchLength = minOf(cLen, wLen, 10)
        if (matchLength >= 7) {
            val cSuffix = c.substring(cLen - matchLength)
            val wSuffix = w.substring(wLen - matchLength)
            return cSuffix == wSuffix
        }
        return false
    }

    fun isWithinSleepWindow(now: LocalTime, start: LocalTime, end: LocalTime): Boolean {
        if (start == end) return false
        return if (start.isBefore(end)) {
            !now.isBefore(start) && now.isBefore(end)
        } else {
            !now.isBefore(start) || now.isBefore(end)
        }
    }
}
