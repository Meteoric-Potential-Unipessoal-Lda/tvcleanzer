package com.tvcleanzer.launcher;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * After a reboot, puts the Home-key service back if the TV dropped it (0.69).
 * TCL Smart TV Pro 55C745 (Android 11): Home and power-on worked until a reboot, then the
 * stock home stayed — the phone app turned the service back on only when it connected again.
 * Needs WRITE_SECURE_SETTINGS, granted by the phone app over ADB (pm grant); never touches a
 * service the owner switched off himself (Prefs.serviceWanted, cleared in onUnbind).
 */
public class BootReceiver extends BroadcastReceiver {
    static final String SERVICE = "com.tvcleanzer.launcher/com.tvcleanzer.launcher.HomeKeyService";
    private static final String KEY = "enabled_accessibility_services";

    private static volatile boolean busy;

    @Override
    public void onReceive(Context c, Intent i) {
        final Context app = c.getApplicationContext();
        // 1.50: also after an update (Xiaomi MSSP1: the update stopped us and the service stayed
        // down — the force stop also cancels the keeper job)
        final boolean replaced = Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction());
        HomeKeyService.log((replaced ? "updated" : "boot") + ": service " + (HomeKeyService.running != null ? "running" : "not running")
                + ", listed " + listed(app) + ", wanted " + new Prefs(app).serviceWanted() + ", can write " + canWrite(app));
        KeeperJob.schedule(app);
        // 3.38: one check at a time. After an update a SHIELD sent us four of these in a row, each was
        // held for 14 s, and the phone's own APPLY waited behind them for a minute («am broadcast»
        // timed out in the owner's report, 02.01.2027).
        if (busy) return;
        busy = true;
        final PendingResult r = goAsync();
        final boolean jmgo = hippo(app) != null;
        // Android binds accessibility services around this moment: give it a few seconds
        new Thread(() -> {
            boolean done = false;
            try {
                // up already: nothing to hold the broadcast for
                if (!jmgo && HomeKeyService.running != null) { done = true; r.finish(); }
                Thread.sleep(8000);
                // 3.30: asking hippo may take half a minute; a broadcast held that long is an «app not
                // responding». The notification listener keeps the process alive meanwhile.
                if (jmgo) r.finish();
                keep(app);
                // the service answers for the process from here: let the next broadcasts through
                final boolean up = !jmgo && !done && HomeKeyService.running != null;
                if (up) { done = true; r.finish(); }
                Thread.sleep(6000);
                if (!replaced) ownHomeAfterBoot(app);
                LanRemote.ensure(app); // 1.40
                HomeWatch.ensure(app); // 1.39
            } catch (Throwable t) {
                HomeKeyService.log("boot: " + t);
            } finally {
                busy = false;
                if (!jmgo && !done) r.finish();
            }
        }).start();
    }

    /** 1.21: a box whose firmware drops our service at every boot and opens its own home there
     *  (be311 / t950s, com.master.t972 — a system app, can't be switched off): Home already opens
     *  us (we are the HOME app), only the power-on screen was theirs. Without the service, the
     *  launcher opens itself once after boot — allowed from the background with «draw over other
     *  apps», which the phone grants. */
    static void ownHomeAfterBoot(Context c) {
        try {
            if (HomeKeyService.running != null) return; // the service does it, and better
            boolean ours = HomeWatch.isHomeApp(c); // 1.77: the HOME role counts too (Yandex TV)
            if (!ours) { HomeKeyService.log("boot: not the HOME app, own home left"); return; }
            if (android.os.Build.VERSION.SDK_INT >= 29 && !Mouse.canOverlay(c)) {
                HomeKeyService.log("boot: service down, no overlay permission to open our home");
                return;
            }
            HomeKeyService.log("boot: service down, opening our home");
            c.startActivity(new Intent(c, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            HomeKeyService.log("boot: " + t);
        }
    }

    static boolean canWrite(Context c) {
        return c.checkCallingOrSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    static boolean listed(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), KEY);
        if (s == null) return false;
        for (String p : s.split(":")) if (ours(p)) return true;
        return false;
    }

    static boolean ours(String p) {
        return p.equals(SERVICE) || p.equals("com.tvcleanzer.launcher/.HomeKeyService");
    }

    /** The service should run and does not: listed back (or off and on, when listed but not
     *  started — a TCL Google TV kept it «enabled» but never bound it). */
    static synchronized void keep(Context c) {
        if (HomeKeyService.running != null) { HomeKeyService.log("boot: service up"); return; }
        // put back a moment ago, still starting: «off and on» would only throw it out again
        if (android.os.SystemClock.elapsedRealtime() - putAt < 8000) return;
        if (!new Prefs(c).serviceWanted()) { HomeKeyService.log("boot: the owner switched it off, left"); return; }
        if (!canWrite(c)) { HomeKeyService.log("boot: service down, no WRITE_SECURE_SETTINGS"); return; }
        // 3.27: a JMGO projector lets nobody but its own «hippo» change the list, and hippo stops us too
        final String hippo = hippo(c);
        if (hippo != null) {
            HomeKeyService.log("boot: service down, asking " + hippo + (listed(c) ? " (listed, not started)" : ""));
            if (viaHippo(c, hippo)) return;
            HomeKeyService.log("boot: " + hippo + " did not list us, the usual way");
        }
        final ContentResolver cr = c.getContentResolver();
        String cur = Settings.Secure.getString(cr, KEY);
        cur = cur == null || cur.equals("null") ? "" : cur;
        final String without = strip(cur);
        if (!without.equals(cur)) {
            HomeKeyService.log("boot: listed but not running, off and on");
            Settings.Secure.putString(cr, KEY, without);
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
            on(cr, without);
        } else {
            HomeKeyService.log("boot: the TV dropped the service, put back");
            on(cr, without);
        }
    }

    private static volatile long putAt = -8000;

    /** 3.27: the service of a JMGO projector that owns the list of accessibility services, or null. */
    static String hippo(Context c) {
        for (String p : new String[]{"com.jmgo.hippo", "com.sparkle.hippo"}) {
            try {
                c.getPackageManager().getPackageInfo(p, 0);
                return p;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /**
     * 3.30: on, and if Android lists the service without starting it, a real «off» and on again.
     * A force stop takes us off the list and leaves the service among Android's «crashed» ones, and
     * Android forgets those only when it sees a listed service switched off. «Off» asked for a
     * service that is not listed changes nothing, so the «on» after it listed us and never started
     * us: on an O90A Home went to the TV's own home until a reboot (Grant Manukyan, 30.12.2026).
     * True when the service runs or was listed; false: hippo did not list us at all.
     */
    private static boolean viaHippo(Context c, String hippo) {
        boolean wasListed = false;
        for (int round = 1; round <= 3; round++) {
            if (HomeKeyService.running != null) return true;
            if (listed(c)) {
                ask(c, hippo, false);
                for (int i = 0; i < 10 && listed(c); i++) pause(500);
                pause(1000); // Android looks at the list a moment later
            }
            if (HomeKeyService.running != null) return true;
            putAt = android.os.SystemClock.elapsedRealtime();
            ask(c, hippo, true);
            // it takes its time (O90A: not there after 1.5 s, there after 10)
            for (int i = 0; i < 16 && HomeKeyService.running == null && !listed(c); i++) pause(500);
            if (HomeKeyService.running == null && !listed(c)) return wasListed;
            wasListed = true;
            for (int i = 0; i < 8 && HomeKeyService.running == null; i++) pause(500);
            HomeKeyService.log("boot: " + hippo + " listed us, " + (HomeKeyService.running != null ? "started" : "not started")
                    + " (try " + round + ")");
        }
        putAt = android.os.SystemClock.elapsedRealtime();
        return true;
    }

    private static void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    /** JMGO's own request («compontentNameStr» is spelled so there). Seen at work on an O90A,
     *  Android 11 (Grant Manukyan, 29.12.2026): a plain write was thrown out, this one listed us.
     *  «Off» then «on»: a service that is listed and not bound is bound again only that way. */
    private static void ask(Context c, String hippo, boolean on) {
        try {
            c.sendBroadcast(new Intent("action.jmgo.request.accessibility.service").setPackage(hippo)
                    .putExtra("compontentNameStr", SERVICE).putExtra("enabled", on));
        } catch (Throwable t) {
            HomeKeyService.log("boot: " + hippo + ": " + t);
        }
    }

    private static void on(ContentResolver cr, String others) {
        putAt = android.os.SystemClock.elapsedRealtime();
        try {
            // 3.01: services listed while accessibility as a whole was off were not running; turning
            // it on for ours woke them too — a screen reader then spoke the volume («иногда идёт
            // озвучка регулировки громкости»). They stay off, as they were.
            if (!others.isEmpty() && Settings.Secure.getInt(cr, "accessibility_enabled", 0) != 1) {
                HomeKeyService.log("boot: accessibility was off, left out " + others);
                others = "";
            }
            Settings.Secure.putString(cr, KEY, others.isEmpty() ? SERVICE : others + ":" + SERVICE);
            Settings.Secure.putInt(cr, "accessibility_enabled", 1);
        } catch (Throwable t) {
            HomeKeyService.log("boot: " + t);
        }
    }

    /** The setting without our service (other services the TV has stay). */
    private static String strip(String s) {
        StringBuilder b = new StringBuilder();
        for (String p : s.split(":")) {
            // 1.06: the short spelling too («…launcher/.HomeKeyService», as the TV's own settings
            // write it) — left in, «off and on» never switched it off (a TCL: enabled, never bound)
            if (p.isEmpty() || ours(p)) continue;
            if (b.length() > 0) b.append(':');
            b.append(p);
        }
        return b.toString();
    }
}
