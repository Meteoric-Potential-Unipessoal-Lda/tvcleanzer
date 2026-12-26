import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import '../l10n/strings.dart';
import '../screens/faq_screen.dart';

/// Bumped when the helper changed the launcher's settings on the TV (the «Лаунчер» tab re-reads them).
final launcherTouched = ValueNotifier<int>(0);

/// 1.3.348 «Помощник»: answers «как что сделать» from the app's own knowledge — the FAQ
/// ([faqSections]) — with no internet and no AI service. A question in any of the 30 languages
/// is matched against every language's translation of every answer; the reply comes in the
/// language the question was written in.
class AssistantAnswer {
  final FaqItem item;
  final String lang; // the language the question matched in
  final double score;
  const AssistantAnswer(this.item, this.lang, this.score);

  String get q => _in(item.ruQ, lang);
  String get a => _in(item.ruA, lang);
}

String _in(String ru, String lang) => lang == 'ru' ? ru : (translations[lang]?[ru] ?? tr(ru));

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

  void _build() {
    final docs = <_Doc>[];
    final items = [for (final s in faqSections()) ...s.items];
    for (final lang in supportedLanguages) {
      final df = <String, int>{};
      for (final it in items) {
        final d = _Doc(it, lang, tokens(_in(it.ruQ, lang)), tokens(_in(it.ruA, lang)));
        docs.add(d);
        for (final t in {...d.q, ...d.a}) {
          df[t] = (df[t] ?? 0) + 1;
        }
      }
      final n = items.length;
      _idf[lang] = {for (final e in df.entries) e.key: 1 + math.log(n / e.value) / math.ln2};
    }
    _docs = docs;
  }

  /// The best answers, best first; empty when nothing comes near.
  List<AssistantAnswer> ask(String question, {int max = 4}) {
    if (_docs == null) _build();
    final qt = tokens(question).toSet().toList();
    if (qt.isEmpty) return [];
    // best score of each item over all languages, and its score in the app's own language
    final best = <FaqItem, AssistantAnswer>{};
    final own = <FaqItem, double>{};
    final eng = <FaqItem, double>{};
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
      // the share of the question that was understood counts most
      s *= hits / qt.length;
      if (d.lang == appLanguage) own[d.item] = s;
      if (d.lang == 'en') eng[d.item] = s;
      final prev = best[d.item];
      if (prev == null || s > prev.score) best[d.item] = AssistantAnswer(d.item, d.lang, s);
    }
    final list = best.values.toList()..sort((a, b) => b.score.compareTo(a.score));
    if (list.isEmpty) return [];
    // the reply in the language of the question; the app's own one when it fits about as well
    // («намаз» is the same word in Kazakh: a Russian question is not answered in Kazakh)
    final top = list.first;
    // («sleep timer» is also German: English goes before the rest)
    final lang = (own[top.item] ?? 0) >= top.score * .85
        ? appLanguage
        : (eng[top.item] ?? 0) >= top.score * .85 ? 'en' : top.lang;
    return [for (final a in list.take(max)) AssistantAnswer(a.item, lang, a.score)];
  }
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
