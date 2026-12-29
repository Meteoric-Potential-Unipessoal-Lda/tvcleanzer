package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 3.12: shortcuts other apps put on the home screen (andrey7774, 4PDA: File Manager+ «Добавить на
 * домашний экран» — a folder opened straight from the home screen, as in Wolf Launcher).
 *
 * Two kinds come in:
 *  - «pin»: Android 8+ ShortcutManager.requestPinShortcut, accepted in {@link PinShortcutActivity}.
 *    Only the TV's default home may open these (LauncherApps.startShortcut);
 *  - «intent»: the old com.android.launcher.action.INSTALL_SHORTCUT broadcast with an Intent of its
 *    own ({@link InstallShortcutReceiver}); opened like any app.
 *
 * Each one is an app-like entry with the key {@code tvc.sc.<id>}: the key passes every check that
 * package names pass (favourites, hidden, order), so it sits in favourites and «Все приложения» like
 * an app. Opening goes through {@link ShortcutActivity}, so every place that starts an app's
 * intent starts a shortcut too.
 */
final class Shortcuts {
    private Shortcuts() {}

    static final String PREFIX = "tvc.sc.";
    static final String PREF = "shortcuts";

    static final class Item {
        long id;
        String label = "";
        String kind = "intent"; // "intent" | "pin" | "input" (uri = «input:<id>»)
        String uri = "";        // intent: Intent.toUri(URI_INTENT_SCHEME)
        String pkg = "";        // pin: the app that made it
        String scId = "";       // pin: its shortcut id

        String key() { return PREFIX + id; }
    }

    static boolean isKey(String k) { return k != null && k.startsWith(PREFIX); }

