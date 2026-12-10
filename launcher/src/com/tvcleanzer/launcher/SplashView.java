package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Windows-fork boot screen: a ring that fills with the REAL loading progress.
 *
 * No logo, no wordmark, no "Загрузка…" text, no percentage, no synthetic
 * "creeping" progress: [shown] only ever moves towards the value reported by
 * HomeActivity (app list read, inputs read, home screen built, wallpaper decoded,
 * home ready). The arc length is therefore honest — if the TV is slow, the ring
 * simply waits. A small pulse at the arc's tip only says "still working", it does
 * not add a single percent.
 *
 * Appearance is configurable in ⚙ → Внешний вид → Экран загрузки (and from the
 * Windows app via ConfigReceiver): black / theme gradient / dim accent background,
 * accent or white ring, solid or dashed ring. Everything is drawn frame by frame
 * from the clock, so it works even where the system animation scale is 0.
 */
final class SplashView extends View {

    private final Skin skin;
    private final int bgMode, colorMode, style;
    private final long born = SystemClock.uptimeMillis();
    private long leaving;                  // 0 while shown; start of the fade-out
    private Runnable gone;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private Shader bg;
    private int bw, bh;

    private float target;                  // last real progress reported (never decreases)
    private float shown;                   // eased value on screen, always <= target
    private long last = born;              // clock of the previous frame
    private boolean complete;              // home screen is ready

    SplashView(Context c, Skin skin, Prefs prefs) {
        super(c);
        this.skin = skin;
        bgMode = prefs.bootBg();
        colorMode = prefs.bootColor();
        style = prefs.bootStyle();
        setFocusable(false);
        setClickable(false);
    }

    /** Call on the UI thread at real checkpoints of the launcher's start (0…1). */
    void setProgress(float v) {
        float n = clamp(v);
        if (n > target) target = n;
        if (target >= 1f) complete = true;
        postInvalidateOnAnimation();
    }

    boolean leaving() { return leaving != 0; }

    /** Fades out over ~0.5 s, then calls [done] (which removes the view). */
    void dismiss(Runnable done) {
        if (leaving != 0) return;
        leaving = SystemClock.uptimeMillis();
        gone = done;
        postInvalidateOnAnimation();
    }

    /** Time since the splash appeared, for the "at least a moment" rule. */
    long age() { return SystemClock.uptimeMillis() - born; }

    private static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float ease(float t) { t = clamp(t); return t * t * (3f - 2f * t); }
    private static int alpha(int color, float a) {
        return (color & 0x00FFFFFF) | (Math.round(((color >>> 24) & 0xFF) * clamp(a)) << 24);
    }

    private int ringColor() {
        return colorMode == Prefs.BOOT_COLOR_WHITE ? 0xFFFFFFFF : (skin.accent | 0xFF000000);
    }

    /** The chosen boot background. [all] is the fade-out alpha. */
    private void drawBackground(Canvas c, int w, int h, float all, int ring) {
        if (bgMode == Prefs.BOOT_BG_THEME) {
            if (bg == null || bw != w || bh != h) {
                bg = new LinearGradient(0, 0, w * 0.4f, h, skin.bgTop, skin.bgBottom,
                        Shader.TileMode.CLAMP);
                bw = w; bh = h;
            }
            p.setShader(bg);
            p.setAlpha(Math.round(255 * all));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            p.setAlpha(255);
            return;
        }
        c.drawColor(Color.argb(Math.round(255 * all), 0, 0, 0));
        if (bgMode == Prefs.BOOT_BG_ACCENT) {
            p.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.62f,
                    new int[]{alpha(ring, 0.20f * all), alpha(ring, 0)},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        final long now = SystemClock.uptimeMillis();
        final float dt = Math.min(64f, now - last);   // don't jump after a long frame
        last = now;
        final float t = (now - born) / 1000f;
        final float out = leaving == 0 ? 0f : ease((now - leaving) / 500f);
        final float all = 1f - out;
        final int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { postInvalidateOnAnimation(); return; }

        // Only smooth towards the reported value: the ring never shows progress
        // that did not happen. 140 ms time constant -> a jump still reads as motion.
        shown += (target - shown) * (1f - (float) Math.exp(-dt / 140f));
        if (complete && shown > 0.995f) shown = 1f;

        final int ring = ringColor();
        drawBackground(c, w, h, all, ring);

        final float fade = ease(t / 0.4f) * all;
        final float R = Math.min(w, h) * 0.085f;         // ring radius
        final float sw = Math.max(4f, R * 0.11f);         // ring thickness
        final float cx = w / 2f, cy = h / 2f;
        r.set(cx - R, cy - R, cx + R, cy + R);

        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(sw);

        if (style == Prefs.BOOT_STYLE_DASHED) {
            // 24 dashes: each one lights up only as the real progress reaches it.
            final int n = 24;
            final float step = 360f / n;
            final float gap = step * 0.40f;
            for (int i = 0; i < n; i++) {
                final float a0 = -90f + i * step + gap / 2f;
                final float len = step - gap;
                p.setColor(alpha(ring, 0.16f * fade));
                c.drawArc(r, a0, len, false, p);
                final float f = clamp(shown * n - i);
                if (f > 0f) {
                    p.setColor(alpha(ring, fade));
                    c.drawArc(r, a0, len * f, false, p);
                }
            }
        } else {
            p.setColor(alpha(ring, 0.16f * fade));
            c.drawCircle(cx, cy, R, p);
            if (shown > 0f) {
                p.setColor(alpha(ring, fade));
                c.drawArc(r, -90f, 360f * shown, false, p);
            }
        }

        // A soft dot at the leading edge: activity, not invented progress. It sits
        // exactly where the real value is and disappears at 100 %.
        if (shown > 0f && shown < 1f && !complete) {
            final double a = Math.toRadians(-90f + 360f * shown);
            final float px = cx + R * (float) Math.cos(a);
            final float py = cy + R * (float) Math.sin(a);
            final float pulse = 0.55f + 0.25f * (float) Math.sin(t * 3.2);
            p.setStyle(Paint.Style.FILL);
            p.setColor(alpha(ring, pulse * fade));
            c.drawCircle(px, py, sw * 0.8f, p);
        }

        if (leaving != 0 && out >= 1f) {
            Runnable g = gone;
            gone = null;
            if (g != null) post(g);
            return;
        }
        postInvalidateOnAnimation();
    }
}
