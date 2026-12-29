import 'dart:math';
import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';
import '../services/native_bridge.dart';

class WhitelistScreen extends StatefulWidget {
  final List<String> initialWhitelist;
  final List<String> initialTempAllowlist;

  const WhitelistScreen({
    super.key,
    required this.initialWhitelist,
    this.initialTempAllowlist = const [],
  });

  @override
  State<WhitelistScreen> createState() => _WhitelistScreenState();
}

class _WhitelistScreenState extends State<WhitelistScreen> {
  final NativeBridge _bridge = NativeBridge();
  late List<String> _whitelist;
  late List<String> _tempAllowlist;
  final Map<String, String> _contactNames = {};

  @override
  void initState() {
    super.initState();
    _whitelist = List.from(widget.initialWhitelist);
    _tempAllowlist = List.from(widget.initialTempAllowlist);
    _loadContactNames();
  }

  Future<void> _loadContactNames() async {
    final allNumbers = {..._whitelist, ..._tempAllowlist};
    for (final number in allNumbers) {
      if (!_contactNames.containsKey(number)) {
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

  Future<void> _removeTempNumber(String number) async {
    await _bridge.removeFromTempAllowlist(number);
    setState(() => _tempAllowlist.remove(number));
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          backgroundColor: const Color(0xFF1E233D),
          content: Text(
            'REMOVED $number FROM TEMP ALLOW-LIST',
            style: const TextStyle(color: Color(0xFFFF6B6B), fontFamily: 'Courier', letterSpacing: 1.0),
          ),
        ),
      );
    }
  }

