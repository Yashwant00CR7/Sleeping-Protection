import 'dart:math';
import 'package:flutter/material.dart';
import '../services/native_bridge.dart';

class LogScreen extends StatefulWidget {
  const LogScreen({super.key});

  @override
  State<LogScreen> createState() => _LogScreenState();
}

class _LogScreenState extends State<LogScreen> {
  final NativeBridge _bridge = NativeBridge();
  List<LogEntry> _entries = [];
  List<String> _whitelist = [];
  final Map<String, String> _contactNames = {};
  bool _isLoading = true;

  @override
  void initState() {
    super.initState();
    _loadLog();
  }

  Future<void> _loadLog() async {
    final entries = await _bridge.getLog();
    try {
      final settings = await _bridge.getSettings();
      _whitelist = settings.whitelist;
    } catch (_) {}
    if (mounted) {
      setState(() {
        _entries = entries;
        _isLoading = false;
      });
      _loadContactNames();
    }
  }

  Future<void> _loadContactNames() async {
    for (final entry in _entries) {
      final number = entry.callerId;
      if (number.isNotEmpty && !_contactNames.containsKey(number)) {
        final name = await _bridge.getContactName(number);
        if (name != null && name.isNotEmpty) {
          if (mounted) {
            setState(() {
              _contactNames[number] = name;
            });
          }
        }
      }
    }
  }

