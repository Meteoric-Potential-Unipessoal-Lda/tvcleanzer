// 1.3.248: «Голос» — voice commands for the TV, phase 1. The phone listens (its own speech
// recognizer), VoiceCommands decides offline what was meant, the TV does it over ADB.
// With our launcher on the TV, a «Слушаю…» plate shows there too.

import 'dart:async';
import 'dart:io' show Platform;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';
import 'package:speech_to_text/speech_to_text.dart';
import 'package:url_launcher/url_launcher.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../services/voice_commands.dart';
import '../state/current_tv.dart';
import '../state/remote.dart';
import '../theme/app_theme.dart';

enum _St { idle, listen, busy, done, miss, fail }

class VoiceScreen extends ConsumerStatefulWidget {
  /// 1.3.351: a command written to the helper, done at once.
  final String? run;
  const VoiceScreen({super.key, this.run});
  @override
  ConsumerState<VoiceScreen> createState() => _VoiceScreenState();
}

class _VoiceScreenState extends ConsumerState<VoiceScreen> {
  static Color get _violet => AppColors.feature;
  final _speech = SpeechToText();
  bool? _ready;
  String? _locale;
  _St _st = _St.idle;
  String _heard = '';
  String _title = '';
  String _text = '';
  IconData _icon = Icons.check_rounded;
  List<TvApp> _apps = const [];
  bool _appsLoaded = false;
  DateTime _lastPlate = DateTime(2000);
  Timer? _plateTimer;
  bool _handled = false; // the final words of this listen went to _do
  final _typed = TextEditingController();
  final _typedFocus = FocusNode();
  late final RemoteController _remote;
  TvDevice? _tv;

  /// Spoken commands are Russian for now (VoiceCommands), so the examples are too.
  static const _examples = [
    'Открой YouTube',
    'Громче на пять',
    'Включи HDMI 2',
    'Без звука',
    'Выключи телевизор через час',
    'Найди мультики про динозавров',
    'Пауза',
    'Домой',
  ];

