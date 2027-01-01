import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// When each TV goes to sleep by our timer: «Пульт» shows the minutes left (Руслан Кербала, Shield,
/// 31.12.2026). Kept over a restart of the app, whoever set the timer: the remote, a voice, the assistant.
class SleepClock {
  SleepClock._();

  static const _prefix = 'sleep_at_';
  static final ValueNotifier<Map<String, DateTime>> at = ValueNotifier(const {});

  static Future<void> load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      final m = <String, DateTime>{};
      for (final k in sp.getKeys().where((k) => k.startsWith(_prefix)).toList()) {
        final t = DateTime.fromMillisecondsSinceEpoch(sp.getInt(k) ?? 0);
        if (t.isAfter(DateTime.now())) {
          m[k.substring(_prefix.length)] = t;
        } else {
          await sp.remove(k);
        }
      }
      at.value = {...m, ...at.value};
    } catch (_) {}
  }

  static Future<void> set(String tvId, int minutes) async {
    final m = {...at.value}..remove(tvId);
    final t = DateTime.now().add(Duration(minutes: minutes));
    if (minutes > 0) m[tvId] = t;
    at.value = m;
    try {
      final sp = await SharedPreferences.getInstance();
      if (minutes > 0) {
        await sp.setInt('$_prefix$tvId', t.millisecondsSinceEpoch);
      } else {
        await sp.remove('$_prefix$tvId');
      }
    } catch (_) {}
  }

  /// Minutes left, rounded up (15 right after setting, 1 in the last minute); null when no timer runs.
  static int? left(String tvId, {DateTime? now}) {
    final t = at.value[tvId];
    if (t == null) return null;
    final s = t.difference(now ?? DateTime.now()).inSeconds;
    return s <= 0 ? null : (s + 59) ~/ 60;
  }
}
