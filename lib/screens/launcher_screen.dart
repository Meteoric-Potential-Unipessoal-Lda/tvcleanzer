import 'dart:async';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';
import 'package:qr_flutter/qr_flutter.dart';
import 'package:share_plus/share_plus.dart';

import '../models/launcher_look.dart';
import '../state/pro.dart';
import 'pro_copies_screen.dart';
import '../state/pro_copies.dart';
import 'pro_unlock_screen.dart';
import '../models/launcher_skin.dart';
import '../models/tv_device.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../services/assistant.dart' show launcherTouched;
import '../services/geo.dart';
import '../services/look_code.dart';
import '../state/current_tv.dart';
import '../state/launcher_look_state.dart';
import '../state/launcher_skin_state.dart';
import 'help_screen.dart';
import 'diagnostics_screen.dart';
import '../theme/app_theme.dart';
import 'launcher_edit_screen.dart';
import '../widgets/horoscope_settings.dart';
import '../widgets/support_card.dart';
import '../widgets/support_sheet.dart';
import '../services/new_marks.dart';
import '../widgets/tv_sleep_sheet.dart';
import '../services/supporter.dart';

import '../l10n/l10n.dart';
import '../widgets/tv_switcher.dart';
final _knownLaunchers = {
  'com.google.android.tvlauncher': tr('Стандартный Android TV'),
  'com.google.android.apps.tv.launcherx': 'Google TV',
  'com.mitv.tvhome': 'Xiaomi PatchWall',
  'com.mitv.tvhome.atv': 'Xiaomi PatchWall',
  'com.yandex.tv.home': tr('Яндекс ТВ'),
  'ru.sberdevices.starlauncher': tr('Салют ТВ (Сбер)'),
  'com.spocky.projengmenu': 'Projectivy Launcher',
  'me.efesser.flauncher': 'FLauncher',
  'com.tvcleanzer.launcher': 'TVCleanzer Launcher',
};

class LauncherScreen extends ConsumerStatefulWidget {
  const LauncherScreen({super.key});
  @override
  ConsumerState<LauncherScreen> createState() => _LauncherScreenState();
}

class _LauncherScreenState extends ConsumerState<LauncherScreen> {
  bool _checking = false;
  bool _checked = false;
  String? _launcher;
  String? _error;
  bool? _installed;     // TVCleanzer Launcher on the TV (null = unknown)
  String? _step;        // install/uninstall progress text
  String? _installError;
  int? _version;        // launcher versionCode on the TV
  /// 2.53: the TV's own settings rows (night mode, memory…), for what the look does not carry.
  Map<String, String> _tv = const {};
  String? _bindMsg;     // result of the last «make it the home screen»
  bool _bindOk = true;
  String? _weatherErr;  // launcher 0.8+: why the TV could not get the weather
  Timer? _lookDebounce;
  String? _lookTv;      // id of the TV whose settings the phone now shows (#21)
  int _retry = 0;
  int _gen = 0;         // bumps on a TV switch: a late answer from the old TV is dropped
  bool _miHome = false;  // Chinese Xiaomi (com.mitv.tvhome present): show «Жёсткое закрепление»

  /// The helper changed a setting on the TV: read them again, or the switches here lie.
  void _onTouched() {
    if (mounted) _check(silent: true);
  }

  void _onSupporter() {
    if (mounted) setState(() {}); // a supporter's themes open
  }

  @override
  void dispose() {
    Supporter.instance.removeListener(_onSupporter);
    launcherTouched.removeListener(_onTouched);
    _lookDebounce?.cancel();
    super.dispose();
  }

  /// 1.3.208: a dropped connection in plain words, not «SocketException: Write failed (OS Error:
  /// Broken pipe, errno = 32)» (TUVIO TD43FFBHH11, the launcher's update cut off half-way)
  static String _plain(String m) =>
      m.contains('SocketException') || m.startsWith('Connection error') || m.contains('closed the connection') || m.contains('timed out')
          ? _offline
          : m;

  static final _offline =
      tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');

  @override
  void initState() {
    super.initState();
    Supporter.instance.addListener(_onSupporter);
    launcherTouched.addListener(_onTouched);
    WidgetsBinding.instance.addPostFrameCallback((_) => _check(silent: true));
  }

