import 'package:flutter/services.dart';

class AppSettings {
  final bool protectionEnabled;
  final String sleepStart;
  final String sleepEnd;
  final List<String> whitelist;
  final List<String> tempAllowlist;
  final String ownerName;

  AppSettings({
    required this.protectionEnabled,
    required this.sleepStart,
    required this.sleepEnd,
    required this.whitelist,
    this.tempAllowlist = const [],
    this.ownerName = 'Eshaan',
  });

  factory AppSettings.fromMap(Map<dynamic, dynamic> map) {
    return AppSettings(
      protectionEnabled: map['protectionEnabled'] as bool? ?? false,
      sleepStart: map['sleepStart'] as String? ?? '23:00',
      sleepEnd: map['sleepEnd'] as String? ?? '08:00',
      whitelist: (map['whitelist'] as List?)?.cast<String>() ?? [],
      tempAllowlist: (map['tempAllowlist'] as List?)?.cast<String>() ?? [],
      ownerName: map['ownerName'] as String? ?? 'Eshaan',
    );
  }

  AppSettings copyWith({
    bool? protectionEnabled,
    String? sleepStart,
    String? sleepEnd,
    List<String>? whitelist,
    List<String>? tempAllowlist,
    String? ownerName,
  }) {
    return AppSettings(
      protectionEnabled: protectionEnabled ?? this.protectionEnabled,
      sleepStart: sleepStart ?? this.sleepStart,
      sleepEnd: sleepEnd ?? this.sleepEnd,
      whitelist: whitelist ?? this.whitelist,
      tempAllowlist: tempAllowlist ?? this.tempAllowlist,
      ownerName: ownerName ?? this.ownerName,
    );
  }
}

class LogEntry {
  final String timestamp;
  final String callerId;
  final String eventType;
  final String decision;
  final String? message;

  LogEntry({
    required this.timestamp,
    required this.callerId,
    required this.eventType,
    required this.decision,
    this.message,
  });

  factory LogEntry.fromMap(Map<dynamic, dynamic> map) {
    return LogEntry(
      timestamp: map['timestamp'] as String? ?? '',
      callerId: map['callerId'] as String? ?? '',
      eventType: map['eventType'] as String? ?? '',
      decision: map['decision'] as String? ?? '',
      message: map['message'] as String?,
    );
  }
}

class NativeBridge {
  static const MethodChannel _channel = MethodChannel('com.sleepapp.anel/bridge');

  Future<AppSettings> getSettings() async {
    final result = await _channel.invokeMethod('getSettings');
    return AppSettings.fromMap(Map<dynamic, dynamic>.from(result));
  }

  Future<void> setProtectionEnabled(bool enabled) async {
    await _channel.invokeMethod('setProtectionEnabled', {'enabled': enabled});
  }

  Future<void> setSleepSchedule(String start, String end) async {
    await _channel.invokeMethod('setSleepSchedule', {'start': start, 'end': end});
  }

  Future<void> addToWhitelist(String number) async {
    await _channel.invokeMethod('addToWhitelist', {'number': number});
  }

  Future<void> removeFromWhitelist(String number) async {
    await _channel.invokeMethod('removeFromWhitelist', {'number': number});
  }

  Future<void> removeFromTempAllowlist(String number) async {
    await _channel.invokeMethod('removeFromTempAllowlist', {'number': number});
  }

  Future<List<LogEntry>> getLog() async {
    final result = await _channel.invokeMethod('getLog');
    if (result == null) return [];
    return (result as List)
        .map((e) => LogEntry.fromMap(Map<dynamic, dynamic>.from(e)))
        .toList();
  }

  Future<void> clearLog() async {
    await _channel.invokeMethod('clearLog');
  }

  /// Checks if DND service is active
  Future<bool> isDndEnabled() async {
    try {
      final result = await _channel.invokeMethod('isDndEnabled');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Checks if app has DND access (required for Do Not Disturb mode)
  Future<bool> canAccessDnd() async {
    try {
      final result = await _channel.invokeMethod('canAccessDnd');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Opens DND access settings so user can grant permission
  Future<void> openDndAccessSettings() async {
    await _channel.invokeMethod('openDndAccessSettings');
  }

  /// Checks if app has Notification Listener access (required for WhatsApp/Instagram/Snapchat calls)
  Future<bool> canAccessNotifications() async {
    try {
      final result = await _channel.invokeMethod('canAccessNotifications');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Opens Notification Access settings so user can enable VoIP call protection
  Future<void> openNotificationAccessSettings() async {
    await _channel.invokeMethod('openNotificationAccessSettings');
  }

  /// Checks if READ_CALL_LOG permission is granted (required on Android 9+ to read caller numbers)
  Future<bool> hasCallLogPermission() async {
    try {
      final result = await _channel.invokeMethod('hasCallLogPermission');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Checks if Android system Do Not Disturb is currently active
  Future<bool> isSystemDndActive() async {
    try {
      final result = await _channel.invokeMethod('isSystemDndActive');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Immediately turns off Android system Do Not Disturb
  Future<bool> disableDndNow() async {
    try {
      final result = await _channel.invokeMethod('disableDndNow');
      return result as bool? ?? false;
    } catch (e) {
      return false;
    }
  }

  /// Opens battery optimization settings so user can whitelist the app
  Future<void> openBatteryOptimizationSettings() async {
    await _channel.invokeMethod('openBatteryOptimizationSettings');
  }

  /// Resolves phone number to a contact name if contact permission is granted
  Future<String?> getContactName(String number) async {
    try {
      final result = await _channel.invokeMethod('getContactName', {'number': number});
      return result as String?;
    } catch (e) {
      return null;
    }
  }

  /// Opens the system contact picker and returns a map with contact 'name' and 'number'
  Future<Map<String, String>?> pickContact() async {
    try {
      final result = await _channel.invokeMethod('pickContact');
      if (result == null) return null;
      return Map<String, String>.from(result as Map);
    } catch (e) {
      return null;
    }
  }

  /// Gets all contacts on the device (names and numbers)
  Future<List<Map<String, String>>> getContacts() async {
    try {
      final result = await _channel.invokeMethod('getContacts');
      if (result == null) return [];
      return (result as List).map((e) => Map<String, String>.from(e as Map)).toList();
    } catch (e) {
      return [];
    }
  }
}