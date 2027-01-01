import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../models/tv_device.dart';
import '../pro/pro_license.dart';
import '../services/pro_access.dart';

/// Testers see the Pro entry in the free app with --dart-define=PRO_PREVIEW=true.
const bool kProPreview = bool.fromEnvironment('PRO_PREVIEW');

/// Testers' builds only: a test key unlocks Pro. Never in a build that is sold.
const bool kProTestKey = bool.fromEnvironment('PRO_TESTKEY');

/// True in the separate paid build (--dart-define=PRO=true), packaged as com.tvcleanzer.pro
/// with the label "TVCleanzer Pro". The free TVCleanzer build leaves this false.
const bool kIsProBuild = bool.fromEnvironment('PRO');

/// Whether the "Разблокировать Pro" entry is shown: always in the Pro build, and in any build
/// run with --dart-define=PRO_PREVIEW=true (testers). Never in the public free build.
const bool kShowProEntry = kIsProBuild || kProPreview;

/// Whether TVCleanzer Pro is unlocked on this phone: bought in the store ([ProStore]), bought in
/// @dayava_bot and signed in ([ProAccess]), or a tester's key. Any one is enough.
class Pro {
  Pro._();
  static final ValueNotifier<bool> unlocked = ValueNotifier(false);
  static bool _store = false, _account = false, _key = false;
  static const _kStore = 'pro_store', _kToken = 'pro_license_token';

  static bool get fromStore => _store;

  /// The demo TV shows everything before the purchase; the stores' reviewers, who buy nothing,
  /// see the paid screens there too.
  static bool openFor(TvDevice? tv) => unlocked.value || (kIsProBuild && (tv?.isDemo ?? false));
  static void _sum() => unlocked.value = _store || _account || _key;

  static Future<void> load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      _store = sp.getBool(_kStore) ?? false;
      if (kProTestKey) {
        final t = sp.getString(_kToken);
        _key = t != null && await ProLicense.check(t) != null;
      }
      _sum();
      if (kShowProEntry) await ProAccess.instance.load();
    } catch (_) {}
  }

  /// A tester's key; true if accepted.
  static Future<bool> activate(String token) async {
    if (!kProTestKey || await ProLicense.check(token) == null) return false;
    _key = true;
    _sum();
    (await SharedPreferences.getInstance()).setString(_kToken, token.trim());
    return true;
  }

  static void setFromAccount(bool v) {
    _account = v;
    _sum();
  }

  /// The store said «purchased» or «restored».
  static Future<void> setFromPlay() async {
    _store = true;
    _sum();
    (await SharedPreferences.getInstance()).setBool(_kStore, true);
  }
}
