import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:shared_preferences/shared_preferences.dart';

import 'app_log.dart';
import 'support.dart';

import '../state/pro.dart' show kIsProBuild;

/// «VPN для телевизора» — LokaVPN's Partner TV API (1.3.216). The phone opens a session, the
/// owner confirms a 4-digit code in LokaVPN's Telegram bot, and the subscription comes back as
/// a link that TVCleanzer hands to Happ on the TV over ADB.
///
/// In every build; what the stores' builds leave out is in [showPrices].
/// The poll token, the confirmation code and the subscription link never go to [AppLog].
class PartnerVpn {
  PartnerVpn._();

  static const ref = 'ppnmx6rdeq';
  static const client = 'tvcleanzer';

  /// Every build since the owner's decision of 03.12.2026 (first written for the Telegram one).
  static bool get supported => !kIsProBuild; // no partner offers in the paid app

  /// Prices and the trial are shown outside the stores only: there the screen sets the TV up
  /// and sells nothing — the terms are the partner's, in the partner's bot.
  static bool get showPrices => !Support.storeBuild;

  static List<String> _mirrors = const [
    'https://lk-proxy-v4-nhl6mjns2a-ew.a.run.app/api/partner-tv',
    'https://lokavpn.com/api/partner-tv',
  ];

  /// One request, the mirrors tried in turn on a network error (an HTTP answer, whatever its
  /// status, is an answer). Returns (status, decoded body or null, Retry-After seconds).
  static Future<(int, Map<String, dynamic>?, int)> _call(String method, String path,
      {Map<String, Object?>? body, String? bearer}) async {
    Object? last;
    for (final base in _mirrors) {
      final http = HttpClient()..connectionTimeout = const Duration(seconds: 8);
      try {
        final uri = Uri.parse('$base$path');
        final req = method == 'GET' ? await http.getUrl(uri) : await http.postUrl(uri);
        req.headers.set('Accept', 'application/json');
        req.headers.set('User-Agent', 'TVCleanzer/$appVersion');
        if (bearer != null) req.headers.set('Authorization', 'Bearer $bearer');
        if (method != 'GET') {
          final bytes = utf8.encode(jsonEncode(body ?? const <String, Object?>{}));
          req.headers.set('Content-Type', 'application/json');
          req.contentLength = bytes.length;
          req.add(bytes);
        }
        final res = await req.close().timeout(const Duration(seconds: 15));
        final text = await res.transform(utf8.decoder).join().timeout(const Duration(seconds: 15));
        Map<String, dynamic>? json;
        try {
          final d = jsonDecode(text);
          if (d is Map<String, dynamic>) json = d;
        } catch (_) {}
        final retry = int.tryParse(res.headers.value('retry-after') ?? '') ?? 0;
        return (res.statusCode, json, retry);
      } catch (e) {
        last = e; // this mirror is unreachable: the next one
      } finally {
        http.close(force: true);
      }
    }
    throw PartnerVpnException(PartnerVpnError.network, '$last'.split('\n').first);
  }

  static String _errorCode(Map<String, dynamic>? j) {
    final e = j?['error'];
    if (e is String) return e;
    if (e is Map && e['code'] is String) return e['code'] as String;
    final c = j?['code'];
    return c is String ? c : '';
  }

  static Future<VpnConfig> config() async {
    final (status, json, _) = await _call('GET', '/config');
    if (status != 200 || json == null) {
      throw PartnerVpnException(PartnerVpnError.server, 'config $status ${_errorCode(json)}');
    }
    final cfg = VpnConfig.fromJson(json);
    // the list of mirrors comes from the server, so it changes without a new build
    final m = json['apiMirrors'];
    if (m is List) {
      final list = [
        for (final x in m)
          if (x is String && x.startsWith('https://') && !x.contains('?')) x,
      ];
      if (list.isNotEmpty) _mirrors = list;
    }
    return cfg;
  }

  /// 1.3.300: a random id of this install, made once (the partner, 17.12.2026: «client» is the
  /// same for everyone, so repeated «Получить новый код» could not be told from new people).
  /// Nothing of the phone or its owner is in it. Null if it could not be kept: the field is optional.
  static Future<String?> _installId() async {
    try {
      final sp = await SharedPreferences.getInstance();
      var id = sp.getString('partnerInstallId');
      if (id == null || !RegExp(r'^[A-Za-z0-9_-]{8,64}$').hasMatch(id)) {
        final r = Random.secure();
        id = List.generate(16, (_) => r.nextInt(256).toRadixString(16).padLeft(2, '0')).join();
        await sp.setString('partnerInstallId', id);
      }
      return id;
    } catch (_) {
      return null;
    }
  }

