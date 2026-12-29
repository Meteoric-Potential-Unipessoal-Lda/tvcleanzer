// 1.3.248: voice commands, phase 1 — what the phone heard becomes one TV action.
// Everything is decided here on the phone, offline: no server, no AI. Russian phrases;
// anything that is not a command is offered as a search on the TV.

import '../models/tv_device.dart';

enum VoiceKind {
  openApp, volUp, volDown, volSet, mute, power, sleep, sleepCancel, hdmi, source,
  home, back, playPause, next, prev, forward, rewind, chUp, chDown, settings, search, unknown,
  // 1.3.292: the remote's own keys by voice, and live TV
  ok, up, down, left, right, tv,
  // 1.3.292: a question for the TV's assistant («какая завтра погода»), not a film to look for
  ask,
}

class VoiceCommand {
  final VoiceKind kind;
  final String heard;
  final int n;          // steps / level / minutes / input number
  final TvApp? app;     // openApp
  final String query;   // search
  const VoiceCommand(this.kind, this.heard, {this.n = 0, this.app, this.query = ''});
}

class VoiceCommands {
  /// Lower case, ё → е, no punctuation, single spaces.
  static String norm(String s) => s
      .toLowerCase()
      .replaceAll('ё', 'е')
      .replaceAll(RegExp(r'[^\p{L}\p{N} ]+', unicode: true), ' ')
      .replaceAll(RegExp(r'\s+'), ' ')
      .trim();

  static const _units = {
    'ноль': 0, 'один': 1, 'одну': 1, 'одна': 1, 'раз': 1, 'два': 2, 'две': 2, 'три': 3, 'четыре': 4,
    'пять': 5, 'шесть': 6, 'семь': 7, 'восемь': 8, 'девять': 9, 'десять': 10, 'одиннадцать': 11,
    'двенадцать': 12, 'тринадцать': 13, 'четырнадцать': 14, 'пятнадцать': 15, 'шестнадцать': 16,
    'семнадцать': 17, 'восемнадцать': 18, 'девятнадцать': 19,
  };
  static const _tens = {
    'двадцать': 20, 'тридцать': 30, 'сорок': 40, 'пятьдесят': 50, 'шестьдесят': 60,
    'семьдесят': 70, 'восемьдесят': 80, 'девяносто': 90, 'сто': 100,
  };

  /// Digits and number words become digits: «двадцать пять» → «25».
  static String numbers(String s) {
    final w = s.split(' ');
    final out = <String>[];
    for (var i = 0; i < w.length; i++) {
      final t = _tens[w[i]];
      if (t != null) {
        final u = i + 1 < w.length ? _units[w[i + 1]] : null;
        if (u != null && u < 10 && t < 100) {
          out.add('${t + u}');
          i++;
        } else {
          out.add('$t');
        }
      } else if (_units.containsKey(w[i]) && w[i] != 'раз') {
        out.add('${_units[w[i]]}');
      } else {
        out.add(w[i]);
      }
    }
    return out.join(' ');
  }

  static int? _num(String s) {
    final m = RegExp(r'\d+').firstMatch(s);
    return m == null ? null : int.tryParse(m.group(0)!);
  }

  static bool _has(String s, List<String> words) => words.any((w) => RegExp('(^| )$w').hasMatch(s));

  /// Minutes in «через час», «через 30 минут», «через полтора часа», «через 2 часа».
  static int? _minutes(String s) {
    if (s.contains('полчаса')) return 30;
    if (s.contains('полтора')) return 90;
    final n = _num(s);
    if (RegExp(r'(^| )час').hasMatch(s)) return (n ?? 1) * 60;
    if (n != null && s.contains('мин')) return n;
    return n;
  }

