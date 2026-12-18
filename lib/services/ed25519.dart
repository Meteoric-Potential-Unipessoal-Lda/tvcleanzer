import 'dart:typed_data';

import 'package:pointycastle/digests/sha512.dart';

/// Ed25519 signature CHECK only (RFC 8032), in plain Dart: the supporter token from the
/// author's server is signed with it, and the app never signs anything itself. Checked
/// against the RFC's own vectors in test/supporter_test.dart.
class Ed25519 {
  Ed25519._();

  static final BigInt _p = (BigInt.one << 255) - BigInt.from(19);
  static final BigInt _l = (BigInt.one << 252) + BigInt.parse('27742317777372353535851937790883648493');
  static final BigInt _d = (-BigInt.from(121665) * BigInt.from(121666).modInverse(_p)) % _p;
  static final BigInt _d2 = (_d * BigInt.two) % _p;
  static final BigInt _sqrtM1 = BigInt.two.modPow((_p - BigInt.one) ~/ BigInt.from(4), _p);

  static final List<BigInt> _zero = [BigInt.zero, BigInt.one, BigInt.one, BigInt.zero];
  static final List<BigInt> _base = () {
    final y = (BigInt.from(4) * BigInt.from(5).modInverse(_p)) % _p;
    final x = _xFor(y, 0)!;
    return [x, y, BigInt.one, (x * y) % _p];
  }();

  static BigInt _le(List<int> b) {
    var r = BigInt.zero;
    for (var i = b.length - 1; i >= 0; i--) {
      r = (r << 8) | BigInt.from(b[i]);
    }
    return r;
  }

  static BigInt? _xFor(BigInt y, int sign) {
    if (y >= _p) return null;
    final y2 = (y * y) % _p;
    final xx = ((y2 - BigInt.one) * (_d * y2 + BigInt.one).modInverse(_p)) % _p;
    var x = xx.modPow((_p + BigInt.from(3)) ~/ BigInt.from(8), _p);
    if ((x * x - xx) % _p != BigInt.zero) x = (x * _sqrtM1) % _p;
    if ((x * x - xx) % _p != BigInt.zero) return null;
    if (x == BigInt.zero && sign == 1) return null;
    if ((x & BigInt.one).toInt() != sign) x = _p - x;
    return x;
  }

  static List<BigInt>? _point(List<int> b) {
    if (b.length != 32) return null;
    final c = Uint8List.fromList(b);
    final sign = c[31] >> 7;
    c[31] &= 0x7f;
    final y = _le(c);
    final x = _xFor(y, sign);
    if (x == null) return null;
    return [x, y, BigInt.one, (x * y) % _p];
  }

  static List<BigInt> _add(List<BigInt> a, List<BigInt> b) {
    final aa = ((a[1] - a[0]) * (b[1] - b[0])) % _p;
    final bb = ((a[1] + a[0]) * (b[1] + b[0])) % _p;
    final c = (a[3] * _d2 % _p * b[3]) % _p;
    final dd = (a[2] * BigInt.two * b[2]) % _p;
    final e = bb - aa, f = dd - c, g = dd + c, h = bb + aa;
    return [(e * f) % _p, (g * h) % _p, (f * g) % _p, (e * h) % _p];
  }

  static List<BigInt> _mul(BigInt k, List<BigInt> pt) {
    var r = _zero, q = pt;
    while (k > BigInt.zero) {
      if (k.isOdd) r = _add(r, q);
      q = _add(q, q);
      k >>= 1;
    }
    return r;
  }

  static bool _same(List<BigInt> a, List<BigInt> b) =>
      (a[0] * b[2] - b[0] * a[2]) % _p == BigInt.zero && (a[1] * b[2] - b[1] * a[2]) % _p == BigInt.zero;

  /// True when [signature] (64 bytes) is [publicKey]'s (32 bytes) signature of [message].
  static bool verify(List<int> publicKey, List<int> message, List<int> signature) {
    try {
      if (signature.length != 64) return false;
      final a = _point(publicKey);
      final r = _point(signature.sublist(0, 32));
      if (a == null || r == null) return false;
      final s = _le(signature.sublist(32));
      if (s >= _l) return false;
      final hash = SHA512Digest()
          .process(Uint8List.fromList([...signature.sublist(0, 32), ...publicKey, ...message]));
      final h = _le(hash) % _l;
      return _same(_mul(s, _base), _add(r, _mul(h, a)));
    } catch (_) {
      return false;
    }
  }
}
