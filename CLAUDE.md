# CLAUDE.md

This file provides guidance to Claude Code when working codebase.

## Project Overview

**Sleep Protection** - A privacy-focused Android app that silences calls and auto-replies to SMS during sleep hours. No server, no API keys, no network required. Built with Flutter + Kotlin.

**Status**: Working and tested. App successfully silences calls, sends auto-reply SMS, and handles EMERGENCY bypass from whitelisted numbers.

## Architecture (Current)

```
Flutter UI (Dart)
    │
    └── MethodChannel ("com.sleepapp.anel/bridge")
        │
        ▼
┌───────────────────────────────────────┐
│  MainActivity.kt                      │
│  - Flutter ↔ native bridge            │
│  - Service lifecycle management       │
└───────────────────────────────────────┘
        │
        ├── SleepDndService.kt           (Foreground DND service)
        ├── SMSInterceptorReceiver.kt   (SMS broadcast receiver)
        ├── SleepCallScreeningService.kt (Optional call screening)
        ├── BootCompletedReceiver.kt     (Boot persistence)
        ├── SettingsManager.kt          (SharedPreferences)
        ├── SmsHelper.kt                (SMS sending)
        └── InteractionLog.kt           (Event logging)
```

### Design Decisions

1. **DND-based silencing** (not Call Screening) - Works on ALL Android phones. Call Screening only available on Pixel/Android 7+ with specific carrier support. DND works everywhere via `NotificationManager.setInterruptionFilter()`.
2. **Rules engine** (not AI) - Simpler, faster, offline. Original AI plan (multi-agent Python backend) was over-engineered for this use case. Kept as future `/future-ai-upgrade` path.
3. **Foreground service** with `START_STICKY` - Ensures service survives Android's memory pressure. Notification required on Android 8+.
4. **JSON whitelist storage** - Safe serialization (original pipe-delimiter could break with phone numbers containing `|`).
5. **EMERGENCY verification** - Only whitelisted numbers who recently received our auto-reply (within 1 hour) can bypass. Prevents spam.

## Key Features Implemented

- [x] Protection toggle (enable/disable)
- [x] Sleep schedule configuration (start/end time)
- [x] DND mode activation with `INTERRUPTION_FILTER_PRIORITY` (alarms still work)
- [x] SMS auto-reply to non-whitelisted numbers during sleep hours
- [x] EMERGENCY bypass: whitelisted contact replies "EMERGENCY" → ringer restored for 2 minutes
- [x] Whitelist management (add/remove numbers)
- [x] Interaction logging (view call/SMS history)
- [x] Boot completed receiver - auto-restarts service after device reboot
- [x] DND access detection and settings shortcut
- [x] Battery optimization whitelist reminder

## Known Limitations

1. **No actual call blocking via CallScreeningService** - Disabled because user's device doesn't support it. DND only silences ringer/vibrate, not call UI. The call still appears as "missed call" - this is intentional (emergency accessibility).
2. **SMS only** - No MMS support. Auto-reply only works for SMS, not multimedia messages.
3. **Single device** - Settings stored locally. No sync across devices (could add Firebase if needed).
4. **EMERGENCY window** - 1 hour timeout. Whitelisted contact must have received our auto-reply within last hour for bypass to work.
5. **No SMS delivery confirmation** - We assume `SmsManager.sendTextMessage()` success. Could add pending intents for delivery reports.

## Build & Install

```bash
cd sleep_protection_flutter
flutter pub get
flutter build apk --debug
```

Install: `adb install build/app/outputs/flutter-apk/app-debug.apk`

## Testing Checklist

- [ ] Toggle protection ON → service starts, notification appears
- [ ] Toggle OFF → service stops
- [ ] In sleep hours, SMS from unknown number → auto-reply sent, notification shown
- [ ] Same SMS within 5 min → no duplicate (cooldown)
- [ ] Whitelisted number during sleep → no auto-reply
- [ ] Whitelisted number SMS "EMERGENCY" within 1h of auto-reply → ringer restored
- [ ] Reboot device with protection ON → service auto-starts
- [ ] Revoke DND access → app shows warning banner

## File Map

### Flutter Layer (`lib/`)
- `main.dart` - App entry, theme setup
- `screens/home_screen.dart` - Main screen, toggle, status cards
- `screens/schedule_screen.dart` - Time picker for sleep schedule
- `screens/whitelist_screen.dart` - Whitelist management
- `screens/log_screen.dart` - Interaction history viewer
- `services/native_bridge.dart` - MethodChannel wrapper

### Android Native (`android/app/src/main/kotlin/com/sleepapp/anel/`)
- `MainActivity.kt` - MethodChannel handler
- `SleepDndService.kt` - Foreground service, DND control
- `SMSInterceptorReceiver.kt` - SMS handling & auto-reply logic
- `SleepCallScreeningService.kt` - (Disabled) Optional call screening
- `BootCompletedReceiver.kt` - Boot persistence
- `SettingsManager.kt` - Settings storage (JSON whitelist)
- `SmsHelper.kt` - SMS sending wrapper
- `RingerHelper.kt` - Audio mode control
- `InteractionLog.kt` - Logging storage

### Resources
- `AndroidManifest.xml` - Permissions, service/receiver declarations
- `app/build.gradle.kts` - Dependencies, compile settings

## Debugging

### Check logs
Use `adb logcat` filtered by tag:
```
adb logcat -s "MainActivity:SleepDndService:SMSInterceptor"
```

### Common issues
- **No SMS auto-reply**: Check `POST_NOTIFICATIONS` permission (Android 13+), check DND access granted, verify whitelist is empty for test number.
- **Service crashes on start**: Likely missing `START_STICKY` or notification channel failure. Check logs.
- **EMERGENCY bypass not working**: Verify whitelist contains sender AND they recently received auto-reply (<1 hour).

## Future Enhancements (Not Planned)

- AI-based decision engine (original multi-agent design in `/backend` - reference only)
- Web-based dashboard for logs
- Cloud backup of settings
- MMS support
- Per-contact schedules

Original blueprint preserved in: `BLUEPRINT.md` (outdated but informative).

---

**Remember**: This is a privacy-focused, offline-only tool. Do not add network dependencies or cloud connectivity unless explicitly requested by user.