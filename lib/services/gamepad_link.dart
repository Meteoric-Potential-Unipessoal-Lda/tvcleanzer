import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import 'adb_client.dart';
import 'app_log.dart';

/// 1.3.342: the phone as a gamepad for the TV (Alexey Gavr: «добавить в пульт ещё геймпад», for
/// a RetroArch build on a TCL).
///
/// `input keyevent` can only tap, slowly, one key at a time; games want a button held, two at
/// once, and no delay. So the launcher APK (inside the app anyway) is copied to the TV once and
/// its PadServer runs there as the shell user over one long ADB `exec:` stream: every press and
/// every release is a line on it («d 19 257», «u 19 257»), injected at once on the TV. Closing
/// the stream ends the process and lets go of anything still held.
class GamepadLink {
  static const _apk = '/data/local/tmp/tvc_pad.apk';
  static const _main = 'com.tvcleanzer.launcher.PadServer';

  AdbStream? _s;
  final _held = <int>{};

  /// The TV dropped the stream (Wi-Fi, the TV asleep).
  void Function()? onLost;

  bool get isOpen => _s != null && !_s!.isClosed;

  /// Null when ready, else what to tell the owner.
  Future<String?> open(TvDevice tv) async {
    close();
    try {
      final data = (await rootBundle.load('assets/launcher/tvcleanzer-launcher.apk')).buffer.asUint8List();
      final up = AdbClient.open(host: tv.ipAddress, port: tv.port);
      try {
        await up.connect();
        Future<int?> size() async =>
            int.tryParse((await up.shell('(wc -c < $_apk) 2>/dev/null')).trim().split(RegExp(r'\s+')).first);
        if (await size() != data.length) {
          await up.execIn('cat > $_apk', data);
          if (await size() != data.length) {
            AppLog.error('gamepad', 'the copy did not arrive whole');
            return tr('Геймпад не дошёл до телевизора целиком. Попробуйте ещё раз.');
          }
        }
      } finally {
        up.close();
      }
      // a client of its own: the stream reads every message of its connection
      final c = AdbClient.open(host: tv.ipAddress, port: tv.port);
      await c.connect();
      final s = await c.openStream('exec:CLASSPATH=$_apk app_process / $_main 2>&1');
      _s = s;
      final ready = Completer<String>();
      var rest = '';
      s.data.listen((b) {
        rest += utf8.decode(b, allowMalformed: true);
        while (rest.contains('\n')) {
          final i = rest.indexOf('\n');
          final l = rest.substring(0, i).trim();
          rest = rest.substring(i + 1);
          if (!ready.isCompleted && (l.startsWith('ok') || l.startsWith('e '))) {
            ready.complete(l);
          } else if (l.isNotEmpty) {
            AppLog.error('gamepad TV', l);
          }
        }
      }, onError: (_) {}, onDone: () {
        if (!ready.isCompleted) ready.complete('closed ${rest.trim()}');
        if (_s == s) {
          _s = null;
          _held.clear();
          onLost?.call();
        }
      });
      final l = await ready.future.timeout(const Duration(seconds: 10), onTimeout: () => 'timeout');
      AppLog.error('gamepad', l);
      if (!l.startsWith('ok')) {
        close();
        return tr('Телевизор не запустил геймпад. Попробуйте ещё раз.');
      }
      return null;
    } catch (e) {
      AppLog.error('gamepad', e);
      close();
      return tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
  }

  void down(int code, int source) {
    if (_held.add(code)) _send('d $code $source');
  }

  void up(int code, int source) {
    if (_held.remove(code)) _send('u $code $source');
  }

  void _send(String l) {
    final s = _s;
    if (s == null || s.isClosed) return;
    s.write(utf8.encode('$l\n')).catchError((_) {});
  }

  void close() {
    final s = _s;
    _s = null;
    _held.clear();
    if (s == null) return;
    if (!s.isClosed) {
      s.write(utf8.encode('q\n')).catchError((_) {}).whenComplete(s.close);
    }
  }
}
