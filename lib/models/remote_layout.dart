import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// 1.3.305: the remote the way its owner wants it — blocks hidden or moved, single buttons
/// hidden (U.N.Owen, chat: «поскрывать ненужные кнопки, поперетаскивать в нужное место. Шибко
/// громоздкий экран пульта, надо скролить»). One layout for every TV: it is about the hand that
/// holds the phone, not about the set.
///
/// The round buttons also move: left and right inside a block and from one block to another
/// (the same owner, on the first build: «ещё б возможность задвинуть эти элементы на место
/// отключённых» — «Снимок» and «Голос» next to «Без звука»).
///
/// The switch «Кнопки / Панель / Мышь» is a block of its own, apart from the pad it switches
/// («сделать плашку выбора вида тачпада тоже перемещаемой… для центрирования самого тачпада»).
///
/// A new block or button is added to [blocks] / [homes]: it shows up at the end of a saved
/// layout by itself, and nobody's saved layout hides it.
class RemoteLayout {
  /// Block ids in the standard order.
  static const blocks = ['status', 'mode', 'pad', 'nav', 'vol', 'media', 'tools', 'bright', 'favs', 'text', 'cast'];

  /// The round buttons and the block each starts in. They can be hidden, reordered and moved
  /// to any other block of this map.
  static const homes = <String, List<String>>{
    'nav': ['back', 'home', 'menu', 'power'],
    'vol': ['mute', 'input', 'recents', 'settings'],
    'media': ['prev', 'rewind', 'play', 'forward', 'next'],
    'tools': ['sleep', 'shot', 'voice', 'gamepad', 'screenoff'],
  };

  /// Parts of a block that can be hidden but stay where they are: the two rockers.
  static const fixed = <String, List<String>>{
    'vol': ['vol', 'ch'],
  };

  /// Blocks that hold round buttons.
  static List<String> get buttonBlocks => homes.keys.toList();

  final List<String> order;

  /// Hidden block ids, and hidden buttons as `b:<id>`.
  final Set<String> hidden;

  /// Which round buttons each block holds now, in order.
  final Map<String, List<String>> slots;

  const RemoteLayout(this.order, this.hidden, this.slots);

  static const standard = RemoteLayout(blocks, <String>{}, homes);

  /// What the remote screen draws; the settings screen changes it.
  static final current = ValueNotifier<RemoteLayout>(standard);

  bool shows(String block) => !hidden.contains(block);
  bool showsButton(String id) => !hidden.contains('b:$id');

  /// The round buttons of [block] in their order, hidden ones too.
  List<String> buttonsOf(String block) => slots[block] ?? const [];

  /// Everything of [block] that can be hidden one by one: the rockers, then the round buttons.
  List<String> partsOf(String block) => [...?fixed[block], ...buttonsOf(block)];

  bool hasParts(String block) => homes.containsKey(block);

  /// A block with buttons is drawn while at least one of them is left.
  bool anyButton(String block) => partsOf(block).any(showsButton);

  bool get isStandard => hidden.isEmpty && listEquals(order, blocks) && _sameSlots(slots, homes);
  bool get nothingShown => order.every((b) => !shows(b));

  static bool _sameSlots(Map<String, List<String>> a, Map<String, List<String>> b) {
    for (final k in homes.keys) {
      if (!listEquals(a[k] ?? const [], b[k] ?? const [])) return false;
    }
    return true;
  }

  /// A saved order made valid: ids that no longer exist dropped, new ones added at the end
  /// («status» at the top and «mode» above the pad, where they have always been).
  static List<String> normalise(List<String>? saved) {
    final out = <String>[];
    for (final id in saved ?? const <String>[]) {
      if (blocks.contains(id) && !out.contains(id)) out.add(id);
    }
    for (final id in blocks) {
      if (out.contains(id)) continue;
      if (id == 'status') {
        out.insert(0, id);
      } else if (id == 'mode' && out.contains('pad')) {
        out.insert(out.indexOf('pad'), id); // the switch above its pad, as it was
      } else {
        out.add(id);
      }
    }
    return out;
  }