  Future<void> _check({bool silent = false}) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final gen = ++_gen;
    bool stale() => !mounted || gen != _gen || ref.read(currentTvProvider)?.id != tv.id;
    setState(() {
      _checking = true;
      _error = null;
    });
    try {
      final api = ref.read(adbServiceProvider);
      final pkg = await api.currentLauncher(tv);
      final installed = pkg == AdbPackageManager.launcherPkg || await api.isLauncherInstalled(tv);
      final version = installed ? await api.launcherVersion(tv) : null;
      final miHome = installed && await api.hasMiHome(tv).catchError((_) => false);
      // #21: two TVs, one phone — the answer of the TV we left must not land on the new one
      if (stale()) return;
      _launcher = pkg;
      _installed = installed;
      _version = version;
      _miHome = miHome;
      // 1.3.335: the diagnostics run quietly with every check, so the red dot on «Помощь» and the
      // banner on «Очистка» show a problem before the owner thinks of looking
      if (installed) {
        unawaited(api.diagnose(tv).then((c) {
          if (ref.read(currentTvProvider)?.id == tv.id) diagProblems.value = c.where((x) => !x.ok && x.id != 'keys').length;
        }).catchError((_) {}));
      }
      _weatherErr = null;
      if ((_version ?? 0) < 8) _lookTv = tv.id; // too old to report: the phone's copy is all there is
      if ((_version ?? 0) >= 8) {
        final st = await api.launcherState(tv);
        if (stale()) return;
        _tv = st.settings;
        // What the TV has now, not the phone's old copy: settings changed on the TV itself
        // (launcher 0.54+) were overwritten by the phone's look on the next change or update
        // («слетают многие настройки», an owner).
        if (st.settings.containsKey('style')) {
          await ref.read(launcherLookProvider.notifier).set(LauncherLook.fromMap(st.settings));
          final sk = st.settings['skin'];
          if (sk != null && sk.isNotEmpty) await ref.read(selectedSkinProvider.notifier).select(LauncherSkin.byId(sk));
        }
        _lookTv = tv.id; // read from this TV (no «style» yet = nothing there to overwrite)
        final e = st.settings['weatherErr']?.toString() ?? '-';
        if (e != '-' && e.isNotEmpty) {
          _weatherErr = e;
          AppLog.error('launcher weather', e);
        }
      }
      _checked = true;
      _retry = 0;
    } catch (_) {
      if (stale()) return;
      // 1.3.372: a slow TV with the link just dropped («на первой страничке подключено, а на второй нет»,
      // RODION): asked twice more by itself, and only then said out loud, silent or not
      if (_retry < 2) {
        _retry++;
        await Future<void>.delayed(Duration(seconds: 2 * _retry));
        if (!stale()) return _check(silent: silent);
        return;
      }
      _retry = 0;
      if (!silent || !_checked) _error = _offline;
    }
    if (mounted && gen == _gen) setState(() => _checking = false);
  }

  Future<void> _install() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() {
      _installError = null;
      _step = tr('Готовим лаунчер…');
    });
    try {
      Uint8List apk;
      try {
        final data = await rootBundle.load('assets/launcher/tvcleanzer-launcher.apk');
        apk = data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
      } catch (_) {
        throw AdbException(tr('Лаунчер ещё не собран: запустите launcher/build.sh и пересоберите приложение.'));
      }
      final bind = await ref.read(adbServiceProvider).installLauncher(
            tv, apk, ref.read(selectedSkinProvider).id,
            // an update keeps what the owner set up on the TV; a new install gets the phone's look
            look: ref.read(launcherLookProvider),
            keepSettings: _installed == true,
            onStep: (s) { if (mounted) setState(() => _step = s); },
          );
      _installed = true;
      // what the TV really has now, not what we hoped: «Обновить» said done and the TV kept
      // the old launcher (owners: no Витрина, no round icons after the update)
      final api = ref.read(adbServiceProvider);
      _version = await api.launcherVersion(tv).catchError((_) => AdbPackageManager.bundledLauncherVersion);
      if ((_version ?? 0) < AdbPackageManager.bundledLauncherVersion) {
        final msg = 'TV keeps v$_version, bundled v${AdbPackageManager.bundledLauncherVersion}';
        AppLog.error('launcher install', msg);
        _installError = tr('Установка не удалась: {0}', ['${_lv(_version ?? 0)} → ${_lv(AdbPackageManager.bundledLauncherVersion)}']);
      }
      _showBind(bind);
    } on AdbException catch (e) {
      AppLog.error('launcher install', e);
      _installError = _plain(e.message);
    } catch (e) {
      AppLog.error('launcher install', e);
      _installError = _offline;
    }
    if (mounted) setState(() => _step = null);
    _check(silent: true);
  }

  void _showBind(LauncherBind b) {
    if (b == LauncherBind.needsGoogleTvHard) {
      _bindOk = false;
      _bindMsg = tr('Лаунчер стоит, но Google TV забирает кнопку «Домой» себе.');
      WidgetsBinding.instance.addPostFrameCallback((_) => _askGoogleTvHard());
      return;
    }
    _bindOk = b != LauncherBind.failed;
    _bindMsg = switch (b) {
      LauncherBind.needsGoogleTvHard => '',
      LauncherBind.role => tr('Готово: кнопка «Домой» открывает TVCleanzer Launcher.'),
      LauncherBind.hard => tr('Готово: прошивка возвращала свой лаунчер, поэтому он убран (вернётся кнопкой «Вернуть стандартный лаунчер»). Кнопка «Домой» открывает TVCleanzer Launcher. Удаляйте наш лаунчер только этой кнопкой, не в настройках телевизора.'),
      LauncherBind.service => tr('Готово: свой лаунчер прошивки остаётся, но кнопку «Домой» и экран при включении перехватывает TVCleanzer Launcher.'),
      LauncherBind.failed => tr('Лаунчер стоит, но телевизор не даёт сделать его главным: «Домой» открывает свой экран. Нажмите «Сделать главным ещё раз»; если не поможет — откройте лаунчер из списка приложений ТВ и пришлите отчёт через «?».'),
    };
  }

  /// Google TV that keeps Home: the only way left is to switch Google TV Home off. Asked,
  /// with the one thing to remember: remove our launcher only with TVCleanzer.
  Future<void> _askGoogleTvHard() async {
    if (!mounted) return;
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Закрепить лаунчер надёжно?')),
        content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr('Этот Google TV не даёт перехватить кнопку «Домой». Закрепить TVCleanzer Launcher можно, только выключив родной экран Google TV.\n\nВажно: потом удаляйте наш лаунчер ТОЛЬКО через TVCleanzer (кнопка «Вернуть стандартный лаунчер»). Если удалить его в настройках телевизора, останется чёрный экран — родной экран придётся включать вручную в настройках.')),
          const SizedBox(height: 12),
          // 1.3.335: the remote's voice search goes through Google TV's own home (TCL G10, SY:
          // «Не работает голосовой набор» after the hard pin)
          Text(tr('Голосовой поиск с пульта работает через родной экран Google TV: после закрепления он перестанет работать.'),
              style: const TextStyle(fontWeight: FontWeight.w600)),
        ])),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Не надо'))),
          FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Закрепить'))),
        ],
      ),
    );
    if (yes == true) await _rebind(googleTvHard: true);
  }

  /// Installed but Home opens something else (firmware took it back): bind again.
  Future<void> _rebind({bool googleTvHard = false}) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() { _installError = null; _bindMsg = null; _step = tr('Делаем главным экраном…'); });
    try {
      _showBind(await ref.read(adbServiceProvider).rebindLauncher(tv,
          googleTvHard: googleTvHard,
          onStep: (s) { if (mounted) setState(() => _step = s); }));
    } catch (_) {
      _installError = _offline;
    }
    if (mounted) setState(() => _step = null);
    _check(silent: true);
  }

  Future<void> _openOnTv() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final ok = await ref.read(adbServiceProvider).openLauncherOnTv(tv);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(ok ? tr('Лаунчер открыт на телевизоре') : tr('Не удалось открыть лаунчер на телевизоре'))));
  }

  Future<void> _uninstall() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    setState(() {
      _installError = null;
      _step = tr('Возвращаем стандартный лаунчер…');
    });
    try {
      await ref.read(adbServiceProvider).uninstallLauncher(tv);
      _installed = false;
      _checked = false;
      _launcher = null;
    } on AdbException catch (e) {
      _installError = _plain(e.message);
    } catch (_) {
      _installError = _offline;
    }
    if (mounted) setState(() => _step = null);
    _check(silent: true);
  }

  /// «Жёсткое закрепление (китайский Xiaomi)»: by the owner's explicit "yes", switch the Chinese
  /// Xiaomi home off so it can no longer come back after standby or a reboot. Warned first,
  /// because the native home is gone until «Вернуть стандартный лаунчер», and a rollback keeps
  /// the TV untouched if it does not take.
  Future<void> _hardXiaomi() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Жёсткое закрепление лаунчера?')),
        content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr('Для китайских Xiaomi, где кнопку «Домой» держит родной экран (PatchWall). TVCleanzer поставит небольшой модуль, который перехватывает «Домой» и открывает наш лаунчер. На новых прошивках родной экран останется, на старых (Android 6) его придётся убрать.')),
          const SizedBox(height: 12),
          Text(tr('Важно: вернуть всё как было можно только кнопкой «Вернуть стандартный лаунчер». Не удаляйте наш лаунчер в настройках телевизора — может остаться чёрный экран. Если закрепить не удастся, всё вернётся как было, телевизор не пострадает.'),
              style: const TextStyle(fontWeight: FontWeight.w600)),
        ])),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Не надо'))),
          FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Закрепить'))),
        ],
      ),
    );
    if (yes != true) return;
    setState(() { _installError = null; _bindMsg = null; _step = tr('Закрепляем лаунчер…'); });
    try {
      final b = await ref.read(adbServiceProvider).hardPinXiaomi(tv,
          onStep: (s) { if (mounted) setState(() => _step = s); });
      _bindOk = b == LauncherBind.hard || b == LauncherBind.role;
      _bindMsg = switch (b) {
        LauncherBind.hard => tr('Готово: родной экран Xiaomi убран, кнопка «Домой» теперь всегда открывает TVCleanzer Launcher. Вернуть родной экран — кнопкой «Вернуть стандартный лаунчер». Не удаляйте наш лаунчер в настройках телевизора.'),
        LauncherBind.role => tr('Готово: кнопка «Домой» теперь открывает TVCleanzer Launcher, родной экран Xiaomi оставлен. Отменить — кнопкой «Вернуть стандартный лаунчер».'),
        _ => tr('Не получилось надёжно закрепить — всё возвращено как было, телевизор не тронут. Пришлите отчёт через «?».'),
      };
    } on AdbException catch (e) {
      _bindOk = false;
      _bindMsg = _plain(e.message);
    } catch (_) {
      _installError = _offline;
    }
    if (mounted) setState(() => _step = null);
    _check(silent: true);
  }

  /// Fine settings: saved on the phone, sent to the TV a moment after the last change.
  /// What the TV had when this burst of changes began: only the difference is sent.
  LauncherLook? _lookBase;

  void _setLook(LauncherLook look) {
    HapticFeedback.selectionClick();
    _lookBase ??= ref.read(launcherLookProvider);
    ref.read(launcherLookProvider.notifier).set(look);
    final tv = ref.read(currentTvProvider);
    if (tv == null || _installed != true) return;
    // #21: the phone still shows another TV's settings (this one did not answer yet):
    // sending them would copy that TV's launcher onto this one. Read this TV first.
    if (_lookTv != tv.id) {
      _check(silent: true);
      ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
      return;
    }
    _lookDebounce?.cancel();
    _lookDebounce = Timer(const Duration(milliseconds: 400), () {
      final now = ref.read(launcherLookProvider);
      final base = _lookBase;
      _lookBase = null;
      final only = base == null ? null : now.extrasSince(base);
      if (only != null && only.isEmpty) return;
      ref.read(adbServiceProvider).applyLauncherLook(tv, now, only: only).catchError((_) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
              SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
        }
      });
    });
  }

  /// 2.53: settings the look does not carry, read from the TV and sent one at a time.
  /// Launcher 3.25: values an older one would read wrongly are not offered.
  bool get _has325 => (_version ?? 0) >= 325;
  bool get _android14 => (ref.read(currentTvProvider)?.sdkVersion ?? 0) >= 34;
  int _ti(String k, int def) => int.tryParse(_tv[k] ?? '') ?? def;

  /// 1.3.330: why a theme seems to change nothing — a look (in December «Авто» puts the New Year
  /// one on by itself) or the owner's own wallpaper / video covers the theme's background
  /// (Сергей: «что бы не выбрал, изменений нигде не увидел»).
  List<Widget> _themeCovered() {
    final shown = _tv['festNow'] ?? '';
    String? text;
    if (shown.isNotEmpty && shown != '-') {
      var name = shown;
      for (final part in (_tv['fests'] ?? '').split('|')) {
        final i = part.indexOf('=');
        if (i > 0 && part.substring(0, i) == shown) name = part.substring(i + 1);
      }
      text = tr('Сейчас фон закрывает оформление «{0}»: тема видна, когда оформление выключено. Акцентный цвет и цвет выделения видны на рамке выбора.', [name]);
    } else if (_tv['wallpaper'] == '1' || (_tv['liveWall'] == '1' && _tv['liveWallOn'] != '0')
        || (_tv['homePhotos'] == '1' && (int.tryParse(_tv['photos'] ?? '') ?? 0) > 0)) {
      text = tr('Сейчас фон — ваши обои или видео: тема видна, когда их убрать. Акцентный цвет и цвет выделения видны на рамке выбора.');
    }
    if (text == null) return const [];
    return [
      const Gap(6),
      Text(text, style: TextStyle(color: AppColors.fgMuted, fontSize: 12, height: 1.35)),
    ];
  }

  /// 1.3.309 «Оформление» (launcher 2.75+): festive and themed looks of the TV's home screen.
  /// The list comes from the TV itself («id=name|…»), so a look added there as a pack shows here
  /// without a new version of this app.
  List<Widget> _festRow() {
    final raw = _tv['fests'] ?? '';
    if (raw.isEmpty) return const [];
    final ids = <String>['auto', 'off'], names = <String>[tr('Авто'), tr('Выключено')];
    for (final part in raw.split('|')) {
      final i = part.indexOf('=');
      if (i <= 0) continue;
      ids.add(part.substring(0, i));
      names.add(part.substring(i + 1));
    }
    final found = ids.indexOf(_tv['fest'] ?? 'auto');
    final cur = found < 0 ? 0 : found;
    final shown = _tv['festNow'] ?? '';
    // 1.3.312: one row and a sheet with pictures instead of a pill for every look — there are
    // fifteen of them now, and more will come («чтобы это не были бесконечные плитки вниз»)
    return [
      ListTile(
        contentPadding: EdgeInsets.zero,
        dense: true,
        leading: SizedBox(
          width: 64,
          height: 36,
          child: _FestThumb(id: ids[cur] == 'auto' && shown.isNotEmpty ? shown : ids[cur], radius: 8),
        ),
        title: Text(tr('Картинка'), style: _nameStyle),
        subtitle: Text(names[cur], style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
        trailing: Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
        onTap: () async {
          final picked = await showModalBottomSheet<String>(
            context: context,
            isScrollControlled: true,
            backgroundColor: AppColors.bgCard,
            builder: (_) => _FestSheet(ids: ids, names: names, current: ids[cur]),
          );
          if (picked != null && picked != ids[cur]) _tvOne('es', 'fest', picked);
        },
      ),
      // 1.3.320 (launcher 2.88): the shown look's parts one by one, as on the TV
      ..._festParts(),
      // 1.3.319 (launcher 2.85): the decorations over the owner's own wallpaper (Alexander, chat)
      if (_tv.containsKey('festOwn'))
        _sw(tr('Поверх моих обоев'), tr('Украшения оформления идут поверх ваших обоев, видео или фото. Картинка оформления не показывается.'),
            _tb('festOwn', false), (v) => _tvOne('ez', 'festOwn', v)),
      // 1.3.328 (launcher 2.96, january73: «гирлянда и снег не появляются ни на стандартной теме, ни на своей картинке»)
      if (_tv.containsKey('festDecor'))
        _sw(tr('Только снег и гирлянда'), tr('Когда оформление выключено: снег и гирлянда сезона поверх обычной темы или своих обоев, без картинки и цветов оформления.'),
            _tb('festDecor', false), (v) => _tvOne('ez', 'festDecor', v)),
      // 1.3.316 (launcher 2.81): a fire crackles, fireworks bang — off until asked for
      if (_tv.containsKey('festSound'))
        _sw(tr('Звук'), tr('Камин потрескивает, салют хлопает, ветер и море шумят. Только на главном экране, тихо.'),
            _tb('festSound', false), (v) => _tvOne('ez', 'festSound', v)),
      // 1.3.327 (launcher 2.95, FoxEye: «можно только отключить, но нельзя убавить»)
      if (_tv.containsKey('festVol') && _tb('festSound', false))
        _pills(tr('Громкость звука'), const ['25%', '50%', '100%', '150%', '200%'],
            switch (const [25, 50, 100, 150, 200].indexOf(_ti('festVol', 100))) { -1 => 2, final i => i },
            (v) => _tvOne('ei', 'festVol', const [25, 50, 100, 150, 200][v])),
    ];
  }

  /// «name~shown name~0/1|…» from the TV: a switch for every part of the look shown now.
  List<Widget> _festParts() {
    final raw = _tv['festParts'] ?? '';
    if (raw.isEmpty) return const [];
    final out = <Widget>[
      Padding(
        padding: const EdgeInsets.only(top: 8, bottom: 2),
        child: Text(tr('ЧАСТИ ОФОРМЛЕНИЯ'),
            style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, letterSpacing: .8, color: AppColors.fgMuted)),
      ),
    ];
    final parts = raw.split('|');
    for (var i = 0; i < parts.length; i++) {
      final f = parts[i].split('~');
      if (f.length < 3 || f[0].isEmpty || f[0].contains("'")) continue;
      final name = f[0], label = f[1].isEmpty ? f[0] : f[1];
      final off = f[2] == '1';
      out.add(_sw(label, null, !off, (v) async {
        parts[i] = '$name~$label~${v ? 0 : 1}';
        await _tvOne('es', 'festPart', "'$name=${v ? 0 : 1}'");
        if (mounted) setState(() => _tv = {..._tv, 'festParts': parts.join('|'), 'festPart': ''});
      }));
    }
    return out;
  }

  bool _tb(String k, bool def) {
    final v = _tv[k];
    return v == null ? def : v == '1' || v == 'true';
  }

  /// TVCleanzer Pro, or a TV in the clean mode (launcher 3.35+): no religions, horoscope, live
  /// wallpapers or festive looks.
  bool get _clean => kIsProBuild || _tb('clean', false);

  Future<void> _tvOne(String type, String key, Object value) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null || _installed != true) return;
    HapticFeedback.selectionClick();
    final shown = value is bool ? (value ? '1' : '0') : '$value';
    setState(() => _tv = {..._tv, key: shown});
    try {
      await ref.read(adbServiceProvider).applyLauncherLook(tv, ref.read(launcherLookProvider), only: '--$type $key $value');
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
      }
    }
  }

  static String _hhmm(int m) => '${(m ~/ 60).toString().padLeft(2, '0')}:${(m % 60).toString().padLeft(2, '0')}';

  static String _kidsDur(int m) =>
      m < 60 ? tr('{0} мин', [m]) : m % 60 == 0 ? tr('{0} ч', [m ~/ 60]) : tr('{0} ч {1} мин', [m ~/ 60, m % 60]);

  /// 1.3.269: more time for today in the kids mode, sent at once (not a setting).
  Future<void> _kidsExtend(int min) async {
    final tv = ref.read(currentTvProvider);
    if (tv == null || _installed != true) return;
    HapticFeedback.selectionClick();
    try {
      await ref.read(adbServiceProvider).applyLauncherLook(tv, ref.read(launcherLookProvider), only: '--ei kidsExtend $min');
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(min < 0
            ? tr('Сегодня без лимита')
            : tr('Добавлено {0}', [_kidsDur(min)]))));
      }
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
      }
    }
  }

  Future<void> _pickCity(LauncherLook look) async {
    final picked = await showModalBottomSheet<GeoPlace?>(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.bgCard,
      builder: (_) => const _CitySheet(),
    );
    if (picked == null) return;
    _setLook(picked.name.isEmpty
        ? look.copyWith(weatherCity: '', lat: 0, lon: 0)
        : look.copyWith(weatherCity: picked.name, lat: picked.lat, lon: picked.lon));
    // The TV fetches it right away; ask it how that went.
    if (picked.name.isNotEmpty) {
      Future<void>.delayed(const Duration(seconds: 15), () { if (mounted) _check(silent: true); });
    }
  }

  bool get _outdated =>
      _installed == true && _version != null && _version! < AdbPackageManager.bundledLauncherVersion;

  /// 1.3.168: the look as a code and a QR, to send to a friend.
  Future<void> _shareLook(LauncherLook look) async {
    final code = LookCode.encode(look, ref.read(selectedSkinProvider).id);
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.bgCard,
        title: Text(tr('Код вида лаунчера')),
        content: SingleChildScrollView(
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Container(
              color: Colors.white,
              padding: const EdgeInsets.all(10),
              child: QrImageView(data: code, size: 200, backgroundColor: Colors.white),
            ),
            const Gap(12),
            SelectableText(code, style: TextStyle(fontSize: 11, color: AppColors.fgMid)),
            const Gap(10),
            Text(tr('Друг вводит этот код в TVCleanzer: Лаунчер → Внешний вид → «Ввести код вида». Тема, часы, значки и фон станут как у вас; приложения, избранное и город не передаются.'),
                style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
          ]),
        ),
        actions: [
          TextButton(
            onPressed: () {
              Clipboard.setData(ClipboardData(text: code));
              Navigator.pop(ctx);
              ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Код скопирован'))));
            },
            child: Text(tr('Копировать')),
          ),
          FilledButton(
            onPressed: () async {
              Navigator.pop(ctx);
              try {
                await SharePlus.instance.share(ShareParams(text: code));
              } catch (_) {}
            },
            child: Text(tr('Поделиться')),
          ),
        ],
      ),
    );
  }

  /// 1.3.336 (launcher 3.03): the owner's own colour for «Единая подложка», as HEX.
  Future<void> _askPlateHex() async {
    final c = TextEditingController(text: _ti('iconPlateRgb', 0x1E293B).toRadixString(16).padLeft(6, '0').toUpperCase());
    final text = await showDialog<String>(
      context: context,
      builder: (ctx) => StatefulBuilder(builder: (ctx, set) {
        final v = int.tryParse(c.text.replaceAll('#', '').trim(), radix: 16);
        final ok = v != null && c.text.replaceAll('#', '').trim().length == 6;
        final swatch = v != null && ok ? Color(0xFF000000 | v) : Colors.transparent;
        return AlertDialog(
          backgroundColor: AppColors.bgCard,
          title: Text(tr('Свой цвет')),
          content: Row(children: [
            Container(
              width: 40,
              height: 40,
              decoration: BoxDecoration(
                color: swatch,
                borderRadius: BorderRadius.circular(10),
                border: Border.all(color: AppColors.fgMid.withValues(alpha: .4)),
              ),
            ),
            const Gap(12),
            Expanded(
              child: TextField(
                controller: c,
                autofocus: true,
                maxLength: 7,
                onChanged: (_) => set(() {}),
                style: TextStyle(color: AppColors.fg, fontSize: 16, fontFamily: 'monospace'),
                decoration: InputDecoration(hintText: '1E293B', prefixText: '#', helperText: tr('Цвет HEX, например 1E293B')),
              ),
            ),
          ]),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx), child: Text(tr('Отмена'))),
            FilledButton(onPressed: ok ? () => Navigator.pop(ctx, c.text) : null, child: Text(tr('Применить'))),
          ],
        );
      }),
    );
    c.dispose();
    if (text == null || !mounted) return;
    final v = int.tryParse(text.replaceAll('#', '').trim(), radix: 16);
    if (v == null) return;
    setState(() => _tv = {..._tv, 'iconPlate': '6'});
    await _tvOne('ei', 'iconPlateRgb', v & 0xFFFFFF);
  }

  /// 1.3.168: a friend's look from their code (the city and the apps stay ours).
  Future<void> _importLook(LauncherLook look) async {
    final c = TextEditingController();
    final text = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.bgCard,
        title: Text(tr('Ввести код вида')),
        content: TextField(
          controller: c,
          autofocus: true,
          minLines: 2,
          maxLines: 5,
          style: TextStyle(color: AppColors.fg, fontSize: 13),
          decoration: const InputDecoration(hintText: 'TVC1-…'),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, c.text), child: Text(tr('Применить'))),
        ],
      ),
    );
    c.dispose();
    if (text == null || text.trim().isEmpty || !mounted) return;
    final m = LookCode.decode(text);
    if (m == null) {
      ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(tr('Код не подошёл: проверьте, что он скопирован целиком.'))));
      return;
    }
    final sk = m['skin'];
    if (sk is String && sk.isNotEmpty) _selectSkin(LauncherSkin.byId(sk));
    _setLook(LookCode.apply(look, m));
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Вид применён'))));
  }

  /// Pick a skin; if the launcher is already on the TV, apply it right away.
  void _selectSkin(LauncherSkin s) {
    ref.read(selectedSkinProvider.notifier).select(s);
    // 2.06: a ready theme sets all its colours again (the TV lets the owner's ones go too)
    final l = ref.read(launcherLookProvider);
    if (l.themeBg >= 0 || l.themeAccent >= 0) _setLook(l.copyWith(themeBg: -1, themeAccent: -1));
    final tv = ref.read(currentTvProvider);
    if (tv != null && _installed == true) {
      ref.read(adbServiceProvider).applyLauncherSkin(tv, s.id).catchError((_) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
              SnackBar(content: Text(tr('Не удалось применить тему: телевизор не отвечает.'))));
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final skin = ref.watch(selectedSkinProvider);
    final look = ref.watch(launcherLookProvider);
    // another TV chosen (switcher in the title, or on the Cleaning tab): look at that one
    ref.listen<TvDevice?>(currentTvProvider, (prev, next) {
      if (prev?.id == next?.id) return;
      _lookDebounce?.cancel();
      setState(() {
        _lookTv = null;
        _checked = false;
        _launcher = null;
        _installed = null;
        _version = null;
        _error = null;
        _bindMsg = null;
        _installError = null;
        _weatherErr = null;
      });
      _check(silent: true);
    });
    final tv = ref.watch(currentTvProvider);
    return Scaffold(
      appBar: AppBar(title: Text(tr('Лаунчер')), actions: const [HelpButton(), Gap(8)]),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
        children: [
          const TvBanner(),
          if (tv != null) const Gap(12),
          // what needs doing (install / update / make it Home) comes first, not under 25 settings
          _statusCard(),
          const Gap(16),
          _SkinPreview(skin: skin, look: look),
          const Gap(20),
          _label(tr('Тема')),
          ..._themeCovered(),
          const Gap(10),
          SizedBox(
            height: 108,
            child: ListView.separated(
              scrollDirection: Axis.horizontal,
              itemCount: LauncherSkin.all.length,
              separatorBuilder: (_, __) => const Gap(10),
              itemBuilder: (_, i) {
                final s = LauncherSkin.all[i];
                return _SkinChip(
                  skin: s,
                  selected: s.id == skin.id,
                  locked: s.supporter && Supporter.instance.level <= 0 && !Pro.openFor(ref.read(currentTvProvider)),
                  // a supporter's theme: the way to get it, not a dead tile
                  onTap: () => s.supporter && Supporter.instance.level <= 0 && !Pro.openFor(ref.read(currentTvProvider))
                      ? (kIsProBuild
                          ? Navigator.push(context, MaterialPageRoute(builder: (_) => const ProUnlockScreen()))
                          : showSupportSheet(context))
                      : _selectSkin(s),
                ).animate(delay: (i * 50).ms).fadeIn().slideX(begin: .2, end: 0);
              },
            ),
          ),
          const Gap(14),
          ..._themeColours(skin, look),
          const Gap(20),
          _label(tr('Тонкая настройка')),
          const Gap(10),
          ..._lookGroups(look),
          if (_installed == true) _tvGroup(),
          const Gap(10),
          if (_installed == true) ThanksCard(title: tr('Нравится оформление?')),
          const SupportCard(compact: true),
        ],
      ),
    );
  }

  /// 2.06: «Цветовая тема» as on the TV: the background, the accent and the colour under the
  /// cursor, each a row of colour circles (Alexander: no pictures «как попугай», plain colours).
  List<Widget> _themeColours(LauncherSkin skin, LauncherLook look) {
    final note = _need(206);
    Widget row(String title, List<Color> colours, List<String> names, int value, ValueChanged<int> pick,
            {bool themeFirst = true}) =>
        Padding(
          padding: const EdgeInsets.only(bottom: 12),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text('$title: ${value < 0 ? tr('Как в теме') : names[value]}',
                style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
            const Gap(8),
            SizedBox(
              height: 40,
              child: ListView.separated(
                scrollDirection: Axis.horizontal,
                itemCount: colours.length,
                separatorBuilder: (_, __) => const Gap(10),
                itemBuilder: (_, i) {
                  final v = themeFirst ? i - 1 : i;
                  final on = v == value;
                  return Semantics(
                    label: v < 0 ? tr('Как в теме') : names[v],
                    selected: on,
                    button: true,
                    child: GestureDetector(
                      onTap: () => pick(v),
                      child: Container(
                        width: 40,
                        height: 40,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color: colours[i],
                          border: Border.all(color: on ? Colors.white : Colors.white24, width: on ? 3 : 1),
                        ),
                        child: on ? const Icon(Icons.circle, size: 12, color: Colors.white) : null,
                      ),
                    ),
                  );
                },
              ),
            ),
          ]),
        );
    return [
      if (note != null) Padding(padding: const EdgeInsets.only(bottom: 8),
          child: Text(note, style: TextStyle(fontSize: 12, color: AppColors.warn))),
      row(tr('Цвет фона'), [skin.bgBottom, ...LauncherPalette.bottom], LauncherPalette.names, look.themeBg,
          (v) => _setLook(look.copyWith(themeBg: v))),
      row(tr('Акцентный цвет'), [skin.accent, ...LauncherPalette.accent], LauncherPalette.names, look.themeAccent,
          (v) => _setLook(look.copyWith(themeAccent: v))),
      row(tr('Цвет выделения'),
          [for (var i = 0; i < LauncherPalette.sel.length; i++)
            i == 1 ? (look.themeAccent >= 0 ? LauncherPalette.accent[look.themeAccent] : skin.accent) : LauncherPalette.sel[i]],
          LauncherPalette.selNames, look.themeSel, (v) => _setLook(look.copyWith(themeSel: v)), themeFirst: false),
    ];
  }

  Widget _label(String text) => Text(text.toUpperCase(),
      style: TextStyle(
          fontSize: 11, fontWeight: FontWeight.w600, letterSpacing: .8, color: AppColors.fgMuted));

  Widget _card({required Widget child}) => Container(
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: AppColors.bgCard,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: AppColors.cardBd),
        ),
        // ListTile / SwitchListTile paint on the nearest Material: without this one the card's
        // colour hides their splashes (debug assertion «ListTile background color … invisible»)
        child: Material(type: MaterialType.transparency, child: child),
      );

  /// Groups the owner opened (kept while the app runs, so a tab switch doesn't fold them).
  static final Set<String> _open = {};

  /// A setting the TV's launcher is too old for: say so on the row, not in one line at the end.
  // versionCode 122 is «1.22», 99 is «0.99» (1.3.141: it said «0.122»)
  String _lv(int v) => '${v ~/ 100}.${(v % 100).toString().padLeft(2, '0')}';

  /// «Приложения на главном»: right under the favourites / on the second screen (▼) / there too,
  /// with the favourites at the bottom of the first one — as in the TV's own settings.
  Widget _appsPlace(LauncherLook look) => _pills(
      tr('Остальные приложения'),
      [tr('Сразу под избранным'), tr('На втором экране (кнопка ▼)'), tr('На втором экране, избранное внизу')],
      !look.appsBelow ? 0 : look.favBottom ? 2 : 1,
      (v) => _setLook(look.copyWith(appsBelow: v > 0, favBottom: v == 2)));

  /// «Фон под значком»: as is / no background (from launcher 3.25) / one plate for all / the theme's colour.
  int get _plateNow {
    final st = _ti('iconStyle', 0).clamp(0, 2);
    final kind = st == 0 ? 0 : st == 2 ? 3 : _ti('iconPlateAlpha', 100) == 0 ? 1 : 2;
    return !_has325 && kind > 0 ? (kind == 3 ? 2 : 1) : kind;
  }

  Future<void> _setPlate(int v) async {
    final kind = !_has325 && v > 0 ? v + 1 : v;
    if (kind == 1) await _tvOne('ei', 'iconPlateAlpha', 0);
    if (kind == 2 && _ti('iconPlateAlpha', 100) == 0) await _tvOne('ei', 'iconPlateAlpha', 100);
    await _tvOne('ei', 'iconStyle', kind == 0 ? 0 : kind == 3 ? 2 : 1);
  }

  String? _need(int v) => v > 0 && _installed == true && _version != null && _version! < v
      ? tr('Нужен лаунчер {0} или новее — обновите его вверху', [_lv(v)])
      : null;

  /// [mark]: a NewMarks id — a blue dot on the group until it is opened (1.3.346).
  Widget _group(String id, IconData icon, String title, String summary, List<Widget> children, {String? mark}) =>
      Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: _Group(
          icon: icon,
          title: title,
          summary: summary,
          mark: mark,
          open: _open.contains(id),
          onTap: () {
            HapticFeedback.selectionClick();
            if (mark != null) NewMarks.instance.seen(mark);
            setState(() {
              if (!_open.remove(id)) _open.add(id);
            });
          },
          children: children,
        ),
      );

  /// 1.3.365: a named block of settings inside a group — the header in the theme's accent, the
  /// settings on a panel of their own (a tester: «сделай заголовки другим цветом, чтоб ориентир был лучше»).
  Widget _block(String title, List<Widget> children) => children.isEmpty ? const SizedBox.shrink() : Padding(
        padding: const EdgeInsets.only(top: 14),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Semantics(
            header: true,
            child: Padding(
              padding: const EdgeInsets.only(left: 4, bottom: 8),
              child: Text(title, style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.accent)),
            ),
          ),
          Material(
            color: Color.alphaBlend(AppColors.fg.withValues(alpha: .05), AppColors.bgCard),
            borderRadius: BorderRadius.circular(14),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: children),
            ),
          ),
        ]),
      );

  /// The name over a part of the list of groups («Как выглядит»…), as on the TV.
  Widget _part(String title) => Padding(
        padding: const EdgeInsets.fromLTRB(4, 12, 4, 10),
        child: Semantics(
          header: true,
          child: Text(title, style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.accent)),
        ),
      );

  /// A row that opens something: a sheet or the launcher's editor.
  Widget _link(IconData icon, String title, String? value, VoidCallback onTap, {int need = 0, String? mark}) {
    final note = _need(need);
    return ListTile(
      contentPadding: EdgeInsets.zero,
      dense: true,
      leading: Icon(icon, color: AppColors.accent),
      title: Row(children: [
        Flexible(child: Text(title, style: _nameStyle)),
        if (mark != null) ...[const Gap(6), NewDot(mark: mark)],
      ]),
      subtitle: value == null && note == null
          ? null
          : Text(note ?? value!, style: TextStyle(fontSize: 12, color: note == null ? AppColors.fgMuted : AppColors.warn)),
      trailing: Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
      onTap: note == null ? onTap : null,
    );
  }

  Widget _btn(IconData icon, String title, VoidCallback onTap) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: OutlinedButton.icon(icon: Icon(icon, size: 18), label: Text(title), onPressed: onTap),
      );

  void _openEdit(int tab) {
    final tv = ref.read(currentTvProvider);
    if (tv == null || _installed != true) return;
    Navigator.push(context, MaterialPageRoute(builder: (_) => LauncherEditScreen(tv: tv, tab: tab)));
  }

  Future<void> _watchClear() async {
    await _tvOne('ez', 'watchClear', true);
    if (mounted) _say(tr('Список очищен'));
  }

  /// The launcher's own names and codes (Lang.java); '' — as the TV.
  static const _langs = <String, String>{'ru': 'Русский', 'en': 'English', 'uk': 'Українська', 'es': 'Español', 'pt': 'Português', 'de': 'Deutsch', 'fr': 'Français', 'it': 'Italiano', 'be': 'Беларуская', 'kk': 'Қазақша', 'uz': 'Oʻzbekcha', 'hy': 'Հայերեն', 'az': 'Azərbaycanca', 'ka': 'ქართული', 'ky': 'Кыргызча', 'tr': 'Türkçe', 'pl': 'Polski', 'ro': 'Română', 'zh': '中文', 'ja': '日本語', 'ko': '한국어', 'hi': 'हिन्दी', 'id': 'Bahasa Indonesia', 'vi': 'Tiếng Việt', 'th': 'ไทย', 'nl': 'Nederlands', 'cs': 'Čeština', 'el': 'Ελληνικά', 'hu': 'Magyar', 'sv': 'Svenska'};

  String _langName() => (_tv['lang'] ?? '').isEmpty ? tr('Как у телевизора') : _langs[_tv['lang']] ?? _tv['lang']!;

  Future<void> _pickLang() async {
    final now = _tv['lang'] ?? '';
    final v = await showModalBottomSheet<String>(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.bgCard,
      builder: (c) => SafeArea(
        child: SizedBox(
          height: MediaQuery.sizeOf(c).height * .7,
          child: Material(
            type: MaterialType.transparency,
            child: ListView(padding: const EdgeInsets.symmetric(vertical: 12), children: [
              for (final e in {'': tr('Как у телевизора'), ..._langs}.entries)
                ListTile(
                  title: Text(e.value),
                  trailing: e.key == now ? Icon(Icons.check_rounded, color: AppColors.accent) : null,
                  onTap: () => Navigator.pop(c, e.key),
                ),
            ]),
          ),
        ),
      ),
    );
    if (v != null && v != now) {
      // '""' for the TV's shell: an empty value would drop the extra
      await _tvOne('es', 'lang', v.isEmpty ? '""' : v);
      if (mounted) setState(() => _tv = {..._tv, 'lang': v});
    }
  }

  Set<String> get _skipSet => _pkgs('clockOverSkip');

  Set<String> _pkgs(String key) =>
      (_tv[key] ?? '').split(RegExp('[|,]')).where((x) => x.isNotEmpty && x != '-').toSet();

  /// «Не показывать в приложениях»: where the clock over apps stays away.
  Future<void> _pickClockSkip() => _pickApps('clockOverSkip', 'clockskip', tr('Не показывать в приложениях'));

  String _oneName(String key, String none) {
    final v = _tv[key] ?? '-';
    return v.isEmpty || v == '-' ? none : _appNames[v] ?? v;
  }

  final _appNames = <String, String>{};

  /// One app out of all, or none, kept on the TV under [key] (launcher 3.25).
  bool _picking = false;

  Future<void> _pickOne(String key, String title, String none, {required String hint}) async {
    NewMarks.instance.seen(key.toLowerCase());
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    // 1.3.369: the list takes seconds on a slow TV: repeated taps opened it several times (hakxer, 4PDA)
    if (_picking) return;
    _picking = true;
    final messenger = ScaffoldMessenger.of(context);
    messenger.showSnackBar(SnackBar(
      duration: const Duration(seconds: 30),
      content: LinearProgressIndicator(minHeight: 4, color: AppColors.accent),
    ));
    final List<LauncherApp> apps;
    try {
      apps = [...(await ref.read(adbServiceProvider).launcherState(tv)).apps.where((a) => !a.pkg.startsWith('tvc.sc.'))]
        ..sort((a, b) => a.label.toLowerCase().compareTo(b.label.toLowerCase()));
      _picking = false;
      messenger.hideCurrentSnackBar();
    } catch (e) {
      _picking = false;
      messenger.hideCurrentSnackBar();
      AppLog.error('app picker', e);
      _say(tr('Не получилось: телевизор не отвечает.'));
      return;
    }
    if (!mounted) return;
    for (final a in apps) {
      _appNames[a.pkg] = a.label;
    }
    final cur = _tv[key] ?? '-';
    final now = cur == '-' ? '' : cur;
    final v = await showModalBottomSheet<String>(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.bgCard,
      builder: (c) => SafeArea(
        child: SizedBox(
          height: MediaQuery.sizeOf(c).height * .75,
          child: Material(
            type: MaterialType.transparency,
            child: ListView(padding: const EdgeInsets.symmetric(vertical: 12), children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
                child: Text(title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
                child: Text(hint, style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
              ),
              for (final e in [('', none), for (final a in apps) (a.pkg, a.label)])
                ListTile(
                  title: Text(e.$2),
                  trailing: e.$1 == now ? Icon(Icons.check_rounded, color: AppColors.accent) : null,
                  onTap: () => Navigator.pop(c, e.$1),
                ),
            ]),
          ),
        ),
      ),
    );
    if (v == null || v == now) return;
    // '""' for the TV's shell: an empty value would drop the extra
    await _tvOne('es', key, v.isEmpty ? '""' : v);
    if (mounted) setState(() => _tv = {..._tv, key: v.isEmpty ? '-' : v});
  }

  /// Installed apps with ticks, kept on the TV under [key].
  Future<void> _pickApps(String key, String mark, String title) async {
    NewMarks.instance.seen(mark);
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    final List<LauncherApp> apps;
    try {
      apps = [...(await ref.read(adbServiceProvider).launcherState(tv)).apps]
        ..sort((a, b) => a.label.toLowerCase().compareTo(b.label.toLowerCase()));
    } catch (e) {
      AppLog.error('apps picker', e);
      _say(tr('Не получилось: телевизор не отвечает.'));
      return;
    }
    if (!mounted) return;
    final on = {..._pkgs(key)};
    final ok = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      backgroundColor: AppColors.bgCard,
      builder: (c) => StatefulBuilder(
        builder: (c, redraw) => SafeArea(
          child: SizedBox(
            height: MediaQuery.sizeOf(c).height * .75,
            child: Material(
              type: MaterialType.transparency,
              child: Column(children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 16, 16, 4),
                  child: Text(title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
                ),
                Expanded(
                  child: ListView(children: [
                    for (final a in apps)
                      CheckboxListTile(
                        value: on.contains(a.pkg),
                        activeColor: AppColors.accent,
                        title: Text(a.label),
                        onChanged: (v) => redraw(() => v == true ? on.add(a.pkg) : on.remove(a.pkg)),
                      ),
                  ]),
                ),
                Padding(
                  padding: const EdgeInsets.all(16),
                  child: SizedBox(
                    width: double.infinity,
                    child: FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Готово'))),
                  ),
                ),
              ]),
            ),
          ),
        ),
      ),
    );
    if (ok == true) await _tvOne('es', key, on.isEmpty ? '-' : on.join(','));
  }

  /// Choices as pills that wrap to a second line: the segmented buttons cut long words
  /// («Очень медленно», «Маленькие», five clock fonts) on a phone.
  /// 1.3.297: pills for a time in minutes: the usual [values] and «Своё…», which asks for any
  /// hours and minutes; a time that is not among the usual ones shows on that last pill.
  Widget _pillsOwn(String title, List<int> values, List<String> labels, int value, String Function(int) fmt,
      int ownStart, ValueChanged<int> onChanged, {int need = 0}) {
    final note = _need(need);
    final own = !values.contains(value);
    Future<void> pick() async {
      final start = own ? value : ownStart;
      final t = await showTimePicker(
        context: context,
        helpText: title,
        initialEntryMode: TimePickerEntryMode.input,
        initialTime: TimeOfDay(hour: (start ~/ 60) % 24, minute: start % 60),
        builder: (c, child) =>
            MediaQuery(data: MediaQuery.of(c).copyWith(alwaysUse24HourFormat: true), child: child!),
      );
      if (t != null && mounted) onChanged(t.hour * 60 + t.minute);
    }

    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(title, style: _nameStyle),
        const Gap(8),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (var i = 0; i < values.length; i++)
            _Pill(
              label: labels[i],
              selected: values[i] == value,
              onTap: () {
                if (values[i] != value) onChanged(values[i]);
              },
            ),
          _Pill(label: own ? fmt(value) : tr('Своё…'), selected: own, onTap: pick),
        ]),
        if (note != null) ...[
          const Gap(6),
          Text(note, style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.warn)),
        ],
      ]),
    );
  }

  TextStyle get _nameStyle => TextStyle(fontSize: 14.5, height: 1.3, fontWeight: FontWeight.w600, color: AppColors.fg);

  Widget _pills(String title, List<String> labels, int value, ValueChanged<int> onChanged,
      {List<IconData>? icons, List<TextStyle>? styles, String? hint, int need = 0}) {
    final note = _need(need);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(title, style: _nameStyle),
        const Gap(8),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (var i = 0; i < labels.length; i++)
            _Pill(
              label: labels[i],
              icon: icons?[i],
              style: styles?[i],
              selected: i == value,
              onTap: () {
                if (i != value) onChanged(i);
              },
            ),
        ]),
        if (hint != null) ...[
          const Gap(6),
          Text(hint, style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
        ],
        if (note != null) ...[
          const Gap(6),
          Text(note, style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.warn)),
        ],
      ]),
    );
  }

  Widget _sw(String title, String? sub, bool value, ValueChanged<bool> onChanged, {int need = 0}) {
    final note = _need(need);
    return SwitchListTile(
      contentPadding: EdgeInsets.zero,
      dense: true,
      title: Text(title, style: _nameStyle),
      subtitle: sub == null && note == null
          ? null
          : Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
              if (sub != null) Text(sub, style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
              if (note != null) Text(note, style: TextStyle(fontSize: 12, color: AppColors.warn)),
            ]),
      value: value,
      onChanged: onChanged,
    );
  }

  String? _azanStep;

  /// 1.3.248: each prayer's own minutes, as in the owner's mosque or app (a tester in Nazran:
  /// Zuhr is 12:20 there, the sun gives 11:55). −5 −1 [value] +1 +5 per row.
  Widget _prayerAdj(LauncherLook look) {
    final adj = LauncherLook.adjOf(look.prayerAdj);
    final names = [tr('Фаджр'), tr('Восход'), tr('Зухр'), tr('Аср'), tr('Магриб'), tr('Иша')];
    void set(int i, int v) {
      final a = [...adj];
      a[i] = v.clamp(-90, 90).toInt();
      _setLook(look.copyWith(prayerAdj: a.join(',')));
    }
    Widget step(String label, VoidCallback f) => SizedBox(
          width: 44, height: 36,
          child: OutlinedButton(
            style: OutlinedButton.styleFrom(padding: EdgeInsets.zero, foregroundColor: AppColors.fg,
                side: BorderSide(color: AppColors.cardBd)),
            onPressed: f,
            child: Text(label, style: const TextStyle(fontSize: 13)),
          ),
        );
    final note = _need(224);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr('Поправка по каждому намазу'), style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
        const Gap(4),
        Text(tr('Свои минуты для каждого намаза, как в вашей мечети или приложении. Например, Зухр +25.'),
            style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
        if (note != null) Text(note, style: TextStyle(fontSize: 12, color: AppColors.warn)),
        const Gap(6),
        for (var i = 0; i < 6; i++)
          if (i != 1 || look.prayerSunrise)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Row(children: [
                Expanded(child: Text(names[i], style: TextStyle(fontSize: 14, color: AppColors.fg))),
                step('−5', () => set(i, adj[i] - 5)),
                const Gap(4),
                step('−1', () => set(i, adj[i] - 1)),
                SizedBox(
                  width: 64,
                  child: Text(adj[i] == 0 ? '0' : '${adj[i] > 0 ? '+' : '−'}${adj[i].abs()} ${tr('мин')}',
                      textAlign: TextAlign.center,
                      style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700,
                          color: adj[i] == 0 ? AppColors.fgMuted : AppColors.accent)),
                ),
                step('+1', () => set(i, adj[i] + 1)),
                const Gap(4),
                step('+5', () => set(i, adj[i] + 5)),
              ]),
            ),
        if (adj.any((a) => a != 0))
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton(
              onPressed: () => _setLook(look.copyWith(prayerAdj: '0,0,0,0,0,0')),
              child: Text(tr('Сбросить все поправки')),
            ),
          ),
      ]),
    );
  }

  /// 2.08: «Время намаза» — the same settings as on the TV, plus the owner's azan and a test.
  Widget _prayerGroup(LauncherLook look) {
    const fixes = [-10, -5, -3, -2, -1, 0, 1, 2, 3, 5, 10];
    final methodL = [tr('Мусульманская всемирная лига'), tr('Египет'), tr('Умм аль-Кура (Мекка)'), tr('Северная Америка (ISNA)'), tr('Карачи'), tr('Россия (ДУМ РФ)'),
      // 1.3.327 (launcher 2.95): the printed table of Chechnya (АДИ, Грозный)
      if ((_version ?? 0) >= 295 || look.prayerMethod >= 6) tr('Чечня (таблица ДУМ ЧР)'),
      // 1.3.341 (launcher 3.07): the year's table for Nazran an owner sent
      if ((_version ?? 0) >= 307 || look.prayerMethod >= 7) tr('Ингушетия (таблица Назрани)'),
      // 1.3.350 (launcher 3.14): worked out for each town (Тагир, the chat)
      if ((_version ?? 0) >= 314 || look.prayerMethod == 8) tr('Дагестан')];
    final soundL = [tr('Без звука'), tr('Короткий сигнал'), tr('Своя запись азана')];
    const bellIdx = [0, 2, 3, 4, 5];
    final bellL = [tr('Фаджр'), tr('Зухр'), tr('Аср'), tr('Магриб'), tr('Иша')];
    final fixI = fixes.contains(look.prayerFix) ? fixes.indexOf(look.prayerFix) : 5;
    // 1.3.346: «Время намаза» became «Религии»: the holidays of two Christian calendars, each one
    // chosen on its own, and the prayer times as before (the owner: «назвал раздел Религии и в нём
    // чтобы было Намаз, Христианские и Католические … чтобы каждый выбирал что хочет»)
    final prayerSum = !look.prayerOn
        ? null
        : look.weatherCity.isEmpty
            ? tr('Нужен город — выберите его для погоды')
            : '${look.weatherCity} · ${methodL[look.prayerMethod.clamp(0, methodL.length - 1)]}';
    final sum = [
      if (look.holOrth) tr('Христианские праздники'),
      if (look.holCath) tr('Католические праздники'),
      if (_tb('holEk', false)) tr('Экадаши'),
      if (prayerSum != null) '${tr('Намаз')}: $prayerSum',
    ].join(' · ');
    return _group('prayer', Icons.auto_stories_rounded, tr('Религии'), sum.isEmpty ? tr('Выключено') : sum, mark: 'ekadashi', [
      _block(tr('Праздники'), [
      _sw(tr('Христианские праздники'),
          tr('Православный календарь: Рождество, Крещение, Пасха, Троица и другие. Над часами в день праздника и накануне.'),
          look.holOrth, (v) => _setLook(look.copyWith(holOrth: v)), need: 310),
      _sw(tr('Католические праздники'),
          tr('Католический календарь: Рождество, Пасха, Пятидесятница и другие. Над часами в день праздника и накануне.'),
          look.holCath, (v) => _setLook(look.copyWith(holCath: v)), need: 310),
      // 1.3.350 (launcher 3.14)
      _sw(tr('Экадаши'),
          tr('День поста по лунному календарю. Считается по восходу в городе погоды. Над часами в этот день и накануне.'),
          _tb('holEk', false), (v) => _tvOne('ez', 'holEk', v), need: 314),
      ]),
      _block(tr('Время намаза'), [
      _sw(tr('Время намаза на главном экране'), tr('Пять намазов у часов, плашка и звук в начале каждого'), look.prayerOn,
          (v) => _setLook(look.copyWith(prayerOn: v)), need: 208),
      if (look.prayerOn) ...[
        if (look.weatherCity.isEmpty)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: Text(tr('Время считается по городу из «Погода» (раздел «Верхняя строка»).'),
                style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.warn)),
          ),
        _pills(tr('Способ расчёта'), methodL, look.prayerMethod.clamp(0, methodL.length - 1), (v) => _setLook(look.copyWith(prayerMethod: v)),
            hint: look.prayerMethod == 6
                ? tr('Время из таблицы ДУМ ЧР для Грозного, как в мечетях Чечни. Город и время Асра здесь не меняют время.')
                : look.prayerMethod == 7
                    ? tr('Время из годовой таблицы для Назрани. Город и время Асра здесь не меняют время.')
                    : tr('Как считает ваша мечеть. Сравните первые дни с её расписанием.')),
        _pills(tr('Время Асра'), [tr('Обычное'), tr('Ханафитское')], look.prayerHanafi ? 1 : 0,
            (v) => _setLook(look.copyWith(prayerHanafi: v == 1))),
        _sw(tr('Показывать восход'), null, look.prayerSunrise, (v) => _setLook(look.copyWith(prayerSunrise: v))),
        _pills(tr('Затемнение фона виджета'), [tr('Стекло'), '20%', '40%', '60%', '80%', '95%'], look.prayerBg,
            (v) => _setLook(look.copyWith(prayerBg: v)), hint: tr('Если текст плохо видно на фото — сделайте фон темнее.'), need: 212),
        _pills(tr('Размер виджета'), const ['80%', '100%', '120%', '140%', '160%'], look.prayerSize,
            (v) => _setLook(look.copyWith(prayerSize: v)), need: 212),
        _pills(tr('Положение виджета'), const ['↑6', '↑4', '↑3', '↑2', '↑1', '•', '↓1', '↓2', '↓3', '↓4', '↓6'],
            const [-6, -4, -3, -2, -1, 0, 1, 2, 3, 4, 6].contains(look.prayerShift)
                ? const [-6, -4, -3, -2, -1, 0, 1, 2, 3, 4, 6].indexOf(look.prayerShift) : 5,
            (v) => _setLook(look.copyWith(prayerShift: const [-6, -4, -3, -2, -1, 0, 1, 2, 3, 4, 6][v])),
            hint: tr('Выше или ниже, под свой телевизор. • — у часов.'), need: 212),
        _pills(tr('Звук в начале намаза'), soundL, look.prayerSound, (v) => _setLook(look.copyWith(prayerSound: v)),
            hint: tr('Звук играет, только когда телевизор включён.')),
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 8),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(tr('Плашка и звук: какие намазы'), style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
            const Gap(8),
            Wrap(spacing: 8, runSpacing: 8, children: [
              for (var k = 0; k < bellIdx.length; k++)
                FilterChip(
                  label: Text(bellL[k]),
                  selected: look.prayerBells & (1 << bellIdx[k]) != 0,
                  onSelected: (on) => _setLook(look.copyWith(
                      prayerBells: on ? look.prayerBells | (1 << bellIdx[k]) : look.prayerBells & ~(1 << bellIdx[k]))),
                ),
            ]),
          ]),
        ),
        _pills(tr('Подогнать время'), [for (final f in fixes) '${f > 0 ? '+' : ''}$f'], fixI,
            (v) => _setLook(look.copyWith(prayerFix: fixes[v])), hint: tr('Минуты ко всем намазам, если в вашей мечети на пару минут иначе.')),
        _prayerAdj(look),
        const Gap(8),
        if (_azanStep != null)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Text(_azanStep!, style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
          ),
        Row(children: [
          Expanded(
            child: OutlinedButton.icon(
              icon: const Icon(Icons.library_music_rounded, size: 18),
              label: Text(tr('Своя запись азана')),
              onPressed: _azanStep != null ? null : _addAzan,
            ),
          ),
          const Gap(10),
          Expanded(
            child: OutlinedButton.icon(
              icon: const Icon(Icons.play_circle_outline_rounded, size: 18),
              label: Text(tr('Проверить на ТВ')),
              onPressed: () => _prayerTest(),
            ),
          ),
        ]),
        const Gap(6),
        Text(tr('Для плашки и звука нужна служба «Кнопка „Домой“ всегда сюда» на телевизоре.'),
            style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
      ],
      ]),
    ]);
  }

  void _say(String text) {
    if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> _prayerTest() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    try {
      await ref.read(adbServiceProvider).prayerTest(tv);
      _say(tr('Смотрите на телевизор: плашка и звук.'));
    } catch (e) {
      AppLog.error('prayer test', e);
      _say(tr('Не получилось: телевизор не отвечает.'));
    }
  }

  Future<void> _addAzan() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    var files = <PlatformFile>[];
    try {
      files = await FilePicker.pickFiles(
          type: FileType.custom, allowedExtensions: const ['mp3', 'm4a', 'aac', 'ogg', 'wav']);
    } catch (e) {
      AppLog.error('pick azan', e);
    }
    if (files.isEmpty) return;
    final f = files.first;
    final path = f.path;
    final file = path == null ? null : File(path);
    int? n;
    try {
      n = file != null ? await file.length() : await f.length();
    } catch (e) {
      AppLog.error('read azan', e);
    }
    if (n == null || n < 1000) {
      _say(tr('Не удалось прочитать файл. Сохраните его в «Файлы» и попробуйте снова.'));
      return;
    }
    if (n > 15 * 1024 * 1024) {
      _say(tr('Файл больше 15 МБ — возьмите запись покороче.'));
      return;
    }
    if (!mounted) return;
    setState(() => _azanStep = tr('Отправляем запись на телевизор…'));
    try {
      await ref.read(adbServiceProvider).addAzan(
          tv, (name: f.name, length: n, open: () => file?.openRead() ?? f.readAsByteStream()));
      HapticFeedback.mediumImpact();
      final look = ref.read(launcherLookProvider);
      ref.read(launcherLookProvider.notifier).set(look.copyWith(prayerSound: 2));
      _say(tr('Запись азана на телевизоре. Нажмите «Проверить на ТВ».'));
    } on AdbException catch (e) {
      AppLog.error('azan', e);
      _say(e.message);
    } catch (e) {
      AppLog.error('azan', e);
      _say(tr('Не получилось: телевизор не отвечает.'));
    }
    if (mounted) setState(() => _azanStep = null);
  }

  /// Fine settings in five folding groups, each with a one-line summary of what is set.
  List<Widget> _lookGroups(LauncherLook look) {
    String join(List<String> xs) => xs.where((s) => s.isNotEmpty).join(' · ');
    final s0 = look.style == 0, s1 = look.style == 1, s2 = look.style == 2;

    final styleL = [tr('Плитки'), tr('Часы и док'), tr('Витрина')];
    final favL = [tr('Один ряд'), tr('По 4'), tr('По 5'), tr('По 6')];
    final favI = const [0, 4, 5, 6].contains(look.favCols) ? const [0, 4, 5, 6].indexOf(look.favCols) : 0;
    final inputsL = [tr('Вверху'), tr('Внизу'), tr('Скрыты')];
    final barL = [tr('Крупные'), tr('Средние'), tr('Мелкие')];
    final sizeL = [tr('Меньше'), tr('Обычные'), tr('Крупнее'), tr('Огромные')];
    final sizeI = const [80, 100, 130, 160].indexOf(look.clockSize).clamp(0, 3);
    final fontL = [tr('Тонкий'), tr('Лёгкий'), tr('Обычный'), tr('Узкий'), tr('Жирный')];
    final posL = [tr('Слева'), tr('По центру')];
    final iconsL = [tr('Авто'), tr('Иконки'), tr('ТВ-баннеры'), tr('Маленькие')];
    final shapeL = [tr('Скруглённые'), tr('Круглые')];
    final tilesL = [tr('Мелкие'), tr('Обычные'), tr('Крупные')];
    final animL = [tr('Полные'), tr('Мягкие'), tr('Выкл.')];
    final speedL = [tr('Авто'), tr('Быстро'), tr('Медленно'), tr('Очень медленно')];
    final autoL = [tr('Нет'), tr('Каждый час'), tr('Каждый день')];
    // «Размер часов» multiplies «Часы вверху» on the tiles screen: there the three presets are
    // enough, the fine size stays only for whoever already changed it
    final showSize = !s0 || look.clockSize != 100;
    // small icons are always round; TV banners have no shape
    final showShape = look.icons == 0 || look.icons == 1;
    // 1.3.358: the blue dot of «Гороскоп» only where the group is shown (it never appeared before)
    if (!_clean && _tb('horoAvail', false)) NewMarks.instance.offer('horoscope');

    final lightNow = _tb('light', false);
    final festNow = (_tv['festNow'] ?? '-') != '-' && (_tv['festNow'] ?? '').isNotEmpty;
    final offByLight = lightNow ? tr('Сейчас не действует: включён «Лёгкий режим».') : null;
    final labelsL = [tr('Всегда'), tr('При наведении'), tr('Скрыто')];

    // 1.3.353: the TV's own sections, names and order (Optimus Prime, the chat: «в лаунчере на ТВ и
    // в приложении они различаются, а чего-то и вовсе может не быть»). A new setting goes into the
    // section it has in SettingsActivity, under the same name.
    return [
      if (kShowProEntry) ...[
        const Gap(4),
        Center(
          child: FilledButton.icon(
            icon: const Icon(Icons.auto_awesome_rounded, size: 18),
            label: Text(tr('Применить премиум-вид')),
            onPressed: () => _applyProLook(look),
          ),
        ),
        const Gap(8),
        Center(
          child: OutlinedButton.icon(
            icon: const Icon(Icons.layers_rounded, size: 18),
            label: Text(tr('Копии и сцены')),
            style: OutlinedButton.styleFrom(foregroundColor: AppColors.fg, side: BorderSide(color: AppColors.cardBd)),
            onPressed: () async {
              await Navigator.push(context, MaterialPageRoute(builder: (_) => const ProCopiesScreen()));
              if (mounted) _check(silent: true);
            },
          ),
        ),
        const Gap(4),
      ],
      _part(tr('Как выглядит')),
      _group('look', Icons.palette_rounded, tr('Внешний вид'),
          join([
            styleL[look.style],
            tr('Анимации: {0}', [animL[look.anim]]),
            if (lightNow) tr('Лёгкий режим'),
            if (look.skinAuto > 0) autoL[look.skinAuto],
          ]), mark: 'bigfocus', [
        _block(tr('Экран и тема'), [
        _pills(tr('Вид главного экрана'), styleL, look.style, (v) => _setLook(look.copyWith(style: v)),
            icons: const [Icons.grid_view_rounded, Icons.schedule_rounded, Icons.view_carousel_rounded]),
        _pills(tr('Менять тему автоматически'), autoL, look.skinAuto, (v) => _setLook(look.copyWith(skinAuto: v)), need: 48),
        ]),
        if (!_clean) _block(tr('Оформление'), [
        ..._festRow(),
        ]),
        if (kIsProBuild && _tb('clean', false)) _block('Pro', [
          if (look.style == 2)
            _sw(tr('Большая картинка'), tr('Картинка выбранного приложения на полэкрана. Только у приложений с баннером для ТВ.'),
                _tb('cinema', false), (v) => _tvOne('ez', 'cinema', v), need: 336),
          _sw(tr('Наклон плитки'), offByLight, _tb('tilt', false), (v) => _tvOne('ez', 'tilt', v), need: 336),
        ]),
        _block(tr('Выбранная плитка'), [
        _pills(
            tr('Рамка'),
            [
              tr('Белая'), tr('Цвет темы'), tr('Без рамки'), tr('Свечение'),
              // «Точка» from launcher 1.23 on
              if (!(_installed == true && _version != null && _version! < 123) || look.ringDot) tr('Точка'),
            ],
            look.ringDot ? 4 : (look.ringGlow ? 3 : (look.ringOff ? 2 : (look.ringAccent ? 1 : 0))),
            (v) => _setLook(look.copyWith(ringAccent: v == 1, ringOff: v == 2, ringGlow: v == 3, ringDot: v == 4))),
        _pills(tr('Увеличение'), [tr('Обычное'), tr('Сильное')], _tb('bigFocus', false) ? 1 : 0,
            (v) => _tvOne('ez', 'bigFocus', v == 1),
            hint: tr('Сильное: выбранная плитка заметно крупнее остальных. Удобно, если плохо видно с дивана.'), need: 325),
        ]),
        _block(tr('Стекло'), [
        _pills(tr('Вид стекла'), [tr('Светлое'), tr('Прозрачное'), tr('Тёмное'), tr('Матовое')], look.shelf,
            (v) => _setLook(look.copyWith(shelf: v)),
            hint: tr('Под избранным, доком, часами и значками вверху'), need: 72),
        if (look.shelf == 3 && look.style == 0)
          _sw(tr('Стекло под приложениями'), null, _tb('appsGlass', true), (v) => _tvOne('ez', 'appsGlass', v), need: 253),
        // 1.3.320 (launcher 2.88): the glass in per cent (NORD)
        if (look.shelf != 1)
          _pills(tr('Прозрачность стекла'), [tr('Как в стиле'), '0%', '25%', '50%', '75%', '90%'],
              const [-1, 0, 25, 50, 75, 90].indexOf(_ti('glassPct', -1)).clamp(0, 5),
              (v) => _tvOne('ei', 'glassPct', const [-1, 0, 25, 50, 75, 90][v]),
              hint: tr('Чем больше процент, тем меньше видно стекло под доком и избранным'), need: 288),
        _pills(tr('Прозрачность меню настроек'),
            const ['90%', '70%', '50%', '30%', '10%'], look.panelDim,
            (v) => _setLook(look.copyWith(panelDim: v)),
            hint: tr('Насколько виден главный экран под настройками лаунчера'), need: 197),
        ]),
        _block(tr('Движение'), [
        _pills(tr('Анимации'), animL, look.anim, (v) => _setLook(look.copyWith(anim: v)), hint: offByLight),
        // 1.3.328: where it is seen (january73: «как ни пытался увидеть, не могу»)
        _sw(tr('Живой фон'), tr('Свечение медленно плывёт по экрану. Видно только на обычном фоне темы: под своими обоями, видеообоями и картинкой оформления его нет, а с выключенными анимациями и в «Лёгком режиме» оно стоит.'), look.ambient,
            (v) => _setLook(look.copyWith(ambient: v))),
        if (look.ambient)
          _pills(tr('Скорость живого фона'), speedL, const [0, 8, 30, 90].indexOf(look.ambientSec).clamp(0, 3),
              (v) => _setLook(look.copyWith(ambientSec: const [0, 8, 30, 90][v])), need: 48),
        _sw(tr('Заставка при запуске'), offByLight, _tb('splash', true), (v) => _tvOne('ez', 'splash', v), need: 253),
        ]),
        _block(tr('Перенести вид на другой телевизор'), [
        const Gap(4),
        Row(children: [
          Expanded(
            child: OutlinedButton.icon(
              icon: const Icon(Icons.qr_code_2_rounded, size: 18),
              label: Text(tr('Поделиться видом')),
              onPressed: () => _shareLook(look),
            ),
          ),
          const Gap(10),
          Expanded(
            child: OutlinedButton.icon(
              icon: const Icon(Icons.input_rounded, size: 18),
              label: Text(tr('Ввести код вида')),
              onPressed: () => _importLook(look),
            ),
          ),
        ]),
        ]),
      ]),
      _group('home', Icons.dashboard_rounded, tr('Главный экран'),
          join([
            tr('Размер плиток: {0}', [tilesL[look.tiles]]),
            tr('Избранное: {0}', [favL[favI]]),
            'HDMI: ${inputsL[look.inputs]}',
          ]), mark: 'clearplate', [
        _block(tr('Плитки'), [
        _pills(tr('Размер плиток'), tilesL, look.tiles, (v) => _setLook(look.copyWith(tiles: v))),
        // 1.3.358 (launcher 3.22): both asked for by Optimus Prime
        _pills(tr('Расстояние между плитками'), [tr('Обычное'), tr('Среднее'), tr('Плотное')],
            _ti('gridGap', _tb('gridTight', false) ? 2 : 0).clamp(0, 2), (v) => _tvOne('ei', 'gridGap', v),
            hint: tr('Чем плотнее, тем ближе значки друг к другу и тем больше их в ряду. Размер почти не меняется.'), need: 324),
        _pills(tr('Порядок'), [tr('Свой'), tr('По использованию')], _tb('sortUse', false) ? 1 : 0,
            (v) => _tvOne('ez', 'sortUse', v == 1),
            hint: tr('По использованию: чем чаще открываете, тем ближе к началу. Меняется раз в день. Избранное остаётся на месте.'), need: 322),
        // 1.3.327 (launcher 2.95): the colour of the app in focus over the wallpaper (FoxEye: «закрывает свечением фон»)
        if (s2 && _tv.containsKey('heroGlow'))
          _pills(tr('Подсветка витрины'), [tr('Выключена'), tr('Слабая'), tr('Сильная')], _ti('heroGlow', 1).clamp(0, 2),
              (v) => _tvOne('ei', 'heroGlow', v)),
        _link(Icons.visibility_off_rounded, tr('Скрытые приложения'), null, () => _openEdit(0)),
        ]),
        _block(tr('Значки'), [
        _pills(tr('Вид'), iconsL, look.icons, (v) => _setLook(look.copyWith(icons: v))),
        if (showShape)
          _pills(tr('Форма'), shapeL, look.iconShape, (v) => _setLook(look.copyWith(iconShape: v)),
              icons: const [Icons.crop_square_rounded, Icons.circle_outlined],
              // launcher 0.88: «Плитки» favourites turn round too, the hint about banners is gone
              need: 62),
        // 1.3.365: «Стиль иконок» and the plate's 100 % in one row: a tester could not find how to
        // take the plate off (it showed only after «Единая подложка» was picked)
        _pills(tr('Фон под значком'), [tr('Как есть'), if (_has325) tr('Без фона'), tr('Общая подложка'), tr('Под цвет темы')],
            _plateNow, _setPlate, need: 303),
        if (_ti('iconStyle', 0) == 1 && _ti('iconPlateAlpha', 100) != 0) ...[
          _pills(
              tr('Подложка'),
              [tr('Цвет темы'), tr('Стекло'), tr('Графит'), tr('Тёмно-синяя'), tr('Чёрная'), tr('Светлая'), tr('Свой цвет')],
              _ti('iconPlate', 0).clamp(0, 6),
              (v) => v == 6 ? _askPlateHex() : _tvOne('ei', 'iconPlate', v),
              need: 303),
          _pills(tr('Прозрачность подложки'), const ['0%', '15%', '30%', '50%', '70%'],
              const [100, 85, 70, 50, 30].indexOf(_ti('iconPlateAlpha', 100)).clamp(0, 4),
              (v) => _tvOne('ei', 'iconPlateAlpha', const [100, 85, 70, 50, 30][v]), need: 303),
        ],
        if (s1)
          _sw(tr('Значки ⚙ и ⋯ в доке'), look.dockButtons ? null : tr('Скрыты — они в правом верхнем углу'),
              look.dockButtons, (v) => _setLook(look.copyWith(dockButtons: v)), need: 146),
        ]),
        _block(tr('Подписи'), [
        // one choice, as on the TV (two switches here before)
        _pills(tr('Названия приложений'), labelsL, look.noLabels ? 2 : look.labels ? 0 : 1,
            (v) => _setLook(v == 2 ? look.copyWith(noLabels: true) : look.copyWith(noLabels: false, labels: v == 0)), need: 83),
        if (s2)
          _sw(tr('Название приложения над плитками'), null, look.heroTitle,
              (v) => _setLook(look.copyWith(heroTitle: v))),
        _sw(tr('Названия разделов'), tr('Подписи «Избранное» и «Приложения» на главном экране'), _tb('sectionTitles', true),
            (v) => _tvOne('ez', 'sectionTitles', v), need: 253),
        ]),
        _block(tr('Избранное'), [
        _pills(tr('Расположение'), favL, favI, (v) => _setLook(look.copyWith(favCols: const [0, 4, 5, 6][v]))),
        // 1.3.327: favourites on «Все приложения» of «Часы и док» (Artyom: «Избранное и так на рабочем столе»)
        if (s1 && _tv.containsKey('gridFav'))
          _pills(tr('Избранное во «Все приложения»'), [tr('Сверху'), tr('Не показывать'), tr('Внизу')],
              _ti('gridFav', 0).clamp(0, 2), (v) => _tvOne('ei', 'gridFav', v)),
        if (s0) ...[
          if (favI == 0)
            // 1.3.305: two choices, as on the TV since launcher 1.86. «Слева» has been drawn in
            // the middle since 1.62 and changed nothing (FoxEye: «по центру и слева — по центру»)
            _pills(tr('Рамка'), [tr('Во всю ширину'), tr('По центру')], look.favAlign == 0 ? 0 : 1,
                (v) => _setLook(look.copyWith(favAlign: v == 0 ? 0 : 2)), need: 68),
          // 1.3.259: the TV's three places (74150, Андрей: «на ТВ есть, в приложении нет»)
          _appsPlace(look),
        ],
        if (s2) _appsPlace(look),
        ]),
        _block(tr('ТВ и HDMI'), [
        _pills(tr('Где показывать источники'), inputsL, look.inputs, (v) => _setLook(look.copyWith(inputs: v))),
        _link(Icons.live_tv_rounded, tr('Что открывать по «ТВ»'), _oneName('tvApp', tr('Автоматически')),
            () => _pickOne('tvApp', tr('Что открывать по «ТВ»'), tr('Автоматически'),
                hint: tr('Например, Кинопоиск вместо эфира. Источник можно и добавить в избранное: удерживайте на нём ОК.')), need: 325),
        ]),
      ]),
      _group('bar', Icons.schedule_rounded, tr('Верхняя строка'),
          join([
            if (s0) '${tr('Часы')}: ${barL[look.barClock]}' else sizeL[sizeI],
            look.weatherCity.isEmpty ? tr('Без погоды') : tr('Погода: {0}', [look.weatherCity]),
          ]), mark: 'topapp', [
        _block(tr('Часы'), [
        _sw(tr('Часы, дата и погода'), tr('Выключите — на главном экране останутся только значки'), look.showClock,
            (v) => _setLook(look.copyWith(showClock: v)), need: 122),
        _pills(tr('Формат'), [tr('24 часа'), tr('12 часов')], look.clock24 ? 0 : 1, (v) => _setLook(look.copyWith(clock24: v == 0))),
        if (s0)
          _pills(tr('Размер'), barL, look.barClock, (v) => _setLook(look.copyWith(barClock: v)), need: 61),
        if (showSize)
          _pills(s0 ? tr('Размер часов') : tr('Размер'), sizeL, sizeI,
              (v) => _setLook(look.copyWith(clockSize: const [80, 100, 130, 160][v]))),
        _pills(tr('Шрифт'), fontL, look.clockFont, (v) => _setLook(look.copyWith(clockFont: v)),
            styles: const [
              TextStyle(fontWeight: FontWeight.w200),
              TextStyle(fontWeight: FontWeight.w300),
              TextStyle(fontWeight: FontWeight.w400),
              TextStyle(fontWeight: FontWeight.w500, letterSpacing: -.6),
              TextStyle(fontWeight: FontWeight.w800),
            ]),
        _sw(tr('Стеклянные цифры'), tr('Цифры прозрачные, как стекло, со светлой кромкой'),
            _tb('glassDigits', false), (v) => _tvOne('ez', 'glassDigits', v), need: 288),
        // 1.3.350 (launcher 3.14): was on the TV only
        _pills(tr('Цвет'), [
          tr('Белый'), tr('Цвет акцента'), tr('Светло-жёлтый'), tr('Голубой'), tr('Мятный'),
          tr('Светло-розовый'), tr('Персиковый'), tr('Тёмно-серый'), tr('Чёрный'),
        ], _ti('clockInk', 0), (v) => _tvOne('ei', 'clockInk', v), need: 314),
        if (s1) _pills(tr('Расположение'), posL, look.clockPos, (v) => _setLook(look.copyWith(clockPos: v))),
        _sw(tr('Стекло под часами'), tr('Полупрозрачная подложка под часами, датой и погодой'), look.clockGlass,
            (v) => _setLook(look.copyWith(clockGlass: v)), need: 68),
        ]),
        _block(tr('Дата и погода'), [
        ListTile(
          contentPadding: EdgeInsets.zero,
          dense: true,
          leading: Icon(Icons.wb_cloudy_rounded, color: AppColors.accent),
          title: Text(tr('Погода'), style: _nameStyle),
          subtitle: Text(
              look.weatherCity.isEmpty
                  ? tr('Выключена — нажмите, чтобы выбрать город')
                  : _weatherErr == null
                      ? look.weatherCity
                      : '${look.weatherCity} — ${tr('телевизор не может получить погоду: проверьте, что на нём есть интернет')}',
              style: TextStyle(fontSize: 12, color: _weatherErr == null || look.weatherCity.isEmpty ? AppColors.fgMuted : AppColors.warn)),
          trailing: Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
          onTap: () => _pickCity(look),
        ),
        if (!s2)
          _pills(tr('Расположение'), [tr('Столбиком'), tr('В одну строку')], look.oneLine ? 1 : 0,
              (v) => _setLook(look.copyWith(oneLine: v == 1)), need: s1 ? 76 : 61),
        if (look.weatherCity.isNotEmpty)
          _sw(tr('Название города'), tr('Рядом с погодой на главном экране'), look.showCity,
              (v) => _setLook(look.copyWith(showCity: v)), need: 141),
        if (look.weatherCity.isNotEmpty)
          _sw(tr('Описание погоды'), tr('«Пасмурно», «Ясно» рядом с температурой'), look.showSky,
              (v) => _setLook(look.copyWith(showSky: v)), need: 294),
        if (s0 && !look.oneLine)
          _pills(tr('Шрифт даты'), [tr('Жирный'), tr('Тонкий')], look.dateBold ? 0 : 1,
              (v) => _setLook(look.copyWith(dateBold: v == 0)), need: 138),
        ]),
        _block(tr('Надписи над часами'), [
        if (s0)
          _sw(tr('Приветствие'), tr('«Добрый вечер» над часами'), look.greeting,
              (v) => _setLook(look.copyWith(greeting: v)), need: 61),
        // 1.3.351: in every view («Часы и док» shows it from launcher 3.15)
        _sw(tr('Отсчёт до Нового года'), tr('В декабре над часами: сколько осталось до Нового года, 1 января — поздравление.'),
            _tb('nyCountdown', true), (v) => _tvOne('ez', 'nyCountdown', v), need: 314),
        ]),
        _block(tr('Значки вверху'), [
        // «Часы» has only the corner icons (launcher 0.98)
        if (!look.cleanBar && look.style != 1)
          // 1.3.192: «Надписи» gone — the words ran off the screen on smaller TVs (Alexander, Sergey);
          // a saved «Надписи» counts as «Значки»
          _pills(tr('Как показывать'), [tr('Текст'), tr('Значки'), tr('Мини в углу')], look.barStyle,
              (v) => _setLook(look.copyWith(barStyle: v)), need: 68),
        // launcher 2.20: as before 2.02 — larger round icons, on the clock's line (UMID)
        if (!look.cleanBar && look.barStyle == 1)
          _pills(tr('Размер'), [tr('Обычные'), tr('Крупные')], look.topBig ? 1 : 0,
              (v) => _setLook(look.copyWith(topBig: v == 1)), need: 220),
        if (!look.cleanBar && look.barStyle != 2)
          _pills(tr('Место значков'), [tr('Над часами'), tr('Рядом с часами')], look.topLevel ? 1 : 0,
              (v) => _setLook(look.copyWith(topLevel: v == 1)), need: 220),
        if (!look.cleanBar)
          _link(Icons.apps_rounded, tr('Приложение вверху'), _oneName('topApp', tr('Нет')),
              () => _pickOne('topApp', tr('Приложение вверху'), tr('Нет'),
                  hint: tr('Значок любого приложения рядом с Wi-Fi: всегда на месте, открывается одним нажатием.')), need: 325, mark: 'topapp'),
        if (!look.cleanBar)
          _sw(tr('Bluetooth'),
              tr('Включён ли и что подключено; нажатие — включить, выключить или открыть настройки'), look.btPill,
              (v) => _setLook(look.copyWith(btPill: v)), need: 63),
        _sw(tr('Заряд пульта'), tr('Сколько осталось у Bluetooth-пульта; оранжевым, когда пора заряжать'),
            look.btBattery, (v) => _setLook(look.copyWith(btBattery: v)), need: 146),
        _sw(tr('Память'), tr('Нажатие закрывает приложения в фоне и освобождает память'), look.memPill,
            (v) => _setLook(look.copyWith(memPill: v)), need: 36),
        if (look.memPill && !look.cleanBar && (look.barStyle != 0 || look.style == 1))
          _sw(tr('Цифры памяти при наведении'), null, look.memLabel, (v) => _setLook(look.copyWith(memLabel: v)), need: 99),
        _sw(tr('Кнопка питания'), tr('Выключение и перезагрузка с главного экрана'), look.powerIcon,
            (v) => _setLook(look.copyWith(powerIcon: v)), need: 142),
        _sw(tr('Только шестерёнка вверху'), tr('Без плашек сети и «Настройки ТВ»: шестерёнка открывает настройки ТВ, удержание — настройки лаунчера'),
            look.cleanBar, (v) => _setLook(look.copyWith(cleanBar: v)), need: 49),
        if (!look.cleanBar)
          _sw(tr('Шестерёнка лаунчера вверху'), null, _tb('gearTop', true), (v) => _tvOne('ez', 'gearTop', v), need: 253),
        ]),
        _block(tr('Часы поверх приложений'), [
        // 1.3.350 (launcher 3.14): «Часы поверх приложений» here too — it was on the TV only
        _sw(tr('Показывать'),
            tr('Время и погода одной строкой в углу поверх всех приложений: IPTV, YouTube, эфир, HDMI. На главном экране строки нет. Пульту не мешает.'),
            _tb('clockOver', false), (v) => _tvOne('ez', 'clockOver', v), need: 314),
        if (_tb('clockOver', false)) ...[
          _pills(tr('Угол'), [tr('Справа вверху'), tr('Слева вверху'), tr('Справа внизу'), tr('Слева внизу')],
              _ti('clockOverCorner', 0), (v) => _tvOne('ei', 'clockOverCorner', v), need: 314),
          _pills(tr('Размер'), [tr('Мелкая'), tr('Средняя'), tr('Крупная')], _ti('clockOverSize', 1),
              (v) => _tvOne('ei', 'clockOverSize', v), need: 314),
          _pills(tr('Подложка'), [tr('Лёгкая'), tr('Средняя'), tr('Плотная'), if (_has325) tr('Без фона')], _ti('clockOverAlpha', 1),
              (v) => _tvOne('ei', 'clockOverAlpha', v), need: 314),
          _link(Icons.do_not_disturb_on_outlined, tr('Не показывать в приложениях'),
              _skipSet.isEmpty ? tr('Нет') : '${_skipSet.length}', _pickClockSkip, need: 317),
        ],
        ]),
      ]),
      _group('bg', Icons.wallpaper_rounded, tr('Обои и фоторамка'),
          join([
            '${tr('Обои')}: ${_tv['wallpaper'] == '1' ? tr('Своё фото') : tr('Тема')}',
            if (look.weatherFx) tr('Погода на обоях'),
          ]), [
        _link(Icons.photo_library_rounded, _clean ? '${tr('Обои')} · ${tr('Фоторамка')}' : '${tr('Обои')} · ${tr('Живые обои')} · ${tr('Фоторамка')}', null, () => _openEdit(2)),
        _sw(tr('Погода на обоях'),
            look.weatherFx && festNow
                ? tr('Сейчас не видно: включено «Оформление».')
                : look.weatherFx && offByLight != null
                    ? offByLight
                    : tr('Дождь, снег, туман или гроза поверх фона — по погоде в вашем городе'),
            look.weatherFx, (v) => _setLook(look.copyWith(weatherFx: v)), need: 146),
      ]),
      _part(tr('Как работает')),
      _group('watch', Icons.history_rounded, tr('Плеер и история'),
          join([
            if (look.nowPlaying) tr('Сейчас играет'),
            if (!look.watchRow) '${tr('Продолжить просмотр')}: ${tr('Скрыто')}',
            if (look.watchRow) look.watchPos == 0 ? tr('Над избранным') : tr('Под избранным'),
            if (look.watchRow) '${tr('Сколько карточек')}: ${look.watchMax > 0 ? look.watchMax : tr('Авто')}',
          ]), mark: 'watchskip', [
        _block(tr('Сейчас играет'), [
        _sw(tr('Показывать'), tr('Музыка или видео на паузе: обложка и кнопки ⏮ ⏯ ⏭ на главном экране'),
            look.nowPlaying, (v) => _setLook(look.copyWith(nowPlaying: v)), need: 146),
        ]),
        _block(tr('История просмотра'), [
        // 1.3.261: what was left unfinished in YouTube, Лайт and the other players
        _sw(tr('Продолжить просмотр'), tr('Ряд с тем, что вы недосмотрели в YouTube, Лайте и других приложениях: ОК — продолжить'),
            look.watchRow, (v) => _setLook(look.copyWith(watchRow: v)), need: 231),
        if (look.watchRow) ...[
          _pills(tr('Где ряд'), [tr('Над избранным'), tr('Под избранным')], look.watchPos,
              (v) => _setLook(look.copyWith(watchPos: v)), need: 231),
          _pills(tr('Сколько карточек'), [tr('Авто'), '3', '4', '5'], const [0, 3, 4, 5].indexOf(look.watchMax).clamp(0, 3),
              (v) => _setLook(look.copyWith(watchMax: const [0, 3, 4, 5][v])), need: 233),
          _pills(tr('Карточки'), [tr('С названием'), tr('Только картинка')], look.watchCompact ? 1 : 0,
              (v) => _setLook(look.copyWith(watchCompact: v == 1)), need: 231),
        ],
        if (look.watchRow)
          _link(Icons.playlist_remove_rounded, tr('Не показывать эти приложения'),
              _pkgs('watchSkip').isEmpty ? tr('Нет') : '${_pkgs('watchSkip').length}',
              () => _pickApps('watchSkip', 'watchskip', tr('Не показывать эти приложения')), need: 321, mark: 'watchskip'),
        if (look.watchRow) _btn(Icons.delete_sweep_rounded, tr('Очистить список просмотра'), _watchClear),
        ]),
      ]),
      _group('remote', Icons.settings_remote_rounded, tr('Пульт и кнопки'),
          '${tr('Громкость при зажатии')}: ${_tb('volSmooth', true) ? tr('Плавно') : tr('Шагами')}', [
        _pills(tr('Громкость при зажатии'), [tr('Плавно'), tr('Шагами')], _tb('volSmooth', true) ? 0 : 1,
            (v) => _tvOne('ez', 'volSmooth', v == 0),
            hint: _ti('keysMapped', 0) > 0
                ? tr('Громкость идёт шагами, потому что на пульте назначены свои кнопки. Чтобы она стала плавной, уберите их в «Кнопки пульта».')
                : tr('«Плавно» — как у телевизора. «Шагами» — лаунчер ловит кнопки пульта: работают «Источник», ⚙ и двойное «Домой».'),
            need: 253),
        // 1.3.350 (launcher 3.14): was on the TV only; works when the launcher catches the keys
        if (!_tb('volSmooth', true))
          _pills(tr('Удержание «Домой»'), [tr('Запущенные приложения'), tr('Главный экран'), tr('Ничего')],
              _ti('homeHold', 0), (v) => _tvOne('ei', 'homeHold', v), need: 314),
        _sw(tr('Пульт с телефона по Wi-Fi'), null, _tb('lanRemote', true),
            (v) => _tvOne('ez', 'lanRemote', v), need: 253),
        Text(tr('Свои кнопки и голос с пульта настраиваются на телевизоре: шестерёнка → «Пульт и кнопки».'),
            style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
      ]),
      _group('night', Icons.power_settings_new_rounded, tr('Включение и сон'),
          '${tr('Ночной режим')}: ${[tr('Выключен'), tr('Всегда'), tr('По расписанию')][_ti('nightMode', 0).clamp(0, 2)]}', [
        _link(Icons.play_circle_outline_rounded, tr('При включении ТВ'), null, () => _openEdit(0)),
        _block(tr('Ночной режим'), [
        _pills(tr('Ночной режим'), [tr('Выключен'), tr('Всегда'), tr('По расписанию')], _ti('nightMode', 0).clamp(0, 2),
            (v) => _tvOne('ei', 'nightMode', v), need: 253),
        if (_ti('nightMode', 0) != 0)
          _pills(tr('Сила'), const ['1', '2', '3', '4', '5'], (_ti('nightLevel', 3) - 1).clamp(0, 4),
              (v) => _tvOne('ei', 'nightLevel', v + 1), need: 253),
        if (_ti('nightMode', 0) == 2) ...[
          _pills(tr('Включать в'), const ['18:00', '19:00', '20:00', '21:00', '22:00', '23:00'],
              const [1080, 1140, 1200, 1260, 1320, 1380].indexOf(_ti('nightFrom', 1200)).clamp(0, 5),
              (v) => _tvOne('ei', 'nightFrom', const [1080, 1140, 1200, 1260, 1320, 1380][v]), need: 253),
          _pills(tr('Выключать в'), const ['05:00', '06:00', '07:00', '08:00', '09:00'],
              const [300, 360, 420, 480, 540].indexOf(_ti('nightTo', 420)).clamp(0, 4),
              (v) => _tvOne('ei', 'nightTo', const [300, 360, 420, 480, 540][v]), need: 253),
        ],
        ]),
        _block(tr('Сон и заставка'), [
        _link(Icons.bedtime_outlined, tr('Экран гаснет без пульта'), null, () {
          final tv = ref.read(currentTvProvider);
          if (tv != null) showScreenSleepSheet(context, tv);
        }),
        ]),
      ]),
      _group('kidsTime', Icons.child_care_rounded, tr('Детский режим'),
          join([
            if (_tv.containsKey('kidsOn')) _tb('kidsOn', false) ? tr('Включён') : tr('Выключен'),
            look.kidsLimit > 0 ? tr('{0} в день', [_kidsDur(look.kidsLimit)]) : tr('Без лимита'),
            if (look.kidsBedFrom >= 0) tr('отбой {0}', [_hhmm(look.kidsBedFrom)]),
          ]), [
        // 2.53: one section, as on the TV (Андрей): switching on, the apps and the PIN live in
        // the editor (they need the app list), the time and today's minutes right here
        Padding(
          padding: const EdgeInsets.only(bottom: 6),
          child: OutlinedButton.icon(
            icon: const Icon(Icons.apps_rounded, size: 18),
            label: Text(tr('Включить, приложения и PIN')),
            onPressed: () {
              final tv = ref.read(currentTvProvider);
              if (tv == null) return;
              Navigator.push(context, MaterialPageRoute(builder: (_) => LauncherEditScreen(tv: tv)));
            },
          ),
        ),
        if (_tv.containsKey('kidsUsedMin'))
          Padding(
            padding: const EdgeInsets.only(bottom: 4),
            child: Text(tr('Сегодня посмотрено: {0}', [_kidsDur(_ti('kidsUsedMin', 0))]),
                style: TextStyle(fontSize: 14, color: AppColors.fg)),
          ),
        Text(tr('Работает, когда на телевизоре включён детский режим. Когда время выйдет, продлить можно по PIN на телевизоре или кнопкой ниже.'),
            style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
        // 1.3.297: any time of one's own beside the usual ones (an owner: «хочется время выставлять
        // самому… сделать отбой до 10:00 возможности нет»)
        _pillsOwn(tr('Время в день'), const [0, 30, 60, 90, 120, 180],
            [tr('Без лимита'), _kidsDur(30), _kidsDur(60), _kidsDur(90), _kidsDur(120), _kidsDur(180)],
            look.kidsLimit, _kidsDur, 150, (m) => _setLook(look.copyWith(kidsLimit: m)), need: 239),
        _pillsOwn(tr('Отбой'), const [-1, 1140, 1200, 1260, 1320, 1380],
            [tr('Нет'), '19:00', '20:00', '21:00', '22:00', '23:00'],
            look.kidsBedFrom, _hhmm, 1290, (m) => _setLook(look.copyWith(kidsBedFrom: m)), need: 239),
        if (look.kidsBedFrom >= 0)
          _pillsOwn(tr('Отбой до'), const [360, 420, 480, 540], const ['06:00', '07:00', '08:00', '09:00'],
              look.kidsBedTo, _hhmm, 600, (m) => _setLook(look.copyWith(kidsBedTo: m)), need: 239),
        _pills(tr('Предупреждать'), [tr('Нет'), tr('за {0} мин', [5]), tr('за {0} мин', [10])],
            const [0, 5, 10].indexOf(look.kidsWarn).clamp(0, 2),
            (v) => _setLook(look.copyWith(kidsWarn: const [0, 5, 10][v])), need: 239),
        const Gap(4),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (final m in const [15, 30, 60])
            OutlinedButton(onPressed: () => _kidsExtend(m), child: Text('+${_kidsDur(m)}')),
          OutlinedButton(onPressed: () => _kidsExtend(-1), child: Text(tr('До конца дня'))),
        ]),
      ]),
      _part(tr('Дополнительно')),
      // 1.3.355 (launcher 3.19): only where the launcher offers it: a TV in Russian
      if (!_clean && _tb('horoAvail', false))
        _group('horo', Icons.nights_stay_rounded, 'Гороскоп', HoroscopeSettings.summary(_tv), [
          HoroscopeSettings(tv: _tv, send: (t, k, v) {
            // a new place starts with no small steps, as on the TV
            if (k == 'horoPlace') setState(() => _tv = {..._tv, 'horoDx': '0', 'horoDy': '0'});
            _tvOne(t, k, v);
          }),
        ], mark: 'horoscope'),
      if (!_clean) _prayerGroup(look),
      _group('system', Icons.memory_rounded, tr('Система'),
          '${tr('Язык')} · ${tr('Лёгкий режим')}: ${lightNow ? tr('Включён') : tr('Выключен')}', mark: 'updtell', [
        _link(Icons.translate_rounded, tr('Язык'), _langName(), _pickLang, need: 317),
        _block(tr('Скорость и память'), [
        // 1.3.286 «Лёгкий режим» for weak TVs (Андрей): the heavy things off at once, the choices kept
        _sw(tr('Лёгкий режим'),
            tr('Для слабых телевизоров: без анимаций, живых обоев, фоторамки, погоды на обоях, «Продолжить просмотр» и «Сейчас играет». Настройки сохраняются и вернутся, когда выключите.'),
            _tb('light', false), (v) => _tvOne('ez', 'light', v), need: 256),
        _sw(tr('Освобождать память по «Домой»'),
            _android14
                ? tr('На Android 14 и новее система не даёт лаунчеру выгружать чужие приложения. Это делает TVCleanzer на телефоне: «Очистка» → «Ускорить телевизор».')
                : tr('Закрывает фоновые приложения, когда вы выходите домой. Для телевизоров с малой памятью.'),
            _tb('freeOnHome', false), (v) => _tvOne('ez', 'freeOnHome', v), need: 253),
        ]),
        // launcher 3.33: the check itself is on the TV («Система» → «Проверить»); here it is the update button
        _block(tr('Обновление лаунчера'), [
          _sw(tr('Сообщать о новых версиях'),
              tr('Раз в сутки проверяет, не вышла ли новая версия лаунчера. Без вашего согласия ничего не ставится.'),
              _tb('updTell', false), (v) {
            _tvOne('ez', 'updTell', v);
          }, need: 333),
        ]),
      ]),
      Center(
        child: TextButton.icon(
          style: TextButton.styleFrom(foregroundColor: AppColors.fgMid),
          icon: const Icon(Icons.restart_alt_rounded, size: 18),
          label: Text(tr('Вернуть вид по умолчанию')),
          onPressed: () => _resetLook(look),
        ),
      ),
      const Gap(6),
    ];
  }

  /// Pro (v0.2b): apply the premium «Витрина» preset in one tap, keeping the owner's weather.
  Future<void> _applyProLook(LauncherLook look) async {
    if (!Pro.openFor(ref.read(currentTvProvider))) {
      await Navigator.push(context, MaterialPageRoute(builder: (_) => const ProUnlockScreen()));
      return;
    }
    // the clean mode and the copies are in launcher 3.36: an older one would keep the festive picture over the look
    if (_installed != true || (_version ?? 0) < AdbPackageManager.backupLauncher) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Сначала установите или обновите лаунчер на телевизоре.'))));
      return;
    }
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Применить премиум-вид?')),
        content: Text(tr('Домашний экран станет в стиле «Витрина»: большая картинка приложения, тёмное стекло, плитка с наклоном. Нынешние настройки сохранятся в «Копиях и сценах». Праздничные картинки, живые обои, гороскоп и религии скроются. Включится ряд «Продолжить просмотр»: для него лаунчер получит доступ к уведомлениям плееров. Любую настройку потом можно поменять, а «Вернуть вид по умолчанию» всё сбросит.')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Применить'))),
        ],
      ),
    );
    if (yes == true && mounted) {
      // what was there first, so that the owner's own setup is one tap away
      final tv = ref.read(currentTvProvider);
      if (tv == null) return;
      try {
        final data = await ref.read(adbServiceProvider).launcherBackup(tv);
        await ProCopies.add(tr('До премиум-вида'), tv.shortName, tv.id, data);
      } catch (e) {
        AppLog.error('pro copy', e);
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
        }
        return;
      }
      if (!mounted) return;
      await _tvOne('ez', 'clean', true);
      if (!mounted) return;
      await _tvOne('ez', 'cinema', true);
      if (!mounted) return;
      await _tvOne('ez', 'tilt', true);
      if (!mounted) return;
      _setLook(LauncherLook.proPremium
          .copyWith(weatherCity: look.weatherCity, lat: look.lat, lon: look.lon, wallDim: look.wallDim));
    }
  }

  Future<void> _resetLook(LauncherLook look) async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Вернуть вид по умолчанию?')),
        content: Text(tr('Все настройки в группах выше, кроме темы и погоды, станут как после установки лаунчера.')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr('Вернуть'))),
        ],
      ),
    );
    if (yes == true && mounted) {
      _setLook(const LauncherLook()
          .copyWith(weatherCity: look.weatherCity, lat: look.lat, lon: look.lon, wallDim: look.wallDim));
      // 1.3.327: the look's settings kept only on the TV go back too (FoxEye: «Вернуть вид по
      // умолчанию на ТВ ничего не меняет» — those were the ones he had changed)
      const defs = <String, Object>{
        'sectionTitles': true, 'gearTop': true, 'glassDigits': false, 'light': false, 'appsGlass': true,
        'bigFocus': false, 'gridTight': false, 'gridGap': 0, 'sortUse': false,
        'festSound': false, 'festOwn': false, 'festDecor': false, 'glassPct': -1, 'heroGlow': 1, 'gridFav': 0, 'festVol': 100,
        'iconStyle': 0, 'iconPlate': 0, 'iconPlateAlpha': 100,
      };
      for (final e in defs.entries) {
        if (!_tv.containsKey(e.key)) continue;
        final v = e.value;
        final now = v is bool ? _tb(e.key, v) : _ti(e.key, v as int);
        if (now == v) continue;
        await _tvOne(v is bool ? 'ez' : 'ei', e.key, v);
      }
      if (_tb('cinema', false)) await _tvOne('ez', 'cinema', false);
      if (_tb('tilt', false)) await _tvOne('ez', 'tilt', false);
      if (!kIsProBuild && _tb('clean', false)) await _tvOne('ez', 'clean', false);
      if (_tv.containsKey('fest') && (_tv['fest'] ?? 'auto') != 'auto') await _tvOne('es', 'fest', 'auto');
    }
  }

  /// Installed but another home screen is on. Not while an update is due: the update makes
  /// it Home again anyway, and two orange buttons with two warnings only confuse.
  bool get _notHome => _installed == true && !_outdated && _checked && _launcher != null &&
      _launcher != AdbPackageManager.launcherPkg;

  /// One card on top: is it there, is it the home screen, is it fresh — and the one button
  /// that matters right now. The rarely needed buttons live in «Лаунчер на телевизоре» below.
  Widget _statusCard() {
    final tv = ref.watch(currentTvProvider);
    final busy = _step != null;
    final installed = _installed == true;
    final v = _version ?? 0;
    final ours = _checked && _launcher == AdbPackageManager.launcherPkg;
    final (chipText, chipColor) = installed
        ? ('${tr('установлен')}${v > 0 ? ' · ${_lv(v)}' : ''}', _outdated ? AppColors.warn : AppColors.ok)
        : (tr('не установлен'), AppColors.fgMid);
    final String now;
    if (tv == null) {
      now = tr('Выберите телевизор на вкладке «Очистка».');
    } else if (_error != null) {
      now = _error!;
    } else if (!_checked) {
      now = tr('Узнаем, какой лаунчер сейчас главный на «{0}».', [tv.shortName.isEmpty ? tv.ipAddress : tv.shortName]);
    } else if (_launcher == null) {
      now = tr('Главный лаунчер не выбран: телевизор спрашивает при нажатии «Домой».');
    } else {
      now = _knownLaunchers[_launcher] ?? tr('Лаунчер производителя ({0})', [_launcher]);
    }
    const bigPad = EdgeInsets.symmetric(vertical: 14);
    Widget warnRow(IconData icon, String text) => Padding(
          padding: const EdgeInsets.only(top: 10),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Icon(icon, size: 18, color: AppColors.warn),
            const Gap(8),
            Expanded(child: Text(text, style: TextStyle(fontSize: 13, color: AppColors.warn, height: 1.4))),
          ]),
        );
    return _card(
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          // the name and the chip wrap rather than cut the name («TVCleanz…» on a phone)
          Expanded(
            child: Wrap(spacing: 8, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
              Text('TVCleanzer Launcher',
                  style: AppFonts.logo(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
              if (_installed != null)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                  decoration: BoxDecoration(
                    color: chipColor.withValues(alpha: .12),
                    borderRadius: BorderRadius.circular(50),
                  ),
                  child: Text(chipText, style: TextStyle(fontSize: 11, color: chipColor, fontWeight: FontWeight.w600)),
                ),
            ]),
          ),
          if (tv != null)
            _checking
                ? const Padding(
                    padding: EdgeInsets.all(12),
                    child: SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2)))
                : IconButton(
                    tooltip: _checked ? tr('Обновить') : tr('Проверить'),
                    visualDensity: VisualDensity.compact,
                    icon: Icon(Icons.refresh_rounded, color: AppColors.fgMuted),
                    onPressed: _check,
                  ),
        ]),
        const Gap(4),
        Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Icon(ours ? Icons.check_circle_rounded : Icons.home_rounded,
              size: 18, color: _error != null ? AppColors.danger : ours ? AppColors.ok : AppColors.fgMuted),
          const Gap(8),
          Expanded(
            child: Text.rich(
                TextSpan(children: [
                  if (tv != null && _error == null && _checked)
                    TextSpan(text: '${tr('Сейчас на телевизоре')}: ', style: TextStyle(color: AppColors.fgMuted)),
                  TextSpan(
                      text: now,
                      style: TextStyle(
                          color: _error != null ? AppColors.danger : AppColors.fg,
                          fontWeight: _checked ? FontWeight.w600 : FontWeight.w400)),
                ]),
                style: const TextStyle(fontSize: 13, height: 1.4),
              ),
          ),
        ]),
        if (!installed && _installed != null) ...[
          const Gap(8),
          Text(tr('Лёгкий красивый лаунчер: часы, избранное, все приложения, темы. Меньше 100 КБ, работает даже на слабых телевизорах (Android 7+; на Android 5–6 — пробная поддержка).'),
              style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.5)),
        ],
        if (_outdated)
          warnRow(Icons.new_releases_rounded,
              tr('Есть новая версия лаунчера: исправления и новые функции. Нажмите оранжевую кнопку ниже — настройки и избранное сохранятся.')),
        if (_installError != null)
          Padding(
            padding: const EdgeInsets.only(top: 10),
            child: Text(_installError!, style: TextStyle(fontSize: 13, color: AppColors.danger, height: 1.4)),
          ),
        if (_installError != null) const ReportButton(),
        if (_bindMsg != null)
          Padding(
            padding: const EdgeInsets.only(top: 10),
            child: Text(_bindMsg!,
                style: TextStyle(fontSize: 13, height: 1.4, color: _bindOk ? AppColors.ok : AppColors.warn)),
          )
        else if (_notHome)
          warnRow(Icons.warning_amber_rounded,
              tr('Лаунчер установлен, но главный экран сейчас другой — прошивка его вернула. Нажмите «Сделать главным ещё раз».')),
        const Gap(12),
        AnimatedSwitcher(
          duration: const Duration(milliseconds: 200),
          child: busy
              ? Row(key: const ValueKey('busy'), children: [
                  const SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2)),
                  const Gap(12),
                  Expanded(child: Text(_step!, style: TextStyle(color: AppColors.fg, fontSize: 14))),
                ])
              : SizedBox(
                  key: ValueKey('$installed$_outdated$_notHome'),
                  width: double.infinity,
                  child: !installed
                      ? FilledButton.icon(
                          style: FilledButton.styleFrom(padding: bigPad),
                          icon: const Icon(Icons.download_rounded),
                          label: Text(tr('Установить на телевизор')),
                          onPressed: tv == null ? null : _install,
                        )
                      : Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                          // #6: the update must be the first thing seen, in orange
                          if (_outdated) ...[
                            FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: AppColors.warn,
                                foregroundColor: Colors.black,
                                padding: bigPad,
                              ),
                              icon: const Icon(Icons.system_update_alt_rounded),
                              label: Text('${tr('Обновить лаунчер на ТВ')} · ${_lv(v)} → ${_lv(AdbPackageManager.bundledLauncherVersion)}'),
                              onPressed: tv == null ? null : _install,
                            ),
                            const Gap(10),
                          ],
                          if (_notHome) ...[
                            FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: AppColors.warn,
                                foregroundColor: Colors.black,
                                padding: bigPad,
                              ),
                              icon: const Icon(Icons.home_rounded),
                              label: Text(tr('Сделать главным ещё раз')),
                              onPressed: tv == null ? null : _rebind,
                            ),
                            const Gap(10),
                            OutlinedButton.icon(
                              icon: const Icon(Icons.open_in_new_rounded),
                              label: Text(tr('Открыть лаунчер на ТВ')),
                              onPressed: tv == null ? null : _openOnTv,
                            ),
                            const Gap(10),
                          ],
                          FilledButton.icon(
                            style: FilledButton.styleFrom(padding: bigPad),
                            icon: const Icon(Icons.tune_rounded),
                            label: Row(mainAxisSize: MainAxisSize.min, children: [
                              Flexible(child: Text(tr('Настроить: избранное, детям, обои'), textAlign: TextAlign.center)),
                              const NewDot(mark: 'hiddenapps', or: ['anyart', 'manylive', 'favinput', 'homealways'], size: 10),
                            ]),
                            onPressed: tv == null
                                ? null
                                : () => Navigator.push(
                                    context, MaterialPageRoute(builder: (_) => LauncherEditScreen(tv: tv))),
                          ),
                        ]),
                ),
        ),
      ]),
    );
  }

  /// Rare buttons, folded: make Home again, reinstall, give the TV its own launcher back.
  Widget _tvGroup() {
    final tv = ref.watch(currentTvProvider);
    final off = tv == null || _step != null;
    final v = _version ?? 0;
    if (_miHome) NewMarks.instance.offer('xiaomihard');
    Widget btn(IconData icon, String label, VoidCallback onPressed) => Padding(
          padding: const EdgeInsets.only(top: 10),
          child: OutlinedButton.icon(
            style: OutlinedButton.styleFrom(
              foregroundColor: AppColors.fg,
              side: BorderSide(color: AppColors.cardBd),
              padding: const EdgeInsets.symmetric(vertical: 12),
            ),
            icon: Icon(icon, size: 18),
            label: Text(label),
            onPressed: off ? null : onPressed,
          ),
        );
    return _group('tv', Icons.build_rounded, tr('Лаунчер на телевизоре'),
        '${tr('установлен')}${v > 0 ? ' · ${_lv(v)}' : ''}', [
      Text(tr('Тема меняется сразу: просто выберите другую выше. На телевизоре: долгое нажатие OK на приложении — добавить в избранное, переставить или скрыть; шестерёнка — настройки.'),
          style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.5)),
      const Gap(4),
      Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        btn(Icons.medical_services_rounded, tr('Диагностика'),
            () => Navigator.push(context, MaterialPageRoute(builder: (_) => const DiagnosticsScreen()))),
        btn(Icons.open_in_new_rounded, tr('Открыть лаунчер на ТВ'), _openOnTv),
        if (!_notHome) btn(Icons.home_rounded, tr('Сделать главным ещё раз'), _rebind),
        if (_miHome)
          Padding(
            padding: const EdgeInsets.only(top: 10),
            child: OutlinedButton.icon(
              style: OutlinedButton.styleFrom(
                foregroundColor: AppColors.fg,
                side: BorderSide(color: AppColors.cardBd),
                padding: const EdgeInsets.symmetric(vertical: 12),
              ),
              icon: const Icon(Icons.push_pin_rounded, size: 18),
              label: Row(mainAxisSize: MainAxisSize.min, children: [
                Flexible(child: Text(tr('Жёсткое закрепление (китайский Xiaomi)'), textAlign: TextAlign.center)),
                const Gap(6),
                const NewDot(mark: 'xiaomihard', size: 10),
              ]),
              onPressed: off ? null : () { NewMarks.instance.seen('xiaomihard'); _hardXiaomi(); },
            ),
          ),
        if (!_outdated) btn(Icons.refresh_rounded, tr('Переустановить лаунчер'), _install),
        btn(Icons.undo_rounded, tr('Вернуть стандартный лаунчер'), _uninstall),
      ]),
    ]);
  }
}

