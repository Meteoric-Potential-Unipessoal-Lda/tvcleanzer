import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tvcleanzer/models/remote_layout.dart';

/// 1.3.305: «Настроить пульт» — the saved layout of the remote.
void main() {
  test('a saved order survives blocks being added and removed', () {
    expect(RemoteLayout.normalise(null), RemoteLayout.blocks);
    // an id that no longer exists is dropped, a doubled one kept once, new blocks are added
    final o = RemoteLayout.normalise(['cast', 'gone', 'pad', 'cast']);
    expect(o.toSet(), RemoteLayout.blocks.toSet());
    expect(o.length, RemoteLayout.blocks.length);
    // a layout saved before the TV card and the mode switch were blocks keeps them where they were
    expect(o.first, 'status');
    expect(o.indexOf('mode'), o.indexOf('pad') - 1);
    expect(o.indexOf('cast'), lessThan(o.indexOf('pad')));
  });

  test('moving and hiding blocks', () {
    var l = RemoteLayout.standard;
    expect(l.isStandard, isTrue);
    l = l.moved(RemoteLayout.blocks.indexOf('cast'), 0); // dragged to the top
    expect(l.order.first, 'cast');
    expect(l.isStandard, isFalse);
    l = l.moved(0, l.order.length); // and back to the bottom
    expect(l.order, RemoteLayout.blocks);
    l = l.toggled('media').toggled('b:menu');
    expect(l.shows('media'), isFalse);
    expect(l.showsButton('menu'), isFalse);
    expect(l.showsButton('home'), isTrue);
    expect(l.toggled('media').toggled('b:menu').isStandard, isTrue);
  });

  test('a button goes left, right and to another block', () {
    var l = RemoteLayout.standard;
    expect(l.blockOf('shot'), 'tools');
    expect(l.blockOf('vol'), isNull); // a rocker stays in its block
    // «Снимок» and «Голос» next to «Без звука», as the owner asked
    l = l.sentTo('shot', 'vol').sentTo('voice', 'vol');
    expect(l.buttonsOf('vol'), ['mute', 'input', 'recents', 'settings', 'shot', 'voice']);
    expect(l.buttonsOf('tools'), ['sleep', 'gamepad', 'screenoff']);
    expect(l.partsOf('vol').take(2), ['vol', 'ch']);
    l = l.shifted('voice', -1);
    expect(l.buttonsOf('vol').sublist(4), ['voice', 'shot']);
    expect(l.shifted('mute', -1).buttonsOf('vol'), l.buttonsOf('vol')); // already the first
    expect(l.shifted('shot', 1).buttonsOf('vol'), l.buttonsOf('vol')); // already the last
    expect(l.sentTo('vol', 'nav').buttonsOf('nav'), RemoteLayout.homes['nav']); // a rocker does not move
    expect(l.isStandard, isFalse);
    // every button is still somewhere, once
    final all = [for (final b in RemoteLayout.buttonBlocks) ...l.buttonsOf(b)];
    expect(all.toSet().length, all.length);
    expect(all.toSet(), {for (final v in RemoteLayout.homes.values) ...v});
  });

  test('saved places of buttons survive buttons being added and removed', () {
    final s = RemoteLayout.normaliseSlots({
      'vol': ['shot', 'mute', 'gone', 'shot'],
      'nav': ['home'],
      'nowhere': ['back'],
    });
    expect(s['vol']!.take(2), ['shot', 'mute']);
    expect(s['nav']!.first, 'home');
    expect(s['nav']!.contains('back'), isTrue); // lost: back to the block it starts in
    expect(s['tools'], ['sleep', 'voice', 'gamepad', 'screenoff']);
    final all = [for (final l in s.values) ...l];
    expect(all.toSet().length, all.length);
    expect(all.length, RemoteLayout.homes.values.fold<int>(0, (n, l) => n + l.length));
    expect(RemoteLayout.normaliseSlots(null), RemoteLayout.homes);
  });

  test('a block is not drawn once everything in it is hidden', () {
    var l = RemoteLayout.standard;
    for (final b in l.partsOf('tools')) {
      expect(l.anyButton('tools'), isTrue);
      l = l.toggled('b:$b');
    }
    expect(l.anyButton('tools'), isFalse);
    var all = RemoteLayout.standard;
    for (final b in RemoteLayout.blocks) {
      all = all.toggled(b);
    }
    expect(all.nothingShown, isTrue);
  });

  test('kept between launches; the standard layout leaves nothing saved', () async {
    SharedPreferences.setMockInitialValues({
      'remoteOrder': ['text', 'pad'],
      'remoteHidden': ['cast', 'b:power', 'b:ch', 'b:nonsense'],
      'remoteSlots': jsonEncode({'vol': ['voice']}),
    });
    await RemoteLayout.ensureLoaded();
    final l = RemoteLayout.current.value;
    expect(l.order.take(4), ['status', 'text', 'mode', 'pad']);
    expect(l.shows('cast'), isFalse);
    expect(l.showsButton('power'), isFalse);
    expect(l.showsButton('ch'), isFalse);
    expect(l.hidden.contains('b:nonsense'), isFalse);
    expect(l.blockOf('voice'), 'vol');
    await RemoteLayout.set(l.sentTo('shot', 'nav'));
    final p = await SharedPreferences.getInstance();
    expect((jsonDecode(p.getString('remoteSlots')!) as Map)['nav'], contains('shot'));
    await RemoteLayout.set(RemoteLayout.standard);
    expect(p.getStringList('remoteOrder'), isNull);
    expect(p.getStringList('remoteHidden'), isNull);
    expect(p.getString('remoteSlots'), isNull);
  });

  test('every button id is named once and its block is known', () {
    final ids = [for (final l in RemoteLayout.homes.values) ...l, for (final l in RemoteLayout.fixed.values) ...l];
    expect(ids.toSet().length, ids.length);
    for (final b in [...RemoteLayout.homes.keys, ...RemoteLayout.fixed.keys]) {
      expect(RemoteLayout.blocks.contains(b), isTrue);
    }
  });

  test('the new words are translated in all languages', () {
    final keys = (jsonDecode(File('tools/l10n/keys.json').readAsStringSync()) as List).cast<String>();
    final langs = (jsonDecode(File('tools/l10n/langs.json').readAsStringSync()) as List).cast<String>();
    const need = [
      'Настроить пульт', 'Вернуть как было', 'Все блоки скрыты.', 'Яркость экрана', 'Карточка телевизора',
      'Удерживайте кнопку, чтобы переставить её или перенести в другой блок.', 'Перенести в блок', 'Крестовина и тачпад',
    ];
    for (final lang in langs) {
      final tab = (jsonDecode(File('tools/l10n/tr_$lang.json').readAsStringSync()) as List).cast<String>();
      for (final k in need) {
        expect(keys.contains(k), isTrue, reason: 'no key «$k»');
        expect(tab[keys.indexOf(k)].trim(), isNotEmpty, reason: '$lang: «$k»');
      }
    }
  });
}
