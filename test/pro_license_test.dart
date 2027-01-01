import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/pro/pro_license.dart';

// Token issued by tools' pro_license.py with the test keypair whose public key is
// embedded in ProLicense. Proves the Dart verifier matches the Python issuer.
const _valid =
    'TVCLZ1.eyJwIjoicHJvIiwiaWQiOiJURVNULVVOSVQiLCJpc3MiOjE3OTg4MzcxMTYsImV4cCI6MH0.O4LFSG3rJ3X3-Jr4eb_V_fCCwpp4ftR8WorJqOYIzdDgpPsKr6nTIG-jSXTGolJMmsPRiiCFyWK9JcAuQ56jDA';

void main() {
  test('offline Pro licence: valid, tampered, garbage', () async {
    final ok = await ProLicense.check(_valid);
    expect(ok, isNotNull);
    expect(ok!['id'], 'TEST-UNIT');
    expect(ok['p'], 'pro');

    // flip the last char of the signature → must fail
    final bad = '${_valid.substring(0, _valid.length - 1)}${_valid.endsWith('A') ? 'B' : 'A'}';
    expect(await ProLicense.check(bad), isNull);

    expect(await ProLicense.check('nonsense'), isNull);
    expect(await ProLicense.check('TVCLZ1.x.y'), isNull);
  });
}