  Future<void> _removeNumber(String number) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        backgroundColor: const Color(0xFF0F1224),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
        ),
        title: const Text(
          'REMOVE CONTACT',
          style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold, color: Color(0xFFE2C98A)),
        ),
        content: Text(
          'Are you sure you want to remove $number from your trusted contact list?',
          style: const TextStyle(color: Colors.white),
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
            child: const Text('REMOVE', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
          ),
        ],
      ),
    );

    if (confirmed == true) {
      await _bridge.removeFromWhitelist(number);
      setState(() => _whitelist.remove(number));
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            backgroundColor: const Color(0xFF1E233D),
            content: Text(
              'REMOVED $number FROM WHITELIST',
              style: const TextStyle(color: Color(0xFFFF6B6B), fontFamily: 'Courier', letterSpacing: 1.0),
            ),
          ),
        );
      }
    }
  }

  Future<void> _showAddDialog() async {
    // Check permission first
    var status = await Permission.contacts.status;
    if (!status.isGranted) {
      status = await Permission.contacts.request();
      if (!status.isGranted) {
        // If still not granted, fallback to manual entry alert dialog
        _showManualAddDialog();
        return;
      }
    }

    // Load contacts from native bridge
    List<Map<String, String>> allContacts = [];
    try {
      allContacts = await _bridge.getContacts();
    } catch (_) {}

    if (mounted) {
      showModalBottomSheet(
        context: context,
        isScrollControlled: true,
        backgroundColor: const Color(0xFF070913),
        shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
          side: BorderSide(color: Color(0xFFE2C98A), width: 1.5),
        ),
        builder: (context) {
          return _ContactPickerBottomSheet(
            contacts: allContacts,
            onContactSelected: (name, number) async {
              Navigator.pop(context);
              await _bridge.addToWhitelist(number);
              setState(() {
                if (!_whitelist.contains(number)) {
                  _whitelist.add(number);
                  _whitelist.sort();
                }
                _contactNames[number] = name;
              });
              _loadContactNames();
              if (mounted) {
                ScaffoldMessenger.of(context).showSnackBar(
                  SnackBar(
                    backgroundColor: const Color(0xFF1E233D),
                    content: Text(
                      'ADDED $name TO TRUSTED LIST',
                      style: const TextStyle(color: Color(0xFFE2C98A), fontFamily: 'Courier', letterSpacing: 1.0),
                    ),
                  ),
                );
              }
            },
            onManualAdd: () {
              Navigator.pop(context);
              _showManualAddDialog();
            },
          );
        },
      );
    }
  }

  Future<void> _showManualAddDialog() async {
    final controller = TextEditingController();
    final result = await showDialog<String>(
      context: context,
      builder: (context) {
        return AlertDialog(
          backgroundColor: const Color(0xFF0F1224),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(20),
            side: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
          ),
          title: const Text(
            'MANUAL TRUST ADD',
            style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold, color: Color(0xFFE2C98A)),
          ),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Enter trusted phone number manually.',
                style: TextStyle(color: Colors.white60, fontSize: 12, height: 1.4),
              ),
              const SizedBox(height: 16),
              TextField(
                controller: controller,
                keyboardType: TextInputType.phone,
                autofocus: true,
                style: const TextStyle(color: Colors.white, fontFamily: 'Courier'),
                decoration: const InputDecoration(
                  hintText: 'Phone number (e.g. +1234567890)',
                  hintStyle: TextStyle(color: Colors.white30, fontFamily: 'Courier'),
                  enabledBorder: UnderlineInputBorder(
                    borderSide: BorderSide(color: Color(0xFF1D223F)),
                  ),
                  focusedBorder: UnderlineInputBorder(
                    borderSide: BorderSide(color: Color(0xFFE2C98A)),
                  ),
                ),
                onSubmitted: (_) => Navigator.pop(context, controller.text.trim()),
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, ''),
              child: const Text('CANCEL', style: TextStyle(color: Colors.grey, fontFamily: 'Courier')),
            ),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: const Color(0xFFE2C98A),
                foregroundColor: Colors.black,
              ),
              onPressed: () => Navigator.pop(context, controller.text.trim()),
              child: const Text('ADD', style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold)),
            ),
          ],
        );
      },
    );

    if (result != null && result.isNotEmpty) {
      await _bridge.addToWhitelist(result);
      setState(() {
        if (!_whitelist.contains(result)) {
          _whitelist.add(result);
          _whitelist.sort();
        }
      });
      _loadContactNames();
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            backgroundColor: const Color(0xFF1E233D),
            content: Text(
              'ADDED $result TO TRUSTED LIST',
              style: const TextStyle(color: Color(0xFFE2C98A), fontFamily: 'Courier', letterSpacing: 1.0),
            ),
          ),
        );
      }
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
          'TRUSTED LIST',
          style: TextStyle(
            fontFamily: 'Courier',
            fontWeight: FontWeight.w700,
            letterSpacing: 2.0,
            color: Color(0xFFE2C98A),
          ),
        ),
        centerTitle: true,
      ),
      body: Stack(
        children: [
          // Background stars
          Positioned.fill(
            child: CustomPaint(
              painter: _StarfieldPainter(),
            ),
          ),

          SafeArea(
            child: _whitelist.isEmpty && _tempAllowlist.isEmpty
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
                              Icons.people_outline,
                              size: 48,
                              color: Color(0xFFE2C98A),
                            ),
                          ),
                          const SizedBox(height: 24),
                          const Text(
                            'NO TRUSTED CONTACTS',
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
                            'Allow-listed contacts ring through normally during sleep hours. Everyone else gets an SMS asking them to reply YES to be temporarily allow-listed.',
                            textAlign: TextAlign.center,
                            style: TextStyle(
                              color: Colors.white.withValues(alpha: 0.5),
                              fontSize: 12.5,
                              height: 1.45,
                            ),
                          ),
                          const SizedBox(height: 32),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              foregroundColor: const Color(0xFFE2C98A),
                              side: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(12),
                              ),
                              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
                            ),
                            onPressed: _showAddDialog,
                            icon: const Icon(Icons.add, size: 18),
                            label: const Text(
                              'ADD CONTACT',
                              style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold),
                            ),
                          ),
                        ],
                      ),
                    ),
                  )
                : ListView(
                    padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
                    children: [
                      if (_tempAllowlist.isNotEmpty) ...[
                        const Padding(
                          padding: EdgeInsets.only(bottom: 10),
                          child: Text(
                            'TEMPORARY (THIS SLEEP WINDOW)',
                            style: TextStyle(
                              fontFamily: 'Courier',
                              fontWeight: FontWeight.bold,
                              fontSize: 11,
                              letterSpacing: 1.4,
                              color: Color(0xFFE2C98A),
                            ),
                          ),
                        ),
                        ..._tempAllowlist.map((number) => Container(
                              margin: const EdgeInsets.only(bottom: 12),
                              decoration: BoxDecoration(
                                color: const Color(0xFF0F1224),
                                borderRadius: BorderRadius.circular(16),
                                border: Border.all(
                                  color: const Color(0xFFE2C98A).withValues(alpha: 0.45),
                                  width: 1.5,
                                ),
                              ),
                              child: ListTile(
                                contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
                                leading: Container(
                                  width: 40,
                                  height: 40,
                                  decoration: BoxDecoration(
                                    color: const Color(0xFF15182C),
                                    shape: BoxShape.circle,
                                    border: Border.all(color: const Color(0xFFE2C98A).withValues(alpha: 0.4), width: 1),
                                  ),
                                  alignment: Alignment.center,
                                  child: const Icon(Icons.schedule, color: Color(0xFFE2C98A), size: 20),
                                ),
                                title: Text(
                                  _contactNames[number] ?? number,
                                  style: const TextStyle(
                                    fontFamily: 'Courier',
                                    color: Colors.white,
                                    fontWeight: FontWeight.bold,
                                    fontSize: 15,
                                  ),
                                ),
                                subtitle: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    if (_contactNames[number] != null) ...[
                                      Text(
                                        number,
                                        style: TextStyle(
                                          fontFamily: 'Courier',
                                          color: Colors.white.withValues(alpha: 0.5),
                                          fontSize: 12,
                                        ),
                                      ),
                                      const SizedBox(height: 2),
                                    ],
                                    const Text(
                                      'REPLIED YES · CLEARS WHEN SLEEP ENDS',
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
                                trailing: IconButton(
                                  icon: const Icon(Icons.close, color: Color(0xFFFF6B6B)),
                                  onPressed: () => _removeTempNumber(number),
                                ),
                              ),
                            )),
                        if (_whitelist.isNotEmpty) const SizedBox(height: 12),
                      ],
                      if (_whitelist.isNotEmpty) ...[
                        if (_tempAllowlist.isNotEmpty)
                          const Padding(
                            padding: EdgeInsets.only(bottom: 10),
                            child: Text(
                              'PERMANENT ALLOW LIST',
                              style: TextStyle(
                                fontFamily: 'Courier',
                                fontWeight: FontWeight.bold,
                                fontSize: 11,
                                letterSpacing: 1.4,
                                color: Colors.white54,
                              ),
                            ),
                          ),
                        ..._whitelist.map((number) => Container(
                              margin: const EdgeInsets.only(bottom: 12),
                              decoration: BoxDecoration(
                                color: const Color(0xFF0F1224),
                                borderRadius: BorderRadius.circular(16),
                                border: Border.all(color: const Color(0xFF1D223F), width: 1.5),
                              ),
                              child: ListTile(
                                contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
                                leading: Container(
                                  width: 40,
                                  height: 40,
                                  decoration: BoxDecoration(
                                    color: const Color(0xFF15182C),
                                    shape: BoxShape.circle,
                                    border: Border.all(color: const Color(0xFF1E234A), width: 1),
                                  ),
                                  alignment: Alignment.center,
                                  child: const Icon(Icons.person_outline, color: Color(0xFFE2C98A), size: 20),
                                ),
                                title: Text(
                                  _contactNames[number] ?? number,
                                  style: const TextStyle(
                                    fontFamily: 'Courier',
                                    color: Colors.white,
                                    fontWeight: FontWeight.bold,
                                    fontSize: 15,
                                  ),
                                ),
                                subtitle: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    if (_contactNames[number] != null) ...[
                                      Text(
                                        number,
                                        style: TextStyle(
                                          fontFamily: 'Courier',
                                          color: Colors.white.withValues(alpha: 0.5),
                                          fontSize: 12,
                                        ),
                                      ),
                                      const SizedBox(height: 2),
                                    ],
                                    const Text(
                                      'UNRESTRICTED BYPASS ACCESS',
                                      style: TextStyle(
                                        fontFamily: 'Courier',
                                        color: Color(0xFF5C7CFA),
                                        fontWeight: FontWeight.bold,
                                        fontSize: 10,
                                        letterSpacing: 0.5,
                                      ),
                                    ),
                                  ],
                                ),
                                trailing: IconButton(
                                  icon: const Icon(Icons.delete_outline, color: Color(0xFFFF6B6B)),
                                  onPressed: () => _removeNumber(number),
                                ),
                              ),
                            )),
                      ],
                    ],
                  ),
          ),
        ],
      ),
      floatingActionButton: _whitelist.isEmpty && _tempAllowlist.isEmpty
          ? null
          : FloatingActionButton(
              backgroundColor: const Color(0xFFE2C98A),
              foregroundColor: Colors.black,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(16),
              ),
              onPressed: _showAddDialog,
              child: const Icon(Icons.add),
            ),
    );
  }
}