  Future<void> _addToWhitelist(String number) async {
    await _bridge.addToWhitelist(number);
    await _loadLog();
    if (mounted) {
      final contactName = _contactNames[number];
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          backgroundColor: const Color(0xFF1E233D),
          content: Text(
            'ADDED ${contactName ?? number} TO TRUSTED LIST',
            style: const TextStyle(color: Color(0xFFE2C98A), fontFamily: 'Courier', letterSpacing: 1.0),
          ),
        ),
      );
    }
  }

  Future<void> _clearLog() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        backgroundColor: const Color(0xFF0F1224),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
        ),
        title: const Text(
          'PURGE LOGS',
          style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold, color: Color(0xFFE2C98A)),
        ),
        content: const Text(
          'Are you sure you want to permanently delete all historical activity logs?',
          style: TextStyle(color: Colors.white),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('CANCEL', style: TextStyle(color: Colors.grey, fontFamily: 'Courier')),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: const Color(0xFFFF6B6B),
              foregroundColor: Colors.white,
            ),
            onPressed: () => Navigator.pop(context, true),
            child: const Text('PURGE', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
          ),
        ],
      ),
    );

    if (confirmed == true) {
      await _bridge.clearLog();
      _loadLog();
    }
  }

  String _formatTimestamp(String timestamp) {
    try {
      final parts = timestamp.split('T');
      if (parts.length < 2) return timestamp;
      final datePart = parts[0];
      final timePart = parts[1].split('.')[0];
      return '$datePart  $timePart';
    } catch (e) {
      return timestamp;
    }
  }

  bool _isWhitelisted(String number) {
    if (number.isEmpty) return false;
    final cleanNum = number.replaceAll(RegExp(r'[^0-9]'), '');
    if (cleanNum.isEmpty) return false;

    for (final whitelisted in _whitelist) {
      final cleanWhite = whitelisted.replaceAll(RegExp(r'[^0-9]'), '');
      if (cleanNum == cleanWhite) return true;

      final matchLength = min(cleanNum.length, min(cleanWhite.length, 10));
      if (matchLength >= 7) {
        final suffixNum = cleanNum.substring(cleanNum.length - matchLength);
        final suffixWhite = cleanWhite.substring(cleanWhite.length - matchLength);
        if (suffixNum == suffixWhite) return true;
      }
    }
    return false;
  }

  IconData _getEventIcon(String eventType) {
    switch (eventType) {
      case 'call':
        return Icons.phone_outlined;
      case 'sms':
        return Icons.sms_outlined;
      case 'emergency_override':
        return Icons.warning_amber_outlined;
      default:
        return Icons.info_outline;
    }
  }

  Color _getDecisionColor(String decision) {
    switch (decision.toLowerCase()) {
      case 'allow':
        return const Color(0xFFE2C98A); // gold
      case 'silence':
        return const Color(0xFF5C7CFA); // indigo
      case 'emergency_override':
      case 'bypass':
        return const Color(0xFFFF6B6B); // red alert
      default:
        return Colors.grey;
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF070913),
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        leading: IconButton(
          icon: const Icon(Icons.arrow_back_ios_new, color: Color(0xFFE2C98A), size: 20),
          onPressed: () => Navigator.pop(context),
        ),
        title: const Text(
          'HISTORY LOG',
          style: TextStyle(
            fontFamily: 'Courier',
            fontWeight: FontWeight.w700,
            letterSpacing: 2.0,
            color: Color(0xFFE2C98A),
          ),
        ),
        centerTitle: true,
        actions: [
          if (_entries.isNotEmpty)
            IconButton(
              icon: const Icon(Icons.delete_sweep_outlined, color: Color(0xFFFF6B6B)),
              onPressed: _clearLog,
              tooltip: 'Purge all logs',
            ),
        ],
      ),
      body: Stack(
        children: [
          // Background
          Positioned.fill(
            child: CustomPaint(
              painter: _StarfieldPainter(),
            ),
          ),

          SafeArea(
            child: _isLoading
                ? const Center(
                    child: CircularProgressIndicator(
                      valueColor: AlwaysStoppedAnimation<Color>(Color(0xFFE2C98A)),
                    ),
                  )
                : _entries.isEmpty
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(32),
                          child: Column(
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Container(
                                padding: const EdgeInsets.all(20),
                                decoration: BoxDecoration(
                                  color: const Color(0xFF0F1224),
                                  shape: BoxShape.circle,
                                  border: Border.all(color: const Color(0xFF1D223F), width: 1.5),
                                ),
                                child: const Icon(
                                  Icons.history_toggle_off_outlined,
                                  size: 48,
                                  color: Color(0xFFE2C98A),
                                ),
                              ),
                              const SizedBox(height: 24),
                              const Text(
                                'SYSTEM LOG VACANT',
                                style: TextStyle(
                                  fontFamily: 'Courier',
                                  fontWeight: FontWeight.bold,
                                  fontSize: 16,
                                  letterSpacing: 1.5,
                                  color: Colors.white,
                                ),
                              ),
                              const SizedBox(height: 10),
                              Text(
                                'Incoming communications, silencing decisions, and emergency bypass overrides will be indexed here.',
                                textAlign: TextAlign.center,
                                style: TextStyle(
                                  color: Colors.white.withValues(alpha: 0.5),
                                  fontSize: 12.5,
                                  height: 1.45,
                                ),
                              ),
                            ],
                          ),
                        ),
                      )
                    : ListView.builder(
                        padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
                        itemCount: _entries.length,
                        itemBuilder: (context, index) {
                          final entry = _entries[index];
                          final color = _getDecisionColor(entry.decision);
                          return Container(
                            margin: const EdgeInsets.only(bottom: 12),
                            decoration: BoxDecoration(
                              color: const Color(0xFF0F1224),
                              borderRadius: BorderRadius.circular(16),
                              border: Border.all(color: const Color(0xFF1D223F), width: 1.5),
                            ),
                            child: Padding(
                              padding: const EdgeInsets.all(16),
                              child: Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Container(
                                    padding: const EdgeInsets.all(10),
                                    decoration: BoxDecoration(
                                      color: const Color(0xFF15182C),
                                      shape: BoxShape.circle,
                                      border: Border.all(color: const Color(0xFF1E234A), width: 1),
                                    ),
                                    child: Icon(
                                      _getEventIcon(entry.eventType),
                                      color: color,
                                      size: 20,
                                    ),
                                  ),
                                  const SizedBox(width: 16),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment: CrossAxisAlignment.start,
                                      children: [
                                        Row(
                                          crossAxisAlignment: CrossAxisAlignment.start,
                                          children: [
                                            Expanded(
                                              child: Column(
                                                crossAxisAlignment: CrossAxisAlignment.start,
                                                children: [
                                                  Text(
                                                    _contactNames[entry.callerId] ?? entry.callerId,
                                                    overflow: TextOverflow.ellipsis,
                                                    style: const TextStyle(
                                                      fontFamily: 'Courier',
                                                      color: Colors.white,
                                                      fontWeight: FontWeight.bold,
                                                      fontSize: 15,
                                                    ),
                                                  ),
                                                  if (_contactNames[entry.callerId] != null) ...[
                                                    const SizedBox(height: 2),
                                                    Text(
                                                      entry.callerId,
                                                      style: TextStyle(
                                                        fontFamily: 'Courier',
                                                        color: Colors.white.withValues(alpha: 0.5),
                                                        fontSize: 12,
                                                      ),
                                                    ),
                                                  ],
                                                ],
                                              ),
                                            ),
                                            const SizedBox(width: 8),
                                            Container(
                                              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                                              decoration: BoxDecoration(
                                                color: color.withValues(alpha: 0.1),
                                                borderRadius: BorderRadius.circular(6),
                                                border: Border.all(color: color.withValues(alpha: 0.3), width: 1),
                                              ),
                                              child: Text(
                                                entry.decision.toUpperCase(),
                                                style: TextStyle(
                                                  fontFamily: 'Courier',
                                                  fontSize: 9,
                                                  fontWeight: FontWeight.bold,
                                                  color: color,
                                                ),
                                              ),
                                            ),
                                          ],
                                        ),
                                        const SizedBox(height: 6),
                                        Row(
                                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                                          children: [
                                            Expanded(
                                              child: Text(
                                                _formatTimestamp(entry.timestamp),
                                                style: const TextStyle(
                                                  fontFamily: 'Courier',
                                                  color: Colors.grey,
                                                  fontSize: 11,
                                                ),
                                                overflow: TextOverflow.ellipsis,
                                              ),
                                            ),
                                            if (entry.callerId.isNotEmpty &&
                                                entry.callerId != 'Unknown number' &&
                                                !_isWhitelisted(entry.callerId)) ...[
                                              const SizedBox(width: 8),
                                              GestureDetector(
                                                onTap: () => _addToWhitelist(entry.callerId),
                                                child: Row(
                                                  mainAxisSize: MainAxisSize.min,
                                                  children: const [
                                                    Icon(Icons.person_add_alt_1_outlined, size: 14, color: Color(0xFFE2C98A)),
                                                    SizedBox(width: 4),
                                                    Text(
                                                      'TRUST',
                                                      style: TextStyle(
                                                        fontFamily: 'Courier',
                                                        color: Color(0xFFE2C98A),
                                                        fontWeight: FontWeight.bold,
                                                        fontSize: 10,
                                                        letterSpacing: 0.5,
                                                      ),
                                                    ),
                                                  ],
                                                ),
                                              ),
                                            ],
                                          ],
                                        ),
                                        if (entry.message != null && entry.message!.isNotEmpty) ...[
                                          const SizedBox(height: 8),
                                          Container(
                                            width: double.infinity,
                                            padding: const EdgeInsets.all(10),
                                            decoration: BoxDecoration(
                                              color: const Color(0xFF15182C),
                                              borderRadius: BorderRadius.circular(8),
                                            ),
                                            child: Text(
                                              entry.message!,
                                              style: TextStyle(
                                                color: Colors.white.withValues(alpha: 0.7),
                                                fontSize: 12,
                                                height: 1.35,
                                              ),
                                            ),
                                          ),
                                        ],
                                      ],
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          );
                        },
                      ),
          ),
        ],
      ),
    );
  }
}

class _StarfieldPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final rand = Random(97531);
    final backgroundPaint = Paint()..color = const Color(0xFF070913);
    canvas.drawRect(Rect.fromLTWH(0, 0, size.width, size.height), backgroundPaint);

    final starPaint = Paint()..style = PaintingStyle.fill;
    for (int i = 0; i < 30; i++) {
      final x = rand.nextDouble() * size.width;
      final y = rand.nextDouble() * size.height;
      final starSize = rand.nextDouble() * 1.0 + 0.3;
      final starOpacity = rand.nextDouble() * 0.4 + 0.1;

      starPaint.color = Colors.white.withValues(alpha: starOpacity);
      canvas.drawCircle(Offset(x, y), starSize, starPaint);
    }
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}
