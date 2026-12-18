import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/services/ed25519.dart';
import 'package:tvcleanzer/services/supporter.dart';
import 'package:tvcleanzer/services/tip_jar.dart';

List<int> _hx(String s) => [for (var i = 0; i < s.length; i += 2) int.parse(s.substring(i, i + 2), radix: 16)];

/// 1.3.303: the supporter badge. The tokens below are signed with a key made for this test
/// (in the format of the author's server); the app's real key is checked against none of them.
void main() {
  const key = 'U3aeInsPrE0Lissj35zam71gacjw5F9A1Inm7qPaaw4=';
  const dev = '0123456789abcdef0123456789abcdef';
  const now = 1800000100;
  const good = 'eyJ2IjoxLCJhcHAiOiJ0dmNsZWFuemVyIiwia2luZCI6InN1cHBvcnRlciIsImx2bCI6MiwiZGV2IjoiODkzMzQ4MTM0MDA5ODZiYjZhNDJkODVmMzE1MDcwMjQiLCJleHAiOjAsImlhdCI6MTgwMDAwMDAwMCwiY2hrIjoxODAwMjU5MjAwLCJncmFjZSI6MTgwNzc3NjAwMH0.SJsBzRnDwAwYkdO_iyDYkPuiFRgirqI9KpKOA5nU61ucRlGSdSaTaaZZbtb_109rQidqQhSa00Mw36Xy2QlODw';

  test('Ed25519: the RFC 8032 vectors pass, a changed message does not', () {
    const v = [
      ['d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a', '',
        'e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b'],
      ['3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c', '72',
        '92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00'],
      ['fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025', 'af82',
        '6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a'],
    ];
    for (final t in v) {
      expect(Ed25519.verify(_hx(t[0]), _hx(t[1]), _hx(t[2])), isTrue);
      expect(Ed25519.verify(_hx(t[0]), [..._hx(t[1]), 1], _hx(t[2])), isFalse);
    }
  });

  test('a signed supporter token gives its level', () {
    final t = Supporter.verify(good, dev, now: now, key: key);
    expect(t?.level, 2);
    expect(t?.check, 1800000000 + 3 * 86400);
  });

  test('a token is refused: another key, device, app or kind, level 0, past its grace, changed', () {
    expect(Supporter.verify(good, dev, now: now), isNull); // the app's real key did not sign it
    expect(Supporter.verify(good, 'ffffffffffffffffffffffffffffffff', now: now, key: key), isNull);
    expect(Supporter.verify('eyJ2IjoxLCJhcHAiOiJjYXJjbGVhbnplciIsImtpbmQiOiJzdXBwb3J0ZXIiLCJsdmwiOjIsImRldiI6Ijg5MzM0ODEzNDAwOTg2YmI2YTQyZDg1ZjMxNTA3MDI0IiwiZXhwIjowLCJpYXQiOjE4MDAwMDAwMDAsImNoayI6MTgwMDI1OTIwMCwiZ3JhY2UiOjE4MDc3NzYwMDB9.9RDzw1sgZmeXuccQJYlZKy04lsWlpoK0oUGIi4zaiBIeqxCJwDfzw6QGtSvUi7nHr_Xccx6QXaZ10nRYPO_xBg', dev, now: now, key: key), isNull);
    expect(Supporter.verify('eyJ2IjoxLCJhcHAiOiJ0dmNsZWFuemVyIiwia2luZCI6ImxpY2Vuc2UiLCJsdmwiOjIsImRldiI6Ijg5MzM0ODEzNDAwOTg2YmI2YTQyZDg1ZjMxNTA3MDI0IiwiZXhwIjowLCJpYXQiOjE4MDAwMDAwMDAsImNoayI6MTgwMDI1OTIwMCwiZ3JhY2UiOjE4MDc3NzYwMDB9.Cn8Ck2HYLca5WB34cbtwBu2rBgcN4a9Z8kwzG4tjG_NVsdNRWhmhQ3JsRJj50nv__eaq8-OVUyzN-B7LvYGqDg', dev, now: now, key: key), isNull);
    expect(Supporter.verify('eyJ2IjoxLCJhcHAiOiJ0dmNsZWFuemVyIiwia2luZCI6InN1cHBvcnRlciIsImx2bCI6MCwiZGV2IjoiODkzMzQ4MTM0MDA5ODZiYjZhNDJkODVmMzE1MDcwMjQiLCJleHAiOjAsImlhdCI6MTgwMDAwMDAwMCwiY2hrIjoxODAwMjU5MjAwLCJncmFjZSI6MTgwNzc3NjAwMH0.oDMG9kP-C0aNut7xWxHOJ9YSnjjUPTe9c6svHYK2McWhy8y2chhmC9-OvkQXNlrk199GBWhGi0HLeWEIBInWAQ', dev, now: now, key: key), isNull);
    expect(Supporter.verify(good, dev, now: 1800000000 + 91 * 86400, key: key), isNull);
    final dot = good.indexOf('.');
    final forged = '${good.substring(0, 5)}${good[5] == 'A' ? 'B' : 'A'}${good.substring(6, dot)}${good.substring(dot)}';
    expect(Supporter.verify(forged, dev, now: now, key: key), isNull);
    expect(Supporter.verify('nonsense', dev, now: now, key: key), isNull);
  });

  test('the store products are the three levels', () {
    expect(TipJar.levels.values.toList()..sort(), [1, 2, 3]);
    expect(TipJar.levelOf('tvc_support_3'), 3);
    expect(TipJar.levelOf('tvc_tip_1'), 0);
  });
}
