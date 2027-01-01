package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** All launcher settings. One SharedPreferences file, read in-process. */
final class Prefs {
    static final String FILE = "launcher";
    static final String SKIN = "skin", CLOCK24 = "clock24", LABELS = "labels",
            FAVORITES = "favorites", HIDDEN = "hidden",
            WALL_REV = "wallpaperRev", KIDS = "kids", KIDS_APPS = "kidsApps", PIN = "pinHash",
            ANIM = "anim", RING_ACCENT = "ringAccent", TILES = "tileSize", WALL_DIM = "wallDim",
            AMBIENT = "ambient", INPUTS_POS = "inputsPos", FAV_COLS = "favCols", PHOTO_SEC = "photoSec", HOME_PHOTOS = "homePhotos", FRAME_MUSIC = "frameMusic", FRAME_LIVE = "frameLive", PHOTO_REV = "photoRev",
            PREV_DREAM = "prevDream", AUTOSTART = "autostart", SPLASH = "splash", APPS_BELOW = "appsBelow", HERO_TITLE = "heroTitle", MEM_PILL = "memPill", STOCK_OFF = "stockOff", KEY_FILTER = "keyFilter", VOL_SMOOTH = "volSmooth", FAV_BOTTOM = "favBottom", SHELF = "shelf",
            ORDER = "order", AUTOSTART_BOOT = "autostartBoot", ICONS = "icons",
            STYLE = "style", CLOCK_POS = "clockPos", CLOCK_SIZE = "clockSize", CLOCK_FONT = "clockFont",
            W_CITY = "weatherCity", W_LAT = "weatherLat", W_LON = "weatherLon",
            W_TEMP = "weatherTemp", W_CODE = "weatherCode", W_TS = "weatherTs", W_ERR = "weatherErr";