  /// Saved places of the buttons made valid: every button exactly once; one that is new or
  /// lost goes to the end of the block it starts in.
  static Map<String, List<String>> normaliseSlots(Map<String, dynamic>? saved) {
    final all = {for (final l in homes.values) ...l};
    final seen = <String>{};
    final out = <String, List<String>>{for (final k in homes.keys) k: <String>[]};
    for (final k in homes.keys) {
      final l = saved?[k];
      if (l is! List) continue;
      for (final id in l) {
        if (id is String && all.contains(id) && seen.add(id)) out[k]!.add(id);
      }
    }
    for (final e in homes.entries) {
      for (final id in e.value) {
        if (seen.add(id)) out[e.key]!.add(id);
      }
    }
    return out;
  }

  static Set<String> _known(Iterable<String>? saved) {
    final all = {
      ...blocks,
      for (final l in homes.values) for (final b in l) 'b:$b',
      for (final l in fixed.values) for (final b in l) 'b:$b',
    };
    return {for (final h in saved ?? const <String>[]) if (all.contains(h)) h};
  }

  RemoteLayout toggled(String key) {
    final h = {...hidden};
    if (!h.remove(key)) h.add(key);
    return RemoteLayout(order, h, slots);
  }

  /// [from] and [to] as ReorderableListView gives them.
  RemoteLayout moved(int from, int to) {
    final o = [...order];
    if (from < 0 || from >= o.length) return this;
    if (to > from) to--;
    final id = o.removeAt(from);
    o.insert(to.clamp(0, o.length), id);
    return RemoteLayout(o, hidden, slots);
  }

  /// The block that holds the round button [id] now; null for a rocker or an unknown id.
  String? blockOf(String id) {
    for (final e in slots.entries) {
      if (e.value.contains(id)) return e.key;
    }
    return null;
  }

  Map<String, List<String>> _copySlots() => {for (final k in homes.keys) k: [...buttonsOf(k)]};

  /// The round button [id] one place to the left ([by] -1) or to the right (+1) in its block.
  RemoteLayout shifted(String id, int by) {
    final b = blockOf(id);
    if (b == null) return this;
    final s = _copySlots();
    final l = s[b]!;
    final i = l.indexOf(id), j = i + by;
    if (j < 0 || j >= l.length) return this;
    l
      ..removeAt(i)
      ..insert(j, id);
    return RemoteLayout(order, hidden, s);
  }

  /// The round button [id] moved to the end of [block].
  RemoteLayout sentTo(String id, String block) {
    final from = blockOf(id);
    if (from == null || from == block || !homes.containsKey(block)) return this;
    final s = _copySlots();
    s[from]!.remove(id);
    s[block]!.add(id);
    return RemoteLayout(order, hidden, s);
  }

  static const _kOrder = 'remoteOrder';
  static const _kHidden = 'remoteHidden';
  static const _kSlots = 'remoteSlots';
  static bool _loaded = false;

  static Future<void> ensureLoaded() async {
    if (_loaded) return;
    _loaded = true;
    try {
      final p = await SharedPreferences.getInstance();
      Map<String, dynamic>? slots;
      try {
        final raw = p.getString(_kSlots);
        if (raw != null) slots = (jsonDecode(raw) as Map).cast<String, dynamic>();
      } catch (_) {/* the buttons where they start */}
      current.value =
          RemoteLayout(normalise(p.getStringList(_kOrder)), _known(p.getStringList(_kHidden)), normaliseSlots(slots));
    } catch (_) {/* the standard remote */}
  }

  /// Shows [l] and keeps it.
  static Future<void> set(RemoteLayout l) async {
    current.value = l;
    try {
      final p = await SharedPreferences.getInstance();
      if (l.isStandard) {
        await p.remove(_kOrder);
        await p.remove(_kHidden);
        await p.remove(_kSlots);
      } else {
        await p.setStringList(_kOrder, l.order);
        await p.setStringList(_kHidden, l.hidden.toList()..sort());
        await p.setString(_kSlots, jsonEncode({for (final k in homes.keys) k: l.buttonsOf(k)}));
      }
    } catch (_) {}
  }
}
