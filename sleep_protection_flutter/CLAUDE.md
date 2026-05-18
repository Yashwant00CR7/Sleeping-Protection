# CLAUDE.md

This file provides guidance to Claude Code when working on the Sleep Protection Flutter app.

## Project Overview

A standalone Android sleep protection app that silences calls and auto-replies to SMS during sleep hours. Built with Flutter + native Kotlin - no backend required.

## Architecture

```
Flutter UI (Dart)
    │
    └── MethodChannel ("com.sleepapp.anel/bridge")
        │
        ▼
┌───────────────────────────────────────┐
│  MainActivity.kt                      │
│  - MethodChannel bridge               │
│  - Service management                │
└───────────────────────────────────────┘
        │
        ├── SleepDndService.kt           (DND mode control)
        ├── SMSInterceptorReceiver.kt   (SMS intercept + auto-reply)
        ├── SleepCallScreeningService.kt (call blocking - optional)
        ├── BootCompletedReceiver.kt     (auto-start on reboot)
        ├── SettingsManager.kt          (SharedPreferences)
        ├── RingerHelper.kt             (audio control)
        ├── SmsHelper.kt                (SMS sending)
        └── InteractionLog.kt           (event logging)
```

## Key Features

- **DND-based call silencing** - Works on all Android phones (no Call Screening required)
- **SMS auto-reply** - Sends auto-reply to incoming SMS during sleep hours
- **EMERGENCY bypass** - Caller can reply "EMERGENCY" to temporarily restore ringer
- **Whitelist** - Trusted numbers can always get through
- **Boot persistence** - Service restarts automatically after reboot
- **Quick Settings Tile** - Toggle Sleep Protection directly from the notification drawer / Quick Settings panel

## Permissions Required

- RECEIVE_SMS, SEND_SMS - SMS handling
- READ_PHONE_STATE - Call screening
- MODIFY_AUDIO_SETTINGS - Ringer control
- POST_NOTIFICATIONS - Service notifications
- FOREGROUND_SERVICE - Background service
- RECEIVE_BOOT_COMPLETED - Auto-start
- ACCESS_NOTIFICATION_POLICY - DND control

## Key Files

| File | Purpose |
|------|---------|
| `lib/main.dart` | App entry point |
| `lib/screens/home_screen.dart` | Main UI with toggle |
| `lib/services/native_bridge.dart` | Flutter-to-native bridge |
| `android/.../MainActivity.kt` | MethodChannel handler |
| `android/.../SleepDndService.kt` | DND mode management |
| `android/.../SMSInterceptorReceiver.kt` | SMS intercept + auto-reply |
| `android/.../SettingsManager.kt` | SharedPreferences storage |
| `android/.../SleepProtectionTileService.kt` | Quick Settings Tile toggle logic |
| `android/.../AndroidManifest.xml` | Permissions & component registration |

## Build

```bash
cd sleep_protection_flutter
flutter build apk --debug
```

APK location: `build/app/outputs/flutter-apk/app-debug.apk`

## How It Works

1. User enables protection toggle in app
2. DND service starts in foreground
3. During sleep hours, DND silences calls
4. Incoming SMS triggers auto-reply with instructions
5. Caller can reply "EMERGENCY" to bypass for 2 minutes
6. Boot receiver restarts service after reboot

## Design Decisions & System Behavior

### Audio Stream Isolation
- **STREAM_RING vs. STREAM_MUSIC**: App specifically silences ringtones (`STREAM_RING`) via DND priority filter (`INTERRUPTION_FILTER_PRIORITY`) and ringer silence (`RINGER_MODE_SILENT`).
- **Media Unaffected**: Music and video playback (`STREAM_MUSIC`) remain fully functional. User can listen to music/watch videos normally while incoming calls remain silent.

### Robust Service Lifecycle
- **Crash Prevention**: Native calls to `startForegroundService` are wrapped in `Throwable` try-catch blocks to prevent unhandled platform crashes on Flutter side.
- **START_STICKY**: Foreground service uses `START_STICKY` for automatic recovery if system kills it.

### Security & Anti-Spam
- **Strict EMERGENCY Bypass**: Bypass only allowed if caller is in whitelist AND recently received auto-reply within 1 hour. Prevents spam or manual text bypass by strangers.
- **Delimiters**: Whitelist uses secure JSON serialization instead of unsafe pipe delimiters.