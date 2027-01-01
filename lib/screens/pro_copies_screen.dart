import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/adb_package_manager.dart';
import '../services/adb_client.dart';
import '../services/app_log.dart';
import '../state/current_tv.dart';
import '../state/pro.dart';
import '../state/pro_copies.dart';
import '../theme/app_theme.dart';
import 'pro_unlock_screen.dart';

/// TVCleanzer Pro «Копии и сцены»: every setting of the launcher kept on the phone under a name,
/// put back in one tap, or onto another TV.
class ProCopiesScreen extends ConsumerStatefulWidget {
  const ProCopiesScreen({super.key});
  @override
  ConsumerState<ProCopiesScreen> createState() => _ProCopiesScreenState();
}

class _ProCopiesScreenState extends ConsumerState<ProCopiesScreen> {
  String? _busy; // the id being put on the TV, '' while a copy is made

  @override
  void initState() {
    super.initState();
    ProCopies.load();
  }

  void _say(String s) {
    if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(s)));
  }

  bool _unlocked() {
    if (Pro.openFor(ref.read(currentTvProvider))) return true;
    Navigator.push(context, MaterialPageRoute(builder: (_) => const ProUnlockScreen()));
    return false;
  }

  /// The TV to work with, or null with the reason said.
  Future<TvDevice?> _tv() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) {
      _say(tr('Сначала подключите телевизор.'));
      return null;
    }
    final v = await ref.read(adbServiceProvider).launcherVersion(tv).catchError((_) => 0);
    if (v < AdbPackageManager.backupLauncher) {
      _say(tr('Сначала установите или обновите лаунчер на телевизоре.'));
      return null;
    }
    return tv;
  }

  Future<String?> _askName(String title, String value) {
    final c = TextEditingController(text: value);
    return showDialog<String>(
      context: context,
      builder: (d) => AlertDialog(
        title: Text(title),
        content: TextField(
            controller: c, autofocus: true, maxLength: 40,
            decoration: InputDecoration(hintText: tr('Например: Вечер, Дети, Дача')),
            onSubmitted: (v) => Navigator.pop(d, v.trim())),
        actions: [
          TextButton(onPressed: () => Navigator.pop(d), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(d, c.text.trim()), child: Text(tr('Готово'))),
        ],
      ),
    );
  }

  Future<void> _make() async {
    if (_busy != null || !_unlocked()) return;
    final name = await _askName(tr('Новая копия'), '');
    if (name == null || !mounted) return;
    setState(() => _busy = '');
    try {
      final tv = await _tv();
      if (tv == null) return;
      final data = await ref.read(adbServiceProvider).launcherBackup(tv);
      await ProCopies.add(name.isEmpty ? tr('Копия') : name, tv.shortName, tv.id, data);
      _say(tr('Копия сохранена в телефоне.'));
    } catch (e) {
      AppLog.error('pro copy', e);
      _say(e is AdbException ? e.message : tr('Не получилось: телевизор не отвечает.'));
    } finally {
      if (mounted) setState(() => _busy = null);
    }
  }

  Future<void> _apply(ProCopy c) async {
    if (_busy != null || !_unlocked()) return;
    setState(() => _busy = c.id);
    try {
      final tv = await _tv();
      if (tv == null || !mounted) return;
      final other = c.tvId != tv.id;
      final yes = await showDialog<bool>(
        context: context,
        builder: (d) => AlertDialog(
          title: Text(tr('Применить «{0}»?', [c.name])),
          content: Text(other
              ? tr('Копия с другого телевизора. Вид, избранное и настройки перейдут на «{0}». Входы HDMI, кнопки пульта и ярлыки останутся свои.', [tv.shortName])
              : tr('Настройки лаунчера на «{0}» станут как в копии.', [tv.shortName])),
          actions: [
            TextButton(onPressed: () => Navigator.pop(d, false), child: Text(tr('Отмена'))),
            FilledButton(onPressed: () => Navigator.pop(d, true), child: Text(tr('Применить'))),
          ],
        ),
      );
      if (yes != true) return;
      final ok = await ref.read(adbServiceProvider).launcherRestore(tv, c.data, other: other);
      _say(ok ? tr('Готово: «{0}» на телевизоре.', [c.name]) : tr('Телевизор не принял копию. Ничего не изменилось.'));
    } catch (e) {
      AppLog.error('pro restore', e);
      _say(tr('Не получилось: телевизор не отвечает.'));
    } finally {
      if (mounted) setState(() => _busy = null);
    }
  }

  Future<void> _paste() async {
    final t = (await Clipboard.getData('text/plain'))?.text ?? '';
    final c = ProCopy.fromCode(t);
    if (c == null) return _say(tr('В буфере нет кода копии.'));
    await ProCopies.add(c.$1.isEmpty ? tr('Копия') : c.$1, tr('Из кода'), '', c.$2);
  }

  Future<void> _menu(ProCopy c, String v) async {
    if (v == 'name') {
      final n = await _askName(tr('Переименовать'), c.name);
      if (n != null && n.isNotEmpty) await ProCopies.rename(c, n);
    } else if (v == 'code') {
      await Clipboard.setData(ClipboardData(text: c.code));
      _say(tr('Код скопирован. В нём список приложений и город погоды.'));
    } else if (v == 'del') {
      final yes = await showDialog<bool>(
        context: context,
        builder: (d) => AlertDialog(
          title: Text(tr('Удалить копию «{0}»?', [c.name])),
          actions: [
            TextButton(onPressed: () => Navigator.pop(d, false), child: Text(tr('Отмена'))),
            FilledButton(onPressed: () => Navigator.pop(d, true), child: Text(tr('Удалить копию'))),
          ],
        ),
      );
      if (yes == true) await ProCopies.remove(c);
    }
  }

  static String _when(DateTime d) =>
      '${d.day.toString().padLeft(2, '0')}.${d.month.toString().padLeft(2, '0')}.${d.year}, '
      '${d.hour.toString().padLeft(2, '0')}:${d.minute.toString().padLeft(2, '0')}';

  @override
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(title: Text(tr('Копии и сцены')), actions: [
          IconButton(icon: const Icon(Icons.content_paste_rounded), tooltip: tr('Вставить код копии'), onPressed: _paste),
        ]),
        body: ValueListenableBuilder<List<ProCopy>>(
          valueListenable: ProCopies.list,
          builder: (_, all, __) => ListView(padding: const EdgeInsets.fromLTRB(16, 8, 16, 32), children: [
            Text(tr('Все настройки лаунчера под одним именем: вид, избранное, скрытые приложения, погода. Сделайте «Вечер», «Дети» или перенесите всё на второй телевизор.'),
                style: TextStyle(color: AppColors.fgMid, height: 1.45)),
            const Gap(16),
            FilledButton.icon(
              onPressed: _busy == null ? _make : null,
              icon: _busy == ''
                  ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.add_rounded),
              label: Text(tr('Сохранить то, что сейчас на ТВ')),
            ),
            const Gap(20),
            for (final c in all)
              Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: Material(
                  color: AppColors.bgCard,
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16), side: BorderSide(color: AppColors.cardBd)),
                  clipBehavior: Clip.antiAlias,
                  child: ListTile(
                    contentPadding: const EdgeInsets.fromLTRB(16, 6, 4, 6),
                    onTap: () => _apply(c),
                    leading: _busy == c.id
                        ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2))
                        : Icon(Icons.layers_rounded, color: AppColors.accent),
                    title: Text(c.name, style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w700)),
                    subtitle: Text('${c.tv} · ${_when(c.at)}', style: TextStyle(color: AppColors.fgMuted, fontSize: 12.5)),
                    trailing: PopupMenuButton<String>(
                      icon: Icon(Icons.more_vert_rounded, color: AppColors.fgMuted),
                      onSelected: (v) => _menu(c, v),
                      itemBuilder: (_) => [
                        PopupMenuItem(value: 'name', child: Text(tr('Переименовать'))),
                        PopupMenuItem(value: 'code', child: Text(tr('Скопировать код'))),
                        PopupMenuItem(value: 'del', child: Text(tr('Удалить копию'))),
                      ],
                    ),
                  ),
                ),
              ),
            const Gap(8),
            Text(tr('Не входят: PIN детского режима, свои фото, видео и музыка.'),
                style: TextStyle(color: AppColors.fgMuted, fontSize: 12.5, height: 1.4)),
          ]),
        ),
      );
}
