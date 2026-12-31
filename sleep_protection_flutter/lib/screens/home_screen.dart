import 'dart:math';
import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';
import '../services/native_bridge.dart';
import 'schedule_screen.dart';
import 'whitelist_screen.dart';
import 'log_screen.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with SingleTickerProviderStateMixin {
  final NativeBridge _bridge = NativeBridge();
  AppSettings? _settings;
  bool _serviceRunning = false;
  bool _dndAccessGranted = false;
  bool _notificationAccessGranted = false;
  bool _callLogGranted = true;
  bool _systemDndActive = false;

  late AnimationController _glowController;
  late Animation<double> _glowAnimation;

  @override
  void initState() {
    super.initState();
    _glowController = AnimationController(
      vsync: this,
      duration: const Duration(seconds: 4),
    )..repeat(reverse: true);

    _glowAnimation = Tween<double>(begin: 0.2, end: 0.8).animate(
      CurvedAnimation(parent: _glowController, curve: Curves.easeInOut),
    );

    _initialize();
  }

  @override
  void dispose() {
    _glowController.dispose();
    super.dispose();
  }

  Future<void> _initialize() async {
    await _requestPermissions();
    await _loadSettings();
    await _checkServiceStatus();
  }

  Future<void> _requestPermissions() async {
    final results = await [
      Permission.phone,
      Permission.sms,
      Permission.notification,
      Permission.contacts,
    ].request();

    final permanentlyDenied = results.entries
        .where((e) => e.value == PermissionStatus.permanentlyDenied)
        .map((e) => e.key.toString())
        .toList();
    if (permanentlyDenied.isNotEmpty && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          backgroundColor: const Color(0xFF1E233D),
          content: const Text(
            'Permissions required for background intercept. Tap to open Settings.',
            style: TextStyle(color: Color(0xFFE2C98A), fontFamily: 'Courier'),
          ),
          action: SnackBarAction(
            label: 'SETTINGS',
            textColor: const Color(0xFF4DABF7),
            onPressed: openAppSettings,
          ),
          duration: const Duration(seconds: 8),
        ),
      );
    }
  }

  Future<void> _loadSettings() async {
    try {
      final settings = await _bridge.getSettings();
      if (mounted) {
        setState(() {
          _settings = settings;
        });
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Error loading settings: $e')),
        );
      }
    }
  }

  Future<void> _checkServiceStatus() async {
    try {
      final dndAccess = await _bridge.canAccessDnd();
      final notifAccess = await _bridge.canAccessNotifications();
      final callLogAccess = await _bridge.hasCallLogPermission();
      final serviceRunning = await _bridge.isDndEnabled();
      final sysDnd = await _bridge.isSystemDndActive();
      if (mounted) {
        setState(() {
          _dndAccessGranted = dndAccess;
          _notificationAccessGranted = notifAccess;
          _callLogGranted = callLogAccess;
          _serviceRunning = serviceRunning;
          _systemDndActive = sysDnd;
        });
      }
    } catch (e) {
      // Ignore
    }
  }

  Future<void> _toggleProtection(bool enabled) async {
    if (!_dndAccessGranted && enabled) {
      final proceed = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          backgroundColor: const Color(0xFF0F1224),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(20),
            side: const BorderSide(color: Color(0xFFE2C98A), width: 1),
          ),
          title: const Row(
            children: [
              Icon(Icons.shield, color: Color(0xFFE2C98A)),
              SizedBox(width: 10),
              Text(
                'DND Access Required',
                style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold, fontSize: 18),
              ),
            ],
          ),
          content: const Text(
            'Sleep Protection silences calls and automatically replies to SMS during sleep.\n\n'
            'Please grant Do Not Disturb access on the next screen.',
            style: TextStyle(color: Colors.white70, height: 1.5),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('CANCEL', style: TextStyle(color: Colors.grey, fontFamily: 'Courier')),
            ),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: const Color(0xFFE2C98A),
                foregroundColor: Colors.black,
              ),
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('GRANT ACCESS', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ],
        ),
      );
      if (proceed == true) {
        await _bridge.openDndAccessSettings();
        await Future.delayed(const Duration(seconds: 2));
        await _checkServiceStatus();
        if (mounted) {
          final dndAccess = await _bridge.canAccessDnd();
          if (!mounted) return;
          if (!dndAccess) {
            ScaffoldMessenger.of(context).showSnackBar(
              const SnackBar(
                backgroundColor: Color(0xFFFF6B6B),
                content: Text('DND Access was not granted.', style: TextStyle(fontFamily: 'Courier')),
              ),
            );
          }
          return;
        }
      } else {
        return;
      }
    }

    await _bridge.setProtectionEnabled(enabled);
    await _checkServiceStatus();
    await _loadSettings();
  }

  Future<void> _handleBatteryOptimization() async {
    await _bridge.openBatteryOptimizationSettings();
  }

  String _formatTime(String time24) {
    try {
      final parts = time24.split(':');
      if (parts.length != 2) return time24;
      final hour = int.parse(parts[0]);
      final minute = int.parse(parts[1]);
      final amPm = hour < 12 ? 'AM' : 'PM';
      final hour12 = hour % 12 == 0 ? 12 : hour % 12;
      return '${hour12.toString().padLeft(2, '0')}:${minute.toString().padLeft(2, '0')} $amPm';
    } catch (e) {
      return time24;
    }
  }

  double _parseTimeToHourFraction(String timeStr) {
    try {
      final parts = timeStr.split(':');
      if (parts.length == 2) {
        final hour = int.parse(parts[0]);
        final min = int.parse(parts[1]);
        return hour + (min / 60.0);
      }
    } catch (_) {}
    return 0.0;
  }

  @override
  Widget build(BuildContext context) {
    final enabled = _settings?.protectionEnabled ?? false;
    final isActive = enabled && _serviceRunning;

    return Scaffold(
      body: Stack(
        children: [
          // Dark background
          Positioned.fill(
            child: CustomPaint(
              painter: StarfieldPainter(isActive: isActive),
            ),
          ),

          // Outer subtle glow
          AnimatedBuilder(
            animation: _glowAnimation,
            builder: (context, child) {
              return Positioned(
                top: -150,
                left: -150,
                right: -150,
                height: 500,
                child: Opacity(
                  opacity: isActive ? _glowAnimation.value * 0.45 : 0.05,
                  child: Container(
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      gradient: RadialGradient(
                        colors: [
                          const Color(0xFF5C7CFA).withValues(alpha: 0.5),
                          const Color(0xFFE2C98A).withValues(alpha: 0.1),
                          Colors.transparent,
                        ],
                      ),
                    ),
                  ),
                ),
              );
            },
          ),

          // Main layout content
          SafeArea(
            child: RefreshIndicator(
              color: const Color(0xFFE2C98A),
              backgroundColor: const Color(0xFF0E1122),
              onRefresh: () async {
                await _checkServiceStatus();
                await _loadSettings();
              },
              child: ListView(
                padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
                children: [
                  _buildHeader(),
                  const SizedBox(height: 24),

                  // Interactive Sleep Protection Ring Widget
                  Center(child: _buildSleepRing(isActive)),
                  const SizedBox(height: 32),

                  if (!_dndAccessGranted) ...[
                    _buildSetupBanner(),
                    const SizedBox(height: 16),
                  ],

                  if (!_notificationAccessGranted) ...[
                    _buildVoipSetupBanner(),
                    const SizedBox(height: 16),
                  ],

                  if (!_callLogGranted) ...[
                    _buildCallLogBanner(),
                    const SizedBox(height: 16),
                  ],

                  if (_systemDndActive && !enabled) ...[
                    _buildDndStuckBanner(),
                    const SizedBox(height: 20),
                  ],

                  _buildPrimarySwitchCard(enabled, isActive),
                  const SizedBox(height: 20),

                  _buildScheduleCard(),
                  const SizedBox(height: 20),

                  _buildGridOptions(),
                  const SizedBox(height: 32),

                  _buildFooterInfo(),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildHeader() {
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'SLEEP PROTECTION',
              style: TextStyle(
                fontFamily: 'Courier',
                fontSize: 14,
                letterSpacing: 2.0,
                fontWeight: FontWeight.bold,
                color: const Color(0xFFE2C98A).withValues(alpha: 0.7),
              ),
            ),
            const SizedBox(height: 4),
            Text(
              'Status Monitor',
              style: TextStyle(
                fontSize: 26,
                fontWeight: FontWeight.w300,
                color: Colors.white.withValues(alpha: 0.95),
              ),
            ),
          ],
        ),
        Row(
          children: [
            IconButton(
              icon: const Icon(Icons.refresh, color: Color(0xFFE2C98A), size: 22),
              onPressed: () async {
                await _checkServiceStatus();
                await _loadSettings();
              },
            ),
            IconButton(
              icon: const Icon(Icons.info_outline, color: Color(0xFF5C7CFA), size: 22),
              onPressed: () => _showHelpDialog(context),
            ),
          ],
        )
      ],
    );
  }

  Widget _buildSleepRing(bool isActive) {
    final sleepStart = _settings?.sleepStart ?? "23:00";
    final sleepEnd = _settings?.sleepEnd ?? "08:00";

    final startHour = _parseTimeToHourFraction(sleepStart);
    final endHour = _parseTimeToHourFraction(sleepEnd);

    return AnimatedBuilder(
      animation: _glowAnimation,
      builder: (context, child) {
        return Container(
          width: 230,
          height: 230,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            boxShadow: [
              BoxShadow(
                color: isActive
                    ? const Color(0xFF5C7CFA).withValues(alpha: _glowAnimation.value * 0.25)
                    : Colors.transparent,
                blurRadius: 30,
                spreadRadius: 5,
              )
            ],
          ),
          child: CustomPaint(
            painter: SleepRingPainter(
              startHourFraction: startHour,
              endHourFraction: endHour,
              isActive: isActive,
              glowIntensity: _glowAnimation.value,
            ),
          ),
        );
      },
    );
  }

  Widget _buildSetupBanner() {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF2C1E21),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFFFF6B6B).withValues(alpha: 0.4), width: 1),
      ),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.error_outline, color: Color(0xFFFF6B6B), size: 20),
              const SizedBox(width: 8),
              Text(
                'DND ACCESS REQUIRED',
                style: TextStyle(
                  fontFamily: 'Courier',
                  fontWeight: FontWeight.bold,
                  color: const Color(0xFFFF6B6B).withValues(alpha: 0.9),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          const Text(
            'Permission required to silences calls & auto-reply. Tap action to enable.',
            style: TextStyle(color: Colors.white70, fontSize: 13, height: 1.4),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton.icon(
              style: TextButton.styleFrom(
                foregroundColor: const Color(0xFFE2C98A),
              ),
              onPressed: () async {
                await _bridge.openDndAccessSettings();
                await Future.delayed(const Duration(seconds: 2));
                await _checkServiceStatus();
              },
              icon: const Icon(Icons.settings, size: 16),
              label: const Text('GRANT', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildVoipSetupBanner() {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF131A2E),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF5C7CFA).withValues(alpha: 0.45), width: 1),
      ),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.notifications_active_outlined, color: Color(0xFF5C7CFA), size: 20),
              const SizedBox(width: 8),
              Text(
                'VOIP CALL SHIELD',
                style: TextStyle(
                  fontFamily: 'Courier',
                  fontWeight: FontWeight.bold,
                  color: const Color(0xFF5C7CFA).withValues(alpha: 0.95),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          const Text(
            'Enable Notification Access to silence & auto-reply to internet calls from WhatsApp, Instagram, Snapchat, Telegram, Messenger & Signal.',
            style: TextStyle(color: Colors.white70, fontSize: 13, height: 1.4),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton.icon(
              style: TextButton.styleFrom(
                foregroundColor: const Color(0xFFE2C98A),
              ),
              onPressed: () async {
                await _bridge.openNotificationAccessSettings();
                await Future.delayed(const Duration(seconds: 2));
                await _checkServiceStatus();
              },
              icon: const Icon(Icons.settings, size: 16),
              label: const Text('ENABLE', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildCallLogBanner() {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF2B2314),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFFE2C98A).withValues(alpha: 0.45), width: 1),
      ),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.call_outlined, color: Color(0xFFE2C98A), size: 20),
              const SizedBox(width: 8),
              Text(
                'CALL LOG ACCESS REQUIRED',
                style: TextStyle(
                  fontFamily: 'Courier',
                  fontWeight: FontWeight.bold,
                  color: const Color(0xFFE2C98A).withValues(alpha: 0.95),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          const Text(
            'Android hides incoming caller numbers without Call Log permission, which prevents allow-listed calls from ringing through and SMS replies from sending.',
            style: TextStyle(color: Colors.white70, fontSize: 13, height: 1.4),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton.icon(
              style: TextButton.styleFrom(
                foregroundColor: const Color(0xFFE2C98A),
              ),
              onPressed: () async {
                await openAppSettings();
                await Future.delayed(const Duration(seconds: 2));
                await _checkServiceStatus();
              },
              icon: const Icon(Icons.settings, size: 16),
              label: const Text('OPEN SETTINGS', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDndStuckBanner() {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF2C1E21),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFFFF6B6B).withValues(alpha: 0.5), width: 1),
      ),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.do_not_disturb_on_outlined, color: Color(0xFFFF6B6B), size: 20),
              const SizedBox(width: 8),
              Text(
                'SYSTEM DND IS STILL ON',
                style: TextStyle(
                  fontFamily: 'Courier',
                  fontWeight: FontWeight.bold,
                  color: const Color(0xFFFF6B6B).withValues(alpha: 0.95),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          const Text(
            'Sleep Protection is off, but Android Do Not Disturb is still active on your phone.',
            style: TextStyle(color: Colors.white70, fontSize: 13, height: 1.4),
          ),
          const SizedBox(height: 12),
          Align(
            alignment: Alignment.centerRight,
            child: TextButton.icon(
              style: TextButton.styleFrom(
                foregroundColor: const Color(0xFFE2C98A),
              ),
              onPressed: () async {
                await _bridge.disableDndNow();
                await _checkServiceStatus();
              },
              icon: const Icon(Icons.do_not_disturb_off_outlined, size: 16),
              label: const Text('TURN OFF DND', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPrimarySwitchCard(bool enabled, bool isActive) {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF0F1224),
        borderRadius: BorderRadius.circular(20),
        border: Border.all(
          color: enabled
              ? const Color(0xFFE2C98A).withValues(alpha: 0.35)
              : const Color(0xFF1D223F),
          width: 1.5,
        ),
      ),
      padding: const EdgeInsets.all(20),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  enabled ? 'PROTECTION ARMED' : 'SHIELD INACTIVE',
                  style: TextStyle(
                    fontFamily: 'Courier',
                    fontWeight: FontWeight.bold,
                    letterSpacing: 1.0,
                    color: enabled ? const Color(0xFFE2C98A) : Colors.grey,
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  enabled
                      ? (isActive ? 'Currently intercepting incoming noise' : 'Ready, waiting for sleep schedule')
                      : 'Tap toggler to enter silent sleep mode',
                  style: const TextStyle(color: Colors.white60, fontSize: 12.5),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),
          Switch.adaptive(
            value: enabled,
            activeThumbColor: const Color(0xFFE2C98A),
            activeTrackColor: const Color(0xFF1E284A),
            inactiveThumbColor: Colors.grey.shade400,
            inactiveTrackColor: const Color(0xFF15182C),
            onChanged: _toggleProtection,
          ),
        ],
      ),
    );
  }

  Widget _buildScheduleCard() {
    final sleepStart = _settings?.sleepStart ?? "23:00";
    final sleepEnd = _settings?.sleepEnd ?? "08:00";

    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF0A0C16),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF1D223F), width: 1),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(16),
          onTap: () async {
            await Navigator.push(
              context,
              MaterialPageRoute(
                builder: (_) => ScheduleScreen(
                  initialStart: sleepStart,
                  initialEnd: sleepEnd,
                ),
              ),
            );
            _loadSettings();
          },
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: const Color(0xFF181C33),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: const Icon(Icons.bedtime_outlined, color: Color(0xFFE2C98A), size: 22),
                ),
                const SizedBox(width: 16),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        'Sleep Hours Window',
                        style: TextStyle(color: Colors.white, fontWeight: FontWeight.bold, fontSize: 14.5),
                      ),
                      const SizedBox(height: 3),
                      Text(
                        '${_formatTime(sleepStart)}  →  ${_formatTime(sleepEnd)}',
                        style: TextStyle(
                          color: const Color(0xFFE2C98A).withValues(alpha: 0.85),
                          fontFamily: 'Courier',
                          fontSize: 13,
                        ),
                      ),
                    ],
                  ),
                ),
                const Icon(Icons.chevron_right, color: Colors.grey, size: 20),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildGridOptions() {
    final whitelistCount = _settings?.whitelist.length ?? 0;
    final tempCount = _settings?.tempAllowlist.length ?? 0;
    final whitelistDesc = tempCount > 0
        ? '$whitelistCount trusted · $tempCount temp'
        : '$whitelistCount trusted ones';

    return GridView.count(
      shrinkWrap: true,
      physics: const NeverScrollableScrollPhysics(),
      crossAxisCount: 2,
      mainAxisSpacing: 16,
      crossAxisSpacing: 16,
      childAspectRatio: 1.45,
      children: [
        _buildGridItem(
          icon: Icons.people_outline,
          title: 'Whitelist',
          desc: whitelistDesc,
          color: const Color(0xFFE2C98A),
          onTap: () async {
            await Navigator.push(
              context,
              MaterialPageRoute(
                builder: (_) => WhitelistScreen(
                  initialWhitelist: _settings?.whitelist ?? [],
                  initialTempAllowlist: _settings?.tempAllowlist ?? [],
                ),
              ),
            );
            _loadSettings();
          },
        ),
        _buildGridItem(
          icon: Icons.history,
          title: 'History Log',
          desc: 'Analyze activity',
          color: const Color(0xFF5C7CFA),
          onTap: () {
            Navigator.push(
              context,
              MaterialPageRoute(builder: (_) => const LogScreen()),
            );
          },
        ),
        _buildGridItem(
          icon: Icons.phonelink_erase_outlined,
          title: 'DND Policy',
          desc: _dndAccessGranted ? 'Configured' : 'Needs Setup',
          color: _dndAccessGranted ? Colors.green : const Color(0xFFFF6B6B),
          onTap: () async {
            await _bridge.openDndAccessSettings();
            await Future.delayed(const Duration(seconds: 2));
            await _checkServiceStatus();
          },
        ),
        _buildGridItem(
          icon: Icons.battery_saver_outlined,
          title: 'Battery Shield',
          desc: 'Keep app alive',
          color: Colors.cyanAccent.shade700,
          onTap: _handleBatteryOptimization,
        ),
      ],
    );
  }

  Widget _buildGridItem({
    required IconData icon,
    required String title,
    required String desc,
    required Color color,
    required VoidCallback onTap,
  }) {
    return Container(
      decoration: BoxDecoration(
        color: const Color(0xFF0F1224),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: const Color(0xFF1D223F), width: 1),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(16),
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Icon(icon, color: color, size: 24),
                Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      title,
                      style: const TextStyle(color: Colors.white, fontWeight: FontWeight.bold, fontSize: 14),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      desc,
                      style: const TextStyle(color: Colors.white54, fontSize: 11),
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                )
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildFooterInfo() {
    return Column(
      children: [
        const Text(
          'SLEEP CALL BYPASS RULE',
          style: TextStyle(
            fontFamily: 'Courier',
            fontSize: 11,
            letterSpacing: 1.5,
            color: Colors.grey,
            fontWeight: FontWeight.bold,
          ),
        ),
        const SizedBox(height: 8),
        Container(
          width: double.infinity,
          decoration: BoxDecoration(
            color: const Color(0xFF06070D),
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: const Color(0xFF15182C), width: 1),
          ),
          padding: const EdgeInsets.all(12),
          child: const Text(
            'Non-allow-listed callers (Phone, WhatsApp, Instagram, Snapchat & more) during sleep hours are silenced and prompted by Eshaan\'s bot. If they reply "YES", they are temporarily allow-listed for this sleep window.',
            style: TextStyle(color: Colors.white38, fontSize: 11.5, height: 1.45),
            textAlign: TextAlign.center,
          ),
        ),
        const SizedBox(height: 20),
      ],
    );
  }

  void _showHelpDialog(BuildContext context) {
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF0F1224),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: const BorderSide(color: Color(0xFFE2C98A), width: 1),
        ),
        title: const Text(
          'Sleep Protection Details',
          style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold, color: Color(0xFFE2C98A)),
        ),
        content: const SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                'This app silences incoming phone & internet calls and auto-replies during your sleep hours completely offline.\n',
                style: TextStyle(color: Colors.white),
              ),
              Text(
                '• Allow list: trusted callers ring through immediately.\n'
                '• Internet calls: enable Notification Access to trace WhatsApp, Instagram, Snapchat, Telegram, Messenger & Signal calls.\n'
                '• Reply YES/NO: replying "YES" temporarily allow-lists the caller for the rest of this sleep window and sends a confirmation reply.\n'
                '• Fully local: no internet connection, no servers, zero telemetry.',
                style: TextStyle(color: Colors.white60, height: 1.5),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('GOT IT', style: TextStyle(color: Color(0xFFE2C98A), fontFamily: 'Courier', fontWeight: FontWeight.bold)),
          ),
        ],
      ),
    );
  }
}

