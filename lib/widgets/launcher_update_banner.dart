import 'package:flutter/material.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../state/current_tv.dart';
import '../theme/app_theme.dart';
import '../screens/diagnostics_screen.dart';

/// A tab the main shell should switch to (RootShell listens): -1 = none.
final rootTabRequest = ValueNotifier<int>(-1);

/// 1.3.259: «Обновите лаунчер» first thing on the main screen when the TV keeps an older
/// TVCleanzer Launcher than the one inside the app (Андрей: newcomers never find the
/// «Лаунчер» tab, and the quiet auto-update waits until our launcher is on screen).
/// Checked once per TV and run; «Обновить» opens the «Лаунчер» tab, where the update button is.
class LauncherUpdateBanner extends ConsumerStatefulWidget {
  /// The TVs the main screen lists: a TV not among them is not asked.
  final List<TvDevice> devices;
  const LauncherUpdateBanner({super.key, required this.devices});

  @override
  ConsumerState<LauncherUpdateBanner> createState() => _LauncherUpdateBannerState();
}

class _LauncherUpdateBannerState extends ConsumerState<LauncherUpdateBanner> {
  /// TV id → the launcher's versionCode found this run (0: none, or the TV did not answer).
  static final Map<String, int> _found = {};
  static final Set<String> _closed = {};
  static final Set<String> _asking = {};
  /// 1.3.335: TV id → problems «Диагностика» found this run (the update itself left out).
  static final Map<String, int> _diag = {};

  static String _lv(int v) => '${v ~/ 100}.${(v % 100).toString().padLeft(2, '0')}';

  Future<void> _check(TvDevice tv) async {
    if (!_asking.add(tv.id)) return;
    var v = 0;
    // 1.3.346: taken before any wait. The tab was left during the 3 s pause (CHiQ AI PONT report:
    // «Bad state: Cannot use "ref" after the widget was disposed»), the read threw, and the TV was
    // noted as having no launcher for the rest of the run: no update banner, no quiet diagnosis.
    final api = ref.read(adbServiceProvider);
    try {
      // after the TV list and the scan have had the connection first
      await Future<void>.delayed(const Duration(seconds: 3));
      if (!mounted) {
        _asking.remove(tv.id); // asked again when the screen is back
        return;
      }
      if (await api.isLauncherInstalled(tv)) v = await api.launcherVersion(tv);
    } catch (e) {
      AppLog.error('launcher banner', e);
    }
    _found[tv.id] = v;
    _asking.remove(tv.id);
    if (mounted) setState(() {});
    // 1.3.335: a quiet check after it — the owner sees «Найдена проблема» before asking
    if (v > 0 && !_diag.containsKey(tv.id)) {
      _diag[tv.id] = 0;
      try {
        final c = await api.diagnose(tv);
        final bad = c.where((x) => !x.ok && x.id != 'keys').length;
        diagProblems.value = bad;
        _diag[tv.id] = c.where((x) => !x.ok && x.id != 'version' && x.id != 'keys').length;
      } catch (e) {
        AppLog.error('diagnose', e);
      }
      if (mounted) setState(() {});
    }
  }

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    if (tv == null || tv.isDemo || _closed.contains(tv.id) || !widget.devices.any((d) => d.id == tv.id)) {
      return const SizedBox.shrink();
    }
    final v = _found[tv.id];
    if (v == null) {
      _check(tv);
      return const SizedBox.shrink();
    }
    if (v > 0 && v >= AdbPackageManager.bundledLauncherVersion && (_diag[tv.id] ?? 0) > 0) return _diagBanner(tv);
    if (v <= 0 || v >= AdbPackageManager.bundledLauncherVersion) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Container(
        padding: const EdgeInsets.fromLTRB(16, 14, 8, 10),
        decoration: BoxDecoration(
          color: AppColors.accentDim,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AppColors.accent.withValues(alpha: .35)),
        ),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            Icon(Icons.tv_rounded, color: AppColors.accent, size: 20),
            const Gap(10),
            Expanded(child: Text(tr('Обновите лаунчер на телевизоре'),
                style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w600, fontSize: 15))),
          ]),
          const Gap(6),
          Text(tr('На телевизоре {0}, в приложении {1}. Избранное и настройки сохранятся.',
                  [_lv(v), _lv(AdbPackageManager.bundledLauncherVersion)]),
              style: TextStyle(color: AppColors.fgMid, fontSize: 12, height: 1.4)),
          Row(mainAxisAlignment: MainAxisAlignment.end, children: [
            TextButton(
              onPressed: () => setState(() => _closed.add(tv.id)),
              child: Text(tr('Позже')),
            ),
            FilledButton(
              onPressed: () {
                setState(() => _closed.add(tv.id));
                rootTabRequest.value = 1; // «Лаунчер»: its «Обновить лаунчер на ТВ» button
              },
              child: Text(tr('Обновить')),
            ),
          ]),
        ]),
      ).animate().fadeIn(duration: 300.ms),
    );
  }

  /// 1.3.335: «Диагностика» found something on this TV.
  Widget _diagBanner(TvDevice tv) => Padding(
        padding: const EdgeInsets.only(bottom: 12),
        child: Container(
          padding: const EdgeInsets.fromLTRB(16, 14, 8, 10),
          decoration: BoxDecoration(
            color: AppColors.warn.withValues(alpha: .12),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppColors.warn.withValues(alpha: .4)),
          ),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Row(children: [
              Icon(Icons.medical_services_rounded, color: AppColors.warn, size: 20),
              const Gap(10),
              Expanded(child: Text(tr('Найдена проблема с лаунчером'),
                  style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w600, fontSize: 15))),
            ]),
            const Gap(6),
            Text(tr('Найдёт, что мешает лаунчеру, и исправит'),
                style: TextStyle(color: AppColors.fgMid, fontSize: 12, height: 1.4)),
            Row(mainAxisAlignment: MainAxisAlignment.end, children: [
              TextButton(
                onPressed: () => setState(() => _closed.add(tv.id)),
                child: Text(tr('Позже')),
              ),
              FilledButton(
                onPressed: () {
                  setState(() => _closed.add(tv.id));
                  Navigator.push(context, MaterialPageRoute(builder: (_) => const DiagnosticsScreen()));
                },
                child: Text(tr('Диагностика')),
              ),
            ]),
          ]),
        ).animate().fadeIn(duration: 300.ms),
      );
}
