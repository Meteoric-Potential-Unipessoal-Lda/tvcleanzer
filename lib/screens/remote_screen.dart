import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:file_picker/file_picker.dart';
import 'package:image_picker/image_picker.dart';
import 'package:sensors_plus/sensors_plus.dart';
import 'package:share_plus/share_plus.dart';
import 'package:speech_to_text/speech_to_text.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../models/remote_layout.dart';
import '../models/tv_device.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../services/demo_tv.dart';
import '../services/mirror.dart';
import '../services/new_marks.dart';
import '../services/no_adb.dart';
import '../services/sleep_clock.dart';
import '../state/current_tv.dart';
import '../state/remote.dart';
import 'gamepad_screen.dart';
import 'help_screen.dart';
import 'remote_layout_screen.dart';
import '../theme/app_theme.dart';
import '../widgets/pressable.dart';

import '../l10n/l10n.dart';
import '../widgets/tv_switcher.dart';
import '../widgets/sheet_scroll.dart';
import 'voice_screen.dart';
class RemoteScreen extends ConsumerStatefulWidget {
  const RemoteScreen({super.key});
  @override
  ConsumerState<RemoteScreen> createState() => _RemoteScreenState();
}

class _RemoteScreenState extends ConsumerState<RemoteScreen> {
  final _text = TextEditingController();
  final _focus = FocusNode();
  bool _sending = false;
  int _mode = 0; // 0 buttons, 1 touchpad (arrows), 2 virtual mouse
  _MouseLink? _mouse;
  String? _mouseErr;
  bool _mouseOpening = false;
  bool _mousePair = false; // 1.3.161: «Подключить мышь через лаунчер» under the error
  String? _mouseTv;
  String? _favsFor;
  double? _bright; // 1–255, null until the TV says it has a brightness setting
  List<LauncherApp> _favs = const [];
  Timer? _sleepTick;
  String? _busy; // what is being sent to the TV right now
  StreamSubscription<String?>? _mirrorEnded;
  StreamSubscription<String>? _notices;
  bool _pairing = false;

  @override
  void initState() {
    super.initState();
    _notices = ref.read(remoteProvider.notifier).notices.listen(_snack);
    RemoteLayout.current.addListener(_onLayout);
    RemoteLayout.ensureLoaded();
    SleepClock.at.addListener(_onSleepClock);
    SleepClock.load();
    _onSleepClock();
    Mirror.sync();
    _mirrorEnded = Mirror.ended.listen((reason) {
      // 'connect|<system error>': the detail helps when someone sends a screenshot
      final why = reason?.split('|').first;
      final detail = reason != null && reason.contains('|') ? reason.substring(reason.indexOf('|') + 1) : '';
      final m = switch (why) {
        'connect' => '${tr('Телефон не достучался до телевизора. Проверьте, что они в одной Wi-Fi сети.')}'
            '${detail.isEmpty ? '' : ' ($detail)'}',
        'token' => tr('Телевизор не принял телефон. Попробуйте ещё раз.'),
        'encoder' => tr('Этот телефон не смог сжать видео экрана.'),
        'closed' => tr('Повтор экрана закончился.'),
        _ => null,
      };
      if (m != null) _snack(m);
    });
  }

  /// The mouse needs its own connection to the TV; opened when the mode is chosen.
  Future<void> _openMouse(TvDevice tv) async {
    _closeMouse();
    setState(() {
      _mouseOpening = true;
      _mouseErr = null;
    });
    // 1.3.158: without ADB the pointer goes through the launcher's Wi-Fi remote
    final remote = ref.read(remoteProvider.notifier);
    var alt = remote.altLink(tv.id);
    // 1.3.161: Google's protocol has no pointer: the launcher's Wi-Fi remote beside it, if paired
    if (alt != null && alt.kind == AltKind.atv) alt = await remote.mouseAlt(tv.id) ?? alt;
    var link = alt != null
        ? _MouseLink.alt(alt)
        : _MouseLink(ref.read(adbServiceProvider).ensureHomeKeyService, (cmd) => remote.input(tv.id, cmd));
    var err = await link.open(tv);
    if (err != null && alt == null && mounted && _mode == 2) {
      alt = await remote.ensureAlt(tv.id);
      if (alt != null) {
        if (alt.kind == AltKind.atv) alt = await remote.mouseAlt(tv.id) ?? alt;
        link = _MouseLink.alt(alt);
        err = await link.open(tv);
      }
    }
    // still Google's protocol only: pairing the launcher's Wi-Fi remote would give the mouse
    final pairable = err != null && alt != null && alt.kind == AltKind.atv && await remote.lanPairable(tv.id);
    if (!mounted || _mode != 2) {
      link.close();
      return;
    }
    setState(() {
      _mouseOpening = false;
      _mousePair = pairable;
      if (err == null) {
        _mouse = link;
        _mouseTv = tv.id;
        // 1.3.139: the pointer could not come back: the «Повторить» button instead of a dead pad
        link.onLost = (e) {
          if (!mounted || _mouse != link) return;
          setState(() {
            _mouse = null;
            _mouseTv = null;
            _mouseErr = e;
          });
        };
      } else {
        _mouseErr = err;
      }
    });
  }

  void _closeMouse() {
    _mouse?.close();
    _mouse = null;
    _mouseTv = null;
  }

