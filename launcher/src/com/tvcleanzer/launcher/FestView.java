package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Random;

/**
 * 2.75: draws a look's decorations ({@link Fest}). Two of these lie on the home screen: one under
 * the tiles and the clock, one over them (the layers marked "z":"front").
 *
 * Layer types — what a look's JSON may ask for:
 *   glow       soft blobs of light drifting slowly              count, colors, alpha, size[min,max], speed
 *   particles  falling (speed &gt; 0) or rising (&lt; 0) things       shape dot|flake|spark|image, count, size, speed,
 *                                                               drift, spin, colors, alpha[min,max], file (image)
 *   garland    a string of blinking bulbs along the top edge    bulbs, blink, colors
 *   frost      ice crystals growing from the four corners       alpha
 *   fir        a fir tree with lights and a star                anchor left|right, height, lights, colors
 *   branches   fir branches with lights in the top corners      lights, colors
 *   image      a picture from the pack                          file, anchor (9 places), width, margin, float
 *   sprite     a moving picture: frames side by side in a file  file, frames, fps, anchor, width, margin
 * Sizes are pixels of a 1920-wide screen. With animations off the picture stands still.
 */
final class FestView extends View {
    private final Fest fest;
    private final boolean front, animate;
    private final ArrayList<Layer> layers = new ArrayList<>();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean running;
    private long t0;
    private float k = 1f; // screen pixels in one pixel of the 1920-wide design
    private Bitmap blob;  // one soft round spot, tinted and stretched for every glow