    /** Home screen look: tiles (clock on top, rows of apps), a big clock with a dock, or
     *  «Витрина»: the chosen app's colours fill the screen, big icons in a row below. */
    static final int STYLE_TILES = 0, STYLE_CLOCK = 1, STYLE_SHOWCASE = 2;
    /** App pictures: banners in wide tiles and icons in square ones / icons everywhere / banners. */
    static final int ICONS_AUTO = 0, ICONS_ON = 1, ICONS_BANNERS = 2, ICONS_SMALL = 3;
    /** Theme changes by itself (review request): off, every hour, every day. */
    static final int SKIN_AUTO_OFF = 0, SKIN_AUTO_HOUR = 1, SKIN_AUTO_DAY = 2;
    static final int CLOCK_LEFT = 0, CLOCK_CENTER = 1;
    /** System font families for the clock: thin, light, regular, condensed, bold. */
    static final String[] CLOCK_FONTS = {"sans-serif-thin", "sans-serif-light", "sans-serif",
            "sans-serif-condensed", "sans-serif-medium"};
    /** 2.14: real weights where the TV can (Android 9+): some TVs have no «sans-serif-thin» or
     *  «-medium» file and every choice looked the same (a tester: «шрифт не меняется»). */
    static android.graphics.Typeface clockFace(int i) {
        if (i == 3) return android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            int[] w = {100, 300, 400, 0, 800};
            return android.graphics.Typeface.create(android.graphics.Typeface.create("sans-serif",
                    android.graphics.Typeface.NORMAL), w[i], false);
        }
        if (i == 4) return android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD);
        return android.graphics.Typeface.create(CLOCK_FONTS[i], android.graphics.Typeface.NORMAL);
    }
    static final String[] CLOCK_FONT_NAMES = {T.t("Тонкий"), T.t("Лёгкий"), T.t("Обычный"), T.t("Узкий"), T.t("Жирный")};

    /** Where the HDMI/tuner row goes: above favourites, under all apps, or nowhere. */
    static final int INPUTS_TOP = 0, INPUTS_BOTTOM = 1, INPUTS_HIDDEN = 2;

    /** Animation level: full, soft (smaller and slower), off (instant, for weak TVs). */
    static final int ANIM_FULL = 0, ANIM_SOFT = 1, ANIM_OFF = 2;
    /** Tile size: compact (7 per row), normal (6), large (5). */
    static final int TILES_COMPACT = 0, TILES_NORMAL = 1, TILES_LARGE = 2;

    final SharedPreferences sp;
    private final Context app;

    Prefs(Context c) {
        app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        Lang.apply(sp); // 2.62: the owner's language before any text is asked for
    }

    /** 2.62: the launcher's language, "" = as the TV. */
    String lang()            { return sp.getString("lang", ""); }
    void setLang(String v)   { sp.edit().putString("lang", v == null ? "" : v).apply(); Lang.apply(sp); }

    Skin skin() {
        Skin s = Skin.custom(Skin.byId(sp.getString(SKIN, "midnight")), themeBg(), themeAccent());
        Fest f = fest();
        if (f == null) return s;
        // 2.89: the owner's own accent and background stand over a look's colours («при
        // использовании оформления не даёт сменить акцентный цвет»: the row changed, the screen not)
        Skin fs = f.skin(s);
        int ac = themeAccent(), bg = themeBg();
        // 3.30: a ready theme picked while a look is on: its accent stands over the look's («Подсветка:
        // цвет темы» and «Под цвет темы» did not change with the theme: Alexey Boyko)
        if (ac < 0 && sp.getBoolean("skinOver", false)) fs = Skin.accented(fs, s.accent);
        if (ac < 0 && bg < 0) return fs;
        return Skin.custom(fs, bg, ac);
    }
    /** 2.75 «Оформление»: "auto" (by the dates), "off", or a look's id. */
    /** 3.35 «Чистый режим» (TVCleanzer Pro): no prayer times, holidays, horoscope, live wallpapers or
     *  festive looks, on the screen or in the settings. What the owner had chosen is kept, only hidden. */
    boolean clean()          { return sp.getBoolean("clean", false); }
    void setClean(boolean v) { sp.edit().putBoolean("clean", v).apply(); }
    /** 3.36 (TVCleanzer Pro): the selected app's picture large over «Витрина»; the tile tilts as it is chosen. */
    boolean cinema()         { return sp.getBoolean("cinema", false); }
    void setCinema(boolean v) { sp.edit().putBoolean("cinema", v).apply(); }
    boolean tilt()           { return sp.getBoolean("tilt", false); }
    void setTilt(boolean v)  { sp.edit().putBoolean("tilt", v).apply(); }
    String festChoice()      { return sp.getString("fest", Fest.AUTO); }
    void setFestChoice(String v) {
        String n = v == null || v.isEmpty() ? Fest.AUTO : v;
        SharedPreferences.Editor e = sp.edit().putString("fest", n);
        if (!n.equals(festChoice())) e.putBoolean("skinOver", false); // a new look: its own colours
        e.apply();
    }
    /** The look shown now, null — none. */
    /** 2.81: the looks' sounds (a fire crackling, fireworks banging) — off until the owner wants them. */
    boolean festSound()      { return sp.getBoolean("festSound", false); }
    /** 2.95: the look's sound, % of its own level (FoxEye: «можно только отключить, но нельзя убавить»). */
    int festVol()            { return clamp(sp.getInt("festVol", 100), 10, 200); }
    void setFestVol(int v)   { sp.edit().putInt("festVol", clamp(v, 10, 200)).apply(); }
    /** 2.95 «Подсветка витрины»: 0 off, 1 soft (default), 2 strong (as before 2.95). */
    int heroGlow()           { return clamp(sp.getInt("heroGlow", 1), 0, 2); }
    void setHeroGlow(int v)  { sp.edit().putInt("heroGlow", clamp(v, 0, 2)).apply(); }
    /** 2.95 favourites on «Все приложения»: 0 on top (as before), 1 none (in the list with the rest), 2 below all. */
    int gridFav()            { return clamp(sp.getInt("gridFav", 0), 0, 2); }
    void setGridFav(int v)   { sp.edit().putInt("gridFav", clamp(v, 0, 2)).apply(); }
    void setFestSound(boolean v) { sp.edit().putBoolean("festSound", v).apply(); }
    /** 2.85: a look's decorations over the owner's own wallpaper, its photograph left out (Alexander:
     *  «новогоднее оформление применить со своей картинкой»). */
    boolean festOwn()        { return sp.getBoolean("festOwn", false); }
    void setFestOwn(boolean v) { sp.edit().putBoolean("festOwn", v).apply(); }
    /** 2.96 «Только украшения»: with the look off (or «Авто» kept off by the owner's wallpaper),
     *  the season's snow and garland still go over the plain theme or the wallpaper, without the
     *  look's picture and colours (january73: «гирлянда и снег не появляются ни на стандартной
     *  теме, ни на своей картинке»). */
    boolean festDecor()      { return !clean() && sp.getBoolean("festDecor", false); }
    void setFestDecor(boolean v) { sp.edit().putBoolean("festDecor", v).apply(); }
    /** 2.85: parts of a look switched off one by one («отключать снег… или летучих мышек»): "look:part|…". */
    boolean festHidden(String look, String part) { return ("|" + sp.getString("festOff", "") + "|").contains("|" + look + ":" + part + "|"); }
    void setFestHidden(String look, String part, boolean hide) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        for (String x : sp.getString("festOff", "").split("\\|")) if (!x.isEmpty()) set.add(x);
        if (hide) set.add(look + ":" + part); else set.remove(look + ":" + part);
        sp.edit().putString("festOff", android.text.TextUtils.join("|", set)).apply();
    }
    /** What the home screen is redrawn for when it changes. */
    String festKey()         { return festOwn() + "/" + (festOwn() && ownBackground()) + "/" + sp.getString("festOff", ""); }
    Fest fest() {
        if (clean()) return null;
        try {
            String ch = festChoice();
            // 2.83: «Авто» never covers what the owner put there himself — a look is a photograph over
            // the whole screen now, not snow over the wallpaper as it was in 2.75
            if (Fest.AUTO.equals(ch) && ownBackground() && !festOwn()) return null;
            return Fest.active(app, ch);
        } catch (Throwable t) { return null; }
    }
    private static String ownKey;
    private static long ownAt;
    private static boolean own;
    /** The owner's own wallpaper, video or home photos are on. Asked for with every colour, so the
     *  files are looked at once in ten seconds, and at once when a new one arrives. */
    boolean ownBackground() {
        String key = wallpaperRev() + "/" + photoRev() + "/" + homePhotos() + "/" + liveWallOn();
        long up = android.os.SystemClock.uptimeMillis();
        synchronized (Prefs.class) {
            if (key.equals(ownKey) && up - ownAt < 10_000) return own;
        }
        boolean v;
        try {
            v = Wallpaper.exists(app) || (liveWallOn() && LiveWall.exists(app))
                    || (homePhotos() && Photos.count(app) > 0);
        } catch (Throwable t) { v = false; }
        synchronized (Prefs.class) { ownKey = key; ownAt = up; own = v; }
        return v;
    }
    /** A ready theme: its own colours again (the owner's background and accent let go). */
    void setSkin(Skin s)     {
        SharedPreferences.Editor e = sp.edit();
        // the phone sends the theme with everything else: only another one is a choice
        if (!s.id.equals(sp.getString(SKIN, "midnight"))) e.putBoolean("skinOver", true);
        e.putString(SKIN, s.id).putInt("themeBg", -1).putInt("themeAccent", -1).apply();
    }
    /** 2.06: the owner's background / accent from Skin's palette, -1 = the ready theme's. */
    int themeBg()            { return clamp(sp.getInt("themeBg", -1), -1, Skin.PAL_TOP.length - 1); }
    void setThemeBg(int v)   { sp.edit().putInt("themeBg", clamp(v, -1, Skin.PAL_TOP.length - 1)).apply(); }
    int themeAccent()        { return clamp(sp.getInt("themeAccent", -1), -1, Skin.PAL_ACCENT.length - 1); }
    void setThemeAccent(int v) { sp.edit().putInt("themeAccent", clamp(v, -1, Skin.PAL_ACCENT.length - 1)).apply(); }
    /** 2.06: the colour under the cursor: 0 white, 1 the accent, 2 light yellow, 3 light blue. */
    // 2.08: «Время намаза»
    boolean prayerOn()       { return !clean() && sp.getBoolean("prayerOn", false); }
    /** 3.10: «Религии» — the Christian (Orthodox) and the Catholic holidays over the clock. */
    boolean holOrth()        { return !clean() && sp.getBoolean("holOrth", false); }
    void setHolOrth(boolean v) { sp.edit().putBoolean("holOrth", v).apply(); }
    /** 3.14: «Экадаши», see {@link Ekadashi}. */
    boolean holEk()          { return !clean() && sp.getBoolean("holEk", false); }
    void setHolEk(boolean v) { sp.edit().putBoolean("holEk", v).apply(); }
    boolean holCath()        { return !clean() && sp.getBoolean("holCath", false); }
    void setHolCath(boolean v) { sp.edit().putBoolean("holCath", v).apply(); }
    void setPrayerOn(boolean v) { sp.edit().putBoolean("prayerOn", v).apply(); }
    int prayerMethod()       { return clamp(sp.getInt("prayerMethod", 0), 0, Prayer.METHODS.length - 1); }
    void setPrayerMethod(int v) { sp.edit().putInt("prayerMethod", clamp(v, 0, Prayer.METHODS.length - 1)).apply(); }
    boolean prayerHanafi()   { return sp.getBoolean("prayerHanafi", false); }
    void setPrayerHanafi(boolean v) { sp.edit().putBoolean("prayerHanafi", v).apply(); }
    boolean prayerSunrise()  { return sp.getBoolean("prayerSunrise", true); }
    void setPrayerSunrise(boolean v) { sp.edit().putBoolean("prayerSunrise", v).apply(); }
    /** 0 no sound, 1 a short signal, 2 the owner's own azan from the phone. */
    int prayerSound()        { return clamp(sp.getInt("prayerSound", 1), 0, 2); }
    void setPrayerSound(int v) { sp.edit().putInt("prayerSound", clamp(v, 0, 2)).apply(); }
    /** Bits by Prayer index: which prayers sound and show the plate (the sunrise never). */
    int prayerBells()        { return sp.getInt("prayerBells", 0b111101) & 0b111101; }
    void setPrayerBells(int v) { sp.edit().putInt("prayerBells", v & 0b111101).apply(); }
        /** How dark the column's ground is: 0 the home's glass, 1…5 black at 20/40/60/80/95 %. */
    int prayerBg()           { return clamp(sp.getInt("prayerBg", 3), 0, 5); }
    void setPrayerBg(int v)  { sp.edit().putInt("prayerBg", clamp(v, 0, 5)).apply(); }
    /** The column's size: 0…4 = 80/100/120/140/160 %. */
    int prayerSize()         { return clamp(sp.getInt("prayerSize", 1), 0, 4); }
    void setPrayerSize(int v) { sp.edit().putInt("prayerSize", clamp(v, 0, 4)).apply(); }
    /** Up (−) or down (+) from beside the clock, in steps of 16 dp. */
    int prayerShift()        { return clamp(sp.getInt("prayerShift", 0), -6, 6); }
    void setPrayerShift(int v) { sp.edit().putInt("prayerShift", clamp(v, -6, 6)).apply(); }
    int prayerFix()          { return clamp(sp.getInt("prayerFix", 0), -15, 15); }
    void setPrayerFix(int v) { sp.edit().putInt("prayerFix", clamp(v, -15, 15)).apply(); }

    // ── 3.19: «Гороскоп» (Horoscope) ──
    boolean horoOn()         { return sp.getBoolean("horoOn", false); }
    void setHoroOn(boolean v) { sp.edit().putBoolean("horoOn", v).apply(); }
    /** Up to four signs, always one at least. */
    List<String> horoSigns() { return horoList("horoSigns", Horoscope.SIGNS, Horoscope.MAX_SIGNS); }
    void setHoroSigns(String csv) { sp.edit().putString("horoSigns", csv).apply(); }
    List<String> horoTopics() { return horoList("horoTopics", Horoscope.TOPICS, Horoscope.TOPICS.length); }
    void setHoroTopics(String csv) { sp.edit().putString("horoTopics", csv).apply(); }
    private List<String> horoList(String key, String[] known, int max) {
        List<String> out = new ArrayList<>(), all = java.util.Arrays.asList(known);
        for (String s : sp.getString(key, "").split(","))
            if (all.contains(s) && !out.contains(s) && out.size() < max) out.add(s);
        if (out.isEmpty()) out.add(known[0]);
        return out;
    }
    /** 0 one line, 1 short, 2 the whole text. */
    int horoSize()           { return clamp(sp.getInt("horoSize", 1), 0, 2); }
    void setHoroSize(int v)  { sp.edit().putInt("horoSize", clamp(v, 0, 2)).apply(); }
    /** Nine places, row by row from the top left; then small steps from there. */
    int horoPlace()          { return clamp(sp.getInt("horoPlace", 2), 0, 8); }
    void setHoroPlace(int v) { sp.edit().putInt("horoPlace", clamp(v, 0, 8)).putInt("horoDx", 0).putInt("horoDy", 0).apply(); }
    int horoDx()             { return clamp(sp.getInt("horoDx", 0), -12, 12); }
    void setHoroDx(int v)    { sp.edit().putInt("horoDx", clamp(v, -12, 12)).apply(); }
    int horoDy()             { return clamp(sp.getInt("horoDy", 0), -12, 12); }
    void setHoroDy(int v)    { sp.edit().putInt("horoDy", clamp(v, -12, 12)).apply(); }
    int horoBg()             { return clamp(sp.getInt("horoBg", 3), 0, 5); }
    void setHoroBg(int v)    { sp.edit().putInt("horoBg", clamp(v, 0, 5)).apply(); }
    /** 2.23: minutes added to each of the six times on its own (Prayer index order), as the
     *  owner's mosque or app has it (a tester in Nazran: Zuhr 12:20 there, 11:55 here). */
    static final int ADJ_MAX = 90;
    int[] prayerAdj() {
        int[] out = new int[6];
        String[] s = sp.getString("prayerAdj", "").split(",");
        for (int i = 0; i < 6 && i < s.length; i++) {
            try { out[i] = clamp(Integer.parseInt(s[i].trim()), -ADJ_MAX, ADJ_MAX); } catch (Exception ignored) {}
        }
        return out;
    }
    void setPrayerAdj(int[] v) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) { if (i > 0) b.append(','); b.append(clamp(i < v.length ? v[i] : 0, -ADJ_MAX, ADJ_MAX)); }
        sp.edit().putString("prayerAdj", b.toString()).apply();
    }
    String prayerAdjText() {
        int[] a = prayerAdj();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) { if (i > 0) b.append(','); b.append(a[i]); }
        return b.toString();
    }
    /** 2.10: more light colours under the cursor (Alexander: «на цвет выделения добавь цветов»);
     *  index 1 is the theme's accent, the rest fixed. White stays the default. */
    static final int[] SEL_COLORS = {0xFFFFFFFF, 0, 0xFFFDE68A, 0xFF7DD3FC, 0xFF86EFAC, 0xFFF9A8D4, 0xFFC4B5FD, 0xFFFDBA74, 0xFFD1D5DB};
    int themeSel()           { return clamp(sp.getInt("themeSel", 0), 0, SEL_COLORS.length - 1); }
    void setThemeSel(int v)  { sp.edit().putInt("themeSel", clamp(v, 0, SEL_COLORS.length - 1)).apply(); }
    int selColor() {
        int i = themeSel();
        return i == 1 ? skin().accent : SEL_COLORS[i];
    }
    /** 2.99 «Цвет часов»: the clock, date and weather on the home (Forest666: on light live wallpapers
     *  «погоду на фоне плохо видно»). 0 white (as before), 1 the accent, then fixed, dark ones last. */
    static final int[] CLOCK_INKS = {0xFFFFFFFF, 0, 0xFFFDE68A, 0xFF7DD3FC, 0xFF86EFAC, 0xFFF9A8D4, 0xFFFDBA74, 0xFF1F2937, 0xFF000000};
    /** 2.99 «Часы поверх приложений» (see ClockOver). Off until the owner wants it. */
    boolean clockOver()      { return sp.getBoolean("clockOver", false); }
    void setClockOver(boolean v) { sp.edit().putBoolean("clockOver", v).apply(); }
    /** 0 top right, 1 top left, 2 bottom right, 3 bottom left. */
    int clockOverCorner()    { return clamp(sp.getInt("clockOverCorner", 0), 0, 3); }
    void setClockOverCorner(int v) { sp.edit().putInt("clockOverCorner", clamp(v, 0, 3)).apply(); }
    int clockOverSize()      { return clamp(sp.getInt("clockOverSize", 1), 0, 2); }
    void setClockOverSize(int v) { sp.edit().putInt("clockOverSize", clamp(v, 0, 2)).apply(); }
    int clockOverAlpha()     { return clamp(sp.getInt("clockOverAlpha", 1), 0, 3); }
    void setClockOverAlpha(int v) { sp.edit().putInt("clockOverAlpha", clamp(v, 0, 3)).apply(); }
    /** Apps where the line is not shown (games, cinemas): "pkg|pkg". */
    java.util.Set<String> clockOverSkipSet() {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
        for (String x : sp.getString("clockOverSkip", "").split("\\|")) if (!x.isEmpty()) s.add(x);
        return s;
    }
    /** 3.21: apps that never get into «Продолжить просмотр» (Denis: his IPTV player). */
    java.util.Set<String> watchSkipSet() {
        java.util.Set<String> s = new java.util.LinkedHashSet<>();
        for (String x : sp.getString("watchSkip", "").split("\\|")) if (!x.isEmpty()) s.add(x);
        return s;
    }
    void setWatchSkipSet(java.util.Set<String> s) { sp.edit().putString("watchSkip", android.text.TextUtils.join("|", s)).apply(); }
    boolean clockOverSkip(String pkg) { return pkg != null && clockOverSkipSet().contains(pkg); }
    void setClockOverSkipSet(java.util.Set<String> s) { sp.edit().putString("clockOverSkip", android.text.TextUtils.join("|", s)).apply(); }
    int clockInkIdx()        { return clamp(sp.getInt("clockInk", 0), 0, CLOCK_INKS.length - 1); }
    void setClockInkIdx(int v) { sp.edit().putInt("clockInk", clamp(v, 0, CLOCK_INKS.length - 1)).apply(); }
    int clockInk() {
        int i = clockInkIdx();
        return i == 1 ? skin().accent : CLOCK_INKS[i];
    }
    boolean clock24()        { return sp.getBoolean(CLOCK24, true); }
    void setClock24(boolean v) { sp.edit().putBoolean(CLOCK24, v).apply(); }
    /** true: names always under tiles; false: only for the focused tile (like tvOS). */
    boolean labelsAlways()   { return sp.getBoolean(LABELS, false); }
    void setLabelsAlways(boolean v) { sp.edit().putBoolean(LABELS, v).apply(); }

    int anim()               { return light() ? ANIM_OFF : clamp(sp.getInt(ANIM, ANIM_FULL), 0, 2); }
    void setAnim(int v)      { sp.edit().putInt(ANIM, clamp(v, 0, 2)).apply(); }
    /** Focus ring in the skin's accent colour instead of white. */
    boolean ringAccent()     { return sp.getBoolean(RING_ACCENT, false); }
    /** 0.89: no frame round the selected app at all — it only grows (an owner's request). */
    boolean ringOff()        { return sp.getBoolean("ringOff", false); }
    void setRingOff(boolean v) { sp.edit().putBoolean("ringOff", v).apply(); }
    /** 0.92 «Свечение»: a soft halo in the app's own colour instead of a frame. */
    /*  3.22: in «Лёгкий режим» too, the halo is still and costs nothing between key presses. */
    boolean ringGlow()       { return sp.getBoolean("ringGlow", false); }
    void setRingGlow(boolean v) { sp.edit().putBoolean("ringGlow", v).apply(); }
    /** «Точка» (1.23, an owner's picture): a small blue dot beside the selected app, no frame. */
    boolean ringDot()        { return sp.getBoolean("ringDot", false); }
    void setRingDot(boolean v) { sp.edit().putBoolean("ringDot", v).apply(); }
    /** 0.99: «ОЗУ 1,1 / 1,7 ГБ» beside the memory icon while it is selected (owners: it covers the city). */
    boolean memLabel()       { return sp.getBoolean("memLabel", true); }
    void setMemLabel(boolean v) { sp.edit().putBoolean("memLabel", v).apply(); }
    /** 1.22: the clock, the date and the weather on the home screen; off leaves only the icons
     *  (an owner: «вообще не было надписей, только иконки приложений»). */
    boolean showClock()      { return sp.getBoolean("showClock", true); }
    /** 1.40: the phone's remote over Wi-Fi (LanRemote), on unless switched off on the TV. */
    boolean lanRemote()      { return sp.getBoolean("lanRemote", true); }
    void setLanRemote(boolean v) { sp.edit().putBoolean("lanRemote", v).apply(); }
    /** 1.38: the weather block's day and date bold (UMID) or thin (small TVs blur bold text). */
    boolean dateBold()       { return sp.getBoolean("dateBold", true); }
    /** 1.46 «Дополнительно» (all off by default): the Bluetooth remote's charge next to its icon,
     *  the «Сейчас играет» card, rain / snow / fog over the wallpaper. */
    /** 1.46: ⚙ and ⋯ in the clock home's dock; off — they sit in the top right corner. */
    boolean dockButtons()    { return sp.getBoolean("dockButtons", true); }
    void setDockButtons(boolean v) { sp.edit().putBoolean("dockButtons", v).apply(); }
    boolean btBattery()      { return sp.getBoolean("btBattery", false); }
    void setBtBattery(boolean v) { sp.edit().putBoolean("btBattery", v).apply(); }
    boolean nowPlaying()     { return !light() && sp.getBoolean("nowPlaying", false); }
    void setNowPlaying(boolean v) { sp.edit().putBoolean("nowPlaying", v).apply(); }
    boolean weatherFx()      { return !light() && sp.getBoolean("weatherFx", false); }
    /** 2.31 «Продолжить просмотр»: the row (2.52: off by default — the owner: experimental, turned on in the settings), where it stands (0 above the
     *  favourites, 1 below them), cards with the title under them or the picture only. */
    boolean watchRow()       { return !light() && sp.getBoolean("watchRow", false); }
    void setWatchRow(boolean v) { sp.edit().putBoolean("watchRow", v).apply(); }
    int watchPos()           { return clamp(sp.getInt("watchPos", 0), 0, 1); }
    void setWatchPos(int v)  { sp.edit().putInt("watchPos", clamp(v, 0, 1)).apply(); }
    boolean watchCompact()   { return sp.getBoolean("watchCompact", false); }
    void setWatchCompact(boolean v) { sp.edit().putBoolean("watchCompact", v).apply(); }
    /** 2.33: how many cards: 0 Авто (by the screen's size), else 3–5. */
    int watchMax()           { int v = sp.getInt("watchMax", 0); return v == 3 || v == 4 || v == 5 ? v : 0; }
    void setWatchMax(int v)  { sp.edit().putInt("watchMax", v).apply(); }
    void setWeatherFx(boolean v) { sp.edit().putBoolean("weatherFx", v).apply(); }
    /** 1.42: a power button in the top corner (a chat wish: switch off / restart from home). */
    boolean powerIcon()      { return sp.getBoolean("powerIcon", false); }
    /** 2.20: «Значки» up top as they were before 2.02 — 46 dp, and beside the clock instead of a row above it (UMID). */
    boolean topBig()         { return sp.getBoolean("topBig", false); }
    void setTopBig(boolean v) { sp.edit().putBoolean("topBig", v).apply(); }
    boolean topLevel()       { return sp.getBoolean("topLevel", false); }
    void setTopLevel(boolean v) { sp.edit().putBoolean("topLevel", v).apply(); }
    void setPowerIcon(boolean v) { sp.edit().putBoolean("powerIcon", v).apply(); }
    /** 1.41: the city's name beside the weather (a chat wish: the weather without it). */
    boolean showCity()       { return sp.getBoolean("showCity", true); }
    void setShowCity(boolean v) { sp.edit().putBoolean("showCity", v).apply(); }
    /** 2.94: «пасмурно» beside the temperature; off leaves «+6°» alone (АДИ: «слишком длинно»). */
    boolean showSky()        { return sp.getBoolean("showSky", true); }
    void setShowSky(boolean v) { sp.edit().putBoolean("showSky", v).apply(); }
    /** 1.41: the app the corner's VPN icon opens, chosen by the owner ("" = not chosen). */
    String vpnApp()          { return sp.getString("vpnApp", ""); }
    void setVpnApp(String p) { sp.edit().putString("vpnApp", p == null ? "" : p).apply(); }
    void setDateBold(boolean v) { sp.edit().putBoolean("dateBold", v).apply(); }
    void setShowClock(boolean v) { sp.edit().putBoolean("showClock", v).apply(); }
    void setRingAccent(boolean v) { sp.edit().putBoolean(RING_ACCENT, v).apply(); }
    int tileSize()           { return clamp(sp.getInt(TILES, TILES_NORMAL), 0, 2); }
    void setTileSize(int v)  { sp.edit().putInt(TILES, clamp(v, 0, 2)).apply(); }
    /** How much the own photo is darkened, percent (0–90). */
    /** 1.96: how dark the settings panel is over the home screen: 0 the most see-through … 4 solid. */
    /** 3.08: 5 is no transparency at all (an owner over a bright festive photo: «как сделать
     *  непрозрачным? ослепну»); the default is 30 % instead of 50 %. */
    int panelDim()           { return clamp(sp.getInt("panelDim", 3), 0, 5); }
    void setPanelDim(int v)  { sp.edit().putInt("panelDim", clamp(v, 0, 5)).apply(); }
    int wallDim()            { return clamp(sp.getInt(WALL_DIM, 40), 0, 90); }
    void setWallDim(int v)   { sp.edit().putInt(WALL_DIM, clamp(v, 0, 90)).apply(); }
    /** Slowly drifting accent glow behind the home screen (skins without a photo). */
    boolean ambient()        { return !light() && sp.getBoolean(AMBIENT, true); }
    void setAmbient(boolean v) { sp.edit().putBoolean(AMBIENT, v).apply(); }
    int inputsPos()          { return clamp(sp.getInt(INPUTS_POS, INPUTS_TOP), 0, 2); }
    void setInputsPos(int v) { sp.edit().putInt(INPUTS_POS, clamp(v, 0, 2)).apply(); }
    /** Favourites: 0 = one scrolling row, 4/5/6 = a grid with that many per row (several rows). */
    int favCols()            { int v = sp.getInt(FAV_COLS, 0); return v == 4 || v == 5 || v == 6 ? v : 0; }
    void setFavCols(int v)   { sp.edit().putInt(FAV_COLS, v == 4 || v == 5 || v == 6 ? v : 0).apply(); }
    /** App opened when the TV is switched on ("" = just this home screen). */
    String autostart()       { return sp.getString(AUTOSTART, ""); }
    void setAutostart(String pkg) { sp.edit().putString(AUTOSTART, pkg == null ? "" : pkg).apply(); }
    /** 3.33 «Всегда главный экран»: after sleep too, over a channel or HDMI the TV woke up on (hakxer,
     *  speedracer). Kept beside the autostart: that one is «» then, and older code reads it right. */
    boolean homeAlways()     { return autostart().isEmpty() && sp.getBoolean("homeAlways", false); }
    /** The choice in «При включении ТВ» as one word: «home», a package, «input:…» or «». */
    String powerOn()         { return homeAlways() ? "home" : autostart(); }
    void setPowerOn(String v) {
        boolean home = "home".equals(v);
        sp.edit().putBoolean("homeAlways", home).putString(AUTOSTART, home || v == null ? "" : v).apply();
    }
    /** 3.33 «Сообщать о новых версиях»: see LauncherUpdate. */
    boolean updTell()        { return sp.getBoolean("updTell", false); }
    void setUpdTell(boolean v) { sp.edit().putBoolean("updTell", v).putLong("updAt", 0).apply(); }
    long updAt()             { return sp.getLong("updAt", 0); }
    void setUpdAt(long v)    { sp.edit().putLong("updAt", v).apply(); }
    int updTold()            { return sp.getInt("updTold", 0); }
    void setUpdTold(int v)   { sp.edit().putInt("updTold", v).apply(); }
    int autostartBoot()      { return sp.getInt(AUTOSTART_BOOT, -1); }
    void setAutostartBoot(int boot) { sp.edit().putInt(AUTOSTART_BOOT, boot).apply(); }
    /** Own order of the "Apps" grid (packages; the rest follow alphabetically). */
    /** «ТВ»: the app the owner chose to show live TV ('' = found by itself, see [Inputs]). */
    String tvApp()           { return sp.getString("tvApp", ""); }
    /** 3.25 «Приложение вверху»: always in the top bar, one press away ('' = none). */
    String topApp()          { return sp.getString("topApp", ""); }
    void setTopApp(String p) { sp.edit().putString("topApp", p == null ? "" : p).apply(); }
    /** 3.25 «Увеличение при выборе: Сильное» (Евгений: for people who see poorly). */
    boolean bigFocus()       { return sp.getBoolean("bigFocus", false); }
    void setBigFocus(boolean v) { sp.edit().putBoolean("bigFocus", v).apply(); }
    void setTvApp(String p)  { sp.edit().putString("tvApp", p == null ? "" : p).apply(); }

    List<String> order() {
        String s = sp.getString(ORDER, "");
        return s.isEmpty() ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }
    void setOrder(List<String> keys) { sp.edit().putString(ORDER, TextUtils.join(",", keys)).apply(); }

    int style()              { return clamp(sp.getInt(STYLE, STYLE_TILES), 0, 2); }
    void setStyle(int v)     { sp.edit().putInt(STYLE, clamp(v, 0, 2)).apply(); }
    int icons()              { return clamp(sp.getInt(ICONS, ICONS_AUTO), 0, 3); }
    void setIcons(int v)     { sp.edit().putInt(ICONS, clamp(v, 0, 3)).apply(); }
    int skinAuto()           { return clamp(sp.getInt("skinAuto", SKIN_AUTO_OFF), 0, 2); }
    void setSkinAuto(int v)  { sp.edit().putInt("skinAuto", clamp(v, 0, 2)).putLong("skinAt", System.currentTimeMillis()).apply(); }
    /** Live background: seconds for one drift (0 = by the animation setting, 14 / 22 s). */
    int ambientSec()         { int v = sp.getInt("ambientSec", 0); return v <= 0 ? 0 : clamp(v, 4, 300); }
    void setAmbientSec(int v) { sp.edit().putInt("ambientSec", v <= 0 ? 0 : clamp(v, 4, 300)).apply(); }

    /** «Кнопки пульта»: remote key code → app package. */
    java.util.Map<Integer, String> keyMap() {
        java.util.Map<Integer, String> m = new java.util.HashMap<>();
        for (String part : sp.getString("keyMap", "").split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            try { m.put(Integer.parseInt(part.substring(0, eq)), part.substring(eq + 1)); } catch (NumberFormatException ignored) {}
        }
        return m;
    }
    private void saveKeys(java.util.Map<Integer, String> m) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<Integer, String> e : m.entrySet()) {
            if (b.length() > 0) b.append(';');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        sp.edit().putString("keyMap", b.toString()).apply();
    }
    void putKey(int code, String pkg) { java.util.Map<Integer, String> m = keyMap(); m.put(code, pkg); saveKeys(m); }
    void removeKey(int code)          { java.util.Map<Integer, String> m = keyMap(); m.remove(code); saveKeys(m); }

    /** Time for the next theme? Then it moves on to the next one and says true. */
    boolean nextSkinIfDue() {
        int mode = skinAuto();
        if (mode == SKIN_AUTO_OFF) return false;
        long at = sp.getLong("skinAt", 0), now = System.currentTimeMillis();
        long period = mode == SKIN_AUTO_HOUR ? 3600_000L : 24 * 3600_000L;
        if (at > 0 && now - at < period) return false;
        Skin cur = skin();
        int i = 0;
        for (int k = 0; k < Skin.ALL.length; k++) if (Skin.ALL[k].id.equals(cur.id)) i = k;
        sp.edit().putString(SKIN, Skin.ALL[(i + 1) % Skin.ALL.length].id).putInt("themeBg", -1).putInt("themeAccent", -1)
                .putLong("skinAt", now).apply();
        return at > 0; // the very first check only starts the clock
    }
    int clockPos()           { return clamp(sp.getInt(CLOCK_POS, CLOCK_CENTER), 0, 1); }
    void setClockPos(int v)  { sp.edit().putInt(CLOCK_POS, clamp(v, 0, 1)).apply(); }
    /** Clock size, percent of the standard size (60–180). */
    int clockSize()          { return clamp(sp.getInt(CLOCK_SIZE, 100), 60, 180); }
    void setClockSize(int v) { sp.edit().putInt(CLOCK_SIZE, clamp(v, 60, 180)).apply(); }
    int clockFont()          { return clamp(sp.getInt(CLOCK_FONT, 0), 0, CLOCK_FONTS.length - 1); }
    void setClockFont(int v) { sp.edit().putInt(CLOCK_FONT, clamp(v, 0, CLOCK_FONTS.length - 1)).apply(); }

    boolean hasWeather()     { return !weatherCity().isEmpty(); }
    String weatherCity()     { return sp.getString(W_CITY, ""); }
    /** 2.26: the city as shown — in the TV's language when Weather found that name (an owner
     *  in Austria: German interface, «Вена» typed on a Russian phone). */
    String cityName() {
        String c = weatherCity();
        String key = sp.getString("cityLocKey", "");
        String loc = sp.getString("cityLoc", "");
        return !loc.isEmpty() && key.equals(c + "|" + java.util.Locale.getDefault().getLanguage()) ? loc : c;
    }
    String cityLocKey()      { return sp.getString("cityLocKey", ""); }
    void setCityLoc(String key, String name) { sp.edit().putString("cityLocKey", key).putString("cityLoc", name).apply(); }
    float weatherLat()       { return sp.getFloat(W_LAT, 0f); }
    float weatherLon()       { return sp.getFloat(W_LON, 0f); }
    int weatherTemp()        { return sp.getInt(W_TEMP, 0); }
    int weatherCode()        { return sp.getInt(W_CODE, 0); }
    long weatherTs()         { return sp.getLong(W_TS, 0); }
    /** Last failed fetch ("" = fine): shown in Settings and sent to the phone app. */
    String weatherError()    { return sp.getString(W_ERR, ""); }
    void setWeatherError(String e) { sp.edit().putString(W_ERR, e == null ? "" : e).apply(); }
    /** A new city (or "" to switch weather off); the old reading is dropped. */
    void setWeatherPlace(String city, float lat, float lon) {
        sp.edit().putString(W_CITY, city == null ? "" : city).putFloat(W_LAT, lat).putFloat(W_LON, lon)
                .putLong(W_TS, 0).remove(W_ERR).apply();
    }
    void setWeatherNow(int temp, int code) {
        sp.edit().putInt(W_TEMP, temp).putInt(W_CODE, code).putLong(W_TS, System.currentTimeMillis())
                .remove(W_ERR).apply();
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    boolean hasFavorites()   { return sp.contains(FAVORITES); }
    List<String> favorites() {
        String raw = sp.getString(FAVORITES, "");
        List<String> out = new ArrayList<>();
        if (!TextUtils.isEmpty(raw)) out.addAll(Arrays.asList(raw.split(",")));
        return out;
    }
    void setFavorites(List<String> keys) {
        sp.edit().putString(FAVORITES, TextUtils.join(",", keys)).apply();
    }
    void resetFavorites()    { sp.edit().remove(FAVORITES).apply(); }

    long wallpaperRev()      { return sp.getLong(WALL_REV, 0); }
    /** Photo frame: seconds per photo (10 s … 10 min). */
    int photoSec()           { return clamp(sp.getInt(PHOTO_SEC, 30), 10, 600); }
    void setPhotoSec(int v)  { sp.edit().putInt(PHOTO_SEC, clamp(v, 10, 600)).apply(); }
    /** The home background changes through the photos too (off by default). */
    boolean homePhotos()     { return !light() && sp.getBoolean(HOME_PHOTOS, false); }
    /** Music in the photo frame (when there are tracks); on unless the owner turned it off. */
    boolean frameMusic()     { return sp.getBoolean(FRAME_MUSIC, true); }
    /** 2.23: the screensaver plays the live wallpaper (off until the owner turns it on). */
    boolean frameLive()      { return !clean() && sp.getBoolean(FRAME_LIVE, false); }
    void setFrameLive(boolean v) { sp.edit().putBoolean(FRAME_LIVE, v).apply(); }
    /** «Живые обои» (0.61+): the phone's video behind the home screen, when there is one. */
    boolean liveWallOn()     { return !clean() && !light() && sp.getBoolean("liveWallOn", true); }
    void setLiveWallOn(boolean v) { sp.edit().putBoolean("liveWallOn", v).apply(); }
    /** 1.05: the clip's own sound on the home screen (an owner: a fireplace without its crackle). */
    /** 2.98: several live wallpapers take turns (off by default: only who wants it). */
    boolean liveRotate()     { return sp.getBoolean("liveRotate", false); }
    void setLiveRotate(boolean v) { sp.edit().putBoolean("liveRotate", v).apply(); }
    /** Minutes each live wallpaper stays before the next one (1…240, 10 by default). */
    int liveRotateMin()      { return clamp(sp.getInt("liveRotateMin", 10), 1, 240); }
    void setLiveRotateMin(int v) { sp.edit().putInt("liveRotateMin", clamp(v, 1, 240)).apply(); }
    /** Whose turn it is now (taken modulo the number of videos). */
    /** 3.02: the rotation waits for the playing video to reach its end (a subscriber: «пускай
     *  начатое видео идёт до конца», videos with sound were cut mid-word). */
    /** 3.02: what holding Home does: 0 running apps (as before), 1 our home, 2 nothing (a MiTV-AFMU0
     *  owner: «стандартное поведение при долгом нажатии… никак не отключить»). */
    int homeHold()           { return clamp(sp.getInt("homeHold", 0), 0, 2); }
    void setHomeHold(int v)  { sp.edit().putInt("homeHold", clamp(v, 0, 2)).apply(); }

    boolean liveFinish()     { return sp.getBoolean("liveFinish", true); }
    void setLiveFinish(boolean v) { sp.edit().putBoolean("liveFinish", v).apply(); }

    int liveIndex()          { return Math.max(0, sp.getInt("liveIndex", 0)); }
    void setLiveIndex(int v) { sp.edit().putInt("liveIndex", Math.max(0, v) % 100000).apply(); }
    boolean liveSound()      { return sp.getBoolean("liveSound", false); }
    void setLiveSound(boolean v) {
        // the phone's switch (on/off): on keeps the level picked on the TV, or 25 %
        int vol = v ? (liveVol() > 0 ? liveVol() : 25) : 0;
        sp.edit().putBoolean("liveSound", v).putInt("liveVol", vol).apply();
    }
    /** 2.29: how loud the clip is, in percent, 0 = silent (a tester: too loud at the old 70 %).
     *  Before 2.29 only on/off: on becomes 25 %. */
    int liveVol() {
        return sp.contains("liveVol") ? Math.max(0, Math.min(100, sp.getInt("liveVol", 25))) : (liveSound() ? 25 : 0);
    }
    void setLiveVol(int v) { sp.edit().putInt("liveVol", v).putBoolean("liveSound", v > 0).apply(); }
    void setFrameMusic(boolean v) { sp.edit().putBoolean(FRAME_MUSIC, v).apply(); }
    /** Loading screen with the logo while the launcher starts. */
    boolean splash()         { return !light() && sp.getBoolean(SPLASH, true); }

    /** 2.55 «Лёгкий режим» for weak TVs (Андрей: «минимум анимации, без живых обоев, всё, что
     *  виснет»): the heavy things read as off while it is on; what the owner chose stays stored and
     *  comes back when it is switched off. The settings screen and the phone see the stored
     *  choices ([ignoreLight]), so nothing is overwritten by the light values. */
    boolean ignoreLight;
    boolean light()          { return !ignoreLight && sp.getBoolean("light", false); }
    boolean lightOn()        { return sp.getBoolean("light", false); }
    void setLight(boolean v) { sp.edit().putBoolean("light", v).apply(); }
    void setSplash(boolean v) { sp.edit().putBoolean(SPLASH, v).apply(); }
    /** Tiles style: the app grid starts on the second screen (only favourites on the first). */
    boolean appsBelow()      { return sp.getBoolean(APPS_BELOW, false); }
    /** «Витрина»: the focused app's name in large letters above the tiles (0.33+). */
    boolean heroTitle()      { return sp.getBoolean(HERO_TITLE, true); }
    /** Top bar (0.61+): the greeting line, the clock size (0 large, 1 medium, 2 small), date and
     *  weather on one line beside the clock. */
    boolean greeting()       { return sp.getBoolean("greeting", true); }
    /** 3.09: «До Нового года: 6 дн 5 ч» over the clock in December, «С Новым годом!» on 1 January. */
    boolean nyCountdown()    { return sp.getBoolean("nyCountdown", true); }
    void setNyCountdown(boolean v) { sp.edit().putBoolean("nyCountdown", v).apply(); }
    void setGreeting(boolean v) { sp.edit().putBoolean("greeting", v).apply(); }
    int barClock()           { return clamp(sp.getInt("barClock", 0), 0, 2); }
    void setBarClock(int v)  { sp.edit().putInt("barClock", clamp(v, 0, 2)).apply(); }
    boolean oneLine()        { return sp.getBoolean("oneLine", false); }
    void setOneLine(boolean v) { sp.edit().putBoolean("oneLine", v).apply(); }
    void setHeroTitle(boolean v) { sp.edit().putBoolean(HERO_TITLE, v).apply(); }
    /** RAM pill on the home screen; pressing it closes background apps (0.36+). */
    boolean memPill()        { return sp.getBoolean(MEM_PILL, true); }
    /** 1.88: «Освобождать память при выходе домой» — for TVs short of memory (a MiTV-MOOQ0,
     *  1.8 GB: Home during a film showed our screen a minute or two later). Off unless chosen. */
    /** 1.88: «Матовое» glass under the apps below the favourites; on as it was (an owner: «второй
     *  бар убери — или тумблер, кому надо включит»). */
    boolean appsGlass()      { return sp.getBoolean("appsGlass", true); }
    /** 3.22 «Расстояние между приложениями: Плотное»: the cards stay as large, more in a row. */
    /** 3.24: 0 «Обычное», 1 «Среднее», 2 «Плотное» (DravenHeLL: «слишком близко, либо сделать три
     *  варианта»). Before 3.24 it was a switch: on means «Плотное», as it was. */
    int gridGap()            { return Math.max(0, Math.min(2, sp.getInt("gridGap", sp.getBoolean("gridTight", false) ? 2 : 0))); }
    void setGridGap(int v)   { sp.edit().putInt("gridGap", v).putBoolean("gridTight", v == 2).apply(); }
    boolean gridTight()      { return gridGap() > 0; }
    /** Between the cards, in dp: half way from «Плотное» to the ordinary grid. */
    int gridGapDp()          { return gridGap() == 1 ? 30 : 16; }
    /** 3.22 «Порядок приложений: По использованию» (see [UseOrder]); the owner's own order stays. */
    boolean sortUse()        { return sp.getBoolean("sortUse", false); }
    void setSortUse(boolean v) { sp.edit().putBoolean("sortUse", v).apply(); }
    List<String> useOrder() {
        String s = sp.getString("useOrder", "");
        return s.isEmpty() ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }
    long useOrderAt()        { return sp.getLong("useOrderAt", 0); }
    void setUseOrder(List<String> keys, long at) {
        sp.edit().putString("useOrder", TextUtils.join(",", keys)).putLong("useOrderAt", at).apply();
    }
    void setAppsGlass(boolean v) { sp.edit().putBoolean("appsGlass", v).apply(); }
    boolean freeOnHome()     { return sp.getBoolean("freeOnHome", false); }
    void setFreeOnHome(boolean v) { sp.edit().putBoolean("freeOnHome", v).apply(); }
    /** Only the gear up top, and it opens the TV's own settings (hold: the launcher's). A review
     *  asked for the cleanest look: no network pill, no «Настройки ТВ» pill. */
    boolean cleanBar()       { return sp.getBoolean("cleanBar", false); }
    /** 1.69: the launcher's gear in the «Плитки» top bar (Alexander: «только настройки ТВ»). */
    boolean gearTop()        { return sp.getBoolean("gearTop", true); }
    void setGearTop(boolean v) { sp.edit().putBoolean("gearTop", v).apply(); }
    void setCleanBar(boolean v) { sp.edit().putBoolean("cleanBar", v).apply(); }
    void setMemPill(boolean v) { sp.edit().putBoolean(MEM_PILL, v).apply(); }
    /** Bluetooth pill in the top bar (0.63). */
    boolean btPill()         { return sp.getBoolean("btPill", true); }
    void setBtPill(boolean v) { sp.edit().putBoolean("btPill", v).apply(); }
    /** Top bar as round icons instead of words (network icon in a status colour) — owners
     *  who like it minimal asked for it (0.55+). */
    boolean barIcons()       { return sp.getBoolean("barIcons", false); }
    void setBarIcons(boolean v) { sp.edit().putBoolean("barIcons", v).apply(); }
    static final int BAR_WORDS = 0, BAR_ICONS = 1, BAR_MINI = 2;
    /** Top bar: words, round icons (0.55) or small icons in the screen's corner like a tablet's
     *  status bar (0.68, the default for everyone — owners asked for it «срочно»). */
    /** 1.71: «Надписи» gone — the words ran off the screen on smaller TVs (Alexander, Sergey):
     *  a saved «Надписи» shows the round icons. */
    // 1.97: «Текст» is back as a choice (a tester: «оставь мини значки и текст»)
    int barStyle()           { return clamp(sp.getInt("barStyle", BAR_MINI), 0, 2); }
    void setBarStyle(int v)  { sp.edit().putInt("barStyle", clamp(v, 0, 2)).apply(); }
    static final int FAV_FULL = 0, FAV_START = 1, FAV_CENTER = 2;
    /** «Рамка избранного» (one row of favourites, tiles home): as wide as its tiles on the left
     *  (default) or in the middle, or the whole width as before 0.68. */
    int favAlign()           { return clamp(sp.getInt("favAlign", FAV_START), 0, 2); }
    void setFavAlign(int v)  { sp.edit().putInt("favAlign", clamp(v, 0, 2)).apply(); }
    /** Glass under the clock, date and weather (0.68, off by default). */
    boolean clockGlass()     { return sp.getBoolean("clockGlass", false); }
    /** No names under the home screen's icons (0.83, an owner: the dock gets lower); the
     *  all-apps grid keeps them. */
    boolean noLabels()       { return sp.getBoolean("noLabels", false); }
    void setNoLabels(boolean v) { sp.edit().putBoolean("noLabels", v).apply(); }
    void setClockGlass(boolean v) { sp.edit().putBoolean("clockGlass", v).apply(); }
    /** «Избранное» / «Приложения» headings over the rows (0.55+). */
    boolean sectionTitles()  { return sp.getBoolean("sectionTitles", true); }
    void setSectionTitles(boolean v) { sp.edit().putBoolean("sectionTitles", v).apply(); }
    static final int SHAPE_ROUNDED = 0, SHAPE_CIRCLE = 1;
    /** App icons in «Иконки» / «Маленькие значки»: rounded squares or circles (0.55+). */
    int iconShape()          { return clamp(sp.getInt("iconShape", SHAPE_ROUNDED), 0, 1); }
    void setIconShape(int v) { sp.edit().putInt("iconShape", clamp(v, 0, 1)).apply(); }

    /** 3.03 «Стиль иконок» (a subscriber's request): the app's own picture / every icon on one
     *  plate / pictures tinted in the theme's colour. */
    static final int ISTYLE_ORIGINAL = 0, ISTYLE_PLATE = 1, ISTYLE_TINT = 2;
    int iconStyle()          { return clamp(sp.getInt("iconStyle", ISTYLE_ORIGINAL), 0, 2); }
    void setIconStyle(int v) { sp.edit().putInt("iconStyle", clamp(v, 0, 2)).apply(); }
    /** The plate: 0 the theme's tile colour, 1 glass, 2 graphite, 3 deep blue, 4 OLED black,
     *  5 light, 6 the owner's own colour (HEX from the phone app). */
    static final int PLATE_THEME = 0, PLATE_GLASS = 1, PLATE_CUSTOM = 6;
    static final int[] PLATE_COLORS = {0, 0xFFFFFFFF, 0xFF2A2E36, 0xFF10264A, 0xFF000000, 0xFFF1F3F6};
    int iconPlate()          { return clamp(sp.getInt("iconPlate", PLATE_THEME), 0, PLATE_CUSTOM); }
    void setIconPlate(int v) { sp.edit().putInt("iconPlate", clamp(v, 0, PLATE_CUSTOM)).apply(); }
    /** The owner's own plate colour, 0xRRGGBB. */
    int iconPlateRgb()       { return sp.getInt("iconPlateRgb", 0x1E293B) & 0xFFFFFF; }
    void setIconPlateRgb(int v) { sp.edit().putInt("iconPlateRgb", v & 0xFFFFFF).putInt("iconPlate", PLATE_CUSTOM).apply(); }
    /** How solid the plate is, in per cent (100 = no see-through). */
    int iconPlateAlpha()     { return clamp(sp.getInt("iconPlateAlpha", 100), 0, 100); }
    void setIconPlateAlpha(int v) { sp.edit().putInt("iconPlateAlpha", clamp(v, 0, 100)).apply(); }
    /** The plate's colour, opaque. */
    int iconPlateColor() {
        int i = iconPlate();
        if (i == PLATE_CUSTOM) return 0xFF000000 | iconPlateRgb();
        if (i == PLATE_THEME) return 0xFF000000 | skin().tile;
        return PLATE_COLORS[i];
    }
    static final int NIGHT_OFF = 0, NIGHT_ON = 1, NIGHT_SCHEDULE = 2;
    /** Night mode: a warm, dimmer screen over everything (drawn by the Home-key service). */
    int nightMode()          { return clamp(sp.getInt("nightMode", NIGHT_OFF), 0, 2); }
    void setNightMode(int v) { sp.edit().putInt("nightMode", clamp(v, 0, 2)).apply(); }
    /** Strength 1–5. */
    int nightLevel()         { return clamp(sp.getInt("nightLevel", 3), 1, 5); }
    void setNightLevel(int v) { sp.edit().putInt("nightLevel", clamp(v, 1, 5)).apply(); }
    /** Schedule, minutes after midnight: from (default 20:00) to (default 07:00). */
    int nightFrom()          { return clamp(sp.getInt("nightFrom", 20 * 60), 0, 24 * 60 - 1); }
    int nightTo()            { return clamp(sp.getInt("nightTo", 7 * 60), 0, 24 * 60 - 1); }
    void setNightFrom(int m) { sp.edit().putInt("nightFrom", clamp(m, 0, 24 * 60 - 1)).apply(); }
    void setNightTo(int m)   { sp.edit().putInt("nightTo", clamp(m, 0, 24 * 60 - 1)).apply(); }
    /** Night mode should be showing now. */
    boolean nightNow() {
        int m = nightMode();
        if (m == NIGHT_ON) return true;
        if (m != NIGHT_SCHEDULE) return false;
        java.util.Calendar c = java.util.Calendar.getInstance();
        int now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        int from = nightFrom(), to = nightTo();
        return from <= to ? now >= from && now < to : now >= from || now < to;
    }
    void setAppsBelow(boolean v) { sp.edit().putBoolean(APPS_BELOW, v).apply(); }
    /** With appsBelow: favourites sit at the bottom of the first screen, over the photo. */
    boolean favBottom()      { return sp.getBoolean(FAV_BOTTOM, false); }
    void setFavBottom(boolean v) { sp.edit().putBoolean(FAV_BOTTOM, v).apply(); }
    /** Every glass on the home screen (0.72: favourites, the dock, under the clock, the corner
     *  icons; before only the favourites): 0 light glass (default), 1 transparent, 2 dark. */
    static final int SHELF_GLASS = 0, SHELF_CLEAR = 1, SHELF_DARK = 2, SHELF_FROST = 3; // 3: 1.54 «Матовое»
    int shelf()              { return clamp(sp.getInt(SHELF, SHELF_GLASS), 0, 3); }
    void setShelf(int v)     { sp.edit().putInt(SHELF, clamp(v, 0, 3)).apply(); }
    /** 2.88: «Прозрачность стекла», 0–100 %, -1 as the glass style has it (NORD: the dock's
     *  glass in per cent). 100 % is no glass at all, 0 % the thickest. */
    int glassPct()           { return clamp(sp.getInt("glassPct", -1), -1, 100); }
    void setGlassPct(int v)  { sp.edit().putInt("glassPct", clamp(v, -1, 100)).apply(); }
    /** 2.88: «Часы: стеклянные цифры» (NORD): see-through digits with a light edge. */
    boolean glassDigits()    { return sp.getBoolean("glassDigits", false); }
    void setGlassDigits(boolean v) { sp.edit().putBoolean("glassDigits", v).apply(); }
    /** The TV's own home (Google TV) was switched off by TVCleanzer to keep this launcher. */
    boolean stockOff()       { return sp.getBoolean(STOCK_OFF, false); }
    void setStockOff(boolean v) { sp.edit().putBoolean(STOCK_OFF, v).apply(); }
    /** False when the phone app found that Home opens us by itself: the service then stops
     *  catching keys (that cost owners key repeat: Volume held moved one step). */
    boolean keyFilter()      { return sp.getBoolean(KEY_FILTER, true); }
    void setKeyFilter(boolean v) { sp.edit().putBoolean(KEY_FILTER, v).apply(); }
    /** «Громкость при зажатии → Меняется плавно»: the owner's word, above what the phone app and
     *  the Google TV keys would like. The key filter is what costs key repeat (held Volume moves
     *  one step); without it Home still lands on us, the service replaces the stock screen by its
     *  window. Not chosen yet: HomeKeyService.volumeFiltered decides by the TV. */
    boolean volSmoothSet()   { return sp.contains(VOL_SMOOTH); }
    /** The Home-key service has run and the owner has not switched it off since (BootReceiver
     *  puts it back after a reboot only then). */
    // 3.16: a new key: the old «no» was often the TV's doing, not the owner's (see onUnbind). Where
    // the service has ever run it is wanted again, once.
    boolean serviceWanted()  { return sp.getBoolean("serviceWanted316", sp.contains("serviceWanted")); }
    void setServiceWanted(boolean v) { sp.edit().putBoolean("serviceWanted316", v).apply(); }
    boolean volSmooth()      { return sp.getBoolean(VOL_SMOOTH, false); }
    /** 1.75: the TV changes the volume itself before our key filter sees the key, and again
     *  when the filter passes it on (TCL 55C745: «два деления»): -1 not known, 0 no, 1 yes,
     *  2 keeping does not help, 3 (2.71) the press is kept and the release passed. */
    int volTwice() {
        // 1.85: learned anew once — before 1.81 two quick taps were read as «the TV steps twice»
        // and the wrong answer stayed in the settings (short presses dead on a TCL)
        if (!sp.contains("volTwice185")) sp.edit().remove("volTwice").putBoolean("volTwice185", true).apply();
        return sp.getInt("volTwice", -1);
    }
    void setVolTwice(int v)  { sp.edit().putInt("volTwice", v).apply(); }
    /** 2.71: «press kept, release passed» (volTwice 3) was tried on this TV: it is tried once. */
    // 2.73: a key of its own — 2.71 gave the try up after one odd tap, and those TVs try again
    boolean volHalfTried()   { return sp.getBoolean("volHalfTried273", false); }
    void setVolHalfTried()   { sp.edit().putBoolean("volHalfTried273", true).apply(); }
    void setVolSmooth(boolean v) { sp.edit().putBoolean(VOL_SMOOTH, v).apply(); }
    /** 1.85: the one-time word about the volume going back to the TV. */
    boolean keysHintShown()  { return sp.getBoolean("keysHint185", false); }
    void setKeysHintShown()  { sp.edit().putBoolean("keysHint185", true).apply(); }
    static boolean xiaomi() {
        String m = android.os.Build.MANUFACTURER;
        return m != null && m.toLowerCase(java.util.Locale.ROOT).contains("xiaomi");
    }
    void setHomePhotos(boolean v) { sp.edit().putBoolean(HOME_PHOTOS, v).apply(); }
    long photoRev()          { return sp.getLong(PHOTO_REV, 0); }
    void bumpPhotos()        { sp.edit().putLong(PHOTO_REV, System.currentTimeMillis()).apply(); }
    /** The screensaver the TV had before the photo frame (to give it back). */
    String prevDream()       { return sp.getString(PREV_DREAM, ""); }
    void setPrevDream(String v) { sp.edit().putString(PREV_DREAM, v == null ? "" : v).apply(); }
    void bumpWallpaper()     { sp.edit().putLong(WALL_REV, System.currentTimeMillis()).apply(); }

    boolean kids()           { return sp.getBoolean(KIDS, false); }
    void setKids(boolean v)  { sp.edit().putBoolean(KIDS, v).apply(); }
    Set<String> kidsApps()   { return new HashSet<>(sp.getStringSet(KIDS_APPS, new HashSet<String>())); }
    void setKidsApps(Set<String> keys) { sp.edit().putStringSet(KIDS_APPS, new HashSet<>(keys)).apply(); }

    boolean hasPin()         { return sp.contains(PIN); }
    void setPin(String pin)  { sp.edit().putString(PIN, hash(pin)).apply(); }
    boolean checkPin(String pin) { return hasPin() && hash(pin).equals(sp.getString(PIN, "")); }

    private static String hash(String pin) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(("tvcleanzer:" + pin).getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return pin;
        }
    }

    Set<String> hidden()     { return new HashSet<>(sp.getStringSet(HIDDEN, new HashSet<String>())); }
    void setHidden(Set<String> keys) { sp.edit().putStringSet(HIDDEN, new HashSet<>(keys)).apply(); }
}