  @override
  void dispose() {
    RemoteLayout.current.removeListener(_onLayout);
    SleepClock.at.removeListener(_onSleepClock);
    _sleepTick?.cancel();
    _closeMouse();
    _notices?.cancel();
    _mirrorEnded?.cancel();
    _speech.cancel();
    _text.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _key(TvDevice tv, int code) =>
      ref.read(remoteProvider.notifier).key(tv.id, code);

  /// 1.3.158: pairing without ADB. The TV shows a code; the owner types it here.
  Future<void> _pairNoAdb(TvDevice tv, AltKind kind) async {
    setState(() => _pairing = true);
    final err = await ref.read(remoteProvider.notifier).pair(tv.id, kind, (left) => _askCode(kind, left));
    if (!mounted) return;
    setState(() => _pairing = false);
    if (err != null) {
      _snack(err);
    } else if (ref.read(remoteProvider).status == RemoteStatus.ready) {
      _snack(kind == AltKind.atv
          ? tr('Готово: пульт работает без отладки.')
          : tr('Готово: пульт работает через лаунчер по Wi-Fi. Стрелки, «Назад» и текст — когда на ТВ включена служба «TVCleanzer: кнопка Домой».'));
    }
  }

  /// 1.3.161: the launcher's Wi-Fi remote paired beside Google's protocol, for the mouse.
  Future<void> _pairMouse(TvDevice tv) async {
    setState(() => _pairing = true);
    final err = await ref.read(remoteProvider.notifier).pairMouse(tv.id, (left) => _askCode(AltKind.lan, left));
    if (!mounted) return;
    setState(() => _pairing = false);
    if (err != null) {
      _snack(err);
      return;
    }
    if (_mode == 2) _openMouse(tv);
  }

  /// The code from the TV screen: 6 characters 0-9 A-F (Google's protocol, [left] null) or
  /// 6 digits (the launcher), null when cancelled.
  Future<String?> _askCode(AltKind kind, int? left) {
    final c = TextEditingController();
    final hex = kind == AltKind.atv;
    return showDialog<String>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => AlertDialog(
        backgroundColor: AppColors.bgCard,
        title: Text(tr('Код с экрана телевизора')),
        content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(
            hex ? tr('Телевизор показал код из 6 знаков (цифры и буквы A–F). Введите его:') : tr('Телевизор показал 6 цифр. Введите их:'),
            style: TextStyle(color: AppColors.fgMid, height: 1.4),
          ),
          if (left != null && left < 3) ...[
            const Gap(8),
            Text(tr('Неверный код. Осталось попыток: {0}', ['$left']),
                style: TextStyle(color: AppColors.danger)),
          ],
          const Gap(12),
          TextField(
            controller: c,
            autofocus: true,
            maxLength: 7,
            textCapitalization: TextCapitalization.characters,
            keyboardType: hex ? TextInputType.visiblePassword : TextInputType.number,
            style: TextStyle(color: AppColors.fg, fontSize: 24, letterSpacing: 4),
            decoration: InputDecoration(hintText: hex ? 'A1B2C3' : '123456', counterText: ''),
            onSubmitted: (v) => Navigator.pop(ctx, v.trim()),
          ),
        ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, c.text.trim()), child: Text(tr('Подключить'))),
        ],
      ),
    ).whenComplete(c.dispose);
  }

  void _snack(String m) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m)));
  }

  /// The launcher's favourites, for quick launch (only with our launcher on the TV).
  void _loadFavs(TvDevice tv) {
    if (_favsFor == tv.id) return;
    _favsFor = tv.id;
    _bright = null;
    ref.read(remoteProvider.notifier).brightness(tv.id).then((v) {
      if (mounted && _favsFor == tv.id && v != null && v >= 0 && v <= 255) {
        setState(() => _bright = v.clamp(1, 255).toDouble());
      }
    }).catchError((_) {});
    ref.read(adbServiceProvider).launcherState(tv).then((s) {
      final f = s.apps.where((a) => a.fav >= 0 && !a.hidden).toList()..sort((a, b) => a.fav.compareTo(b.fav));
      if (mounted && _favsFor == tv.id) setState(() => _favs = f);
    }).catchError((_) {});
  }

  Future<void> _sendText(TvDevice tv) async {
    final value = _text.text.trim();
    if (value.isEmpty) return;
    setState(() => _sending = true);
    try {
      await ref.read(remoteProvider.notifier).text(tv.id, value);
      _text.clear();
    } on NeedsLauncher {
      _snack(tr('Русский текст передаётся через лаунчер TVCleanzer: установите или обновите его на вкладке «Лаунчер».'));
    } catch (_) {
      // status card shows the error
    }
    if (mounted) setState(() => _sending = false);
  }

  // ── «Сказать голосом»: the phone's own speech recognizer fills the text field ──
  final _speech = SpeechToText();
  bool? _speechReady;
  bool _listening = false;

  Future<void> _voice(TvDevice tv) async {
    // 1.3.258: ended without telling us (the voice screen's callbacks held the shared recognizer):
    // start over instead of only «stopping» forever (Damir)
    if (_listening && !_speech.isListening) _listening = false;
    if (_listening) {
      await _speech.stop();
      if (mounted) setState(() => _listening = false);
      return;
    }
    try {
      if (_speechReady == null) {
        // 1.3.252: the default recognizer, then one looked up by intent (a Huawei found none)
        Future<bool> init(bool lookup) => _speech.initialize(
          onError: (e) {
            AppLog.error('speech', e.errorMsg);
            if (mounted) setState(() => _listening = false);
          },
          onStatus: (s) {
            if ((s == 'done' || s == 'notListening') && mounted) setState(() => _listening = false);
          },
          options: [if (lookup) SpeechToText.androidIntentLookup],
        );
        _speechReady = await init(false);
        if (_speechReady != true) _speechReady = await init(true);
        if (_speechReady != true) AppLog.error('speech', 'no recognizer');
      }
    } catch (e) {
      AppLog.error('speech init', e);
      _speechReady = false;
    }
    if (_speechReady != true) {
      _speechReady = null; // ask again next time: the owner may allow it in the settings
      if (Platform.isIOS) {
        // 1.3.259: an iPhone said «no» to a permission once: show where to switch it on
        if (mounted) showSpeechSettings(context);
      } else {
        _snack(tr('Телефон не даёт приложениям распознавать речь. Нажмите на поле и скажите через микрофон клавиатуры.'));
      }
      return;
    }
    HapticFeedback.selectionClick();
    setState(() => _listening = true);
    try {
      await _speech.listen(
        listenOptions: SpeechListenOptions(
          partialResults: true,
          cancelOnError: true,
          listenMode: ListenMode.search,
          pauseFor: const Duration(seconds: 3),
          listenFor: const Duration(seconds: 30),
        ),
        onResult: (r) {
          if (!mounted) return;
          final words = r.recognizedWords;
          _text.value = TextEditingValue(text: words, selection: TextSelection.collapsed(offset: words.length));
          if (r.finalResult) {
            setState(() => _listening = false);
            // what people say into a TV remote is a search: find it in the app on screen
            // (YouTube took no typed Russian text, tester 22.11); ➤ still types it if needed
            if (words.trim().isNotEmpty) _search(tv, keep: true);
          }
        },
      );
    } catch (e) {
      AppLog.error('speech listen', e);
      if (mounted) setState(() => _listening = false);
    }
  }

  Future<void> _search(TvDevice tv, {bool keep = false}) async {
    final value = _text.text.trim();
    if (value.isEmpty) {
      _key(tv, 84); // the Search key: the TV's own search screen
      return;
    }
    if (ref.read(remoteProvider.notifier).altLink(tv.id) != null) {
      // without ADB: the text goes into the field in focus (the TV's own search, opened first)
      await ref.read(remoteProvider.notifier).text(tv.id, value).catchError((_) {});
    } else {
      await _run(tr('Ищем на ТВ…'), () => ref.read(adbServiceProvider).tvSearch(tv, value,
          typeInto: () => ref.read(remoteProvider.notifier).text(tv.id, value)));
    }
    if (!keep) _text.clear();
  }

  /// Runs a one-off TV command with a «busy» line; errors become a snackbar.
  Future<void> _run(String label, Future<void> Function() job) async {
    if (_busy != null) return;
    setState(() => _busy = label);
    try {
      await job();
    } catch (e) {
      final tv = ref.read(currentTvProvider);
      // 1.3.161: connected without ADB — this one needs it (snapshot, sleep timer…), say so
      final noAdb = tv != null && ref.read(remoteProvider.notifier).altLink(tv.id) != null;
      _snack(e is AdbException
          ? e.message
          : noAdb
              ? tr('Это работает только с отладкой по сети или USB: без неё доступны кнопки, текст и запуск приложений.')
              : tr('Нет связи с телевизором. Проверьте, что он включён и в той же Wi-Fi сети.'));
    }
    if (mounted) setState(() => _busy = null);
  }

  Future<void> _castPhoto(TvDevice tv) async {
    final img = await ImagePicker().pickImage(
        source: ImageSource.gallery, maxWidth: 1920, maxHeight: 1920, imageQuality: 88);
    if (img == null) return;
    final bytes = await img.readAsBytes();
    await _run(tr('Отправляем на ТВ…'),
        () => ref.read(adbServiceProvider).castFile(tv, Stream.value(bytes), bytes.length, video: false));
  }

  /// Any size: the file goes to the TV straight from the phone's storage, piece by piece.
  Future<void> _castVideo(TvDevice tv) async {
    final v = await ImagePicker().pickVideo(source: ImageSource.gallery);
    if (v == null) return;
    final len = await v.length();
    await _run(tr('Отправляем на ТВ…'), () => ref.read(adbServiceProvider).castFile(tv, v.openRead(), len,
            video: true, onProgress: (sent) {
          if (mounted) {
            setState(() => _busy = '${tr('Отправляем на ТВ…')} ${(sent * 100 / len).round()}%');
          }
        }, onSaving: () {
          // a big film takes a while to settle on the TV after 100 %
          if (mounted) setState(() => _busy = tr('Сохраняем на телевизоре…'));
        }));
  }

  Future<void> _castLink(TvDevice tv) async {
    final c = TextEditingController();
    final url = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(tr('Ссылка')),
        content: TextField(
          controller: c,
          autofocus: true,
          keyboardType: TextInputType.url,
          decoration: InputDecoration(hintText: tr('Ссылка на видео или сайт')),
          onSubmitted: (v) => Navigator.pop(ctx, v),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, c.text), child: Text(tr('Открыть на ТВ'))),
        ],
      ),
    );
    var u = (url ?? '').trim();
    if (u.isEmpty) return;
    if (!u.contains('://')) u = 'https://$u';
    await _run(tr('Открываем на ТВ…'), () async {
      if (!await ref.read(adbServiceProvider).openUrl(tv, u)) {
        throw AdbException(tr('На телевизоре нет приложения, которое откроет эту ссылку.'));
      }
    });
  }

  Future<void> _screenshot(TvDevice tv) async {
    Uint8List? png;
    await _run(tr('Снимаем экран ТВ…'), () async => png = await ref.read(adbServiceProvider).screenshot(tv));
    final shot = png;
    if (shot == null || !mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => Dialog(
        backgroundColor: AppColors.bgCard,
        insetPadding: const EdgeInsets.all(12),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          ClipRRect(
            borderRadius: const BorderRadius.vertical(top: Radius.circular(16)),
            child: InteractiveViewer(child: Image.memory(shot, fit: BoxFit.contain)),
          ),
          Padding(
            padding: const EdgeInsets.all(12),
            child: Builder(
              builder: (bctx) => FilledButton.icon(
                onPressed: () => _shareShot(bctx, shot),
                icon: Icon(Platform.isWindows ? Icons.save_alt_rounded : Icons.ios_share_rounded),
                label: Text(Platform.isWindows ? tr('Сохранить') : tr('Поделиться')),
              ),
            ),
          ),
        ]),
      ),
    );
  }

  /// The TV screenshot to Telegram, the gallery… (phones) or a file (Windows).
  Future<void> _shareShot(BuildContext ctx, Uint8List png) async {
    final name = 'tv-${DateTime.now().toIso8601String().substring(0, 19).replaceAll(':', '-')}.png';
    try {
      if (Platform.isWindows) {
        final uri = await FilePicker.saveFile(fileName: name, bytes: png, mimeType: 'image/png');
        if (uri == null) return;
        final path = uri.scheme == 'file' ? uri.toFilePath() : uri.toString();
        final f = File(path);
        if (!await f.exists() || await f.length() == 0) await f.writeAsBytes(png);
        _snack(tr('Сохранено: {0}', [path]));
        return;
      }
      final box = ctx.findRenderObject() as RenderBox?;
      await SharePlus.instance.share(ShareParams(
        files: [XFile.fromData(png, mimeType: 'image/png', name: name)],
        fileNameOverrides: [name],
        sharePositionOrigin: box == null ? null : box.localToGlobal(Offset.zero) & box.size,
      ));
    } catch (_) {
      _snack(tr('Не получилось сохранить снимок.'));
    }
  }

  /// «Повтор экрана»: the phone's screen (and sound) live on the TV.
  Future<void> _mirror(TvDevice tv) async {
    if (Mirror.running.value) {
      await Mirror.stop();
      return;
    }
    var hd = false, audio = true;
    final go = await showModalBottomSheet<bool>(
      context: context,
      backgroundColor: AppColors.bgCard,
      isScrollControlled: true,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, set) => SheetScroll(child: SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 12),
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text(tr('Повтор экрана'),
                  style: TextStyle(fontSize: 17, fontWeight: FontWeight.w700, color: AppColors.fg)),
              const Gap(8),
              Text(tr('Всё, что на экране телефона, появится на телевизоре. Телефон спросит разрешение на запись экрана.'),
                  style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
              const Gap(16),
              SegmentedButton<bool>(
                showSelectedIcon: false,
                segments: [
                  ButtonSegment(value: false, label: Text(tr('Плавнее'))),
                  ButtonSegment(value: true, label: Text(tr('Чётче'))),
                ],
                selected: {hd},
                onSelectionChanged: (v) => set(() => hd = v.first),
              ),
              const Gap(4),
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                value: audio,
                onChanged: (v) => set(() => audio = v),
                title: Text(tr('Со звуком'), style: TextStyle(color: AppColors.fg)),
                subtitle: Text(Mirror.ios ? tr('Звук игр и видео пойдёт на телевизор') : tr('Звук игр и видео пойдёт на телевизор (Android 10 и новее)'),
                    style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
              ),
              Text(tr('Платные кинотеатры и банки прячут свой экран: на ТВ там будет чёрный.'),
                  style: TextStyle(fontSize: 11.5, color: AppColors.fgMuted)),
              const Gap(14),
              FilledButton.icon(
                onPressed: () => Navigator.pop(ctx, true),
                icon: const Icon(Icons.cast_rounded),
                label: Text(tr('Показать на ТВ')),
              ),
            ]),
          ),
        )),
      ),
    );
    if (go != true || !mounted) return;
    if (tv.ipAddress == DemoTv.host) {
      _snack(tr('В демо-режиме повтор экрана не работает: подключите настоящий телевизор.'));
      return;
    }
    final token = Mirror.newToken();
    final adb = ref.read(adbServiceProvider);
    var ready = false;
    await _run(tr('Готовим телевизор…'), () async {
      if (await adb.launcherVersion(tv) < 43) {
        throw AdbException(tr('Обновите лаунчер на ТВ: повтор экрана есть в новой версии.'));
      }
      ready = true;
    });
    if (!ready || !mounted) return;
    if (Mirror.ios) {
      // iPhone: the TV listens first (a minute), then the system sheet starts the extension
      var listening = false;
      await _run(tr('Готовим телевизор…'), () async {
        if (!await adb.startMirror(tv, port: Mirror.port, token: token)) {
          throw AdbException(tr('Обновите лаунчер на ТВ: повтор экрана есть в новой версии.'));
        }
        listening = true;
      });
      if (!listening || !mounted) return;
      final ok = await Mirror.start(
        host: tv.ipAddress,
        adbPort: tv.port,
        token: token,
        hd: hd,
        audio: audio,
        title: tr('Экран телефона на телевизоре'),
        stopLabel: tr('Остановить'),
        texts: {
          'errStart': tr('Сначала нажмите «Повтор экрана» в TVCleanzer.'),
          'errConnect': tr('Телефон не достучался до телевизора. Проверьте, что они в одной Wi-Fi сети.'),
          'errToken': tr('Телевизор не принял телефон. Попробуйте ещё раз.'),
          'msgClosed': tr('Повтор экрана закончился.'),
          'msgStopped': tr('Повтор экрана остановлен.'),
        },
      );
      if (ok == null) {
        ref.read(adbServiceProvider).closeMirror(tv);
        return;
      }
      _snack(tr('Выберите TVCleanzer и нажмите «Начать вещание». Остановить — здесь или красной плашкой вверху экрана.'));
      return;
    }
    // the phone's permission first: it opens our port, then the TV is told where to find us
    final r = await Mirror.start(
      host: tv.ipAddress,
      adbPort: tv.port,
      token: token,
      hd: hd,
      audio: audio,
      title: tr('Экран телефона на телевизоре'),
      stopLabel: tr('Остановить'),
    );
    if (r == null || !mounted) return;
    var shown = false;
    await _run(tr('Готовим телевизор…'), () async {
      if (!await adb.startMirror(tv, port: Mirror.port, token: token, phone: r.phone, phonePort: r.phonePort)) {
        await Mirror.stop();
        throw AdbException(tr('Обновите лаунчер на ТВ: повтор экрана есть в новой версии.'));
      }
      shown = true;
    });
    if (!shown) return;
    _snack(tr('Экран телефона на телевизоре. Остановить — здесь, в уведомлении или кнопкой «Назад» на пульте ТВ.'));
  }

  /// Power: over ADB, or Wake-on-LAN when the TV sleeps too deep to answer.
  Future<void> _power(TvDevice tv) async {
    final r = await ref.read(remoteProvider.notifier).power(tv.id);
    switch (r) {
      case PowerResult.sent:
        break;
      case PowerResult.wol:
        _snack(tr('Телевизор не отвечал: отправили ему сигнал включения по сети. Если не включился, в настройках ТВ включите «Включение по сети» (Wake on LAN).'));
      case PowerResult.unreachable:
        _snack(tr('Телевизор не отвечает. Включите его обычным пультом один раз: после этого телефон научится его будить.'));
    }
  }

  /// The minutes on «Таймер сна» go down while a timer runs.
  void _onSleepClock() {
    _sleepTick?.cancel();
    _sleepTick = SleepClock.at.value.isEmpty
        ? null
        : Timer.periodic(const Duration(seconds: 10), (_) {
            if (mounted) setState(() {});
          });
    if (mounted) setState(() {});
  }

  Future<void> _sleep(TvDevice tv) async {
    final options = [15, 30, 60, 90, 120];
    final pick = await showModalBottomSheet<int>(
      isScrollControlled: true,
      context: context,
      backgroundColor: AppColors.bgCard,
      builder: (ctx) => SheetScroll(child: SafeArea(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Padding(
            padding: const EdgeInsets.all(16),
            child: Text(tr('Таймер сна'),
                style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
          ),
          for (final m in options)
            ListTile(
              leading: Icon(Icons.bedtime_rounded, color: AppColors.accent),
              title: Text(tr('Выключить через {0} мин', ['$m']), style: TextStyle(color: AppColors.fg)),
              onTap: () => Navigator.pop(ctx, m),
            ),
          if (SleepClock.left(tv.id) != null)
            ListTile(
              leading: Icon(Icons.close_rounded, color: AppColors.warn),
              title: Text(tr('Отменить таймер'), style: TextStyle(color: AppColors.fg)),
              onTap: () => Navigator.pop(ctx, 0),
            ),
          const Gap(8),
        ]),
      )),
    );
    if (pick == null) return;
    await _run(tr('Ставим таймер…'), () async {
      await ref.read(adbServiceProvider).sleepTimer(tv, pick);
      _snack(pick == 0 ? tr('Таймер сна отменён.') : tr('Телевизор выключится через {0} мин.', ['$pick']));
    });
  }

  /// 1.3.248: «Голос» — voice commands (phase 1).
  void _openVoice() {
    if (_listening) _speech.stop();
    Navigator.of(context).push(MaterialPageRoute(builder: (_) => const VoiceScreen()));
  }

  /// The phone's own volume keys turn the TV up and down (Android: iOS keeps them).
  KeyEventResult _onKey(TvDevice tv, KeyEvent e) {
    if (e is! KeyDownEvent && e is! KeyRepeatEvent) {
      return e.logicalKey == LogicalKeyboardKey.audioVolumeUp || e.logicalKey == LogicalKeyboardKey.audioVolumeDown
          ? KeyEventResult.handled
          : KeyEventResult.ignored;
    }
    if (e.logicalKey == LogicalKeyboardKey.audioVolumeUp) {
      _key(tv, Keys.volUp);
      return KeyEventResult.handled;
    }
    if (e.logicalKey == LogicalKeyboardKey.audioVolumeDown) {
      _key(tv, Keys.volDown);
      return KeyEventResult.handled;
    }
    return KeyEventResult.ignored;
  }

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    // 1.3.346: a «Геймпад» the owner hid can't be opened: its blue dot would never go
    if (!RemoteLayout.current.value.showsButton('gamepad') && NewMarks.instance.isNew('gamepad')) {
      WidgetsBinding.instance.addPostFrameCallback((_) => NewMarks.instance.seen('gamepad'));
    }
    final rs = ref.watch(remoteProvider);
    final lay = RemoteLayout.current.value;
    if (tv != null) _loadFavs(tv);
    final body = tv == null
        ? _noTv()
        : SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
            child: Column(children: [
              // 1.3.305: the TV's card is a block too; hidden, it still comes back to say what is wrong
              if (!lay.shows('status') && (rs.status == RemoteStatus.error || rs.status == RemoteStatus.needsPair))
                _status(tv, rs),
              if (rs.status == RemoteStatus.needsPair && rs.via != null) ...[
                const Gap(10),
                SizedBox(
                  width: double.infinity,
                  child: FilledButton.icon(
                    onPressed: _pairing ? null : () => _pairNoAdb(tv, rs.via!),
                    icon: _pairing
                        ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                        : const Icon(Icons.link_rounded),
                    label: Text(tr('Подключить без отладки')),
                  ),
                ),
              ],
              if (_busy != null) ...[
                const Gap(10),
                Row(children: [
                  const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                  const Gap(10),
                  Expanded(child: Text(_busy!, style: TextStyle(fontSize: 13, color: AppColors.fgMid))),
                ]),
              ],
              // 1.3.305: the blocks in the owner's order, without what they hid («Настроить пульт»)
              for (final id in lay.order)
                if (lay.shows(id)) ..._block(id, tv, lay),
              if (lay.nothingShown) ...[
                const Gap(28),
                Text(tr('Все блоки скрыты.'), style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
              ],
              // no «Настроить пульт» under the blocks: the button in the title bar is the same one
              // (U.N.Owen: «нижний можно убрать, он же дублирует верхнюю шестерёнку»)
            ]).animate().fadeIn(duration: 300.ms),
          );
    return Scaffold(
      appBar: AppBar(
          // 1.3.305: shrinks to fit: with one more button the German title was cut to «Fern…»
          title: tv != null && !lay.shows('status')
              ? _titleTv(tv, rs)
              : FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(tr('Пульт'))),
          actions: [
        const HelpButton(),
        IconButton(tooltip: tr('Настроить пульт'), onPressed: _openLayout, icon: const Icon(Icons.tune_rounded)),
        if (tv != null)
          IconButton(tooltip: tr('Голос'), onPressed: _openVoice, icon: const Icon(Icons.mic_rounded)),
      ]),
      body: tv == null
          ? body
          : Focus(autofocus: true, focusNode: _focus, onKeyEvent: (_, e) => _onKey(tv, e), child: body),
    );
  }

  /// A word of the mode switch on one line, smaller when it does not fit. With the bundled font
  /// «Buttons» and «Mouse» broke in two («Button / s») on a narrow phone (U.N.Owen's screenshot).
  Widget _seg(String s) => FittedBox(fit: BoxFit.scaleDown, child: Text(s, maxLines: 1, softWrap: false));

  /// The TV's name and state in the title bar, when its card is hidden («Настроить пульт»).
  Widget _titleTv(TvDevice tv, RemoteState rs) {
    final color = switch (rs.status) {
      RemoteStatus.idle => AppColors.fgMuted,
      RemoteStatus.connecting || RemoteStatus.needsPair => AppColors.warn,
      RemoteStatus.ready => AppColors.ok,
      RemoteStatus.error => AppColors.danger,
    };
    final sw = TvBanner.canSwitch(ref);
    return InkWell(
      borderRadius: BorderRadius.circular(10),
      onTap: sw ? () => TvBanner.pick(context, ref) : null,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 6),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          Container(width: 9, height: 9, decoration: BoxDecoration(color: color, shape: BoxShape.circle)),
          const Gap(8),
          Flexible(
            child: Text(tv.shortName.isEmpty ? tv.ipAddress : tv.shortName,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                // the text font, not the wide title one: a TV's name has to fit beside four buttons
                style: TextStyle(fontFamily: AppFonts.body, fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.fg)),
          ),
          if (sw) Icon(Icons.unfold_more_rounded, size: 18, color: AppColors.fgMid),
        ]),
      ),
    );
  }

  void _openLayout() =>
      Navigator.of(context).push(MaterialPageRoute(builder: (_) => const RemoteLayoutScreen()));

  void _onLayout() {
    if (!mounted) return;
    // the pad hidden while the mouse is open: nothing draws it, so it is closed
    if (_mode == 2 && !RemoteLayout.current.value.shows('pad')) {
      _closeMouse();
      _mode = 0;
    }
    setState(() {});
  }

  /// The buttons that are left, evenly spaced, on a second line when one does not hold them
  /// (a block can be given any number of them); null when none is.
  Widget? _buttonRow(List<Widget> buttons) {
    if (buttons.isEmpty) return null;
    return SizedBox(
      width: double.infinity,
      child: Wrap(alignment: WrapAlignment.spaceEvenly, runSpacing: 14, children: buttons),
    );
  }

  /// 1.3.305: one round button of the remote by its id: it can stand in any block.
  Widget _round(String id, TvDevice tv) => switch (id) {
        'back' => _RoundButton(icon: Icons.arrow_back_rounded, label: tr('Назад'), onTap: () => _key(tv, Keys.back)),
        'home' => _RoundButton(icon: Icons.home_rounded, label: tr('Домой'), onTap: () => _key(tv, Keys.home)),
        'menu' => _RoundButton(icon: Icons.menu_rounded, label: tr('Меню'), onTap: () => _key(tv, Keys.menu)),
        'power' => _RoundButton(
            icon: Icons.power_settings_new_rounded, label: tr('Питание'), onTap: () => _power(tv), color: AppColors.danger),
        'mute' => _RoundButton(icon: Icons.volume_off_rounded, label: tr('Без звука'), onTap: () => _key(tv, Keys.mute)),
        'input' => _RoundButton(icon: Icons.input_rounded, label: tr('Источник'), onTap: () => _key(tv, Keys.input)),
        'recents' => _RoundButton(
            icon: Icons.view_carousel_rounded,
            label: tr('Запущенные'),
            onTap: () => ref.read(remoteProvider.notifier).recents(tv.id).catchError((_) {})),
        'settings' =>
          _RoundButton(icon: Icons.settings_rounded, label: tr('Настройки'), onTap: () => _key(tv, Keys.settings)),
        'prev' => _RoundButton(icon: Icons.skip_previous_rounded, label: '', onTap: () => _key(tv, Keys.prev), small: true),
        'rewind' => _RoundButton(icon: Icons.fast_rewind_rounded, label: '', onTap: () => _key(tv, Keys.rewind), small: true),
        'play' => _RoundButton(icon: Icons.play_arrow_rounded, label: '', onTap: () => _key(tv, Keys.playPause), small: true),
        'forward' =>
          _RoundButton(icon: Icons.fast_forward_rounded, label: '', onTap: () => _key(tv, Keys.forward), small: true),
        'next' => _RoundButton(icon: Icons.skip_next_rounded, label: '', onTap: () => _key(tv, Keys.next), small: true),
        'sleep' => _RoundButton(
            icon: Icons.bedtime_rounded,
            label: SleepClock.left(tv.id) == null ? tr('Таймер сна') : tr('{0} мин', ['${SleepClock.left(tv.id)}']),
            color: SleepClock.left(tv.id) == null ? null : AppColors.accent,
            onTap: () => _sleep(tv)),
        'shot' => _RoundButton(icon: Icons.screenshot_monitor_rounded, label: tr('Снимок'), onTap: () => _screenshot(tv)),
        'voice' => _RoundButton(icon: Icons.mic_rounded, label: tr('Голос'), onTap: _openVoice),
        // 1.3.342: the phone as a game controller (held buttons, over its own ADB stream)
        'gamepad' => Stack(clipBehavior: Clip.none, children: [
            _RoundButton(
                icon: Icons.sports_esports_rounded,
                label: tr('Геймпад'),
                onTap: () {
                  NewMarks.instance.seen('gamepad');
                  Navigator.of(context).push(MaterialPageRoute(builder: (_) => GamepadScreen(tv: tv)));
                }),
            const Positioned(right: 2, top: 2, child: NewDot(mark: 'gamepad', size: 10)),
          ]),
        // 1.3.348 (launcher 3.12): the picture off, the sound on (proninmkb, 4PDA); the TV has the
        // same on a remote key («Кнопки пульта»), and any key there brings the picture back
        'screenoff' => _RoundButton(
            icon: _blackout ? Icons.tv_rounded : Icons.tv_off_rounded,
            label: _blackout ? tr('Включить изображение') : tr('Выключить изображение'),
            onTap: () => _screenOff(tv)),
        _ => const SizedBox.shrink(),
      };

  bool _blackout = false;

  Future<void> _screenOff(TvDevice tv) async {
    var off = !_blackout;
    try {
      off = await ref.read(adbServiceProvider).setBlackout(tv, off) ?? off;
      if (mounted) setState(() => _blackout = off);
      if (off && mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text(tr('Изображение выключено, звук идёт. Любая кнопка пульта или эта кнопка — обратно.'))));
      }
    } on AdbException catch (e) {
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      AppLog.error('blackout', e);
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Не получилось: телевизор не отвечает.'))));
    }
  }

  /// 1.3.305: one block of the remote with the gap above it; nothing when it has nothing to show.
  List<Widget> _block(String id, TvDevice tv, RemoteLayout lay) {
    bool on(String b) => lay.showsButton(b);
    switch (id) {
      case 'mode':
        return [
          const Gap(16),
          SegmentedButton<int>(
            showSelectedIcon: false,
            segments: [
              ButtonSegment(value: 0, icon: const Icon(Icons.gamepad_rounded), label: _seg(tr('Кнопки'))),
              ButtonSegment(value: 1, icon: const Icon(Icons.touch_app_rounded), label: _seg(tr('Панель'))),
              ButtonSegment(value: 2, icon: const Icon(Icons.mouse_rounded), label: _seg(tr('Мышь'))),
            ],
            selected: {_mode},
            onSelectionChanged: (v) {
              setState(() => _mode = v.first);
              if (_mode == 2) {
                _openMouse(tv);
              } else {
                _closeMouse();
              }
            },
          ),
        ];
      case 'pad':
        return [
          const Gap(18),
          if (_mode == 2 && _mouseTv != null && _mouseTv != tv.id) ...[
            // another TV was picked: the mouse follows it
            Builder(builder: (_) {
              WidgetsBinding.instance.addPostFrameCallback((_) => _openMouse(tv));
              return const SizedBox.shrink();
            }),
          ],
          switch (_mode) {
            1 => _TouchPad(onKey: (c) => _key(tv, c), onLongOk: () => ref.read(remoteProvider.notifier).longKey(tv.id, Keys.ok)),
            2 => _mouse != null
                ? _MousePad(link: _mouse!)
                : _MouseState(
                    busy: _mouseOpening || _pairing,
                    error: _mouseErr,
                    onRetry: () => _openMouse(tv),
                    onPair: _mousePair ? () => _pairMouse(tv) : null,
                  ),
            _ => _DPad(onKey: (c) => _key(tv, c)),
          },
        ];
      case 'status':
        return [if (lay.order.first != 'status') const Gap(16), _status(tv, ref.read(remoteProvider))];
      case 'nav' || 'media' || 'tools':
        final row = _buttonRow([for (final b in lay.buttonsOf(id)) if (on(b)) _round(b, tv)]);
        return row == null ? const [] : [Gap(id == 'nav' ? 24 : 18), row];
      case 'vol':
        final mid = <Widget>[for (final b in lay.buttonsOf(id)) if (on(b)) _round(b, tv)];
        if (mid.isEmpty && !on('vol') && !on('ch')) return const [];
        // no rocker left: an ordinary row of buttons
        if (!on('vol') && !on('ch')) return [const Gap(18), _buttonRow(mid)!];
        // between the rockers there is room for two in a row, three when one rocker is gone
        final per = on('vol') && on('ch') ? 2 : 3;
        return [
          const Gap(18),
          Row(crossAxisAlignment: CrossAxisAlignment.center, children: [
            if (on('vol'))
              _Rocker(label: 'VOL', up: Icons.add_rounded, down: Icons.remove_rounded,
                  onUp: () => _key(tv, Keys.volUp), onDown: () => _key(tv, Keys.volDown)),
            Expanded(
              child: Column(children: [
                for (var i = 0; i < mid.length; i += per) ...[
                  if (i > 0) const Gap(14),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                    children: mid.sublist(i, i + per > mid.length ? mid.length : i + per),
                  ),
                ],
              ]),
            ),
            if (on('ch'))
              _Rocker(label: 'CH', up: Icons.keyboard_arrow_up_rounded, down: Icons.keyboard_arrow_down_rounded,
                  onUp: () => _key(tv, Keys.chUp), onDown: () => _key(tv, Keys.chDown)),
          ]),
        ];
      case 'bright':
        // brightness only over ADB (1.3.161: the slider stayed after the link went without it)
        if (_bright == null || ref.read(remoteProvider.notifier).altLink(tv.id) != null) return const [];
        return [const Gap(14), _brightRow(tv)];
      case 'favs':
        return _favs.isEmpty ? const [] : [const Gap(24), _favRow(tv)];
      case 'text':
        return [
          const Gap(24),
          _textInput(tv),
          const Gap(6),
          Text(tr('🎤 — скажите, и это найдётся в приложении на экране (YouTube, VK Видео…). ➤ — набрать текст на телевизоре.'),
              style: TextStyle(fontSize: 11.5, color: AppColors.fgMuted)),
        ];
      case 'cast':
        return [const Gap(24), _castRow(tv)];
    }
    return const [];
  }

  Widget _section(String title) => Align(
        alignment: Alignment.centerLeft,
        child: Padding(
          padding: const EdgeInsets.only(bottom: 10),
          child: Text(title.toUpperCase(),
              style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, letterSpacing: .8, color: AppColors.fgMuted)),
        ),
      );

  /// Screen brightness: sent when the finger lets go (one command, not a hundred).
  Widget _brightRow(TvDevice tv) => Column(children: [
        Row(children: [
          Icon(Icons.brightness_low_rounded, color: AppColors.fgMid, size: 20),
          Expanded(
            child: Slider(
              // 1.3.319: not below a tenth. At 1 of 255 a cheap panel switches its backlight
              // off altogether and the owner is left with a black screen he cannot undo from
              // the TV (a HARTENS on Yandex TV, 21.12.2026 — the cause there is not proven).
              min: 26,
              max: 255,
              value: _bright!.clamp(26.0, 255.0),
              onChanged: (v) => setState(() => _bright = v),
              onChangeEnd: (v) => ref.read(remoteProvider.notifier).setBrightness(tv.id, v.round()).catchError((_) {}),
            ),
          ),
          Icon(Icons.brightness_high_rounded, color: AppColors.fgMid, size: 20),
        ]),
        Text(tr('Яркость экрана. Некоторые телевизоры берут её только из своих настроек изображения.'),
            textAlign: TextAlign.center, style: TextStyle(fontSize: 11, color: AppColors.fgMuted)),
      ]);

  Widget _favRow(TvDevice tv) => Column(children: [
        _section(tr('Избранное')),
        SizedBox(
          height: 44,
          child: ListView.separated(
            scrollDirection: Axis.horizontal,
            itemCount: _favs.length,
            separatorBuilder: (_, __) => const Gap(8),
            itemBuilder: (_, i) {
              final a = _favs[i];
              return ActionChip(
                avatar: Icon(Icons.play_circle_outline_rounded, size: 18, color: AppColors.accent),
                label: Text(a.label),
                onPressed: () => _run(tr('Открываем на ТВ…'), () async {
                  final alt = ref.read(remoteProvider.notifier).altLink(tv.id);
                  if (alt != null) {
                    alt.launch(a.pkg);
                    return;
                  }
                  if (!await ref.read(adbServiceProvider).openApp(tv, a.pkg)) {
                    throw AdbException(tr('Не удалось открыть {0}', [a.label]));
                  }
                }),
              );
            },
          ),
        ),
      ]);

  Widget _castRow(TvDevice tv) => Column(children: [
        _section(tr('Трансляция с телефона')),
        if (Mirror.supported) ...[
          ValueListenableBuilder<bool>(
            valueListenable: Mirror.running,
            builder: (_, on, __) => SizedBox(
              width: double.infinity,
              height: 54,
              child: on
                  ? FilledButton.icon(
                      style: FilledButton.styleFrom(backgroundColor: AppColors.danger),
                      onPressed: () => _mirror(tv),
                      icon: const Icon(Icons.stop_screen_share_rounded),
                      label: Text(tr('Остановить повтор экрана')),
                    )
                  : FilledButton.icon(
                      onPressed: () => _mirror(tv),
                      icon: const Icon(Icons.screen_share_rounded),
                      label: Text(tr('Повтор экрана')),
                    ),
            ),
          ),
          const Gap(10),
        ],
        Row(children: [
          Expanded(child: _CastButton(icon: Icons.photo_rounded, label: tr('Фото'), onTap: () => _castPhoto(tv))),
          const Gap(10),
          Expanded(child: _CastButton(icon: Icons.movie_rounded, label: tr('Видео'), onTap: () => _castVideo(tv))),
          const Gap(10),
          Expanded(child: _CastButton(icon: Icons.link_rounded, label: tr('Ссылка'), onTap: () => _castLink(tv))),
        ]),
      ]);

  Widget _noTv() => Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(mainAxisSize: MainAxisSize.min, children: [
            Icon(Icons.settings_remote_rounded, size: 56, color: AppColors.fgMuted),
            const SizedBox(height: 16),
            Text(
              tr('Сначала выберите телевизор на вкладке «Очистка», и телефон станет его пультом.'),
              textAlign: TextAlign.center,
              style: TextStyle(color: AppColors.fgMid, height: 1.5),
            ),
          ]),
        ),
      );

  Widget _status(TvDevice tv, RemoteState rs) {
    final (color, text) = switch (rs.status) {
      RemoteStatus.idle => (AppColors.fgMuted, tr('Нажмите любую кнопку, чтобы подключиться')),
      RemoteStatus.connecting => (AppColors.warn, rs.message ?? tr('Подключаемся…')),
      RemoteStatus.ready => (AppColors.ok, rs.via != null ? tr('Подключено без отладки') : tr('Подключено')),
      RemoteStatus.error => (AppColors.danger, rs.message ?? tr('Нет связи')),
      RemoteStatus.needsPair => (AppColors.warn, tr('Отладка недоступна — можно подключиться без неё')),
    };
    final sw = TvBanner.canSwitch(ref);
    final card = Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Row(children: [
        Icon(Icons.tv_rounded, color: AppColors.accent),
        const Gap(12),
        Expanded(
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(tv.shortName.isEmpty ? tv.ipAddress : tv.shortName,
                style: AppFonts.syne(
                    fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.fg)),
            const Gap(2),
            AnimatedSwitcher(
              duration: const Duration(milliseconds: 200),
              child: Text(text,
                  key: ValueKey(text),
                  style: TextStyle(fontSize: 12, color: color)),
            ),
          ]),
        ),
        AnimatedContainer(
          duration: const Duration(milliseconds: 250),
          width: 10,
          height: 10,
          decoration: BoxDecoration(color: color, shape: BoxShape.circle),
        ),
        // several TVs: tap the card to send the keys to another one
        if (sw) ...[const Gap(10), Icon(Icons.unfold_more_rounded, color: AppColors.fgMid)],
      ]),
    );
    return Material(
      color: AppColors.bgCard,
      borderRadius: BorderRadius.circular(16),
      clipBehavior: Clip.antiAlias,
      child: InkWell(onTap: sw ? () => TvBanner.pick(context, ref) : null, child: card),
    );
  }

  Widget _textInput(TvDevice tv) => Row(children: [
        Expanded(
          child: TextField(
            controller: _text,
            textInputAction: TextInputAction.send,
            onSubmitted: (_) => _sendText(tv),
            style: TextStyle(color: AppColors.fg),
            decoration: InputDecoration(
              hintText: _listening ? tr('Говорите…') : tr('Текст или поиск на ТВ'),
              suffixIcon: IconButton(
                tooltip: tr('Сказать голосом'),
                onPressed: () => _voice(tv),
                icon: Icon(_listening ? Icons.mic_rounded : Icons.mic_none_rounded,
                    color: _listening ? AppColors.accent : AppColors.fgMid),
              ),
              hintStyle: TextStyle(color: AppColors.fgMuted),
              filled: true,
              fillColor: AppColors.bgCard,
              contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(14),
                borderSide: BorderSide(color: AppColors.cardBd),
              ),
              enabledBorder: OutlineInputBorder(
                borderRadius: BorderRadius.circular(14),
                borderSide: BorderSide(color: AppColors.cardBd),
              ),
            ),
          ),
        ),
        const Gap(8),
        SizedBox(
          height: 50,
          child: IconButton.filledTonal(
            tooltip: tr('Поиск на ТВ'),
            onPressed: () => _search(tv),
            icon: const Icon(Icons.search_rounded),
          ),
        ),
        const Gap(8),
        SizedBox(
          height: 50,
          child: FilledButton(
            onPressed: _sending ? null : () => _sendText(tv),
            style: FilledButton.styleFrom(padding: const EdgeInsets.symmetric(horizontal: 16)),
            child: _sending
                ? const SizedBox(
                    width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                : const Icon(Icons.send_rounded),
          ),
        ),
      ]);
}

