package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

/** Rounded capsule for the top bar and the TV's input row. */
final class Pill extends TextView {
    interface Rest { Drawable get(); }
    private Rest rest;
    private Rest focused;
    private final int accent;
    private final int anim;
    private final float radius;
    private final int stroke;

    void rest(Rest r) {
        rest = r;
        if (!hasFocus()) setBackground(restBackground());
    }

    /** The focused surface can keep the live/photo background under its theme-coloured outline. */
    void focused(Rest r) {
        focused = r;
        if (hasFocus()) setBackground(focusedBackground());
    }

    Pill(Context c, CharSequence text) {
        this(c, text, 0, Prefs.ANIM_FULL, false);
    }

    /** Theme-aware style used for text-mode actions and HDMI/TV input chips. */
    Pill(Context c, CharSequence text, int accent, int anim, boolean compact) {
        super(c);
        this.accent = accent;
        this.anim = anim;
        this.radius = Ui.dp(c, compact ? 22 : 28);
        this.stroke = Math.max(1, Ui.dp(c, 1));

        setText(text);
        setTextSize(compact ? 14 : 16);
        setTextColor(0xF2FFFFFF);
        setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setEllipsize(TextUtils.TruncateAt.END);
        float widthFraction = compact ? 0.17f : 0.24f;
        setMaxWidth(Math.round(c.getResources().getDisplayMetrics().widthPixels * widthFraction));
        setIncludeFontPadding(false);
        int ph = Ui.dp(c, compact ? 9 : 16), pv = Ui.dp(c, compact ? 6 : 8);
        setPadding(ph, pv, ph, pv);
        setMinimumHeight(Ui.dp(c, compact ? 34 : 40));
        setFocusable(true);
        // Android 8+ paints a grey default focus highlight over views without a focused-state
        // background; that obscured the deliberately thin theme-colour edge.
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);
        setClickable(true);
        setBackground(restBackground());
        setOnFocusChangeListener((v, has) -> {
            if (accent != 0) {
                setBackground(has ? focusedBackground() : restBackground());
                setTextColor(0xF5FFFFFF);
            } else {
                setBackground(has ? Ui.round(0xFFFFFFFF, radius) : restBackground());
                setTextColor(has ? 0xFF111111 : 0xF2FFFFFF);
            }
            int duration = anim == Prefs.ANIM_OFF ? 0 : anim == Prefs.ANIM_SOFT ? 240 : 160;
            float scale = !has || anim == Prefs.ANIM_OFF ? 1f
                    : accent != 0 ? (anim == Prefs.ANIM_SOFT ? 1.025f : 1.045f)
                    : (anim == Prefs.ANIM_SOFT ? 1.04f : 1.08f);
            animate().scaleX(scale).scaleY(scale)
                    .translationZ(has ? Ui.dp(c, 8) : 0)
                    .setInterpolator(new DecelerateInterpolator(1.5f))
                    .setDuration(duration).start();
        });
    }

    private Drawable restBackground() {
        if (rest != null) return rest.get();
        if (accent != 0) return Ui.themedGlass(Ui.glass(radius), accent, radius, stroke);
        return Ui.glass(radius);
    }

    private Drawable focusedBackground() {
        if (focused != null) return focused.get();
        if (accent != 0) return Ui.themedFocus(accent, radius, stroke);
        return Ui.round(0xFFFFFFFF, radius);
    }

    /** Glass chips ease in with the same motion setting as tiles and the background. */
    void enter(int index) {
        if (anim == Prefs.ANIM_OFF) return;
        setAlpha(0f);
        setTranslationY(Ui.dp(getContext(), 8));
        animate().alpha(1f).translationY(0)
                .setStartDelay(45L + Math.min(index, 8) * 35L)
                .setDuration(anim == Prefs.ANIM_SOFT ? 260 : 190)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }
}
