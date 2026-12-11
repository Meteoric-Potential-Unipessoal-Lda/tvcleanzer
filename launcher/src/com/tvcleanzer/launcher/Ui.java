package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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

    /** Smoked, theme-tinted glass for top-bar actions and TV inputs. The base may be [Frost],
     *  so a photo or live wallpaper stays visible beneath the dark veil and accent hairline. */
    static Drawable themedGlass(Drawable base, int accent, float radiusPx, int strokePx) {
        GradientDrawable smoke = round(0x38040A12, radiusPx);
        GradientDrawable tint = round(withAlpha(accent, 0x12), radiusPx);
        GradientDrawable edge = ring(withAlpha(accent, 0x70), Math.max(1, strokePx), radiusPx);
        return new LayerDrawable(new Drawable[]{base, smoke, tint, edge});
    }

    /** Focused glass remains dark for contrast, with a clear theme-colour edge instead of a white
     *  flash. The small scale/elevation transition is handled by Pill. */
    static Drawable themedFocus(int accent, float radiusPx, int strokePx) {
        return themedFocus(round(0xC90A101A, radiusPx), accent, radiusPx, strokePx);
    }

    static Drawable themedFocus(Drawable base, int accent, float radiusPx, int strokePx) {
        GradientDrawable smoke = round(0x38040A12, radiusPx);
        GradientDrawable tint = round(withAlpha(accent, 0x20), radiusPx);
        GradientDrawable edge = ring(withAlpha(accent, 0xE0), Math.max(1, strokePx), radiusPx);
        return new LayerDrawable(new Drawable[]{base, smoke, tint, edge});
    }

    /** A translucent surface with a directional highlight and a single bright rim. */
    static GradientDrawable showcaseGlass(float radius, int accent, boolean light,
                                          int transparency, int stroke, boolean focused) {
        int opacity = 100 - transparency * 20;
        int tint = blend(light ? 0xFFE5EDFF : 0xFF080C18, accent, light ? 12 : 16);
        int highlight = light ? 0xFFF9FCFF : blend(tint, 0xFFDAE8FF, 20);
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{withAlpha(highlight, (light ? 150 : 220) * opacity / 100),
                        withAlpha(tint, (light ? 102 : 191) * opacity / 100),
                        withAlpha(tint, (light ? 50 : 152) * opacity / 100)});
        surface.setCornerRadius(radius);
        surface.setStroke(stroke, focused ? withAlpha(blend(accent, 0xFFFFFFFF, 58), 238)
                : withAlpha(0xFFE4EFFF, 30 + opacity / 3));
        return surface;
    }

    private static int blend(int base, int tint, int percent) {
        int rest = 100 - percent;
        return android.graphics.Color.rgb(
                (android.graphics.Color.red(base) * rest + android.graphics.Color.red(tint) * percent) / 100,
                (android.graphics.Color.green(base) * rest + android.graphics.Color.green(tint) * percent) / 100,
                (android.graphics.Color.blue(base) * rest + android.graphics.Color.blue(tint) * percent) / 100);
    }

    /** The favourites shelf in the owner's chosen look ([Prefs.shelf]). */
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
