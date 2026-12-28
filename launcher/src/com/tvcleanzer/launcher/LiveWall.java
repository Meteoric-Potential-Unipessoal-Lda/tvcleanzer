package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.widget.FrameLayout;

import java.io.File;

/**
 * «Живые обои» (0.61+): a short video from the phone, looping without sound behind the home
 * screen, cropped to fill it. The player lets go of the video decoder whenever the home screen
 * is not on screen: many TVs have only one, and YouTube would get none.
 *   content write --uri content://com.tvcleanzer.launcher.state/wallvideo < clip.mp4
 *
 * 1.48: two ways to draw. A TextureView first (drawn with the rest of the screen); on TVs whose
 * decoder gives it no picture (a Hyundai on Android 7: the clip was there, the player «didn't
 * catch it», opened by hand it played) a SurfaceView, the video plane behind the window — kept
 * for this TV from then on.
 */
final class LiveWall extends FrameLayout {
    /** Where the phone writes it: the app's own files (Android 10+, content write). */
    static File internal(Context c) { return new File(c.getFilesDir(), "wallvideo.mp4"); }

    /** Older Android: the phone copies it into the external files dir. */
    static File legacy(Context c) {
        File e = c.getExternalFilesDir(null);
        return e == null ? null : new File(e, "wallvideo.mp4");
    }

    static File file(Context c) {
        File a = internal(c), b = legacy(c);
        if (b != null && b.isFile() && (!a.isFile() || b.lastModified() > a.lastModified())) return b;
        return a;
    }

    /** The first video (the phone's «Живые обои»); the extra ones live in walls/ (2.98). */
    static boolean primaryExists(Context c) { File f = file(c); return f.isFile() && f.length() > 0; }

    static boolean exists(Context c) { return primaryExists(c) || !extras(c).isEmpty(); }

    /** «Убрать живые обои»: the first video and every extra one. */
    static void delete(Context c) {
        //noinspection ResultOfMethodCallIgnored
        internal(c).delete();
        File b = legacy(c);
        //noinspection ResultOfMethodCallIgnored
        if (b != null) b.delete();
        clearExtras(c);
    }

    // ── 2.98: several live wallpapers taking turns (a chat wish: «много живых обоев и ротация»).
    // The phone's «Добавить ещё» writes …/wallvideomore; they turn only when the owner switches
    // «Менять по кругу» on (Prefs.liveRotate, off by default), so nobody else sees a change. ──

    /** At most this many extra videos besides the first one (each up to 150 MB). */
    static final int MAX_EXTRA = 29; // 3.18: 30 with the first one (was 10)

