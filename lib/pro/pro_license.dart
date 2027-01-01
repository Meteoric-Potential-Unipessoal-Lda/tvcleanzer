import 'dart:convert';
import 'dart:typed_data';
import 'package:cryptography/cryptography.dart'; // pubspec: cryptography: ^2.7.0

/// Офлайн-проверка лицензии TVCleanzer Pro.
/// Ключ выдаёт бот (pro_license.py issue ...), приложение проверяет его ВСТРОЕННЫМ
/// публичным ключом — без запроса на сервер. Приватный ключ в приложение не кладётся.
class ProLicense {
  static const _prefix = 'TVCLZ1';

  /// Публичный ключ с сервера: `python pro_license.py pubkey`.
  /// Ниже — ТЕСТОВЫЙ ключ, замени на свой перед релизом.
  static const _pubKeyB64u = 'kKUdcjIluvke30iDPW9JwNI_YcmifaH2a3diBDpumr8';

  static Uint8List _ub64u(String s) =>
      base64Url.decode(s + '=' * ((4 - s.length % 4) % 4));

  /// Возвращает payload (p/id/iss/exp), если ключ валиден и не просрочен, иначе null.
  static Future<Map<String, dynamic>?> check(String token) async {
    try {
      final parts = token.trim().split('.');
      if (parts.length != 3 || parts[0] != _prefix) return null;
      final signed = '${parts[0]}.${parts[1]}';
      final pub = SimplePublicKey(_ub64u(_pubKeyB64u), type: KeyPairType.ed25519);
      final ok = await Ed25519().verify(
        utf8.encode(signed),
        signature: Signature(_ub64u(parts[2]), publicKey: pub),
      );
      if (!ok) return null;
      final payload = jsonDecode(utf8.decode(_ub64u(parts[1]))) as Map<String, dynamic>;
      if (payload['p'] != 'pro') return null;
      final exp = (payload['exp'] ?? 0) as int;
      if (exp != 0 && DateTime.now().millisecondsSinceEpoch ~/ 1000 > exp) return null;
      return payload; // валидна: сохранить токен (SharedPreferences), включить Pro
    } catch (_) {
      return null;
    }
  }
}