  static Future<VpnSession> start() async {
    final id = await _installId();
    final (status, json, retry) = await _call('POST', '/sessions',
        body: {'ref': ref, 'client': client, if (id != null) 'installId': id});
    if (status == 200 && json != null) return VpnSession.fromJson(json);
    final code = _errorCode(json);
    if (status == 429 || status == 503) throw PartnerVpnException(PartnerVpnError.busy, code, retryAfter: retry);
    if (status == 404) throw PartnerVpnException(PartnerVpnError.off, code);
    throw PartnerVpnException(PartnerVpnError.server, 'sessions $status $code');
  }

  static Future<VpnPoll> poll(String token) async {
    final (status, json, retry) = await _call('POST', '/sessions/poll', body: const {}, bearer: token);
    if (status == 200 && json != null) return VpnPoll.fromJson(json);
    if (status == 410) return const VpnPoll(status: 'expired');
    if (status == 429 || status == 503) {
      return VpnPoll(status: 'pending', pollAfterMs: (retry > 0 ? retry : 6) * 1000, busy: true);
    }
    throw PartnerVpnException(PartnerVpnError.server, 'poll $status ${_errorCode(json)}');
  }

  /// The 5-character code Happ shows on the TV («Поделиться через Веб»): the server sends the
  /// subscription straight to that screen. Returns null on success, else what to tell the owner.
  static Future<VpnCodeResult> sendTvCode(String token, String raw) async {
    final code = raw.replaceAll(RegExp(r'[\s-]'), '').toUpperCase();
    if (!RegExp(r'^[A-Z0-9]{5}$').hasMatch(code)) return VpnCodeResult.badFormat;
    final (status, json, _) = await _call('POST', '/sessions/send-tv-code', body: {'tvCode': code}, bearer: token);
    if (status == 200) return VpnCodeResult.sent;
    final err = _errorCode(json);
    if (status == 422) return VpnCodeResult.rejected;
    if (status == 409) return VpnCodeResult.notReady;
    if (status == 410) return VpnCodeResult.expired;
    if (status == 429 && err == 'PARTNER_TV_CODE_LIMIT_REACHED') return VpnCodeResult.limit;
    if (status == 429 || status == 503) return VpnCodeResult.later;
    if (status == 400) return VpnCodeResult.badFormat;
    AppLog.error('vpn tv code', 'status $status $err');
    return VpnCodeResult.later;
  }

  /// Happ.apk from its release page, into memory ([onProgress]: received, total or -1).
  static Future<Uint8List> downloadApk(String url, {void Function(int got, int total)? onProgress}) async {
    final http = HttpClient()..connectionTimeout = const Duration(seconds: 12);
    try {
      final req = await http.getUrl(Uri.parse(url));
      req.headers.set('User-Agent', 'TVCleanzer/$appVersion');
      final res = await req.close().timeout(const Duration(seconds: 30));
      if (res.statusCode != 200) {
        throw PartnerVpnException(PartnerVpnError.download, 'apk ${res.statusCode}');
      }
      final total = res.contentLength;
      final out = BytesBuilder(copy: false);
      var got = 0;
      await for (final chunk in res.timeout(const Duration(seconds: 40))) {
        out.add(chunk);
        got += chunk.length;
        if (got > 300 * 1024 * 1024) throw PartnerVpnException(PartnerVpnError.download, 'apk too big');
        onProgress?.call(got, total);
      }
      final data = out.takeBytes();
      // an APK is a zip: «PK» first (a blocked page or an error text is not one)
      if (data.length < 100000 || data[0] != 0x50 || data[1] != 0x4B) {
        throw PartnerVpnException(PartnerVpnError.download, 'not an apk, ${data.length} bytes');
      }
      return data;
    } on PartnerVpnException {
      rethrow;
    } catch (e) {
      throw PartnerVpnException(PartnerVpnError.download, '$e'.split('\n').first);
    } finally {
      http.close(force: true);
    }
  }
}

enum PartnerVpnError { network, server, busy, off, download }

class PartnerVpnException implements Exception {
  final PartnerVpnError kind;
  final String detail;
  final int retryAfter;
  PartnerVpnException(this.kind, this.detail, {this.retryAfter = 0});
  @override
  String toString() => 'PartnerVpnException(${kind.name}: $detail)';
}

enum VpnCodeResult { sent, badFormat, rejected, notReady, expired, limit, later }

class VpnPlan {
  final String code;
  final int days, priceRub, perMonthRub, devices;
  const VpnPlan(this.code, this.days, this.priceRub, this.perMonthRub, this.devices);
}

class VpnConfig {
  final int trialDays, trialDevices;
  final List<VpnPlan> plans;
  final String packageId, apkUrl, routingB64;
  final List<String> legacyPackageIds;
  const VpnConfig({
    required this.trialDays,
    required this.trialDevices,
    required this.plans,
    required this.packageId,
    required this.legacyPackageIds,
    required this.apkUrl,
    required this.routingB64,
  });

