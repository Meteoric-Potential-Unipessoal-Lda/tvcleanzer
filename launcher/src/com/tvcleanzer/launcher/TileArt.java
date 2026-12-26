package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 3.12 «Своя картинка»: the owner's own picture on a tile, for an app or a shortcut (andrey7774,
 * 4PDA: «можно задать любую картинку на ярлык или приложение», as in Wolf Launcher).
 *
 * The phone picks a photo and writes it through StateProvider (content write …/tileart/<key>,
 * Android 10+) or into the launcher's external files (tileart/<name>, older TVs); then
 * ConfigReceiver --es tileArt <key> takes it in. The picture replaces the app's icon and banner
 * everywhere a tile is drawn (IconArt.icon, AppEntry.loadBanner), in every icon style.
 */
final class TileArt {
    private TileArt() {}

    static final String REV = "tileArtRev";
    private static final int MAX = 720; // a tile is never bigger: a phone photo would take 50 MB as a bitmap

    private static final Map<String, Object[]> CACHE = new HashMap<>(); // name → {mtime, drawable}

    static String name(String key) {
        return key.replaceAll("[^A-Za-z0-9._-]", "_") + ".img";
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "tileart");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File file(Context c, String key) { return new File(dir(c), name(key)); }

    private static File legacy(Context c, String key) {
        File e = c.getExternalFilesDir(null);
        return e == null ? null : new File(new File(e, "tileart"), name(key));
    }

    static boolean has(Context c, String key) { return file(c, key).length() > 0; }

    /** The phone sent a picture for [key]: from the external folder into our own one (older TVs),
     *  and every tile drawn anew. */
    static void taken(Context c, String key) {
        File l = legacy(c, key);
        if (l != null && l.length() > 0) {
            try {
                copy(l, file(c, key));
                //noinspection ResultOfMethodCallIgnored
                l.delete();
            } catch (Throwable t) {
                HomeKeyService.log("tile art, copy: " + t);
            }
        }
        HomeKeyService.log("tile art for " + key + ": " + (has(c, key) ? file(c, key).length() / 1024 + " KB" : "none came"));
        bump(c);
    }

    static void clear(Context c, String key) {
        //noinspection ResultOfMethodCallIgnored
        file(c, key).delete();
        File l = legacy(c, key);
        //noinspection ResultOfMethodCallIgnored
        if (l != null) l.delete();
        bump(c);
    }

    private static void bump(Context c) {
        synchronized (CACHE) { CACHE.clear(); }
        Prefs p = new Prefs(c);
        p.sp.edit().putInt(REV, p.sp.getInt(REV, 0) + 1).apply();
    }

    static int rev(Prefs p) { return p.sp.getInt(REV, 0); }

    /** Keys that have a picture of their own, for the phone. */
    static List<String> keys(Context c) {
        List<String> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".img") && f.length() > 0) out.add(n.substring(0, n.length() - 4));
        }
        return out;
    }

    /** The owner's picture for [key], or null. Decoded no bigger than a tile needs. */
    static Drawable load(Context c, String key) {
        if (c == null || key == null) return null;
        File f = file(c, key);
        long m = f.lastModified();
        if (m == 0 || f.length() == 0) return null;
        String n = f.getName();
        synchronized (CACHE) {
            Object[] e = CACHE.get(n);
            if (e != null && (Long) e[0] == m) return ((Drawable) e[1]).getConstantState().newDrawable(c.getResources());
        }
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= MAX || o.outHeight / (s * 2) >= MAX) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (b == null) return null;
            BitmapDrawable d = new BitmapDrawable(c.getResources(), b);
            d.setFilterBitmap(true);
            synchronized (CACHE) { CACHE.put(n, new Object[]{m, d}); }
            return d.getConstantState().newDrawable(c.getResources());
        } catch (Throwable t) {
            HomeKeyService.log("tile art, read: " + t);
            return null;
        }
    }

    private static void copy(File from, File to) throws java.io.IOException {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }
}
