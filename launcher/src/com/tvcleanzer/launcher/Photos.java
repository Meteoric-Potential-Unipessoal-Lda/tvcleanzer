package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Photos for the photo frame (screensaver) and the changing home background. The phone app
 * sends them already scaled to ≤1920 px (a few hundred KB each), at most [MAX]; only the
 * one on screen is decoded, so even 1 GB TVs are fine.
 *   content write --uri content://com.tvcleanzer.launcher.state/photo < p.jpg   (Android 10+)
 * or a copy into the app's external files dir, photos/ (older Android).
 */
final class Photos {
    private Photos() {}

    static final int MAX = 30;

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "photos");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File legacyDir(Context c) {
        File e = c.getExternalFilesDir(null);
        return e == null ? null : new File(e, "photos");
    }

    /** A new file for the next upload (StateProvider). */
    static synchronized File newFile(Context c) {
        File d = dir(c);
        long t = System.currentTimeMillis();
        File f;
        do { f = new File(d, "p" + (t++) + ".jpg"); } while (f.exists());
        return f;
    }

    static List<File> list(Context c) {
        List<File> out = new ArrayList<>();
        add(out, dir(c));
        add(out, legacyDir(c));
        Collections.sort(out, (a, b) -> a.getName().compareTo(b.getName()));
        return out;
    }

    private static void add(List<File> out, File d) {
        if (d == null) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName().toLowerCase();
            if (f.isFile() && f.length() > 0 && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"))) out.add(f);
        }
    }

    static int count(Context c) { return list(c).size(); }

    /** 2.29: one photo by its file name (the phone's «Выбрать фото»); null if none or not a plain name. */
    static File find(Context c, String name) {
        if (name == null || name.isEmpty() || name.contains("/") || name.startsWith(".")) return null;
        for (File f : list(c)) if (f.getName().equals(name)) return f;
        return null;
    }

    /** 2.29: deletes the photos named (comma-separated) and their thumbnails; returns how many. */
    static int delete(Context c, String names) {
        if (names == null) return 0;
        int n = 0;
        for (String name : names.split(",")) {
            File f = find(c, name.trim());
            if (f != null && f.delete()) n++;
        }
        File[] th = thumbDir(c).listFiles();
        if (th != null) {
            for (File t : th) {
                String base = t.getName().replaceFirst("_\\d+\\.jpg$", "");
                if (find(c, base) == null) {
                    //noinspection ResultOfMethodCallIgnored
                    t.delete();
                }
            }
        }
        return n;
    }

    private static File thumbDir(Context c) {
        File d = new File(c.getCacheDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** 2.29: a small copy (≈320 px) for the phone's list of photos, made once and kept in the cache. */
    static File thumb(Context c, File src) throws java.io.FileNotFoundException {
        // «u»: 2.33 — made upright (EXIF); the older sideways copies are not used again
        File t = new File(thumbDir(c), src.getName() + "_" + src.lastModified() + "u.jpg");
        if (t.isFile() && t.length() > 0) return t;
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(src.getPath(), o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 320) s *= 2;
        android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
        o2.inSampleSize = s;
        Bitmap b = Wallpaper.upright(android.graphics.BitmapFactory.decodeFile(src.getPath(), o2), src);
        if (b == null) throw new java.io.FileNotFoundException(src.getName());
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(t)) {
            b.compress(Bitmap.CompressFormat.JPEG, 80, out);
        } catch (java.io.IOException e) {
            //noinspection ResultOfMethodCallIgnored
            t.delete();
            throw new java.io.FileNotFoundException(src.getName());
        } finally {
            b.recycle();
        }
        return t;
    }

    static void clear(Context c) {
        for (File f : list(c)) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Keeps the newest [MAX]. */
    static void trim(Context c) {
        List<File> all = list(c);
        for (int i = 0; i < all.size() - MAX; i++) {
            //noinspection ResultOfMethodCallIgnored
            all.get(i).delete();
        }
    }

    static Bitmap load(Context c, File f) { return Wallpaper.decode(c, f); }
}
