package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** 2.99 «Часы поверх приложений»: a one-line clock and weather in a corner over every app — IPTV,
 *  YouTube, the TV's inputs — and gone on the home, where the big clock is (a subscriber: «часы и
 *  погода поверх всех окон… сворачиваются в аккуратную одну строчку в углу»).
 *  Drawn by the accessibility service as its own overlay: no «поверх других окон» permission to find in
 *  hidden menus, never focusable or touchable, so the remote goes on to the app under it. It moves a few
 *  pixels every three minutes against burn-in. */
final class ClockOver {
    private ClockOver() {}

    private static TextView view;
    private static WindowManager wm;
    private static WindowManager.LayoutParams lp;
    private static String shownFor = "";
    private static int drift;
    private static final Handler H = new Handler(Looper.getMainLooper());
    /** 3.12: every plate ever added, each with the window manager it was added through. A
     *  subscriber saw two plates one over the other, staying on our own home and after a restart
     *  (Vladimir): a plate added through one service instance's window manager could not be
     *  taken away through another's, and the reference to it was lost. Now each one is kept until
     *  it is really gone. */
    private static final java.util.List<Object[]> ADDED = new java.util.ArrayList<>();

    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            TextView v = view;
            if (v == null) return;
            fill(v.getContext(), v);
            drift = (drift + 1) % 180; // a minute each: three minutes a step, a small square walked
            if (drift % 3 == 0) place();
            long now = System.currentTimeMillis();
            H.postDelayed(this, 60_000L - now % 60_000L + 200);
        }
    };

    /** The app in front changed (the service's window events). */
    static void follow(HomeKeyService s, String pkg, java.util.Set<String> homes) {
        try {
            if (pkg == null || pkg.isEmpty()) return;
            // passing windows that are not an app of their own: the shade, the keyboard, the assistant
            if (pkg.equals("com.android.systemui") || pkg.equals("android") || pkg.contains("inputmethod")
                    || pkg.contains(".ime") || pkg.endsWith(".keyboard") || pkg.contains("leankeyboard")) return;
            Prefs p = new Prefs(s);
            boolean home = pkg.equals(s.getPackageName()) || homes.contains(pkg);
            boolean want = p.clockOver() && !home && !p.clockOverSkip(pkg);
            if (want) show(s, p, pkg); else hide();
        } catch (Throwable t) {
            HomeKeyService.log("clock over: " + t);
        }
    }

    /** A setting changed: drawn again with the new look, or taken away. */
    static void restyle(Context c) {
        H.post(() -> {
            TextView v = view;
            if (v == null) return;
            Prefs p = new Prefs(c);
            if (!p.clockOver() || p.clockOverSkip(shownFor)) { hide(); return; }
            style(v, p);
            fill(v.getContext(), v);
            place();
        });
    }

    static void hide() {
        H.removeCallbacks(TICK);
        view = null;
        shownFor = "";
        removeAll();
    }

    private static void removeAll() {
        for (java.util.Iterator<Object[]> it = ADDED.iterator(); it.hasNext(); ) {
            Object[] e = it.next();
            View v = (View) e[0];
            try { ((WindowManager) e[1]).removeViewImmediate(v); } catch (Throwable ignored) {}
            if (!v.isAttachedToWindow()) it.remove();
        }
        if (!ADDED.isEmpty()) HomeKeyService.log("clock over: " + ADDED.size() + " plate(s) would not go");
    }

    private static void show(HomeKeyService s, Prefs p, String pkg) {
        if (android.os.Build.VERSION.SDK_INT < 22) return; // the service's own overlay came in Android 5.1
        shownFor = pkg;
        // the plate of a service instance that is gone: taken away, drawn anew by this one
        if (view != null && (view.getContext() != s || !view.isAttachedToWindow())) {
            view = null;
            removeAll();
        }
        if (view != null) { fill(s, view); return; }
        if (!ADDED.isEmpty()) removeAll(); // never a second plate over the first
        wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        TextView v = new TextView(s);
        v.setSingleLine(true);
        v.setIncludeFontPadding(false);
        v.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        v.setFocusable(false);
        v.setClickable(false);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        style(v, p);
        fill(s, v);
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        try {
            view = v;
            place();
            wm.addView(v, lp);
            ADDED.add(new Object[]{v, wm});
        } catch (Throwable t) {
            view = null;
            HomeKeyService.log("clock over, add: " + t);
            return;
        }
        H.removeCallbacks(TICK);
        long now = System.currentTimeMillis();
        H.postDelayed(TICK, 60_000L - now % 60_000L + 200);
    }

    private static void style(TextView v, Prefs p) {
        Context c = v.getContext();
        float sp = new float[]{15, 19, 24}[p.clockOverSize()];
        v.setTextSize(sp);
        int ink = p.clockInk();
        if ((ink & 0xFFFFFF) == 0xFFFFFF || Ui.ink(ink) == 0xFFFFFFFF) ink = 0xFFFFFFFF; // dark inks unreadable on the plate
        v.setTextColor(ink);
        int pad = Ui.dp(c, sp * 0.55f);
        v.setPadding(pad + Ui.dp(c, 4), pad, pad + Ui.dp(c, 4), pad);
        // 3.00: «Прозрачность строки» is the plate's, the digits stay solid. «Без прозрачности» was a
        // 60 % plate under a fully drawn line: the picture showed through and the digits went darker
        // and lighter with every scene (a tester: «то темнее, то светлее… хочу на чёрном фоне»).
        int a = p.clockOverAlpha();
        if (a == 3) {
            // 3.25 «Без подложки»: the digits alone, with a dark edge so they read on a light picture
            v.setBackground(null);
            v.setAlpha(1f);
            v.setShadowLayer(Ui.dp(c, 4), 0, Ui.dp(c, 1), 0xE6000000);
            v.setCompoundDrawablePadding(Ui.dp(c, 6));
            return;
        }
        v.setShadowLayer(0, 0, 0, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(new int[]{0x66000000, 0xB3000000, 0xFF000000}[a]);
        bg.setCornerRadius(Ui.dp(c, sp));
        v.setBackground(bg);
        v.setAlpha(a == 0 ? 0.85f : 1f);
        v.setCompoundDrawablePadding(Ui.dp(c, 6));
    }

    private static void fill(Context c, TextView v) {
        Prefs p = new Prefs(c);
        String time = new java.text.SimpleDateFormat(p.clock24() ? "HH:mm" : "h:mm", java.util.Locale.getDefault())
                .format(new java.util.Date());
        String t = Weather.temp(p);
        v.setText(t == null ? time : t + "   " + time);
        android.graphics.drawable.Drawable d = null;
        if (t != null) {
            try { d = WeatherIcons.icon(c, p, v.getTextSize()); } catch (Throwable ignored) {}
        }
        if (d != null) {
            int s = Math.round(v.getTextSize() * 1.15f);
            d.setBounds(0, 0, s, s);
        }
        v.setCompoundDrawablesRelative(d, null, null, null);
    }

    private static void place() {
        TextView v = view;
        if (v == null || lp == null) return;
        Context c = v.getContext();
        int corner = new Prefs(c).clockOverCorner();
        int g;
        switch (corner) {
            case 1: g = Gravity.TOP | Gravity.LEFT; break;
            case 2: g = Gravity.BOTTOM | Gravity.RIGHT; break;
            case 3: g = Gravity.BOTTOM | Gravity.LEFT; break;
            default: g = Gravity.TOP | Gravity.RIGHT;
        }
        // a 4×4 walk of 3 dp steps: the plate's edge never sits on the same pixels for long
        int step = (drift / 3) % 16, dx = (step % 4) * Ui.dp(c, 3), dy = (step / 4) * Ui.dp(c, 3);
        lp.gravity = g;
        lp.x = Ui.dp(c, 36) + dx;
        lp.y = Ui.dp(c, 28) + dy;
        try { if (v.isAttachedToWindow()) wm.updateViewLayout(v, lp); } catch (Throwable ignored) {}
    }
}
