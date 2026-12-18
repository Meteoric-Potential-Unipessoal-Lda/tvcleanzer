import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:pointycastle/digests/sha256.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import 'app_log.dart';
import 'ed25519.dart';
import 'support.dart';

/// What a checked supporter token says.
class SupporterToken {
  final int level;
  /// When to ask the server again, and until when the token counts without the network (s).
  final int check, grace;
  const SupporterToken(this.level, this.check, this.grace);
}

enum LoginStep { pending, done, expired, denied, failed }

/// 1.3.303: the supporter badge. A person who supported the project gets a level; it opens
/// no function of the app (everything stays free) — a badge and two launcher themes.
/// Two sources, the higher one counts:
///  * the store's own purchase (store builds), kept on the phone and restored by the store;
///  * the author's server, by an optional sign-in through Telegram — for people who supported
///    the project elsewhere (App Store 3.1.3(b): the same levels are sold in the app).
/// The server's answer is a token signed with Ed25519; the app checks it itself, so the
/// badge stays without the network.
class Supporter extends ChangeNotifier {
  Supporter._();
  static final instance = Supporter._();

  static const api = 'https://my.dayava.pt/api/v1';
  static const appId = 'tvcleanzer';
  /// The server's public key (its GET /pubkey answers the same).
  static const publicKey = 'vvDfUk7lQGa2QnE8hodQqaMlNypwCvZCfBzhsslrdZE=';
  /// The bot's donation page for this app — Telegram and desktop builds only.
  static const donateUrl = 'https://t.me/dayava_bot?start=donate_tvcleanzer';

  String? _account, _token;
  String name = '';
  String _serverTitle = '';
  int serverLevel = 0, storeLevel = 0;
  String? _loginId;
  int _loginUntil = 0;
  bool _loaded = false;

  bool get signedIn => _account != null;
  int get level => max(serverLevel, storeLevel);

  /// The level's name: the server's own for its level, ours for the store's.
  String get title {
    if (level == 0) return '';
    if (serverLevel >= storeLevel && _serverTitle.isNotEmpty) return _serverTitle;
    return levelName(level);
  }

  static String levelName(int level) => switch (level) {
        <= 0 => '',
        1 => tr('Спасибо'),
        2 => tr('Друг проекта'),
        _ => tr('Меценат'),
      };

  static int _now() => DateTime.now().millisecondsSinceEpoch ~/ 1000;

  static String _hex(List<int> b) => [for (final x in b) x.toRadixString(16).padLeft(2, '0')].join();

  static Uint8List _b64(String s) => base64Url.decode(s.padRight((s.length + 3) ~/ 4 * 4, '='));

  /// The token's own `dev`: the first 32 hex of sha256("<app>:<device id>").
  static String deviceHash(String deviceId) =>
      _hex(SHA256Digest().process(Uint8List.fromList(utf8.encode('$appId:$deviceId')))).substring(0, 32);

  /// Null unless [token] is the server's, for this app and this device, a supporter token
  /// and still within its time. [key] is for the tests.
  static SupporterToken? verify(String token, String deviceId, {int? now, String key = publicKey}) {
    try {
      final parts = token.split('.');
      if (parts.length != 2) return null;
      if (!Ed25519.verify(base64.decode(key), ascii.encode(parts[0]), _b64(parts[1]))) return null;
      final j = jsonDecode(utf8.decode(_b64(parts[0]))) as Map<String, dynamic>;
      final t = now ?? _now();
      final exp = (j['exp'] as num?)?.toInt() ?? 0;
      final iat = (j['iat'] as num?)?.toInt() ?? 0;
      final grace = (j['grace'] as num?)?.toInt() ?? 0;
      if (j['app'] != appId || j['kind'] != 'supporter') return null;
      if (j['dev'] != deviceHash(deviceId)) return null;
      if (exp != 0 && exp <= t) return null;
      if (t >= grace || t < iat - 600) return null;
      final lvl = (j['lvl'] as num?)?.toInt() ?? 0;
      if (lvl <= 0) return null;
      return SupporterToken(lvl, (j['chk'] as num?)?.toInt() ?? 0, grace);
    } catch (_) {
      return null;
    }
  }

  Future<String> deviceId() async {
    final sp = await SharedPreferences.getInstance();
    var id = sp.getString('supporterDevice');
    if (id == null || id.length < 16) {
      final r = Random.secure();
      id = _hex([for (var i = 0; i < 16; i++) r.nextInt(256)]);
      await sp.setString('supporterDevice', id);
    }
    return id;
  }

  static String get _deviceName =>
      Platform.isIOS ? 'iPhone' : Platform.isAndroid ? 'Android' : Platform.isWindows ? 'Windows' : Platform.isMacOS ? 'Mac' : 'Linux';

  /// Reads what is kept on the phone, then asks the server when it is time. Never throws.
  Future<void> init() async {
    if (_loaded) return;
    _loaded = true;
    try {
      final sp = await SharedPreferences.getInstance();
      storeLevel = sp.getInt('supporterStore') ?? 0;
      _account = sp.getString('supporterAccount');
      name = sp.getString('supporterName') ?? '';
      _serverTitle = sp.getString('supporterTitle') ?? '';
      _token = sp.getString('supporterToken');
      var due = _account != null;
      if (_token != null) {
        final t = verify(_token!, await deviceId());
        serverLevel = t?.level ?? 0;
        if (t != null && _now() < t.check) due = false;
      }
      notifyListeners();
      if (due) unawaited(refresh());
    } catch (e) {
      AppLog.error('supporter', e);
    }
  }

