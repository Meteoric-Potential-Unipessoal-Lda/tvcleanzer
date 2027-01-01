import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:path_provider/path_provider.dart';

import 'app_log.dart';
import 'support.dart';
import '../state/pro.dart' show kIsProBuild;

/// «Обновление из самого приложения» (1.3.188, Sergey: «устал с двух телефонов перекидывать APK»).
/// Telegram / GitHub builds for Android only: Google Play forbids an app updating itself, and the
/// App Store updates iPhones by itself. The newest release on GitHub carries TVCleanzer-<ver>.apk;
/// the phone's browser downloads it and Android's own installer puts it over this one — no
/// install permission for the app itself (Play's rules stay out of it).
class AppUpdate {
  AppUpdate._();

  static const _api =
      'https://api.github.com/repos/Meteoric-Potential-Unipessoal-Lda/tvcleanzer/releases/latest';

  /// Never in Pro: the release on GitHub is the free app, another package.
  static bool get supported => !kIsProBuild && !Support.storeBuild && Platform.isAndroid;

  /// The newer APK on GitHub as (version, download url), or null (none, offline, a store build).
  static Future<(String, String)?> check() async {
    if (!supported) return null;
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 8);
    try {
      final req = await client.getUrl(Uri.parse(_api));
      req.headers.set('Accept', 'application/vnd.github+json');
      req.headers.set('User-Agent', 'TVCleanzer/$appVersion');
      final res = await req.close().timeout(const Duration(seconds: 15));
      if (res.statusCode != 200) return null;
      final body = await res.transform(utf8.decoder).join().timeout(const Duration(seconds: 20));
      return pick(jsonDecode(body), appVersion);
    } catch (_) {
      return null; // offline or GitHub unreachable: nothing to offer
    } finally {
      client.close(force: true);
    }
  }

  /// From a GitHub release (decoded JSON): the APK newer than [current], if there is one.
  static (String, String)? pick(Object? release, String current) {
    if (release is! Map) return null;
    final assets = release['assets'];
    if (assets is! List) return null;
    for (final a in assets) {
      if (a is! Map) continue;
      final m = RegExp(r'^TVCleanzer-(\d+(?:\.\d+)+)\.apk$').firstMatch('${a['name']}');
      final url = '${a['browser_download_url'] ?? ''}';
      if (m != null && url.startsWith('https://') && newer(m.group(1)!, current)) return (m.group(1)!, url);
    }
    return null;
  }

  static const _files = MethodChannel('tvcleanzer/files');

  /// 1.3.328: the APK downloaded by the app itself and handed to Android's installer
  /// (january73, 4PDA: «чтобы программа не только проверяла, но и скачивала новую версию, а не
  /// перекидывала в браузер»). [onProgress] gets 0..1. Answers: «started» (the installer is up),
  /// «allow» (the owner was sent to allow installs from TVCleanzer: tap «Обновить» again after),
  /// «browser» (this build cannot install: the browser got the link), «error».
  static Future<String> install(String url, void Function(double) onProgress) async {
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 10);
    File? f;
    try {
      final dir = await getTemporaryDirectory();
      f = File('${dir.path}/update/TVCleanzer-update.apk');
      await f.parent.create(recursive: true);
      final req = await client.getUrl(Uri.parse(url));
      req.headers.set('User-Agent', 'TVCleanzer/$appVersion');
      final res = await req.close().timeout(const Duration(seconds: 30));
      if (res.statusCode != 200) throw HttpException('HTTP ${res.statusCode}');
      final total = res.contentLength;
      var got = 0;
      final sink = f.openWrite();
      try {
        await for (final chunk in res.timeout(const Duration(seconds: 60))) {
          sink.add(chunk);
          got += chunk.length;
          if (total > 0) onProgress(got / total);
        }
      } finally {
        await sink.close();
      }
      if (total > 0 && got != total) throw const HttpException('cut off');
      AppLog.error('update', 'downloaded ${(got / 1048576).toStringAsFixed(1)} MB');
      final r = await _files.invokeMethod<String>('installApk', {'path': f.path});
      AppLog.error('update', 'installer $r');
      if (r == 'no_permission') {
        await Support.open(url);
        return 'browser';
      }
      return r ?? 'error';
    } catch (e) {
      AppLog.error('update', e);
      await Support.open(url); // the old way still works
      return 'browser';
    } finally {
      client.close(force: true);
    }
  }

  /// [a] is a later version than [b] (1.3.188 > 1.3.99).
  static bool newer(String a, String b) {
    List<int> parts(String s) => s.split('.').map((x) => int.tryParse(x) ?? 0).toList();
    final x = parts(a), y = parts(b);
    for (var i = 0; i < x.length || i < y.length; i++) {
      final p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
      if (p != q) return p > q;
    }
    return false;
  }
}