class _DPad extends StatelessWidget {
  final ValueChanged<int> onKey;
  const _DPad({required this.onKey});

  @override
  Widget build(BuildContext context) {
    Widget arrow(IconData icon, int code) => Pressable(
          onTap: () => onKey(code),
          child: SizedBox(
            width: 72,
            height: 72,
            child: Icon(icon, size: 40, color: AppColors.fg),
          ),
        );

    return Container(
      width: 250,
      height: 250,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: AppColors.bgCard,
        border: Border.all(color: AppColors.cardBd),
        boxShadow: const [
          BoxShadow(color: Color(0x55000000), blurRadius: 30, offset: Offset(0, 12)),
        ],
      ),
      child: Stack(alignment: Alignment.center, children: [
        Align(alignment: Alignment.topCenter, child: arrow(Icons.keyboard_arrow_up_rounded, Keys.up)),
        Align(alignment: Alignment.bottomCenter, child: arrow(Icons.keyboard_arrow_down_rounded, Keys.down)),
        Align(alignment: Alignment.centerLeft, child: arrow(Icons.keyboard_arrow_left_rounded, Keys.left)),
        Align(alignment: Alignment.centerRight, child: arrow(Icons.keyboard_arrow_right_rounded, Keys.right)),
        Pressable(
          onTap: () => onKey(Keys.ok),
          child: Container(
            width: 92,
            height: 92,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: AppColors.accent,
              boxShadow: [
                BoxShadow(
                    color: AppColors.accent.withValues(alpha: .35),
                    blurRadius: 24,
                    offset: const Offset(0, 6)),
              ],
            ),
            alignment: Alignment.center,
            child: Text('OK',
                style: AppFonts.syne(
                    fontSize: 22, fontWeight: FontWeight.w800, color: AppColors.bg)),
          ),
        ),
      ]),
    );
  }
}

