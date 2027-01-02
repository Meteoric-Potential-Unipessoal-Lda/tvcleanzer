import 'dart:async';
import 'dart:io';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../models/tv_device.dart';
import '../services/adb_client.dart';
import '../services/app_log.dart';
import '../services/key_link.dart';
import '../services/no_adb.dart';
import '../services/wake_on_lan.dart';
import 'current_tv.dart';

import '../l10n/l10n.dart';
enum RemoteStatus { idle, connecting, ready, error, needsPair }

/// Non-Latin text needs TVCleanzer Launcher 0.42+ on the TV.
class NeedsLauncher implements Exception {
  const NeedsLauncher();
}

/// What the Power button did.
enum PowerResult { sent, wol, unreachable }

class RemoteState {
  final RemoteStatus status;
  final String? message;

  /// 1.3.158: connected without ADB, and how ([RemoteStatus.ready]); or what can be paired
  /// ([RemoteStatus.needsPair]).
  final AltKind? via;
  const RemoteState(this.status, [this.message, this.via]);
}

/// SharedPreferences for [NoAdb] (loaded once; writes go through at once).
class _PrefsStore implements NoAdbStore {
  _PrefsStore(this.p);
  final SharedPreferences p;
  @override
  String? get(String key) => p.getString(key);
  @override
  Future<void> set(String key, String? value) async {
    if (value == null) {
      await p.remove(key);
    } else {
      await p.setString(key, value);
    }
  }
}

/// Android key codes used by the remote.
class Keys {
  static const up = 19, down = 20, left = 21, right = 22, ok = 23;
  static const back = 4, home = 3, menu = 82;
  static const volUp = 24, volDown = 25, mute = 164, playPause = 85;
  static const power = 26, input = 178, recents = 187, settings = 176;
  static const rewind = 89, forward = 90, prev = 88, next = 87;
  static const paste = 279;
  static const chUp = 166, chDown = 167;
}

/// Keeps one ADB connection open to the current TV and sends key presses
/// over it one after another (ADB shell commands must not overlap).
final remoteProvider =
    StateNotifierProvider<RemoteController, RemoteState>((ref) {
  final c = RemoteController();
  ref.listen<TvDevice?>(currentTvProvider, (prev, next) {
    if (prev?.id != next?.id) c.reset();
  });
  ref.onDispose(c.close);
  return c;
});

class RemoteController extends StateNotifier<RemoteState> {
  RemoteController() : super(const RemoteState(RemoteStatus.idle));

  AdbClient? _client;
  String? _ip;
  Future<void> _chain = Future.value();

  // ── 1.3.158: the remote without ADB (Google's Android TV Remote, or the launcher's Wi-Fi
  // remote), used when ADB does not answer; see services/no_adb.dart ──
  AltLink? _alt;
  String? _altIp;
  Future<bool>? _falling;
  NoAdb? _noAdb;
  final _notices = StreamController<String>.broadcast();

  /// Things to tell the owner while the remote works without ADB (a key the TV can't do so).
  Stream<String> get notices => _notices.stream;

  Future<NoAdb> _no() async => _noAdb ??= NoAdb(_PrefsStore(await SharedPreferences.getInstance()));

  static String _host(String ip) {
    final i = ip.lastIndexOf(':');
    return i < 0 ? ip : ip.substring(0, i);
  }

  /// The link without ADB, when it is open for [ip].
  AltLink? _altFor(String ip) {
    final a = _alt;
    if (a == null || _altIp != ip) return null;
    if (!a.isOpen) {
      _alt = null;
      return null;
    }
    return a;
  }

  // 1.3.161: Google's protocol has no pointer (Haier FF Pro: «кнопки, панель работают, мышь
  // нет»): the launcher's Wi-Fi remote beside it carries the mouse.
  AltLink? _mouseLan;
  String? _mouseLanIp;

  /// The link for the mouse without ADB: the Wi-Fi remote (the main link, or one beside
  /// Google's); null when there is none paired.
  Future<AltLink?> mouseAlt(String ip) async {
    final a = _altFor(ip);
    if (a == null) return null;
    if (a.kind == AltKind.lan) return a;
    final m = _mouseLan;
    if (m != null && m.isOpen && _mouseLanIp == ip) return m;
    try {
      final l = await (await _no()).connectLan(_host(ip));
      if (l != null) _keepMouseLan(ip, l);
      return l;
    } catch (e) {
      AppLog.error('remote', 'mouse lan: $e');
      return null;
    }
  }

