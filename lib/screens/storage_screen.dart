import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../state/current_tv.dart';
import '../theme/app_theme.dart';

/// 1.3.322: «Память телевизора». Who takes the TV's memory: apps by their data and cache (from the
/// system's own count), and the folders of the shared storage (downloads, films, apps' files) with
/// their sizes. Data can be wiped, files and folders deleted. Asked for after a Haier Android TV
/// DVB was found with 3 MB free and 1.5 GB in one app's data (22.12.2026).
class StorageScreen extends ConsumerStatefulWidget {
  const StorageScreen({super.key});
  @override
  ConsumerState<StorageScreen> createState() => _StorageScreenState();
}

class _StorageScreenState extends ConsumerState<StorageScreen> with SingleTickerProviderStateMixin {
  late final TabController _tabs = TabController(length: 2, vsync: this)
    ..addListener(() {
      if (_tabs.indexIsChanging) return;
      if (_tabs.index == 1 && _files == null && !_filesLoading) {
        _openFolder(_path);
      } else if (mounted) {
        setState(() {}); // Back leaves a folder only on this tab
      }
    });

  AdbPackageManager get _api => ref.read(adbServiceProvider);

  // apps
  TvSpace? _space;
  bool _appsLoading = false;
  String? _appsError;
  final Set<String> _busy = {};
  bool _trimBusy = false;