class _RoundButton extends StatelessWidget {
  final IconData icon;
  final String label;
  final VoidCallback onTap;
  final Color? color;
  final bool small;
  const _RoundButton({required this.icon, required this.label, required this.onTap, this.color, this.small = false});

  @override
  Widget build(BuildContext context) {
    return Pressable(
      onTap: onTap,
      child: Column(mainAxisSize: MainAxisSize.min, children: [
        Container(
          width: small ? 48 : 58,
          height: small ? 48 : 58,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: AppColors.bgCard,
            border: Border.all(color: AppColors.cardBd),
          ),
          child: Icon(icon, color: color ?? AppColors.fg),
        ),
        if (label.isNotEmpty) ...[
          const Gap(6),
          Text(label, style: TextStyle(fontSize: 11, color: AppColors.fgMid)),
        ],
      ]),
    );
  }
}

class _CastButton extends StatelessWidget {
  final IconData icon;
  final String label;
  final VoidCallback onTap;
  const _CastButton({required this.icon, required this.label, required this.onTap});

  @override
  Widget build(BuildContext context) => Pressable(
        onTap: onTap,
        child: Container(
          height: 74,
          decoration: BoxDecoration(
            color: AppColors.bgCard,
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: AppColors.cardBd),
          ),
          child: Column(mainAxisAlignment: MainAxisAlignment.center, children: [
            Icon(icon, color: AppColors.accent),
            const Gap(6),
            Text(label, style: TextStyle(fontSize: 12.5, color: AppColors.fg)),
          ]),
        ),
      );
}