    static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new Prefs(c).sp.getString(PREF, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.id = o.optLong("id");
                it.label = o.optString("label");
                it.kind = o.optString("kind", "intent");
                it.uri = o.optString("uri");
                it.pkg = o.optString("pkg");
                it.scId = o.optString("scId");
                if (it.id > 0) out.add(it);
            }
        } catch (Throwable t) {
            HomeKeyService.log("shortcuts: " + t);
        }
        return out;
    }

    private static void save(Context c, List<Item> list) {
        JSONArray a = new JSONArray();
        try {
            for (Item it : list) {
                JSONObject o = new JSONObject();
                o.put("id", it.id).put("label", it.label).put("kind", it.kind)
                        .put("uri", it.uri).put("pkg", it.pkg).put("scId", it.scId);
                a.put(o);
            }
        } catch (Throwable ignored) {}
        new Prefs(c).sp.edit().putString(PREF, a.toString()).apply();
    }

    static Item find(Context c, String key) {
        if (!isKey(key)) return null;
        for (Item it : load(c)) if (it.key().equals(key)) return it;
        return null;
    }

    /** A new shortcut: kept, its picture stored, put at the end of the favourites. The same one
     *  twice (an app asked again) stays one tile. */
    static Item add(Context c, Item it, Drawable icon) {
        List<Item> list = load(c);
        for (Item o : list) {
            boolean same = it.kind.equals(o.kind)
                    && ("pin".equals(it.kind) ? it.pkg.equals(o.pkg) && it.scId.equals(o.scId) : it.uri.equals(o.uri));
            if (same) {
                o.label = it.label;
                save(c, list);
                saveIcon(c, o, icon);
                return o;
            }
        }
        it.id = System.currentTimeMillis();
        list.add(it);
        saveIcon(c, it, icon);
        save(c, list);
        Prefs p = new Prefs(c);
        if (p.hasFavorites()) {
            List<String> f = p.favorites();
            if (!f.contains(it.key())) { f.add(it.key()); p.setFavorites(f); }
        }
        HomeKeyService.log("shortcut added: " + it.kind + " " + (it.pkg.isEmpty() ? "" : it.pkg + " ") + "«" + it.label + "»");
        return it;
    }

    /** 3.25: the input as a tile. Null: no such input here. */
    static Item addInput(Context c, String id) {
        for (Inputs.Item in : Inputs.load(c)) {
            if (!in.id.equals(id)) continue;
            Item it = new Item();
            it.kind = "input";
            it.uri = "input:" + in.id;
            it.label = in.label;
            return add(c, it, inputFace(c, in.label));
        }
        return null;
    }

    /** A TV on a grey card with the input's name under it: with the names off the tiles of HDMI 1
     *  and HDMI 2 would be the same. */
    private static Drawable inputFace(Context c, String label) {
        final int s = 256;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.LinearGradient(0, 0, 0, s, 0xFF6B7280, 0xFF4B5563, android.graphics.Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, s, s, p);
        Glyphs.init(c);
        android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        Glyphs.draw(cv, Glyphs.TV, s / 2f, s * 0.42f, s * 0.2f, s * 0.52f, 0xF2FFFFFF, ink, fill);
        android.graphics.Paint t = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        t.setColor(0xFFFFFFFF);
        t.setTextAlign(android.graphics.Paint.Align.CENTER);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        t.setTextSize(s * 0.15f);
        float w = t.measureText(label);
        if (w > s * 0.62f) t.setTextSize(Math.max(s * 0.09f, t.getTextSize() * s * 0.62f / w));
        cv.drawText(label, s / 2f, s * 0.76f, t);
        return new BitmapDrawable(c.getResources(), b);
    }

    static void remove(Context c, String key) {
        List<Item> list = load(c);
        for (java.util.Iterator<Item> i = list.iterator(); i.hasNext(); ) {
            Item it = i.next();
            if (!it.key().equals(key)) continue;
            i.remove();
            //noinspection ResultOfMethodCallIgnored
            iconFile(c, it).delete();
            if ("pin".equals(it.kind) && android.os.Build.VERSION.SDK_INT >= 25) {
                try { unpin(c, it); } catch (Throwable ignored) {}
            }
        }
        save(c, list);
        Prefs p = new Prefs(c);
        List<String> f = p.favorites();
        if (f.remove(key)) p.setFavorites(f);
        TileArt.clear(c, key);
    }

    @android.annotation.TargetApi(25)
    private static void unpin(Context c, Item it) {
        android.content.pm.LauncherApps la = (android.content.pm.LauncherApps) c.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (la == null || !la.hasShortcutHostPermission()) return;
        List<String> keep = new ArrayList<>();
        for (Item o : load(c)) if ("pin".equals(o.kind) && o.pkg.equals(it.pkg) && !o.scId.equals(it.scId)) keep.add(o.scId);
        la.pinShortcuts(it.pkg, keep, android.os.Process.myUserHandle());
    }

    static File iconFile(Context c, Item it) {
        File d = new File(c.getFilesDir(), "shortcuts");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, it.id + ".png");
    }

    private static void saveIcon(Context c, Item it, Drawable icon) {
        if (icon == null) return;
        try {
            int s = 256;
            Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            icon.setBounds(0, 0, s, s);
            icon.draw(cv);
            FileOutputStream os = new FileOutputStream(iconFile(c, it));
            b.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
        } catch (Throwable t) {
            HomeKeyService.log("shortcut icon: " + t);
        }
    }

    static Drawable icon(Context c, Item it) {
        File f = iconFile(c, it);
        if (!f.exists()) return null;
        try {
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b == null) return null;
            BitmapDrawable d = new BitmapDrawable(c.getResources(), b);
            d.setFilterBitmap(true);
            return d;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The entries «Все приложения» and favourites see. */
    static List<AppEntry> entries(Context c) {
        List<AppEntry> out = new ArrayList<>();
        for (Item it : load(c)) out.add(AppEntry.shortcut(it));
        return out;
    }

    /** Opens it. False: it could not be opened (the app is gone, or we are no longer the TV's home
     *  for a «pin» one). */
    static boolean open(Context c, Item it) {
        try {
            if ("pin".equals(it.kind)) {
                if (android.os.Build.VERSION.SDK_INT < 25) return false;
                return startPinned(c, it);
            }
            // 3.25: a TV input among the apps («ТВ», HDMI 1; Роман): opened as the tile in «Источники»
            if ("input".equals(it.kind)) return HomeActivity.openAutostart(c, it.uri);
            Intent i = Intent.parseUri(it.uri, Intent.URI_INTENT_SCHEME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.setSelector(null);
            // never our own inner screens (the PIN lock, settings): another app's shortcut opens apps
            String own = c.getPackageName();
            if (own.equals(i.getPackage()) || (i.getComponent() != null && own.equals(i.getComponent().getPackageName()))) {
                HomeKeyService.log("shortcut «" + it.label + "»: points into the launcher, refused");
                return false;
            }
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            HomeKeyService.log("shortcut open «" + it.label + "»: " + t);
            return false;
        }
    }

    @android.annotation.TargetApi(25)
    private static boolean startPinned(Context c, Item it) {
        android.content.pm.LauncherApps la = (android.content.pm.LauncherApps) c.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (la == null) return false;
        la.startShortcut(it.pkg, it.scId, null, null, android.os.Process.myUserHandle());
        return true;
    }
}