class SleepRingPainter extends CustomPainter {
  final double startHourFraction;
  final double endHourFraction;
  final bool isActive;
  final double glowIntensity;

  SleepRingPainter({
    required this.startHourFraction,
    required this.endHourFraction,
    required this.isActive,
    required this.glowIntensity,
  });

  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final radius = min(size.width, size.height) / 2 - 12;

    // Draw background outer ring track
    final trackPaint = Paint()
      ..color = const Color(0xFF1E223F).withValues(alpha: 0.3)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 3;
    canvas.drawCircle(center, radius, trackPaint);

    // Calculate arc angles (24-hour clock mapped to 360 degrees)
    // 0h starts at bottom (6 o'clock position in standard view, but let's map 12h to top, 0h to bottom or top)
    // In our system, let's map 0h/midnight to the top (-pi/2)
    final startAngle = -pi / 2 + (startHourFraction / 24.0) * 2 * pi;
    double sweepAngle = ((endHourFraction - startHourFraction) / 24.0) * 2 * pi;
    if (sweepAngle < 0) {
      sweepAngle += 2 * pi;
    }

    // Draw active sleep range arc
    final arcPaint = Paint()
      ..shader = RadialGradient(
        colors: [
          isActive
              ? const Color(0xFFE2C98A).withValues(alpha: 0.8)
              : const Color(0xFFE2C98A).withValues(alpha: 0.3),
          const Color(0xFF5C7CFA).withValues(alpha: 0.1),
        ],
      ).createShader(Rect.fromCircle(center: center, radius: radius))
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round
      ..strokeWidth = 6;

