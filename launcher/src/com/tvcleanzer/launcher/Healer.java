package com.tvcleanzer.launcher;

import android.content.Context;
import android.os.SystemClock;

/**
 * 3.16: the Home-key service brought back at once when the TV itself switches it off.
 * Known: a Chinese MiTV-MFTR0 and Yandex TV drop it in the sleep. BootReceiver.keep() was there, only
 * nothing called it before the keeper job, up to 15 minutes later. It can't help where the firmware
 * force-stops the whole app (MiTV-MFFU0 «finch»: «stopped true»): then none of our code runs.
 *
 * Never a tug of war: a TV that throws the service out again within a minute, three times, is left
 * alone until it wakes up next (the keeper job goes on as before).
 */
final class Healer {
    private Healer() {}

    private static final int FIGHTS = 3;
    private static final long SHORT_LIFE_MS = 60_000, WAKE_MS = 60_000;
    private static final long BURST_MS = 3000;
    private static int fights;
    private static boolean pending;
    private static long wokeAt = -WAKE_MS, putAt = -WAKE_MS;

    /** The service was unbound, not by the owner; it had run for [lived] ms. */
    static synchronized void dropped(Context c, long lived) {
        fights = lived < SHORT_LIFE_MS ? fights + 1 : 0;
        soon(c, 3000, "dropped after " + lived / 1000 + " s");
    }

    /** The screen came on. */
    static synchronized void woke(Context c) {
        wokeAt = SystemClock.elapsedRealtime();
        fights = 0;
        if (HomeKeyService.running == null) soon(c, 700, "the TV woke up without the service");
    }

    /**
     * 3.22: Android has just started us through the notification listener. A Chinese Xiaomi TV
     * (MiTV-MFFU0, Денис Стародубцев; MiTV-MFTR0 in aerial-tv#2072) force-stops every third-party
     * app when it is switched off from the menu on the screen, whatever its own settings say, and
     * the Home-key service leaves the TV's list. Android binds an allowed listener again by itself,
     * and that is the one way back into a stopped app: the service is put back from here.
     */
    static void revived(Context c) {
        if (HomeKeyService.running != null) return;
        // 3.27: a JMGO projector has just stopped us on the way to its own home: ours goes over it
        // first, the service is put back after that
        final boolean jmgo = BootReceiver.hippo(c) != null;
        // 3.28: it stops us in bursts, three times within 3 s (its hippo, the system, its settings), and each
        // time we are started anew: only the start that outlives the burst opens our home, and only
        // that one is counted. Counting them all, five stops in half a minute (O90A, 30.12.2026, 02:44)
        // would have left its home on the screen for two minutes.
        if (jmgo) {
            HomeKeyService.log("heal: started by the notification listener after a stop, waiting for the last one");
            final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                try {
                    if (HomeKeyService.running == null && mayReturn(app)) HomeWatch.returnNow(app);
                } catch (Throwable t) {
                    HomeKeyService.log("heal: " + t);
                }
            }, BURST_MS);
        }
        soon(c, jmgo ? BURST_MS + 500 : BootReceiver.listed(c) ? 8000 : 1500, "started by the notification listener");
    }

    /** 3.27: never a tug of war. The process dies each time, so the count is kept on the disk: after
     *  four returns within a minute the projector keeps its own home for two minutes. */
    private static boolean mayReturn(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("healer", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now < sp.getLong("restUntil", 0) && sp.getLong("restUntil", 0) - now <= 120_000) return false;
        StringBuilder keep = new StringBuilder();
        int n = 0;
        for (String s : sp.getString("returns", "").split(",")) {
            try {
                long t = Long.parseLong(s);
                if (now - t >= 0 && now - t < 60_000) { keep.append(t).append(','); n++; }
            } catch (NumberFormatException ignored) {}
        }
        if (n >= 4) {
            HomeKeyService.log("heal: stopped " + n + " times in a minute, the TV's own home is left for two minutes");
            sp.edit().putLong("restUntil", now + 120_000).putString("returns", "").commit();
            return false;
        }
        sp.edit().putString("returns", keep.append(now).toString()).commit();
        return true;
    }

    /** The TV's list of accessibility services changed. */
    static void changed(Context c) {
        if (HomeKeyService.running == null && !BootReceiver.listed(c)) soon(c, 3000, "off the TV's list");
    }

    /** The TV woke up a moment ago: what came up meanwhile was seen by nobody. */
    static synchronized boolean justWoke() {
        return SystemClock.elapsedRealtime() - wokeAt < WAKE_MS;
    }

    /** The service is back by our doing, a moment ago. */
    static synchronized boolean justPut() {
        return SystemClock.elapsedRealtime() - putAt < 10_000;
    }

    private static synchronized void soon(final Context c, final long delay, final String why) {
        if (pending) return;
        if (fights >= FIGHTS) {
            HomeKeyService.log("heal: the TV keeps throwing the service out, left until it wakes up");
            return;
        }
        pending = true;
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        new Thread(() -> {
            try {
                Thread.sleep(delay);
                synchronized (Healer.class) { pending = false; }
                if (HomeKeyService.running != null || !new Prefs(app).serviceWanted()) return;
                HomeKeyService.log("heal: " + why);
                synchronized (Healer.class) { putAt = SystemClock.elapsedRealtime(); }
                BootReceiver.keep(app);
            } catch (Throwable t) {
                synchronized (Healer.class) { pending = false; }
                HomeKeyService.log("heal: " + t);
            }
        }).start();
    }
}