/// Touchpad: a swipe moves the focus (longer swipes, more steps), a tap is OK, a long
/// press is a long OK (the TV's «options» on a tile).
class _TouchPad extends StatefulWidget {
  final ValueChanged<int> onKey;
  final VoidCallback onLongOk;
  const _TouchPad({required this.onKey, required this.onLongOk});

  @override
  State<_TouchPad> createState() => _TouchPadState();
}

class _TouchPadState extends State<_TouchPad> {
  static const _step = 48.0; // finger travel per key press
  static const _slop = 12.0; // less than this is a tap, not a swipe
  Offset _acc = Offset.zero;
  Offset? _dot;
  int? _pointer;
  Offset _start = Offset.zero;
  bool _moved = false, _longDone = false;
  Timer? _long;

  @override
  void dispose() {
    _long?.cancel();
    super.dispose();
  }

  void _move(Offset d) {
    _acc += d;
    while (_acc.dx.abs() >= _step || _acc.dy.abs() >= _step) {
      if (_acc.dx.abs() >= _acc.dy.abs()) {
        final right = _acc.dx > 0;
        widget.onKey(right ? Keys.right : Keys.left);
        _acc = Offset(_acc.dx + (right ? -_step : _step), 0);
      } else {
        final down = _acc.dy > 0;
        widget.onKey(down ? Keys.down : Keys.up);
        _acc = Offset(0, _acc.dy + (down ? -_step : _step));
      }
      HapticFeedback.selectionClick();
    }
  }