  static VoiceCommand parse(String heard, List<TvApp> apps) {
    final s = numbers(norm(heard));
    VoiceCommand c(VoiceKind k, {int n = 0, TvApp? app, String q = ''}) =>
        VoiceCommand(k, heard, n: n, app: app, query: q);
    if (s.isEmpty) return c(VoiceKind.unknown);

    // sleep timer
    if (_has(s, ['отмени', 'отключи', 'убери', 'сбрось']) && s.contains('таймер') || s.contains('не выключай')) {
      return c(VoiceKind.sleepCancel);
    }
    final off = _has(s, ['выключи', 'выключись', 'выключить', 'усни', 'спать', 'таймер']);
    if (off && (s.contains('через') || s.contains('таймер'))) {
      final m = _minutes(s);
      if (m != null && m > 0 && m <= 600) return c(VoiceKind.sleep, n: m);
    }

    // sound
    if (_has(s, ['без звука', 'выключи звук', 'отключи звук', 'убери звук', 'тишина', 'замолчи', 'включи звук', 'верни звук', 'звук включи'])) {
      return c(VoiceKind.mute);
    }
    final level = RegExp(r'громкост\S* (?:на )?(\d+)').firstMatch(s) ?? RegExp(r'(?:поставь|сделай) (?:на )?(\d+)').firstMatch(s);
    if (level != null && !_has(s, ['громче', 'тише'])) {
      final v = int.parse(level.group(1)!);
      if (v <= 100) return c(VoiceKind.volSet, n: v);
    }
    if (_has(s, ['громче', 'погромче', 'прибавь', 'увеличь громкость', 'добавь громкость', 'громкость выше', 'громкость больше'])) {
      return c(VoiceKind.volUp, n: (_num(s) ?? 3).clamp(1, 30).toInt());
    }
    if (_has(s, ['тише', 'потише', 'убавь', 'уменьши громкость', 'громкость ниже', 'громкость меньше'])) {
      return c(VoiceKind.volDown, n: (_num(s) ?? 3).clamp(1, 30).toInt());
    }

    // inputs
    final hdmi = RegExp(r'(hdmi|хдми|эйч ?ди ?(?:эм ?ай|ми ?ай)|аш ?ди ?(?:эм ?ай|ми ?ай)|ашдимиай|эйчдимиай|hd ?mi)\s*(\d)?').firstMatch(s);
    if (hdmi != null) {
      final n = int.tryParse(hdmi.group(2) ?? '') ?? _num(s) ?? 1;
      return c(VoiceKind.hdmi, n: n.clamp(1, 9).toInt());
    }
    if (_has(s, ['источник', 'смени вход', 'входы'])) return c(VoiceKind.source);

    // power (without a time: at once)
    if (_has(s, ['выключи телевизор', 'выключи тв', 'выключись', 'выключи телик', 'выключи телек', 'выключи экран'])) {
      return c(VoiceKind.power);
    }

    // navigation and playback
    if (_has(s, ['домой', 'на главный', 'главный экран', 'на главную', 'рабочий стол'])) return c(VoiceKind.home);
    if (_has(s, ['перемотай назад', 'отмотай'])) return c(VoiceKind.rewind);
    if (_has(s, ['перемотай', 'вперед'])) return c(VoiceKind.forward);
    if (s == 'назад' || _has(s, ['вернись', 'шаг назад'])) return c(VoiceKind.back);
    if (_has(s, ['пауза', 'стоп', 'останови', 'продолжи', 'продолжай', 'играй', 'воспроизвед', 'плей', 'поставь на паузу', 'сними с паузы'])) {
      return c(VoiceKind.playPause);
    }
    if (_has(s, ['следующ', 'дальше'])) return s.contains('канал') ? c(VoiceKind.chUp) : c(VoiceKind.next);
    if (_has(s, ['предыдущ'])) return s.contains('канал') ? c(VoiceKind.chDown) : c(VoiceKind.prev);
    if (s.contains('канал') && _has(s, ['выше', 'вверх', 'плюс'])) return c(VoiceKind.chUp);
    if (s.contains('канал') && _has(s, ['ниже', 'вниз', 'минус'])) return c(VoiceKind.chDown);
    if (_has(s, ['настройки телевизора', 'открой настройки', 'настройки'])) return c(VoiceKind.settings);

    // 1.3.292: the arrows, OK and live TV. «Нажми смотреть» and «переключи на ТВ» went to
    // YouTube's search as words to look for (TUVIO TD32FFBCV1, 14.12.2026).
    final arrow = _arrowRe.firstMatch(s);
    if (arrow != null) {
      final n = (int.tryParse(arrow.group(2) ?? '') ?? 1).clamp(1, 20).toInt();
      return c(switch (arrow.group(1)!) {
        'вверх' || 'наверх' => VoiceKind.up,
        'вниз' => VoiceKind.down,
        'влево' || 'налево' => VoiceKind.left,
        _ => VoiceKind.right,
      }, n: n);
    }
    if (_tvRe.hasMatch(s)) return c(VoiceKind.tv);
    final press = _pressRe.firstMatch(s);
    if (press != null) {
      // «нажми назад», «нажми паузу» are those keys; any other name is the button in focus:
      // a button cannot be found on the screen by its name, OK presses the one that is selected
      final what = press.group(1) ?? '';
      if (what.startsWith('назад')) return c(VoiceKind.back);
      if (what.startsWith('пауз') || what.startsWith('плей') || what.startsWith('стоп')) return c(VoiceKind.playPause);
      return c(VoiceKind.ok);
    }
    if (_okWords.contains(s)) return c(VoiceKind.ok);

    // 1.3.292: a question goes to the TV's assistant (MECOOL KM6: «какая завтра погода» was
    // searched for in YouTube)
    if (_askRe.hasMatch(s)) return c(VoiceKind.ask, q: heard.trim());

    // search: «найди…», «поищи…», «включи … на ютубе»
    // 1.3.259: what to look for keeps its words — «один дома», not «1 дома»
    final raw = norm(heard);
    final findRe = RegExp(r'^(?:найди|поищи|ищи|найти|поиск|покажи|хочу посмотреть|посмотреть)(?: мне)? (.+)$');
    final find = findRe.firstMatch(s);
    if (find != null) {
      final (fq, fApp) = _inApp((findRe.firstMatch(raw) ?? find).group(1)!, apps);
      return c(VoiceKind.search, q: fq, app: fApp);
    }

    // open an app: «открой кинопоиск», «запусти ютуб», «включи окко», or just its name
    final openRe = RegExp(r'^(?:открой|открыть|запусти|запустить|включи|включить|зайди в|перейди в|давай|хочу)(?: приложение)? (.+)$');
    final open = openRe.firstMatch(s);
    final name = open != null ? open.group(1)! : s;
    final app = matchApp(name, apps);
    if (app != null) return c(VoiceKind.openApp, app: app);
    // 1.3.252: anything else is something to watch — «Один дома 2» is searched for (a tester:
    // the TV's own voice search finds films inside the apps); «… на ютубе» searches there
    // 1.3.292: an order that was not understood is not a film to look for
    if (_orderRe.hasMatch(s)) return c(VoiceKind.unknown);
    // an app was named that is not on the TV: said so, not looked for in YouTube (kein2007, TCL:
    // «открыть приложение Яндекс» opened videos about how to open it)
    if (open != null && s.contains(' приложение ')) return c(VoiceKind.unknown);
    final openRaw = openRe.firstMatch(raw);
    final (q, where) = _inApp(openRaw != null ? openRaw.group(1)! : raw, apps);
    if (q.isNotEmpty) return c(VoiceKind.search, q: q, app: where);
    return c(VoiceKind.unknown);
  }

