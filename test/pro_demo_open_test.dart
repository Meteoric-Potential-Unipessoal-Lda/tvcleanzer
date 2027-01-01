import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/services/demo_tv.dart';
import 'package:tvcleanzer/state/pro.dart';

/// Pro is open on the demo TV without a purchase, and only in the Pro build.
void main() {
  test('the demo TV shows Pro before the purchase', () {
    expect(Pro.unlocked.value, isFalse);
    expect(Pro.openFor(DemoTv.device()), kIsProBuild);
    expect(Pro.openFor(null), isFalse);
  });
}