  void _down(PointerDownEvent e) {
    if (_pointer != null) return; // one finger
    _pointer = e.pointer;
    _start = e.localPosition;
    _acc = Offset.zero;
    _moved = false;
    _longDone = false;
    _long?.cancel();
    _long = Timer(const Duration(milliseconds: 550), () {
      if (_moved || _pointer == null) return;
      _longDone = true;
      HapticFeedback.mediumImpact();
      widget.onLongOk();
    });
    setState(() => _dot = e.localPosition);
  }

  void _update(PointerMoveEvent e) {
    if (e.pointer != _pointer) return;
    if (!_moved && (e.localPosition - _start).distance > _slop) {
      _moved = true;
      _long?.cancel();
    }
    if (_moved) _move(e.delta);
    setState(() => _dot = e.localPosition);
  }

  void _up(PointerEvent e, {bool cancel = false}) {
    if (e.pointer != _pointer) return;
    _pointer = null;
    _long?.cancel();
    if (!cancel && !_moved && !_longDone) {
      HapticFeedback.lightImpact();
      widget.onKey(Keys.ok);
    }
    setState(() => _dot = null);
  }

  /// Raw pointer events plus an eager recognizer: the pad takes the finger at once, so the
  /// page around it no longer scrolls up and down when the remote is taller than the screen.
  @override
  Widget build(BuildContext context) => RawGestureDetector(
        gestures: {
          EagerGestureRecognizer: GestureRecognizerFactoryWithHandlers<EagerGestureRecognizer>(
            () => EagerGestureRecognizer(),
            (_) {},
          ),
        },
        child: Listener(
          onPointerDown: _down,
          onPointerMove: _update,
          onPointerUp: _up,
          onPointerCancel: (e) => _up(e, cancel: true),
        child: Container(
          height: 250,
          width: double.infinity,
          decoration: BoxDecoration(
            color: AppColors.bgCard,
            borderRadius: BorderRadius.circular(28),
            border: Border.all(color: AppColors.cardBd),
          ),
          child: Stack(children: [
            Center(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Text(tr('Проведите пальцем — стрелки, коснитесь — ОК'),
                    textAlign: TextAlign.center, style: TextStyle(fontSize: 13, color: AppColors.fgMuted)),
              ),
            ),
            if (_dot != null)
              Positioned(
                left: _dot!.dx - 22,
                top: _dot!.dy - 22,
                child: Container(
                  width: 44,
                  height: 44,
                  decoration: BoxDecoration(shape: BoxShape.circle, color: AppColors.accent.withValues(alpha: .35)),
                ),
              ),
          ]),
        ),
        ),
      );
}

/// Volume / channels: a tall pill with + and − (or ▲ ▼); holding repeats, like a real remote.
class _Rocker extends StatefulWidget {
  final String label;
  final IconData up, down;
  final VoidCallback onUp, onDown;
  const _Rocker({required this.label, required this.up, required this.down, required this.onUp, required this.onDown});

  @override
  State<_Rocker> createState() => _RockerState();
}

class _RockerState extends State<_Rocker> {
  Timer? _hold;

  @override
  void dispose() {
    _hold?.cancel();
    super.dispose();
  }

  void _press(VoidCallback f) {
    // 1.3.307: a real tick, and one per step while held. The «selection click» is silent on
    // many phones (hakxer, Xiaomi: «нет вибрации на громкость и смену каналов»).
    HapticFeedback.lightImpact();
    f();
    _hold?.cancel();
    _hold = Timer(const Duration(milliseconds: 450), () {
      _hold = Timer.periodic(const Duration(milliseconds: 140), (_) {
        HapticFeedback.lightImpact(); // 1.3.308: the same tick as the first press (hakxer)
        f();
      });
    });
  }