    static File wallsDir(Context c) {
        File d = new File(c.getFilesDir(), "walls");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** Older Android: the phone copies the extra videos into the external files dir, walls/. */
    static File legacyWallsDir(Context c) {
        File e = c.getExternalFilesDir(null);
        return e == null ? null : new File(e, "walls");
    }

    /** A new file for the next extra video (StateProvider). */
    static synchronized File newExtra(Context c) {
        File d = wallsDir(c);
        long t = System.currentTimeMillis();
        File f;
        do { f = new File(d, "w" + (t++) + ".mp4"); } while (f.exists());
        return f;
    }

    static java.util.List<File> extras(Context c) {
        java.util.List<File> out = new java.util.ArrayList<>();
        addVideos(out, wallsDir(c));
        addVideos(out, legacyWallsDir(c));
        java.util.Collections.sort(out, (a, b) -> a.getName().compareTo(b.getName()));
        return out;
    }

    private static void addVideos(java.util.List<File> out, File d) {
        if (d == null) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName().toLowerCase();
            if (f.isFile() && f.length() > 0 && (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm"))) out.add(f);
        }
    }

    /** Every video in turn order: the first one, then the extra ones. */
    static java.util.List<File> all(Context c) {
        java.util.List<File> out = new java.util.ArrayList<>();
        if (primaryExists(c)) out.add(file(c));
        out.addAll(extras(c));
        return out;
    }

    static int count(Context c) { return all(c).size(); }

    /** Keeps the newest [MAX_EXTRA] extra videos. */
    static void trimExtras(Context c) {
        java.util.List<File> ex = extras(c);
        for (int i = 0; i < ex.size() - MAX_EXTRA; i++) {
            //noinspection ResultOfMethodCallIgnored
            ex.get(i).delete();
        }
    }

    static void clearExtras(Context c) {
        for (File f : extras(c)) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** The video to play now: the turn's one when they take turns, else the first one. */
    static File current(Context c) {
        java.util.List<File> a = all(c);
        if (a.isEmpty()) return file(c);
        Prefs p = new Prefs(c);
        if (!p.liveRotate() || a.size() < 2) return a.get(0);
        int i = ((p.liveIndex() % a.size()) + a.size()) % a.size();
        return a.get(i);
    }

    private static final String PREFS = "live_wall";

    /** This TV draws the video only through a SurfaceView (learnt once). */
    static boolean surfaceMode(Context c) {
        try { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("surface", false); } catch (Throwable t) { return false; }
    }

    /** 0.86: told when the video can't play here (TCL: the photo stayed hidden behind a video
     *  that never started — the owner saw only the theme), so the photo is shown instead. */
    interface Listener { void failed(String why); }
    Listener listener;

    /** 1.48: the TextureView gave no picture: build the home again (a SurfaceView this time). */
    Runnable retry;

    private final boolean useSurface;
    private TextureView texture;
    private SurfaceView sv;
    private MediaPlayer player;
    /** 2.74: a video has played here since the launcher started: a later failure is a passing one. */
    static boolean everPlayed;
    private Surface surface;
    private final Runnable stuck = () -> fail("not ready in 10 s");
    private boolean prepared, wanted;
    private int videoW, videoH;

    LiveWall(Context c) {
        super(c);
        setFocusable(false);
        useSurface = surfaceMode(c);
        if (useSurface) {
            sv = new SurfaceView(c);
            sv.setFocusable(false);
            sv.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder h) {
                    surface = h.getSurface();
                    if (wanted) open();
                }
                @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
                @Override public void surfaceDestroyed(SurfaceHolder h) {
                    release();
                    surface = null;
                }
            });
            addView(sv, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
            HomeKeyService.log("live wallpaper: drawn through SurfaceView");
        } else {
            texture = new TextureView(c);
            texture.setFocusable(false);
            // 0.87: until a frame arrives the theme shows through, not black (TextureView is opaque
            // by default: a Hyundai on Android 7 stayed black with a video it never drew)
            texture.setOpaque(false);
            texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    surface = new Surface(st);
                    if (wanted) open();
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fit(); }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    release();
                    if (surface != null) surface.release();
                    surface = null;
                    return true;
                }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
                    if (!gotFrame) {
                        gotFrame = true;
                        newShape(); // before this very frame is drawn
                        uncoverSoon(60);
                        removeCallbacks(noPicture);
                        removeCallbacks(frostTick);
                        post(frostTick);
                    }
                }
            });
            addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        cover = new android.view.View(c);
        cover.setBackgroundColor(0xFF000000);
        cover.setAlpha(0f);
        cover.setVisibility(INVISIBLE);
        addView(cover, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    // ── 3.19: the change goes through black. On a SurfaceView the new shape and the new picture never
    // come in the same moment (the system moves the surface on its own), so the old frame was still
    // stretched for a blink («в некоторых видео переход с искажением»): nobody sees it under the cover. ──

    private final android.view.View cover;
    private boolean covered;
    private final Runnable uncover = () -> uncover(true);

    // 3.20: dark only for a moment, once the next video is ready: until then the last frame stays.
    // Black from the start of loading lasted a second or two (MiTV-AFKR0: «раньше менялось плавнее»).
    private void coverThen(final Runnable then) {
        covered = true;
        cover.animate().cancel();
        cover.setVisibility(VISIBLE);
        removeCallbacks(uncover);
        postDelayed(uncover, 12_000); // whatever happens, never black for good
        cover.animate().alpha(1f).setDuration(150).start();
        removeCallbacks(coverNext);
        coverNext = then;
        postDelayed(then, 170);
    }

    private Runnable coverNext = () -> {};

    private void uncover(boolean soft) {
        removeCallbacks(uncover);
        if (!covered) return;
        covered = false;
        cover.animate().cancel();
        if (!soft) {
            cover.setAlpha(0f);
            cover.setVisibility(INVISIBLE);
            return;
        }
        cover.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            if (!covered) cover.setVisibility(INVISIBLE);
        }).start();
    }

    /** The new video's first frame is there: a moment for the surface to take its place, then light. */
    private void uncoverSoon(long ms) {
        if (!covered) return;
        removeCallbacks(uncover);
        postDelayed(uncover, ms);
    }

    private boolean gotFrame;

    /** 3.18: the coming video's size. Until its first frame the last frame of the one before it is
     *  still on screen: fitted to the new video's shape at once, that frame was stretched for a
     *  moment at every change («искажение картинки и только потом смена на новую»). */
    private int nextW, nextH;
    private final Runnable shapeLate = this::newShape;

    private void newShape() {
        removeCallbacks(shapeLate);
        if (nextW == 0 || nextH == 0) return;
        videoW = nextW;
        videoH = nextH;
        nextW = nextH = 0;
        fit();
    }

    /** 1.67: drawn through a TextureView, so a frame can be read back for «Матовое». */
    boolean frames() { return !useSurface; }

    private Bitmap frostA, frostB;
    private boolean frostFlip;
    /** Every ~0.6 s while the video plays: a small blurred frame for the glasses over it. Two
     *  bitmaps take turns, so a glass never draws one that is being written. */
    private final Runnable frostTick = new Runnable() {
        @Override public void run() {
            if (texture == null || player == null || !prepared || !wanted || !Frost.liveWanted()) return;
            try {
                int w = Math.max(1, getWidth() / Frost.SCALE), h = Math.max(1, getHeight() / Frost.SCALE);
                Bitmap b = frostFlip ? frostA : frostB;
                if (b == null || b.getWidth() != w || b.getHeight() != h) {
                    b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    if (frostFlip) frostA = b; else frostB = b;
                }
                texture.getBitmap(b);
                Frost.blurInPlace(b);
                frostFlip = !frostFlip;
                Frost.liveFrame(b);
            } catch (Throwable t) {
                return; // this TV can't read frames back: the glass stays plain
            }
            postDelayed(this, 600);
        }
    };
    private final Runnable noPicture = () -> {
        if (!gotFrame && this.player != null && this.prepared) fail("no picture in 8 s");
    };

    /** 2.98: the next video's turn (only with «Менять по кругу» on and two videos or more). */
    private final Runnable rotateTick = new Runnable() {
        @Override public void run() {
            if (!wanted) return;
            Prefs p = new Prefs(getContext());
            if (!p.liveRotate() || count(getContext()) < 2) return;
            // 3.02: «Досматривать до конца» — the turn comes when the playing loop ends
            MediaPlayer m = player;
            if (p.liveFinish() && m != null && prepared) {
                try {
                    int dur = m.getDuration();
                    if (dur > 0) {
                        lastPos = m.getCurrentPosition();
                        waitUntil = android.os.SystemClock.uptimeMillis() + Math.min(dur + 2000L, 15 * 60_000L);
                        HomeKeyService.log("live wallpaper: turn due, waiting for the end (" + (dur - lastPos) / 1000 + " s left)");
                        removeCallbacks(rotateWait);
                        // 3.18: no new lap: the player tells when the video is over. The last
                        // 0.3 s used to be cut off while the decoder was turning round for one
                        ending = true;
                        m.setLooping(false);
                        postDelayed(rotateWait, 250);
                        return;
                    }
                } catch (Throwable ignored) {}
            }
            nextInTurn();
        }
    };

    private boolean ending; // 3.18: the turn is due, the last lap plays
    private int lastPos;
    private long waitUntil;

    /** 3.02: watches the last lap, for players that go round anyway (it wrapped) or never tell
     *  about the end; the usual way is the completion listener (3.18). */
    private final Runnable rotateWait = new Runnable() {
        @Override public void run() {
            // 3.18: the screensaver or an app took the surface away: that is not the video's end
            // (the turn moved on by itself). It is scheduled again when the video plays again.
            if (!wanted || surface == null) return;
            MediaPlayer m = player;
            boolean end = m == null || !prepared || android.os.SystemClock.uptimeMillis() > waitUntil;
            if (!end) {
                try {
                    int pos = m.getCurrentPosition();
                    end = pos + 1000 < lastPos;
                    lastPos = pos;
                } catch (Throwable t) {
                    end = true;
                }
            }
            if (end) nextInTurn(); else postDelayed(this, 250);
        }
    };

    private void nextInTurn() {
        removeCallbacks(rotateWait);
        {
            Prefs p = new Prefs(getContext());
            if (!p.liveRotate() || count(getContext()) < 2) return;
            p.setLiveIndex(p.liveIndex() + 1);
            HomeKeyService.log("live wallpaper: next in turn (" + (p.liveIndex() % count(getContext()) + 1)
                    + " of " + count(getContext()) + ")");
            reload();
        }
    };

    private void scheduleRotate() {
        removeCallbacks(rotateTick);
        removeCallbacks(rotateWait);
        Prefs p = new Prefs(getContext());
        if (!wanted || !p.liveRotate() || count(getContext()) < 2) return;
        postDelayed(rotateTick, p.liveRotateMin() * 60_000L);
    }

    /** The home screen is in front: play (opens the file again if it was let go). */
    void play() {
        wanted = true;
        listenPlayers(true);
        if (player == null) open();
        else if (prepared && !covered) { // covered: the change starts it itself in a moment
            volume(player);
            if (!player.isPlaying()) player.start();
            checkSound();
        }
    }

    // ── 3.19: music from an app goes first: while it plays, the wallpaper is silent
    // (MiTV-AFKR0: «обои со звуком выключают звук приложения»). ──

    private android.media.AudioManager am;
    private Object playCallback; // AudioManager.AudioPlaybackCallback, Android 8+
    private boolean quiet;              // 3.20: the next video opens while an app plays
    private static boolean silentFailed; // SilentVideo does not work on this TV
    private boolean musicBefore; // Android 7 and older: known only before our own player starts

    private android.media.AudioManager audio() {
        if (am == null) am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        return am;
    }

    /** Another app is playing. The list has no names, only every player that sounds now: ours is
     *  one of them while it plays (muted too), any other media player is somebody else's. */
    private boolean othersPlay() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return musicBefore;
            int n = 0;
            for (android.media.AudioPlaybackConfiguration c : audio().getActivePlaybackConfigurations()) {
                int u = c.getAudioAttributes().getUsage();
                if (u == android.media.AudioAttributes.USAGE_MEDIA || u == android.media.AudioAttributes.USAGE_UNKNOWN
                        || u == android.media.AudioAttributes.USAGE_GAME) n++;
            }
            MediaPlayer m = player;
            boolean ours = false;
            if (m != null && !(m instanceof SilentVideo)) {
                try { ours = prepared && m.isPlaying(); } catch (Throwable ignored) {}
                // 3.23: at its last frame ours says «not playing» and still stands in the list: it was
                // taken for another app, and the wallpaper lost its sound at random (MiTV-AFKR0)
                if (!ours) return busy;
            }
            return n > (ours ? 1 : 0) && audio().isMusicActive();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean busy;       // 3.23: the last sure answer of [othersPlay], given while ours played
    private long ownEnded;      // 3.23: our player with sound let go: the list keeps it for a moment more

    private final Runnable volumeSoon = () -> { if (wanted && player != null && prepared) volume(player); };
    private final Runnable volumeLate = () -> { if (wanted && player != null && prepared) volume(player); };
    /** 3.23: the app has been quiet for a while: the picture-only player gives way to the usual one. */
    private final Runnable soundBack = () -> {
        if (!wanted || covered || !(player instanceof SilentVideo) || !prepared || othersPlay()) return;
        HomeKeyService.log("live wallpaper: the app is quiet, sound again");
        busy = false;
        release();
        open();
    };

    private void listenPlayers(boolean on) {
        if (android.os.Build.VERSION.SDK_INT < 26) return;
        try {
            if (on && playCallback == null) {
                android.media.AudioManager.AudioPlaybackCallback cb = new android.media.AudioManager.AudioPlaybackCallback() {
                    @Override public void onPlaybackConfigChanged(java.util.List<android.media.AudioPlaybackConfiguration> l) {
                        removeCallbacks(volumeSoon);
                        postDelayed(volumeSoon, 300); // our own start is in the list a moment later
                    }
                };
                audio().registerAudioPlaybackCallback(cb, new android.os.Handler(android.os.Looper.getMainLooper()));
                playCallback = cb;
            } else if (!on && playCallback != null) {
                audio().unregisterAudioPlaybackCallback((android.media.AudioManager.AudioPlaybackCallback) playCallback);
                playCallback = null;
            }
        } catch (Throwable ignored) {}
    }

    /** Silent unless the owner turned the sound on (1.05); 2.29: at the level picked in the settings. */
    private void volume(MediaPlayer m) {
        busy = othersPlay();
        removeCallbacks(soundBack);
        if (m instanceof SilentVideo) {
            if (!busy && new Prefs(getContext()).liveVol() > 0) postDelayed(soundBack, 15_000); // not between two songs
            return;
        }
        level(m, busy);
    }

    /** 3.23: asked again when the list of players has settled. */
    private void checkSound() {
        removeCallbacks(volumeSoon);
        removeCallbacks(volumeLate);
        postDelayed(volumeSoon, 700);
        postDelayed(volumeLate, 3000);
    }

    private void level(MediaPlayer m, boolean mute) {
        float v = mute ? 0f : new Prefs(getContext()).liveVol() / 100f; // 2.29: 10…100 %, 25 % by default
        try { m.setVolume(v, v); } catch (Exception ignored) {}
    }

    /** The home screen is covered: give the decoder back. */
    void stop() {
        wanted = false;
        removeCallbacks(coverNext);
        uncover(false);
        listenPlayers(false);
        removeCallbacks(volumeSoon);
        removeCallbacks(volumeLate);
        removeCallbacks(soundBack);
        removeCallbacks(stuck);
        removeCallbacks(noPicture);
        removeCallbacks(frostTick);
        removeCallbacks(rotateTick);
        removeCallbacks(rotateWait);
        release();
    }

    /** A new video came from the phone. */
    void reload() {
        quiet = player != null && busy; // 3.23: what was sure while ours played
        release();
        if (wanted) open();
    }

    private void open() {
        if (surface == null || !exists(getContext())) return;
        boolean had = player != null;
        if (had) quiet = busy;
        release();
        // 3.23: right after our own player the list still holds it: nothing new can be learned then
        boolean fresh = !had && android.os.SystemClock.uptimeMillis() - ownEnded > 3000;
        if (fresh) try { musicBefore = audio().isMusicActive(); } catch (Throwable t) { musicBefore = false; }
        // 3.20: an app plays: no sound output of ours at all (SilentVideo)
        boolean others = quiet || (fresh && othersPlay());
        boolean alone = others && !silentFailed;
        busy = others;
        quiet = false;
        final MediaPlayer m = alone ? new SilentVideo() : new MediaPlayer();
        try {
            m.setDataSource(current(getContext()).getPath());
            if (useSurface) m.setDisplay(sv.getHolder());
            else m.setSurface(surface);
            m.setLooping(true);
            level(m, others);
            m.setOnPreparedListener(mp -> {
                if (player != mp) return;
                removeCallbacks(stuck);
                prepared = true;
                everPlayed = true;
                nextW = mp.getVideoWidth();
                nextH = mp.getVideoHeight();
                HomeKeyService.log("live wallpaper: playing " + nextW + "x" + nextH + (useSurface ? " (surface)" : "")
                        + (mp instanceof SilentVideo ? ", picture only: an app plays" : ""));
                boolean first = videoW == 0 || videoH == 0; // nothing old on screen
                // the same shape: one picture simply follows the other
                if (first || (nextW == videoW && nextH == videoH)) {
                    newShape();
                    begin(mp);
                } else coverThen(() -> {
                    if (player != mp) return;
                    // on a surface at once, under the cover; a TextureView at the first frame itself
                    if (useSurface) newShape(); else postDelayed(shapeLate, 1500);
                    begin(mp);
                });
            });
            m.setOnInfoListener((mp, what, extra) -> {
                if (player == mp && useSurface && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    newShape();
                    uncoverSoon(80);
                }
                return false;
            });
            // 1.66: some MediaTek players ignore setLooping and stop on the last frame (Xiaomi A2,
            // #129: the clip played once and froze): start it over by hand
            m.setOnCompletionListener(mp -> {
                if (player != mp || !wanted) return;
                if (ending) {
                    ending = false;
                    Prefs p = new Prefs(getContext());
                    if (p.liveRotate() && count(getContext()) > 1) { nextInTurn(); return; }
                }
                try { mp.setLooping(true); mp.seekTo(0); mp.start(); } catch (Exception ignored) {}
            });
            m.setOnErrorListener((mp, what, extra) -> {
                if (player == mp && mp instanceof SilentVideo) { // this TV's decoder wants the usual player
                    silentFailed = true;
                    removeCallbacks(stuck);
                    release();
                    if (wanted) open();
                    return true;
                }
                if (player == mp) fail("error " + what + "/" + extra);
                return true;
            });
            player = m;
            m.prepareAsync();
            postDelayed(stuck, 10_000);
        } catch (Exception e) {
            m.release();
            player = null;
            fail(String.valueOf(e));
        }
    }

    private void begin(MediaPlayer mp) {
        uncoverSoon(1500); // the first frame does it sooner, where the TV tells about it
        if (!wanted) return;
        try { mp.start(); } catch (Exception e) { fail(String.valueOf(e)); return; }
        checkSound();
        scheduleRotate();
        gotFrame = false;
        removeCallbacks(noPicture);
        // a SurfaceView can't tell whether it drew: no check there
        if (!useSurface) postDelayed(noPicture, 8000);
    }

    private void fail(String why) {
        removeCallbacks(stuck);
        removeCallbacks(noPicture);
        uncover(false);
        if (!useSurface && why.startsWith("no picture") && retry != null) {
            HomeKeyService.log("live wallpaper: no picture through TextureView, trying SurfaceView");
            try { getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("surface", true).commit(); } catch (Throwable ignored) {}
            release();
            retry.run();
            return;
        }
        HomeKeyService.log("live wallpaper: can't play here (" + why + ")");
        release(); // the theme background stays visible behind
        if (listener != null) listener.failed(why);
    }

    private void release() {
        MediaPlayer m = player;
        player = null;
        if (m != null && !(m instanceof SilentVideo)) ownEnded = android.os.SystemClock.uptimeMillis();
        prepared = false;
        removeCallbacks(shapeLate);
        removeCallbacks(soundBack);
        nextW = nextH = 0;
        ending = false;
        if (m != null) {
            try { m.stop(); } catch (Exception ignored) {}
            m.release();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        post(this::fit);
    }

    /** Centre crop: the video fills the screen whatever its shape. */
    private void fit() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || videoW == 0 || videoH == 0) return;
        float scale = Math.max((float) w / videoW, (float) h / videoH);
        if (useSurface) {
            // the surface a little larger than the screen, centred: the sides fall outside
            int cw = Math.round(videoW * scale), ch = Math.round(videoH * scale);
            LayoutParams lp = (LayoutParams) sv.getLayoutParams();
            if (lp.width != cw || lp.height != ch) {
                lp.width = cw;
                lp.height = ch;
                lp.gravity = Gravity.CENTER;
                sv.setLayoutParams(lp);
            }
            return;
        }
        Matrix m = new Matrix();
        m.setScale(videoW * scale / w, videoH * scale / h, w / 2f, h / 2f);
        texture.setTransform(m);
    }
}