    FestView(Context c, Fest fest, boolean front, boolean animate) {
        super(c);
        this.fest = fest;
        this.front = front;
        this.animate = animate;
        setFocusable(false);
        setClickable(false);
        if (android.os.Build.VERSION.SDK_INT >= 16) setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Whether the look has anything for this place (so no empty view is added). */
    static boolean has(Fest f, boolean front) {
        for (int i = 0; i < f.layers.length(); i++) {
            JSONObject o = f.layers.optJSONObject(i);
            if (o != null && "front".equals(o.optString("z", "back")) == front) return true;
        }
        return false;
    }

    void start() {
        if (running) return;
        running = true;
        if (t0 == 0) t0 = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    void stop() { running = false; }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0) return;
        k = w / 1920f;
        layers.clear();
        try {
            if (blob == null) blob = makeBlob();
            for (int i = 0; i < fest.layers.length(); i++) {
                JSONObject o = fest.layers.optJSONObject(i);
                if (o == null || "front".equals(o.optString("z", "back")) != front) continue;
                Layer l = make(o.optString("type"), o, new Random(31L * i + fest.id.hashCode()), w, h);
                if (l != null) layers.add(l);
            }
        } catch (Throwable t) {
            HomeKeyService.log("look " + fest.id + ": " + t);
            layers.clear();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (layers.isEmpty()) return;
        float t = animate ? (SystemClock.uptimeMillis() - t0) / 1000f : 7.3f;
        try {
            for (Layer l : layers) l.draw(c, t);
        } catch (Throwable e) {
            HomeKeyService.log("look " + fest.id + " stopped: " + e);
            layers.clear();
            return;
        }
        if (running && animate) postInvalidateDelayed(33);
    }

    // ── helpers ────────────────────────────────────────────────────────────────────────────────
    private abstract static class Layer { abstract void draw(Canvas c, float t); }

    private static Bitmap makeBlob() {
        int s = 96;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(s / 2f, s / 2f, s / 2f, new int[]{0xFFFFFFFF, 0x66FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(s / 2f, s / 2f, s / 2f, q);
        return b;
    }

    private final Paint glowPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final java.util.HashMap<Integer, PorterDuffColorFilter> tints = new java.util.HashMap<>();

    private void glow(Canvas c, float x, float y, float r, int color, float alpha) {
        PorterDuffColorFilter f = tints.get(color);
        if (f == null) tints.put(color, f = new PorterDuffColorFilter(color | 0xFF000000, PorterDuff.Mode.SRC_IN));
        glowPaint.setColorFilter(f);
        glowPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * 255))));
        dst.set(x - r, y - r, x + r, y + r);
        c.drawBitmap(blob, null, dst, glowPaint);
    }

    private static int[] colors(JSONObject o, int def) {
        JSONArray a = o.optJSONArray("colors");
        if (a == null || a.length() == 0) return new int[]{def};
        int[] out = new int[a.length()];
        for (int i = 0; i < out.length; i++) {
            try { out[i] = Color.parseColor(a.optString(i)); } catch (Throwable t) { out[i] = def; }
        }
        return out;
    }

    private static float[] range(JSONObject o, String key, float a, float b) {
        JSONArray r = o.optJSONArray(key);
        if (r != null && r.length() >= 2) return new float[]{(float) r.optDouble(0, a), (float) r.optDouble(1, b)};
        if (o.has(key)) { float v = (float) o.optDouble(key, a); return new float[]{v, v}; }
        return new float[]{a, b};
    }

    private static float pick(Random rnd, float[] r) { return r[0] + rnd.nextFloat() * (r[1] - r[0]); }

    private Bitmap picture(String file, int maxW) {
        if (fest.dir == null || file == null || file.isEmpty() || file.contains("/") || file.contains("..")) return null;
        File f = new File(fest.dir, file);
        if (!f.isFile() || f.length() > 12_000_000) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int s = 1;
        while (o.outWidth / (s * 2) >= maxW) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** Where a picture of the size w×h stands: "top-left" … "bottom-right", "center". */
    private static float[] place(String anchor, float w, float h, float m, int vw, int vh) {
        float x = anchor.contains("left") ? m : anchor.contains("right") ? vw - w - m : (vw - w) / 2f;
        float y = anchor.contains("top") ? m : anchor.contains("bottom") ? vh - h - m : (vh - h) / 2f;
        return new float[]{x, y};
    }

    private Layer make(String type, JSONObject o, Random rnd, int w, int h) {
        switch (type) {
            case "glow": return glowLayer(o, rnd, w, h);
            case "particles": return particles(o, rnd, w, h);
            case "garland": return garland(o, w);
            case "frost": return frost(o, rnd, w, h);
            case "fir": return fir(o, rnd, w, h);
            case "branches": return branches(o, rnd, w);
            case "image": return image(o, w, h);
            case "sprite": return sprite(o, w, h);
            default:
                HomeKeyService.log("look " + fest.id + ": this launcher does not know the layer «" + type + "»");
                return null;
        }
    }

    private Layer glowLayer(JSONObject o, Random rnd, final int w, final int h) {
        final int n = Math.min(40, o.optInt("count", 12));
        final int[] cols = colors(o, 0xFFFFFFFF);
        final float alpha = (float) o.optDouble("alpha", 0.08), speed = (float) o.optDouble("speed", 5) * k;
        final float[] size = range(o, "size", 120, 380);
        final float[] x = new float[n], y = new float[n], r = new float[n], ph = new float[n];
        final int[] col = new int[n];
        for (int i = 0; i < n; i++) {
            x[i] = rnd.nextFloat() * w; y[i] = rnd.nextFloat() * h; r[i] = pick(rnd, size) * k / 2f;
            ph[i] = rnd.nextFloat() * 6.28f; col[i] = cols[rnd.nextInt(cols.length)];
        }
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                for (int i = 0; i < n; i++) {
                    float dx = (float) Math.sin(t * 0.05f + ph[i]) * speed * 8, dy = (float) Math.cos(t * 0.04f + ph[i]) * speed * 6;
                    glow(c, x[i] + dx, y[i] + dy, r[i], col[i], alpha * 2.2f * (0.8f + 0.2f * (float) Math.sin(t * 0.3f + ph[i])));
                }
            }
        };
    }

    private Layer particles(JSONObject o, Random rnd, final int w, final int h) {
        final int n = Math.min(300, o.optInt("count", 60));
        final String shape = o.optString("shape", "dot");
        final int[] cols = colors(o, 0xFFFFFFFF);
        final float[] size = range(o, "size", 2, 6), speed = range(o, "speed", 20, 60), al = range(o, "alpha", 0.3f, 0.85f);
        final float drift = (float) o.optDouble("drift", 12) * k, spin = (float) o.optDouble("spin", 0);
        final float[] x = new float[n], y = new float[n], r = new float[n], v = new float[n], a = new float[n], ph = new float[n];
        final int[] col = new int[n];
        float maxR = 0;
        for (int i = 0; i < n; i++) {
            x[i] = rnd.nextFloat() * w; y[i] = rnd.nextFloat(); r[i] = pick(rnd, size) * k; v[i] = pick(rnd, speed) * k;
            a[i] = pick(rnd, al); ph[i] = rnd.nextFloat() * 6.28f; col[i] = cols[rnd.nextInt(cols.length)];
            maxR = Math.max(maxR, r[i]);
        }
        final float pad = maxR * 2 + 4, span = h + pad * 2;
        final Bitmap pic = "image".equals(shape) ? picture(o.optString("file"), Math.max(8, Math.round(maxR * 2))) : null;
        if ("image".equals(shape) && pic == null) return null;
        final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        q.setStrokeCap(Paint.Cap.ROUND);
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                for (int i = 0; i < n; i++) {
                    float yy = ((y[i] * span + v[i] * t) % span + span) % span - pad;
                    float xx = x[i] + (float) Math.sin(t * 0.6f + ph[i]) * drift;
                    switch (shape) {
                        case "flake": {
                            q.setStyle(Paint.Style.STROKE);
                            q.setColor(col[i]); q.setAlpha(Math.round(a[i] * 255));
                            q.setStrokeWidth(Math.max(1.2f, r[i] / 11f));
                            c.save();
                            c.translate(xx, yy);
                            c.rotate((float) Math.toDegrees(t * spin + ph[i]));
                            for (int arm = 0; arm < 6; arm++) {
                                c.drawLine(0, 0, 0, -r[i], q);
                                c.drawLine(0, -r[i] * 0.45f, r[i] * 0.22f, -r[i] * 0.63f, q);
                                c.drawLine(0, -r[i] * 0.45f, -r[i] * 0.22f, -r[i] * 0.63f, q);
                                c.drawLine(0, -r[i] * 0.7f, r[i] * 0.2f, -r[i] * 0.86f, q);
                                c.drawLine(0, -r[i] * 0.7f, -r[i] * 0.2f, -r[i] * 0.86f, q);
                                c.rotate(60);
                            }
                            c.restore();
                            break;
                        }
                        case "spark":
                            glow(c, xx, yy, r[i] * 1.6f, col[i], a[i] * (0.55f + 0.45f * (float) Math.sin(t * 2.2f + ph[i])));
                            break;
                        case "image":
                            q.setAlpha(Math.round(a[i] * 255));
                            dst.set(xx - r[i], yy - r[i] * pic.getHeight() / pic.getWidth(), xx + r[i], yy + r[i] * pic.getHeight() / pic.getWidth());
                            c.save();
                            c.rotate((float) Math.toDegrees(t * spin + ph[i]), xx, yy);
                            c.drawBitmap(pic, null, dst, q);
                            c.restore();
                            break;
                        default:
                            q.setStyle(Paint.Style.FILL);
                            q.setColor(col[i]); q.setAlpha(Math.round(a[i] * 255));
                            c.drawCircle(xx, yy, r[i], q);
                    }
                }
            }
        };
    }

    private Layer garland(JSONObject o, final int w) {
        final int n = Math.max(6, Math.min(60, o.optInt("bulbs", 24)));
        final int[] cols = colors(o, 0xFFFFD166);
        final float blink = (float) o.optDouble("blink", 1.2);
        final float seg = w / (float) n, sag = 30 * k;
        final Path wire = new Path();
        wire.moveTo(-seg, 6 * k);
        for (int i = 0; i <= n; i++) {
            float x0 = i * seg;
            wire.cubicTo(x0 + seg * 0.3f, sag + 4 * k, x0 + seg * 0.7f, sag + 4 * k, x0 + seg, 6 * k);
        }
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1.5f, 3 * k));
        line.setColor(0x8CC6D8CC);
        final Paint bulb = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF oval = new RectF();
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                c.drawPath(wire, line);
                for (int i = 0; i < n; i++) {
                    float x = i * seg + seg / 2f, y = sag + 6 * k;
                    int col = cols[i % cols.length];
                    // neighbours of one colour breathe together, the colours out of step
                    float lit = 0.55f + 0.45f * (float) Math.sin(t * blink + (i % cols.length) * 1.7f);
                    glow(c, x, y, 46 * k, col, 0.5f * lit);
                    bulb.setColor(col);
                    bulb.setAlpha(Math.round(255 * (0.6f + 0.4f * lit)));
                    oval.set(x - 8 * k, y - 11 * k, x + 8 * k, y + 11 * k);
                    c.drawOval(oval, bulb);
                }
            }
        };
    }

    /** Still pictures are painted once into a bitmap: drawing hundreds of lines a frame is what
     *  slows a weak TV down. */
    private Layer frost(JSONObject o, Random rnd, int w, int h) {
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeCap(Paint.Cap.ROUND);
        float alpha = (float) o.optDouble("alpha", 0.3);
        float[][] corners = {{0, 0, 0}, {w, 0, 90}, {w, h, 180}, {0, h, 270}};
        for (float[] cr : corners) {
            for (int i = 0; i < 70; i++) {
                double a = Math.toRadians(cr[2] + rnd.nextFloat() * 90);
                float ln = (60 + rnd.nextFloat() * 270) * k;
                q.setStrokeWidth((0.8f + rnd.nextFloat() * 1.4f) * Math.max(1f, k));
                q.setColor(0xFFFFFFFF);
                q.setAlpha(Math.round(255 * alpha * (0.35f + rnd.nextFloat() * 0.75f)));
                float x2 = cr[0] + ln * (float) Math.cos(a), y2 = cr[1] + ln * (float) Math.sin(a);
                c.drawLine(cr[0], cr[1], x2, y2, q);
                for (float tt : new float[]{0.5f, 0.75f}) {
                    float bx = cr[0] + ln * tt * (float) Math.cos(a), by = cr[1] + ln * tt * (float) Math.sin(a);
                    for (int s = -1; s <= 1; s += 2) {
                        c.drawLine(bx, by, bx + ln * 0.16f * (float) Math.cos(a + s * 0.6), by + ln * 0.16f * (float) Math.sin(a + s * 0.6), q);
                    }
                }
            }
        }
        return new Layer() { @Override void draw(Canvas cv, float t) { cv.drawBitmap(b, 0, 0, null); } };
    }

    private Layer fir(JSONObject o, Random rnd, int w, int h) {
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(0xEB0E2A1C);
        final boolean right = !"left".equals(o.optString("anchor", "right"));
        final float th = (float) o.optDouble("height", 560) * k;
        final float cx = right ? w - 260 * k : 260 * k;
        float[][] trees = {{cx, th}, {cx + (right ? 130 : -130) * k, th * 0.72f}, {cx - (right ? 130 : -130) * k, th * 0.6f}};
        Path path = new Path();
        for (float[] tr : trees) {
            for (int i = 0; i < 4; i++) {
                float tw = tr[1] * (0.22f + 0.13f * i), top = h + 10 * k - tr[1] + tr[1] * 0.2f * i, bot = top + tr[1] * 0.36f;
                path.reset();
                path.moveTo(tr[0], top); path.lineTo(tr[0] + tw, bot); path.lineTo(tr[0] - tw, bot); path.close();
                c.drawPath(path, q);
            }
        }
        final int n = Math.min(80, o.optInt("lights", 34));
        final int[] cols = colors(o, 0xFFFFD27A);
        final float[] lx = new float[n], ly = new float[n], ph = new float[n];
        final int[] lc = new int[n];
        for (int i = 0; i < n; i++) {
            // inside the tall tree's outline: narrower towards the top
            float up = rnd.nextFloat();
            lx[i] = cx + (rnd.nextFloat() - 0.5f) * 2 * th * (0.10f + 0.42f * (1 - up));
            ly[i] = h - 30 * k - up * th * 0.86f;
            ph[i] = rnd.nextFloat() * 6.28f; lc[i] = cols[rnd.nextInt(cols.length)];
        }
        final float sx = cx, sy = h + 10 * k - th;
        final Path star = new Path();
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float r = (i % 2 == 0 ? 26 : 11) * k;
            if (i == 0) star.moveTo(sx + r * (float) Math.cos(a), sy + r * (float) Math.sin(a));
            else star.lineTo(sx + r * (float) Math.cos(a), sy + r * (float) Math.sin(a));
        }
        star.close();
        final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setColor(0xFFFFE08A);
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                cv.drawBitmap(b, 0, 0, null);
                for (int i = 0; i < n; i++) glow(cv, lx[i], ly[i], 16 * k, lc[i], 0.45f + 0.5f * (float) Math.abs(Math.sin(t * 0.9f + ph[i])));
                glow(cv, sx, sy, 90 * k, 0xFFFFE08A, 0.30f + 0.1f * (float) Math.sin(t * 1.3f));
                cv.drawPath(star, sp);
            }
        };
    }

    private Layer branches(JSONObject o, Random rnd, int w) {
        final int bh = Math.round(170 * k);
        final Bitmap b = Bitmap.createBitmap(w, Math.max(1, bh), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeCap(Paint.Cap.ROUND);
        final int n = Math.min(30, o.optInt("lights", 9));
        final int[] cols = colors(o, 0xFFFFD27A);
        final float[] lx = new float[n * 2], ly = new float[n * 2], ph = new float[n * 2];
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < 70; i++) {
                float bx = rnd.nextFloat() * 520 * k, by = (rnd.nextFloat() * 80 - 10) * k * (1 - bx / (700 * k));
                float x = side == 0 ? bx : w - bx;
                q.setColor(0xFF1E5A3A);
                q.setAlpha(Math.round(255 * (0.5f + rnd.nextFloat() * 0.45f)));
                q.setStrokeWidth((2 + rnd.nextFloat() * 2) * Math.max(1f, k));
                double a = 0.2 + rnd.nextFloat() * 1.1;
                float ln = (30 + rnd.nextFloat() * 50) * k;
                c.drawLine(x, by, x + (side == 0 ? 1 : -1) * ln * (float) Math.cos(a), by + ln * (float) Math.sin(a), q);
            }
            for (int i = 0; i < n; i++) {
                float bx = (40 + i * 52 + (rnd.nextFloat() - 0.5f) * 20) * k;
                lx[side * n + i] = side == 0 ? bx : w - bx;
                ly[side * n + i] = (30 + rnd.nextFloat() * 50) * k * (1 - bx / (800 * k)) + 12 * k;
                ph[side * n + i] = rnd.nextFloat() * 6.28f;
            }
        }
        final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(0xFFFFF1C2);
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                cv.drawBitmap(b, 0, 0, null);
                for (int i = 0; i < lx.length; i++) {
                    glow(cv, lx[i], ly[i], 34 * k, cols[i % cols.length], 0.45f + 0.4f * (float) Math.abs(Math.sin(t * 0.8f + ph[i])));
                    cv.drawCircle(lx[i], ly[i], 6 * k, dot);
                }
            }
        };
    }

    private Layer image(JSONObject o, int w, int h) {
        final float pw = (float) o.optDouble("width", 400) * k;
        final Bitmap b = picture(o.optString("file"), Math.round(pw));
        if (b == null) return null;
        final float ph = pw * b.getHeight() / b.getWidth(), fl = (float) o.optDouble("float", 0) * k;
        final float[] at = place(o.optString("anchor", "bottom-right"), pw, ph, (float) o.optDouble("margin", 0) * k, w, h);
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float dy = fl == 0 ? 0 : (float) Math.sin(t * 0.8f) * fl;
                dst.set(at[0], at[1] + dy, at[0] + pw, at[1] + dy + ph);
                c.drawBitmap(b, null, dst, q);
            }
        };
    }

    private Layer sprite(JSONObject o, int w, int h) {
        final int frames = Math.max(1, Math.min(120, o.optInt("frames", 1)));
        final float pw = (float) o.optDouble("width", 400) * k, fps = (float) o.optDouble("fps", 12);
        final Bitmap b = picture(o.optString("file"), Math.round(pw) * frames);
        if (b == null) return null;
        final int fw = b.getWidth() / frames;
        if (fw <= 0) return null;
        final float ph = pw * b.getHeight() / fw;
        final float[] at = place(o.optString("anchor", "bottom-right"), pw, ph, (float) o.optDouble("margin", 0) * k, w, h);
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect src = new Rect();
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                int f = (int) (t * fps) % frames;
                src.set(f * fw, 0, f * fw + fw, b.getHeight());
                dst.set(at[0], at[1], at[0] + pw, at[1] + ph);
                c.drawBitmap(b, src, dst, q);
            }
        };
    }
}
