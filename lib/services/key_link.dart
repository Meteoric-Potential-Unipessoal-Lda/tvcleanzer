import 'dart:async';
import 'dart:convert';

import 'adb_client.dart';
import 'app_log.dart';

/// 1.3.363: the remote's ordinary keys without the start of a tool on the TV for each of them
/// (berger, TCL; Дмитрий Катунин, MiTV-MOSR1: the remote lags behind, «в режиме геймпада
/// задержки нет»). The same PadServer as the gamepad's, but run from the launcher that is
/// already on the TV: nothing is copied there. Each press is «d», «u» and «p», and the TV's
/// answer to «p» says that it was made; without the answer the remote sends it the old way.
///
/// Needs launcher 3.24+ («ok 2»). It ends by itself on the TV after 90 seconds without a key.
class KeyLink {
  KeyLink(Stream<List<int>> data, this._write, this._shut, {this.wait = const Duration(seconds: 2)}) {
    var rest = '';
    data.listen((b) {
      rest += utf8.decode(b, allowMalformed: true);
      while (rest.contains('\n')) {
        final i = rest.indexOf('\n');
        final l = rest.substring(0, i).trim();
        rest = rest.substring(i + 1);
        if (l == 'ok 2') {
          if (!_ready.isCompleted) _ready.complete(true);
        } else if (l == 'p') {
          if (_asked.isNotEmpty) _asked.removeAt(0).complete(true);
        } else if (l.startsWith('f ')) {
          AppLog.error('remote keys TV', l);
          close(); // the TV refuses to press: the old way, this press too
        } else if (l.isNotEmpty) {
          if (!_ready.isCompleted) _ready.complete(false);
          AppLog.error('remote keys TV', l);
        }
      }
    }, onError: (_) {}, onDone: close);
  }

  static const _main = 'com.tvcleanzer.launcher.PadServer';

  final Future<void> Function(List<int> bytes) _write;
  final void Function() _shut;
  final Duration wait;
  final _ready = Completer<bool>();
  final _asked = <Completer<bool>>[];
  bool _open = true;

  bool get isOpen => _open;
  int get waiting => _asked.length;
  Future<bool> get ready => _ready.future;

  /// Null where it cannot be had (no launcher, an old one, the TV does not answer).
  static Future<KeyLink?> open(String host, int? port) async {
    AdbClient? c;
    KeyLink? k;
    try {
      c = port == null ? AdbClient.open(host: host) : AdbClient.open(host: host, port: port);
      await c.connect().timeout(const Duration(seconds: 6));
      final s = await c.openStream(
          'exec:CLASSPATH=\$(pm path com.tvcleanzer.launcher | head -n 1 | cut -d: -f2) app_process / $_main keys 2>&1');
      final cl = c;
      k = KeyLink(s.data, s.write, () {
        s.close();
        cl.close();
      });
      if (await k.ready.timeout(const Duration(seconds: 10), onTimeout: () => false)) return k;
      k.close();
      return null;
    } catch (e) {
      AppLog.error('remote keys', e);
      k?.close();
      c?.close();
      return null;
    }
  }

  /// One press. True when the TV made it; false when it has to be sent another way.
  Future<bool> tap(int code) {
    if (!_open) return Future.value(false);
    final a = Completer<bool>();
    _asked.add(a);
    _write(utf8.encode('d $code 257\nu $code 257\np\n')).catchError((_) => close());
    Timer(wait, () {
      if (!a.isCompleted) close();
    });
    return a.future;
  }

  void close() {
    if (!_open) return;
    _open = false;
    if (!_ready.isCompleted) _ready.complete(false);
    final left = List.of(_asked);
    _asked.clear();
    for (final a in left) {
      a.complete(false);
    }
    try {
      _shut();
    } catch (_) {}
  }
}