  static final _arrowRe = RegExp(
      r'^(?:нажми |жми |листай |иди |перейди |сдвинь )?(?:на )?(вверх|наверх|вниз|влево|налево|вправо|направо)(?: (?:на )?(\d+))?(?: раз\S*)?$');
  static final _tvRe = RegExp(
      r'^(?:(?:переключи(?:сь)?|перейди|вернись) на |включи |открой |покажи |запусти )?'
      r'(?:тв|телевизор|телевидение|эфир|каналы|телеканалы|тв каналы|телек|телик|кабельное|антенну)$');
  static final _pressRe = RegExp(r'^(?:нажми|нажать|жми|выбери|выбрать|кликни|тыкни)(?: на)?(?: кнопку)?(?: (.+))?$');
  static const _okWords = {'ок', 'окей', 'ok', 'энтер', 'enter', 'подтверди', 'смотреть', 'открыть', 'выбор'};
  static final _orderRe = RegExp(
      r'^(?:переключи|переключись|сделай|поставь|закрой|убери|смени|листай|прокрути|перейди|нажми|жми|выбери) ');

  static final _askRe = RegExp(
      r'(^| )(?:погод\S*|прогноз погоды|температура|градус\S*|курс (?:доллара|евро|валют\S*|биткоина|рубля|юаня))( |$)'
      r'|^(?:который час|сколько (?:времени|время|сейчас времени|будет|стоит|лет|градусов|дней)|какое (?:сегодня|завтра) число|какой (?:сегодня|завтра) день|что такое|кто такой|кто такая|кто такие|расскажи|скажи|переведи|когда (?:будет|начнется|наступит))( |$)');

