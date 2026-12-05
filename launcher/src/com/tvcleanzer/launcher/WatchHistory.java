package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 2.30: «Продолжить просмотр», step 1 — what was watched, kept by the launcher itself. Android TV
 * gives its Watch Next list only to the system's own home (content://android.media.tv/
 * watch_next_program is empty for apps and the shell, Xiaomi MZTU0), but the players' media
 * sessions say what plays: app, title, picture, position, length (YouTube on the same TV:
 * «… Summer Vibes #154», paused at 54 s). Seen through the «Сейчас играет» access
 * (NowPlayingListener), recorded on pause / stop / a new item.
 *
 * 2.31: the row on the home screen (HomeActivity.watchRow). Checked on the owner's Xiaomi MZTU0:
 * YouTube gives title, place, length and picture; Лайт title and place, its length a moment
 * later, no picture. A length that comes as 0 keeps the one recorded before; an item watched
 * to the end (95 %) leaves the list.
 */
final class WatchHistory {
    private WatchHistory() {}

    static final int MAX = 10;
    private static final String KEY = "watchHistory";

    static final class Item {
        String pkg, title, sub, art, mid;
        long pos, dur, at;
    }

    /** Changes with every save: the home redraws its row on return when it differs. */
    static volatile int rev;

    /** The player's own «open what plays» (its session activity), while this process lives: the
     *  surest way back to the very item. Kept by pkg|title. */
    private static final java.util.Map<String, android.app.PendingIntent> OPEN = new java.util.HashMap<>();

    static synchronized android.app.PendingIntent opener(Item it) {
        return OPEN.get(it.pkg + "|" + it.title);
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("watch", Context.MODE_PRIVATE);
    }

    static synchronized List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.pkg = o.optString("pkg");
                it.title = o.optString("title");
                it.sub = o.optString("sub");
                it.art = o.optString("art");
                it.mid = o.optString("mid");
                it.pos = o.optLong("pos");
                it.dur = o.optLong("dur");
                it.at = o.optLong("at");
                out.add(it);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void save(Context c, List<Item> items) {
        JSONArray a = new JSONArray();
        try {
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("pkg", it.pkg);
                o.put("title", it.title);
                o.put("sub", it.sub == null ? "" : it.sub);
                o.put("art", it.art == null ? "" : it.art);
                o.put("mid", it.mid == null ? "" : it.mid);
                o.put("pos", it.pos);
                o.put("dur", it.dur);
                o.put("at", it.at);
                a.put(o);
            }
        } catch (Throwable ignored) {}
        sp(c).edit().putString(KEY, a.toString()).apply();
        rev++;
    }

    /** «Убрать из списка». */
    static synchronized void remove(Context c, String pkg, String title) {
        List<Item> all = list(c);
        for (int i = all.size() - 1; i >= 0; i--) {
            Item o = all.get(i);
            if (o.pkg.equals(pkg) && o.title.equals(title)) {
                deleteArt(o.art);
                all.remove(i);
            }
        }
        save(c, all);
    }

    /** «Очистить весь список». */
    static synchronized void clear(Context c) {
        for (Item o : list(c)) deleteArt(o.art);
        save(c, new ArrayList<Item>());
    }

    /** One player's present item: kept at the top of the list (the same title only once). */
    static synchronized void record(Context c, MediaController ctl, String why) {
        try {
            if (ctl == null || c.getPackageName().equals(ctl.getPackageName())) return;
            MediaMetadata m = ctl.getMetadata();
            CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
            if (TextUtils.isEmpty(t)) return;
            PlaybackState s = ctl.getPlaybackState();
            long pos = 0;
            if (s != null) {
                pos = s.getPosition();
                if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) {
                    pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
                }
            }
            if (pos < 0) pos = 0;
            Item it = new Item();
            it.pkg = ctl.getPackageName();
            it.title = t.toString();
            CharSequence a = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (TextUtils.isEmpty(a)) a = m.getText(MediaMetadata.METADATA_KEY_ALBUM);
            it.sub = a == null ? "" : a.toString();
            it.dur = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
            CharSequence id = m.getText(MediaMetadata.METADATA_KEY_MEDIA_ID);
            it.mid = id == null ? "" : id.toString();
            it.at = System.currentTimeMillis();
            try {
                android.app.PendingIntent pi = ctl.getSessionActivity();
                if (pi != null) OPEN.put(it.pkg + "|" + it.title, pi);
            } catch (Throwable ignored) {}

            List<Item> all = list(c);
            String oldArt = "";
            for (int i = all.size() - 1; i >= 0; i--) {
                Item o = all.get(i);
                if (o.pkg.equals(it.pkg) && o.title.equals(it.title)) {
                    // Лайт sends its length a moment after the title: a 0 keeps the known one
                    if (it.dur <= 0) it.dur = o.dur;
                    if (TextUtils.isEmpty(it.mid)) it.mid = o.mid;
                    if (!TextUtils.isEmpty(o.art)) oldArt = o.art;
                    all.remove(i);
                }
            }
            it.pos = it.dur > 0 ? Math.min(pos, it.dur) : pos;
            if (it.dur > 60_000 && it.pos >= it.dur * 0.95) {
                // watched to the end: nothing to continue
                deleteArt(oldArt);
                save(c, all);
                HomeKeyService.log("watch: " + why + " " + it.pkg + " «" + clip(it.title) + "» finished, off the list");
                return;
            }
            it.art = saveArt(c, m, it.pkg + "|" + it.title);
            if (TextUtils.isEmpty(it.art)) it.art = oldArt;
            all.add(0, it);
            while (all.size() > MAX) {
                Item gone = all.remove(all.size() - 1);
                deleteArt(gone.art);
            }
            save(c, all);
            HomeKeyService.log("watch: " + why + " " + it.pkg + " «" + clip(it.title) + "» "
                    + it.pos / 1000 + "/" + it.dur / 1000 + " s" + (TextUtils.isEmpty(it.art) ? "" : ", picture")
                    + (TextUtils.isEmpty(it.mid) ? "" : ", id " + clip(it.mid))
                    + (opener(it) != null ? ", opens" : ""));
        } catch (Throwable e) {
            HomeKeyService.log("watch: " + e);
        }
    }

    private static String clip(String s) { return s.length() > 40 ? s.substring(0, 40) + "…" : s; }

    /** The item's picture, ≤ 480 px wide, in the app's files («» if the player gives none). */
    private static String saveArt(Context c, MediaMetadata m, String key) {
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (b == null) return "";
        File d = new File(c.getFilesDir(), "watch");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        File f = new File(d, Integer.toHexString(key.hashCode()) + ".jpg");
        try (FileOutputStream out = new FileOutputStream(f)) {
            Bitmap s = b;
            if (b.getWidth() > 480) {
                s = Bitmap.createScaledBitmap(b, 480, Math.max(1, b.getHeight() * 480 / b.getWidth()), true);
            }
            s.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return f.getAbsolutePath();
        } catch (Throwable e) {
            return "";
        }
    }

    private static void deleteArt(String path) {
        if (TextUtils.isEmpty(path)) return;
        //noinspection ResultOfMethodCallIgnored
        new File(path).delete();
    }

    /** For the report: what is kept now. */
    static String summary(Context c) {
        StringBuilder b = new StringBuilder();
        for (Item it : list(c)) {
            if (b.length() > 0) b.append("; ");
            b.append(it.pkg).append(" «").append(clip(it.title)).append("» ")
                    .append(it.pos / 1000).append('/').append(it.dur / 1000).append(" s");
        }
        return b.length() == 0 ? "—" : b.toString();
    }
}
