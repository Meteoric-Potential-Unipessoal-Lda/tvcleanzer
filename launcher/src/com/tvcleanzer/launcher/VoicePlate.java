package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 2.23: «Слушаю…» on the TV while the phone listens (voice commands, phase 1). The phone sends
 * the states over ADB (ConfigReceiver, action VOICE); the plate never takes focus or keys and
 * hides by itself, so a lost phone can't leave it on screen.
 */
final class VoicePlate {
    private final Context c;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hide;
    private LinearLayout plate;
    private TextView status, phrase, hints, footer;
    private View mic;
    private LinearLayout chip;
    private TextView chipText;

    VoicePlate(Context c) { this.c = c; }

    /** 2.29: the words came from the TV's own voice window (VoiceActivity), not the phone. */
    boolean remote;

    private WindowManager wm() { return (WindowManager) c.getSystemService(Context.WINDOW_SERVICE); }

    private static final int MISS = 0xFFFB923C;

    /** [state]: listen, text, done, miss, hide. [text]: what was heard / what is done. */
    void show(String state, String text) {
        if (android.os.Build.VERSION.SDK_INT < 22) return; // no accessibility overlay before 5.1
        h.removeCallbacks(hide);
        if (state == null || "hide".equals(state)) { hide(); return; }
        try {
            if ("done".equals(state)) {
                removePlate();
                showChip(text == null ? "" : text);
                h.postDelayed(hide, 2600);
                return;
            }
            removeChip();
            ensurePlate();
            Skin skin = new Prefs(c).skin();
            boolean miss = "miss".equals(state);
            int accent = miss ? MISS : skin.accent;
            mic.setBackground(Ui.round(accent, Ui.dp(c, 32)));
            mic.animate().cancel();
            mic.setAlpha(1f);
            if (!miss) pulse();
            status.setTextColor(accent);
            status.setText(miss ? T.t("Не понял") : T.t("Слушаю…"));
            boolean heard = text != null && !text.trim().isEmpty();
            if (miss) {
                phrase.setText(heard ? "«" + text.trim() + "»" : T.t("Не расслышал"));
                phrase.setTextColor(0xFFFFFFFF);
            } else if (heard) {
                phrase.setText(text.trim());
                phrase.setTextColor(0xFFFFFFFF);
            } else {
                phrase.setText(T.t("Скажите, что сделать"));
                phrase.setTextColor(0x8CFFFFFF);
            }
            boolean showHints = miss || !heard;
            hints.setVisibility(showHints ? View.VISIBLE : View.GONE);
            hints.setText((miss ? T.t("Я умею:") + "  " : T.t("Например:") + "  ")
                    + "«Открой YouTube»" + "   ·   " + "«Громче»" + "   ·   " + "«Включи HDMI 2»"
                    + "   ·   " + "«Без звука»" + "   ·   " + (remote ? "«Пауза»" : "«Выключи через час»")
                    + "   ·   " + "«Найди мультики»");
            if (footer != null) footer.setText(remote ? T.t("Голос с пульта · TVCleanzer") : T.t("Говорите в телефон · TVCleanzer"));
            h.postDelayed(hide, miss ? 6000 : 20000);
        } catch (Throwable t) {
            HomeKeyService.log("voice: plate failed " + t);
        }
    }

    private void pulse() {
        mic.animate().alpha(0.55f).setDuration(650).withEndAction(() -> {
            if (plate == null) return;
            mic.animate().alpha(1f).setDuration(650).withEndAction(() -> { if (plate != null && status.getCurrentTextColor() != MISS) pulse(); }).start();
        }).start();
    }

