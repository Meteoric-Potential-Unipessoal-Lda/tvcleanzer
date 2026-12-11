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
 * simply waits. Its round-capped edge stays clean and carries only real progress; no
 * decorative pulse or synthetic progress is added.
 *
 * Appearance is configurable in ⚙ → Внешний вид → Экран загрузки (and from the
 * Windows app via ConfigReceiver): background, ring colour and style, three sizes,
 * and normal / short / off motion. The off mode draws only reported checkpoints and
 * skips fades, so it also works when motion should be reduced.
 */
final class SplashView extends View {

    private final Skin skin;
    private final int bgMode, colorMode, style, motion;
    private final float sizeScale;
    private final long born = SystemClock.uptimeMillis();
    private long leaving;                  // 0 while shown; start of the fade-out
    private Runnable gone;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private Shader bg;
    private int bw, bh;

    private float target;                  // last real progress reported (never decreases)
    private float shown;                   // eased unless motion is off; always <= target
    private long last = born;              // clock of the previous frame
    private boolean complete;              // home screen is ready

    SplashView(Context c, Skin skin, Prefs prefs) {
        super(c);
        this.skin = skin;
        bgMode = prefs.bootBg();
        colorMode = prefs.bootColor();
        style = prefs.bootStyle();
        motion = prefs.bootMotion();
        switch (prefs.bootSize()) {
            case Prefs.BOOT_SIZE_STANDARD: sizeScale = 0.080f; break;
            case Prefs.BOOT_SIZE_LARGE: sizeScale = 0.095f; break;
            default: sizeScale = 0.065f; break;
        }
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

    /** Leaves according to the motion preference, then calls [done] to remove the view. */
    void dismiss(Runnable done) {
        if (leaving != 0) return;
        leaving = SystemClock.uptimeMillis();
        gone = done;
        postInvalidateOnAnimation();
    }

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
        // The previous frame ends with the ring paint in STROKE mode; backgrounds must fill.
        p.setStyle(Paint.Style.FILL);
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
        final float fadeOutMs = motion == Prefs.BOOT_MOTION_SHORT ? 250f : 500f;
        final float out = leaving == 0 ? 0f : motion == Prefs.BOOT_MOTION_OFF
                ? 1f : ease((now - leaving) / fadeOutMs);
        final float all = 1f - out;
        final int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { postInvalidateOnAnimation(); return; }

        // Never move ahead of the real checkpoint value. Reduced motion draws each update directly.
        if (motion == Prefs.BOOT_MOTION_OFF) {
            shown = target;
        } else {
            final float settleMs = motion == Prefs.BOOT_MOTION_SHORT ? 70f : 140f;
            shown += (target - shown) * (1f - (float) Math.exp(-dt / settleMs));
        }
        if (complete && shown > 0.995f) shown = 1f;

        final int ring = ringColor();
        drawBackground(c, w, h, all, ring);

        final float fadeInMs = motion == Prefs.BOOT_MOTION_SHORT ? 180f : 400f;
        final float fade = motion == Prefs.BOOT_MOTION_OFF ? all : ease(t / (fadeInMs / 1000f)) * all;
        final float R = Math.min(w, h) * sizeScale;
        final float sw = Math.max(3f, R * 0.09f);     // fine, understated stroke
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
                p.setColor(alpha(ring, 0.12f * fade));
                c.drawArc(r, a0, len, false, p);
                final float f = clamp(shown * n - i);
                if (f > 0f) {
                    p.setColor(alpha(ring, fade));
                    c.drawArc(r, a0, len * f, false, p);
                }
            }
        } else {
            p.setColor(alpha(ring, 0.12f * fade));
            c.drawCircle(cx, cy, R, p);
            if (shown > 0f) {
                p.setColor(alpha(ring, fade));
                c.drawArc(r, -90f, 360f * shown, false, p);
            }
        }

        if (leaving != 0 && out >= 1f) {
            Runnable g = gone;
            gone = null;
            if (g != null) post(g);
            return;
        }
        if (motion != Prefs.BOOT_MOTION_OFF) postInvalidateOnAnimation();
    }
}
