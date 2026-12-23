package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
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
 * 2.76 — more shapes for particles (petal, leaf, heart, bubble, streak, bat; "vx" moves them sideways) and:
 *   stars      a still sky with a few stars that twinkle        count, bright, colors
 *   moon       a moon with a glow                               anchor, size, crescent, color
 *   rays       beams of light from above (under water)          count, alpha
 *   fireworks  bursts that open and fade                        colors, every, area[x0,y0,x1,y1] (parts of the screen)
 *   aurora     slow curtains of light along the top             colors, alpha
 *   skyline    a town's outline with lit windows                color, colors (windows), height
 *   matrix     columns of falling signs, dimmer in the middle   color, columns
 *   planet     a planet with a ring                             anchor, size, colors[light,dark]
 *   comet      a shooting star now and then                     every
 *   pumpkins   two glowing pumpkins in the bottom corners       size
 *   blossom    a flowering branch in a top corner               anchor, colors
 *   heat       a warm flickering glow from below                color, alpha
 *   hills      a dark outline of mountains at the bottom        color, height
 * 2.77 — looks made of pictures (photographs and cut-out things instead of drawn ones):
 *   photo      a picture over the whole screen, slowly breathing  file, dim, zoom, focus[x,y]
 *   twinkle    lights of the photo that glint, breathe, flicker   pts[x,y,…] (pixels of the 1920×1080 picture),
 *                                                               or box[x0,y0,x1,y1] + count; mode glint|breathe|flicker,
 *                                                               size, colors | cols (one for each), alpha, speed
 *   particles  with "shape":"image": cells (pictures side by side in the file, one for each particle),
 *              flap (the cells are one movement, so many a second), tumble, upright + wobble, pulse, add (light adds up),
 *              tint, both (with vx: half of them go the other way), pop (each one bursts on its way),
 *              area[x0,y0,x1,y1] (they live inside this part of the picture and fade at its ends)
 *   fireworks  file + cells: photographed bursts instead of drawn ones
 *   image      alpha, fill (stretched over the whole screen)
 *   show       a fireworks display that does not repeat: single     files[small,mid,big], cells[n,n,n], cols[n,n,n],
 *              shells, volleys of small ones, pairs, a giant one, a finale;  area[x0,y0,x1,y1], horizon (the water's line, 0 — none)
 *              every shell climbs with a tail, bursts and droops
 *   clip       a short film inside the photo (a fire, a moving sky): file, cells, cols, fps, at[x,y,w,h] (pixels of the
 *              1920×1080 picture), add (its light adds up), pingpong (there and back — for what has no direction);
 *              pulse[min,max] + speed, phase, buzz — one frame that grows dim and bright (a neon sign)
 * 2.81:
 *   flyby      now and then something flies across the screen     file, width, every, speed, y[min,max] (parts of the height),
 *              (the picture looks to the left)                    bob, both (from either side), first (seconds before the first one)
 *   peek       a creature rises from below, looks at you, blinks  file (two cells: eyes open, eyes shut), width, every
 *   orbit      glints running round an ellipse (a planet's ring)  at[cx,cy], radii[a,b], tilt, count, speed, size, color
 *   particles  "face":true — with vx, the picture (which looks left) is turned to where it goes
 * A look may have "sound" (a res/raw name that goes round), "volume" and "pops" (fireworks bang) — see FestSound.
 *   twinkle    "mode":"garland" — the bulbs run through programs (breathing, a running wave, every other one,
 *              colour after colour, sparkling, filling up), each for "hold" seconds
 * A "file" without a dot is one of the launcher's own pictures (res/drawable-nodpi/fx_*), with a dot — the pack's.
 * A look may set "fps" (30 by default): heavy pictures ask for fewer frames.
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
    private int frameMs = 33;
    // 2.77: where the photo lies now — a pixel (x, y) of the 1920-wide picture is at phX + x·phS, phY + y·phS.
    // 0 — there is no photo, and such pixels are simply ×k
    private float phS, phX, phY;

    // 2.85: where on the screen the owner looks now — the middle of the tile in focus («красные глаза,
    // которые двигаются по мере переключения приложений, типа следят за ним»). −1: nowhere yet
    private volatile float gazeX = -1f, gazeY = -1f;
    private boolean watches;

    /** The tile in focus moved: a look with eyes turns them there. */
    void gaze(float x, float y) {
        gazeX = x; gazeY = y;
        if (watches && !(running && animate)) postInvalidate();
    }

    private float mx(float x) { return phS > 0 ? phX + x * phS : x * k; }
    private float my(float y) { return phS > 0 ? phY + y * phS : y * k; }
    private float ms() { return phS > 0 ? phS : k; }

    /** 2.96 «Только украшения»: the decorations alone, as over the owner's wallpaper. */
    private boolean decorOnly;

    FestView(Context c, Fest fest, boolean front, boolean animate, boolean decorOnly) {
        this(c, fest, front, animate);
        this.decorOnly = decorOnly;
    }

    FestView(Context c, Fest fest, boolean front, boolean animate) {
        super(c);
        this.fest = fest;
        this.front = front;
        this.animate = animate;
        frameMs = Math.max(16, Math.min(200, 1000 / Math.max(5, fest.fps)));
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
        if (!front) { try { FestSound.start(getContext(), fest, animate && new Prefs(getContext()).festSound()); } catch (Throwable ignored) {} }
        if (t0 == 0) t0 = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    void stop() {
        if (running && !front) FestSound.stop();
        running = false;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0) return;
        k = w / 1920f;
        phS = 0;
        layers.clear();
        try {
            if (blob == null) blob = makeBlob();
            final Prefs pr = new Prefs(getContext());
            final boolean bare = decorOnly || (pr.festOwn() && pr.ownBackground());
            for (int i = 0; i < fest.layers.length(); i++) {
                JSONObject o = fest.layers.optJSONObject(i);
                if (o == null || "front".equals(o.optString("z", "back")) != front) continue;
                // 2.85: a part the owner switched off; and over his own wallpaper the look's photograph
                // and what is tied to its places (lights, a fire) are left out
                String part = o.optString("name"), ty = o.optString("type");
                if (!part.isEmpty() && pr.festHidden(fest.id, part)) continue;
                if (bare && ("photo".equals(ty) || ("twinkle".equals(ty) && !front) || "clip".equals(ty) || "orbit".equals(ty) || "eyes".equals(ty))) continue;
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
        if (running && animate) postInvalidateDelayed(frameMs);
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
        if (file == null || file.isEmpty() || file.contains("/") || file.contains("..")) return null;
        if (file.indexOf('.') < 0) { // 2.77: one of the launcher's own pictures
            int id = getResources().getIdentifier(file, "drawable", getContext().getPackageName());
            if (id == 0) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            o.inScaled = false;
            BitmapFactory.decodeResource(getResources(), id, o);
            int s = 1;
            while (o.outWidth / (s * 2) >= maxW) s *= 2;
            o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inSampleSize = s;
            return BitmapFactory.decodeResource(getResources(), id, o);
        }
        if (fest.dir == null) return null;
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
            case "stars": return stars(o, rnd, w, h);
            case "moon": return moon(o, w, h);
            case "rays": return rays(o, rnd, w, h);
            case "fireworks": return fireworks(o, rnd, w, h);
            case "aurora": return aurora(o, w, h);
            case "skyline": return skyline(o, rnd, w, h);
            case "matrix": return matrix(o, rnd, w, h);
            case "planet": return planet(o, w, h);
            case "comet": return comet(o, rnd, w, h);
            case "pumpkins": return pumpkins(o, w, h);
            case "blossom": return blossom(o, rnd, w, h);
            case "heat": return heat(o, w, h);
            case "hills": return hills(o, rnd, w, h);
            case "photo": return photo(o, w, h);
            case "twinkle": return twinkle(o, rnd);
            case "show": return show(o, rnd, w, h);
            case "clip": return clip(o);
            case "flyby": return flyby(o, rnd, w, h);
            case "peek": return peek(o, rnd, w, h);
            case "orbit": return orbit(o, rnd);
            case "fish": return fish(o, rnd, w, h);
            case "eyes": return eyes(o);
            case "mist": return mist(o, rnd);
            case "tale": return tale(o, rnd);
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
        final float[] vxr = o.has("vx") ? range(o, "vx", 0, 0) : null;
        final float[] vx = new float[n];
        // 2.77: cut-out pictures — several in one file, a movement of them, a part of the photo to live in
        final int cells = Math.max(1, Math.min(64, o.optInt("cells", 1)));
        final float flap = (float) o.optDouble("flap", 0), pulse = (float) o.optDouble("pulse", 0);
        final float wobble = (float) o.optDouble("wobble", 0);
        final boolean tumble = o.optBoolean("tumble"), upright = o.optBoolean("upright");
        // 2.80: each one bursts somewhere on its way («сердечки чтобы лопались»)
        final boolean pop = o.optBoolean("pop");
        final boolean face = o.optBoolean("face");
        final JSONArray ar = o.optJSONArray("area");
        final float[] box = ar != null && ar.length() >= 4
                ? new float[]{(float) ar.optDouble(0), (float) ar.optDouble(1), (float) ar.optDouble(2), (float) ar.optDouble(3)} : null;
        final int[] cell = new int[n];
        final Path unit = unitShape(shape);
        final float[] x = new float[n], y = new float[n], r = new float[n], v = new float[n], a = new float[n], ph = new float[n];
        final int[] col = new int[n];
        float maxR = 0;
        for (int i = 0; i < n; i++) {
            x[i] = rnd.nextFloat() * w; y[i] = rnd.nextFloat(); r[i] = pick(rnd, size) * k; v[i] = pick(rnd, speed) * k;
            a[i] = pick(rnd, al); ph[i] = rnd.nextFloat() * 6.28f; col[i] = cols[rnd.nextInt(cols.length)];
            vx[i] = vxr == null ? 0 : pick(rnd, vxr) * k;
            if (o.optBoolean("both") && rnd.nextBoolean()) vx[i] = -vx[i];
            cell[i] = rnd.nextInt(cells);
            maxR = Math.max(maxR, r[i]);
        }
        final float pad = maxR * 2 + 4, span = h + pad * 2, spanX = w + pad * 2;
        final Bitmap pic = "image".equals(shape) ? picture(o.optString("file"), Math.max(8, Math.round(maxR * 2)) * cells) : null;
        if ("image".equals(shape) && pic == null) return null;
        final int cw = pic == null ? 1 : Math.max(1, pic.getWidth() / cells);
        final Rect src = new Rect();
        final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        q.setStrokeCap(Paint.Cap.ROUND);
        if (pic != null && o.optBoolean("add")) q.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        if (pic != null && o.has("tint")) {
            try { q.setColorFilter(new PorterDuffColorFilter(Color.parseColor(o.optString("tint")), PorterDuff.Mode.MULTIPLY)); }
            catch (Throwable ignored) {}
        }
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                for (int i = 0; i < n; i++) {
                    float yy = ((y[i] * span + v[i] * t) % span + span) % span - pad;
                    float xx = x[i] + (float) Math.sin(t * 0.6f + ph[i]) * drift;
                    if (vx[i] != 0) xx = ((x[i] + vx[i] * t) % spanX + spanX) % spanX - pad + (float) Math.sin(t * 0.6f + ph[i]) * drift;
                    float edge = 1f;
                    if (box != null) { // inside a part of the picture: in at one end, out at the other
                        float bx0 = mx(box[0]), by0 = my(box[1]), bw = mx(box[2]) - bx0, bh = my(box[3]) - by0;
                        if (bw <= 0 || bh <= 0) continue;
                        float fy = ((y[i] + v[i] * t / bh) % 1f + 1f) % 1f, fx = x[i] / w;
                        if (vx[i] != 0) { fx = ((fx + vx[i] * t / bw) % 1f + 1f) % 1f; edge = Math.min(1f, 5f * Math.min(fx, 1f - fx)); }
                        if (v[i] != 0) edge = Math.min(edge, Math.min(1f, 4f * Math.min(fy, 1f - fy)));
                        xx = bx0 + fx * bw + (float) Math.sin(t * 0.6f + ph[i]) * drift;
                        yy = by0 + fy * bh + (vx[i] != 0 ? (float) Math.sin(t * 0.8f + ph[i] * 2) * drift : 0);
                    }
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
                        case "image": {
                            float al = a[i] * edge, grow = 1f;
                            if (pulse > 0) al *= 0.55f + 0.45f * (float) Math.sin(t * pulse + ph[i] * 3);
                            if (pop && v[i] != 0) {
                                // how far along its way it is, 0…1, and where on that way it bursts
                                float way = (yy + pad) / span;
                                if (v[i] < 0) way = 1f - way;
                                float at = 0.30f + 0.55f * (ph[i] / 6.28f);
                                if (way > at) {
                                    float since = (way - at) * span / Math.abs(v[i]); // seconds
                                    if (since > 0.26f) break; // gone until it comes round again
                                    float f = since / 0.26f;
                                    grow = 1f + 0.9f * f;
                                    al *= 1f - f;
                                    glow(c, xx, yy, r[i] * (1.2f + 2.2f * f), 0xFFFFD0DC, 0.5f * (1f - f));
                                }
                            }
                            q.setAlpha(Math.max(0, Math.min(255, Math.round(al * 255))));
                            int ci = cell[i];
                            if (flap > 0 && cells > 1) { // there and back through the cells: wings up … down … up
                                int per = cells * 2 - 2;
                                ci = (int) (t * flap * (0.85f + 0.3f * a[i]) + ph[i] * 5) % per;
                                if (ci >= cells) ci = per - ci;
                            }
                            src.set(ci * cw, 0, ci * cw + cw, pic.getHeight());
                            float hh = r[i] * pic.getHeight() / cw;
                            c.save();
                            c.translate(xx, yy);
                            if (upright) { if (wobble != 0) c.rotate((float) Math.sin(t * 0.9f + ph[i]) * wobble); }
                            // every second one turns the other way
                            else c.rotate((float) Math.toDegrees(t * spin * ((i & 1) == 0 ? 1 : -1) + ph[i]));
                            // a leaf or a petal turning over shows its edge now and then
                            if (face && vx[i] > 0) c.scale(-1f, 1f);
                            if (tumble) c.scale(0.3f + 0.7f * (float) Math.abs(Math.cos(t * (0.7f + 0.6f * a[i]) + ph[i])), 1f);
                            dst.set(-r[i] * grow, -hh * grow, r[i] * grow, hh * grow);
                            c.drawBitmap(pic, src, dst, q);
                            c.restore();
                            break;
                        }
                        case "bubble":
                            q.setStyle(Paint.Style.STROKE);
                            q.setStrokeWidth(Math.max(1.5f, 2 * k));
                            q.setColor(col[i]); q.setAlpha(Math.round(a[i] * 255));
                            c.drawCircle(xx, yy, r[i], q);
                            q.setStyle(Paint.Style.FILL);
                            c.drawCircle(xx - r[i] * 0.35f, yy - r[i] * 0.35f, r[i] * 0.18f, q);
                            break;
                        case "streak":
                            q.setStyle(Paint.Style.STROKE);
                            q.setStrokeWidth(Math.max(1.2f, 2 * k));
                            q.setColor(col[i]); q.setAlpha(Math.round(a[i] * 255));
                            c.drawLine(xx, yy, xx + r[i] * 0.28f, yy + r[i], q);
                            break;
                        case "petal": case "leaf": case "heart": case "bat": {
                            q.setStyle(Paint.Style.FILL);
                            q.setColor(col[i]); q.setAlpha(Math.round(a[i] * 255));
                            c.save();
                            c.translate(xx, yy);
                            if ("bat".equals(shape)) {
                                // the wings beat; a bat keeps level
                                c.scale(r[i], r[i] * (0.55f + 0.45f * (float) Math.sin(t * 9f + ph[i])));
                            } else {
                                if (!"heart".equals(shape)) c.rotate((float) Math.toDegrees(t * spin + ph[i]));
                                // a leaf or a petal turning over shows its edge now and then
                                float flip = "heart".equals(shape) ? 1f : 0.35f + 0.65f * (float) Math.abs(Math.cos(t * 1.1f + ph[i]));
                                c.scale(r[i] * flip, r[i]);
                            }
                            c.drawPath(unit, q);
                            c.restore();
                            break;
                        }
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
        q.setAlpha(Math.max(0, Math.min(255, (int) Math.round(o.optDouble("alpha", 1) * 255))));
        final boolean fill = o.optBoolean("fill");
        final int vw = w, vh = h;
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float dy = fl == 0 ? 0 : (float) Math.sin(t * 0.8f) * fl;
                if (fill) dst.set(0, 0, vw, vh);
                else dst.set(at[0], at[1] + dy, at[0] + pw, at[1] + dy + ph);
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

    // ── 2.77: looks made of pictures ───────────────────────────────────────────────────────────
    /** A photograph over the whole screen. It grows and shrinks a little, very slowly, so that the
     *  screen is not a still picture; "dim" darkens it for the tiles and the text to read well. */
    private Layer photo(JSONObject o, final int w, final int h) {
        final Bitmap b = picture(o.optString("file"), w);
        if (b == null) return null;
        final float dim = (float) o.optDouble("dim", 0.2), zoom = (float) o.optDouble("zoom", 0.035);
        JSONArray f = o.optJSONArray("focus");
        final float fx = f != null && f.length() >= 2 ? (float) f.optDouble(0, 0.5) : 0.5f, fy = f != null && f.length() >= 2 ? (float) f.optDouble(1, 0.5) : 0.5f;
        final float base = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Matrix m = new Matrix();
        final int veil = Color.argb(Math.max(0, Math.min(255, Math.round(dim * 255))), 0, 0, 0);
        // the tiles' rows and the dock stand at the bottom: a little darker there
        final Paint shade = new Paint();
        final float low = (float) o.optDouble("shade", 0.25);
        if (low > 0) shade.setShader(new LinearGradient(0, h * 0.45f, 0, h, 0x00000000,
                Color.argb(Math.min(255, Math.round(low * 255)), 0, 0, 0), Shader.TileMode.CLAMP));
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float s = base * (1f + zoom * (0.5f - 0.5f * (float) Math.cos(t * 0.06f)));
                float x = (w - b.getWidth() * s) * fx, y = (h - b.getHeight() * s) * fy;
                m.setScale(s, s);
                m.postTranslate(x, y);
                c.drawBitmap(b, m, q);
                phS = s * b.getWidth() / 1920f; phX = x; phY = y;
                if (dim > 0) c.drawColor(veil);
                if (low > 0) c.drawRect(0, h * 0.45f, w, h, shade);
            }
        };
    }

    /** The photo's own lights come alive: the bulbs of a tree glint, a garland breathes, a fire
     *  and candles flicker. "pts" are places in the 1920×1080 picture, found when it was made. */
    private Layer twinkle(JSONObject o, Random rnd) {
        JSONArray pa = o.optJSONArray("pts");
        JSONArray bx = o.optJSONArray("box");
        if (pa == null && bx != null && bx.length() >= 4) { // "count" places anywhere in a part of the picture (a sky)
            pa = new JSONArray();
            for (int i = Math.min(400, o.optInt("count", 30)); i > 0; i--) {
                pa.put((int) Math.round(bx.optDouble(0) + rnd.nextFloat() * (bx.optDouble(2) - bx.optDouble(0))));
                pa.put((int) Math.round(bx.optDouble(1) + rnd.nextFloat() * (bx.optDouble(3) - bx.optDouble(1))));
            }
        }
        if (pa == null || pa.length() < 2) return null;
        final JSONArray pts = pa;
        final int n = Math.min(400, pts.length() / 2);
        final float[] px = new float[n], py = new float[n], r = new float[n], ph = new float[n], sp = new float[n];
        final int[] col = new int[n];
        final int[] cols = colors(o, 0xFFFFE9A8);
        JSONArray own = o.optJSONArray("cols");
        final float[] size = range(o, "size", 10, 22);
        final String mode = o.optString("mode", "glint");
        final float alpha = (float) o.optDouble("alpha", 0.8), speed = (float) o.optDouble("speed", 1.5);
        for (int i = 0; i < n; i++) {
            px[i] = (float) pts.optDouble(i * 2); py[i] = (float) pts.optDouble(i * 2 + 1);
            r[i] = pick(rnd, size); sp[i] = 0.6f + rnd.nextFloat() * 0.8f;
            col[i] = cols[rnd.nextInt(cols.length)];
            if (own != null && i < own.length()) { try { col[i] = Color.parseColor(own.optString(i)); } catch (Throwable ignored) {} }
            // bulbs of one colour breathe together, the colours out of step
            ph[i] = "breathe".equals(mode) && own != null ? ((col[i] >> 4) & 0xFFF) % 7 * 0.9f : rnd.nextFloat() * 6.28f;
        }
        // "garland": which of the four colours a bulb is (red, amber, green, blue), by its hue
        final int[] grp = new int[n];
        final float[] hsv = new float[3];
        for (int i = 0; i < n; i++) {
            Color.colorToHSV(col[i], hsv);
            grp[i] = hsv[0] < 15 || hsv[0] > 330 ? 0 : hsv[0] < 70 ? 1 : hsv[0] < 180 ? 2 : 3;
        }
        final boolean garland = "garland".equals(mode);
        final float hold = (float) o.optDouble("hold", 22);
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float s = ms();
                if (garland) { // one program after another, the next one fading in over two seconds
                    float pos = t / hold;
                    int prog = (int) pos;
                    float in = Math.min(1f, (pos - prog) * hold / 2f);
                    for (int i = 0; i < n; i++) {
                        float v = lit(prog % 6, i, t) * in + (in < 1f ? lit((prog + 5) % 6, i, t) * (1f - in) : 0);
                        float x = mx(px[i]), y = my(py[i]);
                        if (v > 0.02f) {
                            glow(c, x, y, r[i] * s, col[i], alpha * v);
                            glow(c, x, y, r[i] * s * 0.3f, Skin.mix(col[i], 0xFFFFFFFF, 0.6f), 0.9f * v); // the lit glass
                        }
                    }
                    return;
                }
                for (int i = 0; i < n; i++) {
                    float v;
                    switch (mode) {
                        case "breathe": v = 0.55f + 0.45f * (float) Math.sin(t * speed + ph[i]); break;
                        case "flicker": v = 0.62f + 0.22f * (float) Math.sin(t * speed * 5.3f * sp[i] + ph[i])
                                + 0.16f * (float) Math.sin(t * speed * 13.7f + ph[i] * 3); break;
                        default: { // a glint now and then
                            float q = (float) Math.sin(t * speed * sp[i] + ph[i]);
                            v = q <= 0 ? 0 : q * q * q * q;
                        }
                    }
                    if (v <= 0.01f) continue;
                    glow(c, mx(px[i]), my(py[i]), r[i] * s, col[i], alpha * v);
                }
            }

            /** How bright bulb i is in a garland program, 0…1. All of them are slow: a garland that
             *  flashes tires the eyes («сделай, чтобы было медленнее, она мигала красивее»). */
            float lit(int prog, int i, float t) {
                float sp = speed;
                switch (prog) {
                    case 0: // the colours breathe in turn, softly overlapping
                        return 0.12f + 0.88f * sm(0.5f + 0.5f * (float) Math.sin(t * sp * 0.8f - grp[i] * 1.57f));
                    case 1: // a wave of light runs along the string
                        return 0.10f + 0.90f * sm(0.5f + 0.5f * (float) Math.sin(t * sp * 1.1f - i * 0.45f));
                    case 2: // every other bulb, changing places
                        return 0.08f + 0.92f * sm(0.5f + 0.9f * (float) Math.sin(t * sp * 0.9f + (i & 1) * 3.1416f));
                    case 3: { // one colour at a time
                        float turn = (t * sp * 0.35f) % 4f, d = Math.abs(turn - grp[i]);
                        d = Math.min(d, 4f - d);
                        return 0.06f + 0.94f * sm(1.15f - d);
                    }
                    case 4: // sparkling: every bulb in its own time
                        return 0.15f + 0.85f * sm(0.5f + 0.5f * (float) Math.sin(t * sp * (0.6f + 0.5f * ((i * 37) % 10) / 10f) + i * 2.4f));
                    default: { // the string fills up from one end, glows, and goes out
                        float cyc = (t * sp * 0.16f) % 1f, at = i / (float) Math.max(1, n - 1);
                        float on = sm((cyc * 1.9f - at) * 6f), out = cyc > 0.8f ? 1f - sm((cyc - 0.8f) / 0.18f) : 1f;
                        return 0.06f + 0.94f * on * out;
                    }
                }
            }

            float sm(float x) { x = x < 0 ? 0 : x > 1 ? 1 : x; return x * x * (3f - 2f * x); }
        };
    }

    /** 2.78: a film of a few dozen frames played inside the photo, each frame melting into the next,
     *  so that ten frames a second look smooth. The camera of such a film stood still, and only what
     *  moved was kept from it (flames, the northern lights) — the photo under it stays sharp. */
    private Layer clip(JSONObject o) {
        final int cells = Math.max(1, Math.min(120, o.optInt("cells", 1))), cols = Math.max(1, o.optInt("cols", cells));
        JSONArray at = o.optJSONArray("at");
        if (at == null || at.length() < 4) return null;
        final float ax = (float) at.optDouble(0), ay = (float) at.optDouble(1), aw = (float) at.optDouble(2), ah = (float) at.optDouble(3);
        final Bitmap b = picture(o.optString("file"), Math.round(aw * k) * cols);
        if (b == null) return null;
        final int rows = (cells + cols - 1) / cols, cw = b.getWidth() / cols, ch = b.getHeight() / rows;
        if (cw <= 0 || ch <= 0) return null;
        final float fps = (float) o.optDouble("fps", 10), alpha = (float) o.optDouble("alpha", 1);
        final boolean pingpong = o.optBoolean("pingpong");
        // 2.79: one still frame that grows dim and bright — a neon sign with its light on the wet road
        final float[] pulse = o.has("pulse") ? range(o, "pulse", 0.2f, 1f) : null;
        final float speed = (float) o.optDouble("speed", 0.4), phase = (float) o.optDouble("phase", 0);
        final boolean buzz = o.optBoolean("buzz");
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        final boolean add = o.optBoolean("add");
        if (add) q.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        final Rect src = new Rect();
        final int per = pingpong && cells > 1 ? cells * 2 - 2 : cells;
        return new Layer() {
            int frame(int i) { i = ((i % per) + per) % per; return i < cells ? i : per - i; }
            void one(Canvas c, int f, float a) {
                if (a <= 0.004f) return;
                src.set((f % cols) * cw, (f / cols) * ch, (f % cols) * cw + cw, (f / cols) * ch + ch);
                q.setAlpha(Math.min(255, Math.round(255 * a)));
                c.drawBitmap(b, src, dst, q);
            }
            @Override void draw(Canvas c, float t) {
                dst.set(mx(ax), my(ay), mx(ax + aw), my(ay + ah));
                if (pulse != null) {
                    // two slow waves of different length, so that the sign never repeats its breath exactly
                    float v = 0.5f + 0.32f * (float) Math.sin(t * speed + phase) + 0.18f * (float) Math.sin(t * speed * 0.37f + phase * 2.3f);
                    v = v < 0 ? 0 : v > 1 ? 1 : v;
                    v = v * v * (3f - 2f * v);
                    float a = pulse[0] + (pulse[1] - pulse[0]) * v;
                    // an old tube: now and then it stutters for a moment
                    if (buzz && Math.sin(t * 0.21f + phase * 1.7f) > 0.965 && Math.sin(t * 43f + phase) > 0.2) a *= 0.45f;
                    one(c, 0, alpha * a);
                    return;
                }
                float pos = t * fps;
                int i = (int) pos;
                float f = pos - i;
                if (add) { one(c, frame(i), alpha * (1f - f)); one(c, frame(i + 1), alpha * f); }
                else { one(c, frame(i), alpha); one(c, frame(i + 1), alpha * f); }
            }
        };
    }

    /** 2.87: a little story that goes round («Диканька», Andrey's idea: «ведьма звёзды собирала, а чёрт в конце
     *  прилетал, крал месяц, и становилось темно, только свет из избы»). The witch flies across the sky and the
     *  stars on her way go out one by one; the imp comes for the moon, takes it and flies off with it; the night
     *  goes dark but for the windows; then the moon and the stars come back. Without animation — the quiet
     *  night at its start. Places are in the 1920×1080 picture. */
    private Layer tale(JSONObject o, Random rnd) {
        final Bitmap witch = picture(o.optString("witch"), Math.round(o.optInt("witchW", 260) * k));
        final Bitmap imp = picture(o.optString("imp"), Math.round(o.optInt("impW", 480) * k));
        final Bitmap impEmpty = picture(o.optString("impEmpty"), Math.round(o.optInt("impW", 480) * k));
        final Bitmap sky = picture(o.optString("sky"), Math.round(600 * k));
        JSONArray mo = o.optJSONArray("moon"), sa = o.optJSONArray("skyAt"), im = o.optJSONArray("impMoon"), wa = o.optJSONArray("windows");
        if (witch == null || imp == null || impEmpty == null || sky == null || mo == null || sa == null || im == null) return null;
        final float P = (float) o.optDouble("period", 80), dark = (float) o.optDouble("dark", 0.72);
        final float moonX = (float) mo.optDouble(0), moonY = (float) mo.optDouble(1);
        final float sx = (float) sa.optDouble(0), sy = (float) sa.optDouble(1), sw = (float) sa.optDouble(2), sh = (float) sa.optDouble(3);
        final float imfx = (float) im.optDouble(0), imfy = (float) im.optDouble(1);
        final float ww = o.optInt("witchW", 260), wh = ww * witch.getHeight() / witch.getWidth();
        final float iw = o.optInt("impW", 480), ih = iw * imp.getHeight() / imp.getWidth();
        final int nw = wa == null ? 0 : Math.min(40, wa.length() / 2);
        final float[] wx = new float[nw], wy = new float[nw];
        for (int i = 0; i < nw; i++) { wx[i] = (float) wa.optDouble(i * 2); wy[i] = (float) wa.optDouble(i * 2 + 1); }
        // the witch's way: from the right edge to the left one, a low arc over the village
        final float W0 = 12f, WD = 16f;
        final int ns = Math.min(60, o.optInt("stars", 26));
        final float[] su = new float[ns], stx = new float[ns], sty = new float[ns], sph = new float[ns], ssz = new float[ns];
        for (int i = 0; i < ns; i++) {
            su[i] = 0.06f + 0.88f * i / Math.max(1, ns - 1);
            stx[i] = wayX(su[i]); sty[i] = wayY(su[i]) - 40f + (rnd.nextFloat() - 0.6f) * 150f;
            sph[i] = rnd.nextFloat() * 6.28f; ssz[i] = 10f + rnd.nextFloat() * 12f;
        }
        final int starCol = 0xFFFFF4D8, winCol = 0xFFFFB45A;
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG), veil = new Paint();
        return new Layer() {
            @Override void draw(Canvas c, float tt) {
                float t = animate ? tt % P : 3f, s = ms();
                // the moon is gone from 41 to 70 s, the stars come back with it
                float back = clamp01((t - 66f) / 5f);
                float gone = t < 41f ? 0f : t < 42.2f ? (t - 41f) / 1.2f : 1f - back;
                // the stars the witch will take
                for (int i = 0; i < ns; i++) {
                    float tk = W0 + WD * su[i];
                    float a;
                    if (t < tk) a = 1f;
                    else if (t < tk + 0.6f) a = 1f - (t - tk) / 0.6f;
                    else a = back;
                    if (a <= 0.01f) continue;
                    float tw = 0.65f + 0.35f * (float) Math.sin(tt * 2.1f + sph[i]);
                    float burst = t >= tk && t < tk + 0.6f ? 1f + 2.2f * (t - tk) / 0.6f : 1f;
                    glow(c, mx(stx[i]), my(sty[i]), ssz[i] * s * burst, starCol, 0.55f * a * tw);
                    glow(c, mx(stx[i]), my(sty[i]), ssz[i] * s * 0.32f, 0xFFFFFFFF, 0.95f * a * tw);
                }
                // the sky without the moon over the painted moon
                if (gone > 0.01f) {
                    q.setAlpha(Math.round(255 * clamp01(gone)));
                    dst.set(mx(sx), my(sy), mx(sx + sw), my(sy + sh));
                    c.drawBitmap(sky, null, dst, q);
                }
                // the witch
                if (t >= W0 && t < W0 + WD) {
                    float u = (t - W0) / WD, x = wayX(u), y = wayY(u) + 12f * (float) Math.sin(tt * 2.2f);
                    q.setAlpha(255);
                    dst.set(mx(x - ww / 2f), my(y - wh / 2f), mx(x + ww / 2f), my(y + wh / 2f));
                    c.drawBitmap(witch, null, dst, q);
                }
                // the night goes dark but for the windows
                float d = t < 42.5f ? 0f : t < 46f ? (t - 42.5f) / 3.5f : 1f - back;
                if (d > 0.01f) {
                    veil.setColor(Color.argb(Math.round(255 * dark * d), 2, 4, 12));
                    c.drawRect(0, 0, getWidth(), getHeight(), veil);
                    for (int i = 0; i < nw; i++) {
                        float f = 0.8f + 0.2f * (float) Math.sin(tt * 3.3f + i * 1.7f);
                        glow(c, mx(wx[i]), my(wy[i]), 46f * s, winCol, 0.5f * d * f);
                        glow(c, mx(wx[i]), my(wy[i]), 150f * s, winCol, 0.12f * d * f);
                    }
                }
                // the imp: in from the right, the moon in his hands, off to the left — low enough to be seen under the
                // clock and over the dark (the owner: «черта не будет видно, нужно чуть ниже»)
                if (t >= 34f && t < 55f) {
                    float mxp, myp; // where the moon in his hands is
                    if (t < 41f) {
                        float u = ease((t - 34f) / 7f);
                        mxp = 2250f + (moonX - 2250f) * u; myp = 430f + (moonY - 430f) * u - 60f * (float) Math.sin(u * Math.PI);
                    } else if (t < 42.2f) { mxp = moonX; myp = moonY + 4f * (float) Math.sin(tt * 3f); }
                    else {
                        float u = (t - 42.2f) / 12.8f; u = u * (0.4f + 0.6f * u);
                        mxp = moonX + (-650f - moonX) * u; myp = moonY + (500f - moonY) * u + 70f * (float) Math.sin(u * Math.PI);
                    }
                    myp += 9f * (float) Math.sin(tt * 2.6f);
                    float full = t < 41f ? 0f : t < 42.2f ? (t - 41f) / 1.2f : 1f;
                    if (full > 0f) glow(c, mx(mxp), my(myp), 150f * s, 0xFFFFF1C8, 0.30f * full); // the stolen moon still shines
                    float l = mxp - imfx * iw, tp = myp - imfy * ih;
                    dst.set(mx(l), my(tp), mx(l + iw), my(tp + ih));
                    if (full < 1f) { q.setAlpha(Math.round(255 * (1f - full))); c.drawBitmap(impEmpty, null, dst, q); }
                    if (full > 0f) { q.setAlpha(Math.round(255 * full)); c.drawBitmap(imp, null, dst, q); }
                }
            }
        };
    }

    private static float wayX(float u) { return 2150f - 2450f * u; }
    private static float wayY(float u) { return 360f - 190f * (float) Math.sin(u * Math.PI); }
    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float ease(float u) { u = clamp01(u); return u * u * (3f - 2f * u); }

    /** 2.87: mist that drifts across a part of the picture — wide soft clouds, each at its own pace, coming
     *  back from the other side («мне не хватает анимации фона», the owner about «Воин»). "area" is
     *  x0, y0, x1, y1 in the 1920×1080 picture, "size" a cloud's height, "speed" px a second (− leftwards). */
    private Layer mist(JSONObject o, Random rnd) {
        JSONArray ar = o.optJSONArray("area");
        if (ar == null || ar.length() < 4) return null;
        final float x0 = (float) ar.optDouble(0), y0 = (float) ar.optDouble(1), x1 = (float) ar.optDouble(2), y1 = (float) ar.optDouble(3);
        final int n = Math.min(30, o.optInt("count", 8));
        final int[] cols = colors(o, 0xFF9AA0A8);
        final float alpha = (float) o.optDouble("alpha", 0.06), stretch = (float) o.optDouble("stretch", 2.6f);
        final float[] size = range(o, "size", 300, 700), speed = range(o, "speed", 8, 22);
        final float[] x = new float[n], y = new float[n], r = new float[n], v = new float[n], ph = new float[n];
        final int[] col = new int[n];
        final float span = x1 - x0;
        for (int i = 0; i < n; i++) {
            r[i] = pick(rnd, size) / 2f; x[i] = x0 + rnd.nextFloat() * span; y[i] = y0 + rnd.nextFloat() * (y1 - y0);
            v[i] = pick(rnd, speed) * (rnd.nextBoolean() ? 1 : -1); ph[i] = rnd.nextFloat() * 6.28f; col[i] = cols[rnd.nextInt(cols.length)];
        }
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float s = ms();
                for (int i = 0; i < n; i++) {
                    float w2 = r[i] * stretch, room = span + 2 * w2;
                    float px = x0 - w2 + (((x[i] - x0 + w2 + v[i] * t) % room) + room) % room;
                    float py = y[i] + 14f * (float) Math.sin(t * 0.07f + ph[i]);
                    // thicker in the middle of its way, thin at the edges of the area
                    float edge = Math.min(1f, Math.min(px - (x0 - w2), x1 + w2 - px) / w2);
                    float a = alpha * edge * (0.75f + 0.25f * (float) Math.sin(t * 0.13f + ph[i]));
                    c.save();
                    c.scale(stretch, 1f, mx(px), my(py));
                    glow(c, mx(px), my(py), r[i] * s, col[i], a);
                    c.restore();
                }
            }
        };
    }

    /** 2.85: the eyes of the one in the photo follow the tile in focus. The photo has the whites of the
     *  eyes without irises; "iris" is drawn on them and "lids" — the same photo around the eyes with holes
     *  where they are open — over it, so lashes and hair stay in front. "eyes": for each one the place of
     *  its iris looking straight (x, y in the 1920×1080 picture), the iris' width and how far it may go
     *  sideways, up and down. Without animation the eyes still turn, at once. */
    private Layer eyes(JSONObject o) {
        JSONArray at = o.optJSONArray("at"), ea = o.optJSONArray("eyes");
        if (at == null || at.length() < 4 || ea == null || ea.length() == 0) return null;
        final float ax = (float) at.optDouble(0), ay = (float) at.optDouble(1), aw = (float) at.optDouble(2), ah = (float) at.optDouble(3);
        final Bitmap lids = picture(o.optString("lids"), Math.round(aw * k)), iris = picture(o.optString("iris"), 256);
        if (lids == null || iris == null) return null;
        final int n = Math.min(4, ea.length());
        final float[] ex = new float[n], ey = new float[n], ed = new float[n], rx = new float[n], up = new float[n], down = new float[n];
        final float[] cx = new float[n], cy = new float[n];
        for (int i = 0; i < n; i++) {
            JSONArray e = ea.optJSONArray(i);
            if (e == null || e.length() < 6) return null;
            ex[i] = (float) e.optDouble(0); ey[i] = (float) e.optDouble(1); ed[i] = (float) e.optDouble(2);
            rx[i] = (float) e.optDouble(3); up[i] = (float) e.optDouble(4); down[i] = (float) e.optDouble(5);
        }
        final float farX = (float) o.optDouble("farX", 1300), farY = (float) o.optDouble("farY", 520), glow = (float) o.optDouble("glow", 0.5);
        int gc = 0xFFFF2A2A;
        try { gc = Color.parseColor(o.optString("color", "#FF2A2A")); } catch (Throwable ignored) {}
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG), g = new Paint(Paint.FILTER_BITMAP_FLAG);
        g.setColorFilter(new PorterDuffColorFilter(gc, PorterDuff.Mode.SRC_IN));
        g.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        watches = true;
        return new Layer() {
            float last = -1f;
            @Override void draw(Canvas c, float t) {
                float dt = last < 0 || !animate ? 1f : Math.max(0f, Math.min(0.1f, t - last));
                last = t;
                float s = ms();
                for (int i = 0; i < n; i++) {
                    float tx = 0, ty = 0;
                    if (gazeX >= 0) {
                        // 2.87: by where the tile is, sideways and up-down apart. By the direction alone every
                        // favourite lay «to the left» of the eyes and they stood still along the row (the owner:
                        // «у анимэ не работают глаза на избранном»)
                        float vx = (gazeX - mx(ex[i])) / (farX * s), vy = (gazeY - my(ey[i])) / (farY * s);
                        vx = Math.max(-1f, Math.min(1f, vx)); vy = Math.max(-1f, Math.min(1f, vy));
                        tx = vx * rx[i];
                        ty = vy * (vy < 0 ? up[i] : down[i]);
                    }
                    // the eye goes there fast and settles softly; a living eye is never quite still
                    float kf = animate ? Math.min(1f, dt * 9f) : 1f;
                    cx[i] += (tx - cx[i]) * kf; cy[i] += (ty - cy[i]) * kf;
                    float jx = animate ? 0.35f * (float) Math.sin(t * 1.7f + i) : 0f, jy = animate ? 0.25f * (float) Math.sin(t * 2.3f + 1.3f) : 0f;
                    float px = mx(ex[i] + cx[i] + jx), py = my(ey[i] + cy[i] + jy), r = ed[i] * s / 2f;
                    dst.set(px - r, py - r, px + r, py + r);
                    c.drawBitmap(iris, null, dst, q);
                }
                dst.set(mx(ax), my(ay), mx(ax + aw), my(ay + ah));
                c.drawBitmap(lids, null, dst, q);
                if (glow > 0 && blob != null) { // the eyes burn: a wide soft light, a bright core, now and then a flare
                    // 2.87: stronger, the owner: «нужно чтобы у глаз было свечение»
                    float flare = animate ? Math.max(0f, (float) Math.sin(t * 0.37f)) : 0f;
                    flare = flare * flare * flare * flare;
                    float a = glow * (animate ? 0.75f + 0.25f * (float) Math.sin(t * 1.1f) : 0.9f) * (1f + 0.6f * flare);
                    for (int i = 0; i < n; i++) {
                        float px = mx(ex[i] + cx[i]), py = my(ey[i] + cy[i]);
                        float r = ed[i] * s * (2.6f + 1.4f * flare);
                        g.setAlpha(Math.max(0, Math.min(255, Math.round(255 * a * 0.7f))));
                        dst.set(px - r * 1.35f, py - r * 0.75f, px + r * 1.35f, py + r * 0.75f);
                        c.drawBitmap(blob, null, dst, g);
                        r = ed[i] * s * 0.95f;
                        g.setAlpha(Math.max(0, Math.min(255, Math.round(255 * a))));
                        dst.set(px - r, py - r * 0.8f, px + r, py + r * 0.8f);
                        c.drawBitmap(blob, null, dst, g);
                    }
                }
            }
        };
    }

    // ── 2.81: things that come and go ──────────────────────────────────────────────────────────
    /** Now and then something flies across the screen: a witch, a sleigh, a shoal of fish. */
    private Layer flyby(JSONObject o, final Random rnd, final int w, final int h) {
        final float pw = (float) o.optDouble("width", 300) * k;
        final Bitmap b = picture(o.optString("file"), Math.round(pw));
        if (b == null || !animate) return null;
        final float ph = pw * b.getHeight() / b.getWidth();
        final float every = (float) o.optDouble("every", 45), speed = (float) o.optDouble("speed", 140) * k, bob = (float) o.optDouble("bob", 14) * k;
        final float[] yr = range(o, "y", 0.12f, 0.35f);
        final boolean both = o.optBoolean("both");
        final float first = (float) o.optDouble("first", every * 0.3);
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        q.setAlpha(Math.max(0, Math.min(255, (int) Math.round(o.optDouble("alpha", 1) * 255))));
        return new Layer() {
            float from = first, y = h * pick(rnd, yr);
            boolean right;
            @Override void draw(Canvas c, float t) {
                if (t < from) return;
                float p = (t - from) * speed;
                if (p > w + pw * 2) { // gone: the next one in its own time, at its own height
                    from = t + every * (0.6f + rnd.nextFloat() * 0.8f);
                    y = h * pick(rnd, yr);
                    right = both && rnd.nextBoolean();
                    return;
                }
                float x = right ? p - pw : w + pw - p, yy = y + (float) Math.sin(t * 1.3f) * bob;
                c.save();
                if (right) c.scale(-1f, 1f, x, yy);
                dst.set(x - pw / 2f, yy - ph / 2f, x + pw / 2f, yy + ph / 2f);
                c.drawBitmap(b, null, dst, q);
                c.restore();
            }
        };
    }

    /** 2.85: an aquarium. Every kind of fish is a strip of frames of it swimming in place (head to
     *  the left; mesh-bent stills looked dead — «рыбы имеют не натуральную анимацию», the owner). The
     *  frames are a loop, two neighbours blended, faster when the fish hurries. Fish keep their
     *  depth (far ones are smaller and take the colour of the water), stop, dart, turn round and go
     *  about in loose shoals. "kinds": [file, how many, width, speed, shoal 0/1]. */
    private Layer fish(JSONObject o, final Random rnd, final int w, final int h) {
        final JSONArray kinds = o.optJSONArray("kinds");
        if (kinds == null) return null;
        final int F = Math.max(1, Math.min(40, o.optInt("frames", 12)));
        final Bitmap[] pic = new Bitmap[kinds.length()];
        // 2.85: the turn itself, filmed — side, three quarters, head-on, the other side («они плоские в
        // момент разворота», the owner). The sixth word of a kind is that strip, "tframes" its length
        final Bitmap[] turn = new Bitmap[kinds.length()];
        final int TF = Math.max(2, Math.min(40, o.optInt("tframes", 9)));
        final float tscale = (float) Math.max(0.2, o.optDouble("tscale", 1)); // the strip is kept smaller than the swimming one
        int total = 0, groups = 0;
        for (int i = 0; i < pic.length; i++) {
            JSONArray kd = kinds.optJSONArray(i);
            if (kd == null || kd.length() < 4) continue;
            pic[i] = picture(kd.optString(0), 16384);
            if (pic[i] == null) continue;
            if (kd.length() > 5) turn[i] = picture(kd.optString(5), 16384);
            int cnt = Math.max(1, Math.min(20, kd.optInt(1)));
            total += cnt; groups += kd.optInt(4) == 1 ? 1 : cnt;
        }
        if (total == 0) return null;
        JSONArray ar = o.optJSONArray("area");
        final boolean hasAr = ar != null && ar.length() >= 4;
        final float ax0 = hasAr ? (float) ar.optDouble(0) : 80, ay0 = hasAr ? (float) ar.optDouble(1) : 180;
        final float ax1 = hasAr ? (float) ar.optDouble(2) : 1840, ay1 = hasAr ? (float) ar.optDouble(3) : 860;
        int wc = 0xFF1E5566;
        try { if (o.has("water")) wc = Color.parseColor(o.optString("water")); } catch (Throwable ignored) {}
        final int water = wc;
        final int n = Math.min(60, total), g = groups;
        // a leader is a point that wanders; every fish follows its own leader, a shoal shares one
        final float[] gx = new float[g], gy = new float[g], gty = new float[g], gv = new float[g], gvt = new float[g], gbase = new float[g], gnext = new float[g], gturn = new float[g];
        final int[] gdir = new int[g];
        final int[] lead = new int[n], kind = new int[n];
        final float[] fx = new float[n], fy = new float[n], ox = new float[n], oy = new float[n], tox = new float[n], toy = new float[n], spread = new float[n], onext = new float[n];
        final float[] face = new float[n], wd = new float[n], z = new float[n], al = new float[n];
        final float[] ph = new float[n], fp = new float[n], late = new float[n], sp = new float[n], tilt = new float[n];
        // 2.85: a turn is a turn in depth with a beginning and an end, not a flip («резко поворачиваются»)
        final float[] prog = new float[n], dur = new float[n];
        final int[] tgt = new int[n];
        final Paint[] paint = new Paint[n];
        int fi = 0, gi = -1;
        for (int i = 0; i < kinds.length() && fi < n; i++) {
            JSONArray kd = kinds.optJSONArray(i);
            if (kd == null || pic[i] == null) continue;
            int cnt = Math.max(1, Math.min(20, kd.optInt(1)));
            boolean shoal = kd.optInt(4) == 1;
            float zs = 0.25f + rnd.nextFloat() * 0.6f;
            for (int j = 0; j < cnt && fi < n; j++, fi++) {
                if (!shoal || j == 0) {
                    gi++;
                    gx[gi] = ax0 + rnd.nextFloat() * (ax1 - ax0); gy[gi] = ay0 + rnd.nextFloat() * (ay1 - ay0); gty[gi] = gy[gi];
                    gbase[gi] = (float) kd.optDouble(3, 30) * (0.85f + rnd.nextFloat() * 0.3f);
                    gv[gi] = gvt[gi] = gbase[gi]; gdir[gi] = rnd.nextBoolean() ? 1 : -1; gnext[gi] = 2 + rnd.nextFloat() * 6; gturn[gi] = -10;
                }
                lead[fi] = gi; kind[fi] = i;
                z[fi] = shoal ? Math.max(0f, Math.min(1f, zs + (rnd.nextFloat() - 0.5f) * 0.2f)) : rnd.nextFloat();
                wd[fi] = (float) kd.optDouble(2, 120) * (0.9f + rnd.nextFloat() * 0.2f) * (0.6f + 0.4f * z[fi]);
                spread[fi] = shoal ? (float) kd.optDouble(2, 80) * (0.8f + 0.28f * cnt) : 0;
                ox[fi] = tox[fi] = (rnd.nextFloat() - 0.5f) * 2f * spread[fi]; oy[fi] = toy[fi] = (rnd.nextFloat() - 0.5f) * 1.1f * spread[fi];
                onext[fi] = 2 + rnd.nextFloat() * 6;
                fx[fi] = gx[gi] + ox[fi]; fy[fi] = gy[gi] + oy[fi]; face[fi] = gdir[gi];
                tgt[fi] = gdir[gi]; prog[fi] = 1f; dur[fi] = (turn[i] != null ? 1.5f : 0.9f) + wd[fi] / 230f;
                ph[fi] = rnd.nextFloat() * 6.28f; fp[fi] = rnd.nextFloat() * F; late[fi] = shoal ? rnd.nextFloat() * 0.7f : 0;
                Paint q = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                float far = (1f - z[fi]) * 0.42f; // how much of the water's colour a far fish takes
                int mul = Math.round(255 * (1f - far));
                q.setColorFilter(new android.graphics.LightingColorFilter(Color.rgb(mul, mul, mul),
                        Color.rgb(Math.round(Color.red(water) * far), Math.round(Color.green(water) * far), Math.round(Color.blue(water) * far))));
                al[fi] = 0.78f + 0.22f * z[fi];
                paint[fi] = q;
            }
        }
        final int cnt = fi;
        // far ones first
        final Integer[] ord = new Integer[cnt];
        for (int i = 0; i < cnt; i++) ord[i] = i;
        java.util.Arrays.sort(ord, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) { return Float.compare(z[a], z[b]); }
        });
        final Rect src = new Rect();
        return new Layer() {
            float last = -1;
            @Override void draw(Canvas c, float t) {
                float dt = last < 0 || !animate ? 0f : Math.max(0f, Math.min(0.1f, t - last));
                last = t;
                for (int i = 0; i < g && dt > 0; i++) {
                    if (t > gnext[i]) { // a new thought: another height, another pace, sometimes back
                        gnext[i] = t + 3.5f + rnd.nextFloat() * 7f;
                        gty[i] = ay0 + rnd.nextFloat() * (ay1 - ay0);
                        float r = rnd.nextFloat();
                        gvt[i] = r < 0.22f ? gbase[i] * 0.1f : r > 0.86f ? gbase[i] * 2.2f : gbase[i] * (0.7f + rnd.nextFloat() * 0.6f);
                        if (rnd.nextFloat() < 0.24f) { gdir[i] = -gdir[i]; gturn[i] = t; gv[i] *= 0.08f; }
                    }
                    if (gx[i] < ax0 && gdir[i] < 0) { gdir[i] = 1; gturn[i] = t; gv[i] *= 0.08f; }
                    if (gx[i] > ax1 && gdir[i] > 0) { gdir[i] = -1; gturn[i] = t; gv[i] *= 0.08f; }
                    gv[i] += (gvt[i] - gv[i]) * Math.min(1f, dt * 0.9f);
                    gx[i] += gdir[i] * gv[i] * dt;
                    gy[i] += (gty[i] - gy[i]) * Math.min(1f, dt * 0.22f);
                }
                for (int oi = 0; oi < cnt; oi++) {
                    int i = ord[oi], l = lead[i];
                    Bitmap b = pic[kind[i]];
                    int cw = b.getWidth() / F, bh = b.getHeight();
                    if (dt > 0) {
                        if (spread[i] > 0 && t > onext[i]) { // its place in the shoal is not for ever
                            onext[i] = t + 3 + rnd.nextFloat() * 6;
                            tox[i] = (rnd.nextFloat() - 0.5f) * 2f * spread[i]; toy[i] = (rnd.nextFloat() - 0.5f) * 1.1f * spread[i];
                        }
                        ox[i] += (tox[i] - ox[i]) * Math.min(1f, dt * 0.35f); oy[i] += (toy[i] - oy[i]) * Math.min(1f, dt * 0.35f);
                        float tx = gx[l] + ox[i], ty = gy[l] + oy[i] + (float) Math.sin(t * 0.4f + ph[i]) * wd[i] * 0.06f;
                        float nx = fx[i] + (tx - fx[i]) * Math.min(1f, dt * 1.1f), ny = fy[i] + (ty - fy[i]) * Math.min(1f, dt * 0.9f);
                        float vx = (nx - fx[i]) / dt, vy = (ny - fy[i]) / dt;
                        fx[i] = nx; fy[i] = ny;
                        int want = t - gturn[l] < late[i] ? (face[i] >= 0 ? 1 : -1) : gdir[l];
                        if (Math.abs(vx) > wd[i] * 0.35f) want = vx > 0 ? 1 : -1; // it is carried the other way: turn after all
                        if (want != tgt[i]) { tgt[i] = want; prog[i] = 1f - Math.min(1f, prog[i]); }
                        if (prog[i] < 1f) prog[i] = Math.min(1f, prog[i] + dt / dur[i]);
                        float e = prog[i] * prog[i] * (3f - 2f * prog[i]);
                        face[i] = -tgt[i] * (float) Math.cos(e * Math.PI);
                        float v = (float) Math.sqrt(vx * vx + vy * vy);
                        sp[i] += (Math.min(1.6f, v / Math.max(8f, wd[i] * 0.45f)) - sp[i]) * Math.min(1f, dt * 2.5f);
                        fp[i] += dt * (2.6f + 3.2f * sp[i]);
                        float want2 = (float) Math.toDegrees(Math.atan2(vy, Math.max(Math.abs(vx), wd[i] * 0.3f))) * 0.7f;
                        tilt[i] += (Math.max(-16f, Math.min(16f, want2)) - tilt[i]) * Math.min(1f, dt * 2f);
                    }
                    // the strip is a loop — its last frame leads into the first («когда ролик заканчивается,
                    // жестко видно как он загружается сначала», the owner: there-and-back showed where it turned)
                    float pp = F > 1 ? fp[i] % F : 0f;
                    int i0 = Math.max(0, Math.min(F - 1, (int) pp)), i1 = (i0 + 1) % F;
                    float mix = pp - i0;
                    float dw = wd[i] * ms(), dh = dw * bh / cw;
                    Paint q = paint[i];
                    int full = Math.round(255 * al[i]);
                    Bitmap tb = turn[kind[i]];
                    c.save();
                    c.translate(mx(fx[i]), my(fy[i]));
                    if (tb != null && prog[i] < 1f) {
                        // the film goes from the side to head-on; the second half of a turn is the same
                        // frames back, mirrored — so it ends in the very fish that swims on («видно небольшой скачок»)
                        float pr = prog[i], in = Math.min(1f, pr / 0.07f), out = Math.min(1f, (1f - pr) / 0.07f);
                        int to = tgt[i];
                        c.rotate(tilt[i] * to);
                        if (in < 1f || out < 1f) { // the swimming fish under the first and the last frames
                            c.save();
                            c.scale(in < 1f ? to : -to, 1f);
                            dst.set(-dw / 2f, -dh / 2f, dw / 2f, dh / 2f);
                            src.set(i0 * cw, 0, i0 * cw + cw, bh);
                            q.setAlpha(full);
                            c.drawBitmap(b, src, dst, q);
                            c.restore();
                        }
                        int tw = tb.getWidth() / TF, th = tb.getHeight();
                        float sc2 = dw / cw / tscale, hw = tw * sc2 / 2f, hh = th * sc2 / 2f, edge = Math.min(in, out);
                        float cross = Math.max(0f, Math.min(1f, (pr - 0.46f) / 0.08f)); // head-on: one side gives way to the other
                        for (int half = 0; half < 2; half++) {
                            float a2 = half == 0 ? (cross < 1f ? 1f : 0f) : cross;
                            if (a2 <= 0.02f) continue;
                            float tp = Math.min(1f, (half == 0 ? pr : 1f - pr) * 2f) * (TF - 1);
                            int t0 = Math.max(0, Math.min(TF - 1, (int) tp)), t1 = Math.min(TF - 1, t0 + 1);
                            float tm = tp - t0;
                            c.save();
                            c.scale(half == 0 ? to : -to, 1f);
                            dst.set(-hw, -hh, hw, hh);
                            q.setAlpha(Math.round(full * edge * a2));
                            src.set(t0 * tw, 0, t0 * tw + tw, th);
                            c.drawBitmap(tb, src, dst, q);
                            if (t1 != t0 && tm > 0.03f) {
                                q.setAlpha(Math.round(full * edge * a2 * tm));
                                src.set(t1 * tw, 0, t1 * tw + tw, th);
                                c.drawBitmap(tb, src, dst, q);
                            }
                            c.restore();
                        }
                        c.restore();
                        continue;
                    }
                    // no filmed turn: halfway through the fish is seen head-on, narrow, never flat
                    float f = face[i], thick = 0.17f * (float) Math.sqrt(Math.max(0f, 1f - f * f));
                    f = (f < 0 ? -1f : 1f) * (float) Math.sqrt(f * f + thick * thick);
                    c.rotate(tilt[i] * (f >= 0 ? 1 : -1));
                    c.scale(-f, 1f);
                    dst.set(-dw / 2f, -dh / 2f, dw / 2f, dh / 2f);
                    q.setAlpha(full);
                    src.set(i0 * cw, 0, i0 * cw + cw, bh);
                    c.drawBitmap(b, src, dst, q);
                    if (i1 != i0 && mix > 0.03f) {
                        q.setAlpha(Math.round(full * mix));
                        src.set(i1 * cw, 0, i1 * cw + cw, bh);
                        c.drawBitmap(b, src, dst, q);
                    }
                    c.restore();
                }
            }
        };
    }

    /** A fish comes up from below, looks straight at you, blinks and goes («чтобы иногда прямо на
     *  тебя с экрана смотрела и моргала»). The file holds it twice: eyes open, eyes shut. */
    private Layer peek(JSONObject o, final Random rnd, final int w, final int h) {
        final float pw = (float) o.optDouble("width", 320) * k;
        final Bitmap b = picture(o.optString("file"), Math.round(pw) * 2);
        if (b == null || !animate) return null;
        final int cw = b.getWidth() / 2;
        final float ph = pw * b.getHeight() / cw, every = (float) o.optDouble("every", 40);
        final Paint q = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect src = new Rect();
        return new Layer() {
            float from = every * 0.35f, x = w * 0.5f;
            @Override void draw(Canvas c, float t) {
                float el = t - from;
                if (el < 0) return;
                final float up = 1.4f, stay = 5.0f, down = 1.1f;
                if (el > up + stay + down) {
                    from = t + every * (0.7f + rnd.nextFloat() * 0.7f);
                    x = w * (0.22f + rnd.nextFloat() * 0.56f);
                    return;
                }
                float f = el < up ? el / up : el < up + stay ? 1f : 1f - (el - up - stay) / down;
                f = f * f * (3f - 2f * f);
                float e2 = el - up;
                boolean shut = (e2 > 1.3f && e2 < 1.46f) || (e2 > 3.2f && e2 < 3.36f) || (e2 > 3.6f && e2 < 3.74f);
                src.set(shut ? cw : 0, 0, shut ? cw * 2 : cw, b.getHeight());
                float top = h - ph * 0.86f * f + (float) Math.sin(t * 1.7f) * 6 * k;
                float xx = x + (float) Math.sin(t * 0.9f) * 10 * k;
                dst.set(xx - pw / 2f, top, xx + pw / 2f, top + ph);
                c.drawBitmap(b, src, dst, q);
            }
        };
    }

    /** Glints running round a tilted ellipse in the photo: a planet's ring seems to turn
     *  («кольца пусть крутятся» — the photographed ring itself cannot). */
    private Layer orbit(JSONObject o, Random rnd) {
        JSONArray at = o.optJSONArray("at"), rr = o.optJSONArray("radii");
        if (at == null || at.length() < 2 || rr == null || rr.length() < 2) return null;
        final float cx = (float) at.optDouble(0), cy = (float) at.optDouble(1), ra = (float) rr.optDouble(0), rb = (float) rr.optDouble(1);
        final double tilt = Math.toRadians(o.optDouble("tilt", 0));
        final float cs = (float) Math.cos(tilt), sn = (float) Math.sin(tilt);
        final int n = Math.max(1, Math.min(120, o.optInt("count", 30)));
        final float speed = (float) o.optDouble("speed", 0.03), alpha = (float) o.optDouble("alpha", 0.8);
        final float[] size = range(o, "size", 5, 11);
        final int[] cols = colors(o, 0xFFFFFFFF);
        final float[] a0 = new float[n], r = new float[n], lane = new float[n];
        final int[] col = new int[n];
        for (int i = 0; i < n; i++) {
            a0[i] = rnd.nextFloat() * 6.2832f; r[i] = pick(rnd, size); lane[i] = 0.78f + rnd.nextFloat() * 0.24f;
            col[i] = cols[rnd.nextInt(cols.length)];
        }
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                float s = ms();
                for (int i = 0; i < n; i++) {
                    // the inner lanes go round faster, as in a real ring
                    float a = a0[i] + t * speed * 6.2832f / (lane[i] * lane[i]);
                    float ex = (float) Math.cos(a) * ra * lane[i], ey = (float) Math.sin(a) * rb * lane[i];
                    float near = 0.5f + 0.5f * (float) Math.sin(a); // the half of the ring nearer to us is brighter
                    float tw = 0.6f + 0.4f * (float) Math.sin(t * 2.1f + a0[i] * 7);
                    glow(c, mx(cx + ex * cs - ey * sn), my(cy + ex * sn + ey * cs), r[i] * s, col[i], alpha * (0.25f + 0.75f * near) * tw);
                }
            }
        };
    }

    /** 2.78 «Салют»: a display, not bursts in turn. Acts follow one another and never the same way
     *  twice in a row: single shells, a volley of small ones across the sky, a pair with a third
     *  between them, a giant one over the whole screen, and now and then a finale. A shell climbs
     *  with a tail, flashes, opens fast and droops as it fades; the water below shows it back. */
    private Layer show(JSONObject o, final Random rnd, final int w, final int h) {
        JSONArray fa = o.optJSONArray("files"), ca = o.optJSONArray("cells"), la = o.optJSONArray("cols");
        if (fa == null || fa.length() < 3 || ca == null || ca.length() < 3) return null;
        final Bitmap[] pic = new Bitmap[3];
        final int[] cells = new int[3], cols = new int[3], cw = new int[3];
        final float[] want = {110, 260, 520}; // how wide a cell is drawn, to pick the picture's size
        for (int i = 0; i < 3; i++) {
            cells[i] = Math.max(1, ca.optInt(i, 1));
            cols[i] = Math.max(1, la == null ? cells[i] : la.optInt(i, cells[i]));
            pic[i] = picture(fa.optString(i), Math.round(want[i] * k) * cols[i]);
            if (pic[i] == null) return null;
            cw[i] = Math.max(1, pic[i].getWidth() / cols[i]);
        }
        JSONArray ar = o.optJSONArray("area");
        final float ax0 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(0) : 0.14f, ay0 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(1) : 0.10f;
        final float ax1 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(2) : 0.96f, ay1 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(3) : 0.50f;
        final float horizon = (float) o.optDouble("horizon", 0) * h;
        final int slots = 22, queue = 40;
        final float[] sx = new float[slots], sy = new float[slots], sr = new float[slots], st = new float[slots], rot = new float[slots], from = new float[slots];
        final int[] kind = new int[slots], cell = new int[slots];
        final boolean[] banged = new boolean[slots];
        for (int i = 0; i < slots; i++) st[i] = -100;
        final float[] qt = new float[queue], qx = new float[queue], qy = new float[queue];
        final int[] qk = new int[queue];
        final float[] life = {1.7f, 2.7f, 3.8f}, rise = {0.55f, 0.85f, 1.1f};
        final Paint pq = new Paint(Paint.FILTER_BITMAP_FLAG);
        pq.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        final Paint tail = new Paint(Paint.ANTI_ALIAS_FLAG);
        tail.setStrokeCap(Paint.Cap.ROUND);
        final Rect src = new Rect();
        return new Layer() {
            int qn, last = -1, acts;
            float planned = 0.6f; // the time up to which the display is written

            void add(float at, int kd, float x, float y) {
                if (qn >= queue) return;
                qt[qn] = at; qk[qn] = kd; qx[qn] = x; qy[qn] = y; qn++;
            }
            float rx() { return ax0 + rnd.nextFloat() * (ax1 - ax0); }
            float ry() { return ay0 + rnd.nextFloat() * (ay1 - ay0); }

            /** Writes the next act from the time "planned" on. */
            void plan() {
                int act;
                do { act = rnd.nextInt(5); } while (act == last);
                acts++;
                if (acts % 9 == 0) act = 5; // the finale
                last = act;
                float t = planned;
                switch (act) {
                    case 0: { // single shells, unhurried
                        int n = 3 + rnd.nextInt(3);
                        for (int i = 0; i < n; i++) { add(t, 1, rx(), ry()); t += 0.9f + rnd.nextFloat() * 0.9f; }
                        break;
                    }
                    case 1: { // small ones run across the sky
                        int n = 7 + rnd.nextInt(4);
                        boolean ltr = rnd.nextBoolean();
                        for (int i = 0; i < n; i++) {
                            float f = (i + 0.5f) / n;
                            add(t, 0, ax0 + (ltr ? f : 1f - f) * (ax1 - ax0), ay0 + (0.25f + 0.5f * rnd.nextFloat()) * (ay1 - ay0));
                            t += 0.16f + rnd.nextFloat() * 0.14f;
                        }
                        t += 0.8f;
                        break;
                    }
                    case 2: { // a pair, then one between them
                        float mid = (ax0 + ax1) / 2f, off = (ax1 - ax0) * (0.22f + 0.12f * rnd.nextFloat()), y = ry();
                        add(t, 1, mid - off, y); add(t + 0.08f, 1, mid + off, y);
                        add(t + 1.1f, 1, mid, Math.max(ay0, y - 0.08f));
                        add(t + 1.5f, 0, mid - off * 1.3f, y + 0.08f); add(t + 1.6f, 0, mid + off * 1.3f, y + 0.08f);
                        t += 2.8f;
                        break;
                    }
                    case 3: { // a giant one, with crackle around it
                        float x = 0.5f + (rnd.nextFloat() - 0.5f) * 0.24f, y = 0.40f + rnd.nextFloat() * 0.06f;
                        t += 0.6f;
                        add(t, 2, x, y);
                        for (int i = 0; i < 4; i++) add(t + 1.7f + i * 0.22f, 0, x + (rnd.nextFloat() - 0.5f) * 0.6f, y + (rnd.nextFloat() - 0.5f) * 0.4f);
                        t += 3.4f;
                        break;
                    }
                    case 4: { // big and small together, loosely
                        int n = 5 + rnd.nextInt(3);
                        for (int i = 0; i < n; i++) { add(t, rnd.nextInt(3) == 0 ? 1 : 0, rx(), ry()); t += 0.35f + rnd.nextFloat() * 0.5f; }
                        add(t, 1, rx(), ry());
                        t += 1.2f;
                        break;
                    }
                    default: { // the finale: everything at once, and two giants to close
                        for (int i = 0; i < 14; i++) { add(t, i % 3 == 0 ? 0 : 1, rx(), ry()); t += 0.22f + rnd.nextFloat() * 0.12f; }
                        add(t + 0.2f, 2, 0.34f, 0.42f); add(t + 0.7f, 2, 0.68f, 0.40f);
                        for (int i = 0; i < 6; i++) add(t + 1.6f + i * 0.15f, 0, rx(), ry());
                        t += 5.5f; // and the sky rests
                    }
                }
                planned = t + 1.4f + rnd.nextFloat() * 2.0f;
            }

            void launch(float at, int kd, float x, float y) {
                int free = 0;
                float oldest = Float.MAX_VALUE;
                for (int i = 0; i < slots; i++) if (st[i] < oldest) { oldest = st[i]; free = i; }
                kind[free] = kd; st[free] = at; sx[free] = x * w; sy[free] = y * h;
                sr[free] = (kd == 0 ? 46 + rnd.nextFloat() * 44 : kd == 1 ? 150 + rnd.nextFloat() * 110 : 400 + rnd.nextFloat() * 70) * k;
                cell[free] = rnd.nextInt(cells[kd]);
                // the giants hang as they were shot; the others turn any way
                rot[free] = kd == 2 ? (rnd.nextFloat() - 0.5f) * 14f : rnd.nextFloat() * 360f;
                from[free] = sx[free] + (rnd.nextFloat() - 0.5f) * 120 * k;
                banged[free] = !animate;
            }

            @Override void draw(Canvas c, float t) {
                if (!animate) { // a still picture: three shells caught open
                    if (st[0] < -50) {
                        launch(t - 1.9f, 1, 0.42f, 0.30f); launch(t - 2.4f, 2, 0.70f, 0.42f); launch(t - 1.2f, 0, 0.30f, 0.22f);
                    }
                } else {
                    if (qn == 0 && t >= planned - 0.5f) { if (planned < t) planned = t; plan(); }
                    for (int i = 0; i < qn; ) {
                        if (qt[i] <= t) {
                            launch(qt[i], qk[i], qx[i], qy[i]);
                            qn--;
                            qt[i] = qt[qn]; qk[i] = qk[qn]; qx[i] = qx[qn]; qy[i] = qy[qn];
                        } else i++;
                    }
                }
                float ground = horizon > 0 ? horizon : h * 0.86f;
                for (int i = 0; i < slots; i++) {
                    int kd = kind[i];
                    float el = t - st[i];
                    if (el < 0 || el > rise[kd] + life[kd]) continue;
                    if (el < rise[kd]) { // climbing: a spark with a tail, slowing towards the top
                        float f = el / rise[kd], e = 1f - (1f - f) * (1f - f);
                        float x = from[i] + (sx[i] - from[i]) * e, y = ground + (sy[i] - ground) * e;
                        float len = (1f - f) * 90 * k + 8 * k;
                        tail.setStrokeWidth(Math.max(1.5f, 3 * k));
                        tail.setColor(0xFFFFD9A0);
                        tail.setAlpha(Math.round(150 * (1f - f * 0.6f)));
                        c.drawLine(x, y + len, x, y, tail);
                        glow(c, x, y, (10 + 6 * kd) * k, 0xFFFFF1D0, 0.9f);
                        continue;
                    }
                    float age = (el - rise[kd]) / life[kd];
                    if (!banged[i]) { banged[i] = true; FestSound.pop(kd, 1.15f - 0.3f * (sr[i] / (470 * k))); }
                    float open = 1f - (1f - age) * (1f - age) * (1f - age) * (1f - age); // fast, then slowing
                    float fade = age < 0.5f ? 1f : 1f - (age - 0.5f) / 0.5f;
                    fade = fade * fade * (3f - 2f * fade);
                    float rad = sr[i] * (0.10f + 0.90f * open), fall = sr[i] * 0.20f * age * age;
                    if (age < 0.10f) glow(c, sx[i], sy[i], sr[i] * (0.5f + kd * 0.15f), 0xFFFFFFFF, 0.75f * (1f - age / 0.10f)); // the flash
                    int ci = cell[i];
                    int cx = (ci % cols[kd]) * cw[kd], cy = (ci / cols[kd]) * cw[kd];
                    src.set(cx, cy, cx + cw[kd], cy + cw[kd]);
                    pq.setAlpha(Math.round(255 * fade));
                    c.save();
                    c.rotate(rot[i], sx[i], sy[i] + fall);
                    dst.set(sx[i] - rad, sy[i] + fall - rad, sx[i] + rad, sy[i] + fall + rad);
                    c.drawBitmap(pic[kd], src, dst, pq);
                    c.restore();
                    if (horizon > 0) { // the water shows it back, flattened and faint
                        float my = horizon + (horizon - sy[i] - fall) * 0.30f;
                        pq.setAlpha(Math.round(46 * fade));
                        dst.set(sx[i] - rad, my - rad * 0.30f, sx[i] + rad, my + rad * 0.30f);
                        c.drawBitmap(pic[kd], src, dst, pq);
                    }
                }
            }
        };
    }

    // ── 2.76: more shapes and layers ───────────────────────────────────────────────────────────
    /** A shape about one unit in size around (0, 0), scaled to each particle. */
    private static Path unitShape(String shape) {
        Path p = new Path();
        switch (shape) {
            case "heart":
                p.moveTo(0, 0.45f);
                p.cubicTo(-1.1f, -0.3f, -0.45f, -0.95f, 0, -0.35f);
                p.cubicTo(0.45f, -0.95f, 1.1f, -0.3f, 0, 0.45f);
                break;
            case "leaf":
                p.moveTo(0, -1);
                p.cubicTo(0.7f, -0.5f, 0.7f, 0.5f, 0, 1);
                p.cubicTo(-0.7f, 0.5f, -0.7f, -0.5f, 0, -1);
                break;
            case "petal":
                p.moveTo(0, -0.62f);
                p.cubicTo(0.9f, -0.37f, 0.8f, 0.5f, 0, 0.62f);
                p.cubicTo(-0.8f, 0.5f, -0.9f, -0.37f, 0, -0.62f);
                break;
            case "bat":
                p.moveTo(0, 0.1f);
                p.cubicTo(0.3f, -0.3f, 0.7f, -0.3f, 1.2f, -0.05f);
                p.cubicTo(0.95f, 0f, 0.9f, 0.15f, 0.85f, 0.3f);
                p.cubicTo(0.7f, 0.1f, 0.55f, 0.1f, 0.45f, 0.3f);
                p.cubicTo(0.35f, 0.15f, 0.2f, 0.2f, 0, 0.4f);
                p.cubicTo(-0.2f, 0.2f, -0.35f, 0.15f, -0.45f, 0.3f);
                p.cubicTo(-0.55f, 0.1f, -0.7f, 0.1f, -0.85f, 0.3f);
                p.cubicTo(-0.9f, 0.15f, -0.95f, 0f, -1.2f, -0.05f);
                p.cubicTo(-0.7f, -0.3f, -0.3f, -0.3f, 0, 0.1f);
                break;
            default:
        }
        p.close();
        return p;
    }

    private static int color(JSONObject o, String key, int def) {
        try { return o.has(key) ? Color.parseColor(o.getString(key)) : def; } catch (Throwable t) { return def; }
    }

    private Layer stars(JSONObject o, Random rnd, int w, int h) {
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        int n = Math.min(800, o.optInt("count", 320));
        final int[] cols = colors(o, 0xFFFFFFFF);
        for (int i = 0; i < n; i++) {
            q.setColor(cols[rnd.nextInt(cols.length)]);
            q.setAlpha(60 + rnd.nextInt(190));
            c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, (0.8f + rnd.nextFloat() * 1.6f) * Math.max(1f, k), q);
        }
        final int m = Math.min(60, o.optInt("bright", 16));
        final float[] x = new float[m], y = new float[m], r = new float[m], ph = new float[m];
        for (int i = 0; i < m; i++) {
            x[i] = rnd.nextFloat() * w; y[i] = rnd.nextFloat() * h * 0.85f; r[i] = (8 + rnd.nextFloat() * 12) * k; ph[i] = rnd.nextFloat() * 6.28f;
        }
        final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);
        cross.setColor(0xFFFFFFFF);
        cross.setStrokeWidth(Math.max(1f, 1.6f * k));
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                cv.drawBitmap(b, 0, 0, null);
                for (int i = 0; i < m; i++) {
                    float lit = 0.35f + 0.65f * (float) Math.abs(Math.sin(t * 0.7f + ph[i]));
                    glow(cv, x[i], y[i], r[i] * 2.2f, 0xFFDDE6FF, 0.5f * lit);
                    cross.setAlpha(Math.round(230 * lit));
                    cv.drawLine(x[i] - r[i] * lit, y[i], x[i] + r[i] * lit, y[i], cross);
                    cv.drawLine(x[i], y[i] - r[i] * lit, x[i], y[i] + r[i] * lit, cross);
                }
            }
        };
    }

    private Layer moon(JSONObject o, int w, int h) {
        final float r = (float) o.optDouble("size", 160) * k / 2f;
        final float[] at = place(o.optString("anchor", "top-right"), r * 2, r * 2, (float) o.optDouble("margin", 110) * k, w, h);
        final float cx = at[0] + r, cy = at[1] + r;
        final int col = color(o, "color", 0xFFF7F3DC);
        final boolean crescent = o.optBoolean("crescent", false);
        final Bitmap b = Bitmap.createBitmap(Math.round(r * 2) + 2, Math.round(r * 2) + 2, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(col);
        c.drawCircle(r + 1, r + 1, r, q);
        if (crescent) {
            q.setXfermode(new android.graphics.PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            c.drawCircle(r + 1 + r * 0.42f, r + 1 - r * 0.22f, r * 0.92f, q);
        } else {
            q.setColor(Skin.mix(col, 0xFF000000, 0.12f));
            c.drawCircle(r * 0.7f, r * 0.75f, r * 0.17f, q);
            c.drawCircle(r * 1.35f, r * 1.3f, r * 0.12f, q);
            c.drawCircle(r * 1.2f, r * 0.6f, r * 0.08f, q);
        }
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                glow(cv, cx, cy, r * 3.2f, col, 0.24f + 0.04f * (float) Math.sin(t * 0.5f));
                cv.drawBitmap(b, cx - r - 1, cy - r - 1, null);
            }
        };
    }

    private Layer rays(JSONObject o, Random rnd, final int w, int h) {
        // painted at a quarter of the size: soft light needs no detail
        final int bw = Math.max(1, w / 4), bh = Math.max(1, h / 4);
        final Bitmap b = Bitmap.createBitmap(bw + bw / 4, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        float alpha = (float) o.optDouble("alpha", 0.16);
        int n = Math.min(12, o.optInt("count", 7));
        Path p = new Path();
        for (int i = 0; i < n; i++) {
            float x = rnd.nextFloat() * b.getWidth(), w1 = (10 + rnd.nextFloat() * 18), w2 = 65 + rnd.nextFloat() * 65;
            q.setShader(new android.graphics.LinearGradient(0, 0, 0, bh, Color.argb(Math.round(255 * alpha), 255, 255, 255), 0x00FFFFFF, Shader.TileMode.CLAMP));
            p.reset();
            p.moveTo(x - w1 / 2, 0); p.lineTo(x + w1 / 2, 0); p.lineTo(x + w2 / 2 + 40, bh); p.lineTo(x - w2 / 2 + 40, bh); p.close();
            c.drawPath(p, q);
        }
        final Paint dp = new Paint(Paint.FILTER_BITMAP_FLAG);
        final int hh = h;
        final float extra = w / 4f;
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                float dx = (float) Math.sin(t * 0.12f) * extra / 2f - extra / 2f;
                dp.setAlpha(Math.round(255 * (0.8f + 0.2f * (float) Math.sin(t * 0.4f))));
                dst.set(dx, 0, dx + w + extra, hh);
                cv.drawBitmap(b, null, dst, dp);
            }
        };
    }

    private Layer fireworks(JSONObject o, final Random rnd, final int w, final int h) {
        final int[] cols = colors(o, 0xFFFFD166);
        final float every = (float) o.optDouble("every", 1.3);
        JSONArray ar = o.optJSONArray("area");
        final float ax0 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(0) : 0.35f, ay0 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(1) : 0.06f;
        final float ax1 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(2) : 0.97f, ay1 = ar != null && ar.length() >= 4 ? (float) ar.optDouble(3) : 0.52f;
        final int slots = 5, rays = 36;
        final float[] bx = new float[slots], by = new float[slots], br = new float[slots], born = new float[slots];
        final int[] bc = new int[slots];
        final float[][] jit = new float[slots][rays];
        for (int i = 0; i < slots; i++) born[i] = -100;
        final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStrokeCap(Paint.Cap.ROUND);
        final float life = 2.4f;
        final int cells = Math.max(1, Math.min(32, o.optInt("cells", 1)));
        final Bitmap pic = o.has("file") ? picture(o.optString("file"), Math.round(340 * k) * cells) : null;
        final int cw = pic == null ? 1 : Math.max(1, pic.getWidth() / cells);
        final Rect src = new Rect();
        final Paint pq = new Paint(Paint.FILTER_BITMAP_FLAG);
        pq.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        final float[] rot = new float[slots];
        return new Layer() {
            float next = 0.3f;
            int slot;
            @Override void draw(Canvas c, float t) {
                if (!animate) { // a still picture: three bursts caught open
                    for (int i = 0; i < 3 && born[i] < -50; i++) spawn(i, t - 0.9f - i * 0.35f);
                } else if (t >= next) {
                    spawn(slot, t);
                    slot = (slot + 1) % slots;
                    next = t + every * (0.6f + rnd.nextFloat() * 0.9f);
                }
                for (int i = 0; i < slots; i++) {
                    float age = (t - born[i]) / life;
                    if (age < 0 || age > 1) continue;
                    float open = 1f - (1f - age) * (1f - age) * (1f - age); // fast, then slowing
                    float fade = age < 0.55f ? 1f : 1f - (age - 0.55f) / 0.45f;
                    float rad = br[i] * open, fall = br[i] * 0.22f * age * age;
                    if (pic != null) {
                        int ci = (bc[i] & 0x7FFFFFFF) % cells;
                        if (age < 0.12f) glow(c, bx[i], by[i], br[i] * 0.5f, 0xFFFFFFFF, 0.8f * (1f - age / 0.12f)); // the flash
                        src.set(ci * cw, 0, ci * cw + cw, pic.getHeight());
                        pq.setAlpha(Math.round(255 * fade));
                        c.save();
                        c.rotate(rot[i], bx[i], by[i] + fall);
                        dst.set(bx[i] - rad, by[i] + fall - rad, bx[i] + rad, by[i] + fall + rad);
                        c.drawBitmap(pic, src, dst, pq);
                        c.restore();
                        continue;
                    }
                    glow(c, bx[i], by[i] + fall, rad * 1.25f, bc[i], 0.20f * fade);
                    q.setColor(bc[i]);
                    q.setStrokeWidth(Math.max(1.5f, 3 * k));
                    for (int j = 0; j < rays; j++) {
                        double a = j * 2 * Math.PI / rays + jit[i][j];
                        float r2 = rad * (0.8f + 0.2f * (float) Math.cos(jit[i][j] * 20)), r1 = r2 * (0.45f + 0.4f * age);
                        float cx = (float) Math.cos(a), sy = (float) Math.sin(a);
                        q.setAlpha(Math.round(200 * fade));
                        c.drawLine(bx[i] + r1 * cx, by[i] + r1 * sy + fall, bx[i] + r2 * cx, by[i] + r2 * sy + fall, q);
                        glow(c, bx[i] + r2 * cx, by[i] + r2 * sy + fall, 9 * k, 0xFFFFFFFF, 0.9f * fade);
                    }
                }
            }
            void spawn(int i, float at) {
                bx[i] = w * (ax0 + rnd.nextFloat() * (ax1 - ax0));
                by[i] = h * (ay0 + rnd.nextFloat() * (ay1 - ay0));
                br[i] = (150 + rnd.nextFloat() * 170) * k;
                bc[i] = pic != null ? rnd.nextInt(cells) : cols[rnd.nextInt(cols.length)];
                rot[i] = rnd.nextFloat() * 360f;
                born[i] = at;
                for (int j = 0; j < rays; j++) jit[i][j] = (rnd.nextFloat() - 0.5f) * 0.1f;
            }
        };
    }

    private Layer aurora(JSONObject o, final int w, final int h) {
        final int[] cols = colors(o, 0xFF3CFFB0);
        final float alpha = (float) o.optDouble("alpha", 0.42);
        final int n = Math.min(4, cols.length);
        // each curtain once, small and twice as wide as the screen; then it only slides and breathes
        final int bw = Math.max(2, w / 4) * 2, bh = Math.max(2, h / 4);
        final Bitmap[] bands = new Bitmap[n];
        Paint q = new Paint();
        for (int i = 0; i < n; i++) {
            bands[i] = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bands[i]);
            float y0 = bh * (0.14f + 0.07f * i), amp = bh * (0.08f - 0.012f * i), hgt = bh * (0.40f - 0.04f * i), ph = i * 1.3f;
            for (int x = 0; x < bw; x += 2) {
                // whole waves across the bitmap, so its two ends meet when it wraps
                double u = x * 2 * Math.PI / bw;
                float yy = y0 + amp * (float) Math.sin(u * 3 + ph) + amp * 0.4f * (float) Math.sin(u * 8 + ph * 2);
                float hh = hgt * (0.6f + 0.4f * (float) Math.sin(u * 5 + ph));
                int a = Math.round(255 * alpha * (i == 0 ? 1f : 0.7f));
                q.setShader(new android.graphics.LinearGradient(0, yy, 0, yy + hh,
                        new int[]{cols[i] & 0x00FFFFFF, (a << 24) | (cols[i] & 0x00FFFFFF), cols[i] & 0x00FFFFFF},
                        new float[]{0f, 0.25f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(x, yy, x + 2, yy + hh, q);
            }
        }
        final Paint dp = new Paint(Paint.FILTER_BITMAP_FLAG);
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                for (int i = 0; i < n; i++) {
                    float full = w * 2f, off = ((t * (10 + 6 * i) * k * (i % 2 == 0 ? 1 : -1)) % full + full) % full;
                    dp.setAlpha(Math.round(255 * (0.72f + 0.28f * (float) Math.sin(t * 0.25f + i * 2.1f))));
                    dst.set(-off, 0, -off + full, h);
                    cv.drawBitmap(bands[i], null, dst, dp);
                    dst.set(-off + full, 0, -off + full * 2, h);
                    cv.drawBitmap(bands[i], null, dst, dp);
                }
            }
        };
    }

    private Layer skyline(JSONObject o, Random rnd, int w, final int screenH) {
        final int h = Math.max(2, Math.round((float) o.optDouble("height", 330) * k) + 2);
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint();
        int col = color(o, "color", 0xEB0A0520);
        final int[] win = colors(o, 0xFFFFD166);
        float maxH = (float) o.optDouble("height", 330) * k;
        final ArrayList<float[]> live = new ArrayList<>();
        float x = 0;
        while (x < w) {
            float bw = (60 + rnd.nextInt(90)) * k, bh = Math.max(90 * k, rnd.nextFloat() * maxH);
            q.setColor(col);
            c.drawRect(x, h - bh, x + bw, h, q);
            for (float wy = h - bh + 14 * k; wy < h - 10 * k; wy += 22 * k) {
                for (float wx = x + 10 * k; wx < x + bw - 12 * k; wx += 20 * k) {
                    if (rnd.nextFloat() > 0.33f) continue;
                    int wc = win[rnd.nextInt(win.length)];
                    if (live.size() < 40 && rnd.nextFloat() < 0.12f) { live.add(new float[]{wx, wy, wc, rnd.nextFloat() * 6.28f}); continue; }
                    q.setColor(wc);
                    q.setAlpha(130 + rnd.nextInt(110));
                    c.drawRect(wx, wy, wx + 9 * k, wy + 11 * k, q);
                }
            }
            x += bw + rnd.nextInt(8) * k;
        }
        final Paint lp = new Paint();
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                final float oy = screenH - h;
                cv.drawBitmap(b, 0, oy, null);
                for (float[] l : live) { // a few windows go on and off
                    lp.setColor((int) l[2]);
                    lp.setAlpha(Math.sin(t * 0.35f + l[3]) > 0 ? 230 : 25);
                    cv.drawRect(l[0], oy + l[1], l[0] + 9 * k, oy + l[1] + 11 * k, lp);
                }
            }
        };
    }

    private Layer matrix(JSONObject o, Random rnd, final int w, final int h) {
        final int col = color(o, "color", 0xFF3CFF7A);
        final int cols = Math.max(8, Math.min(48, o.optInt("columns", 30)));
        final float cw = w / (float) cols, row = 36 * k;
        final char[] signs = "01ЖЯЦФЩЮ7Z$XKTΞΩΣλ<>=+*".toCharArray();
        final float[] speed = new float[cols], start = new float[cols];
        final int[] len = new int[cols], seed = new int[cols];
        for (int i = 0; i < cols; i++) {
            speed[i] = (5 + rnd.nextFloat() * 9); start[i] = rnd.nextFloat() * 60; len[i] = 7 + rnd.nextInt(10); seed[i] = rnd.nextInt(1000);
        }
        final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setTypeface(android.graphics.Typeface.MONOSPACE);
        q.setTextSize(30 * k);
        final int rows = Math.round(h / row) + 2;
        final char[] one = new char[1];
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                for (int i = 0; i < cols; i++) {
                    // 2.76: bright at the edges, faint in the middle, where the clock and the tiles are
                    float x = i * cw + cw * 0.2f, edge = 0.25f + 0.75f * (float) Math.pow(Math.abs(x - w / 2f) / (w / 2f), 1.4);
                    int total = rows + len[i] + 6;
                    int head = (int) ((start[i] + t * speed[i]) % total);
                    for (int j = 0; j < len[i]; j++) {
                        int r = head - j;
                        if (r < 0 || r > rows) continue;
                        one[0] = signs[Math.abs(seed[i] * 31 + r * 17 + (int) (t * 2 + j) / 3 * (j == 0 ? 1 : 0)) % signs.length];
                        float a = (1f - j / (float) len[i]) * edge;
                        q.setColor(j == 0 ? 0xFFD9FFE6 : col);
                        q.setAlpha(Math.round(255 * Math.min(1f, j == 0 ? a * 1.2f : a * 0.75f)));
                        c.drawText(one, 0, 1, x, r * row, q);
                    }
                }
            }
        };
    }

    private Layer planet(JSONObject o, int w, int h) {
        final float r = (float) o.optDouble("size", 380) * k / 2f;
        final float[] at = place(o.optString("anchor", "bottom-right"), r * 2, r * 2, (float) o.optDouble("margin", 30) * k, w, h);
        final float cx = at[0] + r, cy = at[1] + r;
        final int[] cols = colors(o, 0xFFE7B7FF);
        final int light = cols[0], dark = cols.length > 1 ? cols[1] : Skin.mix(cols[0], 0xFF000000, 0.6f);
        final int size = Math.round(r * 4.2f);
        final Bitmap b = Bitmap.createBitmap(Math.max(2, size), Math.max(2, size), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float m = size / 2f;
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(m - r * 0.3f, m - r * 0.35f, r * 1.3f, light, dark, Shader.TileMode.CLAMP));
        c.drawCircle(m, m, r, q);
        q.setShader(null);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(r * 0.11f);
        q.setColor(Skin.mix(light, 0xFFFFFFFF, 0.5f));
        q.setAlpha(190);
        c.save();
        c.rotate(-20, m, m);
        c.scale(1f, 0.26f, m, m);
        // the near half of the ring only: the far one is behind the planet
        c.drawArc(new RectF(m - r * 1.55f, m - r * 1.55f, m + r * 1.55f, m + r * 1.55f), 15, 150, false, q);
        c.restore();
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                glow(cv, cx, cy, r * 1.8f, light, 0.22f);
                cv.drawBitmap(b, cx - b.getWidth() / 2f, cy - b.getHeight() / 2f + (float) Math.sin(t * 0.3f) * 6 * k, null);
            }
        };
    }

    private Layer comet(JSONObject o, final Random rnd, final int w, final int h) {
        final float every = (float) o.optDouble("every", 7);
        final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStrokeCap(Paint.Cap.ROUND);
        q.setColor(0xFFFFFFFF);
        return new Layer() {
            float born = animate ? 1.5f : 6.9f, x0 = w * 0.62f, y0 = h * 0.11f;
            @Override void draw(Canvas c, float t) {
                float age = (t - born) / 1.1f;
                if (age > 1) {
                    born += every * (0.7f + rnd.nextFloat() * 0.8f);
                    x0 = w * (0.3f + rnd.nextFloat() * 0.65f);
                    y0 = h * (0.05f + rnd.nextFloat() * 0.3f);
                    return;
                }
                if (age < 0) return;
                float len = 380 * k, hx = x0 - len * age * 1.6f, hy = y0 + len * age * 0.9f;
                float fade = age < 0.2f ? age / 0.2f : 1f - (age - 0.2f) / 0.8f;
                for (int i = 0; i < 6; i++) { // a tail thinning away
                    q.setAlpha(Math.round(230 * fade * (1f - i / 6f)));
                    q.setStrokeWidth(Math.max(1f, (4 - i * 0.5f) * k));
                    float a = i / 6f, b = (i + 1) / 6f;
                    c.drawLine(hx + len * 0.6f * a, hy - len * 0.34f * a, hx + len * 0.6f * b, hy - len * 0.34f * b, q);
                }
                glow(c, hx, hy, 26 * k, 0xFFFFFFFF, 0.9f * fade);
            }
        };
    }

    private Layer pumpkins(JSONObject o, int w, int h) {
        final float sz = (float) o.optDouble("size", 210) * k;
        final Bitmap b = Bitmap.createBitmap(Math.round(sz * 1.6f), Math.round(sz * 1.5f), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = b.getWidth() / 2f, cy = b.getHeight() * 0.58f, u = sz / 200f;
        for (int i = -1; i <= 1; i++) {
            q.setColor(i == 0 ? 0xFFF07A12 : 0xFFE06208);
            c.drawOval(new RectF(cx + i * 50 * u - 50 * u, cy - 78 * u, cx + i * 50 * u + 50 * u, cy + 78 * u), q);
        }
        q.setColor(0xFF2E6B2A);
        c.drawRect(cx - 9 * u, cy - 104 * u, cx + 9 * u, cy - 72 * u, q);
        q.setColor(0xFFFFE38A);
        Path p = new Path();
        for (int s = -1; s <= 1; s += 2) {
            p.reset();
            p.moveTo(cx + s * 46 * u, cy - 22 * u); p.lineTo(cx + s * 16 * u, cy - 22 * u); p.lineTo(cx + s * 31 * u, cy - 50 * u); p.close();
            c.drawPath(p, q);
        }
        p.reset();
        p.moveTo(cx - 52 * u, cy + 14 * u); p.lineTo(cx + 52 * u, cy + 14 * u); p.lineTo(cx + 32 * u, cy + 46 * u); p.lineTo(cx + 15 * u, cy + 28 * u);
        p.lineTo(cx, cy + 48 * u); p.lineTo(cx - 15 * u, cy + 28 * u); p.lineTo(cx - 32 * u, cy + 46 * u); p.close();
        c.drawPath(p, q);
        final float lx = 30 * k, rx = w - b.getWidth() * 0.8f - 30 * k, y1 = h - b.getHeight() + 10 * k, y2 = h - b.getHeight() * 0.8f + 10 * k;
        final Paint dp = new Paint(Paint.FILTER_BITMAP_FLAG);
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                float f1 = 0.36f + 0.12f * (float) Math.sin(t * 5.1f) * (float) Math.sin(t * 1.7f), f2 = 0.36f + 0.12f * (float) Math.sin(t * 4.3f + 1) * (float) Math.sin(t * 2.1f);
                glow(cv, lx + b.getWidth() / 2f, y1 + b.getHeight() * 0.58f, sz * 1.1f, 0xFFFF8A1F, f1);
                cv.drawBitmap(b, lx, y1, null);
                glow(cv, rx + b.getWidth() * 0.4f, y2 + b.getHeight() * 0.46f, sz * 0.9f, 0xFFFF8A1F, f2);
                dst.set(rx, y2, rx + b.getWidth() * 0.8f, y2 + b.getHeight() * 0.8f);
                cv.drawBitmap(b, null, dst, dp);
            }
        };
    }

    private Layer blossom(JSONObject o, Random rnd, int w, int h) {
        final boolean left = "left".equals(o.optString("anchor", "right"));
        final int[] cols = colors(o, 0xFFFFC2DD);
        final int bw = Math.round(720 * k), bh = Math.round(460 * k);
        final Bitmap b = Bitmap.createBitmap(Math.max(2, bw), Math.max(2, bh), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeCap(Paint.Cap.ROUND);
        q.setColor(0xF22A1420);
        Path p = new Path();
        float[][][] twigs = {{{720, 40}, {470, 130}, {240, 90}, {80, 190}}, {{470, 130}, {380, 260}, {300, 310}, {220, 400}}, {{320, 105}, {250, 20}, {200, 0}, {140, -10}}};
        float[] widths = {16, 9, 7};
        for (int i = 0; i < twigs.length; i++) {
            q.setStrokeWidth(widths[i] * k);
            p.reset();
            p.moveTo(twigs[i][0][0] * k, twigs[i][0][1] * k);
            p.cubicTo(twigs[i][1][0] * k, twigs[i][1][1] * k, twigs[i][2][0] * k, twigs[i][2][1] * k, twigs[i][3][0] * k, twigs[i][3][1] * k);
            c.drawPath(p, q);
        }
        q.setStyle(Paint.Style.FILL);
        Path petal = unitShape("petal");
        for (int i = 0; i < 60; i++) {
            float tt = rnd.nextFloat(), x = (80 + tt * 640 + (rnd.nextFloat() - 0.5f) * 80) * k;
            float y = (190 - tt * 140 + (rnd.nextFloat() * 260 - 70) * (1 - tt * 0.5f)) * k;
            q.setColor(cols[rnd.nextInt(cols.length)]);
            for (int j = 0; j < 5; j++) {
                c.save();
                c.translate(x + 16 * k * (float) Math.cos(j * 1.256), y + 16 * k * (float) Math.sin(j * 1.256));
                c.rotate((float) Math.toDegrees(j * 1.256 + 1.57));
                c.scale(13 * k, 13 * k);
                c.drawPath(petal, q);
                c.restore();
            }
            q.setColor(0xFFFFE08A);
            c.drawCircle(x, y, 4 * k, q);
        }
        final float x0 = left ? 0 : w - bw;
        final android.graphics.Matrix mx = new android.graphics.Matrix();
        return new Layer() {
            @Override void draw(Canvas cv, float t) {
                // sways a little, as from a breeze, about the corner it grows from
                mx.reset();
                if (left) mx.postScale(-1, 1, bw / 2f, 0);
                mx.postRotate((float) Math.sin(t * 0.5f) * 1.2f, left ? 0 : bw, 0);
                mx.postTranslate(x0, 0);
                cv.drawBitmap(b, mx, glowPaintPlain);
            }
        };
    }
    private final Paint glowPaintPlain = new Paint(Paint.FILTER_BITMAP_FLAG);

    private Layer heat(JSONObject o, final int w, final int h) {
        final int col = color(o, "color", 0xFFFF6A1A);
        final float alpha = (float) o.optDouble("alpha", 0.45);
        final Paint q = new Paint();
        q.setShader(new android.graphics.LinearGradient(0, h, 0, h * 0.35f,
                (Math.round(255 * alpha) << 24) | (col & 0x00FFFFFF), col & 0x00FFFFFF, Shader.TileMode.CLAMP));
        return new Layer() {
            @Override void draw(Canvas c, float t) {
                q.setAlpha(Math.round(255 * (0.78f + 0.22f * (float) Math.sin(t * 3.1f) * (float) Math.sin(t * 1.3f))));
                c.drawRect(0, h * 0.35f, w, h, q);
            }
        };
    }

    private Layer hills(JSONObject o, Random rnd, int w, final int screenH) {
        // only as tall as the hills: a full-screen bitmap for a strip at the bottom wastes memory
        final int h = Math.max(2, Math.round((float) o.optDouble("height", 300) * k * 1.25f));
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(color(o, "color", 0xF5050D14));
        float top = (float) o.optDouble("height", 300) * k;
        Path p = new Path();
        p.moveTo(0, h);
        int n = 9;
        for (int i = 0; i <= n; i++) p.lineTo(i * w / (float) n, h - top * (i % 2 == 0 ? 0.6f + rnd.nextFloat() * 0.15f : 0.9f + rnd.nextFloat() * 0.25f));
        p.lineTo(w, h);
        p.close();
        c.drawPath(p, q);
        return new Layer() { @Override void draw(Canvas cv, float t) { cv.drawBitmap(b, 0, screenH - h, null); } };
    }
}
