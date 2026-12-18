import 'package:flutter/material.dart';

import '../l10n/l10n.dart';
/// A colour theme for the TVCleanzer Launcher on the TV.
class LauncherSkin {
  final String id;
  final String name;
  final Color bgTop;
  final Color bgBottom;
  final Color accent;
  final Color tile;
  /// 1.3.303: a theme for the people who supported the project (launcher 2.69+).
  final bool supporter;

  const LauncherSkin({
    required this.id,
    required this.name,
    required this.bgTop,
    required this.bgBottom,
    required this.accent,
    required this.tile,
    this.supporter = false,
  });

  static final all = <LauncherSkin>[
    LauncherSkin(id: 'midnight', name: tr('Полночь'),
        bgTop: const Color(0xFF070B14), bgBottom: const Color(0xFF101A2E),
        accent: const Color(0xFF00CFA8), tile: const Color(0xFF1A2335)),
    LauncherSkin(id: 'aurora', name: tr('Аврора'),
        bgTop: const Color(0xFF0A0C1A), bgBottom: const Color(0xFF221A47),
        accent: const Color(0xFFA78BFA), tile: const Color(0xFF2A2547)),
    LauncherSkin(id: 'sunset', name: tr('Закат'),
        bgTop: const Color(0xFF120A10), bgBottom: const Color(0xFF3D1A10),
        accent: const Color(0xFFFB923C), tile: const Color(0xFF3A1F1A)),
    LauncherSkin(id: 'ocean', name: tr('Океан'),
        bgTop: const Color(0xFF061019), bgBottom: const Color(0xFF0A3346),
        accent: const Color(0xFF22D3EE), tile: const Color(0xFF123447)),
    LauncherSkin(id: 'graphite', name: tr('Графит'),
        bgTop: const Color(0xFF0A0A0A), bgBottom: const Color(0xFF1E1E1E),
        accent: const Color(0xFFE5E5E5), tile: const Color(0xFF2B2B2B)),
    LauncherSkin(id: 'forest', name: tr('Лес'),
        bgTop: const Color(0xFF07120C), bgBottom: const Color(0xFF0E2E1B),
        accent: const Color(0xFF4ADE80), tile: const Color(0xFF1A3324)),
    LauncherSkin(id: 'ruby', name: tr('Рубин'),
        bgTop: const Color(0xFF12070A), bgBottom: const Color(0xFF3A0E1C),
        accent: const Color(0xFFF43F5E), tile: const Color(0xFF3A1622)),
    LauncherSkin(id: 'gold', name: tr('Золото'),
        bgTop: const Color(0xFF100D07), bgBottom: const Color(0xFF2E2410),
        accent: const Color(0xFFFACC15), tile: const Color(0xFF33291A)),
    LauncherSkin(id: 'arctic', name: tr('Арктика'),
        bgTop: const Color(0xFF0B1220), bgBottom: const Color(0xFF1E3A5F),
        accent: const Color(0xFF93C5FD), tile: const Color(0xFF22344F)),
    LauncherSkin(id: 'neon', name: tr('Неон'),
        bgTop: const Color(0xFF0D0716), bgBottom: const Color(0xFF2A0F3D),
        accent: const Color(0xFFF472B6), tile: const Color(0xFF311A44)),
    LauncherSkin(id: 'sapphire', name: tr('Сапфир'), supporter: true,
        bgTop: const Color(0xFF050A1A), bgBottom: const Color(0xFF0E1F4D),
        accent: const Color(0xFF5B8CFF), tile: const Color(0xFF16264F)),
    LauncherSkin(id: 'copper', name: tr('Медь'), supporter: true,
        bgTop: const Color(0xFF0E0907), bgBottom: const Color(0xFF2E1810),
        accent: const Color(0xFFE08A5B), tile: const Color(0xFF33201A)),
  ];

  static LauncherSkin byId(String? id) =>
      all.firstWhere((s) => s.id == id, orElse: () => all.first);
}

/// 2.06: the colours of «Цветовая тема» — same order and values as the TV launcher's Skin.PAL_*.
class LauncherPalette {
  static List<String> get names => [tr('Красный'), tr('Розовый'), tr('Пурпурный'), tr('Индиго'), tr('Синий'),
        tr('Циан'), tr('Бирюзовый'), tr('Зелёный'), tr('Лайм'), tr('Жёлтый'), tr('Оранжевый'), tr('Графит')];
  static const bottom = [Color(0xFF4A0F1E), Color(0xFF4A1236), Color(0xFF3A1452), Color(0xFF23235E),
        Color(0xFF0E2A5C), Color(0xFF06374A), Color(0xFF063B35), Color(0xFF0E3A1F), Color(0xFF2D3A0A),
        Color(0xFF3A320A), Color(0xFF3D1E0A), Color(0xFF1F2125)];
  static const accent = [Color(0xFFF43F5E), Color(0xFFF472B6), Color(0xFFC084FC), Color(0xFF818CF8),
        Color(0xFF60A5FA), Color(0xFF22D3EE), Color(0xFF2DD4BF), Color(0xFF4ADE80), Color(0xFFA3E635),
        Color(0xFFFACC15), Color(0xFFFB923C), Color(0xFFE5E7EB)];
  static List<String> get selNames => [tr('Белый'), tr('Цвет акцента'), tr('Светло-жёлтый'), tr('Голубой'),
        tr('Мятный'), tr('Светло-розовый'), tr('Лавандовый'), tr('Персиковый'), tr('Светло-серый')];
  /// Index 1 is the theme's accent (filled in by the screen).
  static const sel = [Color(0xFFFFFFFF), Color(0x00000000), Color(0xFFFDE68A), Color(0xFF7DD3FC), Color(0xFF86EFAC),
        Color(0xFFF9A8D4), Color(0xFFC4B5FD), Color(0xFFFDBA74), Color(0xFFD1D5DB)];
}