  void _release() {
    _hold?.cancel();
    _hold = null;
  }

  Widget _half(IconData icon, VoidCallback f) => Listener(
        onPointerDown: (_) => _press(f),
        onPointerUp: (_) => _release(),
        onPointerCancel: (_) => _release(),
        child: SizedBox(width: 64, height: 58, child: Icon(icon, color: AppColors.fg, size: 26)),
      );

  @override
  Widget build(BuildContext context) => Container(
        width: 64,
        decoration: BoxDecoration(
          color: AppColors.bgCard,
          borderRadius: BorderRadius.circular(32),
          border: Border.all(color: AppColors.cardBd),
        ),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          _half(widget.up, widget.onUp),
          Text(widget.label,
              style: TextStyle(fontSize: 11, fontWeight: FontWeight.w700, letterSpacing: 1, color: AppColors.fgMid)),
          _half(widget.down, widget.onDown),
        ]),
      );
}

/// The virtual mouse's own connection to the TV (launcher 0.77+, Android 7+): the launcher
/// listens on the TV's loopback, an ADB «tcp:» stream reaches it. Moves are gathered and sent
/// every frame, in units of a 1920-wide screen.
class _MouseLink {
  _MouseLink(this._ensure, this._input) : _lan = null;

  /// 1.3.158: the pointer through the launcher's Wi-Fi remote (no ADB): lines go over [a].
  _MouseLink.alt(AltLink a)
      : _lan = a,
        _ensure = _noEnsure,
        _input = _noInput;
  static Future<void> _noEnsure(AdbClient _) async {}
  static void _noInput(String _) {}
  final AltLink? _lan;
  final Future<void> Function(AdbClient) _ensure;

  /// Runs `input …` on the TV (over the remote's own connection).
  final void Function(String) _input;
  AdbClient? _c;
  StreamSubscription<Uint8List>? _back;

  /// The pointer without the Home-key service: every touch is an `input` over ADB, slow.
  bool isPlain = false;
  String _rest = '';

  /// 1.3.96: the TV dropped the pointer (its service was switched off by the firmware): connect
  /// again, a few times, and it comes back as the plain pointer.
  TvDevice? _tv;
  bool _closing = false;

  /// 1.3.139: connecting again gave up (the network was gone for over a minute).
  void Function(String error)? onLost;
  int _retries = 0;
  DateTime _openedAt = DateTime.now();
  AdbStream? _s;
  double _dx = 0, _dy = 0;
  Timer? _flush;

  /// Null when ready, else what to tell the owner.
  Future<String?> open(TvDevice tv) async {
    _tv = tv;
    _closing = false;
    final lan = _lan;
    if (lan != null) {
      if (!lan.isOpen) return _noLink;
      if (!lan.canMouse) {
        return lan.kind == AltKind.lan
            ? tr('Мышь работает, когда включена служба «TVCleanzer: кнопка Домой». Включите её в настройках ТВ: Специальные возможности.')
            : tr('Без отладки мышь работает через лаунчер TVCleanzer 1.40 или новее.');
      }
      return null;
    }
    try {
      final c = AdbClient.open(host: tv.ipAddress, port: tv.port);
      _c = c;
      await c.connect();
      const start = 'am broadcast -n com.tvcleanzer.launcher/.ConfigReceiver '
          '-a com.tvcleanzer.launcher.APPLY --ez mouse true 2>&1';
      var out = await c.shell(start);
      if (out.contains('result=2') || out.contains('result=3')) {
        // no running Home-key service: the plain pointer first (1.3.99: switching the service on
        // made a be311 box kill the launcher again and again), the service only if that can't be
        await c.shell('appops set com.tvcleanzer.launcher SYSTEM_ALERT_WINDOW allow 2>&1');
        out = await c.shell(start);
        if (out.contains('result=2')) {
          await _ensure(c);
          out = await c.shell(start);
        }
      }
      final plain = out.contains('result=5');
      isPlain = plain;
      if (!out.contains('result=1') && !plain) {
        AppLog.error('mouse', out.trim());
        _shut();
        if (out.contains('result=2') || out.contains('result=3')) {
          return tr('Мышь работает, когда включена служба «TVCleanzer: кнопка Домой». Включите её в настройках ТВ: Специальные возможности.');
        }
        if (out.contains('result=4')) return tr('Не получилось подключить мышь. Попробуйте ещё раз.');
        return tr('Обновите лаунчер на ТВ: мышь есть в новой версии.');
      }
      await Future<void>.delayed(const Duration(milliseconds: 250));
      final s = _s = await c.openStream('tcp:47291');
      _openedAt = DateTime.now();
      if (_closing) {
        close();
        return null;
      }
      AppLog.error('mouse', plain ? 'plain pointer' : 'service pointer');
      {
        // touches come back from the TV in the plain mode: «t x y», «p x y» (long),
        // «w x1 y1 x2 y2» (drag); the end of the stream means the TV dropped the pointer
        _back = s.data.listen((b) {
          _rest += utf8.decode(b, allowMalformed: true);
          while (_rest.contains('\n')) {
            final i = _rest.indexOf('\n');
            final l = _rest.substring(0, i).trim().split(' ');
            _rest = _rest.substring(i + 1);
            // 1.3.127: «i …» — the TV telling how the taps go, for the «?» report (a TCL's own log
            // came empty)
            if (l.isNotEmpty && l[0] == 'i') AppLog.error('mouse TV', l.skip(1).join(' '));
            if (l.length >= 3 && l[0] == 't') _input('tap ${l[1]} ${l[2]}');
            if (l.length >= 2 && l[0] == 'k') _input('keyevent ${l[1]}');
            if (l.length >= 2 && l[0] == 'K') _input('keyevent --longpress ${l[1]}');
            if (l.length >= 3 && l[0] == 'p') _input('swipe ${l[1]} ${l[2]} ${l[1]} ${l[2]} 700');
            if (l.length >= 5 && l[0] == 'w') _input('swipe ${l[1]} ${l[2]} ${l[3]} ${l[4]} 250');
          }
        }, onError: (_) {}, onDone: _dropped);
      }
      return null;
    } catch (e) {
      AppLog.error('mouse', e);
      _shut();
      return _noLink;
    }
  }

  static String get _noLink => tr('Не получилось подключить мышь. Попробуйте ещё раз.');

  Future<void> _dropped() async {
    if (_closing || _tv == null) return;
    if (DateTime.now().difference(_openedAt) > const Duration(seconds: 20)) _retries = 0;
    if (_retries++ >= 3) {
      onLost?.call(_noLink);
      return;
    }
    AppLog.error('mouse', 'dropped by the TV, connecting again');
    _back = null;
    _s = null;
    try {
      _c?.close();
    } catch (_) {}
    _c = null;
    // 1.3.139: MiTV-MSSP3 + Galaxy S21: the phone's Wi-Fi blinked (errno 103), then the TV did not
    // answer on 5555 for a while, and the one try left a pad that did nothing. Now it keeps trying
    // for about a minute, then says so.
    String? err;
    for (var i = 0; i < 6; i++) {
      await Future<void>.delayed(Duration(milliseconds: i == 0 ? 400 : 2000 * i));
      if (_closing) return;
      err = await open(_tv!);
      if (err == null || _closing) return;
      if (err != _noLink) break; // the TV answered with a reason: trying again changes nothing
    }
    AppLog.error('mouse', 'gave up connecting again');
    onLost?.call(err ?? _noLink);
  }

  void move(double dx, double dy) {
    _dx += dx;
    _dy += dy;
    _flush ??= Timer(const Duration(milliseconds: 16), _send);
  }

  /// A move still on its way to the TV: the next one gathers everything moved meanwhile
  /// (1.3.118: no pile of lines waiting behind a slow network).
  bool _moving = false;

  void _send() {
    _flush = null;
    if (_moving) return;
    if (_dx.abs() < .5 && _dy.abs() < .5) return;
    final lan = _lan;
    if (lan != null) {
      final l = 'm ${_dx.toStringAsFixed(1)} ${_dy.toStringAsFixed(1)}';
      _dx = 0;
      _dy = 0;
      try {
        lan.mouse(l);
      } catch (_) {}
      return;
    }
    final s = _s;
    if (s == null || s.isClosed) return;
    final l = 'm ${_dx.toStringAsFixed(1)} ${_dy.toStringAsFixed(1)}';
    _dx = 0;
    _dy = 0;
    _moving = true;
    s.write(utf8.encode('$l\n')).catchError((_) {}).whenComplete(() {
      _moving = false;
      if (_dx.abs() >= .5 || _dy.abs() >= .5) _flush ??= Timer(Duration.zero, _send);
    });
  }

  void send(String line) {
    final lan = _lan;
    if (lan != null) {
      if (line == 'q') return; // the Wi-Fi remote stays: it carries the keys too
      try {
        lan.mouse(line);
      } catch (_) {}
      return;
    }
    final s = _s;
    if (s == null || s.isClosed) return;
    s.write(utf8.encode('$line\n')).catchError((_) {});
  }

  void close() {
    _closing = true;
    _shut();
  }

  /// Lets go of the connection; a link closed by the owner ([close]) never connects again.
  void _shut() {
    _back?.cancel();
    _back = null;
    _flush?.cancel();
    _flush = null;
    try {
      send('q');
    } catch (_) {}
    _s?.close();
    _c?.close();
    _s = null;
    _c = null;
  }
}

