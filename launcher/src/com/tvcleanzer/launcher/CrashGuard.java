package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.43: a home screen that crashes as it opens must never hold the TV in a loop (the idea is from
 * couch-tv, github.com/Seagey/couch-tv, MIT, CrashGuard.kt). Written down at once, so they survive
 * the process dying: every start of the home that neither lived 20 s nor closed normally, and
 * every uncaught exception. Two within 3 minutes and the launcher stands aside for 5: the home
 * opens the TV's own home instead, and the Home-key service and HomeWatch stop pulling ours back.
 * Then it tries again by itself; a new version or new settings from the phone start afresh.
 */
final class CrashGuard {
    private CrashGuard() {}

    private static final String PREFS = "crash_guard";
    private static final long WINDOW_MS = 3 * 60_000L, ASIDE_MS = 5 * 60_000L;
    static final long SETTLE_MS = 20_000L;
    private static volatile boolean recorded;

    /** Puts the crash recorder first in line (once per process). */
    static void install(Context c) {
        final Context app = c.getApplicationContext();
        // a new version gets a fresh try
        try {
            int v = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode;
            if (prefs(app).getInt("version", 0) != v) {
                prefs(app).edit().remove("starts").remove("crashes").putInt("version", v).commit();
            }
        } catch (Throwable ignored) {}
        Thread.UncaughtExceptionHandler cur = Thread.getDefaultUncaughtExceptionHandler();
        if (cur instanceof Recorder) return;
        // 1.48: the last crash's cause, once per process, for the phone's report (a Hyundai on
        // Android 7 restarted the Home-key service twice and the report could not say why)
        try {
            String why = prefs(app).getString("why", null);
            long at = prefs(app).getLong("whyAt", 0);
            if (why != null && System.currentTimeMillis() - at < 2 * 24 * 3600_000L) {
                String when = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(at));
                HomeKeyService.log("last crash " + when + ": " + why);
            }
        } catch (Throwable ignored) {}
        Thread.setDefaultUncaughtExceptionHandler(new Recorder(app, cur));
        if (android.os.Build.VERSION.SDK_INT >= 30) new Thread(() -> lastAnr(app)).start();
        else watchMain(app);
    }

    /** 3.33: the same for Android 10 and older, which keep nothing: a TV with 794 MB froze from the start
     *  and no report could say on what (RODION, Android 7, 30.12.2026). The main thread is asked every
     *  4 s; silent for 5 more, what it is doing is written to the disk — it may never answer again. */
    private static void watchMain(final Context app) {
        try {
            SharedPreferences p = prefs(app);
            String was = p.getString("stuck", null);
            long at = p.getLong("stuckAt", 0);
            if (was != null && System.currentTimeMillis() - at < 2 * 24 * 3600_000L) {
                String when = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(at));
                HomeKeyService.log("last crash: not responding " + when + ": " + was);
            }
        } catch (Throwable ignored) {}
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final Thread main = android.os.Looper.getMainLooper().getThread();
        final java.util.concurrent.atomic.AtomicInteger beat = new java.util.concurrent.atomic.AtomicInteger();
        Thread t = new Thread(() -> {
            long told = -600_000;
            while (true) {
                try {
                    int n = beat.get();
                    h.post(beat::incrementAndGet);
                    Thread.sleep(5000);
                    // uptime stands still in the TV's sleep, and so do both threads: no false word after it
                    long now = android.os.SystemClock.uptimeMillis();
                    if (beat.get() == n && now - told > 600_000) {
                        told = now;
                        StringBuilder b = new StringBuilder();
                        int k = 0;
                        for (StackTraceElement e : main.getStackTrace()) {
                            boolean ours = e.getClassName().startsWith("com.tvcleanzer");
                            if (k >= 3 && !ours) continue;
                            b.append(k++ == 0 ? "" : " < ").append(e.getClassName().replace("com.tvcleanzer.launcher.", ""))
                                    .append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
                            if (k >= 7) break;
                        }
                        long[] m = Memory.read(app);
                        Runtime r = Runtime.getRuntime();
                        String word = b + "; free " + m[0] / 1048576 + " of " + m[1] / 1048576 + " MB, ours "
                                + (r.totalMemory() - r.freeMemory()) / 1048576 + " of " + r.maxMemory() / 1048576;
                        prefs(app).edit().putString("stuck", word).putLong("stuckAt", System.currentTimeMillis()).commit();
                        HomeKeyService.log("last crash: not responding now: " + word);
                    }
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable ignored) {
                    android.os.SystemClock.sleep(10_000);
                }
            }
        }, "tvc-stuck");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        t.start();
    }

    /** 3.30: what the main thread was doing when Android last called us «not responding» (an O90A,
     *  30.12.2026: the report had only «reason=6 (ANR)»). Android 11+ keeps the threads of that moment. */
    private static void lastAnr(Context app) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            for (android.app.ApplicationExitInfo e : am.getHistoricalProcessExitReasons(app.getPackageName(), 0, 16)) {
                if (e.getReason() != 6 || System.currentTimeMillis() - e.getTimestamp() > 24 * 3600_000L) continue;
                StringBuilder b = new StringBuilder();
                java.io.InputStream in = e.getTraceInputStream();
                if (in != null) {
                    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"))) {
                        boolean main = false;
                        int n = 0;
                        for (String l; (l = r.readLine()) != null && n < 7; ) {
                            if (l.startsWith("\"main\"")) { main = true; continue; }
                            if (!main) continue;
                            if (l.trim().isEmpty()) break;
                            String t = l.trim();
                            if (!t.startsWith("at ") && !t.startsWith("- waiting")) continue;
                            // the first three lines, then only ours
                            if (n >= 3 && !t.contains("tvcleanzer")) continue;
                            b.append(n++ == 0 ? "" : " < ").append(t.replace("at ", "").replace("com.tvcleanzer.launcher.", ""));
                        }
                    }
                }
                String when = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(e.getTimestamp()));
                HomeKeyService.log("last crash: not responding " + when + ": " + (b.length() == 0 ? "no trace" : b));
                return;
            }
        } catch (Throwable t) {
            HomeKeyService.log("guard: no trace, " + t);
        }
    }

    private static final class Recorder implements Thread.UncaughtExceptionHandler {
        private final Context app;
        private final Thread.UncaughtExceptionHandler before;
        Recorder(Context app, Thread.UncaughtExceptionHandler before) { this.app = app; this.before = before; }
        @Override public void uncaughtException(Thread t, Throwable e) {
            if (!recorded) {
                recorded = true;
                try { add(app, "crashes"); } catch (Throwable ignored) {}
                try {
                    prefs(app).edit().putString("why", cause(t, e)).putLong("whyAt", System.currentTimeMillis()).commit();
                } catch (Throwable ignored) {}
            }
            if (before != null) before.uncaughtException(t, e);
        }
    }

    /** «Thread: Exception: message @ Class.method:line < …» — the first lines that are ours. */
    static String cause(Thread t, Throwable e) {
        Throwable root = e;
        for (int i = 0; i < 5 && root.getCause() != null && root.getCause() != root; i++) root = root.getCause();
        StringBuilder sb = new StringBuilder();
        sb.append(t == null ? "?" : t.getName()).append(": ").append(root.getClass().getName());
        String m = root.getMessage();
        if (m != null) sb.append(": ").append(m.length() > 120 ? m.substring(0, 120) : m);
        int n = 0;
        for (StackTraceElement el : root.getStackTrace()) {
            boolean ours = el.getClassName().startsWith("com.tvcleanzer");
            if (n == 0 || ours) {
                sb.append(n == 0 ? " @ " : " < ").append(el.getClassName().replace("com.tvcleanzer.launcher.", ""))
                        .append('.').append(el.getMethodName()).append(':').append(el.getLineNumber());
                if (++n >= 4) break;
            }
        }
        return sb.toString().replace('\n', ' ');
    }

    /** A fresh try: a new version, or settings sent from the phone. */
    static void reset(Context c) {
        try { prefs(c).edit().remove("starts").remove("crashes").commit(); } catch (Throwable ignored) {}
    }

    /** The home starts: written down until it settles or closes normally. */
    static void started(Context c) { try { add(c, "starts"); } catch (Throwable ignored) {} }

    /** The home lived [SETTLE_MS], or closed normally: its start was a good one. */
    static void settled(Context c) {
        try { prefs(c).edit().remove("starts").apply(); } catch (Throwable ignored) {}
    }

    /** True while the launcher crashed too often lately: the TV's own home should be on screen. */
    static boolean standingAside(Context c) {
        try {
            long now = System.currentTimeMillis();
            for (String key : new String[]{"crashes", "starts"}) {
                List<Long> recent = new ArrayList<>();
                for (long t : times(prefs(c).getString(key, ""))) if (t <= now && now - t < WINDOW_MS + ASIDE_MS) recent.add(t);
                List<Long> burst = new ArrayList<>();
                for (long t : recent) {
                    int n = 0;
                    for (long u : recent) if (Math.abs(u - t) < WINDOW_MS) n++;
                    if (n >= 2) burst.add(t);
                }
                long last = 0;
                for (long t : burst) last = Math.max(last, t);
                if (burst.size() < 2 || now - last >= ASIDE_MS) continue;
                if (key.equals("starts") && !reallyCrashed(c, burst)) continue;
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static long checkedAt = -10_000, checkedLast;
    private static boolean checked;

    /**
     * 3.29: a start that did not live 20 s is not a crash when the firmware stopped us itself. A JMGO
     * projector (O90A, Grant Manukyan, 30.12.2026) does it three times in a row as it comes on, a
     * Chinese Xiaomi TV in its sleep: two such starts, and the launcher itself gave the screen to the
     * TV's own home for five minutes and let the Home key through, as if it had been crashing.
     * Android 11+ keeps why each process ended: only starts that ended badly count. Older ones do not
     * say; on the firmwares known to stop us only a written-down exception counts («crashes»).
     */
    private static synchronized boolean reallyCrashed(Context c, List<Long> starts) {
        long now = android.os.SystemClock.elapsedRealtime(), last = starts.get(starts.size() - 1);
        if (now - checkedAt < 5000 && last == checkedLast) return checked; // HomeWatch asks every 0.4 s
        boolean r = true;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                List<Long> ends = new ArrayList<>();
                List<Integer> why = new ArrayList<>();
                android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                for (android.app.ApplicationExitInfo e : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16)) {
                    ends.add(e.getTimestamp());
                    why.add(e.getReason());
                }
                r = badEnds(starts, ends, why) >= 2;
            } else {
                r = BootReceiver.hippo(c) == null && !Policy.XIAOMI_CN.equals(Policy.platform(c));
            }
        } catch (Throwable t) {
            HomeKeyService.log("guard: " + t);
        }
        if (checkedAt < 0 || checked != r || last != checkedLast) {
            HomeKeyService.log(r ? "guard: the home crashed twice lately, standing aside"
                    : "guard: the home was stopped by the TV, not a crash, going on");
        }
        checked = r;
        checkedAt = now;
        checkedLast = last;
        return r;
    }

    /** How many of [starts] ended by a fault of ours before they settled: killed by a signal (2), for
     *  memory (3), a crash (4), a native one (5), «not responding» (6), a failed start (7), too much
     *  used (9). A force stop (10), an exit of its own (1), a user stopped (11) and the rest are not. */
    static int badEnds(List<Long> starts, List<Long> ends, List<Integer> why) {
        int n = 0;
        for (long s : starts) {
            int best = -1;
            for (int i = 0; i < ends.size(); i++) {
                long d = ends.get(i) - s;
                // the first end after this start is the one of its process
                if (d >= 0 && d < SETTLE_MS + 15_000 && (best < 0 || ends.get(i) < ends.get(best))) best = i;
            }
            if (best < 0) continue;
            int w = why.get(best);
            if (w >= 2 && w <= 7 || w == 9) n++;
        }
        return n;
    }

    /** Opens the TV's own home (never ours). False when there is none to hand over to. */
    static boolean openStockHome(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            ActivityInfo pick = null;
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                ActivityInfo a = r.activityInfo;
                if (a.packageName.equals(c.getPackageName()) || HomeKeyService.settingsPkg(a.packageName)
                        || a.name.endsWith("FallbackHome")
                        || a.name.endsWith("ResolverActivity") || a.name.endsWith("RecoveryActivity")) continue;
                if (pick == null || a.packageName.contains("tvlauncher") || a.packageName.contains("launcherx")) pick = a;
            }
            if (pick == null) {
                HomeKeyService.log("guard: crashing, but no other home to hand over to");
                return false;
            }
            c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClassName(pick.packageName, pick.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            HomeKeyService.log("guard: crashed twice lately, the TV's own home (" + pick.packageName + ") for a few minutes");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    private static void add(Context c, String key) {
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        List<Long> kept = new ArrayList<>();
        // a stamp from the future was written before the clock jumped (boxes start days behind)
        for (long t : times(prefs(c).getString(key, ""))) if (t <= now && now - t < WINDOW_MS + ASIDE_MS) kept.add(t);
        kept.add(now);
        for (int i = Math.max(0, kept.size() - 6); i < kept.size(); i++) {
            if (sb.length() > 0) sb.append(',');
            sb.append(kept.get(i));
        }
        prefs(c).edit().putString(key, sb.toString()).commit();
    }

    private static List<Long> times(String s) {
        List<Long> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split(",")) {
            try { if (!p.isEmpty()) out.add(Long.parseLong(p)); } catch (NumberFormatException ignored) {}
        }
        return out;
    }
}
