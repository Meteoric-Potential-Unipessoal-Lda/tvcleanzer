import 'widgets/whats_new_card.dart';
import 'state/pro.dart';
import 'dart:io' show Platform;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'l10n/l10n.dart';
import 'services/app_log.dart';
import 'services/supporter.dart';
import 'services/pro_store.dart';
import 'services/tip_jar.dart';
import 'services/tv_names.dart';
import 'screens/splash_screen.dart';
import 'screens/gamepad_screen.dart';
import 'theme/app_theme.dart';
import 'widgets/look_decor.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // 1.3.164: a part of a screen that fails to build or lay out shows as a blank space in a release
  // build (Haier tester: the remote's buttons under the arrows were gone) and «?» said nothing.
  // Now the error goes into «?» with where it happened, and the place says so on the screen.
  FlutterError.onError = (d) {
    final where = (d.stack?.toString() ?? '')
        .split('\n')
        .where((l) => l.contains('package:tvcleanzer/'))
        .take(3)
        .map((l) => l.replaceAll(RegExp(r'^#\d+\s+'), '').trim())
        .join(' ← ');
    // 1.3.203: no frame of ours in the stack («type 'bool' is not a subtype of type 'double?'»,
    // MiTV-MFTR0 owner, 1.3.201): what Flutter itself says it was doing, and the first frame
    final ctx = [d.library, d.context?.toDescription()].whereType<String>().where((s) => s.isNotEmpty).join(', ');
    final first = (d.stack?.toString() ?? '').split('\n').firstWhere((l) => l.trim().isNotEmpty, orElse: () => '')
        .replaceAll(RegExp(r'^#\d+\s+'), '').trim();
    final at = where.isNotEmpty ? where : first;
    AppLog.error('ui', '${d.exceptionAsString()}${ctx.isEmpty ? '' : ' ($ctx)'}${at.isEmpty ? '' : ' @ $at'}');
    FlutterError.presentError(d);
  };
  ErrorWidget.builder = (d) => Container(
        padding: const EdgeInsets.all(8),
        color: const Color(0x33FF5252),
        child: Text(tr('Ошибка на экране. Нажмите «?» → «Сообщить о проблеме» и пришлите отчёт.'),
            style: const TextStyle(fontSize: 12, color: Color(0xFFFFFFFF))),
      );
  await WhatsNew.init(); // 1.3.307: first, while a new install still has no settings
  initLanguage();
  await Pro.load();
  await TvNames.load();

  // 1.3.166: Android 15+ draws the app under the navigation bar (edge to edge, forced for our
  // target SDK). Without asking for it the app was not told how tall the bar is: with three-button
  // navigation the bottom tabs and the «?» sheet («Сообщить о проблеме» hidden) went under it
  // (Samsung S24, Haier tester; Danil: «текст заходит за меню навигации»). Edge to edge on
  // purpose: the bars are transparent and their height reaches SafeArea.
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  // Keep status bar translucent and use light icons on dark bg
  SystemChrome.setSystemUIOverlayStyle(const SystemUiOverlayStyle(
    statusBarColor: Colors.transparent,
    statusBarIconBrightness: Brightness.light,
    statusBarBrightness: Brightness.dark,
    systemNavigationBarColor: Colors.transparent,
    systemNavigationBarDividerColor: Colors.transparent,
    systemNavigationBarIconBrightness: Brightness.light,
    systemNavigationBarContrastEnforced: false,
  ));

  SystemChrome.setPreferredOrientations([
    DeviceOrientation.portraitUp,
    DeviceOrientation.portraitDown,
  ]);

  // Store builds: listen for tip purchases from the start (the store may finish one later).
  TipJar.instance.init();
  ProStore.instance.init();
  // 1.3.303: the supporter level kept on the phone; asks the server when it is time
  Supporter.instance.init();

  // 1.3.304: the look (colours, decorations) is known before the first frame
  await AppLookController.instance.init();

  runApp(
    const ProviderScope(child: TvCleanzerApp()),
  );
}

class TvCleanzerApp extends StatelessWidget {
  const TvCleanzerApp({super.key});

  @override
  Widget build(BuildContext context) {
    // 1.3.304: a change of the look («Оформление») rebuilds every screen in place
    return RebuildOnLook(builder: (context) => MaterialApp(
      title: kIsProBuild ? 'TVCleanzer Pro' : 'TVCleanzer',
      debugShowCheckedModeBanner: false,
      theme: AppTheme.buildTheme(),
      home: const SplashScreen(),
      locale: Locale(appLanguage),
      supportedLocales: [for (final l in supportedLanguages) Locale(l)],
      localizationsDelegates: const [
        GlobalMaterialLocalizations.delegate,
        GlobalWidgetsLocalizations.delegate,
        GlobalCupertinoLocalizations.delegate,
      ],
      // 1.3.166: nothing under the phone's navigation bar — screens, sheets and dialogs end above
      // it (the bar's strip shows the app's background)
      builder: (context, child) => _DesktopFrame(
        // the look's decorations lie over every screen, sheet and dialog and take no touches
        child: LookDecorLayer(
          child: Platform.isAndroid
              ? ColoredBox(
                  color: AppColors.bg,
                  child: SafeArea(top: false, left: false, right: false, child: _capText(context, child!)),
                )
              : _capText(context, child!),
        ),
      ),
    ));
  }
}

/// On a PC window the phone layout stays a centered column: the whole
/// navigator (sheets and dialogs too) lives inside it.
class _DesktopFrame extends StatelessWidget {
  const _DesktopFrame({required this.child});
  final Widget child;
  static const _maxWidth = 520.0;

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<bool>(
      // 1.3.342: the gamepad (a phone on its side) takes the whole screen
      valueListenable: GamepadScreen.open,
      builder: (context, full, _) => full ? child : _framed(context));

  Widget _framed(BuildContext context) {
    final mq = MediaQuery.of(context);
    if (mq.size.width <= _maxWidth + 80) return child;
    return ColoredBox(
      // around the phone-wide column: the look's background, a little darker
      color: Color.lerp(AppColors.bg, const Color(0xFF000000), .35)!,
      child: Center(
        child: Container(
          width: _maxWidth,
          decoration: const BoxDecoration(
            boxShadow: [BoxShadow(color: Color(0x66000000), blurRadius: 40)],
          ),
          child: MediaQuery(
            data: mq.copyWith(size: Size(_maxWidth, mq.size.height)),
            child: ClipRect(child: child),
          ),
        ),
      ),
    );
  }
}

/// 1.3.307: the phone's «large text» grows ours no further than 1.3 times. Past that, rows and
/// buttons cut their words off (bomz: «половину текста не видно» with enlarged text).
Widget _capText(BuildContext context, Widget child) {
  final mq = MediaQuery.of(context);
  return MediaQuery(data: mq.copyWith(textScaler: mq.textScaler.clamp(maxScaleFactor: 1.3)), child: child);
}
