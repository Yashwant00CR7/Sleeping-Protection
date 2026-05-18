import 'package:flutter/material.dart';
import 'screens/home_screen.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const SleepProtectionApp());
}

class SleepProtectionApp extends StatelessWidget {
  const SleepProtectionApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Sleep Protection',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        scaffoldBackgroundColor: const Color(0xFF070913),
        colorScheme: const ColorScheme.dark(
          primary: Color(0xFFE2C98A), // Gold
          secondary: Color(0xFF5C7CFA), // Indigo/blue
          surface: Color(0xFF0E1122), // Glassmorphic base
          error: Color(0xFFFF6B6B),
        ),
        cardTheme: CardThemeData(
          color: const Color(0xFF0E1122),
          elevation: 0,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
            side: const BorderSide(color: Color(0xFF1A1F38), width: 1),
          ),
        ),
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xFF070913),
          elevation: 0,
          titleTextStyle: TextStyle(
            fontFamily: 'Courier', // Brutalist/Refined classic touch
            fontSize: 20,
            fontWeight: FontWeight.w700,
            letterSpacing: 2.0,
            color: Color(0xFFE2C98A),
          ),
        ),
        useMaterial3: true,
      ),
      themeMode: ThemeMode.dark, // Force beautiful dark theme
      home: const HomeScreen(),
    );
  }
}