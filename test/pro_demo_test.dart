import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tvcleanzer/models/launcher_look.dart';
import 'package:tvcleanzer/services/adb_package_manager.dart';
import 'package:tvcleanzer/services/demo_tv.dart';

/// The stores' reviewers have no TV: copies must work on the demo one.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('a copy goes back onto the demo TV', () async {
    SharedPreferences.setMockInitialValues({});
    final tv = DemoTv.device(), api = AdbPackageManager();
    await api.applyLauncherLook(tv, const LauncherLook());
    final copy = await api.launcherBackup(tv);
    await api.applyLauncherLook(tv, LauncherLook.proPremium, only: '--ei style 2 --ez clean true --ez cinema true');
    expect((await api.launcherState(tv)).settings['style'], '2');
    expect((await api.launcherState(tv)).settings['clean'], anyOf('1', 'true'));
    expect(await api.launcherRestore(tv, copy), isTrue);
    expect((await api.launcherState(tv)).settings['style'], '0');
    expect((await api.launcherState(tv)).settings['clean'], isNull);
  });
}
