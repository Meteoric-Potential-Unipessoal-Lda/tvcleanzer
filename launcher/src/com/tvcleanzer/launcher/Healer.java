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
        soon(c, BootReceiver.listed(c) ? 8000 : 1500, "started by the notification listener");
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
