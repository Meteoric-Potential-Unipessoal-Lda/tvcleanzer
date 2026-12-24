import 'package:flutter/material.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../models/tv_device.dart';
import '../services/adb_package_manager.dart';
import '../state/current_tv.dart';
import '../state/history.dart';
import 'home_screen.dart';
import 'help_screen.dart';
import '../theme/app_theme.dart';

import '../l10n/l10n.dart';
class HistoryScreen extends ConsumerStatefulWidget {
  const HistoryScreen({super.key});
  @override
  ConsumerState<HistoryScreen> createState() => _HistoryScreenState();
}

class _HistoryScreenState extends ConsumerState<HistoryScreen> {
  final Set<String> _busy = {};
  bool _restoringAll = false;
  /// 1.3.329: only this TV's records (Alexey Boyko: «сейчас они просто все вперемешку»); null = all.
  String? _tvFilter;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _syncCurrent());
  }

  /// History the phone lost (reinstall, Telegram APK ↔ store app) comes back from the TV.
  void _syncCurrent() {
    final tv = ref.read(currentTvProvider);
    if (mounted && tv != null && !tv.isDemo) ref.read(historyProvider.notifier).syncWithTv(tv);
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<TvDevice?>(currentTvProvider, (prev, next) {
      if (next != null && prev?.id != next.id) _syncCurrent();
    });
    final all = ref.watch(historyProvider);
    final tvs = <String, String>{};
    for (final r in all) {
      tvs.putIfAbsent(r.tvIp, () => r.tvName.isEmpty ? r.tvIp : r.tvName);
    }
    if (_tvFilter != null && !tvs.containsKey(_tvFilter)) _tvFilter = null;
    final records = _tvFilter == null ? all : all.where((r) => r.tvIp == _tvFilter).toList();
    return Scaffold(
      appBar: AppBar(title: Text(tr('История')), actions: const [HelpButton(), Gap(8)]),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
        children: [
          _restoreAllCard(),
          const Gap(12),
          if (tvs.length > 1) ...[
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: Row(children: [
                Padding(
                  padding: const EdgeInsets.only(right: 8),
                  child: ChoiceChip(
                    label: Text(tr('Все телевизоры')),
                    selected: _tvFilter == null,
                    onSelected: (_) => setState(() => _tvFilter = null),
                  ),
                ),
                for (final e in tvs.entries)
                  Padding(
                    padding: const EdgeInsets.only(right: 8),
                    child: ChoiceChip(
                      label: Text(e.value),
                      selected: _tvFilter == e.key,
                      onSelected: (_) => setState(() => _tvFilter = e.key),
                    ),
                  ),
              ]),
            ),
            const Gap(12),
          ],
          if (records.isEmpty)
            _empty()
          else
            for (var i = 0; i < records.length; i++)
              Padding(
                padding: const EdgeInsets.only(bottom: 12),
                child: _card(records[i])
                    .animate(delay: (i * 50).ms)
                    .fadeIn(duration: 250.ms)
                    .slideY(begin: .08, end: 0, duration: 250.ms),
              ),
        ],
      ),
    );
  }

  static String _hostOf(String id) => id.contains(':') ? id.substring(0, id.lastIndexOf(':')) : id;

  /// «Вернуть всё скрытое»: works from the TV itself, so also after a reinstall, on another
  /// phone or when History lost records (a chat report: the TV could not be put back).
  Widget _restoreAllCard() {
    final tv = ref.watch(currentTvProvider);
    final sub = TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4);
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          Icon(Icons.settings_backup_restore_rounded, color: AppColors.accent, size: 22),
          const Gap(10),
          Expanded(
            child: Text(tr('Вернуть всё скрытое'),
                style: AppFonts.syne(fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.fg)),
          ),
        ]),
        const Gap(6),
        Text(tr('Даже без истории: TVCleanzer проверит сам телевизор и включит всё, что мог на нём скрыть. Стандартный главный экран возвращается на вкладке «Лаунчер».'),
            style: sub),
        const Gap(10),
        if (tv == null)
          Text(tr('Выберите телевизор на вкладке «Очистка».'),
              style: TextStyle(fontSize: 13, color: AppColors.fgMuted))
        else
          SizedBox(
            width: double.infinity,
            child: OutlinedButton.icon(
              onPressed: _restoringAll ? null : () => _restoreAll(tv),
              icon: _restoringAll
                  ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.restore_rounded, size: 18),
              label: Text(tr('Вернуть всё')),
            ),
          ),
      ]),
    );
  }

  Future<void> _restoreAll(TvDevice tv) async {
    final name = tv.shortName.isEmpty ? tv.ipAddress : tv.shortName;
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Вернуть всё на «{0}»?', [name])),
        content: Text(tr('Включим все приложения, которые TVCleanzer мог скрыть на этом телевизоре, и вернём обычную скорость анимаций. Ваши приложения и лаунчер останутся.')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Отмена'))),
          TextButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Вернуть всё'))),
        ],
      ),
    );
    if (yes != true || !mounted) return;
    setState(() => _restoringAll = true);
    String msg;
    try {
      final host = tv.ipAddress;
      final known = <String>{
        for (final r in ref.read(historyProvider))
          if (!r.isBoost && _hostOf(r.tvIp) == host) ...r.packages,
      };
      final res = await ref.read(adbServiceProvider).restoreAllHidden(tv, known: known);
      if (res.failed.isEmpty) await ref.read(historyProvider.notifier).markAllRestoredFor(host);
      msg = [
        if (res.restored.isEmpty && res.failed.isEmpty && !res.animations)
          tr('Скрытых приложений нет: телевизор уже как был.'),
        if (res.restored.isNotEmpty) tr('Вернули приложений: {0}.', [res.restored.length]),
        if (res.animations) tr('Анимации снова обычной скорости.'),
        if (res.failed.isNotEmpty)
          tr('Не вернулись: {0}. Их больше нет на телевизоре — установите заново из магазина приложений.', [res.failed.map(res.labelOf).join(', ')]),
      ].join(' ');
      if (res.locked.isNotEmpty && mounted) {
        setState(() => _restoringAll = false);
        await _lockedDialog(tv, res);
      }
    } catch (_) {
      msg = tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
    if (!mounted) return;
    setState(() => _restoringAll = false);
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg), duration: const Duration(seconds: 6)));
  }

  /// Apps the TV itself switched off: ADB can't turn them on, the TV's settings page can.
  Future<void> _lockedDialog(TvDevice tv, RestoreAllResult res) => showDialog<void>(
        context: context,
        builder: (c) => AlertDialog(
          title: Text(tr('Включите на телевизоре')),
          content: SingleChildScrollView(
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(tr('Эти приложения выключил сам телевизор, и включить их можно только в его настройках. Нажмите «Открыть» — на ТВ откроется страница приложения, там выберите «Включить».')),
              const Gap(12),
              for (final p in res.locked)
                Row(children: [
                  Expanded(child: Text(res.labelOf(p), style: const TextStyle(fontWeight: FontWeight.w600))),
                  TextButton(
                    onPressed: () => ref.read(adbServiceProvider).openAppSettings(tv, p),
                    child: Text(tr('Открыть')),
                  ),
                ]),
            ]),
          ),
          actions: [TextButton(onPressed: () => Navigator.pop(c), child: Text(tr('Готово')))],
        ),
      );

  Widget _empty() => Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Icon(Icons.history_rounded, size: 56, color: AppColors.fgMuted),
            const Gap(16),
            Text(tr('Пока пусто'),
                style: AppFonts.syne(
                    fontSize: 18, fontWeight: FontWeight.w700, color: AppColors.fg)),
            const Gap(8),
            Text(
              tr('После очистки здесь появится список скрытых приложений. Их можно вернуть в любой момент.'),
              textAlign: TextAlign.center,
              style: TextStyle(color: AppColors.fgMid, height: 1.5),
            ),
          ]),
        ),
      );

  Widget _card(CleanRecord r) {
    final busy = _busy.contains(r.id);
    final boost = r.isBoost;
    final sub = TextStyle(fontSize: 13, color: AppColors.fgMid);
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          Container(
            width: 40,
            height: 40,
            decoration: BoxDecoration(
              color: AppColors.accentDim,
              borderRadius: BorderRadius.circular(10),
            ),
            child: Icon(boost ? Icons.bolt_rounded : Icons.tv_rounded,
                color: AppColors.accent, size: 22),
          ),
          const Gap(12),
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(boost ? tr('Ускорение · {0}', [r.tvName]) : r.tvName,
                  style: AppFonts.syne(
                      fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.fg)),
              Text(_fmt(r.date),
                  style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
            ]),
          ),
          _badge(r),
        ]),
        if (boost) ...[
          const Gap(8),
          Text(tr('Свободная память: {0} → {1} МБ', [r.ramBeforeMb, r.ramAfterMb]), style: sub),
          if (r.cacheFreedMb > 0) Text(tr('Очищено кэша: {0} МБ', [r.cacheFreedMb]), style: sub),
          if (r.settings.isNotEmpty) Text(tr('Анимации ускорены до 0.5×'), style: sub),
          const Gap(8),
        ],
        if (r.savedMb > 0) ...[
          const Gap(8),
          Text(tr('Освобождено около {0} МБ', [r.savedMb]),
              style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
        ],
        if (!boost) Material(
          // Own Material: the card's background would hide the tile's ink.
          type: MaterialType.transparency,
          child: Theme(
          data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
          child: ExpansionTile(
            tilePadding: EdgeInsets.zero,
            childrenPadding: const EdgeInsets.only(bottom: 8),
            iconColor: AppColors.fgMid,
            collapsedIconColor: AppColors.fgMuted,
            title: Text(tr('Приложения ({0})', [r.packages.length]),
                style: TextStyle(fontSize: 13, color: AppColors.fg)),
            children: [
              for (final p in r.packages)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 3),
                  child: Row(children: [
                    Icon(Icons.circle, size: 6, color: AppColors.fgMuted),
                    const Gap(8),
                    Expanded(
                      child: Text(r.labelOf(p),
                          style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
                    ),
                    if (!r.isBoost && !r.restored)
                      _backOne.contains('${r.id}/$p')
                          ? Icon(Icons.check_rounded, size: 18, color: AppColors.ok)
                          : _busyOne == '${r.id}/$p'
                              ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                              : TextButton(
                                  style: TextButton.styleFrom(
                                    visualDensity: VisualDensity.compact,
                                    padding: const EdgeInsets.symmetric(horizontal: 8),
                                    minimumSize: const Size(0, 30),
                                  ),
                                  onPressed: _busyOne != null || _busy.contains(r.id) ? null : () => _restoreOne(r, p),
                                  child: Text(tr('Вернуть'), style: const TextStyle(fontSize: 12)),
                                ),
                  ]),
                ),
            ],
          ),
        ),
        ),
        if (r.canRestore)
          SizedBox(
            width: double.infinity,
            child: OutlinedButton.icon(
              icon: busy
                  ? const SizedBox(
                      width: 16,
                      height: 16,
                      child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.undo_rounded, size: 18),
              label: Text(busy ? tr('Возвращаем…') : (boost ? tr('Вернуть анимации') : tr('Вернуть всё'))),
              style: OutlinedButton.styleFrom(
                foregroundColor: AppColors.fg,
                side: BorderSide(color: AppColors.cardBd),
                padding: const EdgeInsets.symmetric(vertical: 12),
              ),
              onPressed: busy ? null : () => _confirm(r),
            ),
          ),
      ]),
    );
  }

  Widget _badge(CleanRecord r) {
    final color = r.restored ? AppColors.ok : AppColors.danger;
    final text = r.restored
        ? tr('Возвращено')
        : (r.isBoost ? tr('Ускорено') : tr('Скрыто {0}', [r.packages.length]));
    return AnimatedContainer(
      duration: const Duration(milliseconds: 300),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      decoration: BoxDecoration(
        color: color.withValues(alpha: .12),
        borderRadius: BorderRadius.circular(50),
        border: Border.all(color: color.withValues(alpha: .3)),
      ),
      child: Text(text,
          style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: color)),
    );
  }

  void _confirm(CleanRecord r) {
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.bgCard,
        title: Text(r.isBoost ? tr('Вернуть анимации?') : tr('Вернуть приложения?')),
        content: Text(r.isBoost
            ? tr('Анимации на «{0}» вернутся к прежней скорости. Телевизор должен быть включён и в той же Wi-Fi сети.', [r.tvName])
            : tr('На телевизор «{0}» вернутся {1} скрытых приложений. Телевизор должен быть включён и в той же Wi-Fi сети.', [r.tvName, r.packages.length])),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: Text(tr('Отмена'))),
          FilledButton(
            onPressed: () {
              Navigator.pop(ctx);
              _restore(r);
            },
            child: Text(tr('Вернуть')),
          ),
        ],
      ),
    );
  }

  /// 1.3.332: per-app «Вернуть» — apps of a record already back, and the one on its way.
  final Set<String> _backOne = {};
  String? _busyOne;

  Future<void> _restoreOne(CleanRecord r, String pkg) async {
    final key = '${r.id}/$pkg';
    setState(() => _busyOne = key);
    String message;
    try {
      final ok = await ref.read(adbServiceProvider).restoreOne(_tvFor(r), pkg);
      if (ok) {
        _backOne.add(key);
        if (r.packages.every((p) => _backOne.contains('${r.id}/$p'))) {
          await ref.read(historyProvider.notifier).markRestored(r.id);
        }
        message = AdbPackageManager.rollbackNeedsRestart
            ? tr('«{0}» вернётся после перезагрузки телевизора.', [r.labelOf(pkg)])
            : tr('«{0}» снова на телевизоре.', [r.labelOf(pkg)]);
      } else {
        message = tr('«{0}» вернуть не удалось. Попробуйте ещё раз.', [r.labelOf(pkg)]);
      }
    } catch (_) {
      message = tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
    if (!mounted) return;
    setState(() => _busyOne = null);
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  /// The record's TV as it is connected now (same address, or the same name under a new one).
  TvDevice _tvFor(CleanRecord r) {
    final sep = r.tvIp.lastIndexOf(':');
    final host = sep < 0 ? r.tvIp : r.tvIp.substring(0, sep);
    final cur = ref.read(currentTvProvider);
    final seen = [if (cur != null) cur, ...ref.read(discoveryProvider).devices];
    final now = seen.where((d) => d.ipAddress == host).firstOrNull ??
        seen.where((d) => d.shortName.isNotEmpty && d.shortName == r.tvName).firstOrNull;
    return now ?? (sep < 0
        ? TvDevice.fromAdb(ip: r.tvIp, brand: '', model: '', androidVer: '')
        : TvDevice.fromAdb(
            ip: r.tvIp.substring(0, sep),
            port: int.tryParse(r.tvIp.substring(sep + 1)) ?? 5555,
            brand: '', model: '', androidVer: ''));
  }

  Future<void> _restore(CleanRecord r) async {
    setState(() => _busy.add(r.id));
    String message;
    try {
      final sep = r.tvIp.lastIndexOf(':');
      // Wireless debugging gives the TV a new port after every new pairing code: the port saved
      // with the record is dead by then. Use the same TV as it is connected now (same address).
      final host = sep < 0 ? r.tvIp : r.tvIp.substring(0, sep);
      final cur = ref.read(currentTvProvider);
      final seen = [if (cur != null) cur, ...ref.read(discoveryProvider).devices];
      // 1.3.211: the same TV under a new address. A router gave a Smarttech another address a
      // week after the cleaning: the record still pointed at the old one and «Вернуть всё» said
      // «Телевизор не отвечает» with the TV connected. By name, when the address is not seen.
      final now = seen.where((d) => d.ipAddress == host).firstOrNull ??
          seen.where((d) => d.shortName.isNotEmpty && d.shortName == r.tvName).firstOrNull;
      final tv = now ?? (sep < 0
          ? TvDevice.fromAdb(ip: r.tvIp, brand: '', model: '', androidVer: '')
          : TvDevice.fromAdb(
              ip: r.tvIp.substring(0, sep),
              port: int.tryParse(r.tvIp.substring(sep + 1)) ?? 5555,
              brand: '', model: '', androidVer: ''));
      final api = ref.read(adbServiceProvider);
      bool ok;
      if (r.isBoost) {
        await api.undoBoost(tv, r.settings);
        ok = true;
      } else {
        ok = await api.rollback(tv, r.backupId);
      }
      if (ok) {
        await ref.read(historyProvider.notifier).markRestored(r.id);
        message = r.isBoost
            ? tr('Готово: анимации как раньше.')
            : AdbPackageManager.rollbackNeedsRestart
                ? tr('Готово. Перезагрузите телевизор, чтобы приложения появились.')
                : tr('Готово: приложения вернулись на телевизор.');
      } else {
        message = tr('Часть приложений вернуть не удалось. Попробуйте ещё раз.');
      }
    } catch (_) {
      message = tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');
    }
    if (!mounted) return;
    setState(() => _busy.remove(r.id));
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  static String _fmt(DateTime d) {
    String two(int v) => v.toString().padLeft(2, '0');
    return '${two(d.day)}.${two(d.month)}.${d.year}, ${two(d.hour)}:${two(d.minute)}';
  }
}
