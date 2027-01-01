import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:pointycastle/digests/sha256.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../state/pro.dart';
import 'app_log.dart';
import 'ed25519.dart';
import 'support.dart';
import 'supporter.dart';

/// TVCleanzer Pro bought in @dayava_bot: a sign-in through Telegram brings a token the server signed
/// with Ed25519 (the same server and key as the author's other apps, see its /login and /account
/// calls). The app checks the token itself; without the network it counts for 14 days.
/// Store builds sell the same access in the store (App Store 3.1.3(b)) and name no bot and no price.
class ProAccess extends ChangeNotifier {
  ProAccess._();
  static final instance = ProAccess._();

  static const appId = 'tvcleanzerpro';
  /// Telegram builds only.
  static const buyUrl = 'https://t.me/dayava_bot?start=buy_$appId';

  String? _account, _token, _loginId;
  int _loginUntil = 0;
  String name = '';
  bool get signedIn => _account != null;
  /// Signed in, but nothing was bought on this account.
  bool get empty => signedIn && _token == null;

  static int _now() => DateTime.now().millisecondsSinceEpoch ~/ 1000;
  static Uint8List _b64(String s) => base64Url.decode(s.padRight((s.length + 3) ~/ 4 * 4, '='));
  static String deviceHash(String id) => [
        for (final x in SHA256Digest().process(Uint8List.fromList(utf8.encode('$appId:$id'))))
          x.toRadixString(16).padLeft(2, '0')
      ].join().substring(0, 32);

  /// When to ask the server again (s), or null: not the server's token, not for this app and
  /// device, or out of its time. [key] is for the tests.
  static int? verify(String token, String deviceId, {int? now, String key = Supporter.publicKey}) {
    try {
      final parts = token.split('.');
      if (parts.length != 2 || !Ed25519.verify(base64.decode(key), ascii.encode(parts[0]), _b64(parts[1]))) return null;
      final j = jsonDecode(utf8.decode(_b64(parts[0]))) as Map<String, dynamic>;
      int n(String k) => (j[k] as num?)?.toInt() ?? 0;
      final t = now ?? _now();
      if (j['kind'] != 'license' || j['app'] != appId || j['dev'] != deviceHash(deviceId)) return null;
      if (n('exp') != 0 && n('exp') <= t) return null;
      if (t >= n('grace') || t < n('iat') - 600) return null;
      return n('chk');
    } catch (_) {
      return null;
    }
  }

  Future<void> load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      _account = sp.getString('proAccount');
      _token = sp.getString('proToken');
      name = sp.getString('proName') ?? '';
      final chk = _token == null ? null : verify(_token!, await Supporter.instance.deviceId());
      Pro.setFromAccount(chk != null);
      if (_account != null && (chk == null || _now() >= chk)) unawaited(refresh());
    } catch (e) {
      AppLog.error('pro access', e);
    }
  }

  Future<void> _keep() async {
    final sp = await SharedPreferences.getInstance();
    for (final (k, v) in [('proAccount', _account), ('proToken', _token), ('proName', name.isEmpty ? null : name)]) {
      v == null ? await sp.remove(k) : await sp.setString(k, v);
    }
  }

  Future<(int, Map<String, dynamic>)> _post(String path, Map<String, dynamic> body) async {
    final http = HttpClient()..connectionTimeout = const Duration(seconds: 12);
    try {
      final rq = await http.postUrl(Uri.parse('${Supporter.api}$path'));
      rq.headers.contentType = ContentType.json;
      rq.add(utf8.encode(jsonEncode(body)));
      final rs = await rq.close().timeout(const Duration(seconds: 15));
      final text = await utf8.decodeStream(rs).timeout(const Duration(seconds: 15));
      try {
        final d = jsonDecode(text);
        if (d is Map<String, dynamic>) return (rs.statusCode, d);
      } catch (_) {}
      return (rs.statusCode, const <String, dynamic>{});
    } finally {
      http.close(force: true);
    }
  }

  Future<void> _take(Map<String, dynamic> j) async {
    final e = j['entitlement'];
    final t = e is Map<String, dynamic> ? e['token'] as String? : null;
    final ok = t != null && verify(t, await Supporter.instance.deviceId()) != null;
    if (t != null && !ok) AppLog.error('pro access', 'the token did not pass the check');
    _token = ok ? t : null;
    final u = j['user'];
    if (u is Map<String, dynamic>) name = (u['first_name'] as String?) ?? name;
    Pro.setFromAccount(ok);
  }

  /// The link to open in Telegram, or null (the reason is in the journal).
  Future<String?> startLogin() async {
    try {
      final (code, j) = await _post('/login/start', {
        'app': appId,
        'device_id': await Supporter.instance.deviceId(),
        'device_name': Platform.isIOS ? 'iPhone' : Platform.isAndroid ? 'Android' : Platform.operatingSystem,
        'store': Support.storeBuild,
      });
      final url = j['url'] as String?, id = j['login_id'] as String?;
      if (code != 200 || url == null || id == null) {
        AppLog.error('pro access', 'login/start: $code ${j['error'] ?? ''}');
        return null;
      }
      _loginId = id;
      _loginUntil = _now() + ((j['expires_in'] as num?)?.toInt() ?? 600);
      return url;
    } catch (e) {
      AppLog.error('pro access', e);
      return null;
    }
  }

  Future<LoginStep> pollLogin() async {
    final id = _loginId;
    if (id == null || _now() > _loginUntil) return LoginStep.expired;
    try {
      final (code, j) = await _post('/login/poll', {'login_id': id, 'device_id': await Supporter.instance.deviceId()});
      if (code == 410) return LoginStep.expired;
      if (code == 403) return LoginStep.denied;
      if (code == 409) return LoginStep.failed; // too many devices
      final acc = code == 200 ? j['account_token'] as String? : null;
      if (acc == null || acc.isEmpty) return LoginStep.pending;
      _account = acc;
      _loginId = null;
      await _take(j);
      await _keep();
      notifyListeners();
      return LoginStep.done;
    } catch (_) {
      return LoginStep.pending;
    }
  }

  /// No network: nothing changes.
  Future<void> refresh() async {
    final acc = _account;
    if (acc == null) return;
    try {
      final (code, j) = await _post('/account/refresh',
          {'app': appId, 'account_token': acc, 'device_id': await Supporter.instance.deviceId()});
      if (code == 401) return await signOut();
      if (code == 410) {
        _token = null;
        Pro.setFromAccount(false);
      } else if (code == 200) {
        await _take(j);
      } else {
        return;
      }
      await _keep();
      notifyListeners();
    } catch (_) {}
  }

  Future<bool> deleteAccount() async {
    final acc = _account;
    if (acc == null) return false;
    try {
      final (code, _) = await _post('/account/delete',
          {'app': appId, 'account_token': acc, 'device_id': await Supporter.instance.deviceId()});
      if (code != 200 && code != 401) return false;
      await signOut();
      return true;
    } catch (e) {
      AppLog.error('pro access', e);
      return false;
    }
  }

  Future<void> signOut() async {
    _account = _token = _loginId = null;
    name = '';
    Pro.setFromAccount(false);
    await _keep();
    notifyListeners();
  }
}
