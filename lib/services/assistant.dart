import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../state/pro.dart' show kIsProBuild;
import '../l10n/l10n.dart';
import '../screens/faq_screen.dart';
import 'helper_kb.dart';
import 'helper_lm.dart';

/// Bumped when the helper changed the launcher's settings on the TV (the «Лаунчер» tab re-reads them).
final launcherTouched = ValueNotifier<int>(0);

/// 1.3.348 «Помощник»: answers «как что сделать» from the app's own knowledge — the FAQ
/// ([faqSections]) and, since 1.3.351, every setting and screen ([helperItems]) — with no internet
/// and no AI service. Two searches together: the language model on the phone ([HelperLm]) knows what
/// is meant («телек еле ворочается»), the word search knows exact names. The reply comes in the
/// language of the question.
class AssistantAnswer {
  final FaqItem item;
  final String lang; // the language to answer in
  final double score;
  const AssistantAnswer(this.item, this.lang, this.score);

  String get q => item.qIn(lang);
  String get a => item.aIn(lang);
}

/// What came of a question: [sure] — the first one is the answer, the rest are alike.
class AssistantReply {
  final bool sure;
  final List<AssistantAnswer> found;
  const AssistantReply(this.sure, this.found);
}

class _Doc {
  final FaqItem item;
  final String lang;
  final List<String> q, a;
  _Doc(this.item, this.lang, this.q, this.a);
}

class Assistant {
  Assistant._();
  static final instance = Assistant._();

  List<_Doc>? _docs;
  final Map<String, Map<String, double>> _idf = {}; // lang → token → idf

  /// Scripts written without spaces: matched by pairs of characters.
  static final _cjk = RegExp(r'[\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af\u0e00-\u0e7f]');
  static final _word = RegExp(r'[\p{L}\p{N}]+', unicode: true);

  /// Words that carry no meaning for the search, in the languages people most often write in.
  static const _stop = {
    'как', 'что', 'где', 'это', 'мне', 'мой', 'моя', 'мое', 'моё', 'или', 'для', 'при', 'там', 'тут', 'можно',
    'нужно', 'надо', 'почему', 'когда', 'чтобы', 'если', 'есть', 'нет', 'так', 'тоже', 'еще', 'ещё', 'вы', 'ты',
    'на', 'не', 'по', 'из', 'за', 'от', 'до', 'же', 'ли', 'бы', 'у', 'в', 'и', 'а', 'с', 'к', 'о', 'я',
    'як', 'що', 'де', 'чому', 'мені', 'це',
    'how', 'what', 'where', 'why', 'the', 'and', 'for', 'can', 'my', 'is', 'are', 'do', 'does', 'to', 'of', 'in',
    'on', 'it', 'a', 'an', 'i', 'you', 'with', 'from', 'when',
    'como', 'que', 'qué', 'cómo', 'por', 'para', 'el', 'la', 'los', 'las', 'de', 'del', 'en', 'un', 'una', 'mi', 'o',
    'wie', 'was', 'ich', 'die', 'der', 'das', 'und', 'ein', 'eine', 'mit', 'auf', 'ist',
    'comment', 'quoi', 'les', 'des', 'une', 'est', 'pour', 'avec',
  };

  /// Words people use that the answers say otherwise.
  static const _syn = {
    'скриншот': 'снимок', 'скрин': 'снимок', 'screenshot': 'screenshot', 'фон': 'обои', 'заставку': 'обои',
    'ребенок': 'детский', 'ребенка': 'детский', 'дети': 'детский', 'детей': 'детский', 'родительский': 'детский',
    'час': 'таймер', 'полчаса': 'таймер', 'вижу': 'находит', 'видит': 'находит',
    'кнопку': 'кнопкой', 'ярлычок': 'ярлык', 'иконку': 'картинку', 'значок': 'картинку',
  };

  static List<String> tokens(String text) {
    final t = text.toLowerCase().replaceAll('ё', 'е');
    final out = <String>[];
    for (final m in _word.allMatches(t)) {
      final w = m.group(0)!;
      if (_cjk.hasMatch(w)) {
        // pairs of characters: «画面» «面を» … (a word on its own when short)
        if (w.length <= 2) {
          out.add(w);
        } else {
          for (var i = 0; i + 1 < w.length; i++) {
            out.add(w.substring(i, i + 2));
          }
        }
        continue;
      }
      if (w.length < 2 || _stop.contains(w)) continue;
      out.add(_syn[w] ?? w);
    }
    return out;
  }

  /// Two words are the same when one begins with the other's stem: «обои» / «обоев», «wallpaper» /
  /// «wallpapers», «выключить» / «выключение». Short words must be equal.
  static double _match(String a, String b) {
    if (a == b) return 1;
    if (a.length < 4 || b.length < 4) return 0;
    final k = (a.length < b.length ? a.length : b.length) >= 6 ? 5 : 4;
    if (a.substring(0, k) == b.substring(0, k)) return .8;
    return 0;
  }

