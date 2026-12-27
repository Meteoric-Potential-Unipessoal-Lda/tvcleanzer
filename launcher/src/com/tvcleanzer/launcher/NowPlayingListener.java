package com.tvcleanzer.launcher;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.46: only the key to the TV's media sessions for «Сейчас играет» (NowPlaying). Android lets an
 * app see what plays only through an allowed notification listener; the phone allows it over ADB
 * when the owner switches the card on (cmd notification allow_listener) and takes it back when
 * it is switched off. Notifications themselves are never read.
 *
 * 2.30: while allowed, it also follows the players for «Продолжить просмотр» (WatchHistory): the
 * item is kept when it pauses, stops, ends or changes.
 */
public class NowPlayingListener extends NotificationListenerService {
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 2.50: the recording (JSON, the picture's JPEG, its fingerprint) off the main thread — a
     *  tester's TCL (2 GB) hung after much switching between videos. One thread, in order. */
    private static Handler work;

    private static synchronized Handler work() {
        if (work == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("watch", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            t.start();
            work = new Handler(t.getLooper());
        }
        return work;
    }

    private void record(final MediaController ctl, final String why) {
        final android.content.Context c = getApplicationContext();
        work().post(() -> WatchHistory.record(c, ctl, why));
    }
    private MediaSessionManager msm;
    private MediaSessionManager.OnActiveSessionsChangedListener changed;
    private final Map<MediaSession_Token, Watched> watched = new HashMap<>();
    /** 2.37: Android has the listener connected now (HomeActivity asks it back when not). */
    static volatile boolean connected;

    /** A session's token as a map key. */
    private static final class MediaSession_Token {
        final android.media.session.MediaSession.Token t;
        MediaSession_Token(android.media.session.MediaSession.Token t) { this.t = t; }
        @Override public boolean equals(Object o) { return o instanceof MediaSession_Token && ((MediaSession_Token) o).t.equals(t); }
        @Override public int hashCode() { return t.hashCode(); }
    }

    /** One player followed: its last item is recorded on pause / stop / a new item. */
    private final class Watched extends MediaController.Callback {
        final MediaController ctl;
        int lastState = -1;
        String lastTitle;
        long lastSaved, lastSig;
        android.graphics.Bitmap lastPic;

        Watched(MediaController ctl) {
            this.ctl = ctl;
            lastTitle = title(ctl.getMetadata());
            lastSig = WatchHistory.sig(WatchHistory.artOf(ctl.getMetadata()));
            PlaybackState s = ctl.getPlaybackState();
            lastState = s == null ? -1 : s.getState();
        }

        @Override public void onPlaybackStateChanged(PlaybackState s) {
            int st = s == null ? -1 : s.getState();
            if (st == PlaybackState.STATE_PLAYING) toPlace(ctl, s);
            if (st != lastState && (st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_STOPPED)) {
                record(ctl, "paused");
                lastSaved = System.currentTimeMillis();
            } else if (st == PlaybackState.STATE_PLAYING && System.currentTimeMillis() - lastSaved > 60_000) {
                // now and then while it plays: a TV switched off mid-film still keeps the place
                record(ctl, "playing");
                lastSaved = System.currentTimeMillis();
            }
            lastState = st;
        }

        @Override public void onMetadataChanged(MediaMetadata m) {
            String t = title(m);
            // 2.50: the fingerprint only for a picture not seen yet (players send metadata often)
            android.graphics.Bitmap pic = WatchHistory.artOf(m);
            long sig = pic == lastPic ? lastSig : WatchHistory.sig(pic);
            lastPic = pic;
            if (t != null && !t.equals(lastTitle)) {
                lastTitle = t;
                lastSig = sig;
                toPlace(ctl, ctl.getPlaybackState());
                record(ctl, "new item");
                lastSaved = System.currentTimeMillis();
            } else if (t != null && sig != 0 && sig != lastSig) {
                // 2.35: the same item, its own picture came a moment after the title
                lastSig = sig;
                record(ctl, "new picture");
                lastSaved = System.currentTimeMillis();
            }
        }

        @Override public void onSessionDestroyed() {
            main.post(() -> watched.remove(new MediaSession_Token(ctl.getSessionToken())));
        }
    }

    /** 2.42: a card was opened for this item: on to where it was left, if it starts earlier. */
    private static void toPlace(MediaController ctl, PlaybackState s) {
        try {
            long want = WatchHistory.placeFor(ctl);
            if (want <= 0) return;
            long now = s == null ? 0 : s.getPosition();
            if (now >= want - 20_000) {
                // 2.45: done only when it plays there — a paused session left from before could say
                // so while the film itself then starts from 0 (Wink)
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                    WatchHistory.placeDone();
                    HomeKeyService.log("watch: " + ctl.getPackageName() + " plays at its place already (" + now / 1000 + " s)");
                }
                return;
            }
            long to = Math.max(0, want - 3_000); // a few seconds back: the thread is easy to pick up
            ctl.getTransportControls().seekTo(to);
            WatchHistory.placeDone();
            HomeKeyService.log("watch: " + ctl.getPackageName() + " moved to " + to / 1000 + " s"
                    + (s != null && (s.getActions() & PlaybackState.ACTION_SEEK_TO) == 0 ? " (it does not say it can)" : ""));
        } catch (Throwable t) {
            HomeKeyService.log("watch: move to the place failed " + t);
        }
    }

    /** 2.48: the player's session that still holds this item (paused in the background), or null. */
    static MediaController live(android.content.Context c, String pkg, String title, boolean anyTitle) {
        try {
            MediaSessionManager m = (MediaSessionManager) c.getSystemService(MEDIA_SESSION_SERVICE);
            List<MediaController> list = m.getActiveSessions(new ComponentName(c, NowPlayingListener.class));
            for (MediaController ctl : list) {
                if (!pkg.equals(ctl.getPackageName())) continue;
                String t = title(ctl.getMetadata());
                if (anyTitle || title.equals(t)) return ctl;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String title(MediaMetadata m) {
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        return t == null ? null : t.toString();
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        Healer.revived(getApplicationContext()); // 3.22
        try {
            msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            ComponentName me = new ComponentName(this, NowPlayingListener.class);
            changed = list -> main.post(() -> follow(list));
            msm.addOnActiveSessionsChangedListener(changed, me, main);
            follow(msm.getActiveSessions(me));
            HomeKeyService.log("watch: following the players");
        } catch (Throwable t) {
            HomeKeyService.log("watch: cannot follow the players " + t);
        }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        stopFollowing();
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        connected = false;
        stopFollowing();
        super.onDestroy();
    }

    private void stopFollowing() {
        try { if (msm != null && changed != null) msm.removeOnActiveSessionsChangedListener(changed); } catch (Throwable ignored) {}
        changed = null;
        for (Watched w : watched.values()) {
            try { w.ctl.unregisterCallback(w); } catch (Throwable ignored) {}
        }
        watched.clear();
    }

    private void follow(List<MediaController> list) {
        if (list == null) return;
        for (MediaController c : list) {
            if (getPackageName().equals(c.getPackageName())) continue;
            MediaSession_Token k = new MediaSession_Token(c.getSessionToken());
            if (watched.containsKey(k)) continue;
            Watched w = new Watched(c);
            try {
                c.registerCallback(w, main);
                watched.put(k, w);
                // 2.42: a session that came up already playing the card's item
                toPlace(c, c.getPlaybackState());
            } catch (Throwable ignored) {}
        }
    }
}