/// A folding settings group: icon, title, what is set now; tap to open.
class _Group extends StatelessWidget {
  final IconData icon;
  final String title;
  final String summary;
  final bool open;
  final VoidCallback onTap;
  final List<Widget> children;
  final String? mark;
  const _Group({
    this.mark,
    required this.icon,
    required this.title,
    required this.summary,
    required this.open,
    required this.onTap,
    required this.children,
  });

  @override
  Widget build(BuildContext context) => Material(
        color: AppColors.bgCard,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(16),
          side: BorderSide(color: AppColors.cardBd),
        ),
        clipBehavior: Clip.antiAlias,
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Semantics(
            button: true,
            expanded: open,
            child: InkWell(
              onTap: onTap,
              child: Padding(
                padding: const EdgeInsets.fromLTRB(14, 12, 10, 12),
                child: Row(children: [
                  Container(
                    width: 36,
                    height: 36,
                    decoration: BoxDecoration(
                      color: AppColors.accentDim,
                      borderRadius: BorderRadius.circular(10),
                    ),
                    child: Icon(icon, size: 20, color: AppColors.accent),
                  ),
                  const Gap(12),
                  Expanded(
                    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      Row(children: [
                        Flexible(
                          child: Text(title,
                              style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600, color: AppColors.fg)),
                        ),
                        if (mark != null) ...[const Gap(6), NewDot(mark: mark!)],
                      ]),
                      if (summary.isNotEmpty) ...[
                        const Gap(2),
                        Text(summary,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(fontSize: 12, height: 1.3, color: AppColors.fgMuted)),
                      ],
                    ]),
                  ),
                  const Gap(4),
                  AnimatedRotation(
                    turns: open ? .5 : 0,
                    duration: const Duration(milliseconds: 200),
                    child: Icon(Icons.expand_more_rounded, color: AppColors.fgMuted),
                  ),
                ]),
              ),
            ),
          ),
          AnimatedSize(
            duration: const Duration(milliseconds: 220),
            curve: Curves.easeOutCubic,
            alignment: Alignment.topCenter,
            child: open
                ? Padding(
                    padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      Divider(height: 1, color: AppColors.cardBd),
                      const Gap(6),
                      ...children,
                    ]),
                  )
                : const SizedBox(width: double.infinity),
          ),
        ]),
      );
}