  static final _pkg = RegExp(r'^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$');

  /// Everything that later goes into a command on the TV is checked here, once.
  factory VpnConfig.fromJson(Map<String, dynamic> j) {
    int n(Object? v) => v is num ? v.toInt() : 0;
    final trial = j['trial'] is Map ? j['trial'] as Map : const {};
    final tv = j['tvClient'] is Map ? j['tvClient'] as Map : const {};
    final pkg = '${tv['packageId'] ?? ''}';
    final apk = '${tv['apkUrl'] ?? ''}';
    final routing = '${tv['routingProfileB64'] ?? ''}';
    return VpnConfig(
      trialDays: n(trial['durationDays']),
      trialDevices: n(trial['deviceLimit']),
      plans: [
        if (j['plans'] is List)
          for (final p in j['plans'] as List)
            if (p is Map)
              VpnPlan('${p['code'] ?? ''}', n(p['durationDays']), n(p['priceRub']), n(p['pricePerMonthRub']),
                  n(p['deviceLimit'])),
      ],
      packageId: _pkg.hasMatch(pkg) ? pkg : 'su.happ.proxyutility',
      legacyPackageIds: [
        if (tv['legacyPackageIds'] is List)
          for (final x in tv['legacyPackageIds'] as List)
            if (x is String && _pkg.hasMatch(x)) x,
      ],
      apkUrl: apk.startsWith('https://') ? apk : '',
      routingB64: RegExp(r'^[A-Za-z0-9+/=_-]+$').hasMatch(routing) ? routing : '',
    );
  }
}

class VpnSession {
  final String confirmCode, pollToken, tgDeepLink, botUrl, webFallbackUrl;
  final DateTime expiresAt;
  const VpnSession({
    required this.confirmCode,
    required this.pollToken,
    required this.tgDeepLink,
    required this.botUrl,
    required this.webFallbackUrl,
    required this.expiresAt,
  });

  factory VpnSession.fromJson(Map<String, dynamic> j) {
    String s(String k) => j[k] is String ? j[k] as String : '';
    final code = s('confirmCode');
    final token = s('pollToken');
    if (!RegExp(r'^\d{4}$').hasMatch(code) || token.isEmpty) {
      throw PartnerVpnException(PartnerVpnError.server, 'session without a code');
    }
    final tg = s('tgDeepLink'), bot = s('botUrl'), web = s('webFallbackUrl');
    final ttl = j['expiresIn'] is num ? (j['expiresIn'] as num).toInt() : 900;
    return VpnSession(
      confirmCode: code,
      pollToken: token,
      tgDeepLink: tg.startsWith('tg://') ? tg : '',
      botUrl: bot.startsWith('https://t.me/') ? bot : '',
      webFallbackUrl: web.startsWith('https://') ? web : '',
      expiresAt: DateTime.tryParse(s('expiresAt'))?.toLocal() ?? DateTime.now().add(Duration(seconds: ttl)),
    );
  }
}

class VpnPoll {
  final String status; // pending | ready | expired
  final bool confirmed, busy;
  /// 1.3.300: Happ on the TV has really taken the subscription in this session (false until then).
  final bool imported;
  final int pollAfterMs;
  final String deepLink, subscriptionStatus;
  final DateTime? periodEnd;
  const VpnPoll({
    required this.status,
    this.confirmed = false,
    this.busy = false,
    this.imported = false,
    this.pollAfterMs = 3000,
    this.deepLink = '',
    this.subscriptionStatus = '',
    this.periodEnd,
  });

  factory VpnPoll.fromJson(Map<String, dynamic> j) {
    final sub = j['subscription'] is Map ? j['subscription'] as Map : const {};
    var link = j['deepLink'] is String ? j['deepLink'] as String : '';
    final url = j['subscriptionUrl'] is String ? j['subscriptionUrl'] as String : '';
    if (link.isEmpty && url.isNotEmpty) link = 'happ://add/$url';
    // it goes to the TV inside single quotes: nothing that could end them (inside them every
    // other character is plain text to the TV's shell)
    final safe = link.startsWith('happ://add/https://') && !RegExp(r"['\s\x00-\x1f]").hasMatch(link);
    final ms = j['pollAfterMs'] is num ? (j['pollAfterMs'] as num).toInt() : 3000;
    return VpnPoll(
      status: j['status'] is String ? j['status'] as String : 'pending',
      confirmed: j['confirmed'] == true,
      imported: j['imported'] == true,
      pollAfterMs: ms.clamp(2000, 30000).toInt(),
      deepLink: safe ? link : '',
      subscriptionStatus: '${sub['status'] ?? ''}',
      periodEnd: DateTime.tryParse('${sub['periodEnd'] ?? ''}')?.toLocal(),
    );
  }
}
