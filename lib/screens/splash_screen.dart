import 'package:flutter/material.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../state/pro.dart' show kIsProBuild;
import '../widgets/pro_badge.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/package_db.dart';
import '../state/current_tv.dart';
import '../state/history.dart';
import '../state/launcher_skin_state.dart';
import '../theme/app_theme.dart';
import 'onboarding_screen.dart';
import 'root_shell.dart';

import '../l10n/l10n.dart';
/// Animated loader shown right after the native splash. Loads saved state
/// and prepares the ADB key (the first launch spends a few seconds on it).
class SplashScreen extends ConsumerStatefulWidget {
  const SplashScreen({super.key});
  @override
  ConsumerState<SplashScreen> createState() => _SplashScreenState();
}

class _SplashScreenState extends ConsumerState<SplashScreen> {
  String _status = tr('Загружаем…');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _init());
  }

  Future<void> _init() async {
    final started = DateTime.now();
    await Future.wait([
      ref.read(historyProvider.notifier).load(),
      ref.read(currentTvProvider.notifier).load(),
      ref.read(selectedSkinProvider.notifier).load(),
    ]);
    // Database update in the background: never delays the start.
    PackageDb.refresh().then((newer) {
      if (newer) AdbPackageManager.resetDb();
    });
    if (!await AdbClient.hasKeys() && mounted) {
      setState(() => _status = tr('Создаём ключ для подключения к ТВ…'));
    }
    try {
      await AdbClient.warmUp();
    } catch (_) {
      // Will be retried on the first connection.
    }
    // Keep the animation on screen long enough to read, but no longer.
    // first run without a TV: the step-by-step connection guide before anything else
    final first = await OnboardingScreen.needed(hasTv: ref.read(currentTvProvider) != null);
    final left = const Duration(milliseconds: 1400) - DateTime.now().difference(started);
    if (left > Duration.zero) await Future.delayed(left);
    if (!mounted) return;
    Navigator.of(context).pushReplacement(PageRouteBuilder(
      transitionDuration: const Duration(milliseconds: 450),
      pageBuilder: (_, __, ___) => first ? const OnboardingScreen(firstRun: true) : const RootShell(),
      transitionsBuilder: (_, anim, __, child) => FadeTransition(
        opacity: CurvedAnimation(parent: anim, curve: Curves.easeOut),
        child: child,
      ),
    ));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.bg,
      body: Stack(children: [
        // Soft accent glow behind the logo
        Center(
          child: Container(
            width: 260,
            height: 260,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              gradient: RadialGradient(colors: [
                AppColors.accent.withValues(alpha: .22),
                AppColors.accent.withValues(alpha: 0),
              ]),
            ),
          )
              .animate(onPlay: (c) => c.repeat(reverse: true))
              .scale(
                begin: const Offset(.85, .85),
                end: const Offset(1.1, 1.1),
                duration: 1600.ms,
                curve: Curves.easeInOut,
              ),
        ),
        Center(
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(28),
              child: Image.asset(kIsProBuild ? 'assets/icon/icon_pro.png' : 'assets/icon/icon.png', width: 112, height: 112),
            )
                .animate()
                .scale(
                  begin: const Offset(.6, .6),
                  duration: 650.ms,
                  curve: Curves.elasticOut,
                )
                .fadeIn(duration: 300.ms)
                .then(delay: 200.ms)
                .shimmer(duration: 1200.ms, color: Colors.white24),
            const Gap(24),
            Row(mainAxisSize: MainAxisSize.min, children: [
              Text('TVCleanzer',
                  style: AppFonts.logo(
                      fontSize: 30,
                      fontWeight: FontWeight.w800,
                      color: AppColors.fg,
                      letterSpacing: -.5)),
              if (kIsProBuild) const Padding(padding: EdgeInsets.only(left: 10), child: ProBadge(size: 13)),
            ])
                .animate()
                .fadeIn(delay: 250.ms, duration: 400.ms)
                .slideY(begin: .3, end: 0, curve: Curves.easeOutCubic),
            const Gap(6),
            Text(tr('Чистый телевизор без лишнего'),
                    style: TextStyle(color: AppColors.fgMid, fontSize: 14))
                .animate()
                .fadeIn(delay: 400.ms, duration: 400.ms),
          ]),
        ),
        Positioned(
          left: 0,
          right: 0,
          bottom: 72,
          child: Column(children: [
            const _DotsLoader(),
            const Gap(14),
            AnimatedSwitcher(
              duration: const Duration(milliseconds: 250),
              child: Text(_status,
                  key: ValueKey(_status),
                  style: TextStyle(color: AppColors.fgMuted, fontSize: 12)),
            ),
          ]).animate().fadeIn(delay: 500.ms),
        ),
      ]),
    );
  }
}

class _DotsLoader extends StatelessWidget {
  const _DotsLoader();
  @override
  Widget build(BuildContext context) {
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: List.generate(3, (i) {
        return Container(
          width: 8,
          height: 8,
          margin: const EdgeInsets.symmetric(horizontal: 4),
          decoration: BoxDecoration(
              color: AppColors.accent, shape: BoxShape.circle),
        )
            .animate(onPlay: (c) => c.repeat())
            .scaleXY(begin: .5, end: 1, delay: (i * 160).ms, duration: 420.ms, curve: Curves.easeOut)
            .then()
            .scaleXY(begin: 1, end: .5, duration: 420.ms, curve: Curves.easeIn);
      }),
    );
  }
}