  Future<void> _keep() async {
    final sp = await SharedPreferences.getInstance();
    Future<void> put(String k, String? v) => v == null ? sp.remove(k) : sp.setString(k, v);
    await put('supporterAccount', _account);
    await put('supporterToken', _token);
    await put('supporterName', name.isEmpty ? null : name);
    await put('supporterTitle', _serverTitle.isEmpty ? null : _serverTitle);
    await sp.setInt('supporterStore', storeLevel);
  }

  /// The store says this level is bought (a purchase or a restore).
  Future<void> storeBought(int lvl) async {
    if (lvl <= storeLevel) return;
    storeLevel = lvl;
    notifyListeners();
    await _keep();
  }

  Future<(int, Map<String, dynamic>)> _post(String path, Map<String, dynamic> body) async {
    final http = HttpClient()..connectionTimeout = const Duration(seconds: 12);
    try {
      final rq = await http.postUrl(Uri.parse('$api$path'));
      rq.headers.contentType = ContentType.json;
      rq.add(utf8.encode(jsonEncode(body)));
      final rs = await rq.close().timeout(const Duration(seconds: 15));
      final text = await utf8.decodeStream(rs).timeout(const Duration(seconds: 15));
      Map<String, dynamic> j = const {};
      try {
        final d = jsonDecode(text);
        if (d is Map<String, dynamic>) j = d;
      } catch (_) {}
      return (rs.statusCode, j);
    } finally {
      http.close(force: true);
    }
  }

  Future<void> _take(Map<String, dynamic> j) async {
    final s = j['supporter'];
    var lvl = 0;
    String? token;
    if (s is Map<String, dynamic>) {
      token = s['token'] as String?;
      final t = token == null ? null : verify(token, await deviceId());
      lvl = t?.level ?? 0;
      _serverTitle = lvl > 0 ? (s['title'] as String? ?? '') : '';
      if (token != null && t == null) AppLog.error('supporter', 'the token did not pass the check');
    }
    serverLevel = lvl;
    _token = lvl > 0 ? token : null;
    final u = j['user'];
    if (u is Map<String, dynamic>) name = (u['first_name'] as String?) ?? name;
  }

  /// Starts the sign-in: the link to open in Telegram, or null (said in the journal).
  Future<String?> startLogin() async {
    try {
      final (code, j) = await _post('/login/start', {
        'app': appId,
        'device_id': await deviceId(),
        'device_name': _deviceName,
        'store': Support.storeBuild,
      });
      final url = j['url'] as String?, id = j['login_id'] as String?;
      if (code != 200 || url == null || id == null) {
        AppLog.error('supporter', 'login/start: $code ${j['error'] ?? ''}');
        return null;
      }
      _loginId = id;
      _loginUntil = _now() + ((j['expires_in'] as num?)?.toInt() ?? 600);
      return url;
    } catch (e) {
      AppLog.error('supporter', e);
      return null;
    }
  }

  /// One question to the server: did the person confirm in Telegram yet?
  Future<LoginStep> pollLogin() async {
    final id = _loginId;
    if (id == null || _now() > _loginUntil) return LoginStep.expired;
    try {
      final (code, j) = await _post('/login/poll', {'login_id': id, 'device_id': await deviceId()});
      if (code == 410) return LoginStep.expired;
      if (code == 403) return LoginStep.denied;
      if (code != 200) {
        AppLog.error('supporter', 'login/poll: $code ${j['error'] ?? ''}');
        return code == 409 ? LoginStep.failed : LoginStep.pending;
      }
      // signed in = the session is in the answer, whatever the status word says
      final acc = j['account_token'] as String?;
      if (acc == null || acc.isEmpty) return LoginStep.pending;
      _account = acc;
      _loginId = null;
      await _take(j);
      notifyListeners();
      await _keep();
      return LoginStep.done;
    } catch (_) {
      return LoginStep.pending; // no network for a moment: ask again
    }
  }

  /// A new donation is seen here without signing in again. No network: nothing changes.
  Future<void> refresh() async {
    final acc = _account;
    if (acc == null) return;
    try {
      final (code, j) = await _post('/account/refresh',
          {'app': appId, 'account_token': acc, 'device_id': await deviceId()});
      if (code == 401) {
        await signOut();
        return;
      }
      if (code != 200) return;
      await _take(j);
      notifyListeners();
      await _keep();
    } catch (_) {}
  }

  /// «Удалить аккаунт и данные»: the server forgets the person, the phone signs out.
  /// False when the server did not confirm (nothing is changed then).
  Future<bool> deleteAccount() async {
    final acc = _account;
    if (acc == null) return false;
    try {
      final (code, j) = await _post('/account/delete',
          {'app': appId, 'account_token': acc, 'device_id': await deviceId()});
      if (code != 200 && code != 401) {
        AppLog.error('supporter', 'account/delete: $code ${j['error'] ?? ''}');
        return false;
      }
      await signOut();
      return true;
    } catch (e) {
      AppLog.error('supporter', e);
      return false;
    }
  }

  Future<void> signOut() async {
    _account = null;
    _token = null;
    _loginId = null;
    name = '';
    _serverTitle = '';
    serverLevel = 0;
    notifyListeners();
    await _keep();
  }
}