/// One choice of a setting; wraps instead of cutting the word.
class _Pill extends StatelessWidget {
  final String label;
  final IconData? icon;
  final TextStyle? style;
  final bool selected;
  final VoidCallback onTap;
  const _Pill({required this.label, this.icon, this.style, required this.selected, required this.onTap});

  @override
  Widget build(BuildContext context) {
    // 1.3.365: filled, not only outlined: what is chosen is seen at a glance
    final fg = selected ? AppColors.onButton : AppColors.fg;
    return Semantics(
      button: true,
      selected: selected,
      child: Material(
        color: selected ? AppColors.button : Colors.transparent,
        shape: StadiumBorder(side: BorderSide(color: selected ? AppColors.button : AppColors.fg.withValues(alpha: .22))),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
            child: Row(mainAxisSize: MainAxisSize.min, children: [
              if (icon != null) ...[
                Icon(icon, size: 16, color: selected ? AppColors.onButton : AppColors.fgMid),
                const Gap(6),
              ],
              Flexible(
                child: Text(label,
                    style: TextStyle(fontSize: 13, fontWeight: selected ? FontWeight.w700 : FontWeight.w600, color: fg).merge(style)),
              ),
            ]),
          ),
        ),
      ),
    );
  }
}

/// Mock of the TV home screen in the selected skin. Colours animate on change.
class _SkinPreview extends StatelessWidget {
  final LauncherSkin skin;
  final LauncherLook look;
  const _SkinPreview({required this.skin, required this.look});