  late final List<FaqItem> _items = [
        // 1.3.358: the horoscope exists in Russian alone
        ...helperItems.where((i) => (appLanguage == 'ru' || i.id != 'horoscope') && !(kIsProBuild && _notInPro.contains(i.id))),
        for (final s in faqSections()) ...s.items];

  /// What TVCleanzer Pro does not have: religions, the horoscope, live wallpapers, festive looks.
  static const _notInPro = {'apptheme', 'fest', 'festsound', 'livesound', 'liverotate', 'horoscope', 'orth', 'cath', 'prayer', 'prayermethod', 'azansound'};

  void _build() {
    final docs = <_Doc>[];
    for (final lang in supportedLanguages) {
      final df = <String, int>{};
      for (final it in _items) {
        final q = tokens(it.qIn(lang));
        final a = tokens(it is HelpItem ? trIn(lang, it.hint) : it.aIn(lang));
        if (lang == 'ru' || lang == 'en') {
          // the ways of asking are Russian and English
          final cyr = RegExp('[а-яё]');
          q.addAll(tokens([
            for (final x in (helperAsks[it.id] ?? '').split('|'))
              if (cyr.hasMatch(x) == (lang == 'ru')) x,
          ].join(' ')));
        }
        docs.add(_Doc(it, lang, q.toSet().toList(), a));
        for (final t in {...q, ...a}) {
          df[t] = (df[t] ?? 0) + 1;
        }
      }
      final n = _items.length;
      _idf[lang] = {for (final e in df.entries) e.key: 1 + math.log(n / e.value) / math.ln2};
    }
    _docs = docs;
  }

  /// The word search: the best answers, best first, and the language the words were found in.
  (List<(FaqItem, double)>, String) _words(String question) {
    if (_docs == null) _build();
    final qt = tokens(question).toSet().toList();
    if (qt.isEmpty) return (const [], '');
    final best = <FaqItem, (double, String)>{};
    final byLang = <String, double>{};
    for (final d in _docs!) {
      final idf = _idf[d.lang]!;
      var s = 0.0;
      var hits = 0;
      for (final t in qt) {
        var w = 0.0;
        String? via;
        for (final x in d.q) {
          final m = _match(t, x) * 3;
          if (m > w) { w = m; via = x; }
        }
        for (final x in d.a) {
          final m = _match(t, x);
          if (m > w) { w = m; via = x; }
        }
        if (w > 0) {
          hits++;
          s += w * (idf[via] ?? 1);
        }
      }
      if (hits == 0) continue;
      // the share of the question that was understood counts most; 1 = every word, in the title
      s *= hits / qt.length / (qt.length * 3 * 6);
      if (s > (byLang[d.lang] ?? 0)) byLang[d.lang] = s;
      final prev = best[d.item];
      if (prev == null || s > prev.$1) best[d.item] = (s, d.lang);
    }
    final list = [for (final e in best.entries) (e.key, e.value.$1)]..sort((a, b) => b.$2.compareTo(a.$2));
    var lang = '';
    if (list.isNotEmpty) {
      final top = byLang.values.reduce(math.max);
      lang = byLang.entries.firstWhere((e) => e.value == top).key;
      if ((byLang['en'] ?? 0) >= top * .85) lang = 'en';
      if ((byLang[appLanguage] ?? 0) >= top * .7) lang = appLanguage;
    }
    return (list, lang);
  }

  static const _scripts = {
    'ru': 'c', 'uk': 'c', 'be': 'c', 'kk': 'c', 'ky': 'c', 'el': 'g', 'hy': 'a', 'ka': 'k', 'zh': 'z', 'ja': 'j', 'ko': 'h', 'hi': 'd', 'th': 't',
  };
  static final _scriptOf = {
    'j': RegExp('[\u3040-\u30ff]'), 'z': RegExp('[\u3400-\u9fff]'), 'h': RegExp('[\uac00-\ud7af]'), 't': RegExp('[\u0e00-\u0e7f]'),
    'd': RegExp('[\u0900-\u097f]'), 'g': RegExp('[\u0370-\u03ff]'), 'a': RegExp('[\u0530-\u058f]'), 'k': RegExp('[\u10a0-\u10ff]'),
    'c': RegExp('[\u0400-\u04ff]'), 'l': RegExp('[a-z]', caseSensitive: false),
  };