/// While the mouse connects, or why it could not.
class _MouseState extends StatelessWidget {
  final bool busy;
  final String? error;
  final VoidCallback onRetry;
  final VoidCallback? onPair;
  const _MouseState({required this.busy, required this.error, required this.onRetry, this.onPair});

  @override
  Widget build(BuildContext context) => Container(
        height: 280,
        width: double.infinity,
        padding: const EdgeInsets.all(24),
        decoration: BoxDecoration(
          color: AppColors.bgCard,
          borderRadius: BorderRadius.circular(28),
          border: Border.all(color: AppColors.cardBd),
        ),
        child: Center(
          child: busy || error == null
              ? Column(mainAxisSize: MainAxisSize.min, children: [
                  const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2)),
                  const Gap(12),
                  Text(tr('Подключаем мышь…'), style: TextStyle(fontSize: 13, color: AppColors.fgMuted)),
                ])
              : Column(mainAxisSize: MainAxisSize.min, children: [
                  Text(error!, textAlign: TextAlign.center, style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
                  const Gap(12),
                  if (onPair != null) ...[
                    FilledButton.icon(
                      onPressed: onPair,
                      icon: const Icon(Icons.mouse_rounded),
                      label: Text(tr('Подключить мышь через лаунчер')),
                    ),
                    const Gap(4),
                  ],
                  TextButton(onPressed: onRetry, child: Text(tr('Повторить'))),
                ]),
        ),
      );
}

/// The mouse pad: one finger moves the pointer (faster swipes go further), a tap clicks, a
/// long press is a long touch, two fingers scroll the page.
class _MousePad extends StatefulWidget {
  final _MouseLink link;
  const _MousePad({required this.link});

  @override
  State<_MousePad> createState() => _MousePadState();
}

class _MousePadState extends State<_MousePad> {
  final Map<int, Offset> _p = {};
  Offset _start = Offset.zero;
  DateTime _downAt = DateTime.now();
  bool _moved = false, _longDone = false, _two = false;
  Timer? _long, _scrollTick;
  Offset _scroll = Offset.zero;
  bool _scrolling = false;
  // 1.3.331 «Аэромышь»: the pointer follows the phone's gyroscope while a finger rests on the pad
  // (a subscriber: «аэромышь с гироскопом»). Only while held: no drift when the phone lies down.
  static bool _airOn = false;
  StreamSubscription<GyroscopeEvent>? _gyro;
  DateTime? _gyroAt;
  bool _noGyro = false;

  @override
  void initState() {
    super.initState();
    if (_airOn) _startGyro();
  }

  @override
  void dispose() {
    _long?.cancel();
    _scrollTick?.cancel();
    _gyro?.cancel();
    super.dispose();
  }

  void _startGyro() {
    _gyro?.cancel();
    _gyroAt = null;
    _gyro = gyroscopeEventStream(samplingPeriod: SensorInterval.gameInterval).listen((g) {
      final now = DateTime.now();
      final last = _gyroAt;
      _gyroAt = now;
      if (last == null || _p.isEmpty || _two) return;
      final dt = now.difference(last).inMicroseconds / 1e6;
      if (dt <= 0 || dt > 0.1) return;
      // rad/s → pixels: turning the phone left/right (around its z, held pointing at the TV)
      // moves across, tilting its top up/down (around x) moves up and down; a small dead zone
      // keeps a steady hand still, faster turns go further
      double ax = -g.z, ay = -g.x;
      if (ax.abs() < 0.03) ax = 0;
      if (ay.abs() < 0.03) ay = 0;
      if (ax == 0 && ay == 0) return;
      final speed = Offset(ax, ay).distance;
      final k = 900.0 * (1.0 + speed * 0.6).clamp(1.0, 3.0);
      widget.link.move(ax * dt * k, ay * dt * k);
      if (!_moved && speed > 0.4) {
        _moved = true; // a turn while holding is not a long press
        _long?.cancel();
      }
    }, onError: (_) {
      if (!mounted) return;
      _gyro?.cancel();
      _gyro = null;
      setState(() {
        _airOn = false;
        _noGyro = true;
      });
    }, cancelOnError: true);
  }

  void _setAir(bool on) {
    setState(() => _airOn = on);
    if (on) {
      _startGyro();
    } else {
      _gyro?.cancel();
      _gyro = null;
    }
  }

  void _down(PointerDownEvent e) {
    _p[e.pointer] = e.localPosition;
    if (_p.length == 1) {
      _start = e.localPosition;
      _downAt = DateTime.now();
      _moved = false;
      _longDone = false;
      _two = false;
      _long?.cancel();
      _long = Timer(const Duration(milliseconds: 550), () {
        if (_moved || _p.length != 1) return;
        _longDone = true;
        HapticFeedback.mediumImpact();
        widget.link.send('l');
      });
    } else {
      _two = true;
      _long?.cancel();
    }
  }

  void _move(PointerMoveEvent e) {
    if (!_p.containsKey(e.pointer)) return;
    _p[e.pointer] = e.localPosition;
    if (!_moved && (e.localPosition - _start).distance > 8) {
      _moved = true;
      _long?.cancel();
    }
    if (!_moved) return;
    if (_p.length >= 2) {
      // two fingers: drag the page; sent in pieces (each one a short drag on the TV)
      _scroll += e.delta / _p.length.toDouble();
      // 1.3.124: with the service the TV keeps one finger down and moves it with every piece,
      // so short pieces scroll smoothly («прокрутку по плавнее»); the plain pointer's pieces are
      // `input swipe`s over ADB, slow — fewer, bigger ones there
      _scrollTick ??= Timer(Duration(milliseconds: widget.link.isPlain ? 220 : 60), () {
        _scrollTick = null;
        _flushScroll();
      });
      return;
    }
    if (_two) return; // the second finger just left: no jump
    if (_airOn && _gyro != null) return; // the phone moves the pointer, the finger only holds
    final v = e.delta.distance;
    final k = (2.0 + v * 0.18).clamp(2.0, 7.0);
    widget.link.move(e.delta.dx * k, e.delta.dy * k);
  }

  /// 1.3.125: with the service a bit further than before (3.6, it was 3.2 — «туго»), and the
  /// TV lets the page glide on when the fingers leave.
  void _flushScroll() {
    final d = _scroll * (widget.link.isPlain ? 3.2 : 3.6);
    _scroll = Offset.zero;
    if (d.distance > 2) {
      widget.link.send('s ${d.dx.toStringAsFixed(0)} ${d.dy.toStringAsFixed(0)}');
      _scrolling = true;
    }
  }

  void _up(PointerEvent e) {
    if (!_p.containsKey(e.pointer)) return;
    _p.remove(e.pointer);
    if (_scrolling && _p.length < 2) {
      // the scroll is over: what is left, then the word for the TV to lift its finger
      _scrollTick?.cancel();
      _scrollTick = null;
      _flushScroll();
      _scrolling = false;
      widget.link.send('e');
    }
    if (_p.isNotEmpty) return;
    _long?.cancel();
    final quick = DateTime.now().difference(_downAt) < const Duration(milliseconds: 350);
    if (!_moved && !_longDone && !_two && quick) {
      HapticFeedback.lightImpact();
      widget.link.send('c');
    }
  }

  @override
  Widget build(BuildContext context) => Column(mainAxisSize: MainAxisSize.min, children: [
        Material(
          type: MaterialType.transparency,
          child: SwitchListTile(
            contentPadding: const EdgeInsets.symmetric(horizontal: 4),
            dense: true,
            value: _airOn,
            activeThumbColor: AppColors.accent,
            secondary: Icon(Icons.open_with_rounded, color: AppColors.fgMuted),
            title: Text(tr('Аэромышь'), style: TextStyle(color: AppColors.fg, fontSize: 14)),
            subtitle: Text(_noGyro ? tr('В телефоне нет гироскопа') : tr('Курсор следует за наклоном телефона'),
                style: TextStyle(color: _noGyro ? AppColors.warn : AppColors.fgMuted, fontSize: 12)),
            onChanged: _noGyro ? null : _setAir,
          ),
        ),
        const Gap(6),
        _pad(),
      ]);

  Widget _pad() => RawGestureDetector(
        gestures: {
          EagerGestureRecognizer: GestureRecognizerFactoryWithHandlers<EagerGestureRecognizer>(
            () => EagerGestureRecognizer(),
            (_) {},
          ),
        },
        child: Listener(
          onPointerDown: _down,
          onPointerMove: _move,
          onPointerUp: _up,
          onPointerCancel: _up,
          child: Container(
            height: 280,
            width: double.infinity,
            decoration: BoxDecoration(
              color: AppColors.bgCard,
              borderRadius: BorderRadius.circular(28),
              border: Border.all(color: AppColors.cardBd),
            ),
            child: Center(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Column(mainAxisSize: MainAxisSize.min, children: [
                  Icon(_airOn ? Icons.open_with_rounded : Icons.mouse_rounded, color: AppColors.fgMuted),
                  const Gap(8),
                  Text(_airOn
                      ? tr('Держите палец на панели и водите телефоном — курсор следует за ним. Коснитесь — клик.')
                      : tr('Водите пальцем — курсор, коснитесь — клик, двумя пальцами — прокрутка'),
                      textAlign: TextAlign.center, style: TextStyle(fontSize: 13, color: AppColors.fgMuted)),
                ]),
              ),
            ),
          ),
        ),
      );
}