    canvas.drawArc(
      Rect.fromCircle(center: center, radius: radius),
      startAngle,
      sweepAngle,
      false,
      arcPaint,
    );

    // Glowing dot indicating current hour
    final now = DateTime.now();
    final nowHourFraction = now.hour + (now.minute / 60.0);
    final nowAngle = -pi / 2 + (nowHourFraction / 24.0) * 2 * pi;
    final nowPos = Offset(
      center.dx + radius * cos(nowAngle),
      center.dy + radius * sin(nowAngle),
    );

    final dotPaint = Paint()
      ..color = isActive ? const Color(0xFF4DABF7) : Colors.grey
      ..style = PaintingStyle.fill;

    final glowPaint = Paint()
      ..color = (isActive ? const Color(0xFF4DABF7) : Colors.grey).withValues(alpha: isActive ? 0.4 * glowIntensity : 0.1)
      ..style = PaintingStyle.fill;

    canvas.drawCircle(nowPos, 10 + (isActive ? 4 * glowIntensity : 0), glowPaint);
    canvas.drawCircle(nowPos, 5, dotPaint);

    // Draw moon in center
    final moonCenter = center;
    final moonRadius = radius * 0.42;

    if (isActive) {
      // Pulsing glow sphere behind the moon
      final moonGlowPaint = Paint()
        ..color = const Color(0xFF5C7CFA).withValues(alpha: 0.12 * glowIntensity)
        ..style = PaintingStyle.fill;
      canvas.drawCircle(moonCenter, moonRadius * 1.5, moonGlowPaint);
    }