    private void ensurePlate() {
        if (plate != null) return;
        Skin skin = new Prefs(c).skin();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int ph = Ui.dp(c, 28), pv = Ui.dp(c, 20);
        box.setPadding(ph, pv, ph, pv);
        GradientDrawable bg = Ui.round(Ui.panel(skin, 0xE6), Ui.dp(c, 26));
        bg.setStroke(Ui.dp(c, 1), 0x2EFFFFFF);
        box.setBackground(bg);

        LinearLayout top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        mic = new MicView(c);
        int m = Ui.dp(c, 64);
        top.addView(mic, new LinearLayout.LayoutParams(m, m));
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        status = Ui.text(c, 17, skin.accent, "sans-serif-medium");
        phrase = Ui.text(c, 30, 0xFFFFFFFF, "sans-serif-medium");
        phrase.setSingleLine(false);
        phrase.setMaxLines(2);
        phrase.setPadding(0, Ui.dp(c, 6), 0, 0);
        words.addView(status);
        words.addView(phrase);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        wl.leftMargin = Ui.dp(c, 20);
        top.addView(words, wl);
        box.addView(top);

        hints = Ui.text(c, 16, 0xD9FFFFFF, "sans-serif");
        hints.setSingleLine(false);
        hints.setMaxLines(2);
        hints.setLineSpacing(Ui.dp(c, 4), 1f);
        hints.setPadding(0, Ui.dp(c, 16), 0, 0);
        box.addView(hints);
        footer = Ui.text(c, 13, 0x80FFFFFF, "sans-serif");
        footer.setText(T.t("Говорите в телефон · TVCleanzer"));
        footer.setPadding(0, Ui.dp(c, 12), 0, 0);
        box.addView(footer);

        int w = Math.min(Ui.dp(c, 860), Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.7f));
        WindowManager.LayoutParams lp = overlay(w);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = Ui.dp(c, 36);
        wm().addView(box, lp);
        plate = box;
    }

    private void showChip(String text) {
        if (chip == null) {
            Skin skin = new Prefs(c).skin();
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 24), Ui.dp(c, 10));
            GradientDrawable bg = Ui.round(Ui.panel(skin, 0xD9), Ui.dp(c, 34));
            bg.setStroke(Ui.dp(c, 1), 0x2EFFFFFF);
            box.setBackground(bg);
            View dot = new MicView(c);
            dot.setBackground(Ui.round(0xFF22C55E, Ui.dp(c, 20)));
            int d = Ui.dp(c, 40);
            box.addView(dot, new LinearLayout.LayoutParams(d, d));
            chipText = Ui.text(c, 22, 0xFFFFFFFF, "sans-serif-medium");
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = Ui.dp(c, 14);
            box.addView(chipText, tl);
            WindowManager.LayoutParams lp = overlay(WindowManager.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = Ui.dp(c, 32);
            chipText.setText(text);
            wm().addView(box, lp);
            chip = box;
        } else {
            chipText.setText(text);
        }
    }

    private static WindowManager.LayoutParams overlay(int w) {
        return new WindowManager.LayoutParams(w, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
    }

    void hide() {
        h.removeCallbacks(hide);
        removePlate();
        removeChip();
    }

    private void removePlate() {
        if (plate == null) return;
        try { mic.animate().cancel(); } catch (Throwable ignored) {}
        try { wm().removeView(plate); } catch (Throwable ignored) {}
        plate = null;
    }

    private void removeChip() {
        if (chip == null) return;
        try { wm().removeView(chip); } catch (Throwable ignored) {}
        chip = null;
    }

    /** A white microphone drawn on the view's own round background. */
    private static final class MicView extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        MicView(Context c) {
            super(c);
            p.setColor(0xFFFFFFFF);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), s = w / 24f;
            p.setStrokeWidth(2f * s);
            float cx = w / 2f, top = w * 0.27f;
            cv.drawRoundRect(cx - 3 * s, top, cx + 3 * s, top + 9 * s, 3 * s, 3 * s, p);
            android.graphics.RectF arc = new android.graphics.RectF(cx - 6 * s, top + 1.5f * s, cx + 6 * s, top + 12.5f * s);
            cv.drawArc(arc, 0, 180, false, p);
            cv.drawLine(cx, top + 12.5f * s, cx, top + 15 * s, p);
        }
    }
}