  /// «один дома 2 в кинопоиске» → («один дома 2», Кинопоиск); no app named → (all, null).
  static (String, TvApp?) _inApp(String s, List<TvApp> apps) {
    final m = RegExp(r'^(.+?) (?:в|во|на|через) (.+)$').firstMatch(s);
    if (m != null) {
      final app = matchApp(m.group(2)!, apps) ??
          (RegExp(r'^(?:ютуб|ютюб|youtube)').hasMatch(m.group(2)!) ? _youtube(apps) : null);
      if (app != null) return (m.group(1)!.trim(), app);
    }
    return (_clean(s), null);
  }

  static TvApp? _youtube(List<TvApp> apps) {
    for (final a in apps) {
      if (a.pkg.contains('youtube') && !a.pkg.contains('kids') && !a.pkg.contains('music')) return a;
    }
    return null;
  }

  static String _clean(String q) => q.replaceFirst(RegExp(r' (?:на|в) (?:ютуб\S*|youtube)$'), '').trim();

  // ── apps by name ───────────────────────────────────────────────────────────────────────

  /// What people say for apps whose names are Latin (the recognizer writes Russian).
  static const _aliases = {
    'youtube': ['ютуб', 'ютюб', 'ю туб', 'ютьюб', 'ютубчик'],
    'netflix': ['нетфликс'],
    'okko': ['окко', 'око'],
    'ivi': ['иви', 'ив и'],
    'kion': ['кион'],
    'wink': ['винк'],
    'premier': ['премьер'],
    'start': ['старт'],
    'kinopoisk': ['кинопоиск', 'кино поиск'],
    'more.tv': ['море тв', 'мор тв', 'мортв'],
    'rutube': ['рутуб', 'рутюб'],
    'vk': ['вк', 'вконтакте', 'вк видео', 'в контакте'],
    'twitch': ['твич'],
    'spotify': ['спотифай'],
    'telegram': ['телеграм', 'телега', 'телеграмм'],
    'smotreshka': ['смотрешка'],
    'lime': ['лайм'],
    'amediateka': ['амедиатека'],
    'zona': ['зона'],
    'hdrezka': ['резка', 'рецка', 'hd резка'],
    'lampa': ['лампа'],
    'kodi': ['коди'],
    'vlc': ['влс', 'vlc'],
    'chrome': ['хром', 'гугл хром'],
    'browser': ['браузер'],
    'tvgram': ['телеграм'],
    'prime video': ['прайм', 'амазон'],
    'disney': ['дисней'],
    'iptv': ['айпитиви', 'ip тв', 'iptv'],
    'tiktok': ['тикток', 'тик ток'],
    'yandex': ['яндекс'],
    'tvcleanzer': ['тв клинзер', 'клинзер'],
  };

  static const _lat = {
    'а': 'a', 'б': 'b', 'в': 'v', 'г': 'g', 'д': 'd', 'е': 'e', 'ж': 'zh', 'з': 'z', 'и': 'i', 'й': 'y',
    'к': 'k', 'л': 'l', 'м': 'm', 'н': 'n', 'о': 'o', 'п': 'p', 'р': 'r', 'с': 's', 'т': 't', 'у': 'u',
    'ф': 'f', 'х': 'h', 'ц': 'ts', 'ч': 'ch', 'ш': 'sh', 'щ': 'sch', 'ъ': '', 'ы': 'y', 'ь': '', 'э': 'e',
    'ю': 'yu', 'я': 'ya',
  };

  static String latin(String s) => s.split('').map((ch) => _lat[ch] ?? ch).join();

