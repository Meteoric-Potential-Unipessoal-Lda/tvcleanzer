import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../pro/pro_license.dart';

/// Whether TVCleanzer Pro is unlocked on this phone, and the stored licence.
/// Unlock comes from a Google Play purchase or a key from the Telegram bot
/// (@dayava_bot / Lava.top); the key is verified offline (see [ProLicense]).
class Pro {
  Pro._();
  static final ValueNotifier<bool> unlocked = ValueNotifier(false);
  static Map<String, dynamic>? payload; // p/id/iss/exp of the active licence

  static const _kToken = 'pro_license_token';

  /// Load and re-verify the saved licence at start-up.
  static Future<void> load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      final t = sp.getString(_kToken);
      if (t == null || t.isEmpty) return;
      if (t == 'play') { // Google Play ownership (re-checked by Billing in v0.3)
        payload = {'p': 'pro', 'id': 'play', 'iss': 0, 'exp': 0}; unlocked.value = true; return;
      }
      final p = await ProLicense.check(t);
      if (p != null) { payload = p; unlocked.value = true; }
      else { await sp.remove(_kToken); } // expired/invalid → drop
    } catch (_) {}
  }

  /// Verify a pasted key; on success store it and switch Pro on. Returns true if accepted.
  static Future<bool> activate(String token) async {
    final p = await ProLicense.check(token);
    if (p == null) return false;
    try {
      final sp = await SharedPreferences.getInstance();
      await sp.setString(_kToken, token.trim());
    } catch (_) {}
    payload = p;
    unlocked.value = true;
    return true;
  }

  /// Used by the Google Play purchase path once a purchase is confirmed.
  static Future<void> setFromPlay() async {
    payload = {'p': 'pro', 'id': 'play', 'iss': DateTime.now().millisecondsSinceEpoch ~/ 1000, 'exp': 0};
    unlocked.value = true;
    try {
      final sp = await SharedPreferences.getInstance();
      await sp.setString(_kToken, 'play'); // placeholder; real Play path re-checks the purchase
    } catch (_) {}
  }

  static Future<void> clear() async {
    unlocked.value = false; payload = null;
    try { (await SharedPreferences.getInstance()).remove(_kToken); } catch (_) {}
  }
}
