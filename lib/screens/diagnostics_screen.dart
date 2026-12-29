import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../services/adb_package_manager.dart';
import '../state/current_tv.dart';
import '../state/launcher_look_state.dart';
import '../state/launcher_skin_state.dart';
import '../theme/app_theme.dart';
import 'help_screen.dart';

/// 1.3.335: problems found by the last check, for the red dot on «Помощь».
final diagProblems = ValueNotifier<int>(0);

/// 1.3.335 «Диагностика»: what keeps the launcher from Home on this TV, with a fix for each.
/// Problems first, the green lines folded below, then «Проверить «Домой»».
class DiagnosticsScreen extends ConsumerStatefulWidget {
  const DiagnosticsScreen({super.key});
  @override
  ConsumerState<DiagnosticsScreen> createState() => _DiagnosticsScreenState();
}

class _DiagnosticsScreenState extends ConsumerState<DiagnosticsScreen> {
  List<DiagCase>? _cases;
  String? _error;
  bool _busy = false;
  final _fixing = <String>{};
  bool? _homeOk;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _run());
  }

  Future<void> _run() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) {
      setState(() => _error = tr('Сначала подключитесь к телевизору на вкладке «Очистка».'));
      return;
    }
    setState(() { _busy = true; _error = null; _homeOk = null; });
    try {
      final c = await ref.read(adbServiceProvider).diagnose(tv);
      diagProblems.value = c.where((x) => !x.ok && x.id != 'keys').length;
      if (mounted) setState(() => _cases = c);
    } catch (_) {
      if (mounted) {
        setState(() => _error = tr('Телевизор не отвечает. Проверьте, что он включён, в той же сети Wi-Fi и на нём включена отладка по сети.'));
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<bool> _fix(DiagCase c) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return false;
    setState(() => _fixing.add(c.id));
    var ok = false;
    try {
      final api = ref.read(adbServiceProvider);
      if (c.id == 'version') {
        final data = await rootBundle.load('assets/launcher/tvcleanzer-launcher.apk');
        final apk = Uint8List.sublistView(data);
        await api.installLauncher(tv, apk, ref.read(selectedSkinProvider).id,
            look: ref.read(launcherLookProvider), keepSettings: true);
        ok = true;
      } else if (c.id == 'voice') {
        ok = await api.diagFix(tv, c.id);
        if (ok) await api.rebindLauncher(tv);
      } else {
        ok = await api.diagFix(tv, c.id);
      }
    } catch (_) {
      ok = false;
    }
    if (mounted) setState(() => _fixing.remove(c.id));
    return ok;
  }

  /// Left out of «Исправить всё»: the owner may want these as they are.
  static const _byHand = {'mappers', 'keys', 'katniss'};

  Future<void> _fixAll() async {
    for (final c in [...?_cases?.where((x) => !x.ok && x.fix != null && !_byHand.contains(x.id))]) {
      await _fix(c);
    }
    await _run();
  }

  Future<void> _checkHome() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() { _busy = true; _homeOk = null; });
    bool? ok;
    try {
      ok = await ref.read(adbServiceProvider).diagHomeCheck(tv);
    } catch (_) {}
    if (mounted) setState(() { _busy = false; _homeOk = ok; });
  }

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    final cases = _cases ?? const <DiagCase>[];
    final bad = cases.where((c) => !c.ok).toList();
    final good = cases.where((c) => c.ok).toList();
    return Scaffold(
      appBar: AppBar(title: Text(tr('Диагностика')), actions: [
        IconButton(icon: const Icon(Icons.refresh_rounded), tooltip: tr('Проверить ещё раз'), onPressed: _busy ? null : _run),
      ]),
      body: ListView(padding: const EdgeInsets.fromLTRB(16, 4, 16, 32), children: [
        if (tv != null)
          Text('${tv.shortName} · ${tv.ipAddress}', style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
        const Gap(12),
        if (_busy && _cases == null)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 40),
            child: Column(children: [
              const CircularProgressIndicator(),
              const Gap(12),
              Text(tr('Проверяем телевизор…'), style: TextStyle(color: AppColors.fgMid)),
            ]),
          ),
        if (_error != null) ...[
          _card(Icons.wifi_off_rounded, AppColors.danger, _error!, null),
          const Gap(8),
          const ReportButton(),
        ],
        if (_cases != null && _error == null) ...[
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: (bad.isEmpty ? AppColors.ok : AppColors.warn).withValues(alpha: .14),
              borderRadius: BorderRadius.circular(16),
            ),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text(bad.isEmpty ? tr('Проблем не найдено') : tr('Найдено проблем: {0}', [bad.length]),
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: bad.isEmpty ? AppColors.ok : AppColors.warn)),
              if (bad.any((c) => c.fix != null && !_byHand.contains(c.id))) ...[
                const Gap(10),
                FilledButton(
                  onPressed: _busy || _fixing.isNotEmpty ? null : _fixAll,
                  child: Text(tr('Исправить всё')),
                ),
              ],
            ]),
          ),
          const Gap(12),
          for (final c in bad) ...[
            _card(Icons.error_outline_rounded, AppColors.warn, c.title, c.detail,
                action: c.fix == null
                    ? null
                    : OutlinedButton(
                        onPressed: _fixing.contains(c.id) || _busy
                            ? null
                            : () async {
                                final ok = await _fix(c);
                                if (!mounted) return;
                                ScaffoldMessenger.of(context).showSnackBar(SnackBar(
                                    content: Text(ok ? tr('Готово') : tr('Не получилось. Пришлите отчёт через «Помощь».'))));
                                await _run();
                              },
                        child: _fixing.contains(c.id)
                            ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                            : Text(c.fix!),
                      )),
            if (c.id == 'mappers' || c.id == 'katniss')
              Align(
                alignment: Alignment.centerRight,
                child: TextButton(
                  onPressed: _busy || tv == null
                      ? null
                      : () async {
                          final sp = await SharedPreferences.getInstance();
                          await sp.setStringList(AdbPackageManager.diagMuteKey,
                              {...?sp.getStringList(AdbPackageManager.diagMuteKey), '${tv.ipAddress}|${c.title}'}.toList());
                          await _run();
                        },
                  child: Text(tr('Не показывать')),
                ),
              ),
            const Gap(8),
          ],
          if (good.isNotEmpty) ...[
            const Gap(8),
            Text(tr('Всё в порядке'), style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
            const Gap(6),
            for (final c in good)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Row(children: [
                  Icon(Icons.check_circle_rounded, color: AppColors.ok, size: 20),
                  const Gap(10),
                  Expanded(child: Text(c.title)),
                ]),
              ),
          ],
          const Gap(16),
          Divider(color: AppColors.cardBd),
          const Gap(8),
          Text(tr('Проверка кнопки «Домой»: приложение нажмёт её на телевизоре и посмотрит, что открылось.'),
              style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
          const Gap(8),
          OutlinedButton.icon(
            icon: const Icon(Icons.home_rounded),
            label: Text(tr('Проверить «Домой»')),
            onPressed: _busy ? null : _checkHome,
          ),
          if (_homeOk != null) ...[
            const Gap(8),
            Text(_homeOk! ? tr('Работает: «Домой» открывает наш лаунчер ✓') : tr('«Домой» открывает другой экран. Пришлите отчёт через «Помощь».'),
                style: TextStyle(color: _homeOk! ? AppColors.ok : AppColors.warn, fontWeight: FontWeight.w600)),
          ],
        ],
      ]),
    );
  }

  Widget _card(IconData icon, Color color, String title, String? detail, {Widget? action}) => Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: AppColors.bgCard,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: AppColors.cardBd),
        ),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Icon(icon, color: color),
            const Gap(10),
            Expanded(
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(title, style: const TextStyle(fontWeight: FontWeight.w700)),
                if (detail != null && detail.isNotEmpty) ...[
                  const Gap(4),
                  Text(detail, style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
                ],
              ]),
            ),
          ]),
          if (action != null) ...[const Gap(10), action],
        ]),
      );
}
