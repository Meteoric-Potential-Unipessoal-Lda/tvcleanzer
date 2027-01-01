import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tvcleanzer/services/sleep_clock.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('sleep timer: minutes left, over a restart, cancelled, per TV', () async {
    SharedPreferences.setMockInitialValues({'sleep_at_old': 1});
    await SleepClock.set('a', 15);
    final now = DateTime.now();
    expect(SleepClock.left('a', now: now), 15);
    expect(SleepClock.left('a', now: now.add(const Duration(minutes: 14, seconds: 30))), 1);
    expect(SleepClock.left('a', now: now.add(const Duration(minutes: 16))), isNull);
    expect(SleepClock.left('b'), isNull);
    SleepClock.at.value = const {};
    await SleepClock.load();
    expect(SleepClock.left('a'), 15);
    expect((await SharedPreferences.getInstance()).containsKey('sleep_at_old'), isFalse);
    await SleepClock.set('a', 0);
    expect(SleepClock.left('a'), isNull);
  });
}
