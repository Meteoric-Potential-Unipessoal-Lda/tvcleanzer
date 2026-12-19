import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tvcleanzer/l10n/l10n.dart';
import 'package:tvcleanzer/models/tv_device.dart';
import 'package:tvcleanzer/screens/faq_screen.dart';
import 'package:tvcleanzer/screens/help_screen.dart';
import 'package:tvcleanzer/screens/home_screen.dart';
import 'package:tvcleanzer/screens/launcher_edit_screen.dart';
import 'package:tvcleanzer/screens/onboarding_screen.dart';
import 'package:tvcleanzer/screens/pair_screen.dart';
import 'package:tvcleanzer/screens/result_screen.dart';
import 'package:tvcleanzer/screens/root_shell.dart';
import 'package:tvcleanzer/models/remote_layout.dart';
import 'package:tvcleanzer/screens/remote_layout_screen.dart';
import 'package:tvcleanzer/screens/remote_screen.dart';
import 'package:tvcleanzer/screens/scan_screen.dart';
import 'package:tvcleanzer/screens/terminal_screen.dart';
import 'package:tvcleanzer/screens/voice_screen.dart';
import 'package:tvcleanzer/screens/vpn_screen.dart';
import 'package:tvcleanzer/services/demo_tv.dart';
import 'package:tvcleanzer/state/current_tv.dart';
import 'package:tvcleanzer/theme/app_theme.dart';
import 'package:tvcleanzer/widgets/look_decor.dart';
import 'package:tvcleanzer/widgets/look_sheet.dart';
import 'package:tvcleanzer/widgets/support_sheet.dart';

/// Renders every screen in every look with the app's own fonts (test/shots/out/*.png) and
/// prints anything that failed to lay out. Run by hand:
///   SHOT_ICONS=<flutter>/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf \
///     flutter test --update-goldens --dart-define=TVC_LANG=ru test/shots/shots_test.dart
/// Without SHOT_ICONS the test is skipped, so the ordinary `flutter test` does not run it.
Future<void> loadFonts() async {
  Future<void> fam(String family, List<String> files) async {
    final l = FontLoader(family);
    for (final f in files) {
      l.addFont(Future.value(ByteData.view(File(f).readAsBytesSync().buffer)));
    }
    await l.load();
  }

  await fam('Inter', [for (final w in [400, 500, 600, 700, 800]) 'assets/fonts/Inter-$w.ttf']);
  await fam('Syne', ['assets/fonts/Syne-700.ttf', 'assets/fonts/Syne-800.ttf']);
  final icons = Platform.environment['SHOT_ICONS'];
  if (icons != null) await fam('MaterialIcons', [icons]);
}

final _nav = GlobalKey<NavigatorState>();

Widget app(Widget home) => ProviderScope(
      child: RebuildOnLook(
        builder: (c) => MaterialApp(
          navigatorKey: _nav,
          debugShowCheckedModeBanner: false,
          theme: AppTheme.buildTheme(),
          builder: (c, child) => LookDecorLayer(child: child!),
          home: home,
        ),
      ),
    );