  static const _d = Duration(milliseconds: 450);

  @override
  Widget build(BuildContext context) {
    final ring = look.ringOff || look.ringGlow || look.ringDot ? Colors.transparent : (look.ringAccent ? skin.accent : Colors.white);
    final focusScale = switch (look.anim) { 2 => 1.0, 1 => 1.03, _ => 1.06 };
    final cols = const [7, 6, 5][look.tiles];
    final favs = const [5, 4, 3][look.tiles];
    final live = look.ambient && look.anim != 2;
    Widget tile({bool focused = false, double radius = 8}) {
      final box = AnimatedContainer(
        duration: _d,
        curve: Curves.easeOut,
        decoration: BoxDecoration(
          color: focused ? skin.accent.withValues(alpha: .25) : skin.tile,
          borderRadius: BorderRadius.circular(radius),
          border: Border.all(color: focused ? ring : Colors.transparent, width: 2),
        ),
      );
      if (!focused || !look.ringDot) return box;
      // «Точка»: the blue dot down and to the right of the selected tile
      return Stack(clipBehavior: Clip.none, fit: StackFit.passthrough, children: [
        box,
        Positioned(
          right: -3,
          bottom: -3,
          child: Container(
            width: 7,
            height: 7,
            decoration: const BoxDecoration(
              color: Color(0xFF0A78FF),
              shape: BoxShape.circle,
            ),
          ),
        ),
      ]);
    }

    return AspectRatio(
      aspectRatio: 16 / 9,
      child: AnimatedContainer(
        duration: _d,
        curve: Curves.easeOut,
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(18),
          border: Border.all(color: AppColors.cardBd),
          gradient: LinearGradient(
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
            colors: [skin.bgTop, skin.bgBottom],
          ),
        ),
        child: Stack(clipBehavior: Clip.none, children: [
          // accent glow; drifts when "live background" is on
          Positioned(
            right: -40,
            top: -60,
            child: _Glow(color: skin.accent, size: 170, live: live),
          ),
          Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Row(children: [
            AnimatedContainer(
              duration: _d,
              width: 8,
              height: 8,
              decoration: BoxDecoration(color: skin.accent, shape: BoxShape.circle),
            ),
            const Gap(6),
            Text(skin.name,
                style: const TextStyle(fontSize: 11, color: Colors.white70)),
            const Spacer(),
            const Text('20:45',
                style: TextStyle(fontSize: 13, color: Colors.white, fontWeight: FontWeight.w600)),
          ]),
          const Spacer(),
          Text(tr('Избранное'), style: const TextStyle(fontSize: 10, color: Colors.white60)),
          const Gap(6),
          SizedBox(
            height: 40,
            child: Row(children: [
              Expanded(child: AnimatedScale(
                  scale: focusScale, duration: _d, child: tile(focused: true))),
              for (var i = 1; i < favs; i++) ...[
                const Gap(8),
                Expanded(child: tile()),
              ],
            ]),
          ),
          const Gap(10),
          Text(tr('Приложения'), style: const TextStyle(fontSize: 10, color: Colors.white60)),
          const Gap(6),
          SizedBox(
            height: 26,
            child: Row(children: [
              for (var i = 0; i < cols; i++) ...[
                if (i > 0) const Gap(6),
                Expanded(child: tile(radius: 6)),
              ],
            ]),
          ),
        ]),
        ]),
      ),
    );
  }
}

