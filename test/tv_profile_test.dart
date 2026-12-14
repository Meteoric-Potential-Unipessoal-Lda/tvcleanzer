import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/data/tv_profile.dart';
import 'package:tvcleanzer/models/tv_device.dart';
import 'package:tvcleanzer/services/adb_package_manager.dart';
import 'package:tvcleanzer/services/protection.dart';

/// One TV per platform, as a scan sees it. A change that moves any of these to another platform
/// changes what every TV of that kind gets: it must be meant (docs/MODELS.md).
const _tvs = <String, ({Set<String> pkgs, String brand, String model})>{
  TvProfile.yandex: (pkgs: {'com.yandex.tv.home', 'com.yandex.tv.alice'}, brand: 'yandex', model: 'YNDX-00091'),
  TvProfile.sber: (pkgs: {'ru.sberdevices.starlauncher', 'ru.sberdevices.assistant'}, brand: 'SaluteTV', model: 'SaluteTV'),
  TvProfile.xiaomiCn: (pkgs: {'com.mitv.tvhome', 'com.xiaomi.mitv.settings'}, brand: 'Xiaomi', model: 'MiTV-MFTR0'),
  TvProfile.xiaomiGtv: (pkgs: {'com.google.android.apps.tv.launcherx', 'com.xiaomi.mitv.tvplayer'}, brand: 'Xiaomi', model: 'MiTV-MZTU1'),
  TvProfile.xiaomiAtv: (pkgs: {'com.google.android.tvlauncher', 'com.mitv.tvhome.atv'}, brand: 'Xiaomi', model: 'MiTV-MSSP1'),
  TvProfile.googleTv: (pkgs: {'com.google.android.apps.tv.launcherx', 'com.tcl.tv'}, brand: 'TCL', model: 'Smart TV Pro'),
  TvProfile.androidTv: (pkgs: {'com.google.android.tvlauncher', 'com.google.android.katniss'}, brand: 'MECOOL', model: 'KM6'),
  TvProfile.box: (pkgs: {'com.master.t972', 'com.android.vending'}, brand: 'be311', model: 'X96'),
};

TvProfile _of(String platform) {
  final t = _tvs[platform]!;
  return TvProfile.of(packages: t.pkgs, brand: t.brand, model: t.model, sdk: 30);
}

void main() {
  test('every platform is told apart, as the launcher does (Policy.platform)', () {
    for (final p in TvProfile.platforms) {
      expect(_of(p).platform, p, reason: p);
    }
  });

  test('a Xiaomi home switched off still counts: hidden packages are part of the firmware', () {
    final tv = TvProfile.of(packages: {'com.mitv.tvhome.atv', 'com.google.android.tvlauncher'}, brand: 'Xiaomi');
    expect(tv.platform, TvProfile.xiaomiAtv);
  });

  test('scopes: a model beats a brand, a brand beats a platform; others are untouched', () {
    final tcl = _of(TvProfile.googleTv);
    final table = {'googletv': 'platform', 'brand:tcl': 'brand', 'model:smart tv pro': 'model'};
    expect(TvScope.pick(table, tcl), 'model');
    expect(TvScope.pick({'googletv': 'platform', 'brand:tcl': 'brand'}, tcl), 'brand');
    expect(TvScope.pick({'googletv': 'platform'}, tcl), 'platform');
    for (final p in TvProfile.platforms.where((p) => p != TvProfile.googleTv)) {
      expect(TvScope.pick(table, _of(p)), isNull, reason: '$p must not get a TCL Google TV rule');
    }
  });

  test('scopes: model wildcard, joined scopes, Android version', () {
    final ya = _of(TvProfile.yandex);
    expect(TvScope.match('model:YNDX-*', ya), greaterThan(0));
    expect(TvScope.match('model:YNDX-00101', ya), 0);
    expect(TvScope.match('brand:yandex+yandex', ya), greaterThan(TvScope.match('yandex', ya)));
    expect(TvScope.match('brand:yandex+googletv', ya), 0);
    expect(TvScope.match('sdk:30', ya), greaterThan(0));
    expect(TvScope.match('sdk:-28', ya), 0);
    expect(TvScope.match('sdk:29-', ya), greaterThan(0));
    // «Hi» is a brand; Hisense is another one
    expect(TvScope.match('brand:hi', const TvProfile(platform: 'androidtv', brand: 'hisense')), 0);
  });

  test('a verdict written for one TV changes that TV only', () {
    final on = {'brand:tcl+googletv': PackageVerdict.keep};
    for (final p in TvProfile.platforms) {
      final v = AdbPackageManager.verdictFor(PackageVerdict.remove, on, _of(p));
      expect(v, p == TvProfile.googleTv ? PackageVerdict.keep : PackageVerdict.remove, reason: p);
    }
  });

  test('voice search and the remote microphone are never ticked in advance', () {
    for (final p in [
      'com.google.android.katniss', 'com.google.android.speech.pumpkin', 'com.google.android.voicesearch',
      'com.tcl.assistant', 'com.tcl.micmanager', 'com.tcl.wholenetsearch', 'com.yandex.tv.alice',
      'com.xiaomi.voicecontrol', 'com.xiaomi.mico.mqtt.service.application.tv', 'com.haier.voicehelper',
      'com.haier.tv.intelligentvoice', 'com.skyworth.angel.voice', 'com.whaletv.aivoice',
    ]) {
      expect(Protection.isVoice(p), isTrue, reason: p);
    }
    for (final p in ['com.netflix.ninja', 'com.google.android.feedback', 'com.mitv.tvhome.michannel',
        'com.xiaomi.smarthome.tv', 'com.coocaa.lifeassistant']) {
      expect(Protection.isVoice(p), isFalse, reason: p);
    }
  });

  test('packages.json: no voice package is «remove»; scoped verdicts are well-formed', () {
    final db = jsonDecode(File('assets/packages.json').readAsStringSync()) as Map<String, dynamic>;
    final list = (db['packages'] as List).cast<Map<String, dynamic>>();
    expect(db['count'], list.length);
    for (final e in list) {
      final name = e['packageName'] as String;
      if (Protection.isVoice(name)) expect(e['verdict'], isNot('remove'), reason: name);
      final on = e['on'];
      if (on == null) continue;
      expect(on, isA<Map>(), reason: name);
      // app versions before 1.3.291 ignore «on» and give the plain verdict to every TV
      expect(e['verdict'], isNot('remove'), reason: '$name: with «on», the plain verdict must be the careful one');
      for (final scope in (on as Map).keys) {
        for (final part in '$scope'.split('+')) {
          final ok = part.startsWith('brand:') || part.startsWith('model:') || part.startsWith('sdk:') ||
              TvProfile.platforms.contains(part);
          expect(ok, isTrue, reason: '$name: unknown scope «$part»');
        }
      }
    }
  });
}