  @override
  void initState() {
    super.initState();
    _remote = ref.read(remoteProvider.notifier);
    _tv = ref.read(currentTvProvider);
    _loadApps();
    final run = widget.run, tv = _tv;
    if (run != null && tv != null) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) _do(tv, run);
      });
    }
  }

  @override
  void dispose() {
    _plateTimer?.cancel();
    _speech.cancel();
    _typed.dispose();
    _typedFocus.dispose();
    final tv = _tv;
    if (tv != null && _st == _St.listen) _plate(tv, 'hide');
    super.dispose();
  }

  /// 1.3.250: the TV's apps for «открой …». First a quick list over the remote's own ADB link
  /// (apps with a TV / phone icon, names from our launcher), then the full one if it comes.
  /// A Xiaomi MiTV-AFKR0 (Android 14) never got the full list: every «Открой YouTube» → unknown
  /// while volume, search and the timer worked.
  Future<void> _loadApps() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    try {
      final quick = await _quickApps(tv).timeout(const Duration(seconds: 12));
      if (mounted && quick.isNotEmpty && _apps.isEmpty) setState(() => _apps = quick);
      AppLog.error('voice', 'apps (quick): ${quick.length}');
    } catch (e) {
      AppLog.error('voice: quick apps', e);
    } finally {
      _appsLoaded = true;
    }
    try {
      final apps = await ref.read(adbServiceProvider).listApps(tv).timeout(const Duration(seconds: 30));
      if (mounted && apps.where((a) => a.launchable).length >= _apps.length) setState(() => _apps = apps);
      AppLog.error('voice', 'apps (full): ${apps.length}');
    } catch (e) {
      AppLog.error('voice: apps', e);
    }
  }

  Future<List<TvApp>> _quickApps(TvDevice tv) async {
    final labels = <String, String>{};
    final lo = await _remote.shell(tv.id, 'content query --uri content://com.tvcleanzer.launcher.state/apps 2>/dev/null');
    for (final m in RegExp(r'pkg=([^,]+),.*label=(.*)$', multiLine: true).allMatches(lo)) {
      labels[m.group(1)!.trim()] = m.group(2)!.trim();
    }
    final out = await _remote.shell(tv.id,
        'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null; '
        'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER 2>/dev/null');
    final pkgs = <String>{
      ...labels.keys,
      for (final m in RegExp(r'^\s*([A-Za-z][\w.]*)/', multiLine: true).allMatches(out)) m.group(1)!,
    }..remove('com.tvcleanzer.launcher');
    return [
      for (final p in pkgs)
        TvApp(pkg: p, label: labels[p] ?? _nameOf(p), user: false, launchable: true),
    ];
  }

  /// «com.google.android.youtube.tv» → «youtube»: enough for VoiceCommands' aliases.
  static String _nameOf(String pkg) {
    final parts = pkg.split('.').where((s) => !const {'com', 'ru', 'tv', 'android', 'app', 'apps', 'google', 'atv', 'googletv', 'mobile', 'org', 'net'}.contains(s)).toList();
    return parts.isEmpty ? pkg : parts.first;
  }

  // ── the TV's plate (our launcher; silently nothing without it) ──
  static String _sq(String s) => "'${s.replaceAll("'", "'\\''")}'";

  void _plate(TvDevice tv, String state, [String text = '']) {
    final cmd = 'am broadcast -n com.tvcleanzer.launcher/.ConfigReceiver -a com.tvcleanzer.launcher.VOICE '
        '--es state $state${text.isEmpty ? '' : ' --es text ${_sq(text)}'} >/dev/null 2>&1';
    _remote.shell(tv.id, cmd).catchError((_) => '');
  }

  /// Words as they come: to the TV at most twice a second.
  void _platePartial(TvDevice tv, String text) {
    _plateTimer?.cancel();
    final wait = 500 - DateTime.now().difference(_lastPlate).inMilliseconds;
    void send() {
      _lastPlate = DateTime.now();
      if (_st == _St.listen) _plate(tv, 'text', text);
    }
    if (wait <= 0) {
      send();
    } else {
      _plateTimer = Timer(Duration(milliseconds: wait), send);
    }
  }

  // ── listening ──
  Future<void> _mic(TvDevice tv) async {
    if (_st == _St.listen) {
      // 1.3.258: the recognizer may have ended without telling this screen (SpeechToText is one
      // instance; the remote screen's initialize kept its own onStatus) — the mic then only ever
      // «stopped» and never listened again until the screen was left (Damir). Not listening any
      // more: start over instead.
      if (_speech.isListening) {
        await _speech.stop();
        return;
      }
      setState(() => _st = _St.idle);
    }
    try {
      if (_ready == null) {
        // 1.3.252: the phone's default recognizer first; where it isn't found (a Huawei HBN-L29:
        // dictation in Telegram works, our microphone did nothing) look the service up by intent
        Future<bool> init(bool lookup) => _speech.initialize(
          onError: (e) {
            AppLog.error('voice: speech', '${e.errorMsg}${e.permanent ? ' (permanent)' : ''}');
            if (!mounted || _st != _St.listen) return;
            _plate(tv, 'hide');
            // 1.3.288: «Не расслышал» told nothing about a refused microphone — Max (Samsung S21)
            // pressed again and again: error_permission every time after the first command worked
            if (e.errorMsg == 'error_permission') {
              _fail(tr('Телефон не даёт доступ к микрофону для распознавания речи. В настройках телефона разрешите «Микрофон» для TVCleanzer и для приложения Google (оно распознаёт речь), потом попробуйте снова.'));
              return;
            }
            _noSpeech();
          },
          onStatus: (s) {
            if (s != 'done' && s != 'notListening') return;
            // some phones end without a «final» result: take what was heard
            Future.delayed(const Duration(milliseconds: 400), () {
              if (!mounted || _st != _St.listen || _handled) return;
              if (_heard.isEmpty) {
                AppLog.error('voice: speech', 'ended without words ($s)');
                _plate(tv, 'hide');
                _noSpeech();
              } else {
                _handled = true;
                _do(tv, _heard);
              }
            });
          },
          options: [if (lookup) SpeechToText.androidIntentLookup],
        );
        _ready = await init(false);
        if (_ready != true) _ready = await init(true);
        AppLog.error('voice: speech', 'init ${_ready == true ? 'ok' : 'failed'}');
      }
      if (_ready == true && _locale == null) {
        // 1.3.260: on a OnePlus 10 Pro (Android 15) the list of languages never came back — the
        // button looked dead after «init ok». Not waiting more than 3 s: the phone's default then.
        final all = await _speech.locales().timeout(const Duration(seconds: 3), onTimeout: () {
          AppLog.error('voice: speech', 'languages: no answer in 3 s, using default');
          return <LocaleName>[];
        });
        final ru = all.where((l) => l.localeId.toLowerCase().startsWith('ru')).toList();
        _locale = ru.isNotEmpty ? ru.first.localeId : '';
        AppLog.error('voice: speech', 'ready, ${all.length} languages, using ${_locale!.isEmpty ? 'default' : _locale}');
      }
    } catch (e) {
      AppLog.error('voice init', e);
      _ready = false;
    }
    if (_ready != true) {
      _ready = null;
      // no recognizer for apps on this phone: the keyboard's own microphone usually still works
      if (Platform.isIOS) {
        // 1.3.259: on an iPhone it is a permission said «no» once (testers: «speech: init failed»)
        _fail(speechIosHint());
        if (mounted) showSpeechSettings(context);
      } else {
        _fail(tr('Телефон не даёт приложениям распознавать речь. Нажмите на поле ниже и скажите команду через микрофон клавиатуры — или напишите её.'));
      }
      _typedFocus.requestFocus();
      return;
    }
    HapticFeedback.selectionClick();
    setState(() {
      _st = _St.listen;
      _heard = '';
      _handled = false;
    });
    _plate(tv, 'listen');
    try {
      await _speech.listen(
        localeId: (_locale ?? '').isEmpty ? null : _locale,
        listenOptions: SpeechListenOptions(
          partialResults: true,
          cancelOnError: true,
          listenMode: ListenMode.confirmation,
          // 1.3.258: 2 s of silence ended it mid-phrase («найди…» heard as «на», SU N, Xiaomi MOOQ0)
          pauseFor: const Duration(seconds: 4),
          listenFor: const Duration(seconds: 20),
        ),
        onResult: (r) {
          if (!mounted) return;
          final words = r.recognizedWords.trim();
          setState(() => _heard = words);
          if (r.finalResult) {
            if (_handled) return;
            _handled = true;
            _plateTimer?.cancel();
            if (words.isEmpty) {
              setState(() => _st = _St.idle);
              _plate(tv, 'hide');
            } else {
              _do(tv, words);
            }
          } else if (words.isNotEmpty) {
            _platePartial(tv, words);
          }
        },
      );
    } catch (e) {
      AppLog.error('voice listen', e);
      if (mounted) setState(() => _st = _St.idle);
      _plate(tv, 'hide');
    }
  }

  /// 1.3.251: the phone heard nothing. A Huawei without Google (HBN-L29): the plate came up on
  /// the TV, no words ever came back. The keyboard's own microphone or typing works there.
  void _noSpeech() {
    if (!mounted) return;
    setState(() {
      _st = _St.fail;
      _title = tr('Не расслышал');
      _text = tr('Скажите ещё раз, ближе к телефону. Если так каждый раз — у телефона нет службы распознавания речи (бывает на Huawei без Google): напишите команду в поле ниже или скажите её через микрофон клавиатуры.');
      _typedFocus.requestFocus();
      _icon = Icons.mic_off_rounded;
    });
  }

  void _fail(String m) {
    if (!mounted) return;
    setState(() {
      _st = _St.fail;
      _title = tr('Не получилось');
      _text = m;
      _icon = Icons.error_outline_rounded;
    });
  }

  // ── doing it ──
  Future<void> _do(TvDevice tv, String heard) async {
    if (!_appsLoaded && _apps.isEmpty) {
      // the list is still coming (first command right after opening): wait a little
      for (var i = 0; i < 20 && !_appsLoaded; i++) {
        await Future.delayed(const Duration(milliseconds: 200));
      }
    }
    final c = VoiceCommands.parse(heard, _apps);
    AppLog.error('voice', '«$heard» → ${c.kind.name}${c.n > 0 ? ' ${c.n}' : ''}${c.app != null ? ' ${c.app!.pkg}' : ''}'
        '${c.kind == VoiceKind.unknown ? ' (apps ${_apps.length})' : ''}');
    if (!mounted) return;
    if (c.kind == VoiceKind.unknown) {
      setState(() {
        _heard = heard;
        _st = _St.miss;
        _title = tr('Такой команды пока нет');
        _text = tr('Я понимаю: открыть приложение, громкость, HDMI, пауза, домой, таймер сна, «найди …».');
        _icon = Icons.help_outline_rounded;
      });
      _plate(tv, 'miss', heard);
      return;
    }
    setState(() {
      _heard = heard;
      _st = _St.busy;
    });
    final remote = ref.read(remoteProvider.notifier);
    final api = ref.read(adbServiceProvider);
    void key(int code, [int times = 1]) {
      for (var i = 0; i < times; i++) {
        remote.key(tv.id, code);
      }
    }
    String done;
    var icon = Icons.check_rounded;
    try {
      switch (c.kind) {
        case VoiceKind.openApp:
          final ok = await api.openApp(tv, c.app!.pkg);
          if (!ok) throw tr('«{0}» не открывается: у него нет экрана запуска.', [c.app!.label]);
          done = tr('Открываю «{0}»', [c.app!.label]);
          icon = Icons.play_arrow_rounded;
        case VoiceKind.volUp:
          key(Keys.volUp, c.n);
          done = tr('Громче на {0}', ['${c.n}']);
          icon = Icons.volume_up_rounded;
        case VoiceKind.volDown:
          key(Keys.volDown, c.n);
          done = tr('Тише на {0}', ['${c.n}']);
          icon = Icons.volume_down_rounded;
        case VoiceKind.volSet:
          await remote.shell(tv.id, 'cmd media_session volume --show --stream 3 --set ${c.n} 2>/dev/null '
              '|| media volume --show --stream 3 --set ${c.n}');
          done = tr('Громкость {0}', ['${c.n}']);
          icon = Icons.volume_up_rounded;
        case VoiceKind.mute:
          key(Keys.mute);
          done = tr('Звук: вкл/выкл');
          icon = Icons.volume_off_rounded;
        case VoiceKind.power:
          await remote.power(tv.id);
          done = tr('Выключаю телевизор');
          icon = Icons.power_settings_new_rounded;
        case VoiceKind.sleep:
          await api.sleepTimer(tv, c.n);
          done = tr('Телевизор выключится через {0} мин.', ['${c.n}']);
          icon = Icons.bedtime_rounded;
        case VoiceKind.sleepCancel:
          await api.sleepTimer(tv, 0);
          done = tr('Таймер сна отменён.');
          icon = Icons.bedtime_off_rounded;
        case VoiceKind.hdmi:
          final out = await remote.shell(tv.id, 'am broadcast -n com.tvcleanzer.launcher/.ConfigReceiver '
              '-a com.tvcleanzer.launcher.VOICE --ei hdmi ${c.n} 2>&1');
          if (out.contains('result=1')) {
            done = tr('Переключаю на HDMI {0}', ['${c.n}']);
          } else {
            key(Keys.input);
            done = tr('Открыл выбор источника');
          }
          icon = Icons.input_rounded;
        case VoiceKind.source:
          key(Keys.input);
          done = tr('Открыл выбор источника');
          icon = Icons.input_rounded;
        case VoiceKind.home:
          key(Keys.home);
          done = tr('Домой');
          icon = Icons.home_rounded;
        case VoiceKind.back:
          key(Keys.back);
          done = tr('Назад');
          icon = Icons.arrow_back_rounded;
        case VoiceKind.playPause:
          key(Keys.playPause);
          done = tr('Пауза / продолжить');
          icon = Icons.play_arrow_rounded;
        case VoiceKind.next:
          key(Keys.next);
          done = tr('Следующее');
          icon = Icons.skip_next_rounded;
        case VoiceKind.prev:
          key(Keys.prev);
          done = tr('Предыдущее');
          icon = Icons.skip_previous_rounded;
        case VoiceKind.forward:
          key(Keys.forward);
          done = tr('Перемотка вперёд');
          icon = Icons.fast_forward_rounded;
        case VoiceKind.rewind:
          key(Keys.rewind);
          done = tr('Перемотка назад');
          icon = Icons.fast_rewind_rounded;
        case VoiceKind.chUp:
          key(Keys.chUp);
          done = tr('Следующий канал');
          icon = Icons.keyboard_arrow_up_rounded;
        case VoiceKind.chDown:
          key(Keys.chDown);
          done = tr('Предыдущий канал');
          icon = Icons.keyboard_arrow_down_rounded;
        case VoiceKind.settings:
          key(Keys.settings);
          done = tr('Настройки');
          icon = Icons.settings_rounded;
        case VoiceKind.search:
          if (c.app != null) {
            final inside = await _searchIn(tv, c.app!.pkg, c.query);
            done = inside
                ? tr('Ищу «{0}» в «{1}»', [c.query, c.app!.label])
                : tr('Открыл «{0}»: поиск внутри него с телефона не запускается', [c.app!.label]);
          } else {
            // tvSearch: inside the app in front; from a home screen in YouTube (1.3.254)
            final where = await api.tvSearch(tv, c.query);
            done = where.contains('youtube')
                ? tr('Ищу «{0}» в «{1}»', [c.query, 'YouTube'])
                : tr('Ищу «{0}»', [c.query]);
          }
          icon = Icons.search_rounded;
        case VoiceKind.ask:
          // the TV's own assistant takes the words; a TV without one searches as before
          if (await api.tvAsk(tv, c.query)) {
            done = tr('Спрашиваю у ассистента: «{0}»', [c.query]);
            icon = Icons.assistant_rounded;
          } else {
            await api.tvSearch(tv, c.query);
            done = tr('Ищу «{0}»', [c.query]);
            icon = Icons.search_rounded;
          }
        case VoiceKind.ok:
          key(Keys.ok);
          done = tr('OK');
          icon = Icons.radio_button_checked_rounded;
        case VoiceKind.up:
          key(Keys.up, c.n);
          done = tr('Вверх');
          icon = Icons.keyboard_arrow_up_rounded;
        case VoiceKind.down:
          key(Keys.down, c.n);
          done = tr('Вниз');
          icon = Icons.keyboard_arrow_down_rounded;
        case VoiceKind.left:
          key(Keys.left, c.n);
          done = tr('Влево');
          icon = Icons.keyboard_arrow_left_rounded;
        case VoiceKind.right:
          key(Keys.right, c.n);
          done = tr('Вправо');
          icon = Icons.keyboard_arrow_right_rounded;
        case VoiceKind.tv:
          // the launcher's own «ТВ» (the tuner, not the TV app's last input); without it the TV key
          final out = await remote.shell(tv.id, 'am broadcast -n com.tvcleanzer.launcher/.ConfigReceiver '
              '-a com.tvcleanzer.launcher.VOICE --ez tv true 2>&1');
          if (!out.contains('result=1')) key(170);
          done = tr('Переключаю на ТВ');
          icon = Icons.live_tv_rounded;
        case VoiceKind.unknown:
          return;
      }
    } catch (e) {
      AppLog.error('voice: ${c.kind.name}', e);
      _plate(tv, 'hide');
      final noAdb = remote.altLink(tv.id) != null;
      _fail(e is String
          ? e
          : noAdb
              ? tr('Эта команда работает, когда телефон подключён к телевизору по ADB (отладка).')
              : tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.'));
      return;
    }
    AppLog.error('voice', 'done: $done');
    if (c.kind != VoiceKind.power) _plate(tv, 'done', done);
    if (!mounted) return;
    HapticFeedback.lightImpact();
    setState(() {
      _st = _St.done;
      _title = done;
      _text = '';
      _icon = icon;
    });
  }

  /// 1.3.252: «найди … в кинопоиске»: the search inside that app (YouTube by its own screen,
  /// others by Android's SEARCH request); an app that takes none is just opened.
  Future<bool> _searchIn(TvDevice tv, String pkg, String query) async {
    bool ok(String out) => !RegExp(r'Error|Exception|unable to resolve|No Activity found', caseSensitive: false).hasMatch(out);
    final q = _sq(query);
    if (pkg.contains('youtube')) {
      // 1.3.255: the results page by link first (SEARCH only opened YouTube's home on a Xiaomi)
      var out = await _remote.shell(tv.id,
          'am start -a android.intent.action.VIEW -d ${_sq(AdbPackageManager.youtubeResultsUrl(query))} $pkg 2>&1');
      if (ok(out)) return true;
      out = await _remote.shell(tv.id, 'am start -a android.intent.action.SEARCH '
          '-n $pkg/com.google.android.apps.youtube.tv.activity.ShellActivity --es query $q 2>&1');
      if (ok(out)) return true;
    } else {
      // 1.3.281: its search page by the app's own web address first, where one is known
      final url = AdbPackageManager.appSearchUrl(pkg, query);
      if (url != null) {
        final o = await _remote.shell(tv.id, 'am start -a android.intent.action.VIEW -d ${_sq(url)} $pkg 2>&1');
        AppLog.error('voice', 'search link for $pkg: ${ok(o) ? 'taken' : 'not taken'}');
        if (ok(o)) return true;
      }
      final out = await _remote.shell(tv.id, 'am start -a android.intent.action.SEARCH -p $pkg --es query $q 2>&1');
      if (ok(out)) return true;
    }
    await ref.read(adbServiceProvider).openApp(tv, pkg);
    return false;
  }

  Future<void> _searchInstead(TvDevice tv) async {
    final q = _heard;
    if (q.isEmpty) return;
    setState(() => _st = _St.busy);
    try {
      await ref.read(adbServiceProvider).tvSearch(tv, q);
      _plate(tv, 'done', tr('Ищу «{0}»', [q]));
      if (mounted) {
        setState(() {
          _st = _St.done;
          _title = tr('Ищу «{0}»', [q]);
          _text = '';
          _icon = Icons.search_rounded;
        });
      }
    } catch (e) {
      _fail(tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.'));
    }
  }

  // ── the screen ──
  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    final (status, statusColor) = switch (_st) {
      _St.idle => (tr('Нажмите и скажите'), AppColors.fgMid),
      _St.listen => (tr('Слушаю…'), AppColors.featureSoft),
      _St.busy => (tr('Выполняю…'), AppColors.fgMid),
      _St.done => (tr('Готово'), AppColors.ok),
      _St.miss => (tr('Не понял команду'), const Color(0xFFFB923C)),
      _St.fail => (tr('Не получилось'), AppColors.danger),
    };
    final phrase = _heard.isNotEmpty
        ? (_st == _St.listen ? _heard : '«$_heard»')
        : tr('Что сделать на телевизоре?');
    final card = _st == _St.done || _st == _St.miss || _st == _St.fail;
    final cardColor = switch (_st) {
      _St.done => AppColors.ok,
      _St.miss => const Color(0xFFFB923C),
      _ => AppColors.danger,
    };
    return Scaffold(
      appBar: AppBar(title: Text(tr('Голос'))),
      body: tv == null
          ? Center(child: Text(tr('Сначала подключите телевизор.'), style: TextStyle(color: AppColors.fgMid)))
          : ListView(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 28),
              children: [
                Text(tv.name, textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 13, color: AppColors.fgMuted)),
                const Gap(18),
                Text(status, textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 14, fontWeight: FontWeight.w600, color: statusColor)),
                const Gap(6),
                ConstrainedBox(
                  constraints: const BoxConstraints(minHeight: 64),
                  child: Center(
                    child: Text(phrase, textAlign: TextAlign.center,
                        style: TextStyle(fontSize: 22, fontWeight: FontWeight.w700,
                            color: _heard.isEmpty ? AppColors.fgMid : AppColors.fg)),
                  ),
                ),
                const Gap(14),
                Center(child: _MicButton(
                  listening: _st == _St.listen,
                  busy: _st == _St.busy,
                  onTap: () => _mic(tv),
                )),
                const Gap(10),
                Text(
                  _st == _St.listen ? tr('Нажмите ещё раз, чтобы остановить') : tr('Речь распознаёт телефон, команды выполняет телевизор'),
                  textAlign: TextAlign.center,
                  style: TextStyle(fontSize: 12, color: AppColors.fgMuted),
                ),
                const Gap(18),
                if (card)
                  Container(
                    padding: const EdgeInsets.all(14),
                    decoration: BoxDecoration(
                      color: cardColor.withValues(alpha: 0.12),
                      borderRadius: BorderRadius.circular(18),
                    ),
                    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      Row(children: [
                        Container(
                          width: 34, height: 34,
                          decoration: BoxDecoration(color: cardColor, borderRadius: BorderRadius.circular(10)),
                          child: Icon(_icon, color: Colors.white, size: 20),
                        ),
                        const Gap(10),
                        Expanded(child: Text(_title,
                            style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg))),
                      ]),
                      if (_text.isNotEmpty) ...[
                        const Gap(8),
                        Text(_text, style: TextStyle(fontSize: 14, height: 1.4, color: AppColors.fgMid)),
                      ],
                      if (_st == _St.miss) ...[
                        const Gap(10),
                        SizedBox(
                          width: double.infinity,
                          child: FilledButton.icon(
                            onPressed: () => _searchInstead(tv),
                            icon: const Icon(Icons.search_rounded),
                            label: Text(tr('Найти «{0}» на ТВ', [_heard]), overflow: TextOverflow.ellipsis),
                          ),
                        ),
                      ],
                    ]),
                  ),
                if (card) const Gap(18),
                TextField(
                  controller: _typed,
                  focusNode: _typedFocus,
                  textInputAction: TextInputAction.send,
                  enabled: _st != _St.busy && _st != _St.listen,
                  style: TextStyle(color: AppColors.fg),
                  onSubmitted: (v) {
                    final t = v.trim();
                    if (t.isEmpty) return;
                    _typed.clear();
                    FocusScope.of(context).unfocus();
                    _do(tv, t);
                  },
                  decoration: InputDecoration(
                    hintText: tr('Или напишите команду: «открой ютуб»'),
                    hintStyle: TextStyle(color: AppColors.fgMuted),
                    prefixIcon: Icon(Icons.keyboard_rounded, color: AppColors.fgMid),
                    filled: true,
                    fillColor: AppColors.bgCard,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                    border: OutlineInputBorder(borderRadius: BorderRadius.circular(14),
                        borderSide: BorderSide(color: AppColors.cardBd)),
                    enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(14),
                        borderSide: BorderSide(color: AppColors.cardBd)),
                  ),
                ),
                const Gap(18),
                Text(tr('МОЖНО СКАЗАТЬ'),
                    style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, letterSpacing: .8, color: AppColors.fgMuted)),
                const Gap(8),
                for (final e in _examples)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Material(
                      color: AppColors.bgCard,
                      borderRadius: BorderRadius.circular(14),
                      child: InkWell(
                        borderRadius: BorderRadius.circular(14),
                        onTap: _st == _St.busy || _st == _St.listen ? null : () => _do(tv, e),
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                          child: Row(children: [
                            Icon(Icons.format_quote_rounded, size: 18, color: AppColors.featureSoft),
                            const Gap(10),
                            Expanded(child: Text(e, style: TextStyle(fontSize: 15, color: AppColors.fg))),
                          ]),
                        ),
                      ),
                    ),
                  ),
                const Gap(4),
                Text(tr('Нажмите на фразу — телевизор выполнит её, как будто вы её сказали. Плашка «Слушаю…» на экране ТВ — с лаунчером TVCleanzer.'),
                    style: TextStyle(fontSize: 11.5, color: AppColors.fgMuted)),
              ],
            ),
    );
  }
}