/// Soft accent glow of the preview; slowly moves like the TV's live background.
class _Glow extends StatelessWidget {
  final Color color;
  final double size;
  final bool live;
  const _Glow({required this.color, required this.size, required this.live});

  @override
  Widget build(BuildContext context) {
    final glow = Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        gradient: RadialGradient(colors: [color.withValues(alpha: .22), color.withValues(alpha: 0)]),
      ),
    );
    if (!live) return glow;
    return glow
        .animate(key: ValueKey(color), onPlay: (c) => c.repeat(reverse: true))
        .move(begin: Offset.zero, end: const Offset(-26, 14), duration: 5.seconds, curve: Curves.easeInOut);
  }
}

class _SkinChip extends StatelessWidget {
  final LauncherSkin skin;
  final bool selected;
  final VoidCallback onTap;
  final bool locked;
  const _SkinChip({required this.skin, required this.selected, required this.onTap, this.locked = false});

  @override
  Widget build(BuildContext context) {
    return GestureDetector(
      onTap: onTap,
      child: Column(children: [
        AnimatedContainer(
          duration: const Duration(milliseconds: 250),
          width: 112,
          height: 72,
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(14),
            gradient: LinearGradient(
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
              colors: [skin.bgTop, skin.bgBottom],
            ),
            border: Border.all(
              color: selected ? skin.accent : AppColors.cardBd,
              width: selected ? 2.5 : 1,
            ),
            boxShadow: selected
                ? [BoxShadow(color: skin.accent.withValues(alpha: .35), blurRadius: 14)]
                : const [],
          ),
          child: Align(
            alignment: Alignment.bottomRight,
            child: Padding(
              padding: const EdgeInsets.all(8),
              child: locked
                  ? Icon(Icons.favorite_rounded, color: skin.accent, size: 18)
                  : AnimatedScale(
                      scale: selected ? 1 : 0,
                      duration: const Duration(milliseconds: 250),
                      curve: Curves.easeOutBack,
                      child: Icon(Icons.check_circle_rounded, color: skin.accent, size: 20),
                    ),
            ),
          ),
        ),
        const Gap(6),
        Text(skin.name,
            style: TextStyle(
                fontSize: 12,
                color: selected ? AppColors.fg : AppColors.fgMid,
                fontWeight: selected ? FontWeight.w700 : FontWeight.w500)),
      ]),
    );
  }
}


