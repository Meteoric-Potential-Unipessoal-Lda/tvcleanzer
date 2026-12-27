// 1.3.351: the helper's language model gives the same numbers as the one it was made from, and
// plain questions — in words that are not in kb.py — find their answers.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/l10n/strings.dart';
import 'package:tvcleanzer/screens/faq_screen.dart';
import 'package:tvcleanzer/services/assistant.dart';
import 'package:tvcleanzer/services/helper_kb.dart';
import 'package:tvcleanzer/services/helper_lm.dart';

void main() {
  final m = HelperModel(File('assets/assistant/words.bin').readAsBytesSync());

  test('the model and the knowledge are of one making', () {
    final ids = {for (final i in helperItems) i.id, for (final s in faqSections()) for (final i in s.items) i.id};
    for (final t in m.topics) {
      if (t != 'NONE') expect(ids, contains(t));
    }
  });

  test('every label of an answer is translated', () {
    for (final i in helperItems) {
      if (i.id == 'horoscope') continue; // Russian alone, left out elsewhere
      for (final s in [...i.path, ...i.tv, if (i.hint.isNotEmpty) i.hint]) {
        if (s == '⋮') continue;
        expect(translations['en']!.containsKey(s), isTrue, reason: s);
      }
    }
  });

  test('questions find their answers', () async {
    const want = {
      'телевизор еле ворочается': 'speedup',
      'пульт потерялся что делать': 'remote',
      'как почистить кеш': 'storage',
      'мелкие значки ничего не вижу': 'tilesize',
      'не помню пинкод от детского режима': 'kidspin',
      'i lost my remote': 'remote',
      '电视很卡': 'speedup',
    };
    for (final e in want.entries) {
      final r = await Assistant.instance.ask(e.key, model: m.nearest(e.key, 12));
      expect(r.found.take(3).map((f) => f.item.id), contains(e.value), reason: e.key);
    }
    final off = await Assistant.instance.ask('рецепт борща', model: m.nearest('рецепт борща', 12));
    expect(off.found, isEmpty);
  });
}