  /// Could the launcher's Wi-Fi remote be paired for the mouse (it answers on its port)?
  Future<bool> lanPairable(String ip) async {
    try {
      return await (await _no()).lanOpen(_host(ip));
    } catch (_) {
      return false;
    }
  }

  /// Pairs the launcher's Wi-Fi remote for the mouse beside Google's protocol (the 6 digits on the
  /// TV). Null when paired, else what to tell the owner.
  Future<String?> pairMouse(String ip, Future<String?> Function(int? triesLeft) askCode) async {
    try {
      final l = await (await _no()).pairLan(_host(ip), Platform.isIOS ? 'iPhone' : 'Android', (left) => askCode(left));
      _keepMouseLan(ip, l);
      return null;
    } on LanError catch (e) {
      AppLog.error('remote', 'mouse lan pairing: $e');
      return _lanMessage(e);
    } catch (e) {
      AppLog.error('remote', 'mouse lan pairing: $e');
      return tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
  }

  void _keepMouseLan(String ip, AltLink l) {
    _mouseLan?.close();
    _mouseLan = l;
    _mouseLanIp = ip;
    AppLog.error('remote', 'mouse over the launcher beside ${_alt?.kind.name}');
    l.onBack = (line) => _mouseBack(ip, line, l);
    l.onRefused = (what) {
      if (what == 'mouse') {
        _notices.add(tr('Без отладки эта кнопка работает, когда на ТВ включена служба «TVCleanzer: кнопка Домой» (Настройки → Специальные возможности).'));
      }
    };
  }

  /// What the launcher's mouse sends back over Wi-Fi (1.3.165): a key to press goes through the
  /// link without ADB (Google's when it is there, it presses every key on any Android); a touch
  /// only ADB could make is noted for «?».
  void _mouseBack(String ip, String line, AltLink lan) {
    final p = line.split(' ');
    if (p[0] == 'i') {
      AppLog.error('mouse TV', line.substring(2));
      return;
    }
    final code = p.length > 1 ? int.tryParse(p[1]) : null;
    final via = _altFor(ip) ?? lan;
    if (p[0] == 'k' && code != null) {
      via.key(code);
    } else if (p[0] == 'K' && code != null) {
      via.longKey(code);
    } else if (!_touchNoted) {
      _touchNoted = true;
      AppLog.error('mouse', 'the TV wants a touch only ADB can make: $line');
    }
  }

  bool _touchNoted = false;

  static String? _lanMessage(LanError e) => switch (e.kind) {
        'tries' => tr('Код не подошёл три раза. Попробуйте ещё раз — телевизор покажет новый.'),
        'busy' => tr('Телевизор сейчас подключает другой телефон. Попробуйте через минуту.'),
        'later' => tr('Слишком много неверных кодов. Попробуйте через 10 минут.'),
        _ when e.message == 'cancelled' => null,
        _ => tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.'),
      };

  /// The open link without ADB, for the screen (mouse, hints); null over ADB.
  AltLink? altLink(String ip) => _altFor(ip);

  /// The link without ADB, connecting it when one was paired before (the mouse opening while
  /// ADB does not answer).
  Future<AltLink?> ensureAlt(String ip) async => await _fallback(ip) ? _altFor(ip) : null;

  /// ADB did not answer: connect the way paired before, else say what could be paired.
  /// True when a link without ADB is open now.
  Future<bool> _fallback(String ip) {
    if (_altFor(ip) != null) return Future.value(true);
    return _falling ??= () async {
      try {
        final no = await _no();
        final host = _host(ip);
        final a = await no.connect(host);
        if (a != null) {
          _use(ip, a);
          return true;
        }
        final k = await no.probe(host);
        if (k != null) {
          _set(RemoteState(RemoteStatus.needsPair, null, k));
        }
      } catch (e) {
        AppLog.error('remote', 'no-adb: $e');
      }
      return false;
    }()
        .whenComplete(() => _falling = null);
  }

  void _use(String ip, AltLink a) {
    _alt?.close();
    _alt = a;
    _altIp = ip;
    AppLog.error('remote', 'without ADB: ${a.kind.name}');
    a.onClosed = () {
      if (_alt != a) return;
      _alt = null;
      _set(const RemoteState(RemoteStatus.idle));
    };
    if (a.kind == AltKind.lan) a.onBack = (line) => _mouseBack(ip, line, a);
    a.onRefused = (what) {
      if (what.startsWith('k ') || what == 't' || what == 'mouse') {
        _notices.add(tr('Без отладки эта кнопка работает, когда на ТВ включена служба «TVCleanzer: кнопка Домой» (Настройки → Специальные возможности).'));
      }
    };
    _set(RemoteState(RemoteStatus.ready, null, a.kind));
  }

  /// Pairs without ADB ([kind] from the needsPair state). [askCode] shows the code dialog:
  /// [triesLeft] is null for Google's protocol (6 characters 0-9 A-F), else the tries left for
  /// the launcher's 6 digits. Returns null when paired, else what to tell the owner.
  Future<String?> pair(String ip, AltKind kind, Future<String?> Function(int? triesLeft) askCode) async {
    final no = await _no();
    final host = _host(ip);
    try {
      _set(const RemoteState(RemoteStatus.connecting));
      final a = kind == AltKind.atv
          ? await no.pairAtv(host, () => askCode(null))
          : await no.pairLan(host, Platform.isIOS ? 'iPhone' : 'Android', (left) => askCode(left));
      _use(ip, a);
      return null;
    } on AtvError catch (e) {
      AppLog.error('remote', 'atv pairing: $e');
      _set(RemoteState(RemoteStatus.needsPair, null, kind));
      if (e.message == 'cancelled') return null;
      return e.kind == 'code'
          ? tr('Код не подошёл. Попробуйте ещё раз — телевизор покажет новый.')
          : tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.');
    } on LanError catch (e) {
      AppLog.error('remote', 'lan pairing: $e');
      _set(RemoteState(RemoteStatus.needsPair, null, kind));
      return _lanMessage(e);
    } catch (e) {
      AppLog.error('remote', 'pairing: $e');
      _set(RemoteState(RemoteStatus.needsPair, null, kind));
      return tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
  }

  /// Presses waiting for the TV. They all go, none is dropped: while the TV is
  /// still busy with the previous command they pile up here and then leave
  /// together as one `input keyevent 22 22 22` (one start of the TV's key tool
  /// instead of three — on older TVs each start takes about a second).
  final List<int> _keys = [];
  bool _keysQueued = false;

  /// `cmd input` (Android 12+, no app start on the TV: fast) or the old `input`.
  bool? _cmdInput;

  /// Fire-and-forget key press.
  void key(String ip, int code) {
    final a = _altFor(ip);
    if (a != null) {
      a.key(code);
      return;
    }
    // 1.3.211: Home goes straight to our launcher where it is the home in use. A Home sent over
    // ADB is not seen by the launcher's key service, so on a Google TV whose own home is on it
    // opened Google's home first; the launcher then replaced it, and after a few presses in a row
    // its «someone keeps bringing the stock home back» guard gave up for two minutes (Philips
    // Google TV: «несколько раз нажать „Домой“ в приложении — и остаётся рабочий стол Android»).
    if (code == Keys.home) {
      _enqueue(ip, () => 'if settings get secure enabled_accessibility_services 2>/dev/null | grep -q com.tvcleanzer.launcher; '
          'then am start -n com.tvcleanzer.launcher/.HomeActivity >/dev/null 2>&1 || input keyevent 3; '
          'else input keyevent 3; fi').catchError((_) async {
        if (await _fallback(ip)) _altFor(ip)?.key(code);
      });
      return;
    }
    // 1.3.363: over the open link when nothing else waits its turn, see [KeyLink]
    final f = _fast;
    if (f != null && f.isOpen && _fastIp == ip && _queued == 0 && !_keysQueued) {
      if (f.waiting >= 20) return;
      _fastIdleRestart();
      f.tap(code).then((ok) {
        if (ok) return;
        if (_fast == f) {
          _dropFast();
          _fastFails++;
          AppLog.error('remote keys', 'no answer: the ordinary way');
        }
        if (mounted) _slowKey(ip, code);
      });
      return;
    }
    _slowKey(ip, code);
  }

  KeyLink? _fast;
  String? _fastIp;
  bool _fastOpening = false;
  int _fastFails = 0;
  Timer? _fastIdle;

  /// Commands in [_enqueue] that are not done yet: a key must not overtake them.
  int _queued = 0;

  void _fastIdleRestart() {
    _fastIdle?.cancel();
    _fastIdle = Timer(const Duration(seconds: 60), _dropFast);
  }

  void _dropFast() {
    _fastIdle?.cancel();
    _fastIdle = null;
    final f = _fast;
    _fast = null;
    _fastIp = null;
    f?.close();
  }

  /// Opened behind the first ordinary press; the next ones go through it.
  Future<void> _openFast(String ip) async {
    if (_fastOpening || _fastFails >= 2 || (_fast?.isOpen ?? false) || !mounted) return;
    _fastOpening = true;
    try {
      final i = ip.lastIndexOf(':');
      final k = i < 0
          ? await KeyLink.open(ip, null)
          : await KeyLink.open(ip.substring(0, i), int.parse(ip.substring(i + 1)));
      if (k == null) {
        _fastFails = 2; // no launcher 3.24 there: not asked again until another TV is chosen
      } else if (!mounted || _ip != ip) {
        k.close();
      } else {
        _fast = k;
        _fastIp = ip;
        AppLog.error('remote keys', 'open');
        _fastIdleRestart();
      }
    } finally {
      _fastOpening = false;
    }
  }

  void _slowKey(String ip, int code) {
    if (_keys.length >= 20) return; // a stuck TV: don't build an endless queue
    _keys.add(code);
    if (_keysQueued) return;
    _keysQueued = true;
    var sent = const <int>[];
    _enqueue(ip, () {
      _keysQueued = false;
      final batch = List<int>.of(_keys);
      _keys.clear();
      sent = batch;
      return batch.isEmpty ? null : 'keyevent ${batch.join(' ')}';
    }, input: true).then((_) => unawaited(_openFast(ip))).catchError((_) async {
      // no ADB: the same presses without it, when that works
      if (await _fallback(ip)) {
        for (final k in sent) {
          _altFor(ip)?.key(k);
        }
      }
    });
  }

  /// Power: the key over ADB; when the TV no longer answers (deep standby), a Wake-on-LAN
  /// packet to the network card we learned while it was on.
  /// Power. An awake TV is put to sleep with SLEEP (223), not POWER: on some TVs an injected
  /// POWER restarts the TV instead of standby (Kivi, bug #12). If SLEEP did nothing, POWER as
  /// before. A sleeping TV that still answers gets WAKEUP (224), then POWER if it stayed asleep.
  /// Runs in its own session and returns at once: a TV going to sleep may drop the connection.
  static String get powerCmd {
    const p = Keys.power;
    // 1.3.327: «on» = awake AND the screen lit. TCL/iFFalcon (seregali, 4PDA) stay «Awake» with
    // the screen off after SLEEP, and the POWER sent after it woke them again: «Выкл» did nothing.
    // Still on after POWER: TV_POWER (177), which some TVs take instead.
    const on = '{ dumpsys power 2>/dev/null | grep -q "mWakefulness=Awake" && '
        '! dumpsys display 2>/dev/null | grep -m1 -q "mScreenState=OFF"; }';
    const job = 'w=\$(dumpsys power 2>/dev/null | grep -m1 -o "mWakefulness=[A-Za-z]*"); '
        'case "\$w" in *Awake*|*Dreaming*) input keyevent 223; sleep 2; '
        'if $on; then input keyevent $p; sleep 2; $on && input keyevent 177; fi;; '
        '*) input keyevent 224; sleep 1; '
        'dumpsys power 2>/dev/null | grep -q "mWakefulness=Awake" || input keyevent $p;; esac';
    // 1.3.380: HUP ignored, see AdbPackageManager.sleepStart
    return "trap '' HUP; if command -v setsid >/dev/null 2>&1; then setsid sh -c '$job' >/dev/null 2>&1 < /dev/null & "
        "else nohup sh -c '$job' >/dev/null 2>&1 < /dev/null & fi";
  }

  Future<PowerResult> power(String ip) async {
    final a = _altFor(ip);
    if (a != null) {
      a.key(Keys.power);
      return PowerResult.sent;
    }
    try {
      await _enqueue(ip, () => powerCmd);
      return PowerResult.sent;
    } catch (_) {
      if (await _fallback(ip)) {
        _altFor(ip)?.key(Keys.power);
        return PowerResult.sent;
      }
      final sent = await WakeOnLan.wake(ip);
      if (sent) unawaited(_wakeUp(ip));
      return sent ? PowerResult.wol : PowerResult.unreachable;
    }
  }

  bool _waking = false;

  /// After the Wake-on-LAN packet: a TV deep asleep may miss the first one, or bring up its
  /// network with the screen still off (GUGA33, Sony VH22: «включил не с первого раза»). The
  /// packet goes again, and once ADB answers, WAKEUP (224), which never switches a TV off.
  Future<void> _wakeUp(String ip) async {
    if (_waking) return;
    _waking = true;
    try {
      for (var i = 0; i < 6 && mounted; i++) {
        await Future<void>.delayed(const Duration(seconds: 2));
        final n = ip.lastIndexOf(':');
        final c = n < 0
            ? AdbClient.open(host: ip)
            : AdbClient.open(host: ip.substring(0, n), port: int.parse(ip.substring(n + 1)));
        try {
          await c.connect().timeout(const Duration(seconds: 3));
          await c.shell('input keyevent 224', timeout: const Duration(seconds: 6));
          AppLog.error('remote', 'woken over the network, try ${i + 1}');
          return;
        } catch (_) {
          if (i < 3) await WakeOnLan.wake(ip);
        } finally {
          c.close();
        }
      }
      AppLog.error('remote', 'the TV did not wake over the network');
    } finally {
      _waking = false;
    }
  }

  /// The TV's screen brightness 0–255 (`settings system screen_brightness`); null when the
  /// firmware does not keep one.
  Future<int?> brightness(String ip) async {
    if (_altFor(ip) != null) return null; // only over ADB
    int? v;
    try {
      await _enqueue(ip, () => 'settings get system screen_brightness',
          onOut: (out) => v = int.tryParse(out.trim()));
    } catch (_) {
      // the remote's first ADB call when it opens: no ADB — the link without it at once
      unawaited(_fallback(ip));
      rethrow;
    }
    return v;
  }

  /// Sets it (manual mode first: automatic brightness would undo it). Many TVs take their
  /// backlight from the picture settings instead and ignore this.
  ///
  /// 1.3.305: a TCL takes its backlight from its own settings panel, which has a service for
  /// it (hakxer, TCL 50C725: the command below moves the backlight, `screen_brightness` stays
  /// where it was whatever the TV shows). Asked for as well where that panel is installed, 0–100,
  /// and the panel closed after it. The value we put in `screen_brightness` is then what the
  /// slider opens on next time: the TV's own value cannot be read.
  final _brightWant = <String, int>{};
  final _brightBusy = <String>{};

  /// 1.3.307: only the last value asked for is sent. Every move of the slider stood in a queue
  /// and the TV worked through them one by one, a second each (hakxer, TCL: «хоть десяток
  /// изменений — пока все не отработает, не успокоится»).
  Future<void> setBrightness(String ip, int value) async {
    _brightWant[ip] = value;
    if (!_brightBusy.add(ip)) return;
    try {
      while (_brightWant.containsKey(ip)) {
        await _sendBrightness(ip, _brightWant.remove(ip)!);
      }
    } finally {
      _brightBusy.remove(ip);
    }
  }

  Future<void> _sendBrightness(String ip, int value) {
    final v = value.clamp(26, 255); // 1.3.319: never near zero, see the slider
    final pct = (v * 100 / 255).round().clamp(0, 100);
    return _enqueue(ip,
        () => 'settings put system screen_brightness_mode 0; settings put system screen_brightness $v; '
            'if pm path com.tcl.settings >/dev/null 2>&1; then '
            'am startservice -n com.tcl.settings/.ShowWindowService -a com.tcl.settings.SHOW_WINDOW '
            '--es Type Settings --es ITEM brightness --es MOTION SET --es MOTION_VALUE $pct >/dev/null 2>&1 '
            '&& sleep 1 && am force-stop com.tcl.settings; fi');
  }

  /// «Запущенные»: many TVs do nothing on the Recents key, so our launcher (0.47+) shows its
  /// own row of recent apps; the Recents key only where the launcher is older or missing.
  Future<void> recents(String ip) async {
    final a = _altFor(ip);
    if (a != null) {
      a.key(Keys.recents);
      return;
    }
    var opened = false;
    await _enqueue(ip, () => 'appops set com.tvcleanzer.launcher GET_USAGE_STATS allow >/dev/null 2>&1; '
        'am start -n com.tvcleanzer.launcher/.RecentsActivity 2>&1',
        onOut: (out) => opened = !out.contains('Error') && !out.contains('does not exist'));
    if (!opened) key(ip, Keys.recents);
  }

  /// A raw `input` command (the mouse without the Home-key service: tap / swipe at the pointer).
  void input(String ip, String args) => _enqueue(ip, () => args, input: true).catchError((_) {});

  /// A long press (the TV's «options» on a tile).
  void longKey(String ip, int code) {
    final a = _altFor(ip);
    if (a != null) {
      a.longKey(code);
      return;
    }
    _enqueue(ip, () => 'keyevent --longpress $code', input: true).catchError((_) async {
      if (await _fallback(ip)) _altFor(ip)?.longKey(code);
    });
  }

  /// Types text into the focused field on the TV. Latin goes through `input text`; any
  /// other letters (Russian…) through the TV's clipboard — our launcher (0.42+) puts them
  /// there — and the Paste key.
  Future<void> text(String ip, String value) async {
    final a = _altFor(ip);
    if (a != null) {
      a.text(value);
      return;
    }
    try {
      await _textAdb(ip, value);
    } on NeedsLauncher {
      rethrow;
    } catch (_) {
      if (!await _fallback(ip)) rethrow;
      _altFor(ip)?.text(value);
    }
  }

  Future<void> _textAdb(String ip, String value) async {
    if (RegExp(r'^[\x20-\x7E]*$').hasMatch(value)) {
      final escaped = value
          .replaceAll("'", "'\\''")
          .replaceAll(' ', '%s');
      return _enqueue(ip, () => "text '$escaped'", input: true);
    }
    var pasted = false;
    await _enqueue(ip, () => "am broadcast -n com.tvcleanzer.launcher/.ConfigReceiver "
        "-a com.tvcleanzer.launcher.PASTE --es text '${value.replaceAll("'", "'\\''")}'",
        onOut: (out) => pasted = out.contains('result=1'));
    if (!pasted) throw const NeedsLauncher();
    await _enqueue(ip, () => 'keyevent ${Keys.paste}', input: true);
  }

  /// 1.3.248: one shell command over the remote's open ADB link (voice commands: the TV's
  /// «Слушаю…» plate, inputs, volume). Throws when ADB does not answer.
  Future<String> shell(String ip, String cmd) async {
    var out = '';
    await _enqueue(ip, () => cmd, onOut: (o) => out = o);
    return out;
  }

  /// Runs commands one after another (ADB shell commands must not overlap).
  /// [cmd] is built when its turn comes, so key presses that arrive meanwhile join it.
  Future<void> _enqueue(String ip, String? Function() cmd,
      {bool input = false, void Function(String out)? onOut}) {
    _queued++;
    final f = _chain.then((_) async {
      try {
        final c = cmd();
        if (c != null) {
          final out = await _run(ip, c, input: input);
          onOut?.call(out);
        }
      } finally {
        _queued--;
      }
    });
    _chain = f.catchError((_) {});
    return f;
  }

  Future<String> _run(String ip, String cmd, {bool input = false}) async {
    for (var attempt = 0; attempt < 2; attempt++) {
      try {
        if (_client == null || _ip != ip) {
          _drop();
          _set(const RemoteState(RemoteStatus.connecting));
          // [ip] is a TvDevice.id: "host" or "host:port" (wireless debugging).
          final i = ip.lastIndexOf(':');
          final c = i < 0
              ? AdbClient.open(host: ip)
              : AdbClient.open(host: ip.substring(0, i), port: int.parse(ip.substring(i + 1)));
          // 1.3.162: the TV asks «Разрешить отладку?» (the phone's key was taken away, Haier FF
          // Pro): say so on the remote, not a silent «Подключаемся…» and then «Нет связи»
          await c.connect(onAwaitingApproval: () => _set(RemoteState(RemoteStatus.connecting,
              tr('На экране телевизора может появиться «Разрешить отладку?» — отметьте «Всегда разрешать» и нажмите «Разрешить».'))));
          _client = c;
          _ip = ip;
          // the TV's network cards, for switching it on later (Wake-on-LAN)
          try {
            final macs = await c.shell(
                'cat /sys/class/net/eth0/address /sys/class/net/wlan0/address 2>/dev/null',
                timeout: const Duration(seconds: 4));
            await WakeOnLan.remember(ip, macs);
          } catch (_) {}
          // 1.3.208: `cmd input` only where it exists (Android 12+). A Philips on Android 8
          // (TPM171E) answered it with nothing at all — no error, no key: that read as «works»,
          // and every button of the remote went nowhere while `input keyevent` in the Terminal
          // moved the focus (two owners: «пульт не работает совсем, кроме мышки»)
          try {
            final sdk = int.tryParse((await c.shell('getprop ro.build.version.sdk',
                    timeout: const Duration(seconds: 4))).trim());
            _cmdInput = sdk != null && sdk < 31 ? false : null;
          } catch (_) {
            _cmdInput = null;
          }
          _set(const RemoteState(RemoteStatus.ready));
        }
        if (!input) {
          return await _client!.shell(cmd, timeout: const Duration(seconds: 8));
        }
        if (_cmdInput != false) {
          // Android 12+ runs `cmd input` inside the system: no tool to start, no delay.
          // Older TVs answer with an error (and do nothing): use `input` from then on.
          final out = await _client!.shell('cmd input $cmd 2>&1', timeout: const Duration(seconds: 8));
          final ok = !RegExp(r'unknown|error|exception|not found|can.t find|usage|no shell command', caseSensitive: false)
              .hasMatch(out);
          _cmdInput = ok;
          if (ok) return out;
        }
        return await _client!.shell('input $cmd', timeout: const Duration(seconds: 10));
      } catch (e) {
        _drop(); // stale connection (TV slept, Wi-Fi changed) — retry once
        if (attempt == 1) {
          // 1.3.162: the link without ADB is up — the remote works, it is no «Нет связи»
          // (Haier FF Pro: buttons went, the card said «Нет связи» after the brightness read)
          final a = _altFor(ip);
          _set(a != null
              ? RemoteState(RemoteStatus.ready, null, a.kind)
              : RemoteState(RemoteStatus.error,
                  e is AdbAuthException
                      ? tr('Телевизор не разрешил отладку. Нажмите любую кнопку и на ТВ выберите «Разрешить».')
                      : tr('Нет связи с телевизором. Проверьте, что он включён и в той же Wi-Fi сети.')));
          rethrow;
        }
      }
    }
    throw StateError('unreachable');
  }

  /// Forget the connection (e.g. another TV was selected).
  void reset() {
    _fastFails = 0;
    _drop();
    _dropAlt();
    _set(const RemoteState(RemoteStatus.idle));
  }

  void close() {
    _drop();
    _dropAlt();
    _notices.close();
  }

  void _dropAlt() {
    final a = _alt;
    _alt = null;
    _altIp = null;
    a?.close();
    _mouseLan?.close();
    _mouseLan = null;
    _mouseLanIp = null;
  }

  void _drop() {
    _dropFast();
    _client?.close();
    _client = null;
    _ip = null;
    _cmdInput = null; // another TV (or the same after an update) may differ
  }

  void _set(RemoteState s) {
    if (mounted) state = s;
  }
}