class _StarfieldPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final rand = Random(24680);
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

class _ContactPickerBottomSheet extends StatefulWidget {
  final List<Map<String, String>> contacts;
  final Function(String name, String number) onContactSelected;
  final VoidCallback onManualAdd;

  const _ContactPickerBottomSheet({
    required this.contacts,
    required this.onContactSelected,
    required this.onManualAdd,
  });

  @override
  State<_ContactPickerBottomSheet> createState() => _ContactPickerBottomSheetState();
}

class _ContactPickerBottomSheetState extends State<_ContactPickerBottomSheet> {
  late List<Map<String, String>> _filteredContacts;
  final TextEditingController _searchController = TextEditingController();

  @override
  void initState() {
    super.initState();
    _filteredContacts = widget.contacts;
    _searchController.addListener(_filterContacts);
  }

  @override
  void dispose() {
    _searchController.dispose();
    super.dispose();
  }

  void _filterContacts() {
    final query = _searchController.text.toLowerCase();
    setState(() {
      _filteredContacts = widget.contacts.where((c) {
        final name = (c['name'] ?? '').toLowerCase();
        final number = (c['number'] ?? '').toLowerCase();
        return name.contains(query) || number.contains(query);
      }).toList();
    });
  }

  @override
  Widget build(BuildContext context) {
    final mediaQuery = MediaQuery.of(context);
    return Padding(
      padding: EdgeInsets.only(
        bottom: mediaQuery.viewInsets.bottom,
      ),
      child: Container(
        constraints: BoxConstraints(
          maxHeight: mediaQuery.size.height * 0.75,
        ),
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                const Text(
                  'SYNCED CONTACTS',
                  style: TextStyle(
                    fontFamily: 'Courier',
                    fontWeight: FontWeight.bold,
                    fontSize: 18,
                    letterSpacing: 1.5,
                    color: Color(0xFFE2C98A),
                  ),
                ),
                IconButton(
                  icon: const Icon(Icons.close, color: Colors.grey),
                  onPressed: () => Navigator.pop(context),
                ),
              ],
            ),
            const SizedBox(height: 8),
            const Text(
              'Select a contact to allow DND bypass access.',
              style: TextStyle(color: Colors.white60, fontSize: 12, height: 1.4),
            ),
            const SizedBox(height: 20),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _searchController,
                    style: const TextStyle(color: Colors.white, fontFamily: 'Courier'),
                    decoration: InputDecoration(
                      hintText: 'Search contacts...',
                      hintStyle: const TextStyle(color: Colors.white30, fontFamily: 'Courier'),
                      prefixIcon: const Icon(Icons.search, color: Color(0xFFE2C98A), size: 20),
                      filled: true,
                      fillColor: const Color(0xFF0F1224),
                      contentPadding: const EdgeInsets.symmetric(vertical: 12),
                      enabledBorder: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(12),
                        borderSide: const BorderSide(color: Color(0xFF1D223F), width: 1.5),
                      ),
                      focusedBorder: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(12),
                        borderSide: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 12),
                OutlinedButton(
                  style: OutlinedButton.styleFrom(
                    foregroundColor: const Color(0xFFE2C98A),
                    side: const BorderSide(color: Color(0xFFE2C98A), width: 1.2),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(12),
                    ),
                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
                  ),
                  onPressed: widget.onManualAdd,
                  child: const Icon(Icons.keyboard_outlined, size: 20),
                ),
              ],
            ),
            const SizedBox(height: 20),
            Expanded(
              child: widget.contacts.isEmpty
                  ? Center(
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          const Icon(
                            Icons.contact_phone_outlined,
                            size: 48,
                            color: Colors.white24,
                          ),
                          const SizedBox(height: 16),
                          const Text(
                            'NO CONTACTS FOUND',
                            style: TextStyle(
                              fontFamily: 'Courier',
                              color: Colors.white60,
                              fontSize: 14,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          const SizedBox(height: 16),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              foregroundColor: const Color(0xFFE2C98A),
                              side: const BorderSide(color: Color(0xFFE2C98A), width: 1.5),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(12),
                              ),
                            ),
                            onPressed: widget.onManualAdd,
                            icon: const Icon(Icons.add, size: 16),
                            label: const Text(
                              'ADD MANUALLY',
                              style: TextStyle(fontFamily: 'Courier', fontWeight: FontWeight.bold),
                            ),
                          ),
                        ],
                      ),
                    )
                  : _filteredContacts.isEmpty
                      ? const Center(
                          child: Text(
                            'NO MATCHES FOUND',
                            style: TextStyle(
                              fontFamily: 'Courier',
                              color: Colors.white30,
                              fontSize: 14,
                            ),
                          ),
                        )
                      : ListView.builder(
                          itemCount: _filteredContacts.length,
                          itemBuilder: (context, index) {
                            final contact = _filteredContacts[index];
                            final name = contact['name'] ?? 'Unknown';
                            final number = contact['number'] ?? '';
                            return Container(
                              margin: const EdgeInsets.only(bottom: 8),
                              decoration: BoxDecoration(
                                color: const Color(0xFF0F1224),
                                borderRadius: BorderRadius.circular(12),
                                border: Border.all(color: const Color(0xFF1D223F), width: 1),
                              ),
                              child: ListTile(
                                contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 2),
                                leading: Container(
                                  width: 36,
                                  height: 36,
                                  decoration: BoxDecoration(
                                    color: const Color(0xFF15182C),
                                    shape: BoxShape.circle,
                                    border: Border.all(color: const Color(0xFF1E234A), width: 1),
                                  ),
                                  alignment: Alignment.center,
                                  child: const Icon(Icons.person_outline, color: Color(0xFFE2C98A), size: 18),
                                ),
                                title: Text(
                                  name,
                                  style: const TextStyle(
                                    fontFamily: 'Courier',
                                    color: Colors.white,
                                    fontWeight: FontWeight.bold,
                                    fontSize: 14,
                                  ),
                                ),
                                subtitle: Text(
                                  number,
                                  style: TextStyle(
                                    fontFamily: 'Courier',
                                    color: Colors.white.withValues(alpha: 0.5),
                                    fontSize: 12,
                                  ),
                                ),
                                trailing: const Icon(Icons.add_circle_outline, color: Color(0xFFE2C98A), size: 20),
                                onTap: () => widget.onContactSelected(name, number),
                              ),
                            );
                          },
                        ),
            ),
          ],
        ),
      ),
    );
  }
}