  // folders
  String _path = AdbPackageManager.sharedRoot;
  List<TvFile>? _files;
  bool _filesLoading = false;
  bool _counting = false;
  String? _filesError;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _loadApps());
  }

  @override
  void dispose() {
    _tabs.dispose();
    super.dispose();
  }

  static String _size(int b) {
    if (b < 0) return '—';
    if (b >= 1024 * 1024 * 1024) return tr('{0} ГБ', [(b / (1024 * 1024 * 1024)).toStringAsFixed(1)]);
    if (b >= 1024 * 1024) return tr('{0} МБ', [(b / (1024 * 1024)).round()]);
    return tr('{0} КБ', [(b / 1024).round()]);
  }

  String _err(Object e) =>
      e is AdbException ? e.message : tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');

  void _snack(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m)));
  }

  Future<bool> _confirm(String title, String body, String action) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(title),
        content: Text(body),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Отмена'))),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: AppColors.danger),
            onPressed: () => Navigator.pop(c, true),
            child: Text(action),
          ),
        ],
      ),
    );
    return ok == true;
  }

  // ---------------------------------------------------------------- apps

  Future<void> _loadApps() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() { _appsLoading = true; _appsError = null; });
    try {
      final s = await _api.storageByApp(tv);
      if (mounted) setState(() => _space = s);
    } catch (e) {
      AppLog.error('storage apps', e);
      if (mounted) setState(() => _appsError = _err(e));
    } finally {
      if (mounted) setState(() => _appsLoading = false);
    }
  }

  /// 1.3.332: «Очистить» asks what: the cache only (sign-in and settings stay) or all the data.
  Future<void> _clearMenu(TvAppSpace a) async {
    final pick = await showModalBottomSheet<String>(
      context: context,
      backgroundColor: AppColors.bgCard,
      builder: (c) => SafeArea(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          ListTile(
            leading: Icon(Icons.cleaning_services_rounded, color: AppColors.accent),
            title: Text(tr('Только кэш · {0}', [_size(a.cache)]), style: TextStyle(color: AppColors.fg)),
            subtitle: Text(tr('Вход в аккаунт и настройки останутся'), style: TextStyle(color: AppColors.fgMid)),
            enabled: a.cache > 0,
            onTap: () => Navigator.pop(c, 'cache'),
          ),
          ListTile(
            leading: Icon(Icons.delete_sweep_rounded, color: AppColors.danger),
            title: Text(tr('Все данные · {0}', [_size(a.data + a.cache)]), style: TextStyle(color: AppColors.fg)),
            subtitle: Text(tr('Приложение откроется как только что установленное'), style: TextStyle(color: AppColors.fgMid)),
            onTap: () => Navigator.pop(c, 'data'),
          ),
          const Gap(8),
        ]),
      ),
    );
    if (pick == 'cache') await _clearCache(a);
    if (pick == 'data') await _clear(a);
  }

  Future<void> _clearCache(TvAppSpace a) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    HapticFeedback.mediumImpact();
    setState(() => _busy.add(a.pkg));
    try {
      final done = await _api.clearAppCache(tv, a.pkg);
      if (!mounted) return;
      if (done == true) {
        final freed = a.cache;
        setState(() => a.cache = 0);
        _snack(tr('Готово: кэш очищен, освобождено около {0}.', [_size(freed)]));
      } else if (done == null) {
        _snack(tr('Этот телевизор не умеет чистить кэш одного приложения. Нажмите «Очистить кэш всех приложений»: данные и вход в аккаунты она не трогает.'));
      } else {
        _snack(tr('Телевизор не дал очистить кэш этого приложения.'));
      }
    } catch (e) {
      AppLog.error('storage cache ${a.pkg}', e);
      _snack(_err(e));
    } finally {
      if (mounted) setState(() => _busy.remove(a.pkg));
    }
  }

  Future<void> _clear(TvAppSpace a) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final ok = await _confirm(
      tr('Очистить данные «{0}»?', [a.label]),
      a.user
          ? tr('Приложение забудет вход в аккаунт, настройки и всё скачанное, и откроется как только что установленное. Освободится около {0}.',
              [_size(a.data + a.cache)])
          : tr('Это приложение телевизора. Оно забудет вход в аккаунт, настройки и скачанное, и откроется как после сброса. Освободится около {0}.',
              [_size(a.data + a.cache)]),
      tr('Очистить'),
    );
    if (!ok) return;
    HapticFeedback.mediumImpact();
    setState(() => _busy.add(a.pkg));
    try {
      final done = await _api.clearAppData(tv, a.pkg);
      if (!mounted) return;
      if (done) {
        final freed = a.data + a.cache;
        setState(() { a.data = 0; a.cache = 0; });
        _snack(tr('Готово: освобождено около {0}.', [_size(freed)]));
      } else {
        _snack(tr('Телевизор не дал очистить данные этого приложения.'));
      }
    } catch (e) {
      AppLog.error('storage clear ${a.pkg}', e);
      _snack(_err(e));
    } finally {
      if (mounted) setState(() => _busy.remove(a.pkg));
    }
  }

  Future<void> _trim() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() => _trimBusy = true);
    try {
      final freed = await _api.trimCaches(tv);
      _snack(freed > 0 ? tr('Кэш очищен: освобождено {0}.', [_size(freed)]) : tr('Кэш очищен.'));
      await _loadApps();
    } catch (e) {
      AppLog.error('storage trim', e);
      _snack(_err(e));
    } finally {
      if (mounted) setState(() => _trimBusy = false);
    }
  }

  Widget _summary() {
    final s = _space;
    if (s == null || s.total <= 0) return const SizedBox.shrink();
    final used = (s.total - s.free) / s.total;
    final low = s.free < 300 * 1024 * 1024;
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: low ? AppColors.danger.withValues(alpha: .5) : AppColors.cardBd),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr('Свободно {0} из {1}', [_size(s.free), _size(s.total)]),
            style: AppFonts.syne(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
        const Gap(10),
        ClipRRect(
          borderRadius: BorderRadius.circular(6),
          child: LinearProgressIndicator(
            value: used.clamp(0.0, 1.0),
            minHeight: 8,
            backgroundColor: AppColors.bgLight,
            color: low ? AppColors.danger : AppColors.accent,
          ),
        ),
        if (low) ...[
          const Gap(10),
          Text(tr('Памяти почти не осталось: приложения могут не обновляться и не устанавливаться.'),
              style: TextStyle(fontSize: 13, height: 1.4, color: AppColors.danger)),
        ],
        const Gap(12),
        SizedBox(
          width: double.infinity,
          child: OutlinedButton.icon(
            onPressed: _trimBusy ? null : _trim,
            icon: _trimBusy
                ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                : const Icon(Icons.cleaning_services_rounded),
            label: Text(tr('Очистить кэш всех приложений')),
          ),
        ),
      ]),
    );
  }

  Widget _appTile(TvAppSpace a) {
    final busy = _busy.contains(a.pkg);
    final room = a.data + a.cache;
    return Container(
      padding: const EdgeInsets.fromLTRB(14, 10, 8, 10),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Row(children: [
        Expanded(
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(a.label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(fontSize: 14, fontWeight: FontWeight.w600, color: AppColors.fg)),
            const Gap(2),
            Text(tr('Данные {0} · кэш {1} · само приложение {2}', [_size(a.data), _size(a.cache), _size(a.app)]),
                maxLines: 2,
                style: TextStyle(fontSize: 12, color: AppColors.fgMid)),
            Text(a.pkg, maxLines: 1, overflow: TextOverflow.ellipsis, style: TextStyle(fontSize: 11, color: AppColors.fgMuted)),
          ]),
        ),
        if (busy)
          const Padding(
            padding: EdgeInsets.all(12),
            child: SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2)),
          )
        else if (a.clearable && room >= 1024 * 1024)
          TextButton(onPressed: () => _clearMenu(a), child: Text(tr('Очистить')))
        else
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 10),
            child: Icon(Icons.lock_outline_rounded, size: 18, color: AppColors.fgMuted),
          ),
      ]),
    );
  }

  Widget _appsTab() {
    if (_appsLoading && _space == null) return const Center(child: CircularProgressIndicator());
    if (_appsError != null && _space == null) return _message(_appsError!, retry: _loadApps);
    final s = _space;
    if (s == null) return const SizedBox.shrink();
    return RefreshIndicator(
      onRefresh: _loadApps,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
        children: [
          _summary(),
          const Gap(14),
          Text(
            tr('Больше всего памяти обычно занимают данные приложений: фильмы и каналы, скачанные для просмотра, и кэш картинок. Очистка данных освобождает место, но приложение забудет вход и настройки. Размеры телевизор пересчитывает примерно раз в сутки.'),
            style: TextStyle(fontSize: 12.5, height: 1.45, color: AppColors.fgMid),
          ),
          const Gap(12),
          if (s.apps.isEmpty)
            Text(tr('Телевизор не сообщает размеры приложений (так бывает на Android 7 и более ранних). Загляните во вкладку «Папки».'),
                style: TextStyle(fontSize: 13, height: 1.4, color: AppColors.fgMid))
          else
            for (final a in s.apps) ...[_appTile(a), const Gap(8)],
        ],
      ),
    );
  }

  // ---------------------------------------------------------------- folders

  Future<void> _openFolder(String path) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() { _path = path; _filesLoading = true; _filesError = null; _files = null; _counting = false; });
    try {
      final f = await _api.listFolder(tv, path);
      if (mounted && _path == path) setState(() { _files = f; _filesLoading = false; });
      // 1.3.325: the folders' sizes one by one, the list re-sorted when all are in
      final dirs = f.where((x) => x.dir).toList();
      if (dirs.isNotEmpty && mounted && _path == path) {
        setState(() => _counting = true);
        try {
          await _api.folderSizes(tv, [for (final d in dirs) d.path], (p, bytes) {
            if (!mounted || _path != path) return;
            setState(() {
              for (final d in dirs) {
                if (d.path == p) d.size = bytes;
              }
            });
          });
        } catch (e) {
          AppLog.error('storage sizes $path', e);
        }
        if (mounted && _path == path) {
          setState(() {
            _counting = false;
            _files?.sort((a, b) => b.size.compareTo(a.size));
          });
        }
      }
    } catch (e) {
      AppLog.error('storage folder $path', e);
      if (mounted && _path == path) setState(() => _filesError = _err(e));
    } finally {
      if (mounted && _path == path) setState(() => _filesLoading = false);
    }
  }

  String get _parent {
    final i = _path.lastIndexOf('/');
    return i <= 0 || _path == AdbPackageManager.sharedRoot ? AdbPackageManager.sharedRoot : _path.substring(0, i);
  }

  Future<void> _delete(TvFile f) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final inApps = f.path.startsWith('${AdbPackageManager.sharedRoot}/Android/');
    final ok = await _confirm(
      f.dir ? tr('Удалить папку «{0}»?', [f.name]) : tr('Удалить файл «{0}»?', [f.name]),
      [
        f.dir
            ? tr('Папка удалится со всем содержимым ({0}). Вернуть её будет нельзя.', [_size(f.size)])
            : tr('Файл удалится ({0}). Вернуть его будет нельзя.', [_size(f.size)]),
        if (inApps)
          tr('Это файлы приложения: оно может заново скачать их или потерять сохранённое (например, игры и офлайн-фильмы).'),
      ].join('\n\n'),
      tr('Удалить'),
    );
    if (!ok) return;
    HapticFeedback.mediumImpact();
    setState(() => _busy.add(f.path));
    try {
      final done = await _api.deletePath(tv, f.path);
      if (!mounted) return;
      if (done) {
        setState(() => _files?.remove(f));
        _snack(tr('Удалено: освобождено около {0}.', [_size(f.size)]));
      } else {
        _snack(tr('Телевизор не дал удалить «{0}».', [f.name]));
      }
    } catch (e) {
      AppLog.error('storage delete ${f.path}', e);
      _snack(_err(e));
    } finally {
      if (mounted) setState(() => _busy.remove(f.path));
    }
  }

  Widget _fileTile(TvFile f) {
    final busy = _busy.contains(f.path);
    return Material(
      color: AppColors.bgCard,
      borderRadius: BorderRadius.circular(14),
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: f.dir ? () => _openFolder(f.path) : null,
        child: Container(
          padding: const EdgeInsets.fromLTRB(14, 10, 4, 10),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppColors.cardBd),
          ),
          child: Row(children: [
            Icon(f.dir ? Icons.folder_rounded : Icons.insert_drive_file_outlined,
                size: 22, color: f.dir ? AppColors.accent : AppColors.fgMuted),
            const Gap(12),
            Expanded(
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(f.name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 14, fontWeight: FontWeight.w600, color: AppColors.fg)),
                Text(f.dir && f.size < 0 && _counting ? '…' : _size(f.size),
                    style: TextStyle(fontSize: 12, color: AppColors.fgMid)),
              ]),
            ),
            if (busy)
              const Padding(
                padding: EdgeInsets.all(12),
                child: SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2)),
              )
            else if (AdbPackageManager.deletable(f.path))
              IconButton(
                tooltip: tr('Удалить'),
                onPressed: () => _delete(f),
                icon: Icon(Icons.delete_outline_rounded, color: AppColors.fgMid),
              ),
            if (f.dir) Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
          ]),
        ),
      ),
    );
  }

  Widget _filesTab() {
    final atRoot = _path == AdbPackageManager.sharedRoot;
    final shown = _path.replaceFirst(AdbPackageManager.sharedRoot, tr('Память'));
    final files = _files;
    return PopScope(
      canPop: atRoot || _tabs.index != 1,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) _openFolder(_parent);
      },
      child: Column(children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(8, 8, 16, 4),
          child: Row(children: [
            IconButton(
              onPressed: atRoot || _filesLoading ? null : () => _openFolder(_parent),
              icon: const Icon(Icons.arrow_upward_rounded),
              tooltip: tr('Назад'),
            ),
            Expanded(
              child: Text(shown,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
            ),
          ]),
        ),
        Expanded(
          child: _filesLoading
              ? Center(
                  child: Column(mainAxisSize: MainAxisSize.min, children: [
                    const CircularProgressIndicator(),
                    const Gap(12),
                    Text(tr('Считаем размеры папок…'), style: TextStyle(color: AppColors.fgMid)),
                  ]),
                )
              : _filesError != null
                  ? _message(_filesError!, retry: () => _openFolder(_path))
                  : files == null
                      ? const SizedBox.shrink()
                      : files.isEmpty
                          ? _message(tr('Папка пуста или телевизор не даёт её открыть.'))
                          : RefreshIndicator(
                              onRefresh: () => _openFolder(_path),
                              child: ListView(
                                padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
                                children: [
                                  if (atRoot) ...[
                                    Text(
                                      tr('Общая память телевизора: загрузки, фильмы, фото и файлы приложений. Папки отсортированы по размеру. Системные файлы здесь не показываются, их удалить нельзя.'),
                                      style: TextStyle(fontSize: 12.5, height: 1.45, color: AppColors.fgMid),
                                    ),
                                    const Gap(12),
                                  ],
                                  for (final f in files) ...[_fileTile(f), const Gap(8)],
                                ],
                              ),
                            ),
        ),
      ]),
    );
  }

  Widget _message(String text, {Future<void> Function()? retry}) => Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Text(text, textAlign: TextAlign.center, style: TextStyle(color: AppColors.fgMid, height: 1.5)),
            if (retry != null) ...[
              const Gap(16),
              OutlinedButton(onPressed: retry, child: Text(tr('Повторить'))),
            ],
          ]),
        ),
      );

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    return Scaffold(
      appBar: AppBar(
        title: Text(tr('Память телевизора')),
        bottom: TabBar(
          controller: _tabs,
          tabs: [Tab(text: tr('Приложения')), Tab(text: tr('Папки'))],
        ),
      ),
      body: tv == null
          ? _message(tr('Сначала выберите телевизор на вкладке «Очистка».'))
          : TabBarView(controller: _tabs, children: [_appsTab(), _filesTab()]),
    );
  }
}