void main() {
  const lang = String.fromEnvironment('TVC_LANG', defaultValue: 'en');
  final problems = <String>[];
  tearDownAll(() {
    debugPrint('PROBLEMS[$lang]: ${problems.length}');
    for (final p in problems) {
      debugPrint('  $p');
    }
  });

  for (final look in AppLooks.all) {
    testWidgets('screens ${look.id}', skip: !Platform.environment.containsKey('SHOT_ICONS'), (t) async {
      debugDisableShadows = false;
      await loadFonts();
      SharedPreferences.setMockInitialValues({});
      initLanguage();
      t.view.physicalSize = const Size(780, 1688);
      t.view.devicePixelRatio = 2;
      t.view.padding = const FakeViewPadding(top: 94);
      AppLookController.instance.preview(look);
      final old = FlutterError.onError;
      FlutterError.onError = (d) => problems.add('${look.id}: ${d.exceptionAsString().split('\n').first} @ ${d.context?.toDescription() ?? ''}');

      Future<void> settle() async {
        for (var i = 0; i < 6; i++) {
          await t.pump(const Duration(milliseconds: 500));
        }
      }

      Future<void> shot(String name) async {
        await settle();
        final ex = t.takeException();
        if (ex != null) problems.add('${look.id}/$name: ${ex.toString().split('\n').first}');
        await expectLater(find.byType(MaterialApp), matchesGoldenFile('out/${lang}_${look.id}_$name.png'));
      }

      await t.pumpWidget(app(const RootShell()));
      await settle();
      final box = ProviderScope.containerOf(t.element(find.byType(RootShell)));
      final d = DemoTv.device();
      box.read(discoveryProvider.notifier).add(d);
      box.read(currentTvProvider.notifier).select(d);
      for (var i = 0; i < 5; i++) {
        await shot('1tab$i');
        if (i < 4) await t.tapAt(Offset(39.0 + 74 * (i + 1), 844 - 46));
      }
      await t.tapAt(const Offset(39, 844 - 46));
      await settle();

      Future<void> page(String name, Widget w) async {
        _nav.currentState!.push(MaterialPageRoute(builder: (_) => w));
        await shot(name);
        _nav.currentState!.popUntil((r) => r.isFirst);
        await settle();
      }

      Future<void> sheet(String name, void Function(BuildContext) open) async {
        open(_nav.currentContext!);
        await shot(name);
        _nav.currentState!.popUntil((r) => r.isFirst);
        await settle();
      }

      await page('2scan', ScanScreen(device: d));
      await page('2result', ResultScreen(device: d, result: CleanResult(removedCount: 11, savedMb: 100, backupId: 'x', failedPackages: const [], completedAt: DateTime(2026, 12, 18))));
      await page('2resultfail', ResultScreen(device: d, result: CleanResult(removedCount: 3, savedMb: 20, backupId: 'x', failedPackages: const ['com.example.one', 'com.example.two'], completedAt: DateTime(2026, 12, 18))));
      await page('3onboarding', const OnboardingScreen());
      await page('3faq', const FaqScreen());
      await page('3guide', const HelpScreen());
      await page('3pair', const PairScreen());
      await page('4terminal', TerminalScreen(device: d));
      await page('4voice', const VoiceScreen());
      await page('4vpn', const VpnScreen());
      await page('4launcheredit', LauncherEditScreen(tv: d));
      // 1.3.305: «Настроить пульт», and the remote after it
      await page('6layout', const RemoteLayoutScreen());
      await page('6remote', const RemoteScreen());
      // as U.N.Owen set his up: the card in the title, the switch under the pad, «Снимок» and
      // «Голос» next to «Без звука»
      var custom = RemoteLayout.standard.toggled('status').toggled('cast').toggled('b:power').toggled('b:input').toggled('b:recents').toggled('b:sleep');
      custom = custom.sentTo('shot', 'vol').sentTo('voice', 'vol');
      custom = custom.moved(custom.order.indexOf('mode'), custom.order.indexOf('pad') + 1);
      await RemoteLayout.set(custom);
      await page('6remotecustom', const RemoteScreen());
      await page('6layoutcustom', const RemoteLayoutScreen());
      await RemoteLayout.set(RemoteLayout.standard);
      await t.tap(find.byIcon(Icons.help_outline_rounded).first);
      await shot('5help');
      _nav.currentState!.popUntil((r) => r.isFirst);
      await settle();
      await sheet('5look', showLookSheet);
      await sheet('5support', showSupportSheet);
      await t.pumpWidget(const SizedBox());
      await t.pump(const Duration(seconds: 30));
      debugDisableShadows = true;
      FlutterError.onError = old;
    }, timeout: const Timeout(Duration(minutes: 10)));
  }
}
