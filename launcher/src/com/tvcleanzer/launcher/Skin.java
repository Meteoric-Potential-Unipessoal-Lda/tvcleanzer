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
    };

    /** 2.69: the two themes of the people who supported the project. The phone app sets them
     *  (it knows the supporter's level); the TV's own list shows ALL only. */
    static final Skin[] EXTRA = {
        new Skin("sapphire", T.t("Сапфир"), 0xFF050A1A, 0xFF0E1F4D, 0xFF5B8CFF, 0xFF16264F),
        new Skin("copper",   T.t("Медь"),   0xFF0E0907, 0xFF2E1810, 0xFFE08A5B, 0xFF33201A),
    };

    /** 2.06: «Цветовая тема» — the background and the accent picked apart from the ready themes
     *  (Alexander: «тема должна менять всё, не только значки»). Same order and colours as the
     *  phone app (LauncherPalette). */
    static final String[] PAL_NAMES = {T.t("Красный"), T.t("Розовый"), T.t("Пурпурный"), T.t("Индиго"),
            T.t("Синий"), T.t("Циан"), T.t("Бирюзовый"), T.t("Зелёный"), T.t("Лайм"), T.t("Жёлтый"),
            T.t("Оранжевый"), T.t("Графит")};
    static final int[] PAL_TOP = {0xFF14070A, 0xFF13070F, 0xFF0F0716, 0xFF0A0A1E, 0xFF060E1C, 0xFF05131A,
            0xFF051512, 0xFF06120B, 0xFF0C1205, 0xFF121005, 0xFF140A05, 0xFF0A0A0B};
    static final int[] PAL_BOTTOM = {0xFF4A0F1E, 0xFF4A1236, 0xFF3A1452, 0xFF23235E, 0xFF0E2A5C, 0xFF06374A,
            0xFF063B35, 0xFF0E3A1F, 0xFF2D3A0A, 0xFF3A320A, 0xFF3D1E0A, 0xFF1F2125};
    static final int[] PAL_ACCENT = {0xFFF43F5E, 0xFFF472B6, 0xFFC084FC, 0xFF818CF8, 0xFF60A5FA, 0xFF22D3EE,
            0xFF2DD4BF, 0xFF4ADE80, 0xFFA3E635, 0xFFFACC15, 0xFFFB923C, 0xFFE5E7EB};

    /** A ready theme with the owner's own background and/or accent (-1 keeps the theme's). */
    static Skin custom(Skin base, int bg, int ac) {
        boolean b = bg >= 0 && bg < PAL_TOP.length, a = ac >= 0 && ac < PAL_ACCENT.length;
        if (!b && !a) return base;
        int top = b ? PAL_TOP[bg] : base.bgTop, bottom = b ? PAL_BOTTOM[bg] : base.bgBottom;
        int tile = b ? mix(bottom, 0xFFFFFFFF, 0.08f) : base.tile;
        return new Skin(base.id, T.t("Своя"), top, bottom, a ? PAL_ACCENT[ac] : base.accent, tile);
    }

    /** 2.75: a look's colours on top of the owner's theme (the theme's id stays: it is what the
     *  phone app and «Автосмена темы» know it by). */
    static Skin fest(Skin base, Fest f) {
        return new Skin(base.id, f.name, f.top, f.bottom, f.accent, f.tile);
    }

    /** 3.30: [base] with another accent. */
    static Skin accented(Skin base, int accent) {
        return new Skin(base.id, base.name, base.bgTop, base.bgBottom, accent, base.tile);
    }

    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    static Skin byId(String id) {
        for (Skin s : ALL) if (s.id.equals(id)) return s;
        for (Skin s : EXTRA) if (s.id.equals(id)) return s;
        return ALL[0];
    }

    Skin next() {
        for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return ALL[(i + 1) % ALL.length];
        return ALL[0];
    }
}
