import 'dart:convert';
import 'dart:math';

import 'package:shared_preferences/shared_preferences.dart';
import 'package:archive/archive.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/tv_profile.dart';
import '../models/launcher_look.dart';
import '../models/tv_device.dart';
import 'adb_client.dart';
import 'app_log.dart';
import 'sleep_clock.dart';
import 'package_db.dart';
import 'protection.dart';

import '../l10n/l10n.dart';
// ─── Riverpod Provider ────────────────────────────────────────────────────────

final adbServiceProvider = Provider<AdbPackageManager>(
  (ref) => AdbPackageManager(),
);

// ─── Package DB entry ─────────────────────────────────────────────────────────

class _Entry {
  final String label;
  final PackageVerdict verdict;
  final String reason;
  final int sizeMb;

  /// Verdicts for particular TVs, by scope ([TvScope]): {"brand:tcl": "caution", "googletv": "keep"}.
  /// The plain [verdict] is what every other TV gets — and what app versions before 1.3.291,
  /// which do not read this, give to all of them: keep it the careful one.
  final Map<String, PackageVerdict> on;
  final Map<String, String> reasonOn;
  _Entry({required this.label, required this.verdict, required this.reason, required this.sizeMb,
      this.on = const {}, this.reasonOn = const {}});
}

// ─── AdbPackageManager ────────────────────────────────────────────────────────

/// High-level package operations over ADB TCP (port 5555).
///
/// Each method opens its own [AdbClient] connection, performs the work,
/// then closes. This keeps the API stateless and avoids stale connections.
/// 1.3.335: one line of «Диагностика»: green ([ok]) or a problem with an optional fix.
class DiagCase {
  final String id;
  final bool ok;
  final String title;
  final String detail;
  final String? fix;
  const DiagCase(this.id, this.ok, this.title, this.detail, {this.fix});
}

/// 1.3.322: the TV has too little room on /data for what is being put there (Haier Android TV DVB,
/// 3 MB free: the launcher's copy «closed early» and nobody could tell why).
class LowStorageException extends AdbException {
  final int freeMb;
  final int needMb;
  LowStorageException(super.message, {required this.freeMb, required this.needMb});
}

/// 1.3.322: one app's room on the TV, from `dumpsys diskstats` (bytes).
class TvAppSpace {
  final String pkg;
  final String label;
  final bool user;
  final int app;
  int data;
  int cache;
  TvAppSpace({required this.pkg, required this.label, required this.user,
      required this.app, required this.data, required this.cache});
  int get total => app + data + cache;
  /// Its data may be wiped: not a part the TV needs to work, not Google's account services.
  bool get clearable => !Protection.isProtected(pkg) && !Protection.isServiceTool(pkg) &&
      !RegExp(r'^(com\.google\.android\.(gms|gsf)|com\.android\.(providers|systemui|settings|phone)|'
          r'android$|com\.tvcleanzer\.)').hasMatch(pkg);
}

/// 1.3.322: the TV's /data and the apps on it.
class TvSpace {
  final int free;
  final int total;
  final List<TvAppSpace> apps;
  TvSpace(this.free, this.total, this.apps);
}

/// 1.3.322: an entry of a folder in the TV's shared storage (/sdcard), size in bytes.
class TvFile {
  final String path;
  final String name;
  final bool dir;
  int size;
  TvFile(this.path, this.name, this.dir, this.size);
}

class AdbPackageManager {
  static Map<String, _Entry>? _db;

  // ── Device info ─────────────────────────────────────────────────────────────

  /// Connect to [ip] via ADB and return a populated [TvDevice].
  /// A copy of this TV's History kept on the TV itself: a phone reinstall, a switch between
  /// the Telegram APK and the store app (different signatures = uninstall) or another phone
  /// doesn't lose it. /data/local/tmp belongs to adb shell and survives everything but a
  /// factory reset.
  static const tvHistoryPath = '/data/local/tmp/tvcleanzer/history.json';

