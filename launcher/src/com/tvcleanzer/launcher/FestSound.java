package com.tvcleanzer.launcher;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;

/**
 * 2.81 «Звук оформления» (Sergey, 20.12.2026: «камин… и звук потрескивания», «салют со звуком»,
 * «сияние со звуком ветра»): a look may have a quiet sound that goes round and round (a fire, the
 * wind, the sea) and fireworks may bang. Off until the owner turns it on, and only while the home
 * screen is on the screen: the back {@link FestView} starts and stops it with its own drawing.
 * The sounds were made for the launcher (res/raw/fx_*.ogg), nobody's recordings.
 */
final class FestSound {
    private static MediaPlayer loop;
    private static SoundPool pool;
    private static final int[] pops = new int[3];
    private static boolean on;
    private static float vol = 1f;

    static synchronized void start(Context c, Fest f, boolean enabled) {
        stop();
        if (!enabled || f == null || c == null) return;
        Context app = c.getApplicationContext();
        vol = new Prefs(app).festVol() / 100f;
        try {
            if (!f.sound.isEmpty()) {
                int id = app.getResources().getIdentifier(f.sound, "raw", app.getPackageName());
                if (id != 0) {
                    loop = MediaPlayer.create(app, id);
                    if (loop != null) {
                        loop.setLooping(true);
                        float v = Math.min(1f, f.volume * vol);
                        loop.setVolume(v, v);
                        loop.start();
                    }
                }
            }
            if (f.pops) {
                pool = new SoundPool(4, AudioManager.STREAM_MUSIC, 0);
                for (int i = 0; i < 3; i++) {
                    int id = app.getResources().getIdentifier("fx_pop" + (i + 1), "raw", app.getPackageName());
                    pops[i] = id == 0 ? 0 : pool.load(app, id, 1);
                }
            }
            on = true;
        } catch (Throwable t) {
            HomeKeyService.log("look sound: " + t);
            stop();
        }
    }

    static synchronized void stop() {
        on = false;
        try { if (loop != null) { loop.stop(); loop.release(); } } catch (Throwable ignored) {}
        loop = null;
        try { if (pool != null) pool.release(); } catch (Throwable ignored) {}
        pool = null;
    }

    /** A shell burst: 0 a small one, 1 a middle one, 2 a giant. A far one sounds a little lower. */
    static synchronized void pop(int kind, float rate) {
        if (!on || pool == null || kind < 0 || kind > 2 || pops[kind] == 0) return;
        float v = Math.min(1f, (kind == 0 ? 0.35f : kind == 1 ? 0.6f : 0.9f) * vol);
        try { pool.play(pops[kind], v, v, 1, 0, Math.max(0.7f, Math.min(1.4f, rate))); } catch (Throwable ignored) {}
    }
}