/// City search for the weather (Open-Meteo geocoding). Returns a place, an empty
/// place for «switch off», or null when closed.
/// 1.3.312: a look's small picture; «Авто», «Выключено» and a pack the app has no picture of get a sign.
class _FestThumb extends StatelessWidget {
  final String id;
  final double radius;
  const _FestThumb({required this.id, this.radius = 12});

  @override
  Widget build(BuildContext context) {
    Widget sign(IconData icon) => DecoratedBox(
          decoration: BoxDecoration(
            gradient: LinearGradient(
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
              colors: [AppColors.accent.withValues(alpha: .28), AppColors.bg],
            ),
          ),
          child: Center(child: Icon(icon, color: AppColors.fgMid, size: radius * 2.2)),
        );
    return ClipRRect(
      borderRadius: BorderRadius.circular(radius),
      child: id == 'auto'
          ? sign(Icons.auto_awesome_rounded)
          : id == 'off'
              ? sign(Icons.block_rounded)
              : Image.asset('assets/fests/$id.webp',
                  fit: BoxFit.cover, errorBuilder: (_, __, ___) => sign(Icons.celebration_rounded)),
    );
  }
}

class _FestSheet extends StatelessWidget {
  final List<String> ids, names;
  final String current;
  const _FestSheet({required this.ids, required this.names, required this.current});

