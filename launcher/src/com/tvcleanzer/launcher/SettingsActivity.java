package com.tvcleanzer.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;

/** Launcher settings: everything the phone app sets, also from the remote (TVs without developer
 *  mode never meet the phone app), plus the TV screens that do what ADB does elsewhere. */
public class SettingsActivity extends Activity {
    private Prefs prefs;
    private LinearLayout root;
    private LinearLayout list;
    private int focusIndex;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        prefs.ignoreLight = true; // 2.55: the rows show the stored choices
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        setContentView(root);
        // 2.00: no blur behind (1.94–1.99). On a TV where it was on, the home screen beside the
        // panel went black (a tester's video); the see-through panel works everywhere
        build();
    }

    private boolean blur;

    private void blurRadius(int dp) {
        if (!blur || android.os.Build.VERSION.SDK_INT < 31) return;
        try { getWindow().setBackgroundBlurRadius(Ui.dp(this, dp)); } catch (Throwable ignored) {}
    }

    /** 1.94: a panel on the right over the live home screen (the home redraws under it as the
     *  values change); the sections first, OK opens one, Back returns. The same sections, in the
     *  same order, as in the phone app. */
    static volatile boolean showing;
    private static final String[] SECTIONS = {"look", "home", "top", "bg", "watch", "remote", "power", "kids", "horo", "prayer", "mem", "tv"};
    private String section;       // null: the list of sections
    private int sectionFocus;
    private boolean peek, peekClose;
    private View panel;
    private String pendingHint;   // a line under the name of the next row
    private int pendingIcon;      // a drawable at the left of the next row
    private int[] pendingDot;     // 2.03: a colour dot at the left of the next row: {fill, ring}
    private boolean pendingDotOn;
    private boolean focusWeather; // 2.13: «Город» on the prayer page lands on «Погода»
    private int pendingRadio = -1; // 2.04: a radio mark at the left of the next row: 1 chosen, 0 not

    @Override
    protected void onStart() {
        super.onStart();
        showing = true;
    }

    @Override
    protected void onStop() {
        showing = false;
        stoppedAt = android.os.SystemClock.uptimeMillis();
        super.onStop();
    }

    private static long stoppedAt = -10_000;
    /** 3.30: on screen now or a moment ago. */
    static boolean onScreen() { return showing || android.os.SystemClock.uptimeMillis() - stoppedAt < 1500; }

    private boolean slideIn = true, leaving;
    private int turn;             // +1 a section was opened, -1 back to the sections

    private int panelWidth() {
        return Math.round(getResources().getDisplayMetrics().widthPixels * 0.44f);
    }

    @Override
    public void onBackPressed() {
        if (pickLabels != null || multiNames != null) {
            pickLabels = null;
            multiNames = null;
            focusIndex = pickReturn;
            turn = -1;
            build();
            return;
        }
        if (section != null) {
            section = null;
            turn = -1;
            build();
            return;
        }
        // 1.96: and slides away the same way
        if (leaving) return;
        if (panel == null || prefs.anim() == 2) {
            finish();
            return;
        }
        leaving = true;
        blurRadius(0);
        panel.animate().translationX(panelWidth()).setDuration(200)
                .setInterpolator(new android.view.animation.AccelerateInterpolator()).withEndAction(this::finish).start();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    /** «Показать экран целиком»: the panel steps aside, any key brings it back. */
    private void setPeek(boolean on) {
        peek = on;
        peekClose = false;
        if (on) {
            if (panel != null) panel.setVisibility(View.INVISIBLE);
            blurRadius(0);
            Toast.makeText(this, T.t("Любая кнопка пульта вернёт настройки"), Toast.LENGTH_SHORT).show();
        } else {
            build();
        }
    }

    /** 3.16: the pointer of an air mouse at the edge scrolls (EdgeScroll). */
    private EdgeScroll edge;

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        if ((e.getSource() & android.view.InputDevice.SOURCE_CLASS_POINTER) != 0) {
            if (edge == null) edge = new EdgeScroll(this);
            edge.event(e);
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (edge != null) edge.stop();
        if (peek) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) peekClose = true;
            else if (e.getAction() == KeyEvent.ACTION_UP && peekClose) setPeek(false);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void build() {
        Skin skin = prefs.skin();
        root.removeAllViews();
        root.setBackground(null);
        root.setPadding(0, 0, 0, 0);
        if (!blur) root.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.56f));
        blurRadius(16);

        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        // 2.00: lower, clear of the home screen's top line seen through the panel (Alexander)
        // 2.09: a roomy title band — air above and below, the title larger than anything else
        // (Alexander's video: «увеличить и текст сделать посередине, больше, чем всё остальное»)
        p.setPadding(Ui.dp(this, 20), Ui.dp(this, 30), Ui.dp(this, 20), Ui.dp(this, 18));
        // 1.96: the owner sets how see-through the panel is (here or in the phone app)
        // 1.97: said in per cent of transparency, 90 … 10 (a tester: «лучше в процентах»)
        // 2.06: in the theme's own background colour, darker (Alexander: the theme changes everything)
        p.setBackgroundColor(Ui.panel(skin, new int[]{0x1A, 0x4D, 0x80, 0xB3, 0xE6, 0xFF}[prefs.panelDim()]));
        panel = p;
        root.addView(p, blur
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.44f));
        // 1.96: the panel slides in from the right edge the first time, not just appears
        if (slideIn) {
            slideIn = false;
            if (prefs.anim() != 2) {
                p.setTranslationX(panelWidth());
                p.animate().translationX(0).setDuration(280)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
            }
        }

        // 1.98: no small «ЛАУНЧЕР / НАСТРОЙКИ» line above the title (a tester: cleaner without it)
        TextView title = Ui.text(this, 30, 0xFFFFFFFF, "sans-serif-medium"); // 2.48: a size smaller (the owner)
        title.setText(pickLabels != null || multiNames != null ? pickTitle : section == null ? T.t("Настройки") : sectionName(section));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(this, 12);
        p.addView(title, tlp);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        sv.addView(list);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svlp.topMargin = Ui.dp(this, 24);
        p.addView(sv, svlp);

        if (multiNames != null) {
            multiRows(skin);
        } else if (pickLabels != null) {
            pickRows(skin);
        } else if (section == null) {
            // 3.26: in three parts (a tester: «сделай заголовки другим цветом, чтоб ориентир был лучше»)
            for (String id : SECTIONS) {
                if ("look".equals(id)) addHeader(skin, T.t("Как выглядит"));
                if ("watch".equals(id)) addHeader(skin, T.t("Как работает"));
                if ("horo".equals(id)) addHeader(skin, T.t("Дополнительно"));
                if ("prayer".equals(id) && prefs.clean()) continue; // 3.35
                if (!"horo".equals(id) || Horoscope.available(prefs)) addSection(skin, id);
            }
        } else {
            rows(skin, section);
        }
        pendingHint = null;
        // 1.97: a section comes in from the right, the list of sections comes back from the left
        // (a tester: «между настройками не выезжает»)
        if (turn != 0) {
            if (prefs.anim() != 2) {
                for (View t : new View[]{title, sv}) {
                    t.setTranslationX(turn * Ui.dp(this, 60));
                    t.setAlpha(0f);
                    t.animate().translationX(0).alpha(1f).setDuration(220)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
                }
            }
            turn = 0;
        }

        TextView foot = Ui.text(this, 11, 0xB8FFFFFF, "sans-serif");
        foot.setSingleLine(false);
        foot.setText(section == null
                ? T.t("ОК — открыть раздел · ◀ — показать экран целиком · Назад — закрыть")
                : pickLabels != null || multiNames != null ? T.t("ОК — выбрать · Назад — не менять")
                : T.t("ОК — выбрать · Назад — к разделам"));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Ui.dp(this, 10);
        flp.leftMargin = Ui.dp(this, 12);
        p.addView(foot, flp);

        int fi = Math.max(0, Math.min(section == null ? sectionFocus : focusIndex, list.getChildCount() - 1));
        while (fi < list.getChildCount() - 1 && !list.getChildAt(fi).isFocusable()) fi++;
        View v = list.getChildAt(fi);
        if (v != null) v.requestFocus();
    }

    private void addSection(Skin skin, final String id) {
        final int index = list.getChildCount();
        pendingHint = sectionSummary(id);
        pendingIcon = getResources().getIdentifier("set_" + id, "drawable", getPackageName());
        View row = addRow(skin, sectionName(id), "›", null);
        row.setOnClickListener(v -> {
            sectionFocus = index;
            focusIndex = 0;
            section = id;
            turn = 1;
            build();
        });
        row.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN || code != KeyEvent.KEYCODE_DPAD_LEFT) return false;
            sectionFocus = index;
            setPeek(true);
            return true;
        });
    }

    private static String sectionName(String id) {
        switch (id) {
            case "look": return T.t("Внешний вид");
            case "home": return T.t("Главный экран");
            case "watch": return T.t("Плеер и история");
            case "top": return T.t("Верхняя строка");
            case "bg": return T.t("Обои и фоторамка");
            case "remote": return T.t("Пульт и кнопки");
            case "power": return T.t("Включение и сон");
            case "kids": return T.t("Детский режим");
            case "mem": return T.t("Система");
            case "horo": return "Гороскоп"; // 3.19: Russian only, so not in the translations
            case "prayer": return T.t("Религии"); // 3.10: prayer times and the holidays
            default: return T.t("Телевизор");
        }
    }

    /** What the section is set to now, in a line under its name. */
    private String sectionSummary(String id) {
        switch (id) {
            case "look":
                return prefs.skin().name + " · " + pick(new String[]{T.t("Плитки"), T.t("Часы и док"), T.t("Витрина")}, prefs.style());
            case "home":
                return T.t("Размер плиток") + ": " + pick(new String[]{T.t("Мелкие"), T.t("Обычные"), T.t("Крупные")}, prefs.tileSize())
                        + " · " + T.t("ТВ и HDMI") + ": " + pick(new String[]{T.t("Вверху"), T.t("Внизу"), T.t("Скрыты")}, prefs.inputsPos());
            case "watch":
                // 2.38: its own section (a tester's video: not hidden among the background's rows)
                return (prefs.nowPlaying() ? T.t("Сейчас играет") + " · " : "")
                        + (!prefs.watchRow() ? T.t("Продолжить просмотр") + ": " + T.t("Скрыто")
                        : pick(new String[]{T.t("Над избранным"), T.t("Под избранным")}, prefs.watchPos())
                        + " · " + T.t("Сколько карточек") + ": " + (prefs.watchMax() > 0 ? String.valueOf(prefs.watchMax()) : T.t("Авто")));
            case "top":
                return T.t("Часы") + ": " + pick(new String[]{T.t("Крупные"), T.t("Средние"), T.t("Мелкие")}, prefs.barClock())
                        + " · " + T.t("Погода") + ": " + (prefs.hasWeather() ? prefs.cityName() : T.t("Выключена"));
            case "bg": {
                int n = Photos.count(this);
                return T.t("Обои") + ": " + (Wallpaper.exists(this) ? T.t("Своё фото") : T.t("Тема"))
                        + (n > 0 ? " · " + T.f("Фото: {0}", n) : "");
            }
            case "remote":
                return T.t("Громкость при зажатии") + ": "
                        + (HomeKeyService.volumeFiltered(this, prefs) ? T.t("Шагами") : T.t("Плавно"));
            case "power":
                return autostartName() + " · " + T.t("Ночной режим") + ": "
                        + pick(new String[]{T.t("Выключен"), T.t("Всегда"), T.t("По расписанию")}, prefs.nightMode());
            case "kids": {
                // 2.39: the kids' time in its own section (the approved mockup)
                if (!prefs.kids()) return prefs.hasPin() ? T.t("Выключен") : T.t("Настроить");
                int lim = KidsTime.limit(prefs), bed = KidsTime.bedFrom(prefs);
                return T.t("Включён") + (lim > 0 ? " · " + T.f("{0} в день", KidsTime.dur(lim * 60_000L)) : "")
                        + (bed >= 0 ? " · " + T.f("отбой {0}", KidsTime.hhmm(bed)) : "");
            }
            case "horo": {
                if (!prefs.horoOn()) return T.t("Выключено");
                StringBuilder s = new StringBuilder();
                for (String x : prefs.horoSigns()) s.append(s.length() > 0 ? ", " : "").append(Horoscope.SIGN_NAMES[Horoscope.signIndex(x)]);
                return s.toString();
            }
            case "prayer": {
                String r = (prefs.holOrth() ? T.t("Христианские праздники") + " · " : "") + (prefs.holCath() ? T.t("Католические праздники") + " · " : "")
                        + (prefs.holEk() ? T.t("Экадаши") + " · " : "") + (prefs.prayerOn() ? T.t("Время намаза") + " · " : "");
                return r.isEmpty() ? T.t("Выключено") : r.substring(0, r.length() - 3);
            }
            case "mem":
                return T.t("Язык") + " · " + T.t("Лёгкий режим") + ": " + (prefs.lightOn() ? T.t("Включён") : T.t("Выключен"));
            default:
                return "TVCleanzer Launcher " + version();
        }
    }

    private static String pick(String[] labels, int i) {
        return labels[Math.max(0, Math.min(i, labels.length - 1))];
    }

    private void rows(Skin skin, String id) {
        switch (id) {
            case "look": rowsLook(skin); break;
            case "home": rowsHome(skin); break;
            case "watch": rowsWatch(skin); break;
            case "top": rowsTop(skin); break;
            case "bg": rowsBg(skin); break;
            case "remote": rowsRemote(skin); break;
            case "power": rowsPower(skin); break;
            case "kids": rowsKids(skin); break;
            case "mem": rowsMem(skin); break;
            case "prayer": rowsPrayer(skin); break;
            case "horo": rowsHoro(skin); break;
            default: rowsTv(skin); break;
        }
    }

    private void lightHint() {
        if (prefs.lightOn()) pendingHint = T.t("Сейчас не действует: включён «Лёгкий режим».");
    }

    private void rowsLook(Skin skin) {
        addHeader(skin, T.t("Экран и тема"));
        addChoice(skin, T.t("Вид главного экрана"), new String[]{T.t("Плитки"), T.t("Часы и док"), T.t("Витрина")},
                prefs.style(), prefs::setStyle);
        final String[] skinNames = new String[Skin.ALL.length];
        int skinIdx = -1; // 2.69: -1 = a supporter's theme, set from the phone: not in this list
        for (int i = 0; i < Skin.ALL.length; i++) {
            skinNames[i] = Skin.ALL[i].name;
            if (Skin.ALL[i].id.equals(skin.id)) skinIdx = i;
        }
        // 2.03: each theme with its colour in the list (Alexander: «в темах бы сделать цвет»)
        // 2.06: «Цветовая тема» — a ready theme sets all three colours; the background, the accent
        // and the colour under the cursor can then be changed one by one (Alexander)
        final int[][] skinDots = new int[Skin.ALL.length][];
        for (int i = 0; i < Skin.ALL.length; i++) skinDots[i] = new int[]{Skin.ALL[i].bgBottom | 0xFF000000, Skin.ALL[i].accent};
        final boolean own = prefs.themeBg() >= 0 || prefs.themeAccent() >= 0;
        final String themeName = T.t("Готовая тема");
        final int themeCur = skinIdx;
        pendingHint = T.t("Ставит фон, акцент и выделение разом.");
        addRow(skin, themeName, own ? T.t("Своя") : themeCur < 0 ? skin.name : skinNames[themeCur], () -> {
            openPicker(themeName, skinNames, own ? -1 : themeCur, i -> prefs.setSkin(Skin.ALL[i]));
            pickDots = skinDots;
        });
        final int n = Skin.PAL_NAMES.length;
        final String[] bgNames = new String[n + 1], acNames = new String[n + 1];
        final int[][] bgDots = new int[n + 1][], acDots = new int[n + 1][];
        Skin base = Skin.byId(skin.id);
        bgNames[0] = acNames[0] = T.t("Как в теме");
        bgDots[0] = new int[]{0x80FFFFFF, base.bgBottom};
        acDots[0] = new int[]{base.accent, base.accent};
        for (int i = 0; i < n; i++) {
            bgNames[i + 1] = acNames[i + 1] = Skin.PAL_NAMES[i];
            bgDots[i + 1] = new int[]{0x80FFFFFF, Skin.PAL_BOTTOM[i]};
            acDots[i + 1] = new int[]{Skin.PAL_ACCENT[i], Skin.PAL_ACCENT[i]};
        }
        final String bgTitle = T.t("Цвет фона"), acTitle = T.t("Акцентный цвет"), selTitle = T.t("Цвет выделения");
        pendingDot = new int[]{0x80FFFFFF, skin.bgBottom};
        addRow(skin, bgTitle, bgNames[prefs.themeBg() + 1], () -> {
            openPicker(bgTitle, bgNames, prefs.themeBg() + 1, i -> prefs.setThemeBg(i - 1));
            pickDots = bgDots;
        });
        pendingDot = new int[]{skin.accent, skin.accent};
        addRow(skin, acTitle, acNames[prefs.themeAccent() + 1], () -> {
            openPicker(acTitle, acNames, prefs.themeAccent() + 1, i -> prefs.setThemeAccent(i - 1));
            pickDots = acDots;
        });
        final String[] selNames = {T.t("Белый"), T.t("Цвет акцента"), T.t("Светло-жёлтый"), T.t("Голубой"),
                T.t("Мятный"), T.t("Светло-розовый"), T.t("Лавандовый"), T.t("Персиковый"), T.t("Светло-серый")};
        final int[][] selDots = new int[selNames.length][];
        for (int i = 0; i < selDots.length; i++)
            selDots[i] = new int[]{0x40000000, i == 1 ? skin.accent : Prefs.SEL_COLORS[i]};
        pendingDot = new int[]{0x40000000, prefs.selColor()};
        addRow(skin, selTitle, selNames[prefs.themeSel()], () -> {
            openPicker(selTitle, selNames, prefs.themeSel(), prefs::setThemeSel);
            pickDots = selDots;
        });
        addChoice(skin, T.t("Менять тему автоматически"), new String[]{T.t("Нет"), T.t("Каждый час"), T.t("Каждый день")},
                prefs.skinAuto(), prefs::setSkinAuto);
        if (!prefs.clean()) addHeader(skin, T.t("Оформление"));
        // 2.75 «Оформление»: festive and themed looks — colours and moving decorations
        if (!prefs.clean()) {
            final Fest[] fs = Fest.all(this);
            final String[] names = new String[fs.length + 2];
            names[0] = T.t("Авто");
            names[1] = T.t("Выключено");
            int cur = Fest.AUTO.equals(prefs.festChoice()) ? 0 : 1;
            for (int i = 0; i < fs.length; i++) {
                names[i + 2] = fs[i].name;
                if (fs[i].id.equals(prefs.festChoice())) cur = i + 2;
            }
            pendingHint = T.t("Праздничный вид главного экрана: свои цвета и живые украшения. «Авто» включает его по праздникам.")
                    + " " + T.t("Если стоят свои обои, видео или фото, «Авто» их не закрывает.");
            addChoice(skin, T.t("Картинка"), names, cur,
                    i -> prefs.setFestChoice(i == 0 ? Fest.AUTO : i == 1 ? Fest.OFF : fs[i - 2].id));
            final Fest now = prefs.fest();
            if (now != null) {
                java.util.LinkedHashSet<String> parts = new java.util.LinkedHashSet<>();
                for (int i = 0; i < now.layers.length(); i++) {
                    org.json.JSONObject lo = now.layers.optJSONObject(i);
                    if (lo != null && !lo.optString("name").isEmpty()) parts.add(lo.optString("name"));
                }
                for (final String part : parts) {
                    addToggle(skin, now.name + ": " + T.t(part), !prefs.festHidden(now.id, part), T.t("Показывать"), T.t("Скрыто"),
                            v -> prefs.setFestHidden(now.id, part, !v));
                }
            }
            // 2.85 (Alexander, chat: «новогоднее оформление… со своей картинкой», «отключать снег или летучих мышек»)
            pendingHint = T.t("Украшения оформления идут поверх ваших обоев, видео или фото. Картинка оформления не показывается.");
            addToggle(skin, T.t("Поверх моих обоев"), prefs.festOwn(), T.t("Включено"), T.t("Выключено"), prefs::setFestOwn);
            pendingHint = T.t("Когда оформление выключено: снег и гирлянда сезона поверх обычной темы или своих обоев, без картинки и цветов оформления.");
            addToggle(skin, T.t("Только снег и гирлянда"), prefs.festDecor(), T.t("Включено"), T.t("Выключено"), prefs::setFestDecor);
            // 2.81 (Sergey: «камин… и звук потрескивания», «салют со звуком»)
            pendingHint = T.t("Камин потрескивает, салют хлопает, ветер и море шумят. Только на главном экране, тихо.");
            addToggle(skin, T.t("Звук"), prefs.festSound(), T.t("Включён"), T.t("Выключен"), prefs::setFestSound);
            if (prefs.festSound()) {
                final int[] vols = {25, 50, 100, 150, 200};
                addChoice(skin, T.t("Громкость звука"), new String[]{"25%", "50%", "100%", "150%", "200%"},
                        indexOf(vols, prefs.festVol()) < 0 ? 2 : indexOf(vols, prefs.festVol()), i -> prefs.setFestVol(vols[i]));
            }
        }
        if (prefs.clean()) { // 3.36: TVCleanzer Pro
            addHeader(skin, "Pro");
            if (prefs.style() == Prefs.STYLE_SHOWCASE)
                addToggle(skin, T.t("Большая картинка"), prefs.cinema(), T.t("Включено"), T.t("Выключено"), prefs::setCinema);
            addToggle(skin, T.t("Наклон плитки"), prefs.tilt(), T.t("Включено"), T.t("Выключено"), prefs::setTilt);
        }
        addHeader(skin, T.t("Выбранная плитка"));
        addChoice(skin, T.t("Рамка"),
                new String[]{T.t("Белая"), T.t("Цвет темы"), T.t("Без рамки"), T.t("Свечение"), T.t("Точка")},
                prefs.ringDot() ? 4 : prefs.ringGlow() ? 3 : prefs.ringOff() ? 2 : prefs.ringAccent() ? 1 : 0, v -> {
                    prefs.setRingDot(v == 4);
                    prefs.setRingGlow(v == 3);
                    prefs.setRingOff(v == 2);
                    if (v < 2) prefs.setRingAccent(v == 1);
                });
        pendingHint = T.t("Сильное: выбранная плитка заметно крупнее остальных. Удобно, если плохо видно с дивана.");
        addChoice(skin, T.t("Увеличение"), new String[]{T.t("Обычное"), T.t("Сильное")},
                prefs.bigFocus() ? 1 : 0, v -> prefs.setBigFocus(v == 1));
        addHeader(skin, T.t("Стекло"));
        addChoice(skin, T.t("Вид стекла"), new String[]{T.t("Светлое"), T.t("Прозрачное"), T.t("Тёмное"), T.t("Матовое")},
                prefs.shelf(), prefs::setShelf);
        if (prefs.shelf() != Prefs.SHELF_CLEAR) {
            final int[] pv = {-1, 0, 25, 50, 75, 90, 100};
            final String[] pcts = {T.t("Как в стиле"), "0 %", "25 %", "50 %", "75 %", "90 %", "100 %"};
            int gp = prefs.glassPct(), gi = 0;
            for (int i = 1; i < pv.length; i++) if (gp >= 0 && Math.abs(pv[i] - gp) < Math.abs(pv[gi] - gp)) gi = i;
            if (gp >= 0 && gi == 0) gi = 1;
            addChoice(skin, T.t("Прозрачность стекла"), pcts, gi, v -> prefs.setGlassPct(pv[v]));
        }
        if (prefs.shelf() == Prefs.SHELF_FROST && prefs.style() == Prefs.STYLE_TILES) {
            addToggle(skin, T.t("Стекло под приложениями"), prefs.appsGlass(), T.t("Включено"), T.t("Выключено"), prefs::setAppsGlass);
        }
        pendingHint = T.t("Насколько виден главный экран под этими настройками.");
        addChoice(skin, T.t("Прозрачность меню настроек"), new String[]{"90%", "70%", "50%", "30%", "10%", "0%"},
                prefs.panelDim(), i -> {
                    prefs.setPanelDim(i);
                    // 2.73: seen at once. It showed only when the settings were opened again
                    // (berger, TCL C645: «пункт не меняет ничего»)
                    if (panel != null) panel.setBackgroundColor(Ui.panel(prefs.skin(), new int[]{0x1A, 0x4D, 0x80, 0xB3, 0xE6, 0xFF}[prefs.panelDim()]));
                });
        addHeader(skin, T.t("Движение"));
        lightHint(); // 3.17: why the choice does nothing now (Optimus Prime, chat: «выбираешь одно, а активируется другое»)
        addChoice(skin, T.t("Анимации"), new String[]{T.t("Полные"), T.t("Мягкие"), T.t("Выключены")},
                prefs.anim(), prefs::setAnim);
        // 2.71: said what it is — taken for video wallpaper (a SaluteTV owner: «не работают живые обои»
        // with «Живой фон» switched on and off and no video on the TV)
        pendingHint = T.t("Цветные пятна темы медленно двигаются по фону. Это не видео: видео на фон отправляют с телефона (TVCleanzer → «Лаунчер» → «Обои»).");
        addToggle(skin, T.t("Живой фон"), prefs.ambient(), T.t("Включён"), T.t("Выключен"), prefs::setAmbient);
        final int[] speeds = {0, 8, 30, 90};
        addChoice(skin, T.t("Скорость живого фона"),
                new String[]{T.t("Авто"), T.t("Быстро"), T.t("Медленно"), T.t("Очень медленно")},
                indexOf(speeds, prefs.ambientSec()), i -> prefs.setAmbientSec(speeds[i]));
        pendingHint = T.t("Логотип, пока лаунчер загружается");
        lightHint(); // 3.22: off in «Лёгкий режим», and the row did not say so
        addToggle(skin, T.t("Заставка при запуске"), prefs.splash(), T.t("Включена"), T.t("Выключена"),
                prefs::setSplash);
    }

    private void rowsHome(Skin skin) {
        int hidden = prefs.hidden().size();
        // 3.17: «Религии» (was «Время намаза» here) is a section of its own in the list, as on the phone
        addHeader(skin, T.t("Плитки"));
        addChoice(skin, T.t("Размер плиток"), new String[]{T.t("Мелкие"), T.t("Обычные"), T.t("Крупные")},
                prefs.tileSize(), prefs::setTileSize);
        pendingHint = T.t("Плотное: значки почти того же размера, но ближе друг к другу, и в ряд помещается больше.");
        addChoice(skin, T.t("Расстояние между плитками"), new String[]{T.t("Обычное"), T.t("Среднее"), T.t("Плотное")},
                prefs.gridGap(), prefs::setGridGap);
        pendingHint = T.t("По использованию: чем чаще открываете, тем ближе к началу. Меняется раз в день. Избранное остаётся на месте.");
        addChoice(skin, T.t("Порядок"), new String[]{T.t("Свой"), T.t("По использованию")},
                prefs.sortUse() ? 1 : 0, v -> {
                    prefs.setSortUse(v == 1);
                    UseOrder.refresh(this, true);
                });
        if (prefs.style() == Prefs.STYLE_SHOWCASE) {
            addChoice(skin, T.t("Подсветка витрины"), new String[]{T.t("Выключена"), T.t("Слабая"), T.t("Сильная")},
                    prefs.heroGlow(), prefs::setHeroGlow);
        }
        addRow(skin, T.t("Скрытые приложения"), hidden == 0 ? T.t("Нет") : T.f("Скрыто: {0}", hidden), this::pickHidden);
        addHeader(skin, T.t("Значки"));
        addChoice(skin, T.t("Вид"),
                new String[]{T.t("Авто"), T.t("Иконки"), T.t("ТВ-баннеры"), T.t("Маленькие значки")},
                prefs.icons(), prefs::setIcons);
        if (prefs.icons() != Prefs.ICONS_BANNERS) {
            addChoice(skin, T.t("Форма"), new String[]{T.t("Скруглённые"), T.t("Круглые")},
                    prefs.iconShape(), prefs::setIconShape);
        }
        // 3.26: «Стиль иконок» and the plate's 100 % in one row: a tester could not find how to take
        // the plate off (it showed only after «Единая подложка» was picked)
        final int plateNow = prefs.iconStyle() == Prefs.ISTYLE_PLATE ? (prefs.iconPlateAlpha() == 0 ? 1 : 2)
                : prefs.iconStyle() == 0 ? 0 : 3;
        addChoice(skin, T.t("Фон под значком"), new String[]{T.t("Как есть"), T.t("Без фона"), T.t("Общая подложка"), T.t("Под цвет темы")},
                plateNow, i -> {
                    if (i == 1) prefs.setIconPlateAlpha(0);
                    if (i == 2 && prefs.iconPlateAlpha() == 0) prefs.setIconPlateAlpha(100);
                    prefs.setIconStyle(i == 0 ? 0 : i == 3 ? 2 : Prefs.ISTYLE_PLATE);
                });
        if (plateNow == 2) {
            addChoice(skin, T.t("Подложка"), new String[]{T.t("Цвет темы"), T.t("Стекло"), T.t("Графит"), T.t("Тёмно-синяя"),
                    T.t("Чёрная"), T.t("Светлая"), T.t("Свой цвет")}, prefs.iconPlate(), prefs::setIconPlate);
            final int[] opac = {100, 85, 70, 50, 30};
            addChoice(skin, T.t("Прозрачность подложки"), new String[]{"0%", "15%", "30%", "50%", "70%"},
                    Math.max(0, indexOf(opac, prefs.iconPlateAlpha())), i -> prefs.setIconPlateAlpha(opac[i]));
        }
        if (prefs.style() == Prefs.STYLE_CLOCK) {
            addToggle(skin, T.t("Значки ⚙ и ⋯ в доке"), prefs.dockButtons(), T.t("Показывать"),
                    T.t("Скрыты — они в правом верхнем углу"), prefs::setDockButtons);
        }
        addHeader(skin, T.t("Подписи"));
        addChoice(skin, T.t("Названия приложений"),
                new String[]{T.t("Всегда"), T.t("При наведении"), T.t("Скрыто")},
                prefs.noLabels() ? 2 : prefs.labelsAlways() ? 0 : 1, v -> {
                    prefs.setNoLabels(v == 2);
                    if (v != 2) prefs.setLabelsAlways(v == 0);
                });
        if (prefs.style() == Prefs.STYLE_SHOWCASE) {
            addToggle(skin, T.t("Название приложения над плитками"), prefs.heroTitle(), T.t("Показывать"), T.t("Скрыто"),
                    prefs::setHeroTitle);
        }
        addToggle(skin, T.t("Названия разделов"), prefs.sectionTitles(), T.t("Показывать"), T.t("Скрыто"), prefs::setSectionTitles);
        addHeader(skin, T.t("Избранное"));
        final int[] favSteps = {0, 4, 5, 6};
        addChoice(skin, T.t("Расположение"),
                new String[]{T.t("Один ряд"), T.f("Сетка по {0}", 4), T.f("Сетка по {0}", 5), T.f("Сетка по {0}", 6)},
                indexOf(favSteps, prefs.favCols()), i -> prefs.setFavCols(favSteps[i]));
        if (prefs.style() == Prefs.STYLE_CLOCK) {
            addChoice(skin, T.t("Избранное во «Все приложения»"), new String[]{T.t("Сверху"), T.t("Не показывать"), T.t("Внизу")},
                    prefs.gridFav(), prefs::setGridFav);
        }
        if (prefs.style() == Prefs.STYLE_TILES) {
            int place = !prefs.appsBelow() ? 0 : prefs.favBottom() ? 2 : 1;
            addChoice(skin, T.t("Остальные приложения"), new String[]{T.t("Сразу под избранным"),
                    T.t("На втором экране (кнопка ▼)"), T.t("На втором экране, избранное внизу")}, place, i -> {
                prefs.setAppsBelow(i > 0);
                prefs.setFavBottom(i == 2);
            });
            if (prefs.favCols() == 0) {
                // 1.86: two choices. «Слева» has been drawn in the middle since 1.62 and the row
                // offered a choice that changed nothing (owners: «два других ничего не меняют»)
                addChoice(skin, T.t("Рамка"), new String[]{T.t("Во всю ширину"), T.t("По центру")},
                        prefs.favAlign() == Prefs.FAV_FULL ? 0 : 1,
                        v -> prefs.setFavAlign(v == 0 ? Prefs.FAV_FULL : Prefs.FAV_CENTER));
            }
        } else if (prefs.style() == Prefs.STYLE_SHOWCASE) {
            // 1.81: «избранное внизу» in the showcase too (Алексей Бойко, Haier: it stayed up there)
            int place = !prefs.appsBelow() ? 0 : prefs.favBottom() ? 2 : 1;
            addChoice(skin, T.t("Остальные приложения"), new String[]{T.t("Сразу под избранным"),
                    T.t("На втором экране (кнопка ▼)"), T.t("На втором экране, избранное внизу")}, place, i -> {
                prefs.setAppsBelow(i > 0);
                prefs.setFavBottom(i == 2);
            });
        }
        addRow(skin, T.t("Избранное"), T.t("Сбросить"), () -> {
            prefs.resetFavorites();
            Toast.makeText(this, T.t("Избранное сброшено"), Toast.LENGTH_SHORT).show();
        });
        addHeader(skin, T.t("ТВ и HDMI"));
        // 3.30: a set-top box has nothing to show, and the row seemed broken (DravenHeLL, MiTV-AFMU0)
        try {
            if (Inputs.load(this).isEmpty()) pendingHint = T.t("Входов HDMI и ТВ здесь не найдено, показывать нечего. У приставок их обычно и нет.");
        } catch (Throwable ignored) {}
        addChoice(skin, T.t("Где показывать источники"), new String[]{T.t("Вверху"), T.t("Внизу"), T.t("Скрыты")},
                prefs.inputsPos(), prefs::setInputsPos);
        pendingHint = T.t("Например, Кинопоиск вместо эфира. Источник можно и добавить в избранное: удерживайте на нём ОК.");
        addRow(skin, T.t("Что открывать по «ТВ»"), prefs.tvApp().isEmpty() ? T.t("Автоматически") : Ui.appName(this, prefs.tvApp()),
                () -> Ui.pickApp(this, T.t("Что открывать по «ТВ»"), T.t("Автоматически"), prefs.tvApp(), v -> { prefs.setTvApp(v); build(); }));
    }

    private void rowsTop(Skin skin) {
        addHeader(skin, T.t("Часы"));
        addToggle(skin, T.t("Часы, дата и погода"), prefs.showClock(), T.t("Показывать"), T.t("Скрыто"), prefs::setShowClock);
        addToggle(skin, T.t("Формат"), prefs.clock24(), T.t("24 часа"), T.t("12 часов"), prefs::setClock24);
        if (prefs.style() == Prefs.STYLE_TILES) // 3.26: as on the phone; elsewhere «Размер» above does it
        addChoice(skin, T.t("Размер"), new String[]{T.t("Крупные"), T.t("Средние"), T.t("Мелкие")},
                prefs.barClock(), prefs::setBarClock);
        // 2.23: the phone's four sizes and names; on the tiles screen «Часы вверху» sizes the clock,
        // so this row shows there only for whoever changed it (a tester: sizes differ from the phone)
        final int[] sizes = {80, 100, 130, 160};
        if (prefs.style() != Prefs.STYLE_TILES || prefs.clockSize() != 100) {
            int si = 0;
            for (int i = 0; i < sizes.length; i++) if (Math.abs(sizes[i] - prefs.clockSize()) < Math.abs(sizes[si] - prefs.clockSize())) si = i;
            addChoice(skin, prefs.style() == Prefs.STYLE_TILES ? T.t("Размер часов") : T.t("Размер"), new String[]{T.t("Меньше"), T.t("Обычные"), T.t("Крупнее"), T.t("Огромные")},
                    si, i -> prefs.setClockSize(sizes[i]));
        }
        addChoice(skin, T.t("Шрифт"), Prefs.CLOCK_FONT_NAMES, prefs.clockFont(), prefs::setClockFont);
        addToggle(skin, T.t("Стеклянные цифры"), prefs.glassDigits(), T.t("Включены"), T.t("Выключены"), prefs::setGlassDigits);
        // 2.99 «Цвет часов» (Forest666: on light live wallpapers the weather was hard to read)
        {
            final String inkTitle = T.t("Цвет");
            final String[] inkNames = {T.t("Белый"), T.t("Цвет акцента"), T.t("Светло-жёлтый"), T.t("Голубой"),
                    T.t("Мятный"), T.t("Светло-розовый"), T.t("Персиковый"), T.t("Тёмно-серый"), T.t("Чёрный")};
            final int[][] inkDots = new int[inkNames.length][];
            for (int i = 0; i < inkDots.length; i++)
                inkDots[i] = new int[]{0x40FFFFFF, i == 1 ? skin.accent : Prefs.CLOCK_INKS[i]};
            pendingDot = new int[]{0x40FFFFFF, prefs.clockInk()};
            addRow(skin, inkTitle, inkNames[prefs.clockInkIdx()], () -> {
                openPicker(inkTitle, inkNames, prefs.clockInkIdx(), prefs::setClockInkIdx);
                pickDots = inkDots;
            });
        }
        if (prefs.style() == Prefs.STYLE_CLOCK) {
            addChoice(skin, T.t("Расположение"), new String[]{T.t("Слева"), T.t("По центру")},
                    prefs.clockPos() == Prefs.CLOCK_CENTER ? 1 : 0,
                    i -> prefs.setClockPos(i == 1 ? Prefs.CLOCK_CENTER : Prefs.CLOCK_LEFT));
        }
        addToggle(skin, T.t("Стекло под часами"), prefs.clockGlass(), T.t("Включено"), T.t("Выключено"), prefs::setClockGlass);
        addHeader(skin, T.t("Дата и погода"));
        String w = T.t("Выключена");
        if (prefs.hasWeather()) {
            String now = Weather.line(prefs);
            w = !prefs.weatherError().isEmpty() && prefs.weatherTs() == 0
                    ? T.f("{0}: нет связи ({1})", prefs.cityName(), prefs.weatherError())
                    : now != null ? now : T.f("{0}: загружается…", prefs.cityName());
        }
        if (focusWeather) { focusWeather = false; focusIndex = list.getChildCount(); }
        addRow(skin, T.t("Погода"), w, this::weatherCity);
        addToggle(skin, T.t("Расположение"), prefs.oneLine(), T.t("В одну строку"), T.t("Столбиком"), prefs::setOneLine);
        if (prefs.hasWeather()) {
            addToggle(skin, T.t("Название города"), prefs.showCity(), T.t("Показывать"), T.t("Скрыто"), prefs::setShowCity);
            addToggle(skin, T.t("Описание погоды"), prefs.showSky(), T.t("Показывать"), T.t("Скрыто"), prefs::setShowSky);
        }
        if (!prefs.oneLine()) {
            addToggle(skin, T.t("Шрифт даты"), prefs.dateBold(), T.t("Жирный"), T.t("Тонкий"), prefs::setDateBold);
        }
        addHeader(skin, T.t("Надписи над часами"));
        addToggle(skin, T.t("Приветствие"), prefs.greeting(), T.t("Показывать"), T.t("Скрыто"), prefs::setGreeting);
        pendingHint = T.t("В декабре над часами: сколько осталось до Нового года, 1 января — поздравление.");
        addToggle(skin, T.t("Отсчёт до Нового года"), prefs.nyCountdown(), T.t("Показывать"), T.t("Скрыто"), prefs::setNyCountdown);
        addHeader(skin, T.t("Значки вверху"));
        // «Часы» has no top bar, only the corner (0.98, an owner: «нажимаю — ничего не меняется»)
        if (!prefs.cleanBar() && prefs.style() != Prefs.STYLE_CLOCK) {
            // 1.71: «Надписи» gone (they ran off the screen on smaller TVs)
            addChoice(skin, T.t("Как показывать"), new String[]{T.t("Текст"), T.t("Значки"), T.t("Мини в углу")},
                    prefs.barStyle(), prefs::setBarStyle);
        }
        // 2.20: size and place of the round icons up top (UMID wanted them as before)
        if (prefs.barStyle() == Prefs.BAR_ICONS) {
            addChoice(skin, T.t("Размер"), new String[]{T.t("Обычные"), T.t("Крупные")},
                    prefs.topBig() ? 1 : 0, i -> prefs.setTopBig(i == 1));
        }
        if (prefs.barStyle() != Prefs.BAR_MINI) {
            addChoice(skin, T.t("Место значков"), new String[]{T.t("Над часами"), T.t("Рядом с часами")},
                    prefs.topLevel() ? 1 : 0, i -> prefs.setTopLevel(i == 1));
        }
        if (!prefs.cleanBar()) {
            pendingHint = T.t("Значок любого приложения рядом с Wi-Fi: всегда на месте, открывается одним нажатием.");
            addRow(skin, T.t("Приложение вверху"), prefs.topApp().isEmpty() ? T.t("Нет") : Ui.appName(this, prefs.topApp()),
                    () -> Ui.pickApp(this, T.t("Приложение вверху"), T.t("Нет"), prefs.topApp(), v -> { prefs.setTopApp(v); build(); }));
        }
        if (!prefs.cleanBar() && Bt.adapter(this) != null) {
            addToggle(skin, T.t("Bluetooth"), prefs.btPill(), T.t("Показывать"), T.t("Скрыто"), prefs::setBtPill);
        }
        // 1.67: a remote that never tells its charge (IR, most boxes' remotes): said so, not silence
        // (BlatikShin: «функция включается, но ничего не происходит»)
        boolean noLevel = prefs.btBattery() && Bt.battery(this) < 0;
        // 2.18: a plain switch; «не сообщает» goes to the hint (it was the «on» value: the row became
        // a two-choice list and the name was cut, a tester: «просто включение или выключение»)
        pendingHint = noLevel ? T.t("Пульт не сообщает заряд по Bluetooth — показать его не получится.")
                : T.t("Только для Bluetooth-пультов, которые сообщают заряд.");
        addToggle(skin, T.t("Заряд пульта"), prefs.btBattery(),
                T.t("Показывать"), T.t("Скрыто"), v -> {
            prefs.setBtBattery(v);
            if (v && Bt.battery(this) < 0) {
                Bt.refreshLegacy(this, null);
                getWindow().getDecorView().postDelayed(() -> {
                    if (isFinishing()) return;
                    if (Bt.battery(this) < 0) Toast.makeText(this, T.t("Пульт не сообщает заряд по Bluetooth — показать его не получится. Так бывает у ИК-пультов и у многих пультов приставок."), Toast.LENGTH_LONG).show();
                    build();
                }, 6000);
            }
        });
        addToggle(skin, T.t("Память"), prefs.memPill(), T.t("Показывать"), T.t("Скрыто"), prefs::setMemPill);
        if (prefs.memPill() && !prefs.cleanBar() && (prefs.barStyle() != Prefs.BAR_WORDS || prefs.style() == Prefs.STYLE_CLOCK)) {
            addToggle(skin, T.t("Цифры памяти при наведении"), prefs.memLabel(), T.t("Показывать"), T.t("Скрыто"), prefs::setMemLabel);
        }
        addToggle(skin, T.t("Кнопка питания"), prefs.powerIcon(), T.t("Показывать"), T.t("Скрыто"), prefs::setPowerIcon);
        if (!Vpn.apps(this).isEmpty()) {
            addRow(skin, T.t("Значок VPN открывает"), Vpn.chosenName(this), () -> Vpn.choose(this, this::build));
        }
        pendingHint = T.t("Убирает значки сети и «Настройки ТВ», остаётся одна шестерёнка.");
        addToggle(skin, T.t("Только шестерёнка вверху"), prefs.cleanBar(), T.t("Включено"), T.t("Выключено"), prefs::setCleanBar);
        // 1.69: the gear can go (Alexander: «только настройки ТВ»); the launcher's settings are
        // then a hold of OK on «Настройки ТВ»
        if (!prefs.cleanBar()) addToggle(skin, T.t("Шестерёнка лаунчера вверху"), prefs.gearTop(), T.t("Показывать"), T.t("Скрыто"), v -> {
            prefs.setGearTop(v);
            if (!v) Toast.makeText(this, T.t("Настройки лаунчера: удерживайте ОК на «Настройки ТВ»"), Toast.LENGTH_LONG).show();
        });
        addHeader(skin, T.t("Часы поверх приложений"));
        // 2.99 «Часы поверх приложений» (a subscriber's idea: the clock folds into a line in a corner
        // over IPTV, YouTube and the inputs, and opens up again at home)
        pendingHint = T.t("Время и погода одной строкой в углу поверх всех приложений: IPTV, YouTube, эфир, HDMI. На главном экране строки нет. Пульту не мешает.");
        addToggle(skin, T.t("Показывать"), prefs.clockOver(), T.t("Включено"), T.t("Выключено"), prefs::setClockOver);
        if (prefs.clockOver()) {
            if (HomeKeyService.running == null || android.os.Build.VERSION.SDK_INT < 22) {
                addRow(skin, T.t("Часам поверх приложений нужна служба «Домой»"), T.t("Включить"),
                        () -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
            addChoice(skin, T.t("Угол"), new String[]{T.t("Справа вверху"), T.t("Слева вверху"), T.t("Справа внизу"), T.t("Слева внизу")},
                    prefs.clockOverCorner(), prefs::setClockOverCorner);
            addChoice(skin, T.t("Размер"), new String[]{T.t("Мелкая"), T.t("Средняя"), T.t("Крупная")},
                    prefs.clockOverSize(), prefs::setClockOverSize);
            addChoice(skin, T.t("Подложка"), new String[]{T.t("Лёгкая"), T.t("Средняя"), T.t("Плотная"), T.t("Без фона")},
                    prefs.clockOverAlpha(), prefs::setClockOverAlpha);
            final int skipN = prefs.clockOverSkipSet().size();
            addRow(skin, T.t("Не показывать в приложениях"), skipN == 0 ? T.t("Нет") : String.valueOf(skipN), this::clockOverSkip);
        }
    }

    private void rowsBg(Skin skin) {
        addHeader(skin, T.t("Обои"));
        boolean hasWall = Wallpaper.exists(this);
        addRow(skin, T.t("Обои"), hasWall ? T.t("Своё фото") : T.t("Тема"), () -> startActivity(
                new Intent(this, FilesActivity.class).putExtra(FilesActivity.MODE, FilesActivity.WALLPAPER)));
        // 2.23: for the live wallpaper too, in the phone's steps (a tester: «этого пункта нет на ТВ»)
        if (hasWall || LiveWall.exists(this)) {
            final int[] dims = {0, 10, 20, 30, 40, 50, 60, 70, 80, 90};
            String[] dimNames = new String[dims.length];
            for (int i = 0; i < dims.length; i++) dimNames[i] = dims[i] + "%";
            addChoice(skin, T.t("Затемнение обоев"), dimNames, indexOf(dims, Math.round(prefs.wallDim() / 10f) * 10), i -> prefs.setWallDim(dims[i]));
        }
        if (hasWall) {
            addRow(skin, T.t("Убрать обои"), "", () -> {
                Wallpaper.delete(this);
                prefs.bumpWallpaper();
                Toast.makeText(this, T.t("Обои убраны"), Toast.LENGTH_SHORT).show();
            });
        }
        if (!prefs.clean()) addHeader(skin, T.t("Живые обои"));
        if (!prefs.clean() && !LiveWall.exists(this)) {
            // 2.71: the row is there before the first video too, or nobody learns it exists
            pendingHint = T.t("Видео вместо фона. Отправьте его с телефона: TVCleanzer → «Лаунчер» → «Обои».");
            addRow(skin, T.t("Живые обои"), T.t("Нет видео"), () ->
                    Toast.makeText(this, T.t("Видео вместо фона. Отправьте его с телефона: TVCleanzer → «Лаунчер» → «Обои»."), Toast.LENGTH_LONG).show());
        }
        if (!prefs.clean() && LiveWall.exists(this)) {
            // «Живые обои» come from the phone (TVCleanzer → Лаунчер → Обои)
            pendingHint = T.t("Видео вместо фона. На слабых телевизорах может тормозить.");
            addToggle(skin, T.t("Живые обои"), prefs.liveWallOn(), T.t("Включены"), T.t("Выключены"), v -> {
                prefs.setLiveWallOn(v);
                prefs.bumpWallpaper();
            });
            // 2.29: a level, not on/off (Андрей: «звук обоев громкий, сделать тише»)
            final int[] vols = {0, 10, 25, 50, 75, 100};
            String[] volNames = new String[vols.length];
            int curVol = 0;
            for (int i = 0; i < vols.length; i++) {
                volNames[i] = vols[i] == 0 ? T.t("Выключен") : vols[i] + " %";
                if (Math.abs(vols[i] - prefs.liveVol()) < Math.abs(vols[curVol] - prefs.liveVol())) curVol = i;
            }
            addChoice(skin, T.t("Звук живых обоев"), volNames, curVol, which -> prefs.setLiveVol(vols[which]));
            // 2.98: several videos from the phone («Добавить ещё») can take turns — off by default
            int nLive = LiveWall.count(this);
            if (nLive > 1) {
                pendingHint = T.f("Видео: {0}. Сменяют друг друга на главном экране и в заставке.", nLive);
                addToggle(skin, T.t("Менять живые обои по кругу"), prefs.liveRotate(), T.t("По кругу"), T.t("Одно видео"), v -> {
                    prefs.setLiveRotate(v);
                    prefs.bumpWallpaper();
                });
                final int[] mins = {1, 5, 10, 30, 60};
                String[] minNames = new String[mins.length];
                for (int i = 0; i < mins.length; i++) minNames[i] = T.f("{0} мин", mins[i]);
                addChoice(skin, T.t("Смена живых обоев"), minNames, indexOf(mins, prefs.liveRotateMin()),
                        i -> prefs.setLiveRotateMin(mins[i]));
                addToggle(skin, T.t("Смена видео"), prefs.liveFinish(), T.t("Досматривать до конца"), T.t("Точно по таймеру"),
                        prefs::setLiveFinish);
                addRow(skin, T.t("Убрать дополнительные живые обои"), "", () -> {
                    LiveWall.clearExtras(this);
                    prefs.bumpWallpaper();
                    Toast.makeText(this, T.t("Дополнительные живые обои убраны"), Toast.LENGTH_SHORT).show();
                });
            }
            addRow(skin, T.t("Убрать живые обои"), "", () -> {
                LiveWall.delete(this);
                prefs.bumpWallpaper();
                Toast.makeText(this, T.t("Живые обои убраны"), Toast.LENGTH_SHORT).show();
            });
        }
        addHeader(skin, T.t("Фоторамка"));
        int nPhotos = Photos.count(this);
        addRow(skin, T.t("Фоторамка"), nPhotos == 0 ? T.t("Добавить фото") : T.f("Фото: {0}", nPhotos), () -> startActivity(
                new Intent(this, FilesActivity.class).putExtra(FilesActivity.MODE, FilesActivity.PHOTOS)));
        if (nPhotos > 0) {
            addToggle(skin, T.t("Фон главного экрана"), prefs.homePhotos(), T.t("Меняется по фото"), T.t("Одно фото / тема"),
                    prefs::setHomePhotos);
            final int[] secs = {10, 30, 60, 300};
            String[] secNames = {T.f("{0} с", 10), T.f("{0} с", 30), T.f("{0} мин", 1), T.f("{0} мин", 5)};
            addChoice(skin, T.t("Смена фото"), secNames, indexOf(secs, prefs.photoSec()), i -> prefs.setPhotoSec(secs[i]));
            addRow(skin, T.t("Убрать все фото"), "", () -> {
                Photos.clear(this);
                prefs.bumpPhotos();
                Toast.makeText(this, T.t("Фото убраны"), Toast.LENGTH_SHORT).show();
            });
        }
        if (Music.count(this) > 0) {
            addToggle(skin, T.t("Музыка в фоторамке"), prefs.frameMusic(), T.t("Играет"), T.t("Без музыки"),
                    prefs::setFrameMusic);
            addRow(skin, T.t("Убрать музыку"), "", () -> {
                Music.clear(this);
                Toast.makeText(this, T.t("Музыка убрана"), Toast.LENGTH_SHORT).show();
            });
        }
        addHeader(skin, T.t("Погода"));
        if (prefs.fest() != null) pendingHint = T.t("Сейчас не видно: включено «Оформление».");
        else lightHint();
        addToggle(skin, T.t("Погода на обоях"), prefs.weatherFx(), T.t("Включена"), T.t("Выключена"), prefs::setWeatherFx);
    }

    /** 2.38 «Продолжить просмотр»: its own section (was at the end of «Фон и фоторамка»). */
    private void rowsWatch(Skin skin) {
        addHeader(skin, T.t("Сейчас играет"));
        // 2.54: «Сейчас играет» here, next to the row it shares the players' access with (was in
        // «Фон и фоторамка»; a tester looked for it here). The section is «Плеер и история» now.
        pendingHint = T.t("Обложка и кнопки ⏮ ⏯ ⏭ на главном экране. Доступ даётся с телефона.");
        addToggle(skin, T.t("Показывать"), prefs.nowPlaying(), T.t("Показывать"), T.t("Скрыто"), v -> {
            prefs.setNowPlaying(v);
            if (v && !NowPlaying.allowed(this)) {
                Toast.makeText(this, T.t("Включите «Сейчас играет» в TVCleanzer на телефоне (Лаунчер → Плеер и история): телефон даст лаунчеру доступ к плееру."),
                        Toast.LENGTH_LONG).show();
            }
        });
        addHeader(skin, T.t("История просмотра"));
        // 2.31: what was left unfinished in YouTube, Лайт and the other players
        pendingHint = T.t("Что вы недосмотрели в YouTube, Лайте и других приложениях — ОК продолжает. Долгое ОК — убрать.");
        addToggle(skin, T.t("Продолжить просмотр"), prefs.watchRow(), T.t("Показывать"), T.t("Скрыто"), v -> {
            prefs.setWatchRow(v);
            if (v && !NowPlaying.allowed(this)) {
                Toast.makeText(this, T.t("Включите «Продолжить просмотр» в TVCleanzer на телефоне (вкладка «Лаунчер»): телефон даст лаунчеру доступ к плеерам."),
                        Toast.LENGTH_LONG).show();
            }
        });
        if (prefs.watchRow()) {
            addChoice(skin, T.t("Где ряд"), new String[]{T.t("Над избранным"), T.t("Под избранным")}, prefs.watchPos(), prefs::setWatchPos);
            final int[] maxes = {0, 3, 4, 5};
            addChoice(skin, T.t("Сколько карточек"), new String[]{T.t("Авто"), "3", "4", "5"},
                    Math.max(0, indexOf(maxes, prefs.watchMax())), i -> prefs.setWatchMax(maxes[i]));
            addToggle(skin, T.t("Карточки"), !prefs.watchCompact(), T.t("С названием"), T.t("Только картинка"), v -> prefs.setWatchCompact(!v));
            final int off = prefs.watchSkipSet().size();
            addRow(skin, T.t("Не показывать эти приложения"), off == 0 ? T.t("Нет") : String.valueOf(off),
                    () -> pickApps(T.t("Не показывать эти приложения"), prefs.watchSkipSet(), prefs::setWatchSkipSet));
            addRow(skin, T.t("Очистить список просмотра"), "", () -> {
                WatchHistory.clear(this);
                Toast.makeText(this, T.t("Список очищен"), Toast.LENGTH_SHORT).show();
            });
        }
    }

    /** «Громкость при зажатии» and, 2.71, «Двойное „Домой“…»: one choice under two names. */
    private void volSmoothChosen(boolean v) {
        // 2.97: on a TV where Home opens us only while we catch it, ask first (TCL Smart TV Pro,
        // Google TV: the smooth volume was picked, the toast went by, «не встаёт на кнопку home»)
        if (v && HomeKeyService.volumeFiltered(this, prefs) && prefs.keyMap().isEmpty() && Policy.homeNeedsKeys(this)) {
            new android.app.AlertDialog.Builder(this, Ui.dlg(this))
                    .setTitle(T.t("«Домой» перестанет открывать лаунчер"))
                    .setMessage(T.t("На этом телевизоре «Домой» открывает лаунчер, только пока лаунчер ловит кнопки пульта. С плавной громкостью кнопка будет открывать экран телевизора."))
                    .setPositiveButton(T.t("Оставить «Шагами»"), null)
                    .setNegativeButton(T.t("Всё равно плавно"), (d, w) -> { applyVolSmooth(true); build(); })
                    .show();
            return;
        }
        applyVolSmooth(v);
    }

    private void applyVolSmooth(boolean v) {
        prefs.setVolSmooth(v);
        if (!v) prefs.setKeyFilter(true);
        else prefs.setKeyFilter(false);
        prefs.setKeysHintShown();
        HomeKeyService s = HomeKeyService.running;
        if (s != null) s.updateKeyFilter();
        // 1.85: mapped keys keep the filter on whatever is chosen (MiTV-MOEU1, Android 14:
        // «в обоих вариантах только на одно деление», the log said «as the TV does», filter true)
        if (v && !prefs.keyMap().isEmpty()) {
            Toast.makeText(this, T.t("Громкость шагами, пока назначены кнопки пульта. Уберите их строкой выше, в «Кнопки пульта»"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, v
                ? T.t("Громкость плавная. «Источник», ⚙ и двойное «Домой» на нашем экране могут не работать. Если «Домой» перестанет открывать лаунчер, верните «Шагами»")
                : T.t("Лаунчер ловит кнопки пульта: работают «Источник», ⚙ и двойное «Домой». Громкость при зажатии идёт шагами"),
                Toast.LENGTH_LONG).show();
    }

    private void rowsRemote(Skin skin) {
        addRow(skin, T.t("Кнопки пульта"), "›", () -> startActivity(new Intent(this, KeyMapActivity.class)));
        // 2.29: voice on the TV itself — Google's voice window, its words become one TV action
        pendingHint = T.t("Скажите «Открой YouTube», «Громче», «Включи HDMI 2», «Найди мультики». Чтобы открывать голос одной кнопкой: Кнопки пульта → кнопка → Голос.");
        addRow(skin, T.t("Голос с пульта"), "›", () -> VoiceActivity.start(this));
        // 2.25: voice from this remote — first, what the TV allows (phase 2, step 1)
        pendingHint = T.t("Проверим кнопку микрофона, микрофон пульта и распознавание речи на этом телевизоре.");
        addRow(skin, T.t("Голос с пульта: проверка"), "›", () -> startActivity(new Intent(this, VoiceTestActivity.class)));
        if (Bt.adapter(this) != null && Bt.state(this) != Bt.OFF) {
            pendingHint = T.t("Если чужой телефон или колонка всё время просит подключиться с кодом. Ваш пульт останется подключён.");
            addRow(skin, T.t("Скрыть телевизор от чужого Bluetooth"), T.t("Скрыть"), () -> HomeActivity.hideBluetooth(this));
        }
        // The Home-key service's key filter costs key repeat: held Volume moves one step (many
        // Xiaomi owners). Off = smooth volume; Home then relies on the HOME setting.
        // The owner's choice is kept apart from the phone's keyFilter (volSmooth): Google TV models
        // with their home switched off kept the filter whatever was chosen here (Xiaomi MSSP owners).
        // 1.85: named for what it really switches — catching keys is all or nothing on Android
        // 1.87: the row says what really happens — with mapped keys the filter stays on and the
        // volume steps whatever is chosen (a MiTV-MOEU1 with 7 mapped keys: the row read «как у
        // телевизора», the volume went a step a press)
        // 2.71: the same switch under the name of what people look for. Two owners in two days
        // could not find the double Home: it was only a word in the hint of «Громкость при зажатии»
        // (hakxer, TCL 50C725; FoxEye, MiTV-AESP0: «кружок не работает при двойном нажатии»).
        // 3.30: keys of the owner's own keep the catching on, and this switch did nothing without a word
        pendingHint = !prefs.keyMap().isEmpty() ? T.t("Громкость идёт шагами, потому что на пульте назначены свои кнопки. Чтобы она стала плавной, уберите их в «Кнопки пульта».")
                : T.t("Двойное нажатие и удержание «Домой» открывают запущенные приложения. Лаунчер для этого ловит кнопки пульта, и громкость при удержании идёт шагами.");
        addToggle(skin, T.t("Двойное «Домой», «Источник» и ⚙"), HomeKeyService.volumeFiltered(this, prefs),
                T.t("Работают"), T.t("Выключены"), v -> volSmoothChosen(!v));
        // 3.02: what a held Home does, when the launcher catches the keys (a MiTV-AFMU0 owner)
        if (HomeKeyService.volumeFiltered(this, prefs) || !prefs.keyMap().isEmpty()) {
            addChoice(skin, T.t("Удержание «Домой»"), new String[]{T.t("Запущенные приложения"), T.t("Главный экран"), T.t("Ничего")},
                    prefs.homeHold(), prefs::setHomeHold);
        }
        pendingHint = !prefs.keyMap().isEmpty()
                ? T.t("Громкость идёт шагами, потому что на пульте назначены свои кнопки. Чтобы она стала плавной, уберите их в «Кнопки пульта».")
                : T.t("«Плавно» — как у телевизора. «Шагами» — лаунчер ловит кнопки пульта: работают «Источник», ⚙ и двойное «Домой».");
        addToggle(skin, T.t("Громкость при зажатии"), !HomeKeyService.volumeFiltered(this, prefs),
                prefs.keyMap().isEmpty() ? T.t("Плавно") : T.t("Шагами: кнопки"),
                T.t("Шагами"), this::volSmoothChosen);
        addToggle(skin, T.t("Пульт с телефона по Wi-Fi"), prefs.lanRemote(), T.t("Включён"), T.t("Выключен"), v -> {
            prefs.setLanRemote(v);
            LanRemote.ensure(this);
        });
        if (LanRemote.pairedCount(this) > 0) {
            addRow(skin, T.t("Подключённые телефоны"), T.t("Забыть все"), () -> {
                LanRemote.forgetAll(this);
                Toast.makeText(this, T.t("Телефоны забыты: для пульта по Wi-Fi их нужно подключить заново"), Toast.LENGTH_LONG).show();
            });
        }
        pendingHint = T.t("Служба специальных возможностей. Нужна, если телевизор возвращает свой главный экран.");
        addRow(skin, T.t("Кнопка «Домой» всегда сюда"), HomeKeyService.running != null ? T.t("Включено") : T.t("Включить"),
                () -> {
                    // 2.12: on already — nothing to open (a tester got «Действие не поддерживается»)
                    if (HomeKeyService.running != null) {
                        Toast.makeText(this, T.t("Служба уже работает"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Toast.makeText(this, T.t("Включите «TVCleanzer Launcher» в списке служб"), Toast.LENGTH_LONG).show();
                    openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                });
        if (android.os.Build.VERSION.SDK_INT >= 22) {
            addRow(skin, T.t("Экран «Запущенные»"), HomeKeyService.usageAccess(this) ? T.t("Есть доступ") : T.t("Дать доступ"),
                    () -> openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }
    }

    private void rowsPower(Skin skin) {
        pendingHint = T.t("«Всегда главный экран»: лаунчер откроется, даже если телевизор включился на канале или HDMI.");
        addRow(skin, T.t("При включении ТВ"), autostartName(), this::chooseAutostart);
        addHeader(skin, T.t("Ночной режим"));
        addChoice(skin, T.t("Ночной режим"), new String[]{T.t("Выключен"), T.t("Всегда"), T.t("По расписанию")},
                prefs.nightMode(), i -> { prefs.setNightMode(i); night(); });
        if (prefs.nightMode() != Prefs.NIGHT_OFF) {
            addChoice(skin, T.t("Сила"), new String[]{"1", "2", "3", "4", "5"}, prefs.nightLevel() - 1,
                    i -> { prefs.setNightLevel(i + 1); night(); });
        }
        if (prefs.nightMode() == Prefs.NIGHT_SCHEDULE) {
            final int[] froms = {18 * 60, 19 * 60, 20 * 60, 21 * 60, 22 * 60, 23 * 60};
            final int[] tos = {5 * 60, 6 * 60, 7 * 60, 8 * 60, 9 * 60};
            addChoice(skin, T.t("Включать в"), hhmm(froms), indexOf(froms, prefs.nightFrom()),
                    i -> { prefs.setNightFrom(froms[i]); night(); });
            addChoice(skin, T.t("Выключать в"), hhmm(tos), indexOf(tos, prefs.nightTo()),
                    i -> { prefs.setNightTo(tos[i]); night(); });
        }
        if (prefs.nightMode() != Prefs.NIGHT_OFF && (HomeKeyService.running == null || android.os.Build.VERSION.SDK_INT < 22)) {
            addRow(skin, T.t("Ночному режиму нужна служба «Домой»"), T.t("Включить"),
                    () -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        }
        addHeader(skin, T.t("Сон и заставка"));
        // «Экран гаснет без пульта» (0.59): the TV's own screen timeout, right here. With no
        // screensaver the TV goes to sleep then — mid-film in IPTV players and browsers
        // («после чистки телек сам отрубается», many owners). The phone app lets us write it
        // (appops WRITE_SETTINGS at «Сделать главным»).
        java.util.List<Integer> offs = new java.util.ArrayList<>(java.util.Arrays.asList(10, 30, 60, 120, 240, -1));
        final int curOff = screenOffMin();
        if (curOff > 0 && !offs.contains(curOff)) {
            int at = 0;
            while (at < offs.size() - 1 && offs.get(at) < curOff) at++;
            offs.add(at, curOff);
        }
        final String[] offNames = new String[offs.size()];
        for (int i = 0; i < offs.size(); i++) offNames[i] = offLabel(offs.get(i));
        final java.util.List<Integer> offList = offs;
        pendingHint = T.t("Через сколько телевизор уснёт, если не трогать пульт. «Никогда» — не уснёт посреди фильма.");
        addChoice(skin, T.t("Экран гаснет без пульта"), offNames, Math.max(0, offs.indexOf(curOff)), i -> {
            if (!setScreenOff(offList.get(i))) {
                Toast.makeText(this, T.t("Нет разрешения. На телефоне в TVCleanzer: вкладка «Лаунчер» → «Сделать главным ещё раз»."),
                        Toast.LENGTH_LONG).show();
            }
        });
        addRow(skin, T.t("Заставка ТВ"), T.t("Открыть"), this::openDream);
        pendingHint = T.t("Заставка работает, пока вы не возьмёте пульт. Телевизор тратит больше энергии, а на OLED может остаться след.");
        addToggle(skin, T.t("Не гасить экран после заставки"), ScreenSleep.kept(this), T.t("Включено"), T.t("Выключено"),
                v -> {
                    if (!ScreenSleep.keep(this, v)) Toast.makeText(this, T.t("Нет разрешения. На телефоне в TVCleanzer: вкладка «Лаунчер» → «Сделать главным ещё раз»."),
                            Toast.LENGTH_LONG).show();
                });
    }

    private void rowsPrayer(Skin skin) {
        addHeader(skin, T.t("Праздники"));
        // 3.10: the holidays first, each calendar on its own
        pendingHint = T.t("Над часами: «Сегодня» и «Завтра» в дни праздников.");
        addToggle(skin, T.t("Христианские праздники"), prefs.holOrth(), T.t("Показывать"), T.t("Скрыто"), prefs::setHolOrth);
        addToggle(skin, T.t("Католические праздники"), prefs.holCath(), T.t("Показывать"), T.t("Скрыто"), prefs::setHolCath);
        // 3.14: asked in the chat next to the prayer times (Frank Drebin)
        pendingHint = T.t("День поста по лунному календарю. Считается по восходу в городе погоды. Над часами в этот день и накануне.");
        addToggle(skin, T.t("Экадаши"), prefs.holEk(), T.t("Показывать"), T.t("Скрыто"), prefs::setHolEk);
        addHeader(skin, T.t("Время намаза"));
        addToggle(skin, T.t("Время намаза на главном экране"), prefs.prayerOn(), T.t("Включено"), T.t("Выключено"),
                prefs::setPrayerOn);
        // 2.13: no weather dialog over the prayer page (Andrey: «погоду настраиваешь — намаз вылазит»):
        // the city is the weather's, OK goes to «Погода» in «Верхняя строка»
        pendingHint = T.t("Город берётся из погоды. ОК — перейти к «Погода».");
        addRow(skin, T.t("Город"), prefs.hasWeather() ? prefs.cityName() : T.t("Не задан"), () -> {
            focusWeather = true;
            focusIndex = 0;
            section = "top";
            turn = 1;
        });
        pendingHint = T.t("Как считает ваша мечеть. Сравните первые дни с её расписанием.");
        addChoice(skin, T.t("Способ расчёта"), Prayer.methodNames(), prefs.prayerMethod(), prefs::setPrayerMethod);
        addChoice(skin, T.t("Время Асра"), new String[]{T.t("Обычное"), T.t("Ханафитское")},
                prefs.prayerHanafi() ? 1 : 0, i -> prefs.setPrayerHanafi(i == 1));
        addToggle(skin, T.t("Показывать восход"), prefs.prayerSunrise(), T.t("Показывать"), T.t("Скрыто"),
                prefs::setPrayerSunrise);
        pendingHint = T.t("Если текст плохо видно на фото — сделайте фон темнее.");
        addChoice(skin, T.t("Затемнение фона виджета"), new String[]{T.t("Стекло"), "20%", "40%", "60%", "80%", "95%"},
                prefs.prayerBg(), prefs::setPrayerBg);
        addChoice(skin, T.t("Размер виджета"), new String[]{"80%", "100%", "120%", "140%", "160%"},
                prefs.prayerSize(), prefs::setPrayerSize);
        final int[] shifts = {-6, -4, -3, -2, -1, 0, 1, 2, 3, 4, 6};
        String[] shiftNames = new String[shifts.length];
        for (int k = 0; k < shifts.length; k++)
            shiftNames[k] = shifts[k] == 0 ? T.t("У часов") : shifts[k] < 0 ? T.f("Выше на {0}", -shifts[k]) : T.f("Ниже на {0}", shifts[k]);
        pendingHint = T.t("Подвиньте под свой телевизор.");
        addChoice(skin, T.t("Положение виджета"), shiftNames, indexOf(shifts, prefs.prayerShift()), i -> prefs.setPrayerShift(shifts[i]));
        boolean own = Prayer.azanFile(this) != null;
        pendingHint = own ? T.t("Играет, когда телевизор включён.")
                : T.t("Свою запись азана можно отправить с телефона: TVCleanzer → Лаунчер → Время намаза.");
        addChoice(skin, T.t("Звук в начале намаза"),
                new String[]{T.t("Без звука"), T.t("Короткий сигнал"), own ? T.t("Своя запись азана") : T.t("Своя запись (нет файла)")},
                prefs.prayerSound(), prefs::setPrayerSound);
        final int[] idx = {Prayer.FAJR, Prayer.DHUHR, Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA};
        int on = 0;
        for (int i : idx) if ((prefs.prayerBells() & (1 << i)) != 0) on++;
        final String bellsTitle = T.t("Плашка и звук: какие намазы");
        addRow(skin, bellsTitle, T.f("{0} из 5", on), () -> {
            String[] names = new String[idx.length];
            boolean[] cur = new boolean[idx.length];
            for (int k = 0; k < idx.length; k++) {
                names[k] = Prayer.name(idx[k]);
                cur[k] = (prefs.prayerBells() & (1 << idx[k])) != 0;
            }
            openMulti(bellsTitle, names, cur, new String[]{T.t("Готово")}, new MultiDone[]{sel -> {
                int bits = 0;
                for (int k = 0; k < idx.length; k++) if (sel[k]) bits |= 1 << idx[k];
                prefs.setPrayerBells(bits);
            }});
        });
        final int[] fixes = {-10, -5, -3, -2, -1, 0, 1, 2, 3, 5, 10};
        String[] fixNames = new String[fixes.length];
        for (int k = 0; k < fixes.length; k++) fixNames[k] = (fixes[k] > 0 ? "+" : "") + T.f("{0} мин", fixes[k]);
        pendingHint = T.t("Если в вашей мечети на пару минут иначе.");
        addChoice(skin, T.t("Подогнать время"), fixNames, indexOf(fixes, prefs.prayerFix()), i -> prefs.setPrayerFix(fixes[i]));
        // 2.23: each prayer on its own, as in the owner's mosque or app (Zuhr +25, Maghrib +4…)
        int[] adj = prefs.prayerAdj();
        int changed = 0;
        for (int a : adj) if (a != 0) changed++;
        pendingHint = T.t("Свои минуты для каждого намаза, как в вашей мечети или приложении.");
        addRow(skin, T.t("Поправка по каждому намазу"), changed == 0 ? T.t("Нет") : T.f("{0} из 6", changed), this::openPrayerAdj);
        pendingHint = HomeKeyService.running != null ? T.t("Покажет плашку и сыграет звук сейчас.")
                : T.t("Нужна служба «Кнопка „Домой“ всегда сюда» (раздел «Пульт и кнопки»).");
        addRow(skin, T.t("Проверить"), "›", () -> {
            HomeKeyService hs = HomeKeyService.running;
            if (hs != null) hs.prayerTest();
            else Toast.makeText(this, T.t("Включите «Кнопка „Домой“ всегда сюда» в разделе «Пульт и кнопки»"), Toast.LENGTH_LONG).show();
        });
    }

    /** 3.19: «Гороскоп», the same settings as in the phone. */
    private void rowsHoro(Skin skin) {
        pendingHint = "Новый прогноз каждый день от «Астролегенды». Нужен интернет.";
        addToggle(skin, "Показывать на главном экране", prefs.horoOn(), T.t("Показывать"), T.t("Скрыто"), prefs::setHoroOn);
        pendingHint = "До 4 знаков: виджет показывает их по очереди.";
        addRow(skin, "Знаки", horoNames(prefs.horoSigns(), Horoscope.SIGNS, Horoscope.SIGN_NAMES),
                () -> pickHoro("Знаки", Horoscope.SIGNS, Horoscope.SIGN_NAMES, prefs.horoSigns(), Horoscope.MAX_SIGNS, prefs::setHoroSigns));
        addRow(skin, "Темы", horoNames(prefs.horoTopics(), Horoscope.TOPICS, Horoscope.TOPIC_NAMES),
                () -> pickHoro("Темы", Horoscope.TOPICS, Horoscope.TOPIC_NAMES, prefs.horoTopics(), Horoscope.TOPICS.length, prefs::setHoroTopics));
        addChoice(skin, "Сколько текста", new String[]{"Одна строка", "Кратко", "Полностью"}, prefs.horoSize(), prefs::setHoroSize);
        addChoice(skin, "Место на экране", new String[]{"Слева вверху", "По центру вверху", "Справа вверху", "Слева", "По центру", "Справа",
                "Слева внизу", "По центру внизу", "Справа внизу"}, prefs.horoPlace(), prefs::setHoroPlace);
        final int[] steps = {-12, -8, -5, -3, -2, -1, 0, 1, 2, 3, 5, 8, 12};
        String[] across = new String[steps.length], down = new String[steps.length];
        for (int i = 0; i < steps.length; i++) {
            int n = Math.abs(steps[i]);
            across[i] = steps[i] == 0 ? "Без сдвига" : (steps[i] < 0 ? "Левее на " : "Правее на ") + n;
            down[i] = steps[i] == 0 ? "Без сдвига" : (steps[i] < 0 ? "Выше на " : "Ниже на ") + n;
        }
        addChoice(skin, "Сдвиг влево и вправо", across, near(steps, prefs.horoDx()), i -> prefs.setHoroDx(steps[i]));
        addChoice(skin, "Сдвиг вверх и вниз", down, near(steps, prefs.horoDy()), i -> prefs.setHoroDy(steps[i]));
        addChoice(skin, T.t("Затемнение фона виджета"), new String[]{T.t("Стекло"), "20%", "40%", "60%", "80%", "95%"},
                prefs.horoBg(), prefs::setHoroBg);
        pendingHint = "То же по кнопке ОК на виджете.";
        addRow(skin, "Открыть прогноз", "›", () -> {
            if (Horoscope.today(this) == null) Toast.makeText(this, "Прогноза на сегодня пока нет", Toast.LENGTH_SHORT).show();
            else startActivity(new Intent(this, HoroActivity.class));
        });
    }

    private static String horoNames(java.util.List<String> on, String[] ids, String[] names) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < ids.length; i++) if (on.contains(ids[i])) s.append(s.length() > 0 ? ", " : "").append(names[i]);
        return s.toString();
    }

    private interface Csv { void set(String csv); }

    private void pickHoro(String title, String[] ids, String[] names, java.util.List<String> on, int max, Csv save) {
        boolean[] cur = new boolean[ids.length];
        for (int i = 0; i < ids.length; i++) cur[i] = on.contains(ids[i]);
        openMulti(title, names, cur, new String[]{T.t("Готово")}, new MultiDone[]{sel -> {
            StringBuilder s = new StringBuilder();
            int n = 0;
            for (int i = 0; i < ids.length; i++) if (sel[i] && n++ < max) s.append(s.length() > 0 ? "," : "").append(ids[i]);
            if (n > max) Toast.makeText(this, "Можно не больше " + max + ": взяли первые", Toast.LENGTH_LONG).show();
            if (n == 0) Toast.makeText(this, "Выберите хотя бы один вариант", Toast.LENGTH_LONG).show();
            else save.set(s.toString());
        }});
    }

    /** The step in the list closest to a value set from the phone. */
    private static int near(int[] a, int v) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (Math.abs(a[i] - v) < Math.abs(a[best] - v)) best = i;
        return best;
    }

    /** 2.23: the six prayers with their own minutes; a prayer → steps of 1 and 5 minutes. */
    private void openPrayerAdj() {
        final int[] adj = prefs.prayerAdj();
        final int[] idx = {Prayer.FAJR, Prayer.SUNRISE, Prayer.DHUHR, Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA};
        int[] t = Prayer.today(prefs, java.util.Calendar.getInstance());
        String[] rows = new String[idx.length + 1];
        for (int k = 0; k < idx.length; k++) {
            int i = idx[k];
            String now = t == null || t[i] < 0 ? "" : "   " + Prayer.hm(t[i]);
            rows[k] = Prayer.name(i) + ":  " + adjText(adj[i]) + now;
        }
        rows[idx.length] = T.t("Сбросить все поправки");
        Ui.menu(this, T.t("Поправка по каждому намазу"), rows, k -> {
            if (k == idx.length) {
                prefs.setPrayerAdj(new int[6]);
                build();
                return;
            }
            stepPrayerAdj(idx[k]);
        });
    }

    private void stepPrayerAdj(final int i) {
        final int[] adj = prefs.prayerAdj();
        int[] t = Prayer.today(prefs, java.util.Calendar.getInstance());
        String title = Prayer.name(i) + ": " + adjText(adj[i]) + (t == null || t[i] < 0 ? "" : " → " + Prayer.hm(t[i]));
        final int[] steps = {1, 5, -1, -5, 0};
        String[] rows = {T.f("+{0} мин", 1), T.f("+{0} мин", 5), T.f("−{0} мин", 1), T.f("−{0} мин", 5), T.t("Без поправки"), T.t("Готово")};
        Ui.menu(this, title, rows, k -> {
            if (k == rows.length - 1) { build(); openPrayerAdj(); return; }
            adj[i] = steps[k] == 0 ? 0 : Math.max(-Prefs.ADJ_MAX, Math.min(Prefs.ADJ_MAX, adj[i] + steps[k]));
            prefs.setPrayerAdj(adj);
            stepPrayerAdj(i);
        });
    }

    private static String adjText(int m) {
        return m == 0 ? T.t("без поправки") : (m > 0 ? "+" : "−") + T.f("{0} мин", Math.abs(m));
    }

    private void rowsMem(Skin skin) {
        // 2.62: the launcher's language, the TV's by default. The names are in their own words and
        // «Language» is added for whoever cannot read the current one.
        final String[] langNames = Lang.NAMES.clone();
        langNames[0] = T.t("Как у телевизора");
        String langTitle = T.t("Язык");
        if (!"Language".equals(langTitle)) langTitle += " · Language";
        addChoice(skin, langTitle, langNames,
                Math.max(0, java.util.Arrays.asList(Lang.CODES).indexOf(prefs.lang())), i -> prefs.setLang(Lang.CODES[i]));
        addHeader(skin, T.t("Скорость и память"));
        // 2.55: for weak TVs — no animations, live or photo wallpapers, weather effects, «Продолжить
        // просмотр», «Сейчас играет», glow or splash; the choices below stay and come back
        pendingHint = T.t("Для слабых телевизоров: без анимаций, живых обоев, фоторамки, погоды на обоях, «Продолжить просмотр» и «Сейчас играет». Настройки сохраняются и вернутся, когда выключите.");
        addToggle(skin, T.t("Лёгкий режим"), prefs.lightOn(), T.t("Включён"), T.t("Выключен"), prefs::setLight);
        // 1.88: for TVs with little memory (an owner's wish: «очистка всего, кроме рабочего приложения»)
        pendingHint = RecentsActivity.cannotClose() ? RecentsActivity.a14()
                : T.t("Закрывает фоновые приложения, когда вы выходите домой. Для телевизоров с малой памятью.");
        addToggle(skin, T.t("Освобождать память по «Домой»"), prefs.freeOnHome(), T.t("Включено"), T.t("Выключено"), v -> {
            prefs.setFreeOnHome(v);
            if (v) Toast.makeText(this, T.t("По кнопке «Домой» лаунчер закроет фоновые приложения, кроме того, из которого вы вышли. Для телевизоров, где мало памяти"),
                    Toast.LENGTH_LONG).show();
        });
        // 3.33: without the phone and debugging (RODION)
        addHeader(skin, T.t("Обновление лаунчера"));
        addRow(skin, T.t("Проверить"), version(), () -> startActivity(new Intent(this, UpdateActivity.class)));
        pendingHint = T.t("Раз в сутки проверяет, не вышла ли новая версия лаунчера. Без вашего согласия ничего не ставится.");
        addToggle(skin, T.t("Сообщать о новых версиях"), prefs.updTell(), T.t("Включено"), T.t("Выключено"), prefs::setUpdTell);
    }

    /** 2.39: the kids mode with its time (was two rows in «Память и дети»). */
    private void rowsKids(Skin skin) {
        pendingHint = T.t("Остаются только выбранные приложения, выход по PIN. Это не настоящая блокировка.");
        addRow(skin, T.t("Детский режим"), prefs.kids() ? T.t("Включён") : (prefs.hasPin() ? T.t("Выключен") : T.t("Настроить")),
                this::kidsMode);
        if (!prefs.hasPin()) return;
        pendingHint = T.t("Сколько можно смотреть за сутки. Когда время выйдет, продлить можно только по PIN.");
        final int[] lims = {0, 30, 60, 90, 120, 180};
        addChoice(skin, T.t("Время в день"), new String[]{T.t("Без лимита"), T.f("{0} мин", 30), T.f("{0} ч", 1),
                T.f("{0} ч {1} мин", 1, 30), T.f("{0} ч", 2), T.f("{0} ч", 3)},
                indexOf(lims, KidsTime.limit(prefs)), i -> KidsTime.setLimit(prefs, lims[i]));
        pendingHint = T.t("В это время телевизор в детском режиме показывает «Пора спать».");
        // 2.95: every half hour, as on the phone (buremgloid, 4PDA: only 19–23 on the TV)
        final int[] froms = halfHours(KidsTime.bedFrom(prefs), true, 17 * 60, 24 * 60 + 30);
        addChoice(skin, T.t("Отбой"), hhmmLabels(froms), indexOf(froms, KidsTime.bedFrom(prefs)),
                i -> KidsTime.setBedFrom(prefs, froms[i]));
        final int[] tos = halfHours(KidsTime.bedTo(prefs), false, 5 * 60, 11 * 60);
        addChoice(skin, T.t("Отбой до"), hhmmLabels(tos), indexOf(tos, KidsTime.bedTo(prefs)),
                i -> KidsTime.setBedTo(prefs, tos[i]));
        final int[] warns = {0, 5, 10};
        addChoice(skin, T.t("Предупреждать"), new String[]{T.t("Нет"), T.f("за {0} мин", 5), T.f("за {0} мин", 10)},
                indexOf(warns, KidsTime.warn(prefs)), i -> KidsTime.setWarn(prefs, warns[i]));
        addRow(skin, KidsTime.today(this), "", null);
        addRow(skin, T.t("PIN детского режима"), T.t("Сменить"), this::changePin);
    }

    private void rowsTv(Skin skin) {
        if (prefs.stockOff()) {
            // Google TV Home was switched off to keep this launcher: removing the launcher in the
            // TV's own settings would leave a black screen (a Philips owner did exactly that).
            TextView warn = Ui.text(this, 14, 0xFFFFB547, "sans-serif-medium");
            warn.setSingleLine(false);
            warn.setText(T.t("Родной экран Google TV выключен, чтобы этот лаунчер оставался главным.\n"
                    + "Удаляйте лаунчер только в приложении TVCleanzer на телефоне\n"
                    + "(«Вернуть стандартный лаунчер»), не в настройках телевизора."));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.bottomMargin = Ui.dp(this, 10);
            list.addView(warn, wlp);
        }
        // 2.01: the partner's connection, set up from the TV itself (QR code, phone, bot)
        pendingHint = T.t("Зарубежные приложения работают стабильно, российские идут напрямую.");
        addRow(skin, T.t("Защищённое соединение"), "›", () -> startActivity(new Intent(this, SecureActivity.class)));
        addRow(skin, T.t("Главный экран"), isDefaultHome() ? T.t("Этот лаунчер") : T.t("Выбрать этот лаунчер"),
                () -> openSettings(Settings.ACTION_HOME_SETTINGS));
        addRow(skin, T.t("Настройки телевизора"), T.t("Открыть"), () -> openSettings(Settings.ACTION_SETTINGS));
        addRow(skin, T.t("О лаунчере"), "TVCleanzer Launcher " + version() + " · " + AUTHOR_LINK, this::showAuthor);
    }

    private static String offLabel(int m) {
        return m < 0 ? T.t("Никогда") : m < 60 || m % 60 != 0 ? T.f("{0} мин", m) : T.f("{0} ч", m / 60);
    }

    /** The screen timeout in minutes: -1 never, 0 unknown. */
    private int screenOffMin() {
        try {
            int ms = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT);
            return ms >= Integer.MAX_VALUE / 2 ? -1 : Math.max(1, Math.round(ms / 60000f));
        } catch (Throwable t) {
            return 0;
        }
    }

    private boolean setScreenOff(int minutes) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(this)) return false;
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT,
                    minutes < 0 ? Integer.MAX_VALUE : minutes * 60000);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ── Author: quietly, at the bottom of Settings ───────────────────────────

    static final String AUTHOR = T.t("Андрей Жердев");
    static final String AUTHOR_LINK = "t.me/zherdyevofficial";

    /** A small QR (opens the author's Telegram on a phone) and one muted line. */
    private View authorBlock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setAlpha(0.55f);
        android.widget.ImageView qr = qrView(Ui.dp(this, 64));
        if (qr != null) box.addView(qr);
        TextView t = Ui.text(this, 12, 0xCCFFFFFF, "sans-serif");
        t.setSingleLine(false);
        t.setText(T.f("Автор — {0}", AUTHOR) + "\n" + AUTHOR_LINK);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = Ui.dp(this, 12);
        box.addView(t, tl);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = Ui.dp(this, 40);
        box.setLayoutParams(bl);
        return box;
    }

    private android.widget.ImageView qrView(int size) {
        int id = getResources().getIdentifier("author_qr", "drawable", getPackageName());
        if (id == 0) return null;
        android.widget.ImageView qr = new android.widget.ImageView(this);
        qr.setImageResource(id);
        qr.setBackground(Ui.round(0xFFFFFFFF, Ui.dp(this, 6)));
        int p = Ui.dp(this, 3);
        qr.setPadding(p, p, p, p);
        qr.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return qr;
    }

    /** "О лаунчере": a bigger QR, easy to scan from the sofa. */
    private void showAuthor() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Ui.dp(this, 24);
        v.setPadding(p, p, p, p);
        android.widget.ImageView qr = qrView(Ui.dp(this, 180));
        if (qr != null) v.addView(qr);
        TextView t = Ui.text(this, 15, 0xFFFFFFFF, "sans-serif");
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setText("TVCleanzer Launcher " + version() + "\n" + T.f("Автор — {0}", AUTHOR) + " · " + AUTHOR_LINK
                + "\n" + T.t("Наведите камеру телефона на код: откроется Telegram-канал."));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.topMargin = Ui.dp(this, 14);
        v.addView(t, tl);
        new android.app.AlertDialog.Builder(this, Ui.dlg(this))
                .setView(v)
                .setPositiveButton(T.t("Закрыть"), null)
                .show();
    }

    // ── Kids mode ─────────────────────────────────────────────────────────

    private void kidsMode() {
        if (prefs.kids()) {
            Pin.ask(this, T.t("PIN, чтобы выключить детский режим"), pin -> {
                if (prefs.checkPin(pin)) { prefs.setKids(false); build(); }
                else Toast.makeText(this, T.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
            });
        } else if (!prefs.hasPin()) {
            Pin.ask(this, T.t("Придумайте PIN (4–8 цифр)"), pin -> {
                if (!Pin.valid(pin)) {
                    Toast.makeText(this, T.t("Нужно от 4 до 8 цифр"), Toast.LENGTH_SHORT).show();
                    return;
                }
                prefs.setPin(pin);
                chooseKidsApps();
            });
        } else {
            Pin.ask(this, T.t("Введите PIN"), pin -> {
                if (prefs.checkPin(pin)) chooseKidsApps();
                else Toast.makeText(this, T.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
            });
        }
    }

    private void chooseKidsApps() {
        final java.util.List<AppEntry> all = AppEntry.loadAll(this);
        final java.util.Set<String> chosen = prefs.kidsApps();
        String[] names = new String[all.size()];
        boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < all.size(); i++) {
            names[i] = all.get(i).label;
            checked[i] = chosen.contains(all.get(i).pkg);
        }
        openMulti(T.t("Что можно детям"), names, checked, new String[]{T.t("Включить детский режим")},
                new MultiDone[]{on -> {
                    for (int i = 0; i < on.length; i++) {
                        if (on[i]) chosen.add(all.get(i).pkg); else chosen.remove(all.get(i).pkg);
                    }
                    prefs.setKidsApps(chosen);
                    prefs.setKids(true);
                    finish(); // straight to the kids home screen
                }});
        build();
    }

    private void changePin() {
        Pin.ask(this, T.t("Текущий PIN"), old -> {
            if (!prefs.checkPin(old)) {
                Toast.makeText(this, T.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
                return;
            }
            Pin.ask(this, T.t("Новый PIN (4–8 цифр)"), pin -> {
                if (Pin.valid(pin)) {
                    prefs.setPin(pin);
                    Toast.makeText(this, T.t("PIN изменён"), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, T.t("Нужно от 4 до 8 цифр"), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private String autostartName() {
        String pkg = prefs.autostart();
        if (prefs.homeAlways()) return T.t("Всегда главный экран");
        if (pkg.isEmpty()) return T.t("Главный экран");
        if (pkg.startsWith("input:")) {
            String id = pkg.substring(6);
            for (Inputs.Item it : Inputs.load(this)) if (it.id.equals(id)) return T.f("Открыть {0}", it.label);
            return T.t("Источник");
        }
        try {
            return T.f("Открыть {0}", getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    private View addRow(Skin skin, String name, String value, Runnable action) {
        final int index = list.getChildCount();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Ui.dp(this, 16), pv = Ui.dp(this, 12);
        row.setPadding(ph, pv, ph, pv);
        row.setFocusable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) row.setDefaultFocusHighlightEnabled(false);
        row.setClickable(true);
        float radius = Ui.dp(this, 14);
        row.setBackground(Ui.round(0x14FFFFFF, radius));
        // 1.94: the section's sign (res/drawable/set_<id>.xml, white lines tinted here)
        final android.widget.ImageView icon = pendingIcon == 0 ? null : new android.widget.ImageView(this);
        final int accent = skin.accent;
        if (icon != null) {
            icon.setImageResource(pendingIcon);
            icon.setColorFilter(accent);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26));
            ilp.rightMargin = Ui.dp(this, 14);
            row.addView(icon, ilp);
        }
        pendingIcon = 0;
        final Radio radio = pendingRadio < 0 ? null : new Radio(this, pendingRadio == 1, skin.accent);
        pendingRadio = -1;
        if (radio != null) {
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
            rlp.rightMargin = Ui.dp(this, 14);
            row.addView(radio, rlp);
        }
        if (pendingDot != null) {
            Dot dv = new Dot(this, pendingDot[1], pendingDot[0], pendingDotOn);
            int ds = Ui.dp(this, pendingDotOn ? 26 : 22);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ds, ds);
            dlp.rightMargin = Ui.dp(this, pendingDotOn ? 10 : 14);
            row.addView(dv, dlp);
            pendingDot = null;
            pendingDotOn = false;
        }

        TextView n = Ui.text(this, 15, 0xFFFFFFFF, "sans-serif-medium"); // 2.48: a size smaller (the owner)
        n.setText(name);
        n.setSingleLine(false);
        n.setMaxLines(2);
        // 1.94: a line of explanation under the name (set in pendingHint just before the row)
        final TextView hint = pendingHint == null ? null : Ui.text(this, 11, 0xB8FFFFFF, "sans-serif");
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(n);
        if (hint != null) {
            hint.setSingleLine(false);
            hint.setMaxLines(4);
            hint.setText(pendingHint);
            hint.setPadding(0, Ui.dp(this, 3), 0, 0);
            names.addView(hint);
        }
        pendingHint = null;
        TextView val = Ui.text(this, 13, 0x99FFFFFF, "sans-serif");
        val.setText(value);
        // a long value no longer squeezes the name into «Заставка…» (seen on an owner's video)
        // 2.02: a long value («На втором экране, избранное внизу») in two lines, not cut (Роман)
        val.setSingleLine(false);
        val.setMaxLines(2);
        val.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // 2.03: wider, and wider again while the row is picked and its words are larger: a value
        // that fits in one line stays in one (Alexander: «текст влезает, а почему делится на две строки»)
        final int valMax = Math.round(getResources().getDisplayMetrics().widthPixels * 0.22f);
        val.setMaxWidth(valMax);
        val.setPadding(Ui.dp(this, 12), 0, 0, 0);
        row.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(val);

        final int sel = prefs.selColor(), ink = Ui.ink(sel);
        row.setOnFocusChangeListener((v, has) -> {
            v.setBackground(Ui.round(has ? sel : 0x14FFFFFF, radius));
            // 3.26: the first row of a block brings its header into view with it
            if (has && list != null) {
                final int at = list.indexOfChild(v);
                if (at > 0 && "header".equals(list.getChildAt(at - 1).getTag())) v.post(() ->
                        v.requestRectangleOnScreen(new android.graphics.Rect(0, -Ui.dp(this, 40), v.getWidth(), v.getHeight())));
            }
            n.setTextColor(has ? ink : 0xFFFFFFFF);
            val.setTextColor(has ? (ink & 0xFFFFFF) | 0xCC000000 : 0x99FFFFFF);
            if (hint != null) hint.setTextColor(has ? (ink & 0xFFFFFF) | 0xBB000000 : 0xB8FFFFFF);
            if (radio != null) { radio.focused = has; radio.ink = ink; radio.invalidate(); }
            if (icon != null) icon.setColorFilter(has ? ink : accent);
            // 1.94: the chosen row no longer grows — in the panel its corners were cut off.
            // 2.00: its words do, a little, inside it (Alexander: «чтобы когда наводили, увеличивался»)
            // 2.02: the words get a size larger instead of being drawn larger — drawn larger they ran
            // past the row and were cut (a tester: «текст не влезает»); now the row makes room
            // 2.12: the sizes slide over 160 ms (Alexander: «эффекта увеличения нету, топорно»)
            Ui.size(n, has ? 17.5f : 15); // 2.03: plainly larger (Alexander: «не увеличивается»)
            Ui.size(val, has ? 15 : 13);
            val.setMaxWidth(has ? valMax * 16 / 14 : valMax);
            if (hint != null) Ui.size(hint, has ? 12 : 11);
        });
        if (action != null) {
            row.setOnClickListener(v -> {
                focusIndex = index;
                action.run();
                build(); // show new values (and new theme colours)
            });
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = index == 0 ? 0 : Ui.dp(this, 8);
        list.addView(row, lp);
        return row;
    }

    /** A setting with a few values (java.util.function is not on Android 5–6). */
    interface Pick { void set(int i); }
    interface Flip { void set(boolean v); }

    private static String[] hhmm(int[] minutes) {
        String[] out = new String[minutes.length];
        for (int i = 0; i < minutes.length; i++) out[i] = String.format(java.util.Locale.US, "%02d:%02d", minutes[i] / 60, minutes[i] % 60);
        return out;
    }

    /** The night veil follows the new settings at once. */
    private static void night() {
        HomeKeyService s = HomeKeyService.running;
        if (s != null) s.updateNight();
    }

    private static int indexOf(int[] values, int v) {
        for (int i = 0; i < values.length; i++) if (values[i] == v) return i;
        return 0;
    }

    /** OK: the list of values; ◀ ▶: previous / next value right on the row. */
    /** Half-hour steps [from, to) (minutes, past midnight wraps), «Нет» first when [none]; the
     *  current value is kept in the list even when it is off the steps (set from the phone). */
    private static int[] halfHours(int cur, boolean none, int from, int to) {
        java.util.ArrayList<Integer> l = new java.util.ArrayList<>();
        if (none) l.add(-1);
        for (int m = from; m < to; m += 30) l.add(m % 1440);
        if (cur >= 0 && !l.contains(cur)) {
            int at = none ? 1 : 0;
            while (at < l.size() && (l.get(at) < from % 1440 ? l.get(at) + 1440 : l.get(at)) < (cur < from % 1440 ? cur + 1440 : cur)) at++;
            l.add(at, cur);
        }
        int[] out = new int[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = l.get(i);
        return out;
    }

    private static String[] hhmmLabels(int[] mins) {
        String[] out = new String[mins.length];
        for (int i = 0; i < mins.length; i++) out[i] = mins[i] < 0 ? T.t("Нет") : KidsTime.hhmm(mins[i]);
        return out;
    }

    /** 2.99: the apps where «Часы поверх приложений» stays away — games, cinemas. */
    private void clockOverSkip() {
        pickApps(T.t("Не показывать в приложениях"), prefs.clockOverSkipSet(), prefs::setClockOverSkipSet);
    }

    private interface Pkgs { void set(java.util.Set<String> s); }

    /** Installed apps with ticks. */
    private void pickApps(String title, final java.util.Set<String> skip, final Pkgs save) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            java.util.TreeMap<String, String> apps = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName())) continue;
                    String label = String.valueOf(ri.loadLabel(pm));
                    if (!apps.containsValue(pkg)) apps.put(label + "\u0000" + pkg, pkg);
                }
            }
            final String[] pkgs = apps.values().toArray(new String[0]);
            final String[] names = new String[pkgs.length];
            int i = 0;
            for (String k : apps.keySet()) names[i++] = k.substring(0, k.indexOf('\u0000'));
            final boolean[] on = new boolean[pkgs.length];
            for (int k = 0; k < pkgs.length; k++) on[k] = skip.contains(pkgs[k]);
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, Ui.dlg(this))
                    .setTitle(title)
                    .setMultiChoiceItems(names, on, (dlg, which, checked) -> on[which] = checked)
                    .setPositiveButton(T.t("Готово"), (dlg, w) -> {
                        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
                        for (int k = 0; k < pkgs.length; k++) if (on[k]) s.add(pkgs[k]);
                        save.set(s);
                        build();
                    })
                    .setNegativeButton(T.t("Отмена"), null)
                    .show();
            Ui.panelGround(d);
        } catch (Throwable t) {
            HomeKeyService.log("apps picker: " + t);
        }
    }

    private void addChoice(Skin skin, String name, String[] labels, int cur, Pick pick) {
        // 2.00: OK opens the list of values in the panel, two values too; no ‹ › and no ◀ ▶
        // (Alexander: «чтобы менюшка выезжала, и ты выбирал, без этих значков»)
        final int c = Math.max(0, Math.min(cur, labels.length - 1));
        addRow(skin, name, labels[c], () -> choose(name, labels, c, pick));
    }

    /** 2.01: an on/off setting is a switch on its row, OK flips it (Alexander: «где два варианта,
     *  нужен просто переключатель»). Two values that are not on/off («Плавно / Шагами», «24 часа /
     *  12 часов») keep the list. */
    private void addToggle(Skin skin, String name, boolean on, String onName, String offName, Flip flip) {
        if (!java.util.Arrays.asList("Включено", "Включён", "Включена", "Включены", "Показывать", "Играет")
                .contains(onName) && !java.util.Arrays.asList(T.t("Включено"), T.t("Включён"), T.t("Включена"),
                T.t("Включены"), T.t("Показывать"), T.t("Играет")).contains(onName)) {
            addChoice(skin, name, new String[]{offName, onName}, on ? 1 : 0, i -> flip.set(i == 1));
            return;
        }
        attachSwitch(addRow(skin, name, "", () -> flip.set(!on)), on);
    }

    private void attachSwitch(View row, boolean on) {
        final Switch sw = new Switch(this, on, prefs.skin().accent);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 24));
        lp.leftMargin = Ui.dp(this, 12);
        ((LinearLayout) row).addView(sw, lp);
        final View.OnFocusChangeListener was = row.getOnFocusChangeListener();
        row.setOnFocusChangeListener((v, has) -> {
            if (was != null) was.onFocusChange(v, has);
            sw.focused = has;
            sw.invalidate();
        });
    }

    /** 2.04: the chosen value's mark: a ring with a dot, in the theme's colour. */
    private static final class Radio extends View {
        final boolean on;
        final int accent;
        boolean focused;
        int ink = 0xFF111111;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Radio(android.content.Context c, boolean on, int accent) {
            super(c);
            this.on = on;
            this.accent = accent;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), r = w / 2f, sw = Ui.dp(getContext(), 2.5f);
            int r8 = (accent >> 16) & 0xFF, g8 = (accent >> 8) & 0xFF, b8 = accent & 0xFF;
            boolean light = (r8 * 299 + g8 * 587 + b8 * 114) / 1000 > 170;
            // on the white picked row a light theme colour would vanish: a darker one there
            // on the picked row the mark takes the row's letters' colour: the accent may be the row
            int col = focused ? ink : on ? accent : 0x99FFFFFF;
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(col);
            c.drawCircle(r, r, r - sw, p);
            if (on) {
                p.setStyle(android.graphics.Paint.Style.FILL);
                c.drawCircle(r, r, r * 0.45f, p);
            }
        }
    }

    /** 2.08: a colour value's dot; the chosen one carries a tick in white or black, whichever shows. */
    private static final class Dot extends View {
        final int fill, ring;
        final boolean on;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Dot(android.content.Context c, int fill, int ring, boolean on) {
            super(c);
            this.fill = fill;
            this.ring = ring;
            this.on = on;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), r = w / 2f, sw = Ui.dp(getContext(), 3);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(fill);
            c.drawCircle(r, r, r - sw / 2, p);
            if ((ring >>> 24) != 0) {
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(sw);
                p.setColor(ring);
                c.drawCircle(r, r, r - sw / 2, p);
            }
            if (on) {
                android.graphics.Path t = new android.graphics.Path();
                t.moveTo(w * 0.28f, w * 0.52f);
                t.lineTo(w * 0.44f, w * 0.68f);
                t.lineTo(w * 0.73f, w * 0.35f);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                p.setStrokeWidth(Ui.dp(getContext(), 2.6f));
                p.setColor(Ui.ink(fill));
                c.drawPath(t, p);
            }
        }
    }

    private static final class Switch extends View {
        final boolean on;
        final int accent;
        boolean focused;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Switch(android.content.Context c, boolean on, int accent) {
            super(c);
            this.on = on;
            this.accent = accent;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            // 2.08: on in the theme's accent, grey when off (Alexander: «почему всё время зелёный»)
            // 2.10: a light accent (Графит) on the picked light row: dark track, white knob — the
            // colours swap with the row (Alexander's video: «нету инверсии»)
            boolean lightAcc = Ui.ink(accent) == 0xFF111111;
            // 2.12: off is plainly off — a faint track and a grey knob, on the picked row too
            // (a tester's video: the off switch looked like a white blob)
            int track = on ? (focused && lightAcc ? 0xFF1B1D22 : accent) : focused ? 0x2E000000 : 0x2EFFFFFF;
            p.setColor(track);
            c.drawRoundRect(new android.graphics.RectF(0, 0, w, h), r, r, p);
            int knob = on ? (lightAcc && !focused ? 0xFF1B1D22 : 0xFFFFFFFF) : focused ? 0xFF8A9099 : 0xB3FFFFFF;
            p.setColor(knob);
            float k = r - Ui.dp(getContext(), on ? 3 : 4);
            c.drawCircle(on ? w - r : r, r, k, p);
        }
    }

    private void choose(String title, String[] labels, int cur, Pick pick) {
        openPicker(title, labels, cur, pick);
    }

    // 1.99: a list of values opens in the panel itself, in its style — the system's light dialog
    // over the see-through panel looked foreign (a tester's video, «Тема»)
    private String pickTitle;
    private String[] pickLabels;
    private int pickCur, pickReturn;
    private Pick pickDo;

    private int[][] pickDots; // 2.03: a colour dot per value (themes), or null

    private void openPicker(String title, String[] labels, int cur, Pick pick) {
        pickDots = null;
        pickTitle = title;
        pickLabels = labels;
        pickCur = Math.max(-1, Math.min(cur, labels.length - 1)); // 2.06: -1 = none is chosen («Своя»)
        pickDo = pick;
        pickReturn = focusIndex;
        focusIndex = Math.max(0, pickCur);
        turn = 1;
        // the row's own click rebuilds the panel next, now with the list
    }

    // 2.03: lists with ticks in the panel too (hidden apps, the kids' apps) — the system's dialog
    // looked foreign over it (Alexander: «диалоговое окно другое»)
    interface MultiDone { void run(boolean[] on); }
    private String[] multiNames, multiButtons;
    private boolean[] multiOn;
    private MultiDone[] multiDo;

    private void openMulti(String title, String[] names, boolean[] on, String[] buttons, MultiDone[] actions) {
        pickTitle = title;
        multiNames = names;
        multiOn = on;
        multiButtons = buttons;
        multiDo = actions;
        pickReturn = focusIndex;
        focusIndex = 0;
        turn = 1;
    }

    private void multiRows(Skin skin) {
        final boolean[] on = multiOn;
        for (int i = 0; i < multiNames.length; i++) {
            final int k = i;
            View row = addRow(skin, multiNames[i], "", () -> on[k] = !on[k]);
            attachSwitch(row, on[i]);
        }
        for (int i = 0; i < multiButtons.length; i++) {
            final MultiDone d = multiDo[i];
            addRow(skin, multiButtons[i], "›", () -> {
                multiNames = null;
                focusIndex = pickReturn;
                turn = -1;
                d.run(on);
            });
        }
    }

    private void pickRows(Skin skin) {
        final String[] labels = pickLabels;
        final Pick pick = pickDo;
        for (int i = 0; i < labels.length; i++) {
            final int which = i;
            // 2.08: colour lists (theme, background, accent, selection): no ring, a tick inside the
            // chosen colour (Alexander: «вот это лучше … кружок нужен в других вариантах, но не здесь»)
            if (pickDots != null && i < pickDots.length) {
                pendingDot = pickDots[i];
                pendingDotOn = i == pickCur;
            } else pendingRadio = i == pickCur ? 1 : 0;
            addRow(skin, labels[i], "", () -> {
                pickLabels = null;
                focusIndex = pickReturn;
                turn = -1;
                pick.set(which);
            });
        }
    }

    /** 1.19: a list of the hidden apps, ticked ones come back (an owner: «показать все» brought back
     *  every one of them, and the rest had to be hidden again one by one). */
    private void pickHidden() {
        final java.util.List<String> keys = new java.util.ArrayList<>(prefs.hidden());
        if (keys.isEmpty()) return;
        final android.content.pm.PackageManager pm = getPackageManager();
        final java.util.Map<String, String> label = new java.util.HashMap<>();
        for (String k : keys) {
            String pkg = k.contains("/") ? k.substring(0, k.indexOf('/')) : k;
            String n = pkg;
            try { n = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); } catch (Throwable ignored) {}
            label.put(k, n);
        }
        java.util.Collections.sort(keys, (a, b) -> label.get(a).compareToIgnoreCase(label.get(b)));
        final String[] names = new String[keys.size()];
        for (int i = 0; i < names.length; i++) names[i] = label.get(keys.get(i));
        openMulti(T.t("Вернуть на главный экран"), names, new boolean[names.length],
                new String[]{T.t("Показать выбранные"), T.t("Показать все")}, new MultiDone[]{on -> {
                    java.util.Set<String> h = prefs.hidden();
                    int n = 0;
                    for (int i = 0; i < on.length; i++) if (on[i] && h.remove(keys.get(i))) n++;
                    if (n == 0) return;
                    prefs.setHidden(h);
                    Toast.makeText(this, T.f("Вернули на главный экран: {0}", n), Toast.LENGTH_SHORT).show();
                }, on -> {
                    prefs.setHidden(new HashSet<String>());
                    Toast.makeText(this, T.t("Все приложения снова на главном экране"), Toast.LENGTH_SHORT).show();
                }});
    }

    /** 3.26: the name of a block of rows, in the theme's accent. */
    private void addHeader(Skin skin, String text) {
        TextView h = Ui.text(this, 16, skin.accent, "sans-serif-medium");
        h.setText(text);
        h.setTypeface(h.getTypeface(), android.graphics.Typeface.BOLD);
        h.setFocusable(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = list.getChildCount() == 0 ? 0 : Ui.dp(this, 22);
        lp.leftMargin = Ui.dp(this, 8);
        h.setTag("header");
        list.addView(h, lp);
    }

    /** 2.00: the screensaver's screen. Some firmwares have it but not under the standard name
     *  (Alexander: «таких настроек не существует», his TV shows «Заставка» in its settings): look
     *  for it in the TV's settings app, else open the settings with a word where it is. */
    private void openDream() {
        try {
            startActivity(new Intent(Settings.ACTION_DREAM_SETTINGS));
            return;
        } catch (Exception ignored) {}
        android.content.pm.PackageManager pm = getPackageManager();
        java.util.LinkedHashSet<String> pkgs = new java.util.LinkedHashSet<>();
        try {
            android.content.pm.ResolveInfo ri = pm.resolveActivity(new Intent(Settings.ACTION_SETTINGS), 0);
            if (ri != null && ri.activityInfo != null) pkgs.add(ri.activityInfo.packageName);
        } catch (Throwable ignored) {}
        pkgs.add("com.android.tv.settings");
        pkgs.add("com.android.settings");
        for (String pkg : pkgs) {
            try {
                android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES);
                if (pi.activities == null) continue;
                for (android.content.pm.ActivityInfo a : pi.activities) {
                    String n = a.name.toLowerCase(java.util.Locale.US);
                    if (!a.exported || !(n.contains("daydream") || n.contains("dream") || n.contains("screensaver"))) continue;
                    try {
                        startActivity(new Intent().setClassName(pkg, a.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        HomeKeyService.log("dream settings: " + pkg + "/" + a.name);
                        return;
                    } catch (Exception ignored) {}
                }
            } catch (Throwable ignored) {}
        }
        HomeKeyService.log("dream settings: none found");
        Toast.makeText(this, T.t("Заставка — в настройках телевизора: обычно «Экран» или «Система» → «Заставка»"),
                Toast.LENGTH_LONG).show();
        openSettings(Settings.ACTION_SETTINGS);
    }

    /** A TV settings screen; some firmwares have no such screen. */
    private void openSettings(String action) {
        // 2.12: asked first — some TVs answer a missing screen with the system's «Действие не
        // поддерживается ни в одном приложении» instead of an error we could catch
        Intent i = new Intent(action);
        if (getPackageManager().resolveActivity(i, 0) == null && Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)) {
            for (String cmp : new String[]{"com.android.tv.settings/.accessibility.AccessibilityActivity",
                    "com.android.tv.settings/.system.AccessibilityActivity"}) {
                Intent c = new Intent().setComponent(android.content.ComponentName.unflattenFromString(cmp));
                if (getPackageManager().resolveActivity(c, 0) != null) { i = c; break; }
            }
        }
        if (getPackageManager().resolveActivity(i, 0) == null) {
            Toast.makeText(this, Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)
                    ? T.t("На этом телевизоре службу включает телефон: TVCleanzer ставит её вместе с лаунчером")
                    : T.t("На этом телевизоре нет такого раздела настроек"), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, T.t("На этом телевизоре нет такого раздела настроек"), Toast.LENGTH_LONG).show();
        }
    }

    private boolean isDefaultHome() {
        try {
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    // ── Weather city, typed on the TV ─────────────────────────────────────

    private void weatherCity() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setSingleLine(true);
        in.setHint(T.t("Город, например Москва"));
        in.setText(prefs.weatherCity());
        int p = Ui.dp(this, 20);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(p, p / 2, p, 0);
        box.addView(in);
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this, Ui.dlg(this))
                .setTitle(T.t("Погода"))
                .setView(box)
                .setPositiveButton(T.t("Найти"), (d, x) -> searchCity(in.getText().toString().trim()))
                .setNegativeButton(T.t("Отмена"), null);
        if (prefs.hasWeather()) {
            b.setNeutralButton(T.t("Выключить"), (d, x) -> {
                prefs.setWeatherPlace("", 0, 0);
                build();
            });
        }
        b.show();
    }

    private void searchCity(String name) {
        if (name.isEmpty()) return;
        Toast.makeText(this, T.t("Ищем город…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final List<Weather.Place> found = Weather.search(name);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (found == null) {
                    Toast.makeText(this, T.t("Нет связи с интернетом"), Toast.LENGTH_LONG).show();
                } else if (found.isEmpty()) {
                    Toast.makeText(this, T.t("Город не найден"), Toast.LENGTH_LONG).show();
                } else {
                    String[] names = new String[found.size()];
                    for (int i = 0; i < names.length; i++) names[i] = found.get(i).label;
                    new android.app.AlertDialog.Builder(this, Ui.dlg(this))
                            .setTitle(T.t("Какой город?"))
                            .setItems(names, (d, which) -> {
                                Weather.Place pl = found.get(which);
                                prefs.setWeatherPlace(pl.city, pl.lat, pl.lon);
                                build();
                                new Thread(() -> {
                                    Weather.refreshIfStale(prefs);
                                    runOnUiThread(() -> { if (!isFinishing()) build(); });
                                }).start();
                            })
                            .setNegativeButton(T.t("Отмена"), null)
                            .show();
                }
            });
        }).start();
    }

    // ── What opens when the TV turns on ───────────────────────────────────

    private void chooseAutostart() {
        final List<String> keys = new java.util.ArrayList<>();
        final List<String> names = new java.util.ArrayList<>();
        keys.add("");
        names.add(T.t("Главный экран"));
        keys.add("home"); // 3.33
        names.add(T.t("Всегда главный экран"));
        // 2.29: the TV's inputs too — HDMI 1, «ТВ»… (Марин Дима: the TV is a screen for a box)
        try {
            for (Inputs.Item in : Inputs.load(this)) {
                String key = "input:" + in.id;
                if (keys.contains(key)) continue;
                keys.add(key);
                names.add(in.label);
            }
        } catch (Throwable ignored) {}
        for (String pkg : prefs.favorites()) {
            if (keys.contains(pkg)) continue;
            keys.add(pkg);
            names.add(nameOf(pkg));
        }
        // the current choice set from the phone (an app not in the favourites, «ТВ»): kept in the list
        String now = prefs.powerOn();
        if (!now.isEmpty() && !keys.contains(now)) {
            keys.add(now);
            names.add(nameOf(now));
        }
        int cur = Math.max(0, keys.indexOf(now));
        openPicker(T.t("При включении ТВ"), names.toArray(new String[0]), cur, which -> prefs.setPowerOn(keys.get(which)));
    }

    private String nameOf(String pkg) {
        if (pkg.startsWith("input:")) {
            String id = pkg.substring(6);
            for (Inputs.Item it : Inputs.load(this)) if (it.id.equals(id)) return it.label;
            return T.t("Источник");
        }
        try {
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }
}
