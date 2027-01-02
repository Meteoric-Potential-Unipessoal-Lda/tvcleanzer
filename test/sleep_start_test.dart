import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/services/adb_package_manager.dart';
import 'package:tvcleanzer/state/remote.dart';

void main() {
  test('the sleep timer ignores the hang-up before it starts anything', () {
    final c = AdbPackageManager.sleepStart('echo 1');
    expect(c.startsWith("trap '' HUP; "), isTrue);
    expect(c.indexOf('echo runs'), greaterThan(c.indexOf('setsid')));
    expect(Process.runSync('sh', ['-n', '-c', c]).exitCode, 0);
    expect(Process.runSync('sh', ['-n', '-c', RemoteController.powerCmd]).exitCode, 0);
  });
}
