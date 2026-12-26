import 'package:flutter/services.dart';

import '../models/tv_device.dart';
import 'adb_client.dart';
import 'app_log.dart';

/// What the TV says about its language and time.
class TvSysState {
  final String locale; // ru-RU
  final String timeZone; // Europe/Moscow
  final bool autoTime;
  final bool autoZone;
  final String ntp; // empty: the firmware's own
  final String now; // 26.12 17:40 on the TV
  const TvSysState(this.locale, this.timeZone, this.autoTime, this.autoZone, this.ntp, this.now);
}

/// 1.3.346: «Язык и время телевизора» — the system language, the time zone and the time server,
/// for TVs and projectors whose own settings don't offer them (Garchi, XGIMI: «язык… можно было
/// выбрать или китайский или максимум английский… часовой пояс +8… через adb удалось»).
///
/// The language and the zone are changed by the launcher APK's SysTool, run on the TV as the shell
/// user (app_process): the shell may change the configuration and the zone, an app may not. The
/// time server is a global setting the shell writes itself.
class TvSystem {
  static const _apk = '/data/local/tmp/tvc_pad.apk';
  static const _tool = 'com.tvcleanzer.launcher.SysTool';

  static Future<T> _with<T>(TvDevice tv, Future<T> Function(AdbClient) f) async {
    final adb = AdbClient.open(host: tv.ipAddress, port: tv.port);
    try {
      await adb.connect();
      return await f(adb);
    } finally {
      adb.close();
    }
  }

  static Future<TvSysState> read(TvDevice tv) => _with(tv, (adb) async {
        final out = await adb.shell('echo "L=\$(getprop persist.sys.locale)"; echo "SL=\$(settings get system system_locales)"; '
            'echo "T=\$(getprop persist.sys.timezone)"; echo "AT=\$(settings get global auto_time)"; '
            'echo "AZ=\$(settings get global auto_time_zone)"; echo "N=\$(settings get global ntp_server)"; '
            'echo "D=\$(date "+%d.%m %H:%M")"');
        final m = <String, String>{};
        for (final l in out.split('\n')) {
          final i = l.indexOf('=');
          if (i > 0) m[l.substring(0, i).trim()] = l.substring(i + 1).trim();
        }
        String v(String k) => (m[k] == null || m[k] == 'null') ? '' : m[k]!;
        var loc = v('L');
        if (loc.isEmpty) loc = v('SL').split(',').first;
        return TvSysState(loc, v('T'), v('AT') != '0', v('AZ') == '1', v('N'), v('D'));
      });

  /// The launcher APK, the tool's home, copied to the TV once (the gamepad uses the same copy).
  static Future<bool> _ensureTool(AdbClient adb) async {
    final data = (await rootBundle.load('assets/launcher/tvcleanzer-launcher.apk')).buffer.asUint8List();
    Future<int?> size() async =>
        int.tryParse((await adb.shell('(wc -c < $_apk) 2>/dev/null')).trim().split(RegExp(r'\s+')).first);
    if (await size() == data.length) return true;
    await adb.execIn('cat > $_apk', data);
    return await size() == data.length;
  }

  static Future<String> _run(AdbClient adb, String args) async {
    if (!await _ensureTool(adb)) return 'e copy';
    final out = (await adb.shell('CLASSPATH=$_apk app_process / $_tool $args 2>&1', timeout: const Duration(seconds: 40))).trim();
    final last = out.split('\n').map((s) => s.trim()).lastWhere((s) => s.startsWith('ok') || s.startsWith('e '), orElse: () => out);
    AppLog.error('tv system', '$args: ${last.length > 200 ? last.substring(0, 200) : last}');
    return last;
  }

  /// Null when done, else what went wrong (for the owner).
  static Future<String?> setLocale(TvDevice tv, String tag) => _with(tv, (adb) async {
        final r = await _run(adb, 'locale $tag');
        // kept in the settings too: some firmwares read it from there at boot
        await adb.shell('settings put system system_locales $tag 2>/dev/null');
        if (r.startsWith('ok')) return null;
        await adb.shell('setprop persist.sys.locale $tag 2>/dev/null');
        final now = (await adb.shell('getprop persist.sys.locale')).trim();
        return now == tag ? null : r.replaceFirst('e ', '');
      });

  static Future<String?> setTimeZone(TvDevice tv, String id) => _with(tv, (adb) async {
        await adb.shell('settings put global auto_time_zone 0 2>/dev/null');
        var r = await _run(adb, 'tz $id');
        if (!r.startsWith('ok')) {
          // Android 11+: the detector takes a manual zone from the shell; older: the property
          await adb.shell('cmd time_zone_detector suggest_manual_time_zone --zone_id $id >/dev/null 2>&1; '
              'setprop persist.sys.timezone $id 2>/dev/null');
        }
        final now = (await adb.shell('getprop persist.sys.timezone')).trim();
        return now == id ? null : (r.startsWith('e ') ? r.substring(2) : r);
      });

  /// Empty [host]: back to the firmware's own server.
  static Future<String?> setNtp(TvDevice tv, String host) => _with(tv, (adb) async {
        final h = host.trim();
        if (h.isNotEmpty && !RegExp(r'^[A-Za-z0-9.\-]+$').hasMatch(h)) return 'bad host';
        await adb.shell(h.isEmpty ? 'settings delete global ntp_server' : 'settings put global ntp_server $h');
        await adb.shell('settings put global auto_time 1; '
            'cmd network_time_update_service force_refresh >/dev/null 2>&1; '
            'settings put global auto_time 0; sleep 1; settings put global auto_time 1');
        final now = (await adb.shell('settings get global ntp_server')).trim();
        AppLog.error('tv system', 'ntp ${h.isEmpty ? 'default' : h}: $now');
        return (h.isEmpty ? (now == 'null' || now.isEmpty) : now == h) ? null : 'setting kept $now';
      });
}