  /// The language to answer in: the app's own when the question is written in its letters, unless
  /// the words say another one clearly.
  static String langOf(String question, String words) {
    final script = _scriptOf.entries.where((e) => e.value.hasMatch(question)).map((e) => e.key).firstOrNull;
    if (script == null) return appLanguage;
    if (script == 'c') {
      final t = question.toLowerCase();
      if (RegExp('[їєґ]').hasMatch(t)) return 'uk';
      if (t.contains('ў')) return 'be';
      if (RegExp('[әғқұһ]').hasMatch(t)) return 'kk';
      if (RegExp('[өүң]').hasMatch(t)) return appLanguage == 'kk' ? 'kk' : 'ky';
    }
    bool fits(String l) => l.isNotEmpty && (_scripts[l] ?? 'l') == script;
    if (fits(appLanguage) && (words == appLanguage || words.isEmpty || script == 'c' || !fits(words))) return appLanguage;
    if (fits(words)) return words;
    return switch (script) {
      'c' => 'ru',
      'l' => 'en',
      _ => _scripts.entries.firstWhere((e) => e.value == script).key,
    };
  }

  /// The best answers to a question. [model] — what the language model found (the test gives it).
  Future<AssistantReply> ask(String question, {List<(String, double)>? model}) async {
    final lm = model ?? await HelperLm.instance.ask(question, max: 12);
    // small talk and other matters: known for certain, whatever words it shares with the topics
    if (lm.isNotEmpty && lm.first.$1 == 'NONE' && lm.first.$2 >= .85) return const AssistantReply(false, []);
    final (words, wl) = _words(question);
    final lang = langOf(question, wl);
    final score = <String, double>{};
    if (lm.isEmpty) {
      for (final (it, s) in words.take(12)) {
        score[it.id] = s;
      }
    } else {
      for (final (id, s) in lm) {
        score[id] = s;
      }
      // the exact words count too: up to a fifth
      final floor = lm.last.$2;
      for (final (it, s) in words.take(8)) {
        score[it.id] = (score[it.id] ?? floor - .1) + wordsWeight * s.clamp(0, 1);
      }
    }
    final order = score.entries.toList()..sort((a, b) => b.value.compareTo(a.value));
    if (order.isEmpty || order.first.key == 'NONE') return const AssistantReply(false, []);
    final byId = {for (final it in _items) it.id: it};
    final found = [
      for (final e in order)
        if (byId[e.key] != null) AssistantAnswer(byId[e.key]!, lang, e.value),
    ];
    if (found.isEmpty) return const AssistantReply(false, []);
    final top = found.first.score, next = found.length > 1 ? found[1].score : 0.0;
    if (lm.isEmpty) return AssistantReply(top >= .12 && next < top * .85, found.take(4).toList());
    if (top < lowest) return const AssistantReply(false, []);
    return AssistantReply(top - next >= sureGap, found.where((f) => f.score > top - .2).take(4).toList());
  }

  /// Measured on the two sets of tools/assistant (see test/helper_test.dart).
  static double wordsWeight = .2, lowest = .6, sureGap = .025;
}

/// Who the helper is and where it sits: the owner picks a face and a name; the round button can
/// be moved, folded to a small tab at the edge, or hidden (back from «Помощь» → «Помощник»).
class AssistantLook extends ChangeNotifier {
  AssistantLook._();
  static final instance = AssistantLook._();

  static const faces = ['f1', 'f2', 'm1', 'm2'];
  static const female = {'f1', 'f2'};

  String face = '';
  String name = '';
  /// 'shown' | 'mini' | 'hidden'
  String state = 'shown';
  /// where the round button rests: x 0 = left edge, 1 = right edge; y as a share of the height
  double x = 1, y = .72;
  bool loaded = false;

  bool get chosen => face.isNotEmpty;
  bool get isFemale => female.contains(face);
  String get asset => 'assets/assistant/${face.isEmpty ? 'f1' : face}.jpg';

  static String defaultName(String f) {
    const cyr = {'ru', 'uk', 'be', 'kk', 'ky'};
    final c = cyr.contains(appLanguage);
    return switch (f) {
      'f1' => c ? 'Ника' : 'Nika',
      'f2' => c ? 'Мила' : 'Mila',
      'm1' => c ? 'Макс' : 'Max',
      _ => c ? 'Лев' : 'Leo',
    };
  }

  Future<void> load() async {
    try {
      final p = await SharedPreferences.getInstance();
      face = p.getString('asstFace') ?? '';
      name = p.getString('asstName') ?? '';
      state = p.getString('asstState') ?? 'shown';
      x = p.getDouble('asstX') ?? 1;
      y = p.getDouble('asstY') ?? .72;
    } catch (_) {}
    loaded = true;
    notifyListeners();
  }

  Future<void> _save() async {
    try {
      final p = await SharedPreferences.getInstance();
      await p.setString('asstFace', face);
      await p.setString('asstName', name);
      await p.setString('asstState', state);
      await p.setDouble('asstX', x);
      await p.setDouble('asstY', y);
    } catch (_) {}
  }

  void choose(String f, String n) {
    face = f;
    name = n.trim().isEmpty ? defaultName(f) : n.trim();
    notifyListeners();
    _save();
  }

  void setState(String s) {
    state = s;
    notifyListeners();
    _save();
  }

  void place(double nx, double ny) {
    x = nx;
    y = ny.clamp(.08, .86);
    notifyListeners();
    _save();
  }
}
