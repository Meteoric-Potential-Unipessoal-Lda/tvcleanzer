import 'dart:convert';

import 'package:cryptography/cryptography.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/services/pro_access.dart';

/// The server's token for TVCleanzer Pro: only its own, for this app, device and time.
void main() {
  String b(List<int> x) => base64Url.encode(x).replaceAll('=', '');
  test('token', () async {
    final pair = await Ed25519().newKeyPair();
    final key = base64.encode((await pair.extractPublicKey()).bytes);
    Future<String> make(Map<String, Object> o) async {
      final p = b(utf8.encode(jsonEncode({
        'kind': 'license', 'app': 'tvcleanzerpro', 'dev': ProAccess.deviceHash('d1'),
        'exp': 0, 'iat': 1000, 'chk': 2000, 'grace': 9000, ...o,
      })));
      return '$p.${b((await Ed25519().sign(ascii.encode(p), keyPair: pair)).bytes)}';
    }

    int? v(String t, {int now = 1500, String dev = 'd1'}) => ProAccess.verify(t, dev, now: now, key: key);
    final good = await make({});
    expect(v(good), 2000);
    expect(v(good, dev: 'd2'), isNull);
    expect(v(good, now: 9000), isNull, reason: 'grace is over');
    expect(v(good, now: 100), isNull, reason: 'the phone clock was turned back');
    expect(v(await make({'exp': 1400})), isNull);
    expect(v(await make({'app': 'tvcleanzer'})), isNull);
    expect(v(await make({'kind': 'supporter'})), isNull);
    expect(ProAccess.verify(good, 'd1', now: 1500), isNull, reason: 'not the real server key');
  });
}
