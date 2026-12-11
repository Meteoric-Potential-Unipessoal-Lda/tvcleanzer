package com.tvcleanzer.launcher;

/** Colour themes. Ids and colours match the phone app (LauncherSkin). */
final class Skin {
    final String id, name;
    final int bgTop, bgBottom, accent, tile;

    private Skin(String id, String name, int bgTop, int bgBottom, int accent, int tile) {
        this.id = id; this.name = name;
        this.bgTop = bgTop; this.bgBottom = bgBottom; this.accent = accent; this.tile = tile;
    }

    static final Skin[] ALL = {
        new Skin("midnight", T.t("Полночь"),  0xFF070B14, 0xFF101A2E, 0xFF00CFA8, 0xFF1A2335),
        new Skin("aurora",   T.t("Аврора"),   0xFF0A0C1A, 0xFF221A47, 0xFFA78BFA, 0xFF2A2547),
        new Skin("sunset",   T.t("Закат"),    0xFF120A10, 0xFF3D1A10, 0xFFFB923C, 0xFF3A1F1A),
        new Skin("ocean",    T.t("Океан"),    0xFF061019, 0xFF0A3346, 0xFF22D3EE, 0xFF123447),
        new Skin("graphite", T.t("Графит"),   0xFF0A0A0A, 0xFF1E1E1E, 0xFFE5E5E5, 0xFF2B2B2B),
        new Skin("forest",   T.t("Лес"),      0xFF07120C, 0xFF0E2E1B, 0xFF4ADE80, 0xFF1A3324),
        new Skin("ruby",     T.t("Рубин"),    0xFF12070A, 0xFF3A0E1C, 0xFFF43F5E, 0xFF3A1622),
        new Skin("gold",     T.t("Золото"),   0xFF100D07, 0xFF2E2410, 0xFFFACC15, 0xFF33291A),
        new Skin("arctic",   T.t("Арктика"),  0xFF0B1220, 0xFF1E3A5F, 0xFF93C5FD, 0xFF22344F),
        new Skin("neon",     T.t("Неон"),     0xFF0D0716, 0xFF2A0F3D, 0xFFF472B6, 0xFF311A44),
        // Six calmer, cinematic palettes for the TV's showcase view.
        new Skin("lagoon",   T.t("Лагуна"),   0xFF07161A, 0xFF0F3A3C, 0xFF64E6D2, 0xFF193539),
        new Skin("sapphire", T.t("Сапфир"),   0xFF071126, 0xFF172D57, 0xFF79AFFF, 0xFF1C3151),
        new Skin("sakura",   T.t("Сакура"),   0xFF170D18, 0xFF372033, 0xFFF0A8C7, 0xFF322337),
        new Skin("amber",    T.t("Янтарь"),   0xFF171107, 0xFF3A2B12, 0xFFF4C66A, 0xFF332A1A),
        new Skin("jade",     T.t("Нефрит"),   0xFF07140F, 0xFF17372C, 0xFF73D9A6, 0xFF1A342B),
        new Skin("moon",     T.t("Луна"),     0xFF0A111B, 0xFF27313D, 0xFFB7C9E2, 0xFF202C39),
    };

    static Skin byId(String id) {
        for (Skin s : ALL) if (s.id.equals(id)) return s;
        return ALL[0];
    }

    Skin next() {
        for (int i = 0; i < ALL.length; i++) if (ALL[i] == this) return ALL[(i + 1) % ALL.length];
        return ALL[0];
    }
}