class _MicButton extends StatelessWidget {
  const _MicButton({required this.listening, required this.busy, required this.onTap});
  final bool listening, busy;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final v = _VoiceScreenState._violet;
    return Semantics(
      button: true,
      label: tr('Микрофон'),
      child: GestureDetector(
        onTap: busy ? null : onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 250),
          width: 124, height: 124,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: listening ? v : v.withValues(alpha: 0.35),
            boxShadow: listening ? [BoxShadow(color: v.withValues(alpha: 0.55), blurRadius: 36, spreadRadius: 6)] : null,
          ),
          child: busy
              ? const Padding(padding: EdgeInsets.all(44), child: CircularProgressIndicator(strokeWidth: 3, color: Colors.white))
              : const Icon(Icons.mic_rounded, size: 54, color: Colors.white),
        ),
      ),
    );
  }
}

/// 1.3.259: what to switch on when an iPhone gives us no speech recognition: the two
/// permissions (asked once; a «no» stays until changed in the settings) and Dictation.
String speechIosHint() => tr('iPhone не дал распознавать речь. В настройках iPhone → TVCleanzer включите «Микрофон» и «Распознавание речи». Если не помогло — включите «Диктовку»: Основные → Клавиатура.');

/// A snack with «Открыть настройки» — the app's own page in the iPhone's settings.
void showSpeechSettings(BuildContext context) {
  ScaffoldMessenger.of(context).showSnackBar(SnackBar(
    duration: const Duration(seconds: 8),
    content: Text(tr('Нужны «Микрофон» и «Распознавание речи»')),
    action: SnackBarAction(
      label: tr('Открыть настройки'),
      onPressed: () => launchUrl(Uri.parse('app-settings:')),
    ),
  ));
}