  Future<String?> readTvHistory(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('cat $tvHistoryPath 2>/dev/null');
      return out.trim().isEmpty ? null : out;
    } finally {
      adb.close();
    }
  }

  Future<void> writeTvHistory(TvDevice device, String json) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('mkdir -p ${tvHistoryPath.substring(0, tvHistoryPath.lastIndexOf('/'))}');
      // written aside, then moved: a dropped connection never leaves half a file
      await adb.execIn('cat > $tvHistoryPath.tmp', Uint8List.fromList(utf8.encode(json)));
      await adb.shell('[ -s $tvHistoryPath.tmp ] && mv $tvHistoryPath.tmp $tvHistoryPath');
    } finally {
      adb.close();
    }
  }

  Future<TvDevice> getDeviceInfo(String ip,
      {int port = 5555, void Function()? onAwaitingApproval}) async {
    final adb = AdbClient.open(host: ip, port: port);
    try {
      final cnxnProps = await adb.connect(onAwaitingApproval: onAwaitingApproval);

      // Basic props + memory in one round trip.
      final propOut = await adb.shell(
          'getprop ro.product.brand; '
          'getprop ro.product.model; '
          'getprop ro.build.version.release; '
          'getprop ro.build.version.sdk; '
          'head -3 /proc/meminfo');

      final lines  = propOut.split('\n').map((l) => l.trim()).toList();
      String at(int i) => i < lines.length ? lines[i] : '';
      final brand  = at(0).isNotEmpty ? at(0) : (cnxnProps['ro.product.brand'] ?? '');
      final model  = at(1).isNotEmpty ? at(1) : (cnxnProps['ro.product.model'] ?? 'Android TV');
      final ver    = at(2).isNotEmpty ? at(2) : (cnxnProps['ro.build.version.release'] ?? '?');
      final sdk    = int.tryParse(at(3)) ?? 0;

      // /proc/meminfo: "MemTotal:  2015332 kB", "MemAvailable:  812340 kB"
      int memKb(String key) {
        for (final l in lines.skip(4)) {
          if (l.startsWith('$key:')) {
            final m = RegExp(r'(\d+)').firstMatch(l);
            if (m != null) return int.parse(m.group(1)!);
          }
        }
        return 0;
      }
      final ramMb     = memKb('MemTotal') ~/ 1024;
      final ramFreeMb = (memKb('MemAvailable') > 0
              ? memKb('MemAvailable')
              : memKb('MemFree')) ~/ 1024;

      return TvDevice.fromAdb(
        ip: ip,
        port: port,
        brand: brand,
        model: model,
        androidVer: ver,
        sdkVersion: sdk,
        ramMb: ramMb,
        ramFreeMb: ramFreeMb,
        cnxnProps: cnxnProps,
      );
    } finally {
      adb.close();
    }
  }

  // ── Scan ────────────────────────────────────────────────────────────────────

  /// Scan [device] for installed packages and classify each using the
  /// bundled packages.json database.
  Future<ScanResult> scan(TvDevice device) async {
    final db  = await _loadDb();
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      // Only the owner's user: a copy installed for another user (a sleeping profile) is not on
      // this TV's screen — Xiaomi's shop demo «floatingframe» stayed «to remove» for ever (MZTU0).
      var raw = await adb.shell('pm list packages --user 0 2>/dev/null');
      if (_parsePackageList(raw).isEmpty) raw = await adb.shell('pm list packages');
      // Disabled packages are already hidden (by TVCleanzer on Sber/Yandex, or by the owner).
      final disabled = _parsePackageList(await adb.shell('pm list packages -d 2>/dev/null')).toSet();
      final pkgs = _parsePackageList(raw).where((p) => !disabled.contains(p)).toList();
      // Chinese Xiaomi firmware: the careful mode ([chinaXiaomi]).
      final cn = chinaXiaomi(_parsePackageList(raw).toSet());
      if (cn) {
        _chinaTvs.add(device.id);
      } else {
        _chinaTvs.remove(device.id);
      }
      // What this TV is: verdicts written for a model, a brand or a platform apply only there
      // (docs/MODELS.md). Hidden packages count too — a home switched off is still this firmware's.
      final everInstalled = {
        ..._parsePackageList(raw),
        ..._parsePackageList(await adb.shell('pm list packages -u 2>/dev/null')),
      };
      final profile = TvProfile.of(
          packages: everInstalled, brand: device.brand, model: device.model, sdk: device.sdkVersion);
      AppLog.error('scan', 'profile: $profile');
      // Installed by the owner (or a store), not part of the firmware.
      final userApps = _parsePackageList(await adb.shell('pm list packages -3')).toSet();
      // Real app names from our launcher, when it is on the TV ("Цифровое ТВ", not the
      // database's "Limehd ctv" from another model).
      final realNames = <String, String>{};
      if (pkgs.contains(launcherPkg)) {
        final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/apps 2>/dev/null');
        for (final m in RegExp(r'pkg=([^,]+),.*label=(.*)$', multiLine: true).allMatches(out)) {
          final l = m.group(2)!.trim();
          if (l.isNotEmpty) realNames[m.group(1)!] = l;
        }
      }

      // What the TV itself says: its home screens (never touched) and the
      // apps visible in its menu (owner's apps: never pre-selected).
      final homes = _parseComponents(await adb.shell(
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.HOME 2>/dev/null'));
      final launchable = _parseComponents(await adb.shell(
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null; '
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.LAUNCHER 2>/dev/null'));
      // Android 5–6: no `cmd` — without this the TV's own home screen was not protected
      if (homes.isEmpty && launchable.isEmpty) {
        final old = await _oldCategories(adb);
        homes.addAll(old['HOME']!);
        launchable..addAll(old['LEANBACK_LAUNCHER']!)..addAll(old['LAUNCHER']!);
      }
      // The TV's screensaver: without it Android puts the TV to sleep at the screen timeout,
      // so it switched itself off after a few minutes without the remote — during a film in an
      // IPTV player or a browser too («после чистки телек сам отрубается», many owners).
      final dreamPkg = (await adb.shell('settings get secure screensaver_components'))
          .trim().split(',').first.split('/').first;
      // Memory each package uses right now (what removing it frees).
      final ramKb = _parsePsRss(await adb.shell('ps -A -o RSS,NAME 2>/dev/null || ps'));

      final packages = pkgs.map((name) {
        final entry = db[name];
        var verdict = entry == null ? PackageVerdict.keep : verdictFor(entry.verdict, entry.on, profile);
        if (Protection.isProtected(name) || homes.contains(name)) {
          verdict = PackageVerdict.system;
        } else if (verdict == PackageVerdict.remove && launchable.contains(name)) {
          verdict = PackageVerdict.caution; // a visible app: the owner decides
        }
        // An app the owner installed: a list that saw it preinstalled on another model does
        // not make it junk here («Цифровое ТВ» from an APK was offered as "preinstalled").
        String? reason = entry == null ? null : trReason(TvScope.pick(entry.reasonOn, profile) ?? entry.reason);
        String? label = entry == null ? null : tr(entry.label);
        // Voice search and the remote's microphone: never ticked in advance, on any TV.
        if (verdict == PackageVerdict.remove && Protection.isVoice(name)) {
          verdict = PackageVerdict.caution;
          reason = tr('Голосовой помощник: без него не работает кнопка микрофона на пульте');
        }
        if (userApps.contains(name) && verdict != PackageVerdict.system) {
          label = realNames[name] ?? label;
          if (verdict == PackageVerdict.remove) {
            verdict = PackageVerdict.caution;
            reason = tr('Установлено не прошивкой, а вами или магазином. Уберите, только если точно не пользуетесь.');
          } else {
            if (verdict == PackageVerdict.caution) verdict = PackageVerdict.keep;
            if (entry != null) reason = tr('Ваше приложение: TVCleanzer его не трогает.');
          }
        } else if (entry == null) {
          label = realNames[name];
        }
        if (name == dreamPkg && name != launcherPkg && verdict == PackageVerdict.remove) {
          verdict = PackageVerdict.caution;
          reason = tr('Заставка телевизора. Без неё ТВ сам выключается через несколько минут без пульта — даже во время фильма.');
        }
        if (cn && verdict != PackageVerdict.system) {
          if (_xiaomiOwn(name)) {
            verdict = PackageVerdict.system;
            reason = tr('Китайская прошивка Xiaomi: её приложения не трогаем — без них такие телевизоры зависают на логотипе.');
          } else if (verdict == PackageVerdict.remove) {
            verdict = PackageVerdict.caution;
          }
        }
        return TvPackage(
          packageName: name,
          label:   label,
          sizeMb:  (ramKb[name] ?? 0) ~/ 1024,
          verdict: verdict,
          reason:  reason,
        );
      }).toList()
        ..sort((a, b) {
          const order = {
            PackageVerdict.remove:  0,
            PackageVerdict.caution: 1,
            PackageVerdict.keep:    2,
            PackageVerdict.system:  3,
          };
          final o = (order[a.verdict] ?? 2).compareTo(order[b.verdict] ?? 2);
          return o != 0 ? o : b.sizeMb.compareTo(a.sizeMb);
        });

      return ScanResult(
        device:    device,
        packages:  packages,
        scannedAt: DateTime.now(),
      );
    } finally {
      adb.close();
    }
  }

  /// Chinese Xiaomi firmware (MiTV OS, China): its PatchWall `com.mitv.tvhome`, or Xiaomi's TV
  /// apps with no Google Play at all. Fragile: a MiTV-MFTR0 hung on its logo for good after
  /// com.miui.analytics was switched off and came back only through recovery (Wipe user data).
  /// There nothing of Xiaomi is offered and nothing is ticked in advance.
  static bool chinaXiaomi(Set<String> pkgs) =>
      pkgs.contains('com.mitv.tvhome') ||
      (!pkgs.contains('com.android.vending') &&
          pkgs.any((p) => p.startsWith('com.xiaomi.mitv.') || p.startsWith('com.mitv.')));

  static final _chinaTvs = <String>{};

  /// The last scan of [d] found a Chinese Xiaomi firmware ([chinaXiaomi]).
  static bool isChinaXiaomi(TvDevice d) => _chinaTvs.contains(d.id);

  /// "com.pkg/.Activity" lines -> package names.
  static Set<String> _parseComponents(String out) {
    final re = RegExp(r'^\s*([A-Za-z0-9_.]+)/');
    return out
        .split('\n')
        .map((l) => re.firstMatch(l)?.group(1))
        .whereType<String>()
        .toSet();
  }

  /// Android 5–6 have no `cmd package query-activities`: packages with a MAIN activity of
  /// each category, read from the resolver table (`dumpsys package -f r` prints each
  /// filter's categories). Keys: "HOME", "LEANBACK_LAUNCHER", "LAUNCHER".
  static Map<String, Set<String>> parseResolverCategories(String out) {
    final res = <String, Set<String>>{'HOME': {}, 'LEANBACK_LAUNCHER': {}, 'LAUNCHER': {}};
    final entry = RegExp(r'^\s*[0-9a-f]+\s+([A-Za-z0-9_.]+)/\S+\s+filter');
    final cat = RegExp(r'Category: "android\.intent\.category\.([A-Z_]+)"');
    var inActivities = false;
    String? pkg;
    for (final l in out.split('\n')) {
      if (l.contains('Activity Resolver Table')) { inActivities = true; continue; }
      if (inActivities && l.contains('Resolver Table')) break; // Receiver/Service tables
      if (!inActivities) continue;
      final e = entry.firstMatch(l);
      if (e != null) { pkg = e.group(1); continue; }
      final c = cat.firstMatch(l);
      if (c != null && pkg != null) res[c.group(1)!]?.add(pkg);
    }
    return res;
  }

  /// [parseResolverCategories] read from the TV (empty sets when it says nothing).
  Future<Map<String, Set<String>>> _oldCategories(AdbClient adb) async {
    try {
      return parseResolverCategories(
          await adb.shell('dumpsys package -f r 2>/dev/null', timeout: const Duration(seconds: 40)));
    } catch (e) {
      AppLog.error('resolver table', e);
      return {'HOME': {}, 'LEANBACK_LAUNCHER': {}, 'LAUNCHER': {}};
    }
  }

  /// Android 5–6 (SDK 21–23): no `cmd`, and `pm install-existing` can't be relied on, so
  /// apps are switched off (`pm disable-user`, undone by `pm enable`) instead of removed.
  static bool oldAndroid(int sdk) => sdk > 0 && sdk < 24;

  /// RSS (KB) per package from `ps -A -o RSS,NAME` (Android 8+) or plain `ps`.
  static Map<String, int> _parsePsRss(String out) {
    final res = <String, int>{};
    final short = RegExp(r'^\s*(\d+)\s+(\S+)\s*$');
    for (final line in out.split('\n')) {
      int? kb;
      String? name;
      final m = short.firstMatch(line);
      if (m != null) {
        kb = int.tryParse(m.group(1)!);
        name = m.group(2);
      } else {
        final p = line.trim().split(RegExp(r'\s+'));
        if (p.length >= 9) {
          kb = int.tryParse(p[4]);
          name = p.last;
        }
      }
      if (kb == null || name == null) continue;
      final pkg = name.split(':').first;
      res[pkg] = (res[pkg] ?? 0) + kb;
    }
    return res;
  }

  // ── Boost ──────────────────────────────────────────────────────────────────

  static const _animKeys = [
    'window_animation_scale',
    'transition_animation_scale',
    'animator_duration_scale',
  ];

  /// Global settings that drive a box's front light or LED strip, as `key -> value`.
  /// Only plain keys and values without quotes are kept, so they can be put back safely.
  static Map<String, String> _ledKeys(String out) {
    final res = <String, String>{};
    for (final line in out.split('\n')) {
      final i = line.indexOf('=');
      if (i <= 0) continue;
      final k = line.substring(0, i).trim();
      final v = line.substring(i + 1).trim();
      if (!RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(k)) continue;
      if (!RegExp(r'(^|_)(led|lamp|light_strip|breath_light|ambient_light)(_|$)', caseSensitive: false)
          .hasMatch(k)) continue;
      if (v.contains("'") || v.length > 200) continue;
      res[k] = v;
    }
    return res;
  }

  /// Faster animations (0.5x), close background apps, trim app caches.
  /// Measures free RAM and /data before and after. Animation values are
  /// returned so History can put them back.
  Future<BoostResult> boost(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final before = await _mem(adb);
      final dataBefore = await _dataFreeKb(adb);

      final old = <String, String>{};
      for (final k in _animKeys) {
        final v = (await adb.shell('settings get global $k')).trim();
        // 1.3.307: only ever made faster. An owner who had switched animations off (0) got them
        // back at 0.5 (bomz: «повключало назад все эффекты анимации»).
        final cur = double.tryParse(v);
        if (cur != null && cur <= 0.5) continue;
        if (v != '0.5') {
          old[k] = v;
          await adb.shell('settings put global $k 0.5');
        }
      }
      // 1.3.320: a box's own light settings (Homatics Box R 4K Plus: key_led_lamp_state) were
      // found false after a boost and the front light stayed off until put back by hand. Read
      // every global light key before closing apps and put any that changed back afterwards.
      final lights = _ledKeys(await adb.shell('settings list global 2>/dev/null'));
      await adb.shell('am kill-all');
      // 1.3.206: a slow TV (MiTV-MOOQ0, a film playing) did not finish in a minute and the whole
      // boost failed with «timed out» — the animations already changed, nothing shown, nothing in
      // History. The trim goes on by itself on the TV; the result is measured all the same.
      try {
        await adb.shell('pm trim-caches 999G', timeout: const Duration(seconds: 60));
      } catch (e) {
        AppLog.error('boost trim-caches', e);
      }
      await Future.delayed(const Duration(seconds: 2));
      if (lights.isNotEmpty) {
        final now = _ledKeys(await adb.shell('settings list global 2>/dev/null'));
        for (final e in lights.entries) {
          if (now[e.key] != e.value) {
            await adb.shell("settings put global ${e.key} '${e.value}'");
          }
        }
      }

      final after = await _mem(adb);
      final dataAfter = await _dataFreeKb(adb);
      return BoostResult(
        ramTotalMb: before.$1 ~/ 1024,
        ramBeforeMb: before.$2 ~/ 1024,
        ramAfterMb: after.$2 ~/ 1024,
        cacheFreedMb: dataAfter > dataBefore ? (dataAfter - dataBefore) ~/ 1024 : 0,
        oldSettings: old,
        completedAt: DateTime.now(),
      );
    } finally {
      adb.close();
    }
  }

  /// Puts animation settings back as they were before boost().
  Future<void> undoBoost(TvDevice device, Map<String, String> old) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      for (final e in old.entries) {
        if (!RegExp(r'^[a-z_]+$').hasMatch(e.key)) continue;
        final v = e.value;
        if (v.isEmpty || v == 'null' || !RegExp(r'^[0-9.]+$').hasMatch(v)) {
          await adb.shell('settings delete global ${e.key}');
        } else {
          await adb.shell('settings put global ${e.key} $v');
        }
      }
    } finally {
      adb.close();
    }
  }

  /// (MemTotal, MemAvailable) in KB.
  static Future<(int, int)> _mem(AdbClient adb) async {
    final out = await adb.shell('head -3 /proc/meminfo');
    int kb(String key) {
      final m = RegExp('^$key:\\s+(\\d+)', multiLine: true).firstMatch(out);
      return m == null ? 0 : int.parse(m.group(1)!);
    }
    final avail = kb('MemAvailable');
    return (kb('MemTotal'), avail > 0 ? avail : kb('MemFree'));
  }

  static Future<int> _dataFreeKb(AdbClient adb) async {
    final out = await adb.shell('df -k /data');
    final m = RegExp(r'^\S+\s+(\d+)\s+(\d+)\s+(\d+)', multiLine: true).firstMatch(out);
    if (m != null) return int.parse(m.group(3)!);
    // 1.3.216: Android 5's own df — «/data  4.6G  1.2G  3.4G  4096», no -k («свободно 0 МБ» on a
    // Philips QM152E, and the live wallpaper refused for lack of room that was there)
    final old = RegExp(r'^/data\S*\s+[\d.]+[KMG]?\s+[\d.]+[KMG]?\s+([\d.]+)([KMG]?)', multiLine: true)
        .firstMatch(await adb.shell('df /data'));
    if (old == null) return 0;
    final v = double.tryParse(old.group(1)!) ?? 0;
    final mul = {'K': 1, 'M': 1024, 'G': 1024 * 1024}[old.group(2)] ?? (1 / 1024);
    return (v * mul).round();
  }

  // ── Clean ───────────────────────────────────────────────────────────────────

  /// Firmwares where removed apps must be disabled instead of uninstalled for
  /// user 0: Sber StarOS (its platform service re-installs "mandatory" apps
  /// after an uninstall, usually at the next boot) and Yandex TV / YaOS (the
  /// tested method on CVTE boards). CleanYourTV sber-salute-tv-*, artel, sunwind.
  static bool usesDisable(Iterable<String> installed) => installed.any((p) =>
      p == 'ru.sberdevices.services' || p == 'com.yandex.tv.services');

  /// Remove [packages] from [device]: `pm uninstall -k --user 0`, or
  /// `pm disable-user --user 0` on Sber/Yandex firmwares (falls back to the
  /// other method if the first one is refused). Returns a [CleanResult]. The
  /// [CleanResult.backupId] stores a JSON list of removed package names so
  /// rollback can restore them (rollback both re-installs and re-enables).
  Future<CleanResult> clean(TvDevice device, List<TvPackage> packages) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    final failed  = <String>[];
    final removed = <String>[];

    // Every refusal goes to the log, so a problem report says why.
    Future<bool> uninstall(String p) async {
      final out = (await adb.shell('pm uninstall -k --user 0 $p')).trim();
      if (out.toLowerCase().contains('success')) return true;
      AppLog.error('uninstall $p', out.isEmpty ? 'no answer' : out);
      return false;
    }
    // Some firmwares answer "disabled-user" and quietly keep the app enabled,
    // so the state is read back before it counts.
    Future<bool> disable(String p) async {
      final out = (await adb.shell('pm disable-user --user 0 $p')).trim();
      if (out.toLowerCase().contains('new state: disabled')) {
        final st = await adb.shell('pm list packages -d $p');
        if (_parsePackageList(st).contains(p)) return true;
        AppLog.error('disable $p', 'reported disabled, still enabled');
        return false;
      }
      // 1.3.212 hid such an app instead (`pm hide`) on Android 5–6. Taken out in 1.3.214: on the
      // Philips QM152E (5.1.1) it was tried on, the TV then went round its boot animation several
      // times before starting. An app the firmware refuses to switch off stays as it is;
      // «Вернуть» still unhides what 1.3.212–1.3.213 hid.
      AppLog.error('disable $p', out.isEmpty ? 'no answer' : out);
      return false;
    }

    try {
      await adb.connect();
      final installed = _parsePackageList(await adb.shell('pm list packages'));
      final viaDisable = usesDisable(installed) || oldAndroid(device.sdkVersion);
      // Apps the owner installed: "uninstall for user 0" deletes them for good (no copy in the
      // firmware to bring back), so they are only switched off. Undo = switch on.
      final userApps = _parsePackageList(await adb.shell('pm list packages -3')).toSet();
      final dream = (await adb.shell('settings get secure screensaver_components')).trim();
      for (final pkg in packages) {
        final name = pkg.packageName;
        try {
          // One method refused (Xiaomi keeps some ad apps from being
          // uninstalled, but lets them be disabled): try the other one.
          // Android 5–6: switched off only — an uninstall might not come back there
          final ok = userApps.contains(name) || oldAndroid(device.sdkVersion)
              ? await disable(name)
              : viaDisable
                  ? (await disable(name) || await uninstall(name))
                  : (await uninstall(name) || await disable(name));
          (ok ? removed : failed).add(name);
        } catch (_) {
          failed.add(name);
        }
      }
      // Remembered on the TV itself: «Вернуть всё скрытое» works from any phone, after a
      // reinstall, without History (a chat report: history gone, the TV could not be put back).
      if (removed.isNotEmpty) {
        try {
          await adb.shell("printf '%s\\n' ${removed.join(' ')} >> $_hiddenFile");
        } catch (_) {}
      }
      // The firmware's screensaver was removed: switch to our clock, otherwise
      // StarOS re-enables its own screensaver at boot while it stays selected.
      final dreamPkg = dream.split(',').first.split('/').first;
      if (removed.contains(dreamPkg)) {
        var clock = false;
        if (installed.contains(launcherPkg)) {
          if (await _launcherVer(adb) >= 5) {
            await adb.shell('settings put secure screensaver_components $launcherPkg/.ClockDream');
            clock = true;
          }
        }
        // No screensaver left: the TV would go to sleep at the screen timeout (often 10 min),
        // in the middle of a film. A longer one instead; the old value comes back with «Вернуть».
        if (!clock) await _longerScreenTimeout(adb);
      }
    } finally {
      adb.close();
    }

    final savedMb = packages
        .where((p) => removed.contains(p.packageName))
        .fold(0, (s, p) => s + p.sizeMb);

    return CleanResult(
      removedCount:   removed.length,
      savedMb:        savedMb,
      backupId:       jsonEncode(removed), // JSON list → used by rollback
      failedPackages: failed,
      completedAt:    DateTime.now(),
    );
  }

  // ── Rollback ─────────────────────────────────────────────────────────────────

  /// Restore previously removed packages. [backupId] is the JSON list of
  /// package names produced by [clean].
  /// Set by [rollback]: the apps are back, the TV shows them after a restart (Android 8).
  static bool rollbackNeedsRestart = false;

  /// 1.3.332: one app of a cleaning back (DravenHeLL: «в истории отключённых пакетах включать их
  /// каждый по отдельности»). The screen timeout the cleaning changed stays as it is.
  Future<bool> restoreOne(TvDevice device, String pkg) => rollback(device, jsonEncode([pkg]), screenTimeout: false);

  Future<bool> rollback(TvDevice device, String backupId, {bool screenTimeout = true}) async {
    if (backupId.isEmpty) return false;

    List<String> pkgs;
    try {
      pkgs = (jsonDecode(backupId) as List).cast<String>();
    } catch (_) {
      return false;
    }
    if (pkgs.isEmpty) return true;

    rollbackNeedsRestart = false;
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    int failures = 0;
    try {
      await adb.connect();
      for (final name in pkgs) {
        try {
          // Uninstalled for user 0 → install-existing; disabled (Sber/Yandex) → enable.
          final out = (await adb.shell('pm install-existing $name')).toLowerCase();
          final back = out.contains('success') || out.contains('installed for user');
          final en = (await adb.shell('pm enable $name')).toLowerCase();
          // hidden on Android 5–6 (see clean): unhidden
          final un = oldAndroid(device.sdkVersion)
              ? (await adb.shell('pm unhide $name 2>&1')).toLowerCase().contains('hidden state: false')
              : false;
          if (!back && !un && !en.contains('new state: enabled')) {
            failures++;
            // 1.3.212: what the TV answered, in the report — «Часть приложений вернуть не удалось»
            // came with nothing to go by (Philips TPM171E, Android 8)
            AppLog.error('rollback $name', 'install-existing: ${out.trim()}; enable: ${en.trim()}');
          }
        } catch (e) {
          failures++;
          AppLog.error('rollback $name', e);
        }
      }
      final old = screenTimeout ? int.tryParse((await adb.shell('cat $_screenOffFile 2>/dev/null')).trim()) : null;
      if (old != null && old > 0) {
        await adb.shell('settings put system screen_off_timeout $old; rm -f $_screenOffFile');
      }
      // Check what really came back: "Готово" was shown for an app that was gone for good.
      var enabled = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
      var missing = pkgs.where((p) => !enabled.contains(p)).toList();
      if (missing.isNotEmpty) {
        // 1.3.213: back, but not shown until the TV restarts. A Philips TPM171E (Android 8.0)
        // answered «installed for user 0» for five apps and kept them out of its list of apps —
        // «Часть приложений вернуть не удалось», a dozen tries. `dumpsys package` already said
        // installed=true, and after a restart all five were there (their owner, in the terminal).
        // (Putting the firmware's file back by hand, tried in 1.3.212, cannot work: «code is
        // missing», the firmware keeps the code of its apps beside the file, not in it.)
        final waiting = <String>[];
        for (final name in missing) {
          try {
            final st = await adb.shell('dumpsys package $name 2>/dev/null | grep -c "installed=true hidden=false.* enabled=[01]"');
            if ((int.tryParse(st.trim()) ?? 0) > 0) waiting.add(name);
          } catch (_) {}
        }
        if (waiting.isNotEmpty) {
          rollbackNeedsRestart = true;
          AppLog.error('rollback', 'back after a restart of the TV: ${waiting.join(', ')}');
        }
        missing = missing.where((p) => !waiting.contains(p)).toList();
        failures = missing.length;
      }
      if (missing.isNotEmpty) {
        AppLog.error('rollback', 'not back: ${missing.join(', ')}');
        failures = failures < missing.length ? missing.length : failures;
      }
    } finally {
      adb.close();
    }
    return failures == 0;
  }

  /// What TVCleanzer switched off on this TV, one package per line (see [clean]).
  static const _hiddenFile = '/data/local/tmp/tvcleanzer_hidden';

  /// «Вернуть всё скрытое»: switches back on everything TVCleanzer may have hidden on
  /// [device] that is hidden now — the TV's own list ([_hiddenFile]), [known] (History on this
  /// phone) and apps our database suggests hiding — and puts 0.5× animations back to 1×.
  /// Never stock home screens (that is «Вернуть стандартный лаунчер», it also unpins ours) and
  /// never anything else the firmware keeps off by itself (a Google TV box looped with its old
  /// home switched back on).
  Future<RestoreAllResult> restoreAllHidden(TvDevice device, {Iterable<String> known = const []}) async {
    final db = await _loadDb();
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final all = _parsePackageList(await adb.shell('pm list packages -u 2>/dev/null')).toSet();
      final present = _parsePackageList(await adb.shell('pm list packages')).toSet();
      final disabled = _parsePackageList(await adb.shell('pm list packages -d 2>/dev/null')).toSet();
      final hidden = {...disabled, ...all.where((p) => !present.contains(p))};
      final saved = (await adb.shell('cat $_hiddenFile 2>/dev/null'))
          .split(RegExp(r'\s+'))
          .where(_pkgName.hasMatch)
          .toSet();
      final ours = {
        ...saved,
        ...known,
        for (final e in db.entries)
          if (e.value.verdict == PackageVerdict.remove || e.value.verdict == PackageVerdict.caution) e.key,
      };
      final homes = {..._removableHomes, ..._googleTvHomes, ...await _stockHomes(adb, all)};
      final todo = hidden
          .where((p) => ours.contains(p) && !homes.contains(p) && p != launcherPkg)
          .toList()
        ..sort();
      final locked = <String>[];
      final said = <String, String>{};
      for (final p in todo) {
        try {
          said[p] = (await adb.shell('pm install-existing $p 2>&1')).trim();
          if (oldAndroid(device.sdkVersion)) await adb.shell('pm unhide $p 2>&1');
          final en = await adb.shell('pm enable $p 2>&1');
          // Haier H55P751UG: Google services switched off by a factory app — only the TV's
          // own settings may switch them back on
          if (en.contains('cannot change component state')) locked.add(p);
        } catch (e) {
          AppLog.error('restore all $p', e);
        }
      }
      final enabled = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
      final back = todo.where(enabled.contains).toList();
      var failed = todo.where((p) => !enabled.contains(p)).toList();
      // 1.3.347: a KTC box (Android 8.0) got none of its 13 apps back and the report said only
      // «not back». A second way for the same thing, with the user named, then what the TV
      // answered for each one still missing.
      if (failed.isNotEmpty) {
        for (final p in failed) {
          try {
            final b = await adb.shell('cmd package install-existing --user 0 $p 2>&1; pm enable --user 0 $p 2>&1');
            said[p] = '${said[p] ?? ''} | ${b.trim()}';
          } catch (e) {
            said[p] = '${said[p] ?? ''} | $e';
          }
        }
        final now = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
        back.addAll(failed.where(now.contains));
        failed = failed.where((p) => !now.contains(p)).toList();
      }
      if (failed.isNotEmpty) {
        AppLog.error('restore all', 'not back: ${failed.join(', ')}');
        for (final p in failed.take(6)) {
          final s = said[p] ?? '';
          AppLog.error('restore all $p', s.length > 200 ? s.substring(0, 200) : s);
        }
      }

      var anim = false;
      for (final k in _animKeys) {
        if ((await adb.shell('settings get global $k')).trim() == '0.5') {
          await adb.shell('settings put global $k 1');
          anim = true;
        }
      }
      // keep on the TV only what is still hidden
      await adb.shell(failed.isEmpty
          ? 'rm -f $_hiddenFile'
          : "printf '%s\\n' ${failed.join(' ')} > $_hiddenFile");
      return RestoreAllResult(
        restored: back,
        failed: failed.where((p) => !locked.contains(p)).toList(),
        locked: locked.where(failed.contains).toList(),
        labels: {
          for (final p in todo)
            if ((db[p]?.label ?? '').isNotEmpty) p: db[p]!.label,
        },
        animations: anim,
      );
    } finally {
      adb.close();
    }
  }

  // ── Launcher ──────────────────────────────────────────────────────────────

  /// Package name of the TV's current home screen app, or null when the
  /// system has no default and asks the user every time.
  Future<String?> currentLauncher(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell(
          'cmd package resolve-activity --brief '
          '-a android.intent.action.MAIN -c android.intent.category.HOME '
          '2>/dev/null || pm resolve-activity --brief '
          '-a android.intent.action.MAIN -c android.intent.category.HOME');
      final comp = out
          .split('\n')
          .map((l) => l.trim())
          .lastWhere((l) => _component.hasMatch(l), orElse: () => '');
      if (comp.isEmpty || comp.startsWith('android/')) return null; // chooser
      final pkg = comp.split('/').first;
      if (pkg == launcherPkg) return pkg;
      // 1.3.201: Google TV keeps launcherx as the HOME app; ours comes up through the Home-key
      // service (or, where the firmware drops that, the launcher's own watch). The tab said
      // «Google TV» there while ours opened on every Home (Xiaomi MiTV-AFKR0, Android 14).
      try {
        if (await _homeKeyBound(adb)) return launcherPkg;
        final watch = await adb.shell('dumpsys activity services $launcherPkg/.HomeWatch 2>/dev/null');
        if (watch.contains('HomeWatch') && watch.contains('app=ProcessRecord')) return launcherPkg;
      } catch (_) {}
      return pkg;
    } finally {
      adb.close();
    }
  }

  // ── TVCleanzer Launcher ───────────────────────────────────────────────────

  static const launcherPkg = 'com.tvcleanzer.launcher';
  static const launcherHome = '$launcherPkg/.HomeActivity';
  /// Chinese-Xiaomi HOME shim (see [_hardXiaomiOnce]): a whitelisted package name that the MIUI TV
  /// firmware accepts as HOME. It only opens our real launcher, which keeps its own package.
  static const shimPkg = 'com.bytv.launcher';
  static const shimHome = '$shimPkg/$shimPkg.HomeActivity';
  /// Backup of PatchWall's APK, taken before it is removed on Android 6 so it can always be put back.
  static const _tvhomeBackup = '/data/local/tmp/tvcleanzer_tvhome_backup.apk';
  /// versionCode of the launcher APK bundled in this app (launcher/AndroidManifest.xml).
  /// test/launcher_version_test.dart fails when the two differ: 1.3.62–1.3.63 shipped 0.56/0.57 with
  /// 55 here, so phones never auto-updated a 0.55 TV and showed no «new version» — held Volume
  /// stayed one step on Xiaomi for everyone who didn't press «Обновить лаунчер» by hand.
  static const bundledLauncherVersion = 338;
  static const _homeKeyService = '$launcherPkg/$launcherPkg.HomeKeyService';

  /// 1.3.123: the TV's own settings write it short («…/.HomeKeyService»). Left in the list, our
  /// «off and on» never switched it off, and a service the system marked crashed stayed unbound
  /// (a TCL, Android 12: enabled twice, bound never).
  static bool _isHomeKeyService(String s) => s == _homeKeyService || s == '$launcherPkg/.HomeKeyService';

  Future<bool> isLauncherInstalled(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('pm path $launcherPkg');
      return out.contains('package:');
    } finally {
      adb.close();
    }
  }

  /// Installs [apk] on the TV, makes it the home screen, applies [skin] and
  /// presses Home so the user sees it. Android 7+; Android 5–6 experimental.
  /// [onStep] reports progress for the UI.
  Future<LauncherBind> installLauncher(TvDevice device, Uint8List apk, String skin,
      {LauncherLook? look, bool keepSettings = false, void Function(String step)? onStep}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      onStep?.call(tr('Подключаемся к телевизору…'));
      await adb.connect();
      final sdk = int.tryParse(
              (await adb.shell('getprop ro.build.version.sdk')).trim()) ??
          device.sdkVersion;
      // Android 5–6 (SDK 21–23): experimental. No `cmd package` there, so the APK goes the
      // old way (copy + pm install) and Home is held only by our Home-key service.
      if (sdk > 0 && sdk < 21) {
        throw AdbException(
            tr('Нужен Android 5 или новее на телевизоре (сейчас SDK {0}).', [sdk]));
      }

      // 1.3.322: room for the copy and the install first (Haier Android TV DVB: 3 MB free, the copy
      // «closed early»). Caches go first, as the TV itself would; then the owner is told plainly.
      // 1.3.334: plus the reserve Android keeps from apps (sys_storage_threshold_*: 5 % of /data up
      // to 500 MB by default, more on some TVs). A Realme AI PONT (Android 11, MediaTek): 633 MB free
      // of 4.3 GB, our check passed, and the TV itself answered INSUFFICIENT_STORAGE every time.
      var space = await _dataSpace(adb);
      final reserve = space == null ? 0 : await _storageReserve(adb, space.total);
      // 1.3.352: the reserve counts as at most [_lowReserve]: [_installOne] lowers it for the install
      final need = apk.length * 3 + 30 * 1024 * 1024 + (reserve < _lowReserve ? reserve : _lowReserve);
      if (space != null && space.free < need) {
        onStep?.call(tr('Мало места на телевизоре — чистим кэш приложений…'));
        await adb.shell('pm trim-caches 1000000000000 2>&1', timeout: const Duration(seconds: 90));
        space = await _dataSpace(adb);
        if (space != null && space.free < need) {
          final freeMb = space.free ~/ 1048576, needMb = (need + 1048575) ~/ 1048576;
          AppLog.error('launcher install', 'not enough room: $freeMb MB free, $needMb MB needed');
          throw LowStorageException(
              tr('На телевизоре свободно {0} МБ, а для лаунчера нужно около {1} МБ. Посмотрите, кто занимает память: «Apps» → «Память телевизора».',
                  [freeMb, needMb]),
              freeMb: freeMb, needMb: needMb);
        }
      }

      onStep?.call(tr('Устанавливаем лаунчер…'));
      var res = await _installOne(adb, apk, const Duration(seconds: 90), flags: '-r');
      var keep = keepSettings;
      LauncherState? saved;
      if (!res.contains('Success') && needsCleanReinstall(res)) {
        // A launcher signed with another key (early builds, a test build) or left half-removed
        // («pm uninstall --user 0» from a chat tip): `install -r` can never replace it. TCL owners
        // stayed on an old launcher until they ran two uninstall commands by hand (#23, #6).
        // Its favourites, hidden and kids lists are read first and given back; its look is the
        // phone's copy, read from this TV on the Launcher tab.
        AppLog.error('launcher install', 'clean reinstall: ${_installReason(res)}');
        onStep?.call(tr('Старый лаунчер не обновляется — ставим заново, избранное сохраним…'));
        try {
          saved = await launcherState(device);
        } catch (_) {}
        await adb.shell('pm uninstall --user 0 $launcherPkg 2>&1; pm uninstall $launcherPkg 2>&1');
        res = await _installOne(adb, apk, const Duration(seconds: 90), flags: '-r');
        keep = false;
        if (!res.contains('Success')) {
          // never leave the TV without a home screen: its own one comes back
          await _restoreStockHomes(adb);
          await adb.shell('input keyevent 3');
        }
      }
      if (!res.contains('Success')) throw AdbException(_installError(res, launcher: true));
      try {
        await _moveInside(adb);
      } catch (e) {
        AppLog.error('launcher', 'move inside: $e');
      }

      // 1.3.301: the launcher removed on the TV itself (a file manager, the TV's settings) can stay
      // as a package that is «not installed» for the TV's user. `install -r` then answers Success
      // and only updates that copy: no path, no HOME role («Failed»), the launcher never starts
      // (Александр Назимов, TCL Smart TV Pro, Android 12: «не установлен», launcher 2.67, stopped
      // true). Given back to the user first; put in anew only if that does not help.
      if (await _notForUser(adb)) {
        final ex = await adb.shell('cmd package install-existing --user 0 $launcherPkg 2>&1');
        AppLog.error('launcher install', 'not installed for the user; install-existing: ${ex.trim()}');
        if (await _notForUser(adb)) {
          await adb.shell('pm uninstall --user 0 $launcherPkg 2>&1; pm uninstall $launcherPkg 2>&1');
          res = await _installOne(adb, apk, const Duration(seconds: 90), flags: '-r');
          keep = false;
          if (!res.contains('Success')) throw AdbException(_installError(res, launcher: true));
          if (await _notForUser(adb)) AppLog.error('launcher install', 'still not installed for the user');
        }
      }

      // 1.3.347: a KTC box (868 MB of memory) took longer than 30 s to answer the first broadcast
      // right after the install, and the whole install was reported as failed («нет связи»)
      // while the launcher was in and running. Waited longer, asked once more, never fatal.
      if (!keep) {
        try {
          await adb.shell(_applyCommand(skin, look), timeout: const Duration(seconds: 60));
        } catch (e) {
          AppLog.error('launcher look', e);
          await Future<void>.delayed(const Duration(seconds: 3));
          try {
            await adb.shell(_applyCommand(skin, look), timeout: const Duration(seconds: 60));
          } catch (e2) {
            AppLog.error('launcher look', e2);
          }
        }
      }
      await _allowWatch(adb, look);
      final bind = await _bind(adb, sdk, onStep: onStep);
      if (saved != null) {
        try {
          final favs = saved.apps.where((a) => a.fav >= 0).toList()..sort((a, b) => a.fav.compareTo(b.fav));
          await applyLauncher(device,
              favorites: favs.map((a) => a.pkg).toList(),
              hidden: saved.apps.where((a) => a.hidden).map((a) => a.pkg).toSet(),
              kidsApps: saved.apps.where((a) => a.kids).map((a) => a.pkg).toSet());
        } catch (e) {
          AppLog.error('launcher reinstall lists', e);
        }
      }
      return bind;
    } finally {
      adb.close();
    }
  }

  /// The launcher's package is on the TV, but not for the user who watches it: the system says
  /// so itself (`installed=false`) and gives no path. Only both together: a firmware that
  /// answers one of the two with nothing must not get its launcher put in anew.
  Future<bool> _notForUser(AdbClient adb) async {
    if ((await adb.shell('pm path $launcherPkg 2>/dev/null')).contains('package:')) return false;
    final d = await adb.shell('dumpsys package $launcherPkg 2>/dev/null | grep -m1 "User 0:"');
    return d.contains('installed=false');
  }

  /// The launcher APK bundled with this app, or null in a build without it.
  static Future<Uint8List?> bundledLauncherApk() async {
    try {
      final data = await rootBundle.load('assets/launcher/tvcleanzer-launcher.apk');
      return data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
    } catch (_) {
      return null;
    }
  }

  /// The Chinese-Xiaomi HOME shim APK bundled with this app, or null in a build without it.
  static Future<Uint8List?> bundledShimApk() async {
    try {
      final data = await rootBundle.load('assets/launcher/bytv-launcher.apk');
      return data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
    } catch (_) {
      return null;
    }
  }

  /// Brings the TV's TVCleanzer Launcher up to the bundled version when it is older: owners
  /// never pressed «Обновить лаунчер» and kept fixed bugs (a Philips spoke and paused YouTube
  /// on Volume with an old launcher, until the owner updated it by hand). Careful:
  ///  * only when our launcher is installed and older — never installs it on its own;
  ///  * only when our launcher is what the TV shows: nothing playing is interrupted
  ///    (the check below presses Home); otherwise it waits for the next connection;
  ///  * `install -r` keeps the launcher's own settings, favourites and photos; nothing
  ///    from the phone (skin, look) is sent;
  ///  * then pinned again gently ([_bind] gentle): HOME setting and key filter only; nothing
  ///    of the firmware is taken off, and a Home-key service the owner switched off stays off.
  /// Returns the new versionCode, or null when nothing was done.
  Future<int?> autoUpdateLauncher(TvDevice device, Uint8List apk) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _healUnsafePins(adb);
      final v = await _launcherVer(adb);
      if (v <= 0 || v >= bundledLauncherVersion) return null;
      final front = await _frontPackage(adb);
      if (front != launcherPkg) {
        AppLog.error('launcher auto-update', 'v$v on the TV, waits: $front is on screen');
        return null;
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? device.sdkVersion;
      if (sdk > 0 && sdk < 21) return null;
      final wasListed = (await adb.shell('settings get secure enabled_accessibility_services'))
          .trim()
          .split(':')
          .any(_isHomeKeyService);
      final res = await _installOne(adb, apk, const Duration(seconds: 90), flags: '-r');
      if (!res.contains('Success')) {
        AppLog.error('launcher auto-update', 'v$v: ${res.trim()}');
        return null;
      }
      await _allowWatch(adb, null);
      final b = await _bind(adb, sdk, gentle: true, keepService: wasListed);
      AppLog.error('launcher auto-update', 'v$v → v$bundledLauncherVersion, home: ${b.name}');
      // 1.3.289: never leave a black screen behind an update. A W2 box (Android 11, stock home
      // off) went black after an update from an iPhone while the box itself was alive. If Home
      // does not bring the new launcher up and its process is not even running, the stock
      // home screens come back (no-op where they were never switched off).
      if (!await _homeOpensOurs(adb)) {
        final pid = (await adb.shell('pidof $launcherPkg 2>/dev/null')).trim();
        if (pid.isEmpty) {
          AppLog.error('launcher auto-update', 'v$bundledLauncherVersion does not start: stock home back');
          await _restoreStockHomes(adb);
          await adb.shell('input keyevent 3');
        }
      }
      return bundledLauncherVersion;
    } finally {
      adb.close();
    }
  }

  /// "Make it the home screen again" without reinstalling (Launcher tab).
  /// [googleTvHard]: the owner said "yes" to switching Google TV Home off (see [_bind]).
  Future<LauncherBind> rebindLauncher(TvDevice device,
      {void Function(String step)? onStep, bool googleTvHard = false}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? device.sdkVersion;
      return await _bind(adb, sdk, onStep: onStep, googleTvHard: googleTvHard);
    } finally {
      adb.close();
    }
  }

  /// Stock home screens we may take off the TV (for user 0, restorable) when the firmware
  /// keeps bringing them back: Android TV / Leanback launchers and Xiaomi PatchWall
  /// (it opens itself at every power-on, CleanYourTV xiaomi-mi-tv-4a). Never Google TV's
  /// launcherx (Home falls to a recovery screen), never Yandex/Sber homes (their apps live there).
  static const _removableHomes = [
    'com.google.android.tvlauncher',
    'com.google.android.leanbacklauncher',
    'com.mitv.tvhome.atv',
  ];

  /// "pkg/.Activity" and nothing else (some firmwares print errors with slashes).
  static final _component = RegExp(r'^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+$');

  static String? _pkgOf(String comp) => comp.contains('/') ? comp.split('/').first : null;

  Future<String> _resolvedHome(AdbClient adb) async {
    final out = await adb.shell('cmd package resolve-activity --brief '
        '-a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null');
    return out.split('\n').map((l) => l.trim()).lastWhere((l) => _component.hasMatch(l), orElse: () => '');
  }

  /// What is on screen. Xiaomi MiTV-MZTU0 (Android 14) prints only «ResumedActivity:», neither
  /// mResumedActivity nor topResumedActivity: front was always null there, so «Сделать главным»
  /// said «телевизор не даёт» while ours was on screen, and the launcher never auto-updated
  /// («waits: null is on screen», 1.3.201). The focused window is the last resort.
  Future<String?> _frontPackage(AdbClient adb) async {
    final pkg = RegExp(r'\s([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+');
    final out = await adb.shell('dumpsys activity activities 2>/dev/null | '
        'grep -m2 -E "mResumedActivity|topResumedActivity|^ *Resumed(Activity)?:"');
    final m = pkg.firstMatch(out);
    if (m != null) return m.group(1);
    final win = await adb.shell('dumpsys window 2>/dev/null | grep -m2 -E "mCurrentFocus|mFocusedApp"');
    return pkg.firstMatch(win)?.group(1);
  }

  /// Home key -> is our launcher in front? Two tries (some TVs take a moment).
  Future<bool> _homeOpensOurs(AdbClient adb) async {
    for (var i = 0; i < 2; i++) {
      await adb.shell('input keyevent 3');
      await Future<void>.delayed(const Duration(milliseconds: 2500));
      var front = await _frontPackage(adb);
      // Android's "open with" list instead of a home screen (Haier MatrixTV: the HOME
      // role did not stick): pick our launcher there with "Always", like the owner would.
      if (front == 'android' && await _pickHomeInChooser(adb)) front = await _frontPackage(adb);
      if (front != launcherPkg) continue;
      // Yandex TV puts its own home over ours a few seconds later: look again.
      await Future<void>.delayed(const Duration(milliseconds: 4000));
      if (await _frontPackage(adb) == launcherPkg) return true;
    }
    await _logHomeState(adb);
    return false;
  }

  /// Words of the chooser's "Always" button, when the firmware renamed its id.
  static final _alwaysWord = RegExp(r'^(всегда|завжди|always|siempre|sempre|immer|toujours)$', caseSensitive: false);

  /// Centre of the first on-screen element (uiautomator dump) whose text or
  /// resource-id passes [match]; null when there is none.
  static (int, int)? uiPoint(String xml, bool Function(String text, String id) match) {
    final node = RegExp(r'<node\b[^>]*>');
    String attr(String n, String a) => RegExp('\\b$a="([^"]*)"').firstMatch(n)?.group(1) ?? '';
    for (final m in node.allMatches(xml)) {
      final n = m.group(0)!;
      if (!match(attr(n, 'text').trim(), attr(n, 'resource-id'))) continue;
      final b = RegExp(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]').firstMatch(attr(n, 'bounds'));
      if (b == null) continue;
      final x1 = int.parse(b.group(1)!), y1 = int.parse(b.group(2)!);
      final x2 = int.parse(b.group(3)!), y2 = int.parse(b.group(4)!);
      if (x2 <= x1 || y2 <= y1) continue;
      return ((x1 + x2) ~/ 2, (y1 + y2) ~/ 2);
    }
    return null;
  }

  /// In Android's home chooser: our launcher, then "Always". True when it was tapped.
  Future<bool> _pickHomeInChooser(AdbClient adb) async {
    Future<String> dump() => adb.shell('uiautomator dump /data/local/tmp/tvc_ui.xml >/dev/null 2>&1; '
        'cat /data/local/tmp/tvc_ui.xml 2>/dev/null; rm -f /data/local/tmp/tvc_ui.xml');
    try {
      final item = uiPoint(await dump(), (t, _) => t == 'TVCleanzer');
      if (item == null) {
        AppLog.error('home chooser', 'no TVCleanzer in the list');
        return false;
      }
      await adb.shell('input tap ${item.$1} ${item.$2}');
      await Future<void>.delayed(const Duration(milliseconds: 1200));
      if (await _frontPackage(adb) != 'android') return true; // that tap already opened it
      final always = uiPoint(await dump(),
          (t, id) => id == 'android:id/button_always' || _alwaysWord.hasMatch(t));
      if (always == null) {
        AppLog.error('home chooser', 'no "Always" button');
        return false;
      }
      await adb.shell('input tap ${always.$1} ${always.$2}');
      await Future<void>.delayed(const Duration(milliseconds: 1500));
      return true;
    } catch (e) {
      AppLog.error('home chooser', e);
      return false;
    }
  }

  static const _miSleepKey = 'disable_back_home_whitelist';
  static const _miStrKey = 'str_killbackgroud_pkg_white_list'; // Xiaomi's own spelling

  /// 1.3.352: a Chinese Xiaomi TV (com.mitv.tvhome) force-stops every third-party app two seconds
  /// after it goes to standby; Android then drops our Home-key service from its list, and none of
  /// our code can run (Денис Стародубцев, MiTV-MFFU0 «finch», 27.12.2026: «Force stopping
  /// com.tvcleanzer.launcher … from pid 837», the system itself). The firmware has two settings of
  /// its own for this: a switch for the ordinary standby, and a list of packages left alone in the
  /// deep one (STR), read once at boot. The owner's list is kept, ours is added to it or taken out.
  /// The switch is taken back only where we set it (its other values are not known to exist).
  Future<void> _miStandby(AdbClient adb, bool on) async {
    try {
      if (!(await adb.shell('pm path com.mitv.tvhome 2>/dev/null')).contains('package:')) return;
      final list = (await adb.shell('settings get system $_miStrKey'))
          .trim()
          .split(',')
          .map((s) => s.trim())
          .where((s) => RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(s) && s != 'null')
          .toList();
      final sleep = (await adb.shell('settings get global $_miSleepKey')).trim();
      if (on) {
        if (sleep != 'disable') await adb.shell('settings put global $_miSleepKey disable 2>&1');
        if (!list.contains(launcherPkg)) {
          await adb.shell('settings put system $_miStrKey ${[...list, launcherPkg].join(',')} 2>&1');
        }
        await _allowRevival(adb);
      } else if (list.contains(launcherPkg)) {
        if (sleep == 'disable') await adb.shell('settings delete global $_miSleepKey');
        list.remove(launcherPkg);
        await adb.shell(list.isEmpty
            ? 'settings delete system $_miStrKey'
            : 'settings put system $_miStrKey ${list.join(',')}');
      }
      AppLog.error('pin', 'mi standby $on: ${(await adb.shell('settings get global $_miSleepKey')).trim()}; '
          '${(await adb.shell('settings get system $_miStrKey')).trim()}');
    } catch (e) {
      AppLog.error('pin', 'mi standby: $e');
    }
  }

  /// The Chinese Xiaomi home and setup wizard that «Жёсткое закрепление» switched off on this
  /// TV, kept in [_xiaomiHardFile] so «Вернуть стандартный лаунчер» can switch them back on and
  /// give their rights back. A launcher reinstall or update does NOT read this file, so the hard
  /// pinning survives an update (unlike the stock homes in [_firmwareHomesFile]).
  static const _xiaomiHardFile = '/data/local/tmp/tvcleanzer_xiaomi_hard';

  /// Is «Жёсткое закрепление (китайский Xiaomi)» shown? 1.3.363: only on the model it was made
  /// for (Xiaomi S Pro 2025, MiTV-MFFU0, «finch») until its owner confirms that the launcher
  /// stays after standby there: it switches the TV's own home off, and nobody has proven it yet.
  Future<bool> hasMiHome(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      // Any Chinese Xiaomi with PatchWall: the shim path ([_hardXiaomiOnce]) handles the HOME
      // whitelist, so it is no longer limited to one model.
      return (await adb.shell('pm path com.mitv.tvhome 2>/dev/null')).contains('package:');
    } catch (_) {
      return false;
    } finally {
      adb.close();
    }
  }

  /// «Жёсткое закрепление (китайский Xiaomi)». The soft pinning is not enough on some Chinese
  /// Xiaomi firmwares — the system force-stops our launcher at standby or a timer and brings
  /// com.mitv.tvhome back (Денис Стародубцев, MiTV-MFFU0: «killAllThirdApp»). By the owner's
  /// explicit "yes" (after a warning) this switches com.mitv.tvhome and com.xiaomi.setupwizard
  /// off and takes away the rights they revive themselves with — the way Alex Zaguzin's S Pro
  /// 2025 script does, but reversibly. Safeguards: a guard on the TV ([_armGuard]) brings them back
  /// if the phone is lost halfway; everything is rolled back at once if Home then does not open ours
  /// or the network is gone (so a black screen is never left for good). «Вернуть стандартный лаунчер» ([uninstallLauncher]) undoes it. No raw `service call
  /// TvService` transaction codes from the script (firmware-specific); plain `pm disable-user`.
  Future<LauncherBind> hardPinXiaomi(TvDevice device, {void Function(String step)? onStep}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? device.sdkVersion;
      return await _hardXiaomiOnce(adb, sdk, onStep);
    } finally {
      adb.close();
    }
  }

  Future<LauncherBind> _hardXiaomiOnce(AdbClient adb, int sdk, void Function(String step)? onStep) async {
    if (!(await adb.shell('pm path com.mitv.tvhome 2>/dev/null')).contains('package:')) {
      return _bind(adb, sdk, onStep: onStep); // not a Chinese Xiaomi: the ordinary pinning
    }
    // 1. The ordinary strong bind first: key filter, Home-key service, permissions. Harmless here,
    //    and helps the Home key where the firmware passes it on.
    await _bindOnce(adb, sdk, onStep: onStep);
    // 2. Our real launcher must be installed: the phone configures it, and the shim opens it.
    if (!(await adb.shell('pm path $launcherPkg 2>/dev/null')).contains('package:')) {
      AppLog.error('xiaomi shim', 'our launcher is not installed');
      return LauncherBind.failed;
    }
    // 3. Chinese Xiaomi (MIUI TV) lets only a whitelisted package name be HOME
    //    (PackageManagerService.chooseBestActivity / isThirdpartyHomeAllowed). Our own name is not
    //    on the list, com.bytv.launcher is — so we install a tiny no-UI shim under that name that
    //    just opens our real launcher. Our launcher keeps its own name and all its features.
    final shim = await bundledShimApk();
    if (shim == null) {
      AppLog.error('xiaomi shim', 'no shim apk bundled');
      return LauncherBind.failed;
    }
    onStep?.call(tr('Ставим модуль закрепления…'));
    var ri = await _installOne(adb, shim, const Duration(seconds: 90), flags: '-r');
    if (!ri.contains('Success') && needsCleanReinstall(ri)) {
      await adb.shell('pm uninstall --user 0 $shimPkg 2>&1; pm uninstall $shimPkg 2>&1');
      ri = await _installOne(adb, shim, const Duration(seconds: 90), flags: '-r');
    }
    if (!ri.contains('Success')) throw AdbException(_installError(ri, launcher: true));

    // 4. Android 7+: the whitelist lets the shim become HOME without touching PatchWall. Try that
    //    first — it is the reversible, low-risk path (no uninstall).
    if (sdk >= 24) {
      onStep?.call(tr('Закрепляем лаунчер…'));
      await adb.shell('cmd package set-home-activity --user 0 $shimHome 2>&1');
      if (await _resolvedHome(adb) == shimPkg && await _homeOpensOurs(adb) && await _networkUp(adb)) {
        await _ensureHomeKeyService(adb);
        await _miStandby(adb, true);
        AppLog.error('xiaomi shim', 'set as home via whitelist, PatchWall kept');
        return LauncherBind.role;
      }
      AppLog.error('xiaomi shim', 'set-home did not stick; taking PatchWall off');
    }

    // 5. Android 6, or the firmware ignored set-home: take PatchWall (and the store that reinstalls
    //    it) off so the shim is the only whitelisted HOME left. Back PatchWall's APK up first:
    //    `uninstall --user 0` keeps a system app in /system, but `install-existing` is Android 7+
    //    only, so on Android 6 the backup is the only way back.
    onStep?.call(tr('Закрепляем лаунчер…'));
    final installed = _parsePackageList(await adb.shell('pm list packages')).toSet();
    final present = const ['com.mitv.tvhome', 'com.xiaomi.mitv.appstore'].where(installed.contains).toList();
    await adb.shell('p=\$(pm path com.mitv.tvhome 2>/dev/null | sed -n "s/^package://p" | head -1); '
        'if [ -n "\$p" ]; then cp "\$p" $_tvhomeBackup 2>/dev/null; fi');
    // 6. The TV's own safety net: it puts PatchWall back (from the backup on Android 6) in 180 s
    //    unless the check below passes, so a lost phone never leaves a black screen for good.
    final token = await _armShimGuard(adb, present);
    final off = <String>[];
    for (final p in present) {
      AppLog.error('xiaomi shim', 'switching off $p');
      var out = await adb.shell('pm disable-user --user 0 $p 2>&1');
      if (out.contains('new state: disabled')) {
        off.add(p);
        continue;
      }
      // Android 6: disable is refused (uid 1000). Uninstall for user 0 instead.
      out = await adb.shell('pm uninstall --user 0 $p 2>&1');
      if (out.contains('Success') ||
          !(await adb.shell('pm path $p 2>/dev/null')).contains('package:')) {
        off.add(p);
      } else {
        AppLog.error('xiaomi shim $p', out.trim());
        if (p == 'com.mitv.tvhome') break;
      }
    }
    if (!off.contains('com.mitv.tvhome')) {
      AppLog.error('xiaomi shim', 'PatchWall could not be switched off or removed: nothing kept');
      await _restoreXiaomiHard(adb, off);
      await _keepGuard(adb, token);
      throw AdbException(tr('На этой прошивке родной экран Xiaomi нельзя ни отключить, ни удалить. Закрепление здесь не помогло, телевизор не тронут.'));
    }
    if (sdk >= 24) await adb.shell('cmd package set-home-activity --user 0 $shimHome 2>&1');
    await _ensureHomeKeyService(adb);
    await _miStandby(adb, true);
    // 7. Keep it only if Home opens our launcher (through the shim) AND the network survived;
    //    otherwise put everything back at once.
    if (await _homeOpensOurs(adb) && await _networkUp(adb)) {
      await adb.shell("printf '%s\\n' ${off.map((p) => "'$p'").join(' ')} > $_xiaomiHardFile");
      await _revokeXiaomiRevival(adb);
      await _keepGuard(adb, token);
      await _syncStockOff(adb);
      AppLog.error('xiaomi shim', 'done via shim: ${off.join(', ')} off');
      return LauncherBind.hard;
    }
    AppLog.error('xiaomi shim', 'home does not open ours or no network: rolling back');
    await _restoreXiaomiHard(adb, off);
    await _keepGuard(adb, token);
    return LauncherBind.failed;
  }

  /// The appops com.mitv.tvhome uses to come back after standby and a reboot (Alex Zaguzin's
  /// script). Reversed by [_restoreXiaomiHard] back to their default state.
  static const _xiaomiRevival = ['BIND_ACCESSIBILITY_SERVICE', 'RUN_IN_BACKGROUND', 'WAKE_LOCK'];

  Future<void> _revokeXiaomiRevival(AdbClient adb) async {
    const home = 'com.mitv.tvhome';
    await adb.shell(
        'pm revoke $home android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; '
        'pm revoke $home android.permission.INTERACT_ACROSS_USERS 2>/dev/null; '
        'pm revoke $home android.permission.FOREGROUND_SERVICE 2>/dev/null');
    for (final op in _xiaomiRevival) {
      await adb.shell('cmd appops set $home $op deny 2>/dev/null');
    }
    await adb.shell('cmd appops set $home SYSTEM_ALERT_WINDOW ignore 2>/dev/null');
  }

  /// Switches the Chinese Xiaomi home and setup wizard back on and gives their rights back.
  /// [known] on a rollback; otherwise the list this TV remembers in [_xiaomiHardFile].
  Future<void> _restoreXiaomiHard(AdbClient adb, [List<String>? known]) async {
    const restorable = ['com.mitv.tvhome', 'com.xiaomi.setupwizard', 'com.xiaomi.mitv.appstore'];
    final list = known ??
        (await adb.shell('cat $_xiaomiHardFile 2>/dev/null'))
            .split(RegExp(r'\s+'))
            .where(restorable.contains)
            .toList();
    // Put the native home back first (from /system, or the backup on Android 6 where install-existing
    // does not exist), so a home screen exists before the shim goes.
    const home = 'com.mitv.tvhome';
    for (final p in list) {
      AppLog.error('xiaomi hard', 'restoring $p');
      await adb.shell('pm install-existing $p 2>/dev/null; pm enable $p 2>&1');
      if (p == home && !(await adb.shell('pm path $home 2>/dev/null')).contains('package:')) {
        await adb.shell('[ -f $_tvhomeBackup ] && pm install -r $_tvhomeBackup 2>&1');
      }
    }
    if (list.contains(home)) {
      await adb.shell(
          'pm grant $home android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; '
          'pm grant $home android.permission.FOREGROUND_SERVICE 2>/dev/null; '
          'pm grant $home android.permission.INTERACT_ACROSS_USERS 2>/dev/null');
      for (final op in [..._xiaomiRevival, 'SYSTEM_ALERT_WINDOW']) {
        await adb.shell('cmd appops set $home $op default 2>/dev/null');
      }
    }
    // Hand HOME back to PatchWall (if it is there) and take the shim off — always, even when nothing
    // was switched off (the Android 7+ path keeps PatchWall but still installs the shim as home).
    if ((await adb.shell('pm path $home 2>/dev/null')).contains('package:')) {
      await adb.shell('cmd package set-home-activity --user 0 $home/.MainActivityUserMode 2>/dev/null');
    }
    await adb.shell('pm uninstall --user 0 $shimPkg 2>&1; pm uninstall $shimPkg 2>&1');
    await adb.shell('rm -f $_xiaomiHardFile $_tvhomeBackup 2>/dev/null');
  }

  /// For «?» reports: what the TV did with Home and whether our Home-key service runs.
  Future<void> _logHomeState(AdbClient adb) async {
    try {
      final front = await _frontPackage(adb);
      final acc = (await adb.shell('settings get secure enabled_accessibility_services')).trim();
      final bound = (await adb.shell(
              'dumpsys accessibility 2>/dev/null | grep -iE "bound services|enabled services|crashed" | head -4'))
          .replaceAll(RegExp(r'\s+'), ' ');
      final res = await _resolvedHome(adb);
      AppLog.error('home', 'front=$front; resolves=${res.isEmpty ? '-' : res}; acc=$acc; $bound');
    } catch (_) {}
  }

  /// Makes our launcher the home screen and checks it with a real Home press:
  ///  1. HOME role / preferred home + our Home-key service;
  ///  2. still not ours: take the stock Android TV launcher or PatchWall off the TV
  ///     (restorable; only after our launcher is confirmed to open), then check again.
  ///  [gentle] (the automatic update): HOME setting, key filter and the Home-key service only —
  ///  nothing of the firmware is taken off (no PatchWall, no stock homes, no Google TV).
  Future<LauncherBind> _bind(AdbClient adb, int sdk,
      {void Function(String step)? onStep, bool googleTvHard = false, bool gentle = false, bool keepService = false}) async {
    final b = await _bindOnce(adb, sdk,
        onStep: onStep, googleTvHard: googleTvHard, gentle: gentle, keepService: keepService);
    if (b != LauncherBind.failed && b != LauncherBind.needsGoogleTvHard) await _syncStockOff(adb);
    return b;
  }

  /// Tells our launcher whether the TV's own home screen is switched off (also on TVs
  /// pinned by 1.3.17–1.3.22, which did it without asking): then its settings warn to
  /// remove it only with TVCleanzer, never in the TV's settings (black screen otherwise).
  Future<void> _syncStockOff(AdbClient adb) async {
    try {
      final disabled = _parsePackageList(await adb.shell('pm list packages -d')).toSet();
      final present = _parsePackageList(await adb.shell('pm list packages')).toSet();
      final all = _parsePackageList(await adb.shell('pm list packages -u')).toSet();
      final off = (await _stockHomes(adb, all))
          .any((p) => disabled.contains(p) || (all.contains(p) && !present.contains(p)));
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --ez stockOff $off');
    } catch (e) {
      AppLog.error('stockOff', e);
    }
  }

  Future<LauncherBind> _bindOnce(AdbClient adb, int sdk,
      {void Function(String step)? onStep, bool googleTvHard = false, bool gentle = false, bool keepService = false}) async {
    onStep?.call(tr('Делаем главным экраном…'));
    await _keepGuardLog(adb);
    await _healUnsafePins(adb);
    await _healGoogleTvHome(adb);
    await _finishSetup(adb);
    if (sdk >= 29) {
      final r = await adb.shell('cmd role add-role-holder android.app.role.HOME $launcherPkg 2>&1');
      if (r.trim().isNotEmpty) AppLog.error('home role', r.trim());
      if (r.toLowerCase().contains('exception')) await adb.shell('cmd package set-home-activity $launcherHome');
    } else {
      await adb.shell('cmd package set-home-activity $launcherHome');
    }
    // «ТВ» in the launcher reads the tuner's channel list to open the antenna, not the last
    // HDMI (runtime permission; refused on some firmwares — then the launcher falls back).
    if (sdk >= 23) {
      await adb.shell('pm grant $launcherPkg com.android.providers.tv.permission.READ_EPG_DATA 2>&1');
    }
    // «Запущенные»: the launcher's own recent-apps row reads usage stats (Android 5.1+)
    if (sdk >= 22) {
      await adb.shell('appops set $launcherPkg GET_USAGE_STATS allow 2>&1');
    }
    // 0.69: the launcher puts its Home-key service back after a reboot if the TV dropped it
    // (TCL Smart TV Pro 55C745: fine until a reboot, then the stock home again)
    await adb.shell('pm grant $launcherPkg android.permission.WRITE_SECURE_SETTINGS 2>&1');
    // launcher 2.72: «all files» for the photo picker, on every TV (see [_ensureHomeKeyService])
    await adb.shell('appops set $launcherPkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null; '
        'pm grant $launcherPkg android.permission.READ_EXTERNAL_STORAGE 2>/dev/null; '
        'pm grant $launcherPkg android.permission.READ_MEDIA_IMAGES 2>/dev/null');
    // 1.3.138: «draw over other apps» lets the launcher open itself after a boot where the firmware
    // drops our service (be311 / com.master.t972), and the plain mouse pointer needs it anyway
    await adb.shell('appops set $launcherPkg SYSTEM_ALERT_WINDOW allow 2>&1');
    // 1.3.204: kept out of battery saving — a Chinese MiTV-MFTR0 force-stopped the launcher in its
    // sleep (report: «stopped true», the Home-key service off) and woke on PatchWall
    await adb.shell('dumpsys deviceidle whitelist +$launcherPkg >/dev/null 2>&1; '
        'cmd appops set $launcherPkg RUN_ANY_IN_BACKGROUND allow 2>&1');
    // 1.3.334: MIUI / HyperOS keep their own «autostart» switch (app op 10008) and «start in the
    // background» (10021): without them the TV's cleaner stops the launcher at standby and it stays
    // stopped across reboots (MiTV-MFFU0, Xiaomi S Pro 2025, China HyperOS: «stopped true», the
    // service crashed, the Chinese home after every standby). Unknown ops elsewhere: ignored.
    // 1.3.335: Xiaomi only (elsewhere Android answered «Bad operation #10008» into every report),
    // and `appops` where there is no `cmd` (MiTV4-ANSM0, Android 6: «cmd: not found»)
    final miOps = await adb.shell('case "\$(getprop ro.product.manufacturer)" in *[Xx]iaomi*) '
        'if command -v cmd >/dev/null 2>&1; then A="cmd appops"; else A=appops; fi; '
        '\$A set $launcherPkg 10008 allow 2>&1; \$A set $launcherPkg 10021 allow 2>&1;; esac');
    if (miOps.trim().isNotEmpty && !RegExp('Unknown|Bad operation|not found').hasMatch(miOps)) {
      AppLog.error('pin', 'miui ops: ${miOps.trim()}');
    }
    await _miStandby(adb, true);
    // Bluetooth pill (0.63): what is connected needs BLUETOOTH_CONNECT on Android 12+
    if (sdk >= 31) {
      await adb.shell('pm grant $launcherPkg android.permission.BLUETOOTH_CONNECT 2>&1; '
          'pm grant $launcherPkg android.permission.BLUETOOTH_ADVERTISE 2>&1');
    }
    // «Экран гаснет без пульта» in the launcher's own settings (0.59): the screen timeout
    if (sdk >= 23) {
      await adb.shell('appops set $launcherPkg WRITE_SETTINGS allow 2>&1');
      // launcher 2.01: «Защищённое соединение» puts Happ on the TV without the extra permission screen
      // 1.3.289: only when not allowed yet — Android 11 kills the app on every set of this op
      // («Killing …: REQUEST_INSTALL_PACKAGES changed», Xiaomi AFKR0): the Home-key service
      // crashed right after being bound, three times in one «Сделать главным»
      if (sdk >= 26) {
        final op = await adb.shell('appops get $launcherPkg REQUEST_INSTALL_PACKAGES 2>&1');
        if (!op.contains('allow')) {
          await adb.shell('appops set $launcherPkg REQUEST_INSTALL_PACKAGES allow 2>&1');
        }
      }
    }
    // Where Home already opens us through the HOME setting, the service must not catch keys:
    // that costs key repeat — held Volume moves one step (Haier FF Pro, Xiaomi MOEU1, and many
    // Xiaomi owners in the chat: held «−» no longer went down to mute). Xiaomi was kept on the
    // filter for the Mi key; the service still puts our launcher back over PatchWall by its
    // window, so holding Volume matters more.
    await _setKeyFilter(adb, true);
    if (_pkgOf(await _resolvedHome(adb)) == launcherPkg) {
      await _setKeyFilter(adb, false);
      if (!await _homeOpensOurs(adb)) await _setKeyFilter(adb, true);
    }
    // Firmwares that force their own launcher on Home: our accessibility service catches the
    // Home key. It must not only be listed but really running ("bound"). (Without the key
    // filter it still puts our launcher back over a stock screen that comes up at power-on.)
    // The automatic update keeps the owner's choice: a service switched off in the TV's
    // settings stays off.
    final serviceListed = (await adb.shell('settings get secure enabled_accessibility_services'))
        .trim()
        .split(':')
        .any(_isHomeKeyService);
    // 1.3.286: [keepService] — listed before the update. Yandex TV drops it from the list while
    // the package is replaced, and the gentle bind took that for the owner's choice: after the
    // update to 2.52 the service never came back (Иля, Владимир, Максим: YNDX-00075 — Yandex's
    // home at every Home and power-on, the watch fighting it)
    if (!gentle || serviceListed || keepService) await _ensureHomeKeyService(adb);

    onStep?.call(tr('Проверяем кнопку «Домой»…'));
    final resolved = _pkgOf(await _resolvedHome(adb));
    if (await _homeOpensOurs(adb) && resolved == launcherPkg) {
      // Xiaomi: PatchWall still opens itself at every power-on (past the HOME role); our
      // Home-key service puts the launcher back over it by its window (0.56+). PatchWall is no
      // longer taken off the TV for that (1.3.66): a Xiaomi reset itself to factory two seconds
      // after «Установить лаунчер» (#46), and a Chinese MiTV had no home screen at all without
      // its PatchWall the next day (#2). Taken off by older versions: «Вернуть стандартный лаунчер».
      return LauncherBind.role;
    }
    // The automatic update never takes anything away: what pinned the launcher before
    // (stock homes already off, the Home-key service) is still in place.
    if (gentle) return await _homeOpensOurs(adb) ? LauncherBind.service : LauncherBind.failed;

    // Our launcher must open at all before anything is taken away.
    await adb.shell('am start -n $launcherHome');
    await Future<void>.delayed(const Duration(milliseconds: 2500));
    if (await _frontPackage(adb) != launcherPkg) return LauncherBind.failed;

    final installed = _parsePackageList(await adb.shell('pm list packages')).toSet();
    // Xiaomi's own homes stay (PatchWall included): see [_xiaomiOwn].
    final stock = _removableHomes.where((p) => installed.contains(p) && !_xiaomiOwn(p)).toList();
    final googleTv = installed.contains('com.google.android.apps.tv.launcherx');
    // 1.3.306: Android TV with no Google TV home, its own launcher already gone, and Home
    // falling to Google's setup screen (MECOOL KD1, Android 10: «не запускается лаунчер при
    // включении, и кнопка домой не работает» — home: setupwraith/.RecoveryActivity, our service
    // running, nothing caught). [_healGoogleTvHome] can only bring launcherx back, and there is
    // none here. The setup screen is switched off as on Google TV with the owner's «yes», under
    // the same guard, and kept off only if Home then really opens ours.
    const wraith = 'com.google.android.tungsten.setupwraith';
    if (!googleTv && installed.contains(wraith) && (await _resolvedHome(adb)).startsWith('$wraith/') &&
        await _ourHomeListed(adb)) {
      onStep?.call(tr('Закрепляем лаунчер…'));
      final token = await _armGuard(adb, [wraith]);
      AppLog.error('pin', 'Home falls to the setup screen and there is no Google TV home: switching off $wraith');
      final out = await adb.shell('pm disable-user --user 0 $wraith 2>&1');
      if (out.contains('new state: disabled')) {
        if (sdk >= 29) {
          await adb.shell('cmd role add-role-holder android.app.role.HOME $launcherPkg');
        } else {
          await adb.shell('cmd package set-home-activity $launcherHome');
        }
        if (await _homeOpensOurs(adb) && await _networkUp(adb)) {
          await _keepGuard(adb, token);
          return LauncherBind.hard;
        }
        AppLog.error('pin', 'Home still does not open ours: $wraith back on');
        await adb.shell('pm enable $wraith');
      } else {
        AppLog.error('setup screen', out.trim());
      }
      await _keepGuard(adb, token);
    }
    // The firmware's own home that Home opens whatever the HOME setting says (a be311 box,
    // Android 13: HOME resolved to ours, Home opened com.master.t972 every time).
    final fw = googleTv ? null : await _firmwareHome(adb);
    if (fw != null && !stock.contains(fw)) stock.add(fw);
    // Only what is safe to switch off, and only where the TV takes our launcher as a home at all.
    final safe = <String>[];
    if (stock.isNotEmpty && !googleTv) {
      if (await _ourHomeListed(adb)) {
        for (final p in stock) {
          if (await _safeToSwitchOff(adb, p)) safe.add(p);
        }
      } else {
        AppLog.error('pin', 'the TV does not list our launcher as a home: nothing switched off (${stock.join(', ')})');
      }
    }
    if (safe.isNotEmpty) {
      onStep?.call(tr('Закрепляем лаунчер…'));
      final viaDisable = usesDisable(installed) || oldAndroid(sdk);
      // the TV switches them back on by itself unless the check below passes (#3)
      final token = await _armGuard(adb, safe);
      final removed = <String>[];
      for (final p in safe) {
        AppLog.error('pin', 'switching off $p'); // in the «?» report even if the TV goes away now
        final out = viaDisable || p == fw
            ? await adb.shell('pm disable-user --user 0 $p 2>&1')
            : await adb.shell('pm uninstall -k --user 0 $p 2>&1');
        if (out.toLowerCase().contains('success') || out.contains('new state: disabled')) {
          removed.add(p);
        } else {
          AppLog.error('stock home $p', out.trim());
        }
      }
      // remembered on the TV: put back with «Вернуть стандартный лаунчер» ([_stockHomes])
      if (fw != null && removed.contains(fw)) await adb.shell("echo '$fw' > $_firmwareHomesFile");
      if (sdk >= 29) {
        await adb.shell('cmd role add-role-holder android.app.role.HOME $launcherPkg');
      } else {
        await adb.shell('cmd package set-home-activity $launcherHome');
      }
      if (await _homeOpensOurs(adb) && await _networkUp(adb)) {
        await _keepGuard(adb, token);
        return LauncherBind.hard;
      }
      // Did not help: never leave the TV without its own launcher.
      for (final p in removed) {
        await adb.shell('pm install-existing $p');
        await adb.shell('pm enable $p');
      }
      await _keepGuard(adb, token);
      if (fw != null) await adb.shell('rm -f $_firmwareHomesFile');
    }
    // Google TV whose firmware never starts our Home-key service (TCL Android 11/12 reports:
    // "enabled" but not "bound", even after off/on), or runs it but still lets launcherx
    // take Home, keeps its launcherx on Home and after
    // every power-on. Only with the owner's explicit "yes" ([googleTvHard], after a warning):
    // switch launcherx off together with the setup screen that would take Home after it
    // (restorable; what CleanYourTV google-tv lists do), kept only if Home really opens ours.
    // Never on its own: a Philips owner removed our launcher in the TV's settings afterwards
    // and was left with a black screen (nothing turned Google TV Home back on).
    // Also when the service IS running but Google TV still takes Home (a TCL Smart TV Pro,
    // Android 11 report: service bound, Home opened launcherx every time): offer the same.
    // TCL Google TV (G10 board, Smart TV Pro): HDMI is played by launcherx itself — with it
    // off, picking a source switched the input in hardware but nothing showed it, and the owner
    // landed back on our home (VIV, 1.3.48 report). There the hard way is never taken.
    final inputsInHome = googleTv && await _inputsLiveInGoogleTvHome(adb);
    if (inputsInHome) AppLog.error('google tv hard', 'skipped: HDMI is shown by launcherx');
    if (googleTv && googleTvHard && !inputsInHome) {
      onStep?.call(tr('Закрепляем лаунчер…'));
      final token = await _armGuard(adb, _googleTvHomes.where(installed.contains).toList());
      final off = <String>[];
      for (final p in _googleTvHomes.where(installed.contains)) {
        AppLog.error('pin', 'switching off $p (owner agreed)');
        final out = await adb.shell('pm disable-user --user 0 $p 2>&1');
        if (out.contains('new state: disabled')) {
          off.add(p);
        } else {
          AppLog.error('google tv home $p', out.trim());
        }
      }
      if (off.isNotEmpty) {
        await adb.shell('cmd role add-role-holder android.app.role.HOME $launcherPkg');
        // the launcher then warns in its settings: remove it only with TVCleanzer ([_syncStockOff])
        if (await _homeOpensOurs(adb) && await _networkUp(adb)) {
          await _keepGuard(adb, token);
          return LauncherBind.hard;
        }
        for (final p in off) {
          await adb.shell('pm enable $p');
        }
      }
      await _keepGuard(adb, token);
    }
    // Google TV, Yandex, Sber…: the stock home stays; our service sends Home to us.
    // From our own screen: Home pressed on the stock home itself only refreshes it, so the
    // check always failed where the TV already sat on launcherx (TCL Smart TV Pro, 1.3.78).
    if (googleTv) {
      // 1.3.349: with launcherx as home only a caught Home brings ours, and «Громкость: плавно»
      // means «keys as the TV does» — Home was never caught and «Сделать главным ещё раз» could
      // never work (a TCL Smart TV Pro, launcher 3.12: «owner: as the TV does», pressed again and
      // again). The owner asked for our home: keys are caught, held volume goes in steps.
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --ez volSmooth false >/dev/null 2>&1');
      await adb.shell('am start -n $launcherHome');
      await Future<void>.delayed(const Duration(milliseconds: 1500));
    }
    await adb.shell('input keyevent 3');
    await Future<void>.delayed(const Duration(milliseconds: 2500));
    if (await _frontPackage(adb) == launcherPkg) return LauncherBind.service;
    if (!googleTv && !gentle && await _catchHome(adb)) return LauncherBind.service;
    if (googleTv && !googleTvHard) {
      AppLog.error('google tv home', 'Home stays on launcherx (service bound: ${await _homeKeyBound(adb)})');
      await _logHomeService(adb);
      // Where HDMI lives in launcherx the hard way is never taken: asking «Закрепить надёжно?»
      // there only re-ran the pinning (CHiQ AI PONT, Android 14, 1.3.198: the owner pressed it
      // again and again while the TV sat on Google's recovery screen).
      return inputsInHome ? LauncherBind.failed : LauncherBind.needsGoogleTvHard;
    }
    return LauncherBind.failed;
  }

  /// Does Google TV's home play the HDMI inputs here (nobody else answers "view an input")?
  /// TCL G10: nobody answers it at all — launcherx starts TCL's own player its own way; with
  /// launcherx off, HDMI was gone (VIV: «С экрана Google TV источник HDMI включился»).
  Future<bool> _inputsLiveInGoogleTvHome(AdbClient adb) async {
    final out = await adb.shell('cmd package query-activities --brief -a android.intent.action.VIEW '
        '-d content://android.media.tv/passthrough/x 2>&1');
    final handlers = RegExp(r'([A-Za-z][\w.]+)/').allMatches(out).map((m) => m.group(1)!).toSet();
    // 1.3.335: nobody answering means launcherx plays HDMI only where there is HDMI at all. A Google
    // TV box with no inputs (RockTek UHD Google TV STB) was «HDMI is shown by launcherx» on an empty
    // list, and the hard pin was never offered there.
    if (handlers.isEmpty) {
      final hw = (await adb.shell('dumpsys tv_input 2>/dev/null | grep -c -E "TvInputInfo\\{id=[^,]*/HW[0-9]+"')).trim();
      if ((int.tryParse(hw) ?? 0) == 0) return false;
    }
    return handlers.every((p) => _googleTvHomes.contains(p) || p == launcherPkg);
  }

  /// Firmware homes TVCleanzer switched off on this TV (see [_firmwareHome]), one per line.
  static const _firmwareHomesFile = '/data/local/tmp/tvcleanzer_homes';

  /// Firmware homes known to be started by Home directly, without declaring HOME.
  static const _knownFirmwareHomes = {'com.master.t972'};

  /// Homes that are never switched off this way: Google TV (Home falls to a recovery screen),
  /// Yandex and Sber (their apps live there), settings and the system itself.
  static bool _settingsPkg(String p) => '.$p.'.contains('.settings.');

  /// 1.3.370: Fire TV's home holds the stick's whole Settings: switched off, only the side panel is
  /// left (AFTKRT, Джони, 30.12.2026, a video). Home comes to ours through the Home-key service.
  static const _fireHome = 'com.amazon.tv.launcher';

  static bool _neverOff(String p) => _settingsPkg(p) ||
      p == launcherPkg || p == 'android' || p == 'com.android.systemui' ||
      p == 'com.android.tv.settings' || p == 'com.android.settings' ||
      p == _fireHome || p == 'com.jmgo.tv' || p == 'com.sparkle.tv' ||
      _googleTvHomes.contains(p) || p.startsWith('com.yandex.') || p.startsWith('ru.sberdevices.') ||
      _operatorHome(p);

  /// Set-top boxes of TV operators: their home IS the TV service (Dom.ru com.ertelecom.domrutvstb,
  /// Rostelecom, MTS, Beeline); switching it off would take the channels away.
  static bool _operatorHome(String p) =>
      p.startsWith('com.ertelecom.') || p.startsWith('ru.rt.') || p.startsWith('ru.mts.') ||
      p.startsWith('com.mts.') || p.startsWith('ru.beeline.') || p.startsWith('ru.kion.');

  /// What Home really opens when it is not ours: the firmware's own home, when it looks like
  /// one (declares HOME or is known). Null otherwise.
  Future<String?> _firmwareHome(AdbClient adb) async {
    try {
      await adb.shell('input keyevent 3');
      await Future<void>.delayed(const Duration(milliseconds: 2500));
      final front = await _frontPackage(adb);
      if (front == null || _neverOff(front)) return null;
      final homes = _parseComponents(await adb.shell(
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.HOME 2>/dev/null'));
      if (homes.isEmpty) homes.addAll((await _oldCategories(adb))['HOME']!); // Android 5–6
      final ok = homes.contains(front) || _knownFirmwareHomes.contains(front);
      AppLog.error('firmware home', '$front (declares HOME: ${homes.contains(front)}) ${ok ? 'switching off' : 'left'}');
      // 1.3.335: the check itself pressed Home. Where that screen stays, ours is opened again: the
      // pin ended on PatchWall and the owner could not reach our launcher at all (MiTV4-ANSM0,
      // China firmware, Android 6: PatchWall lists no other launcher)
      if (!ok) await adb.shell('am start -n $launcherHome >/dev/null 2>&1');
      return ok ? front : null;
    } catch (e) {
      AppLog.error('firmware home', e);
      return null;
    }
  }

  /// [_stockHomesOf] plus the firmware homes this TV remembers ([_firmwareHomesFile]).
  Future<List<String>> _stockHomes(AdbClient adb, Set<String> all) async {
    final saved = (await adb.shell('cat $_firmwareHomesFile 2>/dev/null'))
        .split(RegExp(r'\s+'))
        .where((p) => _pkgName.hasMatch(p) && all.contains(p) && !_neverOff(p));
    return {..._stockHomesOf(all), ...saved}.toList();
  }

  static final _pkgName = RegExp(r'^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$');

  /// Google TV's home and its setup screen: switched off only when nothing else keeps
  /// Home on our launcher (see [_bind]); always switched back on with our launcher removed.
  static const _googleTvHomes = [
    'com.google.android.apps.tv.launcherx',
    'com.google.android.tungsten.setupwraith',
  ];

  /// Xiaomi's own packages are never switched off to pin our launcher (1.3.66), PatchWall
  /// included: a Xiaomi reset itself to factory two seconds after «Установить лаунчер» (#46);
  /// a Chinese MiTV (MFTR0, OS 2) with com.mitv.tvhome off had no home screen at all, and its
  /// HOME allow-list let our launcher be home only until the next reboot (#2: dark screen the
  /// next day, Home and Back dead); its fallback home lives in com.xiaomi.mitv.settings.
  /// The Home-key service keeps Home on ours there instead.
  static bool _xiaomiOwn(String p) =>
      p.startsWith('com.mitv.') || p.startsWith('com.xiaomi.') || p.startsWith('com.miui.');

  /// Names of what a TV can't live without: settings, setup, network, the system UI.
  static final _vitalName =
      RegExp(r'settings|setup|provision|network|wifi|systemui|framework|fallback|bluetooth', caseSensitive: false);

  /// May the pinning switch [p] off? Never a core part of the firmware: an app running as the
  /// system user (on TCL and others the home can share it with network and settings services:
  /// a TCL Smart TV Pro lost Wi‑Fi at «Установить лаунчер» and needed a factory reset, #3),
  /// a persistent one, or one whose name says it is vital.
  Future<bool> _safeToSwitchOff(AdbClient adb, String p) async {
    if (_neverOff(p) || _xiaomiOwn(p) || _vitalName.hasMatch(p)) {
      AppLog.error('pin', 'kept $p: never switched off');
      return false;
    }
    try {
      final why = unsafeDump(await adb.shell(
          'dumpsys package $p 2>/dev/null | grep -m8 -E "userId=|appId=|sharedUser=|pkgFlags=|flags="'));
      if (why == null) return true;
      AppLog.error('pin', 'kept $p: $why');
    } catch (e) {
      AppLog.error('pin', 'kept $p: $e');
    }
    return false;
  }

  /// A TV whose first setup never «finished» (device_provisioned / user_setup_complete not 1)
  /// keeps its setup app as the home, and the system ignores Home while «provisioning»: an
  /// Allwinner projector («google LT», 1.3.195) had Home on com.softwinner.provision and
  /// «Сделать главным ещё раз» changed nothing. The TV is in use, so its setup is done.
  Future<void> _finishSetup(AdbClient adb) async {
    try {
      final g = (await adb.shell('settings get global device_provisioned')).trim();
      final u = (await adb.shell('settings get secure user_setup_complete')).trim();
      if (g == '1' && u == '1') return;
      AppLog.error('setup', 'not finished (device_provisioned=$g, user_setup_complete=$u): marking it done');
      await adb.shell('settings put global device_provisioned 1');
      await adb.shell('settings put secure user_setup_complete 1');
    } catch (e) {
      AppLog.error('setup', e);
    }
  }

  /// Firmware homes older versions switched off that the pinning would never touch now
  /// ([_safeToSwitchOff]): a Rombica 65MT-UDG54G (Android 13, Amlogic) had Home on its setup
  /// wizard com.droidlogic.setupwizard; 1.3.2x took it off as «the firmware's launcher», and the
  /// TV hung on the boot logo at a later start. Put back at the next connection (scan, «Сделать
  /// главным ещё раз»), before the TV restarts; Home stays ours through the Home-key service.
  Future<void> _healUnsafePins(AdbClient adb) async {
    try {
      // 1.3.370: switched off by us up to 1.3.369 (or taken away with the bloat)
      final fire = await adb.shell('pm list packages -d $_fireHome 2>/dev/null');
      if (fire.split('\n').any((l) => l.trim() == 'package:$_fireHome')) {
        final out = await adb.shell('pm enable $_fireHome 2>&1');
        AppLog.error('heal', 'Fire TV: its home back on, the Settings are in it: ${out.trim()}');
      }
      final saved = (await adb.shell('cat $_firmwareHomesFile 2>/dev/null'))
          .split(RegExp(r'\s+'))
          .where(_pkgName.hasMatch)
          .toList();
      if (saved.isEmpty) return;
      final keep = <String>[];
      for (final p in saved) {
        if (await _safeToSwitchOff(adb, p)) {
          keep.add(p);
          continue;
        }
        AppLog.error('heal', 'switching $p back on');
        await adb.shell('pm install-existing $p >/dev/null 2>&1; pm enable $p 2>&1');
        // a setup wizard that stayed the home: the TV never finished its first setup
        if (RegExp('setup|provision', caseSensitive: false).hasMatch(p)) {
          await adb.shell('settings put global device_provisioned 1; settings put secure user_setup_complete 1');
        }
      }
      if (keep.length == saved.length) return;
      await adb.shell(keep.isEmpty ? 'rm -f $_firmwareHomesFile' : "echo '${keep.join(' ')}' > $_firmwareHomesFile");
    } catch (e) {
      AppLog.error('heal', e);
    }
  }

  /// Google TV whose Home falls to setupwraith's RecoveryActivity: Google TV Home (launcherx)
  /// is off or broken, and that screen spins on black and then restarts the TV (CHiQ AI PONT,
  /// Android 14, 1.3.198: «чёрный экран, крутит заставку и зависает», then a reboot). With our
  /// hard pinning both are off and Home resolves to ours, so this never undoes it.
  Future<void> _healGoogleTvHome(AdbClient adb) async {
    try {
      final res = await _resolvedHome(adb);
      if (!res.startsWith('com.google.android.tungsten.setupwraith/')) return;
      const lx = 'com.google.android.apps.tv.launcherx';
      final st = (await adb.shell('pm list packages -d 2>/dev/null | grep -c "$lx\$"')).trim();
      AppLog.error('google tv home', 'Home falls to $res (launcherx disabled: ${st != '0'}): switching launcherx back on');
      await adb.shell('pm install-existing $lx >/dev/null 2>&1; pm enable $lx 2>&1');
    } catch (e) {
      AppLog.error('google tv home', e);
    }
  }

  /// Why a `dumpsys package` excerpt marks a core package (null: an ordinary app).
  static String? unsafeDump(String d) {
    if (RegExp(r'\b(userId|appId)=(1000|1001|1002|1027)\b').hasMatch(d)) return 'system uid';
    if (RegExp(r'android\.uid\.(system|phone|bluetooth|nfc|shell)').hasMatch(d)) return 'shared system uid';
    if (RegExp(r'\bPERSISTENT\b').hasMatch(d)) return 'persistent';
    return null;
  }

  /// Does the TV take our launcher as a home screen at all? Firmwares with a HOME allow-list
  /// (Chinese Xiaomi, OS 3) never list it: there switching their home off leaves nothing.
  Future<bool> _ourHomeListed(AdbClient adb) async {
    final homes = _parseComponents(await adb.shell(
        'cmd package query-activities --brief -a android.intent.action.MAIN '
        '-c android.intent.category.HOME 2>/dev/null'));
    if (homes.isEmpty) homes.addAll((await _oldCategories(adb))['HOME']!); // Android 5–6
    return homes.contains(launcherPkg);
  }

  /// The TV still has a network (the home just switched off did not take Wi‑Fi with it).
  /// Answering at all means ADB over the network works; a TV on Ethernet or an emulator
  /// may print nothing, which counts as up.
  Future<bool> _networkUp(AdbClient adb) async {
    try {
      final out = await adb.shell('ip route 2>&1 | grep -c .');
      final n = int.tryParse(out.trim());
      if (n == 0) {
        AppLog.error('pin', 'no network routes after switching the home off');
        return false;
      }
      return true;
    } catch (_) {
      return false;
    }
  }

  static const _guardDir = '/data/local/tmp';
  static const _guardLog = '$_guardDir/tvcleanzer_guard.log';

  /// The TV's own safety net for the pinning: a script on the TV switches [pkgs] back on in
  /// [seconds] unless [_keepGuard] marks the check as passed. For when the phone loses the TV
  /// halfway — Wi‑Fi gone together with a home (#3), the TV restarting, the app closed during
  /// the check. Runs past the ADB connection (HUP ignored). Returns its token (null: not armed).
  Future<String?> _armGuard(AdbClient adb, List<String> pkgs, {int seconds = 150}) async {
    if (pkgs.isEmpty || !pkgs.every(_pkgName.hasMatch)) return null;
    final token = '${DateTime.now().millisecondsSinceEpoch}';
    try {
      await adb.shell("printf '%s' '${guardScript(pkgs, seconds, token)}' > $_guardDir/tvcleanzer_guard_$token.sh; "
          "trap '' HUP; "
          '( nohup sh $_guardDir/tvcleanzer_guard_$token.sh 2>/dev/null || sh $_guardDir/tvcleanzer_guard_$token.sh ) '
          '</dev/null >/dev/null 2>&1 &',
          timeout: const Duration(seconds: 10));
      return token;
    } catch (e) {
      // 1.3.201: MECOOL KM6 (Android 10): the shell held the call until the script ended, the
      // call «timed out», the token was dropped — and the guard, running all the same, put the
      // stock home back 2.5 minutes later (nobody marked the check as passed). Running: keep it.
      AppLog.error('guard', e);
      try {
        final f = '$_guardDir/tvcleanzer_guard_$token.sh';
        if ((await adb.shell('[ -f $f ] && echo yes')).contains('yes')) return token;
      } catch (_) {}
      return null;
    }
  }

  /// The script [_armGuard] leaves on the TV (no single quotes: it is passed inside them).
  static String guardScript(List<String> pkgs, int seconds, String token) {
    final ok = '$_guardDir/tvcleanzer_ok_$token';
    final list = pkgs.join(' ');
    return [
      'trap "" HUP',
      'sleep $seconds',
      'if [ ! -f $ok ]; then',
      '  for p in $list; do pm install-existing \$p >/dev/null 2>&1; pm enable \$p >/dev/null 2>&1; done',
      '  echo "\$(date) put back: $list" >> $_guardLog',
      'fi',
      'rm -f $ok $_guardDir/tvcleanzer_guard_$token.sh',
    ].join('\n');
  }

  /// Like [_armGuard], but for the shim path, where PatchWall may have been uninstalled (Android 6)
  /// rather than disabled: if the phone is lost before the check passes, the TV puts the native home
  /// back from /system or the backup APK and hands HOME to it, so a black screen is never left.
  Future<String?> _armShimGuard(AdbClient adb, List<String> pkgs, {int seconds = 180}) async {
    if (pkgs.isEmpty || !pkgs.every(_pkgName.hasMatch)) return null;
    final token = '${DateTime.now().millisecondsSinceEpoch}';
    try {
      await adb.shell("printf '%s' '${shimGuardScript(pkgs, seconds, token)}' > $_guardDir/tvcleanzer_guard_$token.sh; "
          "trap '' HUP; "
          '( nohup sh $_guardDir/tvcleanzer_guard_$token.sh 2>/dev/null || sh $_guardDir/tvcleanzer_guard_$token.sh ) '
          '</dev/null >/dev/null 2>&1 &',
          timeout: const Duration(seconds: 10));
      return token;
    } catch (e) {
      AppLog.error('guard', e);
      try {
        final f = '$_guardDir/tvcleanzer_guard_$token.sh';
        if ((await adb.shell('[ -f $f ] && echo yes')).contains('yes')) return token;
      } catch (_) {}
      return null;
    }
  }

  /// The script [_armShimGuard] leaves on the TV (no single quotes: it is passed inside them).
  static String shimGuardScript(List<String> pkgs, int seconds, String token) {
    final ok = '$_guardDir/tvcleanzer_ok_$token';
    final list = pkgs.join(' ');
    return [
      'trap "" HUP',
      'sleep $seconds',
      'if [ ! -f $ok ]; then',
      '  for p in $list; do pm install-existing \$p >/dev/null 2>&1; pm enable \$p >/dev/null 2>&1; done',
      '  if ! pm path com.mitv.tvhome >/dev/null 2>&1; then [ -f $_tvhomeBackup ] && pm install -r $_tvhomeBackup >/dev/null 2>&1; fi',
      '  pm path com.mitv.tvhome >/dev/null 2>&1 && cmd package set-home-activity --user 0 com.mitv.tvhome/.MainActivityUserMode >/dev/null 2>&1',
      '  echo "\$(date) shim guard put back: $list" >> $_guardLog',
      'fi',
      'rm -f $ok $_guardDir/tvcleanzer_guard_$token.sh',
    ].join('\n');
  }

  /// The check passed (or the phone put everything back itself): the guard does nothing.
  Future<void> _keepGuard(AdbClient adb, String? token) async {
    if (token == null) return;
    try {
      await adb.shell('touch $_guardDir/tvcleanzer_ok_$token');
    } catch (_) {}
  }

  /// What a guard had to put back since the last connection, into the «?» report.
  Future<void> _keepGuardLog(AdbClient adb) async {
    try {
      final log = (await adb.shell('cat $_guardLog 2>/dev/null')).trim();
      if (log.isNotEmpty) {
        AppLog.error('guard', log);
        await adb.shell('rm -f $_guardLog');
      }
    } catch (_) {}
  }

  /// Puts back stock home screens taken off by [_bind] (when our launcher is removed).
  Future<void> _restoreStockHomes(AdbClient adb) async {
    final all = _parsePackageList(await adb.shell('pm list packages -u 2>/dev/null')).toSet();
    final now = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
    for (final p in await _stockHomes(adb, all)) {
      if (!all.contains(p) || now.contains(p)) continue;
      AppLog.error('restore home', p);
      await adb.shell('pm install-existing $p');
      await adb.shell('pm enable $p');
    }
  }

  /// The stock homes TVCleanzer may have switched off on this TV, and so may switch back on.
  /// Google TV: only launcherx and its setup screen. Its old Android TV home (tvlauncher,
  /// leanback) comes switched off from the factory there and must stay off: turning it on
  /// with «Вернуть стандартный лаунчер» left a Google TV box restarting in a loop.
  static List<String> _stockHomesOf(Set<String> installed) =>
      installed.contains('com.google.android.apps.tv.launcherx') ? _googleTvHomes : _removableHomes;

  /// Sends settings to the installed launcher (it redraws immediately).
  Future<void> applyLauncherSkin(TvDevice device, String skin) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell(_applyCommand(skin));
    } finally {
      adb.close();
    }
  }

  /// Removes TVCleanzer Launcher; the TV falls back to its own home screen.
  Future<void> uninstallLauncher(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _restoreStockHomes(adb);
      // «Жёсткое закрепление»: switch the Chinese Xiaomi home and setup wizard back on first, so
      // the TV has a home screen to fall back to once ours is gone (and give their rights back).
      await _restoreXiaomiHard(adb);
      // Never leave the TV without a home screen: our launcher goes only when another one is
      // there to take Home (a Xiaomi Box 4K 2nd Gen ended up restarting in a loop with its
      // Google TV Home switched off and our launcher removed).
      final homes = _parseComponents(await adb.shell(
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.HOME 2>/dev/null'));
      if (homes.isEmpty) homes.addAll((await _oldCategories(adb))['HOME']!); // Android 5–6
      final enabled = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
      final saved = (await adb.shell('cat $_firmwareHomesFile 2>/dev/null')).split(RegExp(r'\s+'));
      final others = {...homes, ...saved.where(_knownFirmwareHomes.contains)}
          .where((p) => p != launcherPkg && enabled.contains(p)
              && !_settingsPkg(p)).toList(); // Fire OS: com.amazon.tv.settings.v2 answers HOME too
      if (others.isEmpty) {
        AppLog.error('uninstall launcher', 'no other home: ${homes.join(', ')}');
        throw AdbException(tr('Не удалось включить родной главный экран телевизора, поэтому наш лаунчер оставлен (иначе остался бы чёрный экран). Пришлите отчёт через «?».'));
      }
      await _setHomeKeyService(adb, enabled: false);
      await adb.shell('rm -f $_firmwareHomesFile');
      await _miStandby(adb, false);
      await adb.shell('pm uninstall $launcherPkg');
      await adb.shell('input keyevent 3');
    } finally {
      adb.close();
    }
  }

  /// Apps, favourites, hidden and kids lists from the installed launcher.
  static const backupLauncher = 336;

  /// Every setting of the launcher as one text (launcher 3.36+, see Backup.java).
  Future<String> launcherBackup(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/backup');
      final m = RegExp(r'data=([A-Za-z0-9_-]{20,}), tag=').firstMatch(out);
      if (m == null) throw AdbException(tr('Лаунчер не ответил. Обновите его на ТВ кнопкой «Обновить лаунчер».'));
      return m.group(1)!;
    } finally {
      adb.close();
    }
  }

  /// Puts a copy back; true only when the TV says it has it. [other]: made on another TV.
  Future<bool> launcherRestore(TvDevice device, String data, {bool other = false}) async {
    if (!RegExp(r'^[A-Za-z0-9_-]{20,90000}$').hasMatch(data)) return false;
    final tag = '${DateTime.now().millisecondsSinceEpoch}';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('content insert --uri content://com.tvcleanzer.launcher.state/restore '
          '--bind data:s:$data --bind tag:s:$tag${other ? ' --bind other:i:1' : ''}');
      for (var i = 0; i < 5; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 600));
        final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/backup --projection tag');
        if (out.contains('tag=$tag')) return true;
      }
      return false;
    } finally {
      adb.close();
    }
  }

  Future<LauncherState> launcherState(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/apps');
      final set = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/settings');
      // 0.31+: HDMI and other inputs (older launchers answer with apps rows: no id= there)
      final inp = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/inputs 2>/dev/null');
      final inputs = [
        for (final m in RegExp(r'id=([^,]+), label=(.*)$', multiLine: true).allMatches(inp))
          LauncherInput(m.group(1)!.trim(), m.group(2)!.trim()),
      ];
      final re = RegExp(r'pkg=([^,]+), fav=(-?\d+), hidden=(\d+), kids=(\d+), label=(.*)$');
      final apps = <LauncherApp>[];
      for (final line in out.split('\n')) {
        final m = re.firstMatch(line.trim());
        if (m == null) continue;
        apps.add(LauncherApp(
          pkg: m.group(1)!,
          label: m.group(5)!.trim(),
          fav: int.parse(m.group(2)!),
          hidden: m.group(3) == '1',
          kids: m.group(4) == '1',
        ));
      }
      if (apps.isEmpty) {
        throw AdbException(tr('Лаунчер не ответил. Обновите его на ТВ кнопкой «Обновить лаунчер».'));
      }
      final kv = <String, String>{};
      for (final m in RegExp(r'key=(\w+), value=(.*)$', multiLine: true).allMatches(set)) {
        kv[m.group(1)!] = m.group(2)!.trim();
      }
      return LauncherState(
        apps: apps,
        kids: kv['kids'] == '1',
        hasPin: kv['pin'] == '1',
        hasWallpaper: kv['wallpaper'] == '1',
        version: int.tryParse(kv['version'] ?? '') ?? 0,
        settings: kv,
        inputs: inputs,
      );
    } finally {
      adb.close();
    }
  }

  /// Sends any subset of launcher settings in one broadcast.
  Future<void> applyLauncher(TvDevice device, {
    List<String>? favorites,
    Set<String>? hidden,
    Set<String>? kidsApps,
    bool? kids,
    String? pin,
    Map<String, int>? appLimits,
  }) async {
    String list(Iterable<String> v) {
      final ok = v.where((p) => RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(p)).toList();
      return ok.isEmpty ? '""' : ok.join(',');
    }
    final b = StringBuffer('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY');
    if (favorites != null) b.write(' --esa favorites ${list(favorites)}');
    if (hidden != null) b.write(' --esa hidden ${list(hidden)}');
    if (kidsApps != null) b.write(' --esa kidsApps ${list(kidsApps)}');
    if (pin != null && RegExp(r'^\d{4,8}$').hasMatch(pin)) b.write(' --es pin $pin');
    if (kids != null) b.write(' --ez kids $kids');
    // launcher 2.88: minutes a day for single apps, «pkg=30,pkg=60»
    if (appLimits != null) {
      final v = appLimits.entries
          .where((e) => e.value > 0 && RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(e.key))
          .map((e) => '${e.key}=${e.value}')
          .join(',');
      b.write(" --es appLimits '${v.isEmpty ? '' : v}'");
    }
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell(b.toString());
    } finally {
      adb.close();
    }
  }

  static const _launcherFiles = '/sdcard/Android/data/$launcherPkg/files';

  /// Puts [tmp] into the launcher's folder as [name]. 1.3.216: a second way without `cp` and
  /// `mkdir -p`, and the TV's answer in the report — a Philips QM152E (Android 5.1.1) took the
  /// photo and then «не дал сохранить», with nothing to tell which step it refused.
  static Future<bool> _storeFile(AdbClient adb, String tmp, String dir, String name) async {
    final a = await adb.shell('mkdir -p $dir 2>&1; cp $tmp $dir/$name 2>&1 '
        '&& chmod 666 $dir/$name 2>&1 && echo TVC_OK');
    if (a.contains('TVC_OK')) return true;
    final parent = dir.substring(0, dir.lastIndexOf('/'));
    final b = await adb.shell('mkdir $parent 2>/dev/null; mkdir $dir 2>/dev/null; '
        'cat $tmp > $dir/$name 2>&1 && chmod 666 $dir/$name 2>&1; ls -l $dir/$name 2>&1 && echo TVC_OK');
    if (b.contains('TVC_OK')) return true;
    AppLog.error('store $name', 'cp: ${a.trim()} | cat: ${b.trim()}');
    return false;
  }

  /// Uploads a photo as the launcher background.
  ///
  /// 1. The bytes go to /data/local/tmp with exec-in (closing the stream gives
  ///    `cat` its end-of-file) and the size is checked.
  /// 2. Launcher 0.4+ on Android 10+ takes it through its content provider
  ///    (`content write`) into its private files: no scoped-storage surprises.
  ///    Otherwise it is copied into the launcher's external files dir.
  Future<void> setWallpaper(TvDevice device, Uint8List jpeg) async {
    const tmp = '/data/local/tmp/tvcleanzer_wall.jpg';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _requireLauncher(adb);
      var sent = false;
      for (var attempt = 0; attempt < 2 && !sent; attempt++) {
        await adb.execIn('cat > $tmp', jpeg);
        final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first);
        sent = size == jpeg.length;
      }
      if (!sent) {
        await adb.shell('rm -f $tmp');
        throw AdbException(tr('Фото не дошло до телевизора целиком. Попробуйте ещё раз.'));
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var stored = false;
      if (sdk >= 29) {
        final out = await adb.shell(
            'content write --uri content://$launcherPkg.state/wallpaper < $tmp && echo TVC_OK');
        stored = out.contains('TVC_OK');
      }
      if (!stored) {
        stored = await _storeFile(adb, tmp, _launcherFiles, 'wallpaper.jpg');
      }
      await adb.shell('rm -f $tmp');
      if (!stored) {
        throw AdbException(tr('Телевизор не дал сохранить фото. Обновите лаунчер на ТВ и попробуйте снова.'));
      }
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver '
          '-a com.tvcleanzer.launcher.APPLY --es wallpaper set');
      // 1.3.101: owners on TCL / Chinese Xiaomi «set» a photo and saw none — the launcher says
      // whether it has it (and the report keeps the line)
      final st = await _launcherSettings(adb);
      AppLog.error('wallpaper', 'sent ${jpeg.length ~/ 1024} KB, SDK $sdk, launcher has it: ${st['wallpaper'] ?? '?'}');
      if (st['wallpaper'] == '0') throw AdbException(tr('Файл дошёл, но лаунчер его не видит. Обновите лаунчер на ТВ и попробуйте снова.'));
    } finally {
      adb.close();
    }
  }

  /// 1.3.348 (launcher 3.12) «Своя картинка»: the owner's own picture on a tile, an app's or a
  /// shortcut's (andrey7774, 4PDA). Sent like the wallpaper: content write on Android 10+, the
  /// launcher's external folder otherwise; then the launcher takes it in and draws every tile anew.
  Future<void> setTileArt(TvDevice device, String key, Uint8List jpeg) async {
    if (!RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(key)) throw AdbException(tr('Не получилось: телевизор не отвечает.'));
    const tmp = '/data/local/tmp/tvcleanzer_tile.jpg';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _requireLauncher(adb);
      var sent = false;
      for (var attempt = 0; attempt < 2 && !sent; attempt++) {
        await adb.execIn('cat > $tmp', jpeg);
        final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first);
        sent = size == jpeg.length;
      }
      if (!sent) {
        await adb.shell('rm -f $tmp');
        throw AdbException(tr('Фото не дошло до телевизора целиком. Попробуйте ещё раз.'));
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var stored = false;
      if (sdk >= 29) {
        final out = await adb.shell('content write --uri content://$launcherPkg.state/tileart/$key < $tmp && echo TVC_OK');
        stored = out.contains('TVC_OK');
      }
      if (!stored) {
        final name = '${key.replaceAll(RegExp(r'[^A-Za-z0-9._-]'), '_')}.img';
        stored = await _storeFile(adb, tmp, '$_launcherFiles/tileart', name);
      }
      await adb.shell('rm -f $tmp');
      if (!stored) throw AdbException(tr('Телевизор не дал сохранить фото. Обновите лаунчер на ТВ и попробуйте снова.'));
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --es tileArt $key');
      AppLog.error('tile art', 'sent ${jpeg.length ~/ 1024} KB for $key, SDK $sdk');
    } finally {
      adb.close();
    }
  }

  Future<void> clearTileArt(TvDevice device, String key) async {
    if (!RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(key)) return;
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --es tileArtClear $key');
    } finally {
      adb.close();
    }
  }

  /// Launcher 3.12 «Выключить изображение»: a black screen over everything, the sound on.
  /// Answers what is on now: true — the picture is off, false — it is on, null — an older launcher (as asked).
  Future<bool?> setBlackout(TvDevice device, bool off) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final v = (await adb.shell("dumpsys package $launcherPkg 2>/dev/null | grep -m1 versionCode")).trim();
      final code = int.tryParse(RegExp(r'versionCode=(\d+)').firstMatch(v)?.group(1) ?? '') ?? 0;
      if (code > 0 && code < 312) throw AdbException(tr('Эта настройка появилась в новой версии лаунчера: обновите его на вкладке «Лаунчер».'));
      // 1.3.373 (launcher 3.34): the TV turns it over by what it really shows and says the result
      if (code >= 334) {
        final r = await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --es screen toggle');
        if (r.contains('screen:none')) {
          throw AdbException(tr('На телевизоре не работает служба лаунчера. Откройте «?» → «Диагностика» и нажмите «Исправить всё».'));
        }
        if (r.contains('screen:off')) return true;
        if (r.contains('screen:on')) return false;
        return null;
      }
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --es screen ${off ? 'off' : 'on'}');
      return null;
    } finally {
      adb.close();
    }
  }

  /// Launcher 3.25: a tile for the input [id] («ТВ», HDMI 1) among the apps.
  Future<void> addInputTile(TvDevice device, String id) async {
    if (!RegExp(r'^[A-Za-z0-9_.:/$-]+$').hasMatch(id)) return;
    await _apply(device, "--es inputFav '$id'");
  }

  /// Launcher 3.12: removes another app's shortcut (key «tvc.sc.<id>») from the TV's home.
  Future<void> removeShortcut(TvDevice device, String key) async {
    if (!RegExp(r'^tvc\.sc\.\d+$').hasMatch(key)) return;
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --es shortcutRemove $key');
    } finally {
      adb.close();
    }
  }

  /// Tiles that have the owner's own picture (launcher 3.12+; older ones answer without key=).
  Future<Set<String>> tileArtKeys(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('content query --uri content://$launcherPkg.state/tileart 2>/dev/null');
      return {for (final m in RegExp(r'^Row: \d+ key=([A-Za-z0-9_.]+)\s*$', multiLine: true).allMatches(out)) m.group(1)!};
    } catch (_) {
      return {};
    } finally {
      adb.close();
    }
  }

  /// Photos and videos are shown by our launcher: without it they would land nowhere.
  Future<void> _requireLauncher(AdbClient adb) async {
    final out = await adb.shell('pm path $launcherPkg 2>/dev/null');
    if (!out.contains('package:')) {
      AppLog.error('wallpaper', 'no launcher on the TV');
      throw AdbException(tr('Обои показывает лаунчер TVCleanzer, а на телевизоре его нет. Установите его на вкладке «Лаунчер».'));
    }
  }

  /// What the launcher itself reports (its StateProvider «settings»): key → value.
  Future<Map<String, String>> _launcherSettings(AdbClient adb) async {
    final m = <String, String>{};
    try {
      final out = await adb.shell('content query --uri content://$launcherPkg.state/settings 2>/dev/null');
      for (final r in RegExp(r'key=(\w+), value=([^\n]*)').allMatches(out)) {
        m[r.group(1)!] = r.group(2)!.trim();
      }
    } catch (_) {}
    return m;
  }

  // ── «Живые обои» (launcher 0.61+) ────────────────────────────────────────

  static const liveWallLauncher = 61;
  static const liveWallMaxMb = 150;

  /// A short video looping without sound behind the TV's home screen: streamed into the
  /// launcher (content write …/wallvideo; Android 10+, the launcher's external dir before).
  /// 1.3.330: [more] adds one more video for the turns (…/wallvideomore, launcher 2.98) instead of
  /// replacing the first one.
  Future<void> setLiveWall(TvDevice device, Stream<List<int>> data, int length,
      {void Function(int sent)? onProgress, bool more = false}) async {
    const tmp = '/data/local/tmp/tvcleanzer_wallvideo';
    final seg = more ? 'wallvideomore' : 'wallvideo';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _requireLauncher(adb);
      final freeKb = await _dataFreeKb(adb);
      final needKb = length * 2 ~/ 1024 + 200 * 1024;
      if (freeKb > 0 && freeKb < needKb) {
        throw AdbException(tr('На телевизоре мало места: нужно {0} МБ, свободно {1} МБ.',
            ['${needKb ~/ 1024}', '${freeKb ~/ 1024}']));
      }
      await adb.execInStream('cat > $tmp', data, onProgress: onProgress,
          timeout: Duration(seconds: max(120, length ~/ (1024 * 1024))));
      // 1.3.119: the TV may still be writing the end of the file when the upload closes (a Haier
      // FF Pro, Android 14: «файл не дошёл» again and again) — wait while it grows
      var size = -1;
      for (var i = 0; i < 20; i++) {
        final was = size;
        size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first) ?? -1;
        if (size == length || (i > 2 && size == was)) break;
        await Future<void>.delayed(const Duration(seconds: 1));
      }
      if (size != length) {
        AppLog.error('live wallpaper', 'upload: $size of $length bytes on the TV');
        await adb.shell('rm -f $tmp');
        throw AdbException(tr('Файл не дошёл до телевизора. Попробуйте ещё раз.'));
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var ok = false;
      if (sdk >= 29) {
        ok = (await adb.shell('content write --uri content://$launcherPkg.state/$seg < $tmp && echo TVC_OK',
                timeout: Duration(seconds: max(60, length ~/ (10 * 1024 * 1024)))))
            .contains('TVC_OK');
      }
      if (!ok && sdk < 29) {
        // 1.3.103: older launchers' content provider may take it on Android 7–9 too.
        // 1.3.169: Android 7's «content» has no «write»: it prints an error and still exits 0
        // (a Hyundai, SDK 25: «Файл дошёл, но лаунчер его не видит») — only a clean answer counts
        final out = await adb.shell('content write --uri content://$launcherPkg.state/$seg < $tmp 2>&1 && echo TVC_OK',
            timeout: Duration(seconds: max(120, length ~/ (2 * 1024 * 1024))));
        ok = out.contains('TVC_OK') && !RegExp(r'error|unsupported|usage|exception', caseSensitive: false).hasMatch(out);
      }
      if (!ok) {
        // the old video goes first (a Hyundai on Android 7 refused to overwrite it); slow flash
        // gets ~2 MB/s worth of time
        final destDir = more ? '$_launcherFiles/walls' : _launcherFiles;
        final dest = more ? '$destDir/w${DateTime.now().millisecondsSinceEpoch}.mp4' : '$_launcherFiles/wallvideo.mp4';
        final out = await adb.shell('mkdir -p $destDir; rm -f $dest; '
            'cp $tmp $dest 2>&1 && chmod 666 $dest && echo TVC_OK; '
            'df $_launcherFiles 2>&1 | tail -1',
            timeout: Duration(seconds: max(120, length ~/ (2 * 1024 * 1024))));
        ok = out.contains('TVC_OK');
        if (!ok) AppLog.error('live wallpaper copy', 'SDK $sdk, ${length ~/ (1024 * 1024)} MB: ${out.trim()}');
      }
      await adb.shell('rm -f $tmp');
      if (!ok) {
        throw AdbException(tr('Телевизор не дал сохранить видео. Обновите лаунчер на ТВ и попробуйте снова.'));
      }
      final before = await _liveLine(adb);
      await _broadcast(adb, more ? '--es liveWall more --ez liveWallOn true' : '--es liveWall set --ez liveWallOn true');
      final st = await _launcherSettings(adb);
      AppLog.error('live wallpaper', 'sent ${length ~/ (1024 * 1024)} MB, SDK $sdk, launcher has it: ${st['liveWall'] ?? '?'}, on ${st['liveWallOn'] ?? '?'}');
      if (st['liveWall'] == '0') throw AdbException(tr('Файл дошёл, но лаунчер его не видит. Обновите лаунчер на ТВ и попробуйте снова.'));
      // 1.3.102: a clip the TV's decoder can't play (a TCL owner: «большие по размеру не ставятся»,
      // a small one did). Launcher 0.86 says so in its log and shows the photo instead; when the
      // home screen is in front we wait for its word.
      if (!more && await _frontPackage(adb) == launcherPkg) {
        for (var i = 0; i < 18; i++) {
          await Future<void>.delayed(const Duration(seconds: 1));
          final now = await _liveLine(adb);
          if (now.isEmpty || now == before) continue;
          // launcher 0.87: «playing W×H» first, then «can't play here (no picture …)» if the
          // decoder gives nothing (a 4K clip on a TCL said «playing 3840x2160» and showed none)
          if (now.contains('playing') && i < 17) continue;
          AppLog.error('live wallpaper', now.replaceFirst(RegExp(r'^.*TVCleanzerHome: '), ''));
          if (now.contains("can't play")) throw AdbException(tr('Телевизор не смог показать это видео — скорее всего, оно в 4K или слишком тяжёлое. Выберите видео в 1080p или короче. Пока на главном экране будет фото.'));
          break;
        }
      }
    } finally {
      adb.close();
    }
  }

  /// The launcher's last word about the video (launcher 0.86+: «playing W×H» / «can't play here»).
  Future<String> _liveLine(AdbClient adb) async =>
      (await adb.shell('logcat -d -s TVCleanzerHome:I 2>/dev/null | grep "live wallpaper" | tail -1')).trim();

  Future<void> removeLiveWall(TvDevice device) => _apply(device, '--es liveWall none');

  Future<void> setLiveWallOn(TvDevice device, bool on) => _apply(device, '--ez liveWallOn $on');

  /// The clip's own sound on the home screen (launcher 1.05+).
  Future<void> setLiveSound(TvDevice device, bool on) => _apply(device, '--ez liveSound $on');
  /// 2.53: how loud the live wallpaper plays (the TV's «Звук живых обоев», 0–100 %).
  Future<void> setLiveVol(TvDevice device, int v) => _apply(device, '--ei liveVol $v');

  /// 1.3.330: several live wallpapers taking turns (launcher 2.98+). «Добавить ещё» is
  /// [setLiveWall] with more: true; the turns stay off until the owner switches them on.
  static const liveRotateLauncher = 298;
  /// 1.3.354: 30 from launcher 3.18; an older one keeps the newest 10.
  static int liveWallsMax(int launcher) => launcher >= 318 ? 30 : (launcher >= liveRotateLauncher ? 10 : 1);
  Future<void> setLiveRotate(TvDevice device, bool on) => _apply(device, '--ez liveRotate $on');
  Future<void> setLiveRotateMin(TvDevice device, int min) => _apply(device, '--ei liveRotateMin $min');
  /// 1.3.350 (launcher 3.14): play each clip to its end, or change exactly on time.
  Future<void> setLiveFinish(TvDevice device, bool on) => _apply(device, '--ez liveFinish $on');
  /// One launcher switch and nothing else (the helper): [applyLauncherLook] also sets the player
  /// listener from the phone's look, which may belong to another TV.
  /// 1.3.351: any one launcher setting, [now] — the TV's own settings read just before.
  Future<void> setLauncherOption(TvDevice device, Map<String, String> now, String type, String key, int value) async {
    final v = type == 'ez' ? '${value != 0}' : '$value';
    // these two see the players through the notification listener: allowed or taken back with them
    if (key == 'nowPlaying' || key == 'watchRow') {
      return applyLauncherLook(device, LauncherLook.fromMap({...now, key: '$value'}), only: '--$type $key $v');
    }
    return _apply(device, '--$type $key $v');
  }

  Future<void> setLauncherFlag(TvDevice device, String key, bool on) => _apply(device, '--ez $key $on');
  Future<void> removeExtraLiveWalls(TvDevice device) => _apply(device, '--es liveWall extrasnone');
  static const liveSoundLauncher = 105;

  Future<void> removeWallpaper(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver '
          '-a com.tvcleanzer.launcher.APPLY --es wallpaper none');
    } finally {
      adb.close();
    }
  }

  // ── Photo frame (launcher 0.15+) ─────────────────────────────────────────

  static const photoDream = '$launcherPkg/.PhotoDream';

  Future<void> _broadcast(AdbClient adb, String extras) =>
      adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY $extras');

  /// Sends photos (already scaled on the phone) one by one: /data/local/tmp, then into the
  /// launcher (content write on Android 10+, its external files dir before that).
  Future<void> addPhotos(TvDevice device, List<Uint8List> jpegs,
      {void Function(int done, int total)? onProgress}) async {
    const tmp = '/data/local/tmp/tvcleanzer_photo.jpg';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var stored = 0;
      for (var i = 0; i < jpegs.length; i++) {
        onProgress?.call(i, jpegs.length);
        final jpeg = jpegs[i];
        var sent = false;
        for (var attempt = 0; attempt < 2 && !sent; attempt++) {
          await adb.execIn('cat > $tmp', jpeg);
          final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first);
          sent = size == jpeg.length;
        }
        if (!sent) continue;
        var ok = false;
        if (sdk >= 29) {
          ok = (await adb.shell('content write --uri content://$launcherPkg.state/photo < $tmp && echo TVC_OK'))
              .contains('TVC_OK');
        }
        if (!ok) {
          final name = 'p${DateTime.now().millisecondsSinceEpoch}_$i.jpg';
          ok = await _storeFile(adb, tmp, '$_launcherFiles/photos', name);
        }
        if (ok) stored++;
      }
      await adb.shell('rm -f $tmp');
      await _broadcast(adb, '--es photos added');
      onProgress?.call(jpegs.length, jpegs.length);
      if (stored == 0) {
        throw AdbException(tr('Телевизор не дал сохранить фото. Обновите лаунчер на ТВ и попробуйте снова.'));
      }
    } finally {
      adb.close();
    }
  }

  Future<void> clearPhotos(TvDevice device) => _apply(device, '--es photos clear');

  /// 1.3.259 / launcher 2.29: the photo frame's photos one by one — see them, delete the chosen
  /// ones (testers: «не удалять всё, чтобы убрать одно фото»).
  static const photoEditLauncher = 229;
  static final _photoName = RegExp(r'^[\w.\-]+$');

  /// File names of the photos on the TV, oldest first (as the frame shows them).
  Future<List<String>> photoNames(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('content query --uri content://$launcherPkg.state/photos 2>/dev/null');
      return [
        for (final m in RegExp(r'name=([^,\s]+)').allMatches(out))
          if (_photoName.hasMatch(m.group(1)!)) m.group(1)!,
      ];
    } finally {
      adb.close();
    }
  }

  /// Small copies (≈320 px JPEG) of [names], one connection for all; [onThumb] gets null for a
  /// photo the TV could not give.
  Future<void> photoThumbs(TvDevice device, List<String> names,
      void Function(String name, Uint8List? jpeg) onThumb, {bool Function()? cancelled}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      for (final n in names) {
        if (cancelled?.call() ?? false) return;
        Uint8List? jpeg;
        try {
          final b = await adb.execOut('content read --uri content://$launcherPkg.state/thumb/$n',
              timeout: const Duration(seconds: 20));
          if (b.length > 3 && b[0] == 0xFF && b[1] == 0xD8) jpeg = b;
        } catch (e) {
          AppLog.error('photo thumb', e);
        }
        onThumb(n, jpeg);
      }
    } finally {
      adb.close();
    }
  }

  /// Deletes the photos named; the frame and the home background go on with the rest.
  Future<void> deletePhotos(TvDevice device, List<String> names) {
    final ok = names.where(_photoName.hasMatch).toList();
    if (ok.isEmpty) return Future.value();
    return _apply(device, '--es photoDel ${ok.join(',')}');
  }

  // ── Music in the photo frame (launcher 0.61+) ────────────────────────────

  static const musicExts = ['mp3', 'm4a', 'aac', 'ogg', 'oga', 'opus', 'flac', 'wav'];
  static const musicLauncher = 61;

  /// Extension the launcher keeps the track under ('mp3' when unknown).
  static String musicExt(String name) {
    final e = name.contains('.') ? name.split('.').last.toLowerCase() : '';
    return musicExts.contains(e) ? e : 'mp3';
  }

  /// Sends tracks one by one, read from disk piece by piece: /data/local/tmp, then into the
  /// launcher (content write …/music/<ext> on Android 10+, its external files dir before that).
  /// Returns how many the TV kept.
  Future<int> addMusic(TvDevice device, List<({String name, int length, Stream<List<int>> Function() open})> tracks,
      {void Function(int done, int total)? onProgress}) async {
    const tmp = '/data/local/tmp/tvcleanzer_music';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final total = tracks.fold<int>(0, (a, t) => a + t.length);
      final freeKb = await _dataFreeKb(adb);
      final needKb = total ~/ 1024 * 2 + 200 * 1024; // the copy in tmp + the launcher's own + room
      if (freeKb > 0 && freeKb < needKb) {
        throw AdbException(tr('На телевизоре мало места: нужно {0} МБ, свободно {1} МБ.',
            ['${needKb ~/ 1024}', '${freeKb ~/ 1024}']));
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var stored = 0;
      for (var i = 0; i < tracks.length; i++) {
        onProgress?.call(i, tracks.length);
        final t = tracks[i];
        final ext = musicExt(t.name);
        await adb.execInStream('cat > $tmp', t.open(),
            timeout: Duration(seconds: max(120, t.length ~/ (1024 * 1024))));
        final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first);
        if (size != t.length) continue;
        var ok = false;
        if (sdk >= 29) {
          ok = (await adb.shell('content write --uri content://$launcherPkg.state/music/$ext < $tmp && echo TVC_OK'))
              .contains('TVC_OK');
        }
        if (!ok) {
          final name = 'm${DateTime.now().millisecondsSinceEpoch}_$i.$ext';
          ok = (await adb.shell('mkdir -p $_launcherFiles/music && cp $tmp $_launcherFiles/music/$name '
                  '&& chmod 666 $_launcherFiles/music/$name && echo TVC_OK'))
              .contains('TVC_OK');
        }
        if (ok) stored++;
      }
      await adb.shell('rm -f $tmp');
      await _broadcast(adb, '--es music added');
      onProgress?.call(tracks.length, tracks.length);
      if (stored == 0) {
        throw AdbException(tr('Телевизор не дал сохранить музыку. Обновите лаунчер на ТВ и попробуйте снова.'));
      }
      return stored;
    } finally {
      adb.close();
    }
  }

  Future<void> clearMusic(TvDevice device) => _apply(device, '--es music clear');

  /// launcher 2.08: the owner's own azan recording for «Время намаза» (one file; the old one goes).
  Future<void> addAzan(TvDevice device, ({String name, int length, Stream<List<int>> Function() open}) track) async {
    const tmp = '/data/local/tmp/tvcleanzer_azan';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final ext = musicExt(track.name);
      await adb.execInStream('cat > $tmp', track.open(),
          timeout: Duration(seconds: max(120, track.length ~/ (1024 * 1024))));
      final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first);
      if (size != track.length) {
        await adb.shell('rm -f $tmp');
        throw AdbException(tr('Не получилось отправить файл на телевизор. Попробуйте ещё раз.'));
      }
      final sdk = int.tryParse((await adb.shell('getprop ro.build.version.sdk')).trim()) ?? 0;
      var ok = false;
      if (sdk >= 29) {
        ok = (await adb.shell('content write --uri content://$launcherPkg.state/azan/$ext < $tmp && echo TVC_OK'))
            .contains('TVC_OK');
      }
      if (!ok) {
        ok = (await adb.shell('rm -f $_launcherFiles/azan/* ; mkdir -p $_launcherFiles/azan && cp $tmp $_launcherFiles/azan/azan.$ext '
                '&& chmod 666 $_launcherFiles/azan/azan.$ext && echo TVC_OK'))
            .contains('TVC_OK');
      }
      await adb.shell('rm -f $tmp');
      if (!ok) throw AdbException(tr('Телевизор не дал сохранить запись. Обновите лаунчер на ТВ и попробуйте снова.'));
      await _broadcast(adb, '--ei prayerSound 2');
    } finally {
      adb.close();
    }
  }

  Future<void> clearAzan(TvDevice device) => _apply(device, '--es azan clear');

  /// Shows the prayer plate and plays the chosen sound on the TV right now.
  Future<void> prayerTest(TvDevice device) => _apply(device, '--es prayer test');

  Future<void> setFrameMusic(TvDevice device, bool on) => _apply(device, '--ez frameMusic $on');

  /// 2.23: the screensaver (photo frame) plays the live wallpaper.
  static const frameLiveLauncher = 223;
  Future<void> setFrameLive(TvDevice device, bool on) => _apply(device, '--ez frameLive $on');

  Future<void> setPhotoOptions(TvDevice device, {int? seconds, bool? homePhotos}) => _apply(device,
      [if (seconds != null) '--ei photoSec $seconds', if (homePhotos != null) '--ez homePhotos $homePhotos'].join(' '));

  Future<void> _apply(TvDevice device, String extras) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await _broadcast(adb, extras);
    } finally {
      adb.close();
    }
  }

  /// The TV's screensaver component ('' = firmware default).
  Future<String> currentDream(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final d = (await adb.shell('settings get secure screensaver_components')).trim();
      return d == 'null' ? '' : d;
    } finally {
      adb.close();
    }
  }

  /// Makes the photo frame the TV's screensaver; the previous one is kept by the launcher.
  Future<void> enablePhotoFrame(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      var cur = (await adb.shell('settings get secure screensaver_components')).trim();
      if (cur == 'null') cur = '';
      if (!cur.contains('PhotoDream')) {
        final prev = RegExp(r'^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$').hasMatch(cur) ? cur : '';
        await _broadcast(adb, "--es prevDream '$prev'");
      }
      await adb.shell('settings put secure screensaver_components $photoDream');
      await adb.shell('settings put secure screensaver_enabled 1');
      // 1.3.142: the screensaver comes at the idle time only with this on; a Xiaomi MiTV-AFKR0
      // (Android 14) never started the frame by itself
      await adb.shell('settings put secure screensaver_activate_on_sleep 1');
      await _logDream(adb);
    } finally {
      adb.close();
    }
  }

  /// The screen timeout before [clean] made it longer (put back by [rollback]).
  static const _screenOffFile = '/data/local/tmp/tvcleanzer_screen_off';

  /// Screen timeout after the screensaver was cleaned away: at least [longScreenOffMin].
  Future<void> _longerScreenTimeout(AdbClient adb) async {
    try {
      final ms = int.tryParse((await adb.shell('settings get system screen_off_timeout')).trim()) ?? 0;
      if (ms <= 0 || ms >= longScreenOffMin * 60000) return;
      await adb.shell('[ -f $_screenOffFile ] || echo $ms > $_screenOffFile; '
          'settings put system screen_off_timeout ${longScreenOffMin * 60000}');
      AppLog.error('screen timeout', 'screensaver removed: ${ms ~/ 60000} min → $longScreenOffMin min');
    } catch (e) {
      AppLog.error('screen timeout', e);
    }
  }

  /// What [clean] sets when no screensaver is left, and the «Экран и сон» suggestion: 4 hours.
  static const longScreenOffMin = 240;

  /// «Never» for the screen timeout (Android's largest value).
  static const neverMs = 2147483647;

  /// How the TV goes dark without the remote: minutes of the screen timeout (0 unknown,
  /// -1 never) and whether a working screensaver comes then (otherwise the TV goes to sleep).
  Future<({int minutes, bool screensaver})> screenSleep(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final ms = int.tryParse((await adb.shell('settings get system screen_off_timeout')).trim()) ?? 0;
      final comp = (await adb.shell('settings get secure screensaver_components')).trim();
      final on = (await adb.shell('settings get secure screensaver_enabled')).trim() != '0';
      final pkg = comp.split(',').first.split('/').first;
      var saver = false;
      if (on && _pkgName.hasMatch(pkg)) {
        saver = _parsePackageList(await adb.shell('pm list packages -e $pkg')).contains(pkg);
      }
      return (minutes: sleepMinutes(ms), screensaver: saver);
    } finally {
      adb.close();
    }
  }

  /// screen_off_timeout (ms) → minutes for the UI: 0 unknown, -1 never.
  static int sleepMinutes(int ms) => ms <= 0 ? 0 : ms >= neverMs ~/ 2 ? -1 : (ms / 60000).round();

  /// Sets the screen timeout; [minutes] -1 = never.
  Future<void> setScreenSleep(TvDevice device, int minutes) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('settings put system screen_off_timeout ${minutes < 0 ? neverMs : minutes * 60000}; '
          'rm -f $_screenOffFile');
    } finally {
      adb.close();
    }
  }

  /// When the screensaver starts, in minutes (Android TV: system screen_off_timeout); 0 = unknown.
  Future<int> screensaverDelayMin(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final ms = int.tryParse((await adb.shell('settings get system screen_off_timeout')).trim()) ?? 0;
      return ms <= 0 ? 0 : (ms / 60000).round();
    } finally {
      adb.close();
    }
  }

  Future<void> setScreensaverDelayMin(TvDevice device, int minutes) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('settings put system screen_off_timeout ${minutes * 60000}');
    } finally {
      adb.close();
    }
  }

  /// 1.3.359 «Не гасить экран после заставки»: Android's own timer over the screensaver
  /// (sleep_timeout, 30 minutes on MiTV-AFKR0) and the one that works even over a video.
  static const _sleepWas = '/data/local/tmp/tvcleanzer_sleep_was';

  Future<bool> screenKept(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final s = int.tryParse((await adb.shell('settings get secure sleep_timeout')).trim()) ?? 0;
      final a = int.tryParse((await adb.shell('settings get secure attentive_timeout')).trim()) ?? -1;
      return s < 0 && a <= 0;
    } finally {
      adb.close();
    }
  }

  Future<void> setScreenKept(TvDevice device, bool keep) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final s = int.tryParse((await adb.shell('settings get secure sleep_timeout')).trim()) ?? 0;
      final a = int.tryParse((await adb.shell('settings get secure attentive_timeout')).trim()) ?? -1;
      if (keep) {
        if (s > 0 || a > 0) await adb.shell('echo $s $a > $_sleepWas');
        await adb.shell('settings put secure sleep_timeout -1');
        if (a > 0) await adb.shell('settings put secure attentive_timeout -1');
      } else {
        final was = (await adb.shell('cat $_sleepWas 2>/dev/null')).trim().split(' ').map(int.tryParse).toList();
        final ws = was.isNotEmpty ? was[0] ?? 0 : 0, wa = was.length > 1 ? was[1] ?? -1 : -1;
        await adb.shell('settings put secure sleep_timeout ${ws > 0 ? ws : 1800000}');
        if (wa > 0) await adb.shell('settings put secure attentive_timeout $wa');
        await adb.shell('rm -f $_sleepWas');
      }
      AppLog.error('screen sleep', 'kept $keep, was sleep $s attentive $a');
    } finally {
      adb.close();
    }
  }

  /// Shows the photo frame right now. False if the TV refused.
  ///
  /// 1.3.142: the launcher's own frame screen first (launcher 1.24): SystemUI's «start the
  /// screensaver now» did nothing on a Xiaomi MiTV-AFKR0 (Android 14). An older launcher: as before.
  Future<bool> startScreensaverNow(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      bool ok(String out) => !out.contains('Error') && !out.contains('Exception');
      var out = await adb.shell('am start -n $launcherPkg/.FrameActivity 2>&1');
      if (ok(out)) return true;
      out = await adb.shell('am start -n com.android.systemui/.Somnambulator 2>&1');
      if (!ok(out)) {
        AppLog.error('photo frame', 'start now: ${out.trim()}');
        await _logDream(adb);
      }
      return ok(out);
    } finally {
      adb.close();
    }
  }

  /// For «?» reports: what the TV's screensaver settings are (why the frame does not come).
  Future<void> _logDream(AdbClient adb) async {
    try {
      final s = await adb.shell('echo "comp=\$(settings get secure screensaver_components) '
          'on=\$(settings get secure screensaver_enabled) sleep=\$(settings get secure screensaver_activate_on_sleep) '
          'dock=\$(settings get secure screensaver_activate_on_dock) off=\$(settings get system screen_off_timeout) '
          'attentive=\$(settings get secure attentive_timeout)"');
      AppLog.error('photo frame', s.trim());
      final d = await adb.shell('dumpsys dreams 2>/dev/null | grep -i -E "dreamsEnabled|activatedOnSleep|ActivatedOnSleep|DreamComponent|mCurrentDream|Supported" | head -8');
      if (d.trim().isNotEmpty) AppLog.error('photo frame', d.trim().replaceAll(RegExp(r'\s+'), ' '));
    } catch (_) {}
  }

  /// Gives the TV its previous screensaver back.
  Future<void> disablePhotoFrame(TvDevice device, String prev) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      if (prev.isNotEmpty && prev != '-' && !prev.contains('PhotoDream')) {
        await adb.shell('settings put secure screensaver_components $prev');
      } else {
        await adb.shell('settings delete secure screensaver_components');
      }
    } finally {
      adb.close();
    }
  }

  /// For «?» reports when Home stays on the stock home: what our service saw (launcher 0.65+
  /// logs it) and whether Android refused to start our home.
  Future<void> _logHomeService(AdbClient adb) async {
    try {
      final v = RegExp(r'versionName=(\S+)')
          .firstMatch(await adb.shell('dumpsys package $launcherPkg 2>/dev/null | grep -m1 versionName'))
          ?.group(1);
      // by tag: a busy TCL logcat pushed our lines out of the last 2000 within seconds
      final ours = await adb.shell('logcat -d -s TVCleanzerHome:I 2>/dev/null | grep -v "^-" | tail -7');
      final blocked = await adb.shell('logcat -d 2>/dev/null | '
          'grep -iE "background activity start|abort.*tvcleanzer|app switch" | tail -2');
      final lines = '$ours\n$blocked'.split('\n').map((l) => l.trim()).where((l) => l.isNotEmpty).toList();
      AppLog.error('home service', 'launcher $v; ${lines.isEmpty ? 'nothing in logcat' : '${lines.length} lines'}');
      for (final l in lines) {
        final i = l.indexOf(RegExp(r' [IWE] '));
        AppLog.error('hs', i < 0 ? l : l.substring(i + 3));
      }
    } catch (_) {}
  }

  /// Is our Home-key service actually running? Being listed in the setting is not enough:
  /// a TCL Google TV report showed it "Enabled" but not "Bound" after a quick off/on.
  Future<bool> _homeKeyBound(AdbClient adb) async {
    final out = await adb.shell('dumpsys accessibility 2>/dev/null | grep -i "bound services"');
    if (out.toLowerCase().contains('tvcleanzer')) return true;
    // 1.3.195: a Sony BRAVIA 4K GB (Android 9, with Buttons Remapper's service too) — the
    // launcher logged «connected» each time, yet the line above never named it, and every
    // check toggled the service off and on again. Ask the activity manager as well.
    final svc = await adb.shell('dumpsys activity services $launcherPkg/.HomeKeyService 2>/dev/null');
    return svc.contains('HomeKeyService') && svc.contains('app=ProcessRecord');
  }

  /// Turns the Home-key service on and makes sure Android has started it. Off/on only when it
  /// is listed but not running, with pauses: a toggle within the same second can leave it
  /// enabled-but-unbound until the next reboot.
  /// The virtual mouse draws through the Home-key service: on and running first.
  Future<void> ensureHomeKeyService(AdbClient adb) => _ensureHomeKeyService(adb);

  Future<void> _ensureHomeKeyService(AdbClient adb) async {
    // launcher 2.25: the remote's microphone for voice (phase 2); harmless where not declared
    try {
      await adb.shell('pm grant $launcherPkg android.permission.RECORD_AUDIO 2>/dev/null');
      // launcher 2.72: photos for the wallpaper and the frame from the TV's memory or a flash
      // drive. Android 11+ lists only what its media index knows, and a copied photo often is
      // not there (SU N: «Здесь нет фото» in the root, the photo lying in it)
      await adb.shell('appops set $launcherPkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null; '
          'pm grant $launcherPkg android.permission.READ_EXTERNAL_STORAGE 2>/dev/null; '
          'pm grant $launcherPkg android.permission.READ_MEDIA_IMAGES 2>/dev/null');
    } catch (_) {}
    final raw = (await adb.shell('settings get secure enabled_accessibility_services')).trim();
    final listed = raw.split(':').any(_isHomeKeyService);
    final on = (await adb.shell('settings get secure accessibility_enabled')).trim() == '1';
    if (listed && on && await _homeKeyBound(adb)) return;
    if (!listed || !on) {
      await _setHomeKeyService(adb, enabled: true);
      await Future<void>.delayed(const Duration(milliseconds: 2500));
      if (await _homeKeyBound(adb)) return;
    }
    for (var i = 0; i < 2; i++) {
      await _setHomeKeyService(adb, enabled: false);
      await Future<void>.delayed(const Duration(milliseconds: 1500));
      await _setHomeKeyService(adb, enabled: true);
      await Future<void>.delayed(const Duration(milliseconds: 2500));
      if (await _homeKeyBound(adb)) return;
    }
    // For «?» reports: did the setting stick at all (a be311 box: it read back null)?
    final back = (await adb.shell('settings get secure enabled_accessibility_services')).trim();
    final declared = (await adb.shell('dumpsys package $launcherPkg 2>/dev/null | grep -c HomeKeyService')).trim();
    final onNow = (await adb.shell('settings get secure accessibility_enabled')).trim();
    final boundLine = (await adb.shell('dumpsys accessibility 2>/dev/null | grep -i "bound services"')).trim();
    // 1.3.195: the facts first — the report line is cut (a Chinese MiTV-ASTP0's list of Xiaomi
    // services hid whether ours was still in it)
    AppLog.error('home key service',
        'not running; ours listed=${back.split(':').any(_isHomeKeyService)}; enabled=$onNow; declared=$declared; '
        'bound=${boundLine.length > 200 ? boundLine.substring(0, 200) : boundLine}; setting=$back');
  }

  /// Launcher 0.29+: whether its service catches remote keys (older ones ignore it).
  Future<void> _setKeyFilter(AdbClient adb, bool on) async {
    // 1.3.211: a launcher just installed is still starting and may not answer in time (NVIDIA
    // SHIELD after an update: «Shell command timed out: am broadcast …» in red, the launcher fine).
    // Once more after a pause; not an error of the install — the launcher decides by itself too.
    const cmd = 'am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --ez keyFilter';
    try {
      await adb.shell('$cmd $on');
    } catch (e) {
      AppLog.error('key filter', e);
      await Future<void>.delayed(const Duration(seconds: 3));
      try {
        await adb.shell('$cmd $on');
      } catch (e2) {
        AppLog.error('key filter, again', e2);
      }
    }
    await Future<void>.delayed(const Duration(milliseconds: 500));
  }

  /// Adds/removes our service in `enabled_accessibility_services`, keeping
  /// whatever other services the TV already has there.
  Future<void> _setHomeKeyService(AdbClient adb, {required bool enabled}) async {
    if (await _askHippo(adb, enabled) == enabled) return;
    final raw = (await adb.shell('settings get secure enabled_accessibility_services')).trim();
    final list = (raw.isEmpty || raw == 'null' ? <String>[] : raw.split(':'))
        .where((s) => s.isNotEmpty && !_isHomeKeyService(s))
        .toList();
    // 1.3.334: services listed while accessibility as a whole was off were not running; turning it
    // on for ours woke them too (a screen reader spoke the volume). They stay off, as they were.
    if (enabled && list.isNotEmpty && (await adb.shell('settings get secure accessibility_enabled')).trim() != '1') {
      AppLog.error('home key service', 'accessibility was off, left out: ${list.join(':')}');
      list.clear();
    }
    if (enabled) list.add(_homeKeyService);
    if (list.isEmpty) {
      await adb.shell('settings delete secure enabled_accessibility_services');
    } else {
      final out = await adb.shell("settings put secure enabled_accessibility_services '${list.join(':')}' 2>&1; "
          'settings put secure accessibility_enabled 1 2>&1');
      if (out.trim().isNotEmpty) AppLog.error('home key service', out.trim());
    }
  }

  /// 1.3.366: JMGO projectors too: their «hippo» stops background apps the same way.
  static const _miCn = '(pm path com.mitv.tvhome; pm path com.jmgo.hippo; pm path com.sparkle.hippo) 2>/dev/null | grep -q package:';

  /// 1.3.366: a JMGO projector (O90A, Android 11, Grant Manukyan; also aerial-tv#1888) lets nobody
  /// but its own service change the list of accessibility services: a plain write is thrown out
  /// without a word. That service takes requests («compontentNameStr» is spelled so there).
  /// null = no such service on this TV; otherwise whether ours is listed now.
  Future<bool?> _askHippo(AdbClient adb, bool on, {bool again = false}) async {
    final out = await adb.shell('pm path com.jmgo.hippo 2>/dev/null; echo =; pm path com.sparkle.hippo 2>/dev/null');
    final i = out.indexOf('=');
    if (i < 0) return null;
    final pkg = out.substring(0, i).contains('package:')
        ? 'com.jmgo.hippo'
        : out.substring(i).contains('package:')
            ? 'com.sparkle.hippo'
            : null;
    if (pkg == null) return null;
    await adb.shell('am broadcast -a action.jmgo.request.accessibility.service -p $pkg '
        '--es compontentNameStr $_homeKeyService --ez enabled $on 2>&1');
    // 1.3.368: it takes its time (O90A, 30.12.2026: not listed after 1.5 s, listed after 10)
    var listed = !on;
    for (var i = 0; i < 8 && listed != on; i++) {
      await Future<void>.delayed(const Duration(seconds: 1));
      listed = (await adb.shell('settings get secure enabled_accessibility_services')).trim().split(':').any(_isHomeKeyService);
    }
    AppLog.error('home key service', 'asked $pkg: ${on ? 'on' : 'off'}, listed $listed');
    // 1.3.369: listed and not started: Android holds it for «crashed» after a force stop and forgets
    // that only when a listed service is switched off (launcher 3.30, BootReceiver.viaHippo)
    if (on && listed && !again) {
      await Future<void>.delayed(const Duration(seconds: 3));
      final bound = await adb.shell('dumpsys accessibility 2>/dev/null | grep -iE "bound services"');
      if (bound.toLowerCase().contains('bound services') && !bound.toLowerCase().contains('tvcleanzer')) {
        await _askHippo(adb, false);
        await Future<void>.delayed(const Duration(seconds: 1));
        return _askHippo(adb, true, again: true);
      }
    }
    return listed;
  }

  /// 1.3.358 (launcher 3.22): a Chinese Xiaomi TV switched off from its own menu force-stops every
  /// third-party app, whatever [_miStandby] says (aerial-tv#2072; Денис Стародубцев, MiTV-MFFU0,
  /// 27.12.2026: off again with both settings on). Android then binds an allowed notification
  /// listener by itself, and the launcher puts its Home-key service back from there (Healer.revived).
  Future<void> _allowRevival(AdbClient adb) async {
    try {
      await adb.shell('$_miCn && cmd notification allow_listener $launcherPkg/$launcherPkg.NowPlayingListener >/dev/null 2>&1');
    } catch (e) {
      AppLog.error('revival', e);
    }
  }

  /// 1.3.261: «Продолжить просмотр» sees the players through the launcher's notification
  /// listener. 1.3.282: the row is off by default, so the listener is given on install only when
  /// the row or «Сейчас играет» is on (switching either on gives it, see applyLauncherLook).
  Future<void> _allowWatch(AdbClient adb, LauncherLook? look) async {
    // 1.3.358: always on a Chinese Xiaomi: the listener is what brings a stopped launcher back there
    if (look == null || (!look.watchRow && !look.nowPlaying)) {
      await _allowRevival(adb);
      return;
    }
    try {
      await adb.shell('cmd notification allow_listener $launcherPkg/$launcherPkg.NowPlayingListener >/dev/null 2>&1');
    } catch (e) {
      AppLog.error('watch listener', e);
    }
  }

  static String _applyCommand(String skin, [LauncherLook? look]) =>
      'am broadcast -n $launcherPkg/.ConfigReceiver '
      '-a com.tvcleanzer.launcher.APPLY --es skin $skin${look == null ? '' : ' ${look.extras}'}';

  /// 1.3.365: Bluetooth back on over the network. `svc` up to Android 12, `cmd bluetooth_manager` after.
  Future<bool> bluetoothOn(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('svc bluetooth enable 2>&1; cmd bluetooth_manager enable 2>&1; echo done',
          timeout: const Duration(seconds: 12));
      AppLog.error('bluetooth on', out.trim());
      return out.contains('done');
    } catch (e) {
      AppLog.error('bluetooth on', e);
      return false;
    } finally {
      adb.close();
    }
  }

  /// «Close ADB» when the work is done: debugging off (USB and wireless). The connection
  /// drops right away, so errors are expected and ignored. Turning it back on is done
  /// on the TV (Developer options), as the first time.
  Future<void> disableAdb(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('settings put global adb_wifi_enabled 0; settings put global adb_enabled 0',
          timeout: const Duration(seconds: 5));
    } catch (_) {
      // the TV closed the connection: that is the point
    } finally {
      adb.close();
    }
  }

  /// App opened when the TV is switched on ('' = the launcher itself). Launcher 0.6+;
  /// «input:<id>» (an HDMI input or the TV's live TV) needs 0.31+.
  Future<void> setLauncherAutostart(TvDevice device, String pkg) async {
    if (pkg.isNotEmpty &&
        !RegExp(r'^[A-Za-z0-9_.]+$').hasMatch(pkg) &&
        !RegExp(r'^input:[A-Za-z0-9_.:/$-]+$').hasMatch(pkg)) {
      return;
    }
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver '
          "-a com.tvcleanzer.launcher.APPLY --es autostart ${pkg.isEmpty ? '""' : "'$pkg'"}");
    } finally {
      adb.close();
    }
  }

  /// Animations, tile size, focus ring, photo dimming… (launcher 0.4+; older ones ignore them).
  Future<void> applyLauncherLook(TvDevice device, LauncherLook look, {String? only}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      // 1.3.168 «Сейчас играет»: the launcher sees the TV's players only through an allowed
      // notification listener (it reads no notifications); taken back when switched off
      const listener = '$launcherPkg/$launcherPkg.NowPlayingListener';
      // 1.3.261: «Продолжить просмотр» sees the players through the same listener
      final listen = look.nowPlaying || look.watchRow;
      // 1.3.358: never taken back on a Chinese Xiaomi (see [_allowRevival])
      await adb.shell('${listen ? '' : 'if $_miCn; then :; else '}cmd notification ${listen ? 'allow_listener' : 'disallow_listener'} $listener >/dev/null 2>&1${listen ? '' : '; fi'}; '
          'am broadcast -n $launcherPkg/.ConfigReceiver '
          '-a com.tvcleanzer.launcher.APPLY ${only ?? look.extras}');
    } finally {
      adb.close();
    }
  }

  /// versionCode of the launcher on the TV, 0 if it is not installed.
  /// For «Сообщить о проблеме»: the launcher version and what its Home-key service did last
  /// (launcher 0.65+ logs it as TVCleanzerHome). Empty when the TV does not answer.
  Future<String> launcherServiceLog(TvDevice device, {void Function(String)? partial}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    // 1.3.104: each command gets a few seconds (a slow TCL left the whole block empty); a
    // command that doesn't answer gives an empty line instead
    Future<String> sh(String c, [int sec = 5]) async {
      try {
        return await adb.shell(c, timeout: Duration(seconds: sec));
      } catch (_) {
        return '';
      }
    }
    try {
      await adb.connect().timeout(const Duration(seconds: 4));
      final v = RegExp(r'versionName=(\S+)')
          .firstMatch(await sh('dumpsys package $launcherPkg 2>/dev/null | grep -m1 versionName', 12))
          ?.group(1);
      if (v == null) return '--- launcher: not installed ---\n';
      // 1.3.333: what is switched off on the TV, by anyone (a Haier FF Pro: HDMI and AV opened
      // nothing, «0 other app(s)» — its input player was off and the report could not say which)
      final off = (await sh('pm list packages -d 2>/dev/null', 8))
          .split('\n')
          .map((l) => l.trim().replaceFirst('package:', ''))
          .where((l) => l.isNotEmpty)
          .toList()
        ..sort();
      // removed for this user (cleaning does pm uninstall -k --user 0): listed by -u, not without it
      final have = (await sh('pm list packages 2>/dev/null', 8)).split('\n').map((l) => l.trim()).toSet();
      final gone = (await sh('pm list packages -u 2>/dev/null', 8))
          .split('\n')
          .map((l) => l.trim())
          .where((l) => l.startsWith('package:') && !have.contains(l))
          .map((l) => l.replaceFirst('package:', ''))
          .toList()
        ..sort();
      // 1.3.369: first, with the version: what a slow TV has told by the time the report must go
      final offGone = '${off.isEmpty ? '' : 'switched off (${off.length}): ${off.join(', ')}\n'}'
          '${gone.isEmpty ? '' : 'removed (${gone.length}): ${gone.join(', ')}\n'}';
      partial?.call('--- launcher $v (a slow TV, in part) ---\n$offGone');
      // 1.3.372: the launcher's own words before all the rest. A TV with 794 MB (RODION, Android 7,
      // 31.12.2026) ran out of the 45 seconds twice right here, and the report held not one line of them
      final tail = await sh('logcat -d -s TVCleanzerHome:I 2>/dev/null | grep -v "^-" | tail -12', 8);
      partial?.call('--- launcher $v (a slow TV, in part) ---\n$offGone${tail.trim()}\n');
      // is the Home-key service on and really running, and how long since the TV booted
      final accList = (await sh('settings get secure enabled_accessibility_services')).trim();
      final acc = accList.contains('tvcleanzer');
      // 1.3.352: other apps' services: one that catches keys takes Home before ours (torrserve)
      final others = accList
          .split(':')
          .map((s) => s.trim())
          .where((s) => s.isNotEmpty && s != 'null' && !s.contains('tvcleanzer'))
          .join(', ');
      final bound = (await sh('dumpsys accessibility 2>/dev/null | grep -i "bound services"'))
          .toLowerCase()
          .contains('tvcleanzer');
      // 1.3.369: listed and never started: Android holds it for «crashed» (O90A after a force stop)
      final held = (await sh('dumpsys accessibility 2>/dev/null | grep -iE "(crashed|binding) services"'))
          .split('\n')
          .where((l) => l.toLowerCase().contains('tvcleanzer'))
          .map((l) => l.toLowerCase().contains('crashed') ? 'crashed' : 'binding')
          .toSet()
          .join(', ');
      final up = double.tryParse((await sh('cat /proc/uptime')).trim().split(' ').first)?.round() ?? 0;
      final grant = (await sh('dumpsys package $launcherPkg 2>/dev/null | grep -c "WRITE_SECURE_SETTINGS: granted=true"')).trim();
      // accessibility as a whole off, or the firmware force-stopping our app at boot (then no
      // broadcast and no job reaches it)
      final accOn = (await sh('settings get secure accessibility_enabled')).trim();
      final stopped = RegExp(r'stopped=(\w+)')
              .firstMatch(await sh('dumpsys package $launcherPkg 2>/dev/null | grep -m1 "stopped="'))
              ?.group(1) ??
          '?';
      // 1.3.352: how the service came through the boot: the last 12 lines never held it (CHiQ, 27.12.2026)
      final boot = (await sh('logcat -d -s TVCleanzerHome:I 2>/dev/null | '
              'grep -E "boot: |heal: |updated: |unbound|connected, |keeper job|power-on|last crash" | tail -20'))
          .split('\n')
          .where((l) => l.trim().isNotEmpty && !tail.contains(l.trim()))
          .join('\n');
      final out = '$boot\n$tail';
      final lines = out
          .split('\n')
          .map((l) => l.trim())
          .where((l) => l.isNotEmpty)
          .map((l) {
            final i = l.indexOf(RegExp(r' [IWE] '));
            final t = l.length > 18 ? l.substring(6, 14) : '';
            var m = i < 0 ? l : l.substring(i + 3).replaceFirst('TVCleanzerHome: ', '');
            // 1.3.322: 300, not 160 — a player's fields were cut off mid-line (Vimu, Haier, 22.12.2026)
            if (m.length > 300) m = '${m.substring(0, 300)}…';
            return '$t $m';
          })
          .toList();
      // a firmware that switches the service straight back off (T95 / be311 box): did it crash,
      // or did the system turn it off?
      // 1.3.169: also why the process went (killed for memory, «not responding») and launcher
      // 1.48's own note of its last crash
      final crash = (await sh('logcat -d -b crash 2>/dev/null | grep -A3 "Process: com.tvcleanzer.launcher" | tail -4; '
              'logcat -d 2>/dev/null | grep -iE "tvcleanzer.launcher/.HomeKeyService|accessibilityservice.*tvcleanzer" | tail -3; '
              'logcat -d 2>/dev/null | grep -iE "(ANR in|Killing|has died|lowmemorykiller|am_kill).*com.tvcleanzer.launcher" | tail -3; '
              'logcat -d -s TVCleanzerHome:I 2>/dev/null | grep "last crash" | tail -1', 8))
          .split('\n')
          .map((l) => l.trim())
          .where((l) => l.isNotEmpty)
          .map((l) => l.length > 300 ? '${l.substring(0, 300)}…' : l)
          .toList();
      // 1.3.352: why Android ended the launcher the last times, and which process asked for it
      // (Android 11+; a China MiTV-MFFU0 stops it two minutes after every boot)
      final ends = <String>[];
      try {
        final info = await sh('dumpsys activity exit-info $launcherPkg 2>/dev/null | '
            'grep -E "timestamp=|reason=|description=" | head -15', 8);
        ends.addAll(info.split('\n').map((l) => l.trim()).where((l) => l.isNotEmpty)
            .map((l) => l.length > 220 ? '${l.substring(0, 220)}…' : l));
        // «finch» (HyperOS TV, Android 14): exit-info is empty after a force stop in the standby;
        // the system log still names the process that asked for it
        final log = await sh('logcat -d -b all 2>/dev/null | grep -i "force stopping $launcherPkg" | tail -4', 12);
        ends.addAll(log.split('\n').map((l) => l.trim()).where((l) => l.isNotEmpty)
            .map((l) => l.length > 220 ? '${l.substring(0, 220)}…' : l));
        final pids = RegExp(r'from pid (\d+)').allMatches('$info\n$log').map((m) => m.group(1)!).toSet().take(3);
        for (final pid in pids) {
          final who = (await sh('ps -A -o PID,USER,NAME 2>/dev/null | grep -E "^ *$pid "')).trim();
          ends.add('pid $pid now: ${who.isEmpty ? 'gone' : who}');
        }
      } catch (_) {}
      // 1.3.352: Chinese Xiaomi: is the launcher left alone in the standby (see [_miStandby])
      final miStandby = (await sh('if pm path com.mitv.tvhome >/dev/null 2>&1; then '
              'echo \$(settings get global $_miSleepKey) / \$(settings get system $_miStrKey) / listener '
              '\$(settings get secure enabled_notification_listeners | grep -c NowPlayingListener); fi', 8))
          .trim();
      // 1.3.101: wallpapers «gone» — has the launcher got them, and is it the screen the owner sees
      final st = await _launcherSettings(adb);
      final home = (await sh('cmd package resolve-activity --brief -a android.intent.action.MAIN '
              '-c android.intent.category.HOME 2>/dev/null | tail -1'))
          .trim();
      final front = RegExp(r'\{\S+ \S+ (\S+?)[ }]')
              .firstMatch(await sh('dumpsys activity activities 2>/dev/null | '
                  'grep -m1 -E "mResumedActivity|topResumedActivity|ResumedActivity"'))
              ?.group(1) ??
          '?';
      // 1.3.204: the window in focus too — a pop-up (an ad over the browser, the owner's MiTV-MZTU0)
      // is a window, not an activity, and «on screen» named only the browser under it
      final win = RegExp(r'Window\{\S+ \S+ ([^}\s]+)')
              .firstMatch(await sh('dumpsys window 2>/dev/null | grep -m1 mCurrentFocus'))
              ?.group(1) ??
          '';
      // shown only when it is not the activity itself: a dialog / pop-up / another app's overlay
      final winNote = win.isEmpty || (win.contains('/') && win.split('/').first == front.split('/').first)
          ? ''
          : '; window: $win';
      // 1.3.209: the launcher's own word counts too. A MiTV-MOOQ0 (Android 10) and a Philips
      // (Android 8) read «running false» in every report while Home was caught by the service:
      // their «bound services» line names it some other way.
      final running = bound || '${st['passport']}'.contains('; service true');
      // 1.3.333: the TV's own list of inputs, as the system holds it (Xiaomi Mi TV 4S: only
      // «HDMI 2» shown of three, and HDMI 3 opened after power-on instead of HDMI 1)
      final tvIn = (await sh('dumpsys tv_input 2>/dev/null | grep -o -E "TvInputInfo\\{[^}]*\\}|hardwareInfo=[^,]*,[^,]*,[^,]*" | sort -u | head -16', 6))
          .trim()
          .split('\n')
          .where((l) => l.trim().isNotEmpty)
          .toList();
      // 1.3.354: the TV's clock beside the phone's, and what may cut the network. A clock left
      // behind breaks secure connections: «no internet» with the network in order (MiTV-AFMU0)
      final clock = (await sh('echo "\$(date "+%d.%m.%Y %H:%M %z"); auto \$(settings get global auto_time); '
              'server \$(settings get global ntp_server); always-on \$(settings get secure always_on_vpn_app), '
              'lockdown \$(settings get secure always_on_vpn_lockdown); private dns \$(settings get global private_dns_mode)"', 6))
          .trim();
      final here = DateTime.now();
      String two(int n) => n.toString().padLeft(2, '0');
      return '--- launcher $v ---\n'
          'clock: TV $clock; phone ${two(here.day)}.${two(here.month)}.${here.year} ${two(here.hour)}:${two(here.minute)} '
          '(UTC${here.timeZoneOffset.isNegative ? '' : '+'}${here.timeZoneOffset.inMinutes / 60})\n'
          'service: on $acc, running $running${held.isEmpty ? '' : ' (Android: $held)'}, boot ${up ~/ 60} min ago, keeper ${grant == '0' ? 'no' : 'yes'}, '
          'accessibility $accOn, stopped $stopped\n'
          '${others.isEmpty ? '' : 'other accessibility services: $others\n'}'
          'wall: photo ${st['wallpaper'] ?? '?'}, video ${st['liveWall'] ?? '?'} (on ${st['liveWallOn'] ?? '?'}), '
          'dim ${st['wallDim'] ?? '?'}, style ${st['style'] ?? '?'}\n'
          'home: ${home.isEmpty ? '?' : home}; on screen: $front$winNote\n'
          // 1.3.206: what this TV is and what the launcher decided for it (launcher 1.85+)
          '${st['passport'] == null ? '' : 'passport: ${st['passport']}\n'}'
          '${tvIn.isEmpty ? '' : 'tv inputs:\n  ${tvIn.join('\n  ')}\n'}'
          '$offGone'
          '${lines.join('\n')}\n'
          '${await _onDrive(adb).catchError((_) => false) ? 'STORAGE: the launcher is on an external drive\n' : ''}'
          '${ends.isEmpty ? '' : '--- ended by ---\n${ends.join('\n')}\n'}'
          '${miStandby.isEmpty ? '' : 'mi standby: $miStandby\n'}'
          '${crash.isEmpty ? '' : '--- system ---\n${crash.join('\n')}\n'}';
    } catch (e) {
      var m = '$e'.replaceAll(RegExp(r'\s+'), ' ');
      if (m.length > 120) m = '${m.substring(0, 120)}…';
      return '--- launcher: no answer from the TV ($m) ---\n';
    } finally {
      adb.close();
    }
  }

  Future<int> launcherVersion(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      return await _launcherVer(adb);
    } finally {
      adb.close();
    }
  }

  /// versionCode of the launcher, 0 if it is not installed. 1.3.283: Sber's StarOS (SaluteTV,
  /// MediaTek m7332, Android 9) answers `dumpsys package` with nothing — the launcher read as
  /// 0.00, «Установка не удалась» after every update and its settings were never read. The
  /// package list and the launcher's own state row next.
  Future<int> _launcherVer(AdbClient adb) async {
    final out = await adb.shell('dumpsys package $launcherPkg | grep -m1 versionCode');
    final v = int.tryParse(RegExp(r'versionCode=(\d+)').firstMatch(out)?.group(1) ?? '') ?? 0;
    if (v > 0) return v;
    final pm = await adb.shell('pm list packages --show-versioncode $launcherPkg 2>/dev/null');
    final v2 = int.tryParse(RegExp(r'versionCode:(\d+)').firstMatch(pm)?.group(1) ?? '') ?? 0;
    if (v2 > 0) return v2;
    final st = await adb.shell('content query --uri content://$launcherPkg.state/settings 2>/dev/null');
    return int.tryParse(RegExp(r'key=version, value=(\d+)').firstMatch(st)?.group(1) ?? '') ?? 0;
  }

  // ── Apps: install APK, open on the TV, uninstall ────────────────────────────

  /// Known names for apps whose package name says little.
  static const _appNames = {
    'org.smarttube.stable': 'SmartTube', 'org.smarttube.beta': 'SmartTube Beta',
    'com.liskovsoft.smarttubetv': 'SmartTube', 'com.liskovsoft.smarttubetv.beta': 'SmartTube Beta',
    'com.teamsmart.videomanager.tv': 'SmartTube', 'org.videolan.vlc': 'VLC', 'org.xbmc.kodi': 'Kodi',
    'com.google.android.youtube.tv': 'YouTube', 'com.netflix.ninja': 'Netflix',
    'com.spotify.tv.android': 'Spotify', 'com.android.tv.settings': 'Настройки',
    'com.android.vending': 'Google Play', 'com.yandex.tv.home': 'Яндекс ТВ',
    'ru.sberdevices.starlauncher': 'Салют ТВ', 'ru.sberdevices.starmarket': 'Каталог приложений Сбера',
    'com.spocky.projengmenu': 'Projectivy Launcher', 'com.tvcleanzer.launcher': 'TVCleanzer Launcher',
    'ru.vk.store.tv': 'RuStore', 'com.vk.tv': 'VK Видео', 'ru.rutube.app': 'Rutube',
    'ru.kinopoisk.tv': 'Кинопоиск', 'ru.more.play': 'Okko', 'ru.ivi.client': 'Иви',
    'ru.mts.mtstv': 'KION', 'com.lazycatsoftware.lmp': 'LazyMedia', 'com.lazycatsoftware.lazymediadeluxe': 'LazyMedia Deluxe',
    'com.mxtech.videoplayer.ad': 'MX Player', 'com.ghisler.tcplugins.lan': 'Total Commander LAN',
    'com.cxinventor.file.explorer': 'File Commander', 'com.estrongs.android.pop': 'ES Проводник',
    'tv.twitch.android.app': 'Twitch', 'com.amazon.amazonvideo.livingroom': 'Prime Video',
    'com.disney.disneyplus': 'Disney+', 'com.plexapp.android': 'Plex',
  };

  static String _appName(String pkg, Map<String, String> labels, Map<String, _Entry> db) {
    final l = labels[pkg] ?? _appNames[pkg] ?? db[pkg]?.label;
    if (l != null && l.isNotEmpty) return tr(l);
    final segs = pkg.split('.').where((s) =>
        !const {'com', 'org', 'ru', 'tv', 'android', 'app', 'apps', 'net', 'stable', 'release'}.contains(s)).toList();
    final n = segs.isEmpty ? pkg.split('.').last : segs.last;
    return n[0].toUpperCase() + n.substring(1);
  }

  /// Apps the owner can open or uninstall: everything with an icon in the TV
  /// menu plus everything installed by the owner. Names come from our
  /// launcher when it is installed (real labels), otherwise from the database.
  /// 1.3.322: free and total room on /data, bytes; null when the TV's `df` says nothing usable.
  /// What Android keeps free of apps on /data: [total] × sys_storage_threshold_percentage (5 by
  /// default), at most sys_storage_threshold_max_bytes (500 MB by default).
  static Future<int> _storageReserve(AdbClient adb, int total) async {
    try {
      final out = await adb.shell('settings get global sys_storage_threshold_percentage; '
          'settings get global sys_storage_threshold_max_bytes');
      final v = out.trim().split('\n').map((l) => int.tryParse(l.trim())).toList();
      final pct = (v.isNotEmpty ? v[0] : null) ?? 5;
      final max = (v.length > 1 ? v[1] : null) ?? 500 * 1024 * 1024;
      final r = total * pct ~/ 100;
      final res = r < max ? r : max;
      AppLog.error('storage', 'reserve ${res ~/ 1048576} MB ($pct % of ${total ~/ 1048576} MB, cap ${max ~/ 1048576} MB)');
      return res;
    } catch (_) {
      return 0;
    }
  }

  static Future<({int free, int total})?> _dataSpace(AdbClient adb) async {
    try {
      final out = await adb.shell('df -k /data 2>/dev/null');
      final lines = out.trim().split('\n').where((l) => l.trim().isNotEmpty).toList();
      if (lines.isEmpty) return null;
      // a long device name can push the numbers onto a line of their own
      final f = lines.last.trim().split(RegExp(r'\s+'));
      final nums = f.map(int.tryParse).whereType<int>().toList();
      if (nums.length < 3) return null;
      final df = (free: nums[2] * 1024, total: nums[0] * 1024);
      // 1.3.337: little room by df: ask the system's own count too. A Google Android TV box (R69-1,
      // Android 16): df said 4 MB free, the owner saw 17 GB, and the launcher was refused for room.
      if (df.free < 500 * 1048576) {
        final ds = await adb
            .shell('dumpsys diskstats 2>/dev/null | grep -m1 "Data-Free"', timeout: const Duration(seconds: 15))
            .catchError((_) => '');
        final m = RegExp(r'Data-Free:\s*(\d+)K\s*/\s*(\d+)K').firstMatch(ds);
        if (m != null) {
          final free = int.parse(m.group(1)!) * 1024, total = int.parse(m.group(2)!) * 1024;
          // 1.3.346: only told, no longer taken. The same R69-1 then refused the launcher with «not
          // enough space» while diskstats said 18 GB free: df was right (73 MB of a 3.8 GB /data),
          // the box reports a made-up size elsewhere.
          if (free > df.free * 4 && free > 200 * 1048576) {
            AppLog.error('storage', 'df ${df.free ~/ 1048576} MB of ${df.total ~/ 1048576} MB, diskstats ${free ~/ 1048576} MB of ${total ~/ 1048576} MB: df kept (the box counts its size wrong)');
            return df;
          }
        }
        AppLog.error('storage', 'df: ${lines.last.trim()}; ${ds.trim().isEmpty ? 'no diskstats' : ds.trim()}');
      }
      return df;
    } catch (_) {
      return null;
    }
  }

  /// 1.3.322: «Память телевизора» — /data and each app's room, the biggest first. `diskstats` is
  /// the system's own count, refreshed by the TV about once a day.
  Future<TvSpace> storageByApp(TvDevice device) async {
    final db = await _loadDb();
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final space = await _dataSpace(adb);
      final ds = await adb.shell('dumpsys diskstats 2>/dev/null', timeout: const Duration(seconds: 40));
      List<String> list(String name) {
        final m = RegExp('$name: \\[([^\\]]*)\\]').firstMatch(ds);
        if (m == null) return const [];
        return m.group(1)!.split(',').map((e) => e.trim().replaceAll('"', '')).toList();
      }
      final names = list('Package Names');
      final appSz = list('App Sizes');
      final dataSz = list('App Data Sizes');
      final cacheSz = list('Cache Sizes');
      final user = _parsePackageList(await adb.shell('pm list packages -3')).toSet();
      final labels = <String, String>{};
      final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/apps 2>/dev/null');
      for (final m in RegExp(r'pkg=([^,]+),.*label=(.*)$', multiLine: true).allMatches(out)) {
        labels[m.group(1)!] = m.group(2)!.trim();
      }
      int at(List<String> l, int i) => i < l.length ? (int.tryParse(l[i]) ?? 0) : 0;
      final byPkg = <String, TvAppSpace>{};
      for (var i = 0; i < names.length; i++) {
        final p = names[i];
        if (p.isEmpty) continue;
        final a = TvAppSpace(
            pkg: p, label: _appName(p, labels, db), user: user.contains(p),
            app: at(appSz, i), data: at(dataSz, i), cache: at(cacheSz, i));
        // a package shared by several users is listed once per user: the biggest stays
        final had = byPkg[p];
        if (had == null || had.total < a.total) byPkg[p] = a;
      }
      final apps = byPkg.values.where((a) => a.total >= 1024 * 1024).toList()
        ..sort((a, b) => (b.data + b.cache).compareTo(a.data + a.cache));
      AppLog.error('storage', 'free ${(space?.free ?? -1) ~/ 1048576} MB of ${(space?.total ?? -1) ~/ 1048576}, '
          '${names.length} packages counted');
      return TvSpace(space?.free ?? 0, space?.total ?? 0, apps);
    } finally {
      adb.close();
    }
  }

  /// 1.3.322: an app's data wiped («Очистить данные»): it starts as if just installed.
  Future<bool> clearAppData(TvDevice device, String pkg) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('pm clear ${_sq(pkg)} 2>&1', timeout: const Duration(seconds: 60));
      AppLog.error('storage', 'pm clear $pkg: ${out.trim()}');
      return out.contains('Success');
    } finally {
      adb.close();
    }
  }

  /// 1.3.332: only an app's cache, its sign-in and settings kept (Славка: «можно ли разделить очистку
  /// данных и кэш? надо почистить кэш приложения, но данные удалять не хочется»). `pm clear
  /// --cache-only` came with Android 14; null where the TV does not know it.
  Future<bool?> clearAppCache(TvDevice device, String pkg) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('pm clear --cache-only ${_sq(pkg)} 2>&1', timeout: const Duration(seconds: 60));
      AppLog.error('storage', 'pm clear --cache-only $pkg: ${out.trim()}');
      if (out.contains('Success')) return true;
      final l = out.toLowerCase();
      if (l.contains('unknown') || l.contains('usage') || l.contains('illegal') || l.contains('error: invalid')) return null;
      return false;
    } finally {
      adb.close();
    }
  }

  /// 1.3.322: every app's cache, as the TV itself does when it runs short.
  Future<int> trimCaches(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final before = await _dataSpace(adb);
      await adb.shell('pm trim-caches 1000000000000 2>&1', timeout: const Duration(seconds: 90));
      final after = await _dataSpace(adb);
      if (before == null || after == null) return 0;
      return max(0, after.free - before.free);
    } finally {
      adb.close();
    }
  }

  static const sharedRoot = '/sdcard';

  /// 1.3.322: a path that may be deleted from the phone: inside the shared storage, never the
  /// storage itself nor its Android, Android/data and Android/obb folders as a whole.
  static bool deletable(String path) {
    if (!path.startsWith('$sharedRoot/') || path.contains('/../') || path.endsWith('/..')) return false;
    const keep = {'$sharedRoot/Android', '$sharedRoot/Android/data', '$sharedRoot/Android/obb', '$sharedRoot/Android/media'};
    final p = path.endsWith('/') ? path.substring(0, path.length - 1) : path;
    return p.length > sharedRoot.length + 1 && !keep.contains(p);
  }

  /// 1.3.322: one folder of the shared storage. 1.3.325: names and file sizes at once; the
  /// folders' sizes come after, one by one, from [folderSizes] — a single `du` over the whole
  /// storage gave nothing at its root on a Xiaomi MiTV-AYFR0 three versions running (Artёm,
  /// 23.12.2026: «без изменений»), while inside a folder it counted.
  Future<List<TvFile>> listFolder(TvDevice device, String path) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final q = _sq(path);
      final out = await adb.shell('cd $q 2>/dev/null && for f in * .[!.]* ..?*; do [ -e "\$f" ] || continue; '
          'if [ -d "\$f" ]; then printf \'d\\t-1\\t%s\\n\' "\$f"; '
          'else printf \'f\\t%s\\t%s\\n\' "\$(stat -c %s "\$f" 2>/dev/null || echo -1)" "\$f"; fi; done');
      final base = path.endsWith('/') ? path.substring(0, path.length - 1) : path;
      final files = <TvFile>[];
      for (final l in out.split('\n')) {
        final parts = l.trimRight().split('\t');
        if (parts.length < 3 || (parts[0] != 'd' && parts[0] != 'f')) continue;
        final name = parts.sublist(2).join('\t');
        if (name.isEmpty || name == '.' || name == '..') continue;
        files.add(TvFile('$base/$name', name, parts[0] == 'd', int.tryParse(parts[1]) ?? -1));
      }
      AppLog.error('storage', 'list $path: ${files.length} entries, ${files.where((f) => f.dir).length} folders');
      files.sort((a, b) => a.dir == b.dir ? b.size.compareTo(a.size) : (a.dir ? -1 : 1));
      return files;
    } finally {
      adb.close();
    }
  }

  /// 1.3.325: each folder's size, told as it is counted (bytes, -1 when the TV gave none). A folder
  /// that takes long or gives nothing is written to the log with what the TV said.
  Future<void> folderSizes(TvDevice device, List<String> paths, void Function(String path, int bytes) onEach) async {
    var adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      for (final p in paths) {
        final sw = Stopwatch()..start();
        var size = -1;
        var said = '';
        try {
          said = await adb.shell('cd ${_sq(p)} 2>&1 && du -s -k . 2>/dev/null; echo rc=\$?',
              timeout: const Duration(seconds: 60));
          final m = RegExp(r'^(\d+)\s', multiLine: true).firstMatch(said);
          if (m != null) size = int.parse(m.group(1)!) * 1024;
        } catch (e) {
          said = '$e';
          // a command that timed out leaves the connection unusable: a new one for the next folder
          adb.close();
          adb = AdbClient.open(host: device.ipAddress, port: device.port);
          try {
            await adb.connect();
          } catch (_) {}
        }
        if (size < 0 || sw.elapsedMilliseconds > 10000) {
          final t = said.trim().replaceAll('\n', ' | ');
          AppLog.error('storage', 'du $p: ${sw.elapsedMilliseconds} ms, ${t.length > 160 ? t.substring(0, 160) : t}');
        }
        onEach(p, size);
      }
    } finally {
      adb.close();
    }
  }

  /// 1.3.322: a file or folder of the shared storage removed; false when it is still there.
  Future<bool> deletePath(TvDevice device, String path) async {
    if (!deletable(path)) return false;
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final q = _sq(path);
      await adb.shell('rm -rf -- $q 2>&1', timeout: const Duration(seconds: 120));
      final left = await adb.shell('[ -e $q ] && echo LEFT || echo GONE');
      AppLog.error('storage', 'rm $path: ${left.trim()}');
      return left.contains('GONE');
    } finally {
      adb.close();
    }
  }

  Future<List<TvApp>> listApps(TvDevice device) async {
    final db  = await _loadDb();
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final all = _parsePackageList(await adb.shell('pm list packages')).toSet();
      final user = _parsePackageList(await adb.shell('pm list packages -3')).toSet();
      final disabled = _parsePackageList(await adb.shell('pm list packages -d 2>/dev/null')).toSet();
      final launchable = _parseComponents(await adb.shell(
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null; '
          'cmd package query-activities --brief -a android.intent.action.MAIN '
          '-c android.intent.category.LAUNCHER 2>/dev/null'));
      if (launchable.isEmpty) {
        final old = await _oldCategories(adb); // Android 5–6: no `cmd`
        launchable..addAll(old['LEANBACK_LAUNCHER']!)..addAll(old['LAUNCHER']!);
        // 1.3.335: a China MiTV4 (Android 6) gave nothing either way, and no app had «Открыть».
        // Installed apps get the button then; «Открыть» tries both categories and says so if not.
        if (launchable.isEmpty) {
          AppLog.error('apps', 'no launcher categories read on this TV: «Открыть» for every installed app');
          launchable.addAll(user);
        }
      }
      final labels = <String, String>{};
      if (all.contains(launcherPkg)) {
        final out = await adb.shell('content query --uri content://com.tvcleanzer.launcher.state/apps 2>/dev/null');
        for (final m in RegExp(r'pkg=([^,]+),.*label=(.*)$', multiLine: true).allMatches(out)) {
          labels[m.group(1)!] = m.group(2)!.trim();
        }
      }
      final pkgs = {...user, ...launchable.where(all.contains)}
        ..removeAll(disabled)
        ..remove(launcherPkg)
        // the TV's factory tools are not apps to open (Haier «Factory Mode», see isServiceTool)
        ..removeWhere((p) => !user.contains(p) && Protection.isServiceTool(p));
      final apps = [
        for (final p in pkgs)
          TvApp(pkg: p, label: _appName(p, labels, db), user: user.contains(p), launchable: launchable.contains(p)),
      ]..sort((a, b) {
          if (a.user != b.user) return a.user ? -1 : 1;
          return a.label.toLowerCase().compareTo(b.label.toLowerCase());
        });
      return apps;
    } finally {
      adb.close();
    }
  }

  /// Google Play and the services it needs. Some firmwares (and some "debloat" guides) keep
  /// them on the TV but switched off or hidden for the user: then it can simply be turned back
  /// on instead of being installed from a file (installing over the firmware's copy fails).
  static const _googlePlay = ['com.google.android.gsf', 'com.google.android.gms', 'com.android.vending'];

  /// Google Play is in the firmware but switched off or hidden.
  Future<bool> googlePlayHidden(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final all = _parsePackageList(await adb.shell('pm list packages -u 2>/dev/null')).toSet();
      final on = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
      return all.contains('com.android.vending') &&
          _googlePlay.any((p) => all.contains(p) && !on.contains(p));
    } finally {
      adb.close();
    }
  }

  /// Turns the firmware's Google Play (and its services) back on. True when Play is on now.
  Future<bool> restoreGooglePlay(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final all = _parsePackageList(await adb.shell('pm list packages -u 2>/dev/null')).toSet();
      for (final p in _googlePlay.where(all.contains)) {
        final a = await adb.shell('pm install-existing $p 2>&1');
        final b = await adb.shell('pm enable $p 2>&1');
        if (!'$a$b'.toLowerCase().contains('installed') && !b.contains('enabled')) {
          AppLog.error('google play $p', '$a $b'.trim());
        }
      }
      final on = _parsePackageList(await adb.shell('pm list packages -e')).toSet();
      return on.contains('com.android.vending');
    } finally {
      adb.close();
    }
  }

  /// Open [pkg]'s page in the TV's own settings, for apps the firmware won't let ADB
  /// remove (Xiaomi's ad window answers "not installed" / stays enabled) but lets the
  /// owner disable there with the remote.
  Future<bool> openAppSettings(TvDevice device, String pkg) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell(
          'am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$pkg 2>&1');
      final ok = out.contains('Starting') && !out.contains('Error');
      if (!ok) AppLog.error('settings $pkg', out.trim());
      return ok;
    } finally {
      adb.close();
    }
  }

  /// Start [pkg] on the TV (its TV icon first, then the phone-style one).
  // ── 1.3.335: «Диагностика» — what keeps our launcher from Home, and fixes for it ─────────────

  /// Other apps that catch the remote's keys through accessibility and take Home before us.
  static const _keyMappers = {
    'dev.vodik7.tvquickactions': 'tvQuickActions',
    'flar2.homebutton': 'Button Mapper',
    'io.github.sds100.keymapper': 'Key Mapper',
    'com.remotemapper': 'Remote Mapper',
    // 1.3.348: both take Home through their accessibility service (Александр, Xiaomi AFMU0:
    // «torrserve перехватывал кнопку домой»; Projectivy on the same TV earlier)
    'ru.yourok.torrserve': 'TorrServe',
    'ru.yourok.torrserve.server': 'TorrServe',
    'com.spocky.projengmenu': 'Projectivy Launcher',
  };

  /// TV players that show HDMI / the tuner: off or removed, the inputs open nothing.
  static const _inputPlayers = [
    'com.mediatek.wwtv.tvcenter', 'com.google.android.tv', 'com.android.tv', 'org.droidtv.playtv',
    'com.xiaomi.mitv.tvplayer', 'com.droidlogic.tvsource', 'com.tcl.tv', 'com.sony.dtv.tvx',
  ];

  /// 1.3.359 «Не показывать» on a key catcher the owner wants (TorrServe): «IP|title» of each.
  static const diagMuteKey = 'diagMuted';

  /// The checks, in one connection. Throws when the TV does not answer at all.
  Future<List<DiagCase>> diagnose(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    final out = <DiagCase>[];
    Future<String> sh(String c, [int sec = 8]) async {
      try {
        return await adb.shell(c, timeout: Duration(seconds: sec));
      } catch (_) {
        return '';
      }
    }
    try {
      await adb.connect().timeout(const Duration(seconds: 5));
      final sdk = int.tryParse((await sh('getprop ro.build.version.sdk')).trim()) ?? device.sdkVersion;
      final all = _parsePackageList(await sh('pm list packages')).toSet();
      final off = _parsePackageList(await sh('pm list packages -d 2>/dev/null')).toSet();
      final known = _parsePackageList(await sh('pm list packages -u 2>/dev/null')).toSet();
      final removed = known.difference(all);
      if (!all.contains(launcherPkg)) {
        out.add(DiagCase('no_launcher', false, tr('Лаунчер не установлен'),
            tr('Установите его на вкладке «Лаунчер».')));
        return out;
      }
      final pkgDump = await sh('dumpsys package $launcherPkg 2>/dev/null', 12);
      final v = int.tryParse(RegExp(r'versionCode=(\d+)').firstMatch(pkgDump)?.group(1) ?? '') ?? 0;
      out.add(v >= bundledLauncherVersion
          ? DiagCase('version', true, tr('Лаунчер на ТВ свежий'), '')
          : DiagCase('version', false, tr('Лаунчер на ТВ устарел'),
              tr('На телевизоре {0}, в приложении {1}.', [_verName(v), _verName(bundledLauncherVersion)]),
              fix: tr('Обновить лаунчер')));
      if (await _onDrive(adb)) {
        out.add(DiagCase('drive', false, tr('Лаунчер стоит на флешке, а не в памяти ТВ'),
            tr('При включении ТВ флешка ещё не готова, поэтому лаунчер не запускается и открывается другой экран.'),
            fix: tr('Перенести в память ТВ')));
      }
      final stopped = RegExp(r'User 0:[^\n]*stopped=true').hasMatch(pkgDump);
      out.add(stopped
          ? DiagCase('stopped', false, tr('Система остановила лаунчер'),
              tr('Пока его не открыть, он не запустится сам, даже после перезагрузки.'), fix: tr('Запустить'))
          : DiagCase('stopped', true, tr('Система не останавливает лаунчер'), ''));
      final acc = (await sh('settings get secure enabled_accessibility_services')).trim();
      final accOn = (await sh('settings get secure accessibility_enabled')).trim() == '1';
      // 1.3.336: the launcher's own word too, as in the report (1.3.209). On Android 14 (Xiaomi
      // MZTU0) «bound services» names the service by its label, and the case stayed red after
      // «Включить» with the service running.
      final st = await sh('content query --uri content://$launcherPkg.state/settings 2>/dev/null');
      final bound = (await sh('dumpsys accessibility 2>/dev/null | grep -i "bound services"')).contains('tvcleanzer') ||
          st.contains('; service true');
      final listed = acc.split(':').any(_isHomeKeyService);
      out.add(listed && accOn && bound
          ? DiagCase('service', true, tr('Служба «Домой» работает'), '')
          : DiagCase('service', false, tr('Служба «Домой» не работает'),
              tr('Без неё кнопка «Домой» открывает родной экран телевизора.'), fix: tr('Включить')));
      // 1.3.338: Google TV with its home on and the smooth volume: the launcher does not see Home
      // there, and only a window event of launcherx can bring ours back, which TCL's G10 does not
      // always send (UMID, TCL Smart TV Pro: «При нажатие домой переключается в родной экран»,
      // diagnostics all green, «keys caught false (owner: as the TV does)»).
      if (RegExp(r'value=googletv;').hasMatch(st) && st.contains('stock home off false') && st.contains('keys caught false')) {
        out.add(DiagCase('keys', false, tr('«Домой» может открывать родной экран Google TV'),
            tr('Включена плавная громкость, и на Google TV лаунчер тогда не видит кнопку «Домой». В режиме «Шагами» он её ловит, а громкость при зажатии идёт шагами.'),
            fix: tr('Ловить кнопки')));
      }
      final keeper = pkgDump.contains('WRITE_SECURE_SETTINGS: granted=true');
      out.add(keeper
          ? DiagCase('keeper', true, tr('Лаунчер может сам включать свою службу'), '')
          : DiagCase('keeper', false, tr('Лаунчер не может сам включать свою службу'),
              tr('После перезагрузки телевизор может её выключить.'), fix: tr('Разрешить')));
      final others = acc.split(':').map((s) => s.split('/').first).where(_keyMappers.containsKey).toSet();
      final catcher = tr('Кнопки пульта перехватывает {0}', [others.map((p) => _keyMappers[p]).join(', ')]);
      final muted = others.isNotEmpty &&
          ((await SharedPreferences.getInstance()).getStringList(diagMuteKey) ?? const <String>[])
              .contains('${device.ipAddress}|$catcher');
      if (!muted) {
        out.add(others.isEmpty
          ? DiagCase('mappers', true, tr('Других перехватчиков кнопок нет'), '')
          : DiagCase('mappers', false,
              catcher,
              tr('Оно открывает родной экран по «Домой» раньше нас. Уберите в нём действие с «Домой» или выключите его в «Спец. возможностях».'),
              fix: tr('Открыть на ТВ')));
      }
      final readers = acc.split(':').where((s) => RegExp('talkback|marvin|screenreader|voiceguide', caseSensitive: false).hasMatch(s)).toList();
      if (readers.isNotEmpty) {
        out.add(DiagCase('reader', false, tr('Включена программа чтения с экрана'),
            tr('Она озвучивает громкость и меню.'), fix: tr('Выключить')));
      }
      if (off.contains('com.google.android.apps.tv.launcherx')) {
        out.add(DiagCase('voice', false, tr('Голосовой поиск с пульта не работает'),
            tr('Родной экран Google TV выключен при надёжном закреплении, а голос работает через него. При включении ТВ может на секунду показаться родной экран.'),
            fix: tr('Вернуть голос')));
      }
      // 1.3.363: the TV's voice search is off or taken off, by whatever was used before us
      // (Владимир, MiTV-MOOQ0: nothing in История to give back, the microphone did nothing)
      const katniss = 'com.google.android.katniss';
      final voiceTitle = tr('Голосовой поиск Google выключен');
      if ((off.contains(katniss) || removed.contains(katniss)) &&
          !((await SharedPreferences.getInstance()).getStringList(diagMuteKey) ?? const <String>[])
              .contains('${device.ipAddress}|$voiceTitle') &&
          !(await sh('cmd package query-activities --brief -a android.speech.action.RECOGNIZE_SPEECH 2>&1')).contains('/')) {
        out.add(DiagCase('katniss', false, voiceTitle,
            tr('Поэтому микрофон на пульте и голосовой поиск в лаунчере не работают.'), fix: tr('Вернуть голос')));
      }
      if (off.contains('com.android.vending') || removed.contains('com.android.vending')) {
        out.add(DiagCase('play', false, tr('Google Play выключен'), tr('Приложения не обновляются.'), fix: tr('Включить')));
      }
      if (sdk >= 24) {
        final hw = int.tryParse((await sh('dumpsys tv_input 2>/dev/null | grep -c -E "TvInputInfo\\\\{id=[^,]*/HW[0-9]+"')).trim()) ?? 0;
        final handlers = (await sh('cmd package query-activities --brief -a android.intent.action.VIEW '
                '-d content://android.media.tv/passthrough/x 2>&1'))
            .contains('/');
        final gone = _inputPlayers.where((p) => off.contains(p) || removed.contains(p)).toList();
        if (hw > 0 && !handlers && gone.isNotEmpty) {
          out.add(DiagCase('player', false, tr('Плеер HDMI выключен'),
              tr('Входы телевизора ничем не открываются: {0}.', [gone.join(', ')]), fix: tr('Вернуть')));
        }
      }
      final space = await _dataSpace(adb);
      if (space != null) {
        final need = 14 * 3 * 1048576 + 30 * 1048576 + await _storageReserve(adb, space.total);
        out.add(space.free >= need
            ? DiagCase('space', true, tr('Места хватает · свободно {0} МБ', [space.free ~/ 1048576]), '')
            : DiagCase('space', false, tr('Мало места: свободно {0} МБ', [space.free ~/ 1048576]),
                tr('Для обновлений нужно около {0} МБ с учётом резерва Android.', [need ~/ 1048576]),
                fix: tr('Очистить кэш')));
      }
      AppLog.error('diagnose', out.where((c) => !c.ok).map((c) => c.id).join(', ').padRight(1, '-'));
      return out;
    } finally {
      adb.close();
    }
  }

  /// 1.3.352: the launcher on a drive the TV uses as its internal storage. Android puts an app where
  /// there is more room, and that can be a USB stick. At power-on the stick is not there yet: no
  /// launcher, no boot broadcast, the Home-key service thrown off the list, and the TV opened its
  /// tuner; Android's own word was «stop com.tvcleanzer.launcher due to storage unmount».
  Future<bool> _onDrive(AdbClient adb) async =>
      (await adb.shell('pm path $launcherPkg 2>/dev/null')).contains('/mnt/expand/');

  /// Moves it to the TV's own memory; the launcher's settings go with it. True = it is there now.
  Future<bool> _moveInside(AdbClient adb) async {
    if (!await _onDrive(adb)) return true;
    final out = await adb.shell('pm move-package $launcherPkg internal 2>&1', timeout: const Duration(minutes: 3));
    final ok = !await _onDrive(adb);
    AppLog.error('launcher', 'was on an external drive; moved inside: $ok (${out.trim()})');
    return ok;
  }

  static String _verName(int v) => v <= 0 ? '?' : '${v ~/ 100}.${(v % 100).toString().padLeft(2, '0')}';

  /// One fix by its case id. True when it went through.
  Future<bool> diagFix(TvDevice device, String id) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      AppLog.error('diagnose', 'fix $id');
      switch (id) {
        case 'drive':
          if (!await _moveInside(adb)) return false;
          await adb.shell('am start -n $launcherHome >/dev/null 2>&1');
          await Future<void>.delayed(const Duration(milliseconds: 1500));
          await _setHomeKeyService(adb, enabled: true);
          return true;
        case 'stopped':
          await _miStandby(adb, true);
          await adb.shell('am start -n $launcherHome >/dev/null 2>&1');
          await adb.shell('dumpsys deviceidle whitelist +$launcherPkg >/dev/null 2>&1');
          return true;
        case 'service':
          await _setHomeKeyService(adb, enabled: false);
          await Future<void>.delayed(const Duration(milliseconds: 1500));
          await _setHomeKeyService(adb, enabled: true);
          return true;
        case 'keys':
          await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY --ez volSmooth false >/dev/null 2>&1');
          return true;
        case 'keeper':
          return !(await adb.shell('pm grant $launcherPkg android.permission.WRITE_SECURE_SETTINGS 2>&1')).contains('Exception');
        case 'mappers':
          await adb.shell('am start -a android.settings.ACCESSIBILITY_SETTINGS >/dev/null 2>&1');
          return true;
        case 'reader':
          final acc = (await adb.shell('settings get secure enabled_accessibility_services')).trim();
          final keep = acc.split(':').where((s) => s.isNotEmpty && s != 'null' &&
              !RegExp('talkback|marvin|screenreader|voiceguide', caseSensitive: false).hasMatch(s)).join(':');
          await adb.shell(keep.isEmpty
              ? 'settings delete secure enabled_accessibility_services'
              : "settings put secure enabled_accessibility_services '$keep'");
          return true;
        case 'voice':
          for (final p in _googleTvHomes) {
            await adb.shell('pm enable $p 2>&1');
          }
          await adb.shell('rm -f $_firmwareHomesFile');
          return true;
        case 'katniss':
          final r = await adb.shell('pm install-existing com.google.android.katniss >/dev/null 2>&1; '
              'pm enable com.google.android.katniss 2>&1');
          return r.contains('new state: enabled');
        case 'play':
          await adb.shell('pm install-existing com.android.vending >/dev/null 2>&1; pm enable com.android.vending 2>&1');
          return true;
        case 'player':
          for (final p in _inputPlayers) {
            await adb.shell('pm install-existing $p >/dev/null 2>&1; pm enable $p >/dev/null 2>&1');
          }
          return true;
        case 'space':
          await adb.shell('pm trim-caches 1000000000000 2>&1', timeout: const Duration(seconds: 90));
          return true;
      }
      return false;
    } catch (e) {
      AppLog.error('diagnose', 'fix $id: $e');
      return false;
    } finally {
      adb.close();
    }
  }

  /// 1.3.352: the service runs, yet Home stays on the TV's own screen (Xiaomi China MiTV-MTTP0,
  /// Android 9: «smooth volume», keys not caught, PatchWall on every Home). Keys are caught for a
  /// try; kept only when Home then opens ours, else the TV's own volume comes back (a MiTV4-ANSM0
  /// takes Home below accessibility, and catching there only cost the smooth volume).
  Future<bool> _catchHome(AdbClient adb) async {
    if (!await _homeKeyBound(adb)) return false;
    final st = await _launcherSettings(adb);
    if (!'${st['passport']}'.contains('keys caught false')) return false;
    const apply = 'am broadcast -n $launcherPkg/.ConfigReceiver -a com.tvcleanzer.launcher.APPLY';
    await adb.shell('$apply --ez volSmooth false >/dev/null 2>&1');
    await adb.shell('am start -n $launcherHome >/dev/null 2>&1');
    await Future<void>.delayed(const Duration(milliseconds: 1500));
    final ok = await _homeOpensOurs(adb);
    AppLog.error('home', 'keys caught for a try: ${ok ? 'Home opens ours, kept' : 'no help, volume back to the TV'}');
    if (!ok) await adb.shell('$apply --ez volSmooth true >/dev/null 2>&1');
    return ok;
  }

  /// «Нажмите «Домой»»: Home pressed for the owner, then who is in front. True = ours.
  Future<bool> diagHomeCheck(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('input keyevent 3');
      await Future<void>.delayed(const Duration(milliseconds: 2500));
      final front = await _frontPackage(adb);
      AppLog.error('diagnose', 'Home check: $front');
      return front == launcherPkg || await _catchHome(adb);
    } finally {
      adb.close();
    }
  }

  /// 1.3.335: our launcher brought up on the TV from the phone. PatchWall on a China MiTV lists no
  /// other launcher, and the owner had no way to open ours there (Vladimir, MiTV4-ANSM0).
  Future<bool> openLauncherOnTv(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('am start -n $launcherHome 2>&1');
      return !RegExp('Error|Exception|does not exist').hasMatch(out);
    } catch (_) {
      return false;
    } finally {
      adb.close();
    }
  }

  Future<bool> openApp(TvDevice device, String pkg) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      for (final cat in ['LEANBACK_LAUNCHER', 'LAUNCHER']) {
        final out = await adb.shell('monkey -p $pkg -c android.intent.category.$cat 1 2>&1');
        if (out.contains('Events injected: 1')) return true;
      }
      return false;
    } finally {
      adb.close();
    }
  }

  // ── Remote extras: cast, links, search, screenshot, sleep timer ────────────────────────

  /// Single-quoted for the TV's shell.
  static String _sq(String s) => "'${s.replaceAll("'", "'\\''")}'";

  /// Where «Отправить файл на ТВ» puts files: the TV's Download folder, seen by its file
  /// managers, players and IPTV apps («Добавить плейлист» → файл). The top idea in the chat:
  /// IPTV playlists and files from the phone to the TV without a USB stick.
  static const tvFilesDir = '/sdcard/Download/TVCleanzer';

  /// A file name safe for the TV's shell and file managers (letters of any language kept).
  static String tvFileName(String name) {
    var n = name.replaceAll(RegExp(r'[^\p{L}\p{N}._ -]', unicode: true), '_').trim();
    if (n.isEmpty || n.startsWith('.')) n = 'file$n';
    return n.length > 120 ? n.substring(n.length - 120) : n;
  }

  /// MIME type by extension, for «Открыть на ТВ».
  static String mimeOf(String name) {
    final ext = name.contains('.') ? name.split('.').last.toLowerCase() : '';
    return switch (ext) {
      'm3u' || 'm3u8' => 'audio/x-mpegurl',
      'xspf' => 'application/xspf+xml',
      'mp4' || 'm4v' || 'mkv' || 'avi' || 'mov' || 'webm' || 'ts' || '3gp' || 'wmv' || 'flv' => 'video/*',
      'mp3' || 'm4a' || 'aac' || 'flac' || 'ogg' || 'wav' || 'opus' => 'audio/*',
      'jpg' || 'jpeg' || 'png' || 'webp' || 'gif' || 'heic' || 'bmp' => 'image/*',
      'pdf' => 'application/pdf',
      'txt' || 'srt' || 'log' => 'text/plain',
      'apk' => 'application/vnd.android.package-archive',
      _ => '*/*',
    };
  }

  /// Sends a file from the phone into [tvFilesDir] on the TV, piece by piece (a film of several
  /// gigabytes never has to fit in the phone's memory). Returns its path on the TV.
  Future<String> sendFile(TvDevice device, String name, Stream<List<int>> data, int length,
      {void Function(int sent)? onProgress}) async {
    final path = '$tvFilesDir/${tvFileName(name)}';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('mkdir -p $tvFilesDir');
      final freeKb = await _dataFreeKb(adb);
      final needKb = length ~/ 1024 + 200 * 1024; // the file + room for the TV itself
      if (freeKb > 0 && freeKb < needKb) {
        throw AdbException(tr('На телевизоре мало места: нужно {0} МБ, свободно {1} МБ.',
            ['${needKb ~/ 1024}', '${freeKb ~/ 1024}']));
      }
      final t = Duration(seconds: max(120, length ~/ (2 * 1024 * 1024)));
      await adb.execInStream('cat > ${_sq(path)}', data, onProgress: onProgress, timeout: t);
      final size = int.tryParse((await adb.shell('wc -c < ${_sq(path)}')).trim().split(RegExp(r'\s+')).first) ?? -1;
      if (size != length) {
        await adb.shell('rm -f ${_sq(path)}');
        throw AdbException(tr('Файл не дошёл до телевизора. Попробуйте ещё раз.'));
      }
      // so galleries and players see it without a restart (refused on some firmwares: fine)
      await adb.shell('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE '
          '-d ${_sq('file://$path')} >/dev/null 2>&1');
      return path;
    } finally {
      adb.close();
    }
  }

  /// Opens a file on the TV with an app that takes its type. False when none did.
  Future<bool> openTvFile(TvDevice device, String path) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('am start -a android.intent.action.VIEW -d ${_sq('file://$path')} '
          '-t ${_sq(mimeOf(path))} -f 0x10000001 2>&1');
      final ok = !RegExp(r'Error|Exception|No Activity|unable to resolve', caseSensitive: false).hasMatch(out);
      if (!ok) AppLog.error('open file on tv', out.trim());
      return ok;
    } finally {
      adb.close();
    }
  }

  /// Shows a photo / video from the phone on the TV (launcher 0.42+: StateProvider "cast" +
  /// CastActivity). [data] is read piece by piece, so a film of several gigabytes never has to
  /// fit in the phone's memory; the TV needs room for two copies for a moment (the upload,
  /// then the launcher's own). Throws with a readable message when space or the launcher is short.
  Future<void> castFile(TvDevice device, Stream<List<int>> data, int length, {required bool video,
      void Function(int sent)? onProgress, void Function()? onSaving}) async {
    const tmp = '/data/local/tmp/tvcleanzer_cast';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    var waiting = false;
    try {
      await adb.connect();
      await adb.shell('rm -f $tmp');
      final freeKb = await _dataFreeKb(adb);
      final needKb = length * 2 ~/ 1024 + 300 * 1024; // two copies + room for the TV itself
      if (freeKb > 0 && freeKb < needKb) {
        throw AdbException(tr('На телевизоре мало места для этого видео: нужно {0} МБ, свободно {1} МБ.',
            ['${needKb ~/ 1024}', '${freeKb ~/ 1024}']));
      }
      if (video) {
        // the TV says «загружается» at once (launcher 0.61+; older ones just close this screen)
        await adb.shell('am start -n $launcherPkg/.CastActivity -f 0x10008000 --es type wait >/dev/null 2>&1');
        waiting = true;
      }
      await adb.execInStream('cat > $tmp', data, onProgress: onProgress, timeout: const Duration(seconds: 120));
      onSaving?.call();
      final size = int.tryParse((await adb.shell('wc -c < $tmp')).trim().split(RegExp(r'\s+')).first) ?? -1;
      if (size != length) {
        await adb.shell('rm -f $tmp');
        throw AdbException(tr('Файл не дошёл до телевизора. Попробуйте ещё раз.'));
      }
      // the TV's flash copies some 20 MB/s on a slow box
      final copy = Duration(seconds: max(120, length ~/ (10 * 1024 * 1024)));
      final w = await adb.shell('content write --uri content://$launcherPkg.state/cast < $tmp 2>&1 && echo TVC_OK',
          timeout: copy);
      await adb.shell('rm -f $tmp');
      if (!w.contains('TVC_OK')) {
        throw AdbException(tr('Обновите лаунчер на ТВ: показ фото и видео с телефона есть в новой версии.'));
      }
      final out = await adb.shell('am start -n $launcherPkg/.CastActivity -f 0x10008000 '
          '--es type ${video ? 'video' : 'image'} 2>&1');
      waiting = false;
      if (out.contains('Error')) {
        throw AdbException(tr('Обновите лаунчер на ТВ: показ фото и видео с телефона есть в новой версии.'));
      }
    } finally {
      if (waiting) {
        // the upload broke off: take the «загружается» screen away
        await adb.shell('am start -n $launcherPkg/.CastActivity -f 0x10008000 --es type close >/dev/null 2>&1')
            .catchError((_) => '');
      }
      adb.close();
    }
  }

  /// Opens the launcher's «Повтор экрана» screen, listening on [port] for the phone with
  /// [token] (launcher 0.43+). False when the launcher on the TV is older.
  /// [phone]:[phonePort] — the phone's own port, which the TV dials too (launcher 0.45+).
  Future<bool> startMirror(TvDevice device,
      {required int port, required String token, String? phone, int phonePort = 0}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final back = phone != null && phonePort > 0 ? ' --es phone $phone --ei phonePort $phonePort' : '';
      final out = await adb.shell('am start -n $launcherPkg/.MirrorActivity -f 0x10000000 '
          '--ei port $port --es token $token$back 2>&1');
      return !out.contains('Error') && !out.contains('does not exist');
    } finally {
      adb.close();
    }
  }

  /// Closes the TV's mirror screen (the phone's owner cancelled before it began).
  Future<void> closeMirror(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('am start -n $launcherPkg/.MirrorActivity -f 0x10000000 --ez close true 2>&1');
    } catch (_) {
    } finally {
      adb.close();
    }
  }

  /// Opens a link on the TV: YouTube links go to the YouTube app, others to a browser.
  Future<bool> openUrl(TvDevice device, String url) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('am start -a android.intent.action.VIEW -d ${_sq(url)} 2>&1');
      return !out.contains('Error');
    } finally {
      adb.close();
    }
  }

  /// The TV's own search with [query] (Android TV / Google TV); else the Search key.
  static const youtubeTv = 'com.google.android.youtube.tv';

  /// Did `am start` reach an activity? («Warning: … delivered to currently running» is fine.)
  static bool started(String out) =>
      !RegExp(r'Error|Exception|unable to resolve|No Activity found', caseSensitive: false).hasMatch(out);

  /// 1.3.292: a spoken question to the TV's own assistant: Google's search window takes the
  /// words. False where the TV has no such window.
  Future<bool> tvAsk(TvDevice device, String query) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final out = await adb.shell('am start -a android.search.action.GLOBAL_SEARCH --es query ${_sq(query)} 2>&1');
      return started(out);
    } finally {
      adb.close();
    }
  }

  /// Searches for [query] where the owner is: in the app on screen (YouTube, VK Видео,
  /// Кинопоиск… take a SEARCH intent with the words), else in the TV's own search. Typing
  /// Russian text into YouTube's search box can't work (it ignores Paste) — this does (tester, 22.11).
  /// Returns the package that got the search ('' = the TV's search).
  /// [typeInto]: the remote's way to type [query] into the field in focus. Used when the app
  /// in front takes neither its search link nor Android's SEARCH request (1.3.322: Lift and
  /// Seena on an Android box — the owner had their search field open, and the query went to
  /// YouTube instead).
  Future<String> tvSearch(TvDevice device, String query, {Future<void> Function()? typeInto}) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final q = _sq(query);
      final front = await _frontPackage(adb);
      if (front == youtubeTv) {
        if (await _youtubeSearch(adb, youtubeTv, query)) return youtubeTv;
      } else if (front != null && front != launcherPkg && front != 'android' &&
          !RegExp(r'systemui|launcher|tvhome|\.home').hasMatch(front)) {
        // an app, not a home screen: home screens go to the TV's own search below
        final url = appSearchUrl(front, query);
        if (url != null) {
          final o = await adb.shell('am start -a android.intent.action.VIEW -d ${_sq(url)} $front 2>&1');
          if (started(o)) return front;
        }
        final out = await adb.shell('am start -a android.intent.action.SEARCH -p $front --es query $q 2>&1');
        if (started(out)) return front;
        // an app with no search request of its own: the words go where the owner is, not to YouTube
        if (typeInto != null) {
          try {
            await typeInto();
            return front;
          } catch (_) {}
        }
      }
      // 1.3.254: from a home screen — YouTube first. On Google TV the TV's own search is the
      // Assistant: «Один дома 2» got «извините, я не могу с этим помочь» (tester)
      final installed = await adb.shell('pm list packages youtube 2>/dev/null');
      for (final yt in const [youtubeTv, 'com.google.android.youtube.googletv']) {
        if (!installed.split(RegExp(r'\s+')).contains('package:$yt')) continue;
        if (await _youtubeSearch(adb, yt, query)) return yt;
      }
      final out = await adb.shell('am start -a android.search.action.GLOBAL_SEARCH --es query $q 2>&1');
      if (!started(out)) await adb.shell('input keyevent 84');
      return '';
    } finally {
      adb.close();
    }
  }

  /// 1.3.255: YouTube's results page by link — the one way that shows the results on a Xiaomi
  /// MiTV-MZTU0 (the SEARCH request only opened YouTube's home). Spaces as %20: with «+»
  /// YouTube searched «один+дома+2». SEARCH stays as the second try.
  /// 1.3.281: the search page of a video app by its own web address — an app that opens its
  /// site's links (Wink opened wink.ru/media_items/<id> on a tester's TV) may open its search
  /// that way, where Android's SEARCH request is not taken. Null for an app not listed; an app
  /// that does not take the link is asked by SEARCH next, then just opened.
  static String? appSearchUrl(String pkg, String query) {
    final q = Uri.encodeComponent(query);
    const urls = {
      'kinopoisk': 'https://hd.kinopoisk.ru/search?text=',
      'ru.more.play': 'https://okko.tv/search/',
      'ru.ivi.': 'https://www.ivi.ru/search/?q=',
      'ru.rt.video': 'https://wink.ru/search?query=',
      'ru.mts.mtstv': 'https://kion.ru/search?text=',
      'premier': 'https://premier.one/search?query=',
      'ru.start.': 'https://start.ru/search?q=',
      'com.vk.': 'https://vkvideo.ru/?q=',
      'vkvideo': 'https://vkvideo.ru/?q=',
      'rutube': 'https://rutube.ru/search/?query=',
    };
    for (final e in urls.entries) {
      if (pkg.contains(e.key)) return '${e.value}$q';
    }
    return null;
  }

  static String youtubeResultsUrl(String query) =>
      'https://www.youtube.com/results?search_query=${Uri.encodeComponent(query)}';

  Future<bool> _youtubeSearch(AdbClient adb, String yt, String query) async {
    var out = await adb.shell('am start -a android.intent.action.VIEW -d ${_sq(youtubeResultsUrl(query))} $yt 2>&1');
    if (started(out)) return true;
    out = await adb.shell('am start -a android.intent.action.SEARCH '
        '-n $yt/com.google.android.apps.youtube.tv.activity.ShellActivity --es query ${_sq(query)} 2>&1');
    return started(out);
  }

  /// A PNG of what the TV shows right now.
  Future<Uint8List> screenshot(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      var png = await adb.execOut('screencap -p', timeout: const Duration(seconds: 20));
      bool ok(Uint8List b) => b.length >= 8 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47;
      // 1.3.307: an empty (one-colour) picture packs into a few kilobytes. Some TVs give that
      // for the default screen (seregali, TCL BeyondTV4: «просто чёрный фон»): each screen the TV
      // names is tried and the fullest picture kept.
      if (!ok(png) || png.length < 40000) {
        final ids = RegExp(r'Display (\d{4,})').allMatches(await adb.shell('dumpsys SurfaceFlinger --display-id 2>/dev/null'))
            .map((m) => m.group(1)!).toSet();
        for (final id in ids.take(4)) {
          try {
            final p = await adb.execOut('screencap -d $id -p', timeout: const Duration(seconds: 20));
            if (ok(p) && (!ok(png) || p.length > png.length)) png = p;
          } catch (_) {}
        }
        AppLog.error('screenshot', 'small picture, ${ids.length} screens tried, ${png.length} bytes kept');
      }
      if (!ok(png)) {
        throw AdbException(tr('Телевизор не дал сделать снимок экрана.'));
      }
      return png;
    } finally {
      adb.close();
    }
  }

  static const _sleepPid = '/data/local/tmp/tvcleanzer_sleep';

  /// Starts [job] apart from this connection and answers «runs» once it is up; otherwise what the
  /// TV says about it, for the report.
  static String sleepStart(String job) => "trap '' HUP; "
      'if command -v setsid >/dev/null 2>&1; then setsid sh -c ${_sq(job)} '
      '>/dev/null 2>&1 < /dev/null & else nohup sh -c ${_sq(job)} >/dev/null 2>&1 < /dev/null & fi; '
      'for i in 1 2 3 4 5; do sleep 1; [ -f $_sleepPid ] && kill -0 \$(cat $_sleepPid) 2>/dev/null && echo runs && exit 0; done; '
      'echo no; ls -l $_sleepPid 2>&1; ls -ld /data/local/tmp 2>&1; id 2>&1; command -v setsid nohup 2>&1';

  /// Puts the TV to sleep in [minutes] (a shell timer on the TV itself: works with the phone
  /// away). 0 cancels.
  Future<void> sleepTimer(TvDevice device, int minutes) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      await adb.shell('[ -f $_sleepPid ] && kill \$(cat $_sleepPid) 2>/dev/null; rm -f $_sleepPid');
      if (minutes <= 0) {
        await SleepClock.set(device.id, 0);
        return;
      }
      // its own session: survives the end of this ADB connection
      final job = "echo \$\$ > $_sleepPid; sleep ${minutes * 60}; rm -f $_sleepPid; input keyevent 223; "
          // 1.3.373: some boxes stay awake after Sleep (Shield, Руслан Кербала): then Power, once
          "sleep 6; dumpsys power | grep -q 'mWakefulness=Awake' && input keyevent 26";
      // 1.3.380: HUP ignored from the first line, and the shell stays until the timer is up. The
      // shell used to end at once, and where it runs in a terminal (PTY) its end hung up the child
      // before setsid took hold: no timer, silently (Shield, 02.01.2027; in a test 0 of 40 starts).
      // The same command typed in a terminal app worked, because that shell stays open.
      final up = await adb.shell(sleepStart(job), timeout: const Duration(seconds: 20));
      if (!up.contains('runs')) {
        // 1.3.374: no countdown for a timer that is not there
        AppLog.error('sleep timer', 'not running on the TV: ${up.trim().replaceAll(RegExp(r'\s+'), ' ')}');
        await SleepClock.set(device.id, 0);
        throw AdbException(tr('Не получилось. Пришлите отчёт через «Помощь».'));
      }
      await SleepClock.set(device.id, minutes);
    } finally {
      adb.close();
    }
  }

  /// Fully uninstall an app the owner installed.
  Future<bool> uninstallApp(TvDevice device, String pkg) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      return (await adb.shell('pm uninstall $pkg')).contains('Success');
    } finally {
      adb.close();
    }
  }

  /// A zip entry's bytes without the per-byte copy (List<int>.from on a 100 MB split took
  /// 8 bytes per byte on the phone).
  static Uint8List _bytesOf(List<int> b) => b is Uint8List ? b : Uint8List.fromList(b);

  /// APKs inside a file: a plain .apk, or the split APKs of an .apks / .xapk
  /// / .apkm bundle (a zip). Throws [AdbException] when there are none.
  static List<(String, Uint8List)> apksIn(String fileName, Uint8List data) {
    final isZip = data.length > 4 && data[0] == 0x50 && data[1] == 0x4B;
    if (!isZip) throw AdbException(tr('Это не файл приложения Android (.apk).'));
    final zip = ZipDecoder().decodeBytes(data);
    // A plain APK is a zip with AndroidManifest.xml at the root.
    if (zip.files.any((f) => f.name == 'AndroidManifest.xml')) return [(fileName, data)];
    final apks = [
      for (final f in zip.files)
        if (f.isFile && f.name.toLowerCase().endsWith('.apk') && !f.name.contains('/'))
          (f.name, _bytesOf(f.content)),
    ];
    if (apks.isEmpty) throw AdbException(tr('В этом файле нет приложения Android (.apk).'));
    // base.apk first: some firmwares want it before the splits.
    apks.sort((a, b) => (a.$1 == 'base.apk' ? 0 : 1).compareTo(b.$1 == 'base.apk' ? 0 : 1));
    return apks;
  }

  /// Which of [pkgs] is installed on the TV (the first one found), or null.
  Future<String?> installedOf(TvDevice device, List<String> pkgs) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      for (final p in pkgs) {
        if (!_pkgName.hasMatch(p)) continue;
        if ((await adb.shell('pm path $p 2>/dev/null')).contains('package:')) return p;
      }
      return null;
    } finally {
      adb.close();
    }
  }

  /// Hands [link] to [pkg] on the TV as «open this» (1.3.216, the partner VPN: Happ takes its
  /// subscription and its routing profile this way). The link is a secret — it is never logged,
  /// and an error carries the TV's answer only. [link] must not contain a single quote.
  Future<void> viewLinkIn(TvDevice device, String pkg, String link) async {
    if (!_pkgName.hasMatch(pkg) || link.contains("'")) throw AdbException('bad link');
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    String out;
    try {
      await adb.connect();
      out = await adb.shell("am start -a android.intent.action.VIEW -d '$link' $pkg 2>&1",
          timeout: const Duration(seconds: 25));
    } on AdbException catch (e) {
      // the message of a timed-out command quotes the command, link and all
      throw AdbException(e.message.contains('am start') ? 'TV did not answer in time' : e.message);
    } finally {
      adb.close();
    }
    final bad = RegExp(r'^(Error|Exception|java\.)[^\n]*', multiLine: true).firstMatch(out)?.group(0);
    if (bad != null) throw AdbException(bad.replaceAll(link, '…'));
  }

  /// Install an APK (or an .apks/.xapk bundle) from the phone on the TV.
  /// Returns the installed package name when the TV reports it, else ''.
  Future<String> installApk(TvDevice device, String fileName, Uint8List data,
      {void Function(String step)? onStep}) async {
    final apks = apksIn(fileName, data);
    final before = <String>{};
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      before.addAll(_parsePackageList(await adb.shell('pm list packages -3')));
      const t = Duration(minutes: 5);
      final total = apks.fold<int>(0, (s, a) => s + a.$2.length);
      final mb = (total / 1048576).toStringAsFixed(1);
      // Big files take a while over Wi-Fi: show how far it got, then that the TV is installing.
      var base = 0;
      void progress(int sent) {
        final pct = ((base + sent) * 100 / total).floor().clamp(0, 100);
        onStep?.call(base + sent >= total
            ? tr('Устанавливаем на телевизоре… Большие приложения ставятся до нескольких минут.')
            : tr('Отправляем на телевизор: {0}% из {1} МБ. Не блокируйте телефон.', [pct, mb]));
      }
      onStep?.call(tr('Отправляем на телевизор: {0}% из {1} МБ. Не блокируйте телефон.', [0, mb]));
      String res;
      if (apks.length == 1) {
        res = await _installOne(adb, apks.first.$2, t, onProgress: progress);
      } else {
        final created = await adb.shell('cmd package install-create -r -t -S $total');
        final id = RegExp(r'\[(\d+)\]').firstMatch(created)?.group(1);
        if (id == null) throw AdbException(_installError(created));
        for (final (name, bytes) in apks) {
          final w = await adb.execWithInput(
              'cmd package install-write -S ${bytes.length} $id ${name.replaceAll(RegExp(r'[^\w.-]'), '_')} -', bytes,
              timeout: t, onProgress: progress);
          base += bytes.length;
          if (!w.contains('Success')) {
            await adb.shell('cmd package install-abandon $id');
            throw AdbException(_installError(w));
          }
        }
        onStep?.call(tr('Устанавливаем на телевизоре… Большие приложения ставятся до нескольких минут.'));
        res = await adb.shell('cmd package install-commit $id', timeout: const Duration(minutes: 10));
      }
      if (!res.contains('Success')) throw AdbException(_installError(res));
      final after = _parsePackageList(await adb.shell('pm list packages -3')).toSet();
      final added = after.difference(before);
      return added.length == 1 ? added.first : '';
    } finally {
      adb.close();
    }
  }

  /// One APK: streamed straight into the package manager; when the TV refuses that
  /// (some firmwares: "-116: Failed to prepare for install"), the old way, like
  /// `adb install` on a computer: copy to /data/local/tmp, then `pm install` the file.
  static const _lowReserve = 50 * 1024 * 1024;

  /// 1.3.352: Android refuses every install once the free room is under its own reserve (5 % of
  /// /data, up to 500 MB), however small the app. An R69-1 box (3.8 GB of /data, 137 MB free, the
  /// reserve 192 MB, 27.12.2026) could not take a 13 MB launcher update. Where the app itself fits,
  /// the reserve goes down to 50 MB for this one install and is put back as it was.
  Future<String> _installOne(AdbClient adb, Uint8List apk, Duration t,
      {String flags = '-r -t', void Function(int sent)? onProgress}) async {
    final res = await _installRaw(adb, apk, t, flags: flags, onProgress: onProgress);
    if (!res.contains('INSUFFICIENT_STORAGE')) return res;
    final space = await _dataSpace(adb);
    if (space == null || space.free < apk.length * 3 + _lowReserve) return res;
    if (await _storageReserve(adb, space.total) <= _lowReserve) return res;
    const key = 'sys_storage_threshold_max_bytes';
    final was = (await adb.shell('settings get global $key')).trim();
    AppLog.error('install', 'room: Android\'s reserve down to 50 MB for this install (it was $was)');
    try {
      await adb.shell('settings put global $key $_lowReserve');
      return await _installRaw(adb, apk, t, flags: flags, onProgress: onProgress);
    } finally {
      try {
        await adb.shell(int.tryParse(was) == null ? 'settings delete global $key' : 'settings put global $key $was');
      } catch (e) {
        AppLog.error('install', 'reserve not put back: $e');
      }
    }
  }

  Future<String> _installRaw(AdbClient adb, Uint8List apk, Duration t,
      {String flags = '-r -t', void Function(int sent)? onProgress}) async {
    await _wifiGuard(adb);
    final res = await adb.execWithInput('cmd package install $flags -S ${apk.length}', apk,
        timeout: t, answerTimeout: const Duration(minutes: 10), onProgress: onProgress);
    if (res.contains('Success') || _definite.hasMatch(res)) return res;
    const tmp = '/data/local/tmp/tvcleanzer_install.apk';
    try {
      try {
        await adb.execIn('cat > $tmp', apk, timeout: t, onProgress: onProgress);
      } on AdbException catch (e) {
        // 1.3.322: the first way's answer went with it (a Haier Android TV DVB, Android 11: twelve
        // «closed the upload early» and not a word on why the package manager said no) — and
        // how full the TV is, the usual reason a copy is cut off
        final free = await adb.shell('df /data 2>/dev/null | tail -1').catchError((_) => '');
        throw AdbException('${e.message}\nfirst way: ${res.trim()}\ndata: ${free.trim()}');
      }
      // 1.3.211: Android 5 has no `wc` (nor `cmd`): the size came back as nothing, the copy was
      // taken for broken and the install gave up with «/system/bin/sh: cmd: not found» (a Philips
      // of 2017). Asked the other ways too; a size nobody can tell does not stop the install.
      int? size = int.tryParse((await adb.shell('wc -c < $tmp 2>/dev/null')).trim().split(RegExp(r'\s+')).first);
      size ??= int.tryParse((await adb.shell('stat -c %s $tmp 2>/dev/null')).trim());
      if (size == null) {
        final ls = (await adb.shell('ls -l $tmp 2>/dev/null')).trim().split(RegExp(r'\s+'));
        size = ls.map(int.tryParse).whereType<int>().where((n) => n == apk.length).firstOrNull;
        if (size == null && ls.length < 4) return res; // no such file: the copy did not arrive
        size ??= apk.length;
      }
      if (size != apk.length) return res;
      final viaFile = await adb.shell('pm install $flags $tmp', timeout: const Duration(minutes: 10));
      // the answer that matters first: `cmd: not found` said nothing about why the file failed
      return viaFile.contains('Success') ? viaFile : (res.contains('not found') ? viaFile : '$res\n$viaFile');
    } finally {
      await adb.shell('rm -f $tmp');
    }
  }

  /// 1.3.344: a TV that loses its Wi-Fi during an install gets it back by itself. A TCL Smart TV
  /// Pro (Android 11, 2 GB) dropped off the network every time the launcher was updated: the Wi-Fi
  /// stood at «Сохранено» until the owner switched it off and on (Евгений: «помогает без
  /// перезагрузки»), and nothing crashed (dropbox empty). Nothing of ours touches the Wi-Fi; the
  /// copy and the install load a weak TV enough to lose the access point, and Android 11 does not
  /// come back to it. So before an install over Wi-Fi a small watcher starts on the TV, apart from
  /// the ADB connection (that one is gone with the network): for two minutes, if the Wi-Fi has no
  /// address for 25 s, it switches the Wi-Fi off and on once, as the owner did. A TV on Ethernet,
  /// or one that keeps its Wi-Fi, never sees it act. What it did stays in /data/local/tmp for the
  /// next report.
  Future<void> _wifiGuard(AdbClient adb) async {
    try {
      const up = 'ip -4 addr 2>/dev/null | grep -q "inet .*wlan"';
      const kick = '(svc wifi disable || cmd wifi set-wifi-enabled disabled) >/dev/null 2>&1; sleep 3; '
          '(svc wifi enable || cmd wifi set-wifi-enabled enabled) >/dev/null 2>&1';
      const log = '/data/local/tmp/tvcleanzer_wifiguard.log';
      final out = await adb.shell("trap '' HUP; "
          'if $up; then '
          'nohup sh -c \'i=0; while [ \$i -lt 12 ]; do sleep 10; i=\$((i+1)); $up && continue; sleep 15; '
          '$up && continue; $kick; echo "\$(date) wifi lost during an install, switched off and on" >> $log; exit; done\' '
          '>/dev/null 2>&1 & echo TVC_GUARD; fi');
      if (out.contains('TVC_GUARD')) AppLog.error('wifi guard', 'on for this install');
    } catch (_) {}
  }

  /// Answers that the second way would not change.
  static final _definite = RegExp(
      'UPDATE_INCOMPATIBLE|NO_MATCHING_ABIS|OLDER_SDK|VERSION_DOWNGRADE|INSUFFICIENT_STORAGE|INVALID_APK|PARSE_FAILED');

  /// `install -r` failed in a way only removing the old copy fixes: another signing key, or a
  /// copy kept for no user (`pm uninstall --user 0` left it half there).
  static bool needsCleanReinstall(String res) => RegExp(
          r'UPDATE_INCOMPATIBLE|INSTALL_FAILED_DUPLICATE_PERMISSION|INSTALL_FAILED_ALREADY_EXISTS|'
          r'INSTALL_FAILED_SHARED_USER_INCOMPATIBLE|signatures do not match|INCONSISTENT_CERTIFICATES')
      .hasMatch(res);

  static String _installError(String out, {bool launcher = false}) {
    final o = out.trim();
    if (launcher && o.contains('VERSION_DOWNGRADE')) {
      return tr('На телевизоре лаунчер новее, чем в этом приложении. Обновите TVCleanzer на телефоне.');
    }
    // 1.3.259: a box whose firmware refuses every other launcher — both ways end in «-116: Failed
    // to prepare for install» while ordinary apps install (Yusup, «oppen» Amlogic on Android 11
    // passing itself off as «Google»: Projectivy refused the same way)
    if (launcher && o.contains('Failed to prepare for install')) {
      return tr('Прошивка этого телевизора не даёт ставить сторонние лаунчеры (ошибка -116). Очистка, пульт и установка приложений работают.');
    }
    if (launcher && needsCleanReinstall(o)) {
      return tr('Старый лаунчер не удалось заменить: {0}. Пришлите отчёт через «?».', [_installReason(o)]);
    }
    if (o.contains('UPDATE_INCOMPATIBLE')) {
      return tr('На телевизоре уже стоит это приложение с другой подписью. Удалите его в списке ниже и установите снова.');
    }
    if (o.contains('NO_MATCHING_ABIS')) {
      return tr('Эта сборка не подходит для процессора телевизора. Скачайте версию armeabi-v7a (или universal).');
    }
    if (o.contains('OLDER_SDK')) return tr('Приложению нужна более новая версия Android, чем на телевизоре.');
    if (o.contains('VERSION_DOWNGRADE')) {
      return tr('На телевизоре уже стоит более новая версия. Удалите её в списке ниже, если нужна именно эта.');
    }
    // 1.3.260: «Requested internal only, but not enough space» (KIVI, Android 11) is the same
    if (o.contains('INSUFFICIENT_STORAGE') || o.contains('not enough space')) {
      AppLog.error('install', 'the TV said: ${_installReason(o)}'); // 1.3.334: its own words in the report
      return tr('На телевизоре не хватает места. Сначала сделайте очистку.');
    }
    if (o.contains('INVALID_APK') || o.contains('PARSE_FAILED')) return tr('Файл повреждён или это не приложение Android.');
    return tr('Установка не удалась: {0}', [_installReason(o)]);
  }

  /// The line that says why: «Failure [...]», else the exception line. A Java stack trace ends
  /// with «... 13 more», which is all a MiTV-MOOQ1 report showed.
  static String _installReason(String o) {
    final lines = o.split('\n').map((l) => l.trim()).where((l) => l.isNotEmpty).toList();
    if (lines.isEmpty) return '—';
    // 1.3.259: both tries when both failed — the stream («-116: Failed to prepare for install»
    // on a Google TV) and the file way after it; only the first one was shown
    final fails = <String>[];
    for (final l in lines) {
      if ((l.contains('Failure') || l.contains('INSTALL_FAILED')) && !fails.contains(l)) fails.add(l);
    }
    if (fails.isNotEmpty) return fails.join(' · ');
    // 1.3.258: «Exception occurred while executing 'install':» is only the header — the reason is
    // the line after it, and the report showed nothing else (Денис, Haier A11: 1.65 → 2.25 refused
    // three times with just that header).
    for (final l in lines) {
      if (l.startsWith('Exception occurred while executing')) continue;
      if (!l.startsWith('at ') && !l.startsWith('...') && RegExp(r'Exception|Error').hasMatch(l)) {
        return l.length > 200 ? l.substring(0, 200) : l;
      }
    }
    return lines.last;
  }

  // ── TV language and keyboard ─────────────────────────────────────────────────

  /// The TV's keyboards: every input method it has (`ime list -a -s`), the switched-on ones
  /// and the one in use. After a reset a Chinese Xiaomi typed only Chinese in every search
  /// (MFTR0): the seller's keyboard was still there, just not chosen.
  Future<({List<String> all, Set<String> enabled, String current})> keyboards(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      List<String> ids(String out) =>
          out.split('\n').map((l) => l.trim()).where(_component.hasMatch).toList();
      final all = ids(await adb.shell('ime list -a -s 2>/dev/null'));
      final enabled = ids(await adb.shell('ime list -s 2>/dev/null')).toSet();
      final current = (await adb.shell('settings get secure default_input_method')).trim();
      for (final e in [...enabled, if (_component.hasMatch(current)) current]) {
        if (!all.contains(e)) all.add(e);
      }
      return (all: all, enabled: enabled, current: current);
    } finally {
      adb.close();
    }
  }

  /// Makes [id] the TV's keyboard (switched on first). True when the TV reads it back.
  Future<bool> setKeyboard(TvDevice device, String id) async {
    if (!_component.hasMatch(id)) return false;
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final pkg = id.split('/').first;
      final out = await adb.shell('pm enable $pkg >/dev/null 2>&1; ime enable $id 2>&1; ime set $id 2>&1');
      final now = (await adb.shell('settings get secure default_input_method')).trim();
      if (now != id) AppLog.error('keyboard', '$id: ${out.trim()} (now $now)');
      return now == id;
    } finally {
      adb.close();
    }
  }

  /// A readable name for a keyboard id; the package name when we don't know it.
  static String keyboardName(String id) {
    final p = id.split('/').first;
    if (p == 'com.google.android.leanback.ime') return tr('Клавиатура Android TV (Leanback)');
    if (p == 'com.google.android.inputmethod.latin') return 'Gboard';
    if (p == 'com.android.inputmethod.latin') return tr('Клавиатура Android');
    if (p.contains('sogou')) return tr('Sogou (китайская)');
    if (p.contains('baidu')) return tr('Baidu (китайская)');
    if (p.contains('pinyin') || p.contains('iflytek')) return tr('Китайская клавиатура');
    if (p.contains('yandex')) return tr('Яндекс Клавиатура');
    if (p.contains('swiftkey')) return 'SwiftKey';
    if (p.contains('tvcleanzer')) return 'TVCleanzer';
    return p;
  }

  /// The TV's system language tag ("ru-RU"), or '' when it says nothing.
  Future<String> tvLocale(TvDevice device) async {
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      return localeFrom(await adb.shell(
          'getprop persist.sys.locale; settings get system system_locales; getprop ro.product.locale'));
    } finally {
      adb.close();
    }
  }

  /// The first real language tag in [out] (lines of getprop / settings; "null" skipped).
  static String localeFrom(String out) {
    for (final l in out.split('\n')) {
      final t = l.trim().split(',').first.trim();
      if (RegExp(r'^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$').hasMatch(t)) return t;
    }
    return '';
  }

  /// Changes the TV's system language to [tag] ("ru-RU") through our launcher (0.59+): Android
  /// lets an app do it once ADB grants CHANGE_CONFIGURATION. Returns '' when done, else why not.
  Future<String> setTvLocale(TvDevice device, String tag) async {
    if (!RegExp(r'^[a-z]{2,3}(-[A-Z]{2})?$').hasMatch(tag)) return 'bad tag';
    final adb = AdbClient.open(host: device.ipAddress, port: device.port);
    try {
      await adb.connect();
      final v = await adb.shell('dumpsys package $launcherPkg | grep -m1 versionCode');
      final code = int.tryParse(RegExp(r'versionCode=(\d+)').firstMatch(v)?.group(1) ?? '') ?? 0;
      if (code < 59) {
        return tr('Нужен TVCleanzer Launcher 0.59 или новее: установите или обновите его на вкладке «Лаунчер».');
      }
      final g = await adb.shell('pm grant $launcherPkg android.permission.CHANGE_CONFIGURATION 2>&1');
      if (g.trim().isNotEmpty) AppLog.error('locale grant', g.trim());
      final out = await adb.shell('am broadcast -n $launcherPkg/.ConfigReceiver '
          '-a com.tvcleanzer.launcher.APPLY --es locale $tag 2>&1');
      final data = RegExp(r'data="([^"]*)"').firstMatch(out)?.group(1) ?? out.trim();
      await Future<void>.delayed(const Duration(seconds: 2));
      final now = localeFrom(await adb.shell('getprop persist.sys.locale; settings get system system_locales'));
      if (data == 'ok' || now.split('-').first == tag.split('-').first) return '';
      AppLog.error('locale $tag', '$data (now ${now.isEmpty ? '-' : now})');
      return tr('Телевизор не дал сменить язык: {0}', [data.isEmpty ? '—' : data]);
    } finally {
      adb.close();
    }
  }

  // ── Package DB ───────────────────────────────────────────────────────────────

  /// Forget the cached database (after PackageDb.refresh found a newer one).
  static void resetDb() => _db = null;

  static Future<Map<String, _Entry>> _loadDb() async {
    if (_db != null) return _db!;

    final list = await PackageDb.load();
    _db = {};
    for (final m in list) {
      final name = m['packageName'] as String? ?? '';
      if (name.isEmpty) continue;
      _db![name] = _Entry(
        label:   m['label']   as String? ?? '',
        verdict: _parseVerdict(m['verdict'] as String? ?? 'keep'),
        reason:  m['reason']  as String? ?? '',
        sizeMb:  (m['sizeMb'] as num?)?.toInt() ?? 0,
        on: {
          if (m['on'] is Map)
            for (final e in (m['on'] as Map).entries) '${e.key}': _parseVerdict('${e.value}'),
        },
        reasonOn: {
          if (m['reasonOn'] is Map)
            for (final e in (m['reasonOn'] as Map).entries) '${e.key}': '${e.value}',
        },
      );
    }
    return _db!;
  }

  /// The verdict of a database entry on this TV: the one written for its model, brand or
  /// platform ([on], the most exact scope wins), else the entry's plain verdict.
  static PackageVerdict verdictFor(PackageVerdict plain, Map<String, PackageVerdict> on, TvProfile tv) =>
      TvScope.pick(on, tv) ?? plain;

  static PackageVerdict parseVerdict(String v) => _parseVerdict(v);

  static PackageVerdict _parseVerdict(String v) => switch (v) {
    'remove'  => PackageVerdict.remove,
    'caution' => PackageVerdict.caution,
    'system'  => PackageVerdict.system,
    _         => PackageVerdict.keep,
  };

  static List<String> _parsePackageList(String raw) =>
      raw.split('\n')
          .map((l) => l.trim())
          .where((l) => l.startsWith('package:'))
          .map((l) => l.substring('package:'.length).trim())
          .where((s) => s.isNotEmpty)
          .toList();
}