    // Draw Crescent Moon
    final moonPaint = Paint()
      ..color = isActive ? const Color(0xFFE2C98A) : const Color(0xFF40476D)
      ..style = PaintingStyle.fill;

    final moonPath = Path();
    // Outer arc of moon
    moonPath.addArc(
      Rect.fromCircle(center: moonCenter, radius: moonRadius),
      -pi / 2,
      pi,
    );
    // Inner arc of moon (which clips it to make a crescent)
    moonPath.arcToPoint(
      Offset(moonCenter.dx, moonCenter.dy - moonRadius),
      radius: Radius.circular(moonRadius * 0.8),
      clockwise: true,
    );
    moonPath.close();

    canvas.drawPath(moonPath, moonPaint);

    // Subtle glow effects around the moon
    final rand = Random(42);
    for (int i = 0; i < 6; i++) {
      final angle = rand.nextDouble() * 2 * pi;
      final dist = moonRadius * 1.35 + rand.nextDouble() * 20;
      final starPos = Offset(
        center.dx + dist * cos(angle),
        center.dy + dist * sin(angle),
      );
      final starOpacity = (rand.nextDouble() * 0.5 + 0.3) * (isActive ? glowIntensity : 0.2);
      final starPaint = Paint()
        ..color = Colors.white.withValues(alpha: starOpacity)
        ..style = PaintingStyle.fill;
      canvas.drawCircle(starPos, rand.nextDouble() * 1.5 + 0.5, starPaint);
    }
  }

  @override
  bool shouldRepaint(covariant SleepRingPainter oldDelegate) {
    return oldDelegate.startHourFraction != startHourFraction ||
        oldDelegate.endHourFraction != endHourFraction ||
        oldDelegate.isActive != isActive ||
        oldDelegate.glowIntensity != glowIntensity;
  }
}

class StarfieldPainter extends CustomPainter {
  final bool isActive;
  StarfieldPainter({required this.isActive});

  @override
  void paint(Canvas canvas, Size size) {
    final rand = Random(12345);
    final backgroundPaint = Paint()..color = const Color(0xFF070913);
    canvas.drawRect(Rect.fromLTWH(0, 0, size.width, size.height), backgroundPaint);

    // Draw stars
    final starPaint = Paint()..style = PaintingStyle.fill;
    for (int i = 0; i < 40; i++) {
      final x = rand.nextDouble() * size.width;
      final y = rand.nextDouble() * size.height;
      final starSize = rand.nextDouble() * 1.2 + 0.3;
      final starOpacity = rand.nextDouble() * (isActive ? 0.6 : 0.2) + 0.15;

      starPaint.color = Colors.white.withValues(alpha: starOpacity);
      canvas.drawCircle(Offset(x, y), starSize, starPaint);
    }
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}
