import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// One copy of a launcher's settings (TVCleanzer Pro, «Копии и сцены»).
class ProCopy {
  final String id, name, tv, tvId, data;
  final DateTime at;
  const ProCopy({required this.id, required this.name, required this.tv, required this.tvId, required this.data, required this.at});

  ProCopy renamed(String n) => ProCopy(id: id, name: n, tv: tv, tvId: tvId, data: data, at: at);

  Map<String, Object> toJson() =>
      {'id': id, 'name': name, 'tv': tv, 'tvId': tvId, 'data': data, 'at': at.millisecondsSinceEpoch};

  static ProCopy? from(Object? j) {
    if (j is! Map) return null;
    final d = '${j['data'] ?? ''}', id = '${j['id'] ?? ''}';
    if (!validData(d) || id.isEmpty) return null;
    return ProCopy(id: id, name: '${j['name'] ?? ''}', tv: '${j['tv'] ?? ''}', tvId: '${j['tvId'] ?? ''}', data: d,
        at: DateTime.fromMillisecondsSinceEpoch(j['at'] is int ? j['at'] as int : 0));
  }

  static bool validData(String d) => RegExp(r'^[A-Za-z0-9_-]{20,90000}$').hasMatch(d);

  /// The copy as a text for another phone: «TVCB1-<name>.<data>».
  String get code => 'TVCB1-${base64Url.encode(utf8.encode(name)).replaceAll('=', '')}.$data';

  /// (name, data) of a pasted code, null when it is not one.
  static (String, String)? fromCode(String text) {
    final m = RegExp(r'TVCB1-([A-Za-z0-9_-]*)\.([A-Za-z0-9_-]+)').firstMatch(text.replaceAll(RegExp(r'\s'), ''));
    if (m == null || !validData(m.group(2)!)) return null;
    try {
      return (utf8.decode(base64Url.decode(base64Url.normalize(m.group(1)!))), m.group(2)!);
    } catch (_) {
      return null;
    }
  }
}

/// The copies on this phone, newest first.
class ProCopies {
  ProCopies._();
  static const _key = 'pro_copies', max = 30;
  static final list = ValueNotifier<List<ProCopy>>(const []);
  static bool _loaded = false;

  static Future<void> load() async {
    if (_loaded) return;
    final sp = await SharedPreferences.getInstance();
    try {
      final j = jsonDecode(sp.getString(_key) ?? '[]');
      if (j is List) list.value = j.map(ProCopy.from).whereType<ProCopy>().toList();
    } catch (_) {}
    _loaded = true;
  }

  static Future<void> _save(List<ProCopy> v) async {
    list.value = v;
    final sp = await SharedPreferences.getInstance();
    await sp.setString(_key, jsonEncode([for (final c in v) c.toJson()]));
  }

  static Future<void> add(String name, String tv, String tvId, String data) async {
    await load();
    final now = DateTime.now();
    final c = ProCopy(id: '${now.microsecondsSinceEpoch}', name: name, tv: tv, tvId: tvId, data: data, at: now);
    await _save([c, ...list.value].take(max).toList());
  }

  static Future<void> remove(ProCopy c) => _save([for (final x in list.value) if (x.id != c.id) x]);
  static Future<void> rename(ProCopy c, String n) => _save([for (final x in list.value) x.id == c.id ? x.renamed(n) : x]);

  @visibleForTesting
  static void reset() { _loaded = false; list.value = const []; }
}
