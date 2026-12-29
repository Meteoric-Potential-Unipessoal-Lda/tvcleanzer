package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.widget.TextView;

/** Tiny helpers: no XML layouts, everything is built in code (fast start, tiny APK). */
final class Ui {
    private Ui() {}

    /** View.FOCUS_* for an arrow key, 0 for any other key. */
    static int focusDir(int keyCode) {
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: return android.view.View.FOCUS_LEFT;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: return android.view.View.FOCUS_RIGHT;
            case android.view.KeyEvent.KEYCODE_DPAD_UP: return android.view.View.FOCUS_UP;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: return android.view.View.FOCUS_DOWN;
            default: return 0;
        }
    }

    /** The system «click» when an arrow moved the focus (#10). Scroll views move the focus
     *  themselves and skip it, so rows inside them were silent. AudioManager plays it only
     *  when the TV's sound effects are on. */
    static void navSound(android.view.View before, android.view.View after, int dir) {
        if (dir == 0 || after == null || after == before) return;
        after.playSoundEffect(android.view.SoundEffectConstants.getContantForFocusDirection(dir));
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    /** 2.12: the launcher's dialogs in the panels' dark look (res/values/styles.xml PanelDialog). */
    static int dlg(android.content.Context c) {
        int id = c.getResources().getIdentifier("PanelDialog", "style", c.getPackageName());
        return id != 0 ? id : android.R.style.Theme_Material_Dialog_Alert;
    }

    /** 2.12: a text size that slides to its new value instead of jumping (Alexander: «топорно»). */
    static void size(final android.widget.TextView t, final float sp) {
        Object run = t.getTag(0x7f0ff001);
        if (run instanceof android.animation.ValueAnimator) ((android.animation.ValueAnimator) run).cancel();
        float from = t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity;
        if (Math.abs(from - sp) < 0.05f) { t.setTextSize(sp); return; }
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(from, sp);
        a.setDuration(160);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator());
        a.addUpdateListener(x -> t.setTextSize((Float) x.getAnimatedValue()));
        t.setTag(0x7f0ff001, a);
        a.start();
    }

    interface Pick { void set(int i); }

    /** 2.16: a list of choices in the settings panel's look — rows on glass, the picked one in the
     *  selection colour with larger dark words (testers: the system lists were hard to read). */
    interface Pkg { void set(String pkg); }

    /** 3.25: one app out of all, or [none] (''). */
    static void pickApp(final android.app.Activity a, String title, String none, String cur, final Pkg pick) {
        java.util.List<AppEntry> all = new java.util.ArrayList<>();
        for (AppEntry e : AppEntry.loadAll(a)) if (!Shortcuts.isKey(e.pkg)) all.add(e);
        java.util.Collections.sort(all, (x, y) -> x.label.compareToIgnoreCase(y.label));
        final String[] names = new String[all.size() + 1];
        final String[] pkgs = new String[names.length];
        names[0] = (cur.isEmpty() ? "✓ " : "") + none;
        pkgs[0] = "";
        for (int i = 0; i < all.size(); i++) {
            pkgs[i + 1] = all.get(i).pkg;
            names[i + 1] = (all.get(i).pkg.equals(cur) ? "✓ " : "") + all.get(i).label;
        }
        menu(a, title, names, w -> pick.set(pkgs[w]));
    }

    /** The app's name, or its package where it cannot be read. */
    static String appName(Context c, String pkg) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable t) {
            return pkg;
        }
    }

    static android.app.AlertDialog menu(final android.app.Activity a, String title, String[] items, final Pick pick) {
        final android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        android.widget.LinearLayout list = new android.widget.LinearLayout(a);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        list.setPadding(dp(a, 16), dp(a, 6), dp(a, 16), dp(a, 16));
        final int sel = sel(a), ink = ink(sel);
        final float r = dp(a, 14);
        int w = Math.min(dp(a, 440), Math.round(a.getResources().getDisplayMetrics().widthPixels * 0.6f));
        for (int k = 0; k < items.length; k++) {
            final int which = k;
            // 2.98: the settings panel's rows exactly — size 15 → 17.5 picked, the same faint plate
            // (Сергей: the Bluetooth list and the settings looked like two launchers, «одним стилем»)
            final android.widget.TextView row = text(a, 15, 0xFFFFFFFF, "sans-serif-medium");
            row.setText(items[k]);
            row.setPadding(dp(a, 18), dp(a, 12), dp(a, 18), dp(a, 12));
            row.setBackground(round(0x14FFFFFF, r));
            row.setFocusable(true);
            row.setClickable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((x, has) -> {
                x.setBackground(round(has ? sel : 0x14FFFFFF, r));
                row.setTextColor(has ? ink : 0xFFFFFFFF);
                size(row, has ? 17.5f : 15);
            });
            row.setOnClickListener(x -> {
                if (dlg[0] != null) dlg[0].dismiss();
                if (pick != null) pick.set(which);
            });
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = k == 0 ? 0 : dp(a, 8);
            list.addView(row, lp);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(list);
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(a, dlg(a)).setView(sv).setCancelable(true);
        if (title != null) b.setTitle(title);
        dlg[0] = b.show();
        panelGround(dlg[0]);
        fit(dlg[0], w);
        return dlg[0];
    }

    /** 2.98: a list's ground in the settings panel's colour — the theme's background, darker, at the
     *  panel's own dimming (never lighter than «средне», a list lies over the busy home screen) —
     *  instead of the fixed grey-blue glass of 2.12. */
    static void panelGround(android.app.Dialog d) {
        try {
            android.view.Window w = d.getWindow();
            if (w == null) return;
            Prefs p = new Prefs(d.getContext());
            int alpha = Math.max(0xB3, new int[]{0x1A, 0x4D, 0x80, 0xB3, 0xE6, 0xFF}[p.panelDim()]);
            GradientDrawable g = round(panel(p.skin(), alpha), dp(d.getContext(), 22));
            g.setStroke(1, 0x26FFFFFF);
            w.setBackgroundDrawable(g);
        } catch (Throwable ignored) {}
    }

    /** 2.17: the dialog as wide as its rows — the system's minimum width left a wide empty strip
     *  on the right (a tester: «здесь меньше, здесь прям много свободного места»). */
    static void fit(android.app.Dialog d, int rowsW) {
        try {
            android.view.Window w = d.getWindow();
            if (w != null) w.setLayout(rowsW + dp(d.getContext(), 32), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        } catch (Throwable ignored) {}
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static GradientDrawable ring(int color, int strokePx, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x00000000);
        g.setStroke(strokePx, color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** Frosted-glass look: light translucent fill + hairline border. */
    static GradientDrawable glass(float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x1AFFFFFF);
        g.setStroke(1, 0x26FFFFFF);
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** The favourites shelf in the owner's chosen look ([Prefs.shelf]). */
    /** 2.88: [pct] — «Прозрачность стекла» in per cent, -1 as the style has it. */
    static GradientDrawable shelf(float radiusPx, int look, int pct) {
        GradientDrawable g = shelf(radiusPx, look);
        if (pct < 0 || look == Prefs.SHELF_CLEAR) return g;
        float k = (100 - pct) / 100f;
        if (look == Prefs.SHELF_DARK) {
            g.setColor(withAlpha(0xFF000000, Math.round(k * 230)));
        } else if (look == Prefs.SHELF_FROST) {
            g.setColor(withAlpha(0xFFFFFFFF, Math.round(k * 90)));
        } else {
            g.setColor(withAlpha(0xFFFFFFFF, Math.round(k * 150)));
        }
        if (pct >= 100) g.setStroke(0, 0);
        return g;
    }

    static GradientDrawable shelf(float radiusPx, int look) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radiusPx);
        if (look == Prefs.SHELF_CLEAR) {
            g.setColor(0x00000000);
        } else if (look == Prefs.SHELF_FROST) {
            // 1.57: barely tinted — the blurred photo under it is the glass (testers: «мутное»)
            g.setColor(0x08FFFFFF);
            g.setStroke(1, 0x24FFFFFF);
        } else if (look == Prefs.SHELF_DARK) {
            g.setColor(0x73000000);
            g.setStroke(1, 0x1FFFFFFF);
        } else {
            g.setColor(0x1AFFFFFF);
            g.setStroke(1, 0x26FFFFFF);
        }
        return g;
    }

    /** Darkens the bottom of the screen for depth (keeps any skin calm on bright TVs). */
    static GradientDrawable vignette() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x33000000, 0x8C000000});
    }

    static GradientDrawable background(Skin s) {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{s.bgTop, s.bgBottom});
    }

    /** Soft round glow of the accent colour, used behind the clock. */
    static GradientDrawable glow(int accent, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(radiusPx);
        g.setColors(new int[]{withAlpha(accent, 0x2E), withAlpha(accent, 0)});
        return g;
    }

    /** 2.06: the owner's colour under the cursor («Цвет выделения»). */
    static int sel(Context c) {
        try { return new Prefs(c).selColor(); } catch (Throwable t) { return 0xFFFFFFFF; }
    }

    /** Dark letters on a light colour, white on a dark one. */
    static int ink(int bg) {
        int r = (bg >> 16) & 0xFF, g = (bg >> 8) & 0xFF, b = bg & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000 > 150 ? 0xFF111111 : 0xFFFFFFFF;
    }

    /** The settings panels' ground: the theme's background, darker. */
    static int panel(Skin s, int alpha) {
        return (alpha << 24) | (Skin.mix(s.bgBottom, 0xFF000000, 0.45f) & 0xFFFFFF);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    static TextView text(Context c, float sp, int color, String family) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }
}
