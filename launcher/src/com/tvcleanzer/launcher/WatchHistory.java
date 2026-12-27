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
        String pkg, title, sub, art, mid, uri;
        /** 2.94: the app that handed the film to this player (a catalog → an outside player). */
        String via;
        long pos, dur, at, sig;
        /** 2.43: the player gave no title; [title] is the app's name. */
        boolean nt;
    }

    /** Changes with every save: the home redraws its row on return when it differs. */
    static volatile int rev;

    /** The player's own «open what plays» (its session activity), while this process lives. It
     *  opens the player's PRESENT item, whatever card asked (2.40: a tester's video — the «Pink
     *  Floyd» card opened another video, the last one YouTube had), so it is kept per player with
     *  the title it belongs to, and used only for the card of that very item. */
    private static final java.util.Map<String, Object[]> OPEN = new java.util.HashMap<>();

    /** 2.92: players whose own «open me» request leads somewhere else than the film: Vimu's opens its
     *  settings (Haier FF Pro, Evgen, 22.12.2026) and gives no address of the file. Their app is opened
     *  instead; Vimu keeps each film's place itself. */
    static boolean badOpener(String pkg) {
        return pkg != null && pkg.startsWith("net.gtvbox.");
    }

    static synchronized android.app.PendingIntent opener(Item it) {
        if (badOpener(it.pkg)) return null;
        Object[] o = OPEN.get(it.pkg);
        return o != null && it.title.equals(o[0]) ? (android.app.PendingIntent) o[1] : null;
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
                it.uri = o.optString("uri");
                it.sig = o.optLong("sig");
                it.nt = o.optBoolean("nt");
                it.via = o.optString("via");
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
                o.put("uri", it.uri == null ? "" : it.uri);
                o.put("sig", it.sig);
                o.put("nt", it.nt);
                o.put("via", it.via == null ? "" : it.via);
                o.put("pos", it.pos);
                o.put("dur", it.dur);
                o.put("at", it.at);
                a.put(o);
            }
        } catch (Throwable ignored) {}
        sp(c).edit().putString(KEY, a.toString()).apply();
        rev++;
    }

    // 2.47: what the owner took off stays off until it is played again. A player whose session
    // lives on (YouTube paused in the background) told its state again on the way home and the
    // card came back (a tester: «очищаешь список — карточки не пропадают»).
    private static final String GONE = "watchGone";

    private static java.util.Set<String> gone(Context c) {
        return new java.util.HashSet<>(sp(c).getStringSet(GONE, new java.util.HashSet<String>()));
    }

    private static void forget(Context c, java.util.Collection<Item> items) {
        java.util.Set<String> g = gone(c);
        if (g.size() > 40) g.clear();
        for (Item o : items) g.add(o.pkg + "|" + o.title);
        sp(c).edit().putStringSet(GONE, g).apply();
    }

    /** 2.49: what the row shows, roughly (a card a player; the place by the minute). */
    static synchronized String shown(Context c) {
        StringBuilder b = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Item o : list(c)) {
            if (!seen.add(o.pkg)) continue;
            b.append(o.pkg).append('|').append(o.title).append('|').append(o.art).append('|')
                    .append(o.pos / 60_000).append('|').append(o.dur / 60_000).append(';');
        }
        return b.toString();
    }

    /** «Убрать из списка». */
    static synchronized void remove(Context c, String pkg, String title) {
        List<Item> all = list(c);
        List<Item> off = new ArrayList<>();
        for (Item o : all) if (o.pkg.equals(pkg)) off.add(o);
        forget(c, off);
        for (int i = all.size() - 1; i >= 0; i--) {
            Item o = all.get(i);
            if (o.pkg.equals(pkg)) { // 2.46: one card a player — all of it goes
                deleteArt(o.art);
                all.remove(i);
            }
        }
        save(c, all);
    }

    /** «Очистить весь список». */
    static synchronized void clear(Context c) {
        List<Item> all = list(c);
        forget(c, all);
        HomeKeyService.log("watch: list cleared (" + all.size() + ")");
        for (Item o : all) deleteArt(o.art);
        save(c, new ArrayList<Item>());
    }

    /** One player's present item: kept at the top of the list (the same title only once). */
    static synchronized void record(Context c, MediaController ctl, String why) {
        try {
            if (ctl == null || c.getPackageName().equals(ctl.getPackageName())) return;
            // 3.22: the listener may be allowed only to bring us back (Healer.revived): nothing is kept then
            Prefs p0 = new Prefs(c);
            p0.ignoreLight = true;
            if (!p0.watchRow() && !p0.nowPlaying()) return;
            if (p0.watchSkipSet().contains(ctl.getPackageName())) return;
            MediaMetadata m = ctl.getMetadata();
            CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
            if (TextUtils.isEmpty(t) && m != null) t = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            boolean untitled = TextUtils.isEmpty(t);
            if (untitled) {
                // 2.41: a player that tells its place but no title (Wink, a tester's «stepup»:
                // paused at 384 s, metadata of 3 keys, no name): one card under the app's name,
                // with the place, so the app is still one OK away
                PlaybackState s0 = ctl.getPlaybackState();
                if (s0 == null || s0.getPosition() <= 0) return;
                // 2.44: only for a player that never names its items. YouTube does, and its
                // moments without a title (an ad, the start of a video) made a «YouTube» card
                // with no picture that stayed for good (a tester's video)
                if (namesItems(c, ctl.getPackageName())) return;
                // 2.45: a much shorter one on a nameless player is an ad or a trailer before the
                // film (Wink: 0/165 s took the place of the film's 250/6493 s)
                long d0 = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                for (Item o : list(c)) {
                    if (o.nt && o.pkg.equals(ctl.getPackageName()) && o.dur > 0 && d0 > 0 && d0 < o.dur / 2) {
                        HomeKeyService.log("watch: " + ctl.getPackageName() + " " + d0 / 1000 + " s item skipped (an ad or a trailer?)");
                        return;
                    }
                }
                t = appLabel(c, ctl.getPackageName());
                if (TextUtils.isEmpty(t)) return;
                if (m != null && !untitledTold.contains(ctl.getPackageName())) {
                    untitledTold.add(ctl.getPackageName());
                    HomeKeyService.log("watch: " + ctl.getPackageName() + " gives no title, keys " + m.keySet());
                }
            }
            if (m == null) m = new MediaMetadata.Builder().build();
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
            it.nt = untitled;
            it.via = HomeKeyService.cameFrom(it.pkg);
            {
                java.util.Set<String> g = gone(c);
                String key = it.pkg + "|" + it.title;
                if (g.contains(key)) {
                    PlaybackState ps = ctl.getPlaybackState();
                    if (ps == null || ps.getState() != PlaybackState.STATE_PLAYING) return; // still the one taken off
                    g.remove(key); // watched again: back on the list
                    sp(c).edit().putStringSet(GONE, g).apply();
                }
            }
            CharSequence a = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (TextUtils.isEmpty(a)) a = m.getText(MediaMetadata.METADATA_KEY_ALBUM);
            it.sub = a == null ? "" : a.toString();
            it.dur = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
            CharSequence id = m.getText(MediaMetadata.METADATA_KEY_MEDIA_ID);
            it.mid = id == null ? "" : id.toString();
            it.uri = artUri(m);
            if (TextUtils.isEmpty(it.mid) && !untitledTold.contains("keys:" + it.pkg)) {
                // 2.48: once per player without an id — what it does give (looking for a way to the
                // very video: YouTube on a TCL gives no id)
                untitledTold.add("keys:" + it.pkg);
                // 2.91: the keys themselves, not the set's name (Vimu on a Haier logged «MapCollections$KeySet@…»),
                // and the value of any key that may carry the file or stream (Vimu reopened its own first
                // screen instead of the film, 22.12.2026: looking for the film's address)
                // 2.92: the phone cuts a report's line at 160 characters: the keys short, a few to a
                // line, and each value that may carry the file on a line of its own
                StringBuilder names = new StringBuilder();
                for (String key : m.keySet()) {
                    String sk = key.replace("android.media.metadata.", "");
                    if (names.length() + sk.length() > 110) {
                        HomeKeyService.log("watch: " + it.pkg + " keys " + names);
                        names.setLength(0);
                    }
                    names.append(names.length() > 0 ? ", " : "").append(sk);
                }
                if (names.length() > 0) HomeKeyService.log("watch: " + it.pkg + " keys " + names);
                for (String key : m.keySet()) {
                    String lk = key.replace("android.media.metadata.", "").toLowerCase(java.util.Locale.ROOT);
                    if (!(lk.contains("uri") || lk.contains("url") || lk.contains("path") || lk.contains("id"))) continue;
                    try {
                        CharSequence v = m.getText(key);
                        if (v == null) v = m.getString(key);
                        if (v == null) continue;
                        String sv = v.toString();
                        HomeKeyService.log("watch: " + key.replace("android.media.metadata.", "") + " = "
                                + (sv.length() > 120 ? sv.substring(0, 60) + "…" + sv.substring(sv.length() - 59) : sv));
                    } catch (Throwable ignored) {}
                }
                StringBuilder k = new StringBuilder("watch: " + it.pkg);
                try {
                    android.os.Bundle ex = ctl.getExtras();
                    if (ex != null) k.append(", extras ").append(new ArrayList<>(ex.keySet()));
                    List<android.media.session.MediaSession.QueueItem> q = ctl.getQueue();
                    if (q != null && !q.isEmpty()) k.append(", queue ").append(q.size()).append(" first ").append(q.get(0).getDescription().getMediaId()).append(" ").append(q.get(0).getDescription().getMediaUri());
                    k.append(ctl.getSessionActivity() != null ? ", has an open intent" : ", no open intent");
                } catch (Throwable ignored) {}
                HomeKeyService.log(k.toString());
            }
            // YouTube's picture address carries the video's id (i.ytimg.com/vi/<id>/…)
            java.util.regex.Matcher yt = java.util.regex.Pattern.compile("ytimg\\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/").matcher(it.uri);
            if (yt.find() && !it.mid.matches("[A-Za-z0-9_-]{11}")) it.mid = yt.group(1);
            it.at = System.currentTimeMillis();
            try {
                android.app.PendingIntent pi = ctl.getSessionActivity();
                if (pi != null) OPEN.put(it.pkg, new Object[]{it.title, pi});
            } catch (Throwable ignored) {}

            List<Item> all = list(c);
            if (!untitled) {
                // a player that names its items: its nameless card (if one was made) goes
                for (int i = all.size() - 1; i >= 0; i--) {
                    Item o = all.get(i);
                    if (o.nt && o.pkg.equals(it.pkg)) { deleteArt(o.art); all.remove(i); }
                }
            }
            String oldArt = "", oldUri = "";
            long oldSig = 0;
            Bitmap pic = artOf(m);
            long sig = sig(pic);
            boolean stale = false;
            for (int i = all.size() - 1; i >= 0; i--) {
                Item o = all.get(i);
                if (o.pkg.equals(it.pkg) && o.title.equals(it.title)) {
                    // Лайт sends its length a moment after the title: a 0 keeps the known one
                    if (it.dur <= 0) it.dur = o.dur;
                    if (TextUtils.isEmpty(it.mid)) it.mid = o.mid;
                    // 2.94: the launcher restarted and forgot who opened the player: the card keeps it
                    if (TextUtils.isEmpty(it.via)) it.via = o.via;
                    if (!TextUtils.isEmpty(o.art)) { oldArt = o.art; oldSig = o.sig; oldUri = o.uri == null ? "" : o.uri; }
                    all.remove(i);
                } else if (o.pkg.equals(it.pkg)) {
                    // 2.35: the same picture as another item of this player — the last video's,
                    // not this one's yet (YouTube changes the title first: the owner's video,
                    // «Большой барьерный риф» showed «Тибет»'s picture)
                    if (sig != 0 && o.sig == sig) stale = true;
                    // 2.46: one item a player, its last one (the owner: «на одно приложение
                    // одна история, самая последняя»)
                    deleteArt(o.art);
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
            boolean web = it.uri.startsWith("http");
            if (web && it.uri.equals(oldUri) && !TextUtils.isEmpty(oldArt)) {
                it.art = oldArt; // fetched from its address already
                it.sig = oldSig;
            } else if (!web && pic != null && !stale) {
                it.art = saveArt(c, pic, it.pkg + "|" + it.title);
                it.sig = sig;
            }
            if (TextUtils.isEmpty(it.art) && !stale) {
                it.art = oldArt;
                it.sig = oldSig;
            } else if (TextUtils.isEmpty(it.art) && stale && oldSig != sig) {
                it.art = oldArt; // an earlier, right picture of this item
                it.sig = oldSig;
            }
            all.add(0, it);
            // the player's picture by its address (the surest one): fetched aside, put in later
            if (web && !(it.uri.equals(oldUri) && !TextUtils.isEmpty(oldArt))) fetchArt(c, it.pkg, it.title, it.uri);
            while (all.size() > MAX) {
                Item gone = all.remove(all.size() - 1);
                deleteArt(gone.art);
            }
            save(c, all);
            HomeKeyService.log("watch: " + why + " " + it.pkg + " «" + clip(it.title) + "» "
                    + it.pos / 1000 + "/" + it.dur / 1000 + " s" + (TextUtils.isEmpty(it.art) ? "" : ", picture")
                    + (TextUtils.isEmpty(it.mid) ? "" : ", id " + clip(it.mid))
                    + (TextUtils.isEmpty(it.uri) ? "" : ", art " + clip(it.uri))
                    + (stale ? ", last item's picture skipped" : "")
                    + (opener(it) != null ? ", opens" : ""));
        } catch (Throwable e) {
            HomeKeyService.log("watch: " + e);
        }
    }

    private static String clip(String s) { return s.length() > 40 ? s.substring(0, 40) + "…" : s; }

    private static final java.util.Set<String> untitledTold = new java.util.HashSet<>();

    // ── 2.42: back to the place ──
    // A card opened by search (YouTube without a video id) or the app starts the video from its
    // beginning (a tester's video). The card's place is kept for a few minutes; when that player
    // shows the same title, NowPlayingListener moves it there (its own «seek to»).
    private static String seekPkg, seekTitle;
    private static long seekPos, seekUntil, seekDur;
    private static boolean seekAnyTitle;

    static synchronized void wantPlace(Item it) {
        if (it.pos < 15_000 || it.title == null) { seekPkg = null; return; }
        seekPkg = it.pkg;
        seekTitle = it.title;
        seekAnyTitle = it.nt;
        seekPos = it.pos;
        seekDur = it.dur;
        seekUntil = SystemClock.elapsedRealtime() + 5 * 60_000;
    }

    /** The place to move this player to (0: none); placeDone() once it is there. */
    static synchronized long placeFor(MediaController ctl) {
        if (seekPkg == null || ctl == null || SystemClock.elapsedRealtime() > seekUntil) return 0;
        if (!seekPkg.equals(ctl.getPackageName())) return 0;
        MediaMetadata m = ctl.getMetadata();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        // a player without titles (Wink): its next item is the one the card opened
        if (seekAnyTitle ? !TextUtils.isEmpty(t) : t == null || !seekTitle.equals(t.toString())) return 0;
        // 2.45: not a trailer or an ad of another length (Wink played 0/165 s before the film)
        long d = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (seekDur > 0 && d > 0 && Math.abs(d - seekDur) > seekDur / 10) return 0;
        return seekPos;
    }

    static synchronized void placeDone() { seekPkg = null; }

    /** 2.60: Yandex TV's own YouTube (Cobalt, a TUVIO owner's report) takes youtube.com links too. */
    static final String YANDEX_YT = "com.yandex.tv.ytplayer";
    static boolean isYouTube(String pkg) {
        return pkg != null && (pkg.contains("youtube") || pkg.equals(YANDEX_YT));
    }

    /** The player names what it plays: YouTube always, any other once it has given a title. */
    static boolean namesItems(Context c, String pkg) {
        if (isYouTube(pkg)) return true;
        for (Item o : list(c)) if (o.pkg.equals(pkg) && !o.nt) return true;
        return false;
    }

    private static String appLabel(Context c, String pkg) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable e) {
            return "";
        }
    }

    static Bitmap artOf(MediaMetadata m) {
        if (m == null) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    static String artUri(MediaMetadata m) {
        if (m == null) return "";
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            CharSequence u = m.getText(k);
            if (!TextUtils.isEmpty(u)) return u.toString();
        }
        return "";
    }

    /** A picture's fingerprint (8×8 colours): the same picture gives the same number. 0: none. */
    static long sig(Bitmap b) {
        if (b == null) return 0;
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 8, 8, true);
            long h = 1125899906842597L;
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) h = 31 * h + (s.getPixel(x, y) & 0xF0F0F0);
            if (s != b) s.recycle();
            return h == 0 ? 1 : h;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The picture from its web address, off the main thread; put into the item when it comes. */
    private static void fetchArt(final Context c, final String pkg, final String title, final String uri) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            Bitmap b = null;
            java.net.HttpURLConnection h = null;
            try {
                h = (java.net.HttpURLConnection) new java.net.URL(uri).openConnection();
                h.setConnectTimeout(5000);
                h.setReadTimeout(5000);
                java.io.InputStream in = h.getInputStream();
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                for (int r; (r = in.read(chunk)) > 0 && buf.size() < 4_000_000; ) buf.write(chunk, 0, r);
                in.close();
                byte[] data = buf.toByteArray();
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                int s = 1;
                while (o.outWidth / (s * 2) >= 480) s *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = s;
                b = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
            } catch (Throwable t) {
                HomeKeyService.log("watch: picture by address failed " + t.getClass().getSimpleName());
            } finally {
                if (h != null) h.disconnect();
            }
            if (b == null) return;
            synchronized (WatchHistory.class) {
                List<Item> all = list(app);
                for (Item it : all) {
                    if (!it.pkg.equals(pkg) || !it.title.equals(title)) continue;
                    String path = saveArt(app, b, pkg + "|" + title);
                    if (TextUtils.isEmpty(path)) return;
                    it.art = path;
                    it.sig = sig(b);
                    save(app, all);
                    HomeKeyService.log("watch: picture by address for «" + clip(title) + "»");
                    return;
                }
            }
        }, "watch-art").start();
    }

    /** The item's picture, ≤ 480 px wide, in the app's files («» if none). */
    private static String saveArt(Context c, Bitmap b, String key) {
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