  @override
  Widget build(BuildContext context) {
    final size = MediaQuery.sizeOf(context);
    final cols = size.width >= 600 ? 3 : 2;
    return SafeArea(
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: size.height * .86),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 14, 16, 8),
          child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
            Center(
              child: Container(
                width: 36,
                height: 4,
                decoration: BoxDecoration(color: AppColors.fgMuted.withValues(alpha: .4), borderRadius: BorderRadius.circular(2)),
              ),
            ),
            const Gap(12),
            Text(tr('Оформление'), style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600, color: AppColors.fg)),
            const Gap(4),
            Text('${tr('Праздничный вид главного экрана: свои цвета и живые украшения. «Авто» включает его по праздникам.')} ${tr('Если стоят свои обои, видео или фото, «Авто» их не закрывает.')}',
                style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
            const Gap(12),
            Flexible(
              child: GridView.builder(
                shrinkWrap: true,
                padding: const EdgeInsets.only(bottom: 12),
                gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                    crossAxisCount: cols, mainAxisSpacing: 10, crossAxisSpacing: 10, childAspectRatio: 16 / 11.6),
                itemCount: ids.length,
                itemBuilder: (_, i) {
                  final on = ids[i] == current;
                  return Semantics(
                    button: true,
                    selected: on,
                    label: names[i],
                    child: InkWell(
                      borderRadius: BorderRadius.circular(14),
                      onTap: () => Navigator.pop(context, ids[i]),
                      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                        Expanded(
                          child: Stack(fit: StackFit.expand, children: [
                            DecoratedBox(
                              position: DecorationPosition.foreground,
                              decoration: BoxDecoration(
                                borderRadius: BorderRadius.circular(12),
                                border: Border.all(
                                    color: on ? AppColors.accent : AppColors.fgMuted.withValues(alpha: .18), width: on ? 2.5 : 1),
                              ),
                              child: _FestThumb(id: ids[i]),
                            ),
                            if (on)
                              Positioned(
                                right: 6,
                                top: 6,
                                child: CircleAvatar(
                                  radius: 11,
                                  backgroundColor: AppColors.accent,
                                  child: Icon(Icons.check_rounded, size: 15, color: AppColors.bg),
                                ),
                              ),
                          ]),
                        ),
                        const Gap(5),
                        ExcludeSemantics(
                          child: Text(names[i],
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                  fontSize: 13,
                                  fontWeight: on ? FontWeight.w600 : FontWeight.w400,
                                  color: on ? AppColors.fg : AppColors.fgMid)),
                        ),
                      ]),
                    ),
                  );
                },
              ),
            ),
          ]),
        ),
      ),
    );
  }
}

class _CitySheet extends StatefulWidget {
  const _CitySheet();
  @override
  State<_CitySheet> createState() => _CitySheetState();
}

class _CitySheetState extends State<_CitySheet> {
  final _q = TextEditingController();
  List<GeoPlace> _found = const [];
  bool _busy = false;
  String? _msg;
  Timer? _debounce;

  @override
  void dispose() {
    _debounce?.cancel();
    _q.dispose();
    super.dispose();
  }

  void _changed(String v) {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 450), () => _search(v));
  }

  Future<void> _search(String v) async {
    if (v.trim().length < 2) {
      setState(() { _found = const []; _msg = null; });
      return;
    }
    setState(() => _busy = true);
    try {
      final r = await Geo.search(v, lang: Localizations.localeOf(context).languageCode);
      if (!mounted) return;
      setState(() { _found = r; _msg = r.isEmpty ? tr('Ничего не нашлось') : null; });
    } catch (_) {
      if (mounted) setState(() => _msg = tr('Нет интернета на телефоне'));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Padding(
        padding: EdgeInsets.only(bottom: MediaQuery.of(context).viewInsets.bottom),
        child: SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 8),
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(tr('Город для погоды'),
                  style: AppFonts.syne(fontSize: 17, fontWeight: FontWeight.w700, color: AppColors.fg)),
              const Gap(12),
              TextField(
                controller: _q,
                autofocus: true,
                onChanged: _changed,
                decoration: InputDecoration(
                  hintText: tr('Например, Оренбург'),
                  suffixIcon: _busy
                      ? const Padding(padding: EdgeInsets.all(12), child: SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)))
                      : null,
                ),
              ),
              if (_msg != null) ...[
                const Gap(8),
                Text(_msg!, style: TextStyle(color: AppColors.fgMuted, fontSize: 13)),
              ],
              ConstrainedBox(
                constraints: const BoxConstraints(maxHeight: 280),
                child: ListView(shrinkWrap: true, children: [
                  for (final p in _found)
                    ListTile(
                      contentPadding: EdgeInsets.zero,
                      title: Text(p.name, style: TextStyle(color: AppColors.fg)),
                      subtitle: Text(p.region, style: TextStyle(color: AppColors.fgMuted, fontSize: 12)),
                      onTap: () => Navigator.pop(context, p),
                    ),
                ]),
              ),
              TextButton.icon(
                icon: const Icon(Icons.cloud_off_rounded),
                label: Text(tr('Не показывать погоду')),
                onPressed: () => Navigator.pop(context, const GeoPlace('', '', 0, 0)),
              ),
              Text(tr('Погоду телевизор берёт с Open-Meteo или met.no раз в полчаса; о вас туда ничего не отправляется.'),
                  style: TextStyle(color: AppColors.fgMuted, fontSize: 11, height: 1.4)),
            ]),
          ),
        ),
      );
}