  static const _noise = {'tv', 'тв', 'hd', 'android', 'андроид', 'for', 'app', 'приложение', 'smart'};

  /// The label without «TV», «HD», «for Android TV»: «Кинопоиск HD» is said «кинопоиск».
  static String _labelKey(String label) =>
      norm(label).split(' ').where((w) => !_noise.contains(w)).join(' ').trim();

  /// The app the owner named, or null. Exact names first, then aliases, then a close spelling.
  static TvApp? matchApp(String said, List<TvApp> apps) {
    final q = norm(said).replaceFirst(RegExp(r'^(?:в |на )'), '');
    if (q.isEmpty) return null;
    final open = apps.where((a) => a.launchable).toList();
    final qLat = latin(q).replaceAll(' ', '');
    TvApp? best;
    var bestScore = 0.0;
    for (final a in open) {
      final label = norm(a.label);
      final key = _labelKey(a.label);
      final pkg = a.pkg.toLowerCase();
      var score = 0.0;
      if (label == q || key == q) {
        score = 1.0;
      } else if (key.isNotEmpty && (q == key || (key.length >= 3 && q.startsWith('$key ')) || (q.length >= 4 && key.startsWith(q)))) {
        score = 0.9;
      } else {
        for (final e in _aliases.entries) {
          if ((label.contains(e.key) || pkg.contains(e.key.replaceAll(' ', ''))) &&
              e.value.any((v) => q == v || q.startsWith('$v ') || q.endsWith(' $v') ||
                  (v.length >= 4 && q.startsWith(v) && q.length - v.length <= 2))) {
            score = 0.85;
            break;
          }
        }
        if (score == 0) {
          // 1.3.281: one word of a longer name («Lampa» in «Lampa — фильмы», «Тиви» …)
          for (final w in key.split(' ')) {
            if (w.length >= 4 && (w == q || latin(w) == qLat)) { score = 0.88; break; }
          }
        }
        if (score == 0) {
          final lLat = latin(key).replaceAll(' ', '');
          if (lLat.length >= 3 && qLat.length >= 3) {
            final d = _lev(qLat, lLat);
            final r = 1 - d / (qLat.length > lLat.length ? qLat.length : lLat.length);
            if (r >= 0.7) score = r * 0.8;
          }
        }
        if (score == 0) {
          // 1.3.281: by the sound's skeleton — the recognizer writes a Latin name in Russian its
          // own way: «тивимейт» is TiviMate, «фмплей» FMPLAY (consonants alike, vowels aside)
          final qs = skeleton(qLat);
          if (qs.length >= 3) {
            for (final w in [latin(key).replaceAll(' ', ''), ...latin(key).split(' '), ...pkg.split('.')]) {
              if (w.length >= 3 && skeleton(w) == qs) { score = 0.76; break; }
            }
          }
        }
      }
      if (score > bestScore) {
        bestScore = score;
        best = a;
      }
    }
    return best;
  }

  /// The consonants of a Latin word, near ones made one (c/k/q, v/w, ph/f), doubles and vowels gone.
  static String skeleton(String lat) {
    var w = lat.toLowerCase().replaceAll(RegExp(r'[^a-z]'), '');
    w = w.replaceAll('ph', 'f').replaceAll(RegExp(r'[cq]'), 'k').replaceAll('w', 'v').replaceAll('x', 'ks')
        .replaceAll(RegExp(r'[aeiouyj]'), '');
    final b = StringBuffer();
    for (var i = 0; i < w.length; i++) {
      if (i == 0 || w[i] != w[i - 1]) b.write(w[i]);
    }
    return b.toString();
  }

  static int _lev(String a, String b) {
    var prev = List<int>.generate(b.length + 1, (i) => i);
    for (var i = 1; i <= a.length; i++) {
      final cur = List<int>.filled(b.length + 1, 0);
      cur[0] = i;
      for (var j = 1; j <= b.length; j++) {
        final cost = a[i - 1] == b[j - 1] ? 0 : 1;
        cur[j] = [prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost].reduce((x, y) => x < y ? x : y);
      }
      prev = cur;
    }
    return prev[b.length];
  }
}
