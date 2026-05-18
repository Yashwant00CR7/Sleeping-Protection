import 'package:flutter_test/flutter_test.dart';
import 'package:sleep_protection_flutter/main.dart';

void main() {
  testWidgets('App loads', (WidgetTester tester) async {
    await tester.pumpWidget(const SleepProtectionApp());
    expect(find.text('Sleep Protection'), findsOneWidget);
  });
}
