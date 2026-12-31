package com.tvcleanzer.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.39: the way back to our home on a box that switches every accessibility service off a
 * second after it starts (be311 / t950s with com.master.t972, a system app: its Home button
 * opens its own screen by name, so being the HOME app is not enough). Without the Home-key
 * service, this watches which screen comes to the front (Android's usage events, the access the
 * phone grants over ADB) and, when the box's own home comes up, opens ours over it — allowed
 * from the background with «draw over other apps», which the phone grants too.
 *
 * It only acts while the Home-key service is not running (it waits while it is). A box
 * that fights back (its home again and again) gets a minute's pause, so the two never flicker.
 */
public class HomeWatch extends Service {
    // 1.79: 400 (was 700) — the stock home is seen sooner, the picture of ours goes up sooner
    private static final long TICK_MS = 400;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Set<String> homeClasses = new HashSet<>();
    private final Set<String> homePkgs = new HashSet<>();
    private final Set<String> skipped = new HashSet<>();
    private long since;
    private static final long BOOT_LOOKBACK_MS = 180_000;
    private long pausedUntil;
    private final long[] recent = new long[4];
    private int ri;
    static volatile boolean on;
    private static volatile HomeWatch self;

    /** Starts the watch where it is needed and can work; safe to call often. */
    static void ensure(Context c) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return; // no such boxes seen; keeps it simple
            // 1.82: on a Xiaomi with its own HOME the watch starts while the service still runs and
            // waits (see tick): the service is dropped in the TV's sleep, when nothing could start it
            if (HomeKeyService.running != null && !xiaomiStockHome(c)) return;
            if (on) return;
            // 1.77: say why the watch stays off (Yandex TV, Yandex services 3.375.6: the Home-key
            // service thrown out in seconds, and no «watch:» line at all in the report)
            String why = !Mouse.canOverlay(c) ? "no overlay permission"
                    : !usageAllowed(c) ? "no usage access"
                    : !isHomeApp(c) && !xiaomiStockHome(c) ? "not the HOME app"
                    : stockHomes(c, null, null).isEmpty() ? "no other home" : null;
            if (why != null) {
                if (!why.equals(lastWhy)) HomeKeyService.log("watch: off, " + why);
                lastWhy = why;
                return;
            }
            lastWhy = null;
            c.startForegroundService(new Intent(c, HomeWatch.class));
        } catch (Throwable t) {
            HomeKeyService.log("watch: " + t);
        }
    }

    /** 3.27: started right after the firmware stopped us: looks a few seconds back, so the stock
     *  home that came up meanwhile is seen and ours is opened over it. */
    static void returnNow(Context c) {
        lookBackMs = 15_000;
        ensure(c);
    }

    private static volatile long lookBackMs = 2000;
    private static String lastWhy;

    /** 1.82: a Xiaomi whose firmware keeps HOME on its own screen (Chinese MiTV-MFTR0, Android 11:
     *  HOME allow-list, our launcher never the HOME app). Off and on from the remote is a sleep
     *  there: the TV woke on PatchWall with the Home-key service dropped, and only a full reboot
     *  brought ours (an owner: «если просто включить-выключить слетает, reboot — нормально»).
     *  The watch opens ours over it, as on the boxes it was made for. */
    static boolean xiaomiStockHome(Context c) {
        if (!Prefs.xiaomi()) return false;
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = c.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            String pkg = ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : "";
            return pkg.startsWith("com.mitv.") || pkg.startsWith("com.xiaomi.");
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean usageAllowed(Context c) {
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            return mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isHomeApp(Context c) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = c.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        String pkg = ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : null;
        if (c.getPackageName().equals(pkg)) return true;
        // 1.77: Yandex / Sber homes only — the HOME role counts too. Yandex TV (services 3.375.6):
        // the role was ours («cmd shortcut get-default-launcher») while the lookup gave Yandex's
        // home. Not on Google TV: there launcherx also shows HDMI, the watch must stay out.
        if (pkg != null && HomeKeyService.FEATURE_HOMES.contains(pkg) && android.os.Build.VERSION.SDK_INT >= 29) {
            try {
                android.app.role.RoleManager rm = c.getSystemService(android.app.role.RoleManager.class);
                return rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME);
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /** The other home screens on the TV (packages), filling [classes] with their activities. */
    static Set<String> stockHomes(Context c, Set<String> pkgs, Set<String> classes) {
        Set<String> out = pkgs != null ? pkgs : new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            List<ResolveInfo> list = c.getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo r : list) {
                String p = r.activityInfo.packageName;
                if (p.equals(c.getPackageName()) || p.equals("android") || p.equals("com.android.settings")
                        || p.equals("com.android.tv.settings") || HomeKeyService.APP_HOMES.contains(p)) continue;
                out.add(p);
                if (classes != null) {
                    classes.add(r.activityInfo.name);
                    if (r.activityInfo.targetActivity != null) classes.add(r.activityInfo.targetActivity);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        on = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("watch", "Home", NotificationManager.IMPORTANCE_MIN));
            Notification n = new Notification.Builder(this, "watch")
                    .setSmallIcon(getApplicationInfo().icon)
                    .setContentTitle("TVCleanzer")
                    .setOngoing(true)
                    .build();
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startForeground(7102, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(7102, n);
            }
        } catch (Throwable t) {
            HomeKeyService.log("watch: no foreground: " + t);
        }
        stockHomes(this, homePkgs, homeClasses);
        self = this;
        // 2.60: just after the TV came on, look back to the boot. A TUVIO with 904 MB (Yandex TV):
        // the system killed us for memory a second after the start, its own home came up meanwhile,
        // and the restarted watch, looking 2 s back, never saw it: the stock home stayed until Home
        // was pressed. Only in the first minutes: later the stock home may be the owner's own choice.
        long up = android.os.SystemClock.elapsedRealtime();
        boolean fresh = up < BOOT_LOOKBACK_MS;
        since = System.currentTimeMillis() - (fresh ? up : lookBackMs);
        lookBackMs = 2000;
        HomeKeyService.log("watch: on, homes " + homeClasses + (fresh ? ", looking back to the boot (" + up / 1000 + " s)" : ""));
        h.post(tick);
        // 1.85: «При включении ТВ» where the Home-key service is not there to do it. Yandex TV
        // throws that service out, and a Dexp (Yandex, Android 9) set to start with HDMI woke up
        // on the home screen every time.
        screenOn = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                screenOnTs = System.currentTimeMillis();
                if (HomeKeyService.running != null) return; // it opens the autostart itself
                Healer.woke(c);
                Prefs p = new Prefs(HomeWatch.this);
                final String auto = p.autostart();
                if (p.homeAlways()) { // 3.33, see HomeKeyService.alwaysHome
                    final long from = SystemClock.uptimeMillis();
                    for (final long d : new long[]{2500, 6000}) {
                        h.postDelayed(() -> {
                            if (HomeKeyService.running != null || Memory.openedAt > from) return;
                            String top = HomeActivity.lastForeground(HomeWatch.this);
                            if (getPackageName().equals(top)) return;
                            HomeKeyService.log("watch: the TV woke up on " + top + ", «always our home»: opening it");
                            openOurs();
                        }, d);
                    }
                    return;
                }
                if (auto.isEmpty() || p.kids()) return;
                h.postDelayed(() -> {
                    if (HomeKeyService.running != null && !Healer.justPut()) return;
                    boolean ok = HomeActivity.openAutostart(HomeWatch.this, auto);
                    HomeKeyService.log("watch: the TV woke up, autostart " + auto + (ok ? "" : " — not opened"));
                }, 2500);
            }
        };
        try { registerReceiver(screenOn, new android.content.IntentFilter(Intent.ACTION_SCREEN_ON)); } catch (Throwable ignored) {}
        services = new android.database.ContentObserver(h) {
            @Override public void onChange(boolean self) { Healer.changed(HomeWatch.this); }
        };
        try {
            getContentResolver().registerContentObserver(android.provider.Settings.Secure.getUriFor(
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, services);
        } catch (Throwable ignored) {}
        // 2.62: Android tells every app that the remote's Home key was pressed («homekey»). With
        // it the watch can tell Home from the other ways the stock home comes up: on a Yandex TV
        // (magritte, Дмитрий Хижов) Alice shows the videos she found inside Yandex's home screen,
        // with no screen of her own among the usage events, and ours covered them in a second.
        homeKey = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (!"homekey".equals(i.getStringExtra("reason"))) return;
                homeKeyTs = System.currentTimeMillis();
                if (!homeKeySeen) HomeKeyService.log("watch: the Home key is seen here");
                homeKeySeen = true;
                // Home on a stock home we had left alone: no new screen comes up, so nothing
                // would bring ours — opened from here
                if (leftNoKey != null && HomeKeyService.running == null) {
                    HomeKeyService.log("watch: Home on " + leftNoKey + " (left before), opening ours");
                    leftNoKey = null;
                    showCover();
                    openOurs();
                    openedAt = SystemClock.elapsedRealtime();
                    h.removeCallbacks(again);
                    h.postDelayed(again, 5100);
                    h.postDelayed(again, 6600);
                }
            }
        };
        // 3.22: Android 14 wants to be told who may send it (MiTV-MFFU0: «One of RECEIVER_EXPORTED or
        // RECEIVER_NOT_EXPORTED should be specified»); the system's own broadcast comes through all the same
        try {
            android.content.IntentFilter hf = new android.content.IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(homeKey, hf, 4 /* RECEIVER_NOT_EXPORTED */);
            else registerReceiver(homeKey, hf);
        } catch (Throwable t) {
            HomeKeyService.log("watch: no Home key receiver: " + t);
        }
    }
    private android.content.BroadcastReceiver screenOn;
    private android.database.ContentObserver services;
    private android.content.BroadcastReceiver homeKey;
    /** 2.62: when the remote's Home key was last pressed (wall clock, as the usage events), whether
     *  this TV reports it at all, and the stock home left alone because it came up without it. */
    private long homeKeyTs, screenOnTs;
    private boolean homeKeySeen;
    private String leftNoKey;
    private static final long HOME_KEY_GAP_MS = 3000;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            // the Home-key service up (on that box only for a second or two): it does the job, the
            // watch waits and stays, so it is there again when the box switches the service off
            if (HomeKeyService.running != null) {
                h.postDelayed(this, TICK_MS * 3);
                return;
            }
            try {
                check();
            } catch (Throwable t) {
                HomeKeyService.log("watch: " + t);
            }
            h.postDelayed(this, TICK_MS);
        }
    };

    /** 2.59: the screen before the last one, and when the TV's voice assistant was last in front. */
    private String beforePkg, beforeCls;
    private long beforeTs, voiceTs;
    private static final long VOICE_GAP_MS = 12_000;

    private void check() {
        if (CrashGuard.standingAside(this)) return; // 1.43: the TV's own home for a few minutes
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        UsageEvents ev = usm.queryEvents(since, now);
        UsageEvents.Event e = new UsageEvents.Event();
        String lastPkg = null, lastCls = null;
        long lastTs = since;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                // 2.59: what was on screen before (for the report), and the TV's own assistant
                if (lastPkg != null) { beforePkg = lastPkg; beforeCls = lastCls; beforeTs = lastTs; }
                lastPkg = e.getPackageName();
                lastCls = e.getClassName();
                lastTs = e.getTimeStamp();
                if (HomeKeyService.VOICE_UIS.contains(lastPkg)) voiceTs = lastTs;
            }
        }
        if (lastPkg == null) return;
        since = lastTs + 1;
        frontPkg = lastPkg;
        if (!homePkgs.contains(lastPkg)) { leftNoKey = null; return; }
        // 1.84: the owner opened the TV's own home from our launcher, or an input (Руслан, Yandex
        // TV: «вернуться на главную Яндекса» froze under our picture, and the PlayStation on HDMI —
        // shown by Yandex's home — was covered by ours). The Home-key service has both rules; the
        // watch had neither.
        if (lastPkg.equals(HomeKeyService.allowedStockPkg)) {
            if (!lastPkg.equals(leftFor)) HomeKeyService.log("watch: " + lastPkg + " opened from us, left");
            leftFor = lastPkg;
            return;
        }
        leftFor = null;
        if (SystemClock.uptimeMillis() < HomeKeyService.quietUntil) {
            HomeKeyService.log("watch: " + lastPkg + " came up after an input was opened from us, left");
            return;
        }
        if (lastCls != null && (!homeClasses.isEmpty() && !homeClasses.contains(lastCls)
                || HomeKeyService.settingsPkg(lastPkg) && !HomeKeyService.settingsHome(lastCls))) {
            // its settings, search etc.: left alone; named once, to learn the home's other screens
            if (skipped.add(lastCls)) HomeKeyService.log("watch: " + lastPkg + "/" + lastCls + " is not its home screen, left");
            return;
        }
        // 2.59: the stock home right after the TV's voice assistant is the assistant's answer
        // (Alice's list of videos on Yandex TV was covered by ours: Дмитрий Хижов, YNDX-00101).
        // Whether the assistant shows up among these events on every firmware is not known yet,
        // so by default this only says so in the report; «on» for a TV is a row in Quirks.
        long sinceVoice = voiceTs == 0 ? -1 : lastTs - voiceTs;
        if (sinceVoice >= 0 && sinceVoice < VOICE_GAP_MS) {
            if (Quirks.is(this, Quirks.VOICE_WATCH, "on")) {
                HomeKeyService.log("watch: " + lastPkg + " came up " + sinceVoice + " ms after the voice assistant, left");
                return;
            }
            HomeKeyService.log("watch: " + lastPkg + " came up " + sinceVoice + " ms after the voice assistant (not left: no rule for this TV)");
        }
        // 2.62: the stock home that came up with no Home key before it. Only where the key is known
        // to be reported (seen at least once since the watch started), not in the first minutes
        // after the boot and not right after the TV woke up: there the stock home comes by itself
        // and ours must replace it. What is left: the assistant's answer, the way back from an app
        // the stock home had opened. Home then brings ours (the receiver above). By default only
        // said in the report; «on» for a TV is a row in Quirks.
        long sinceKey = Math.abs(lastTs - homeKeyTs);
        if (homeKeySeen && sinceKey > HOME_KEY_GAP_MS
                && SystemClock.elapsedRealtime() > BOOT_LOOKBACK_MS
                && lastTs - screenOnTs > 15_000) {
            if (Quirks.is(this, Quirks.VOICE_WATCH, "on")) {
                if (!lastPkg.equals(leftNoKey)) HomeKeyService.log("watch: " + lastPkg + " came up without the Home key, left"
                        + (beforePkg == null ? "" : " (before it: " + beforePkg + "/" + beforeCls + ")"));
                leftNoKey = lastPkg;
                return;
            }
            HomeKeyService.log("watch: " + lastPkg + " came up without the Home key (not left: no rule for this TV)");
        }
        leftNoKey = null;
        long t = SystemClock.elapsedRealtime();
        if (t < pausedUntil) return;
        recent[ri++ % recent.length] = t;
        long oldest = Long.MAX_VALUE;
        for (long r : recent) oldest = Math.min(oldest, r);
        if (oldest > 0 && t - oldest < 20_000) {
            pausedUntil = t + 60_000;
            HomeKeyService.log("watch: " + lastPkg + " keeps coming back, pausing a minute");
            return;
        }
        HomeKeyService.log("watch: " + lastPkg + " came up, opening ours"
                + (beforePkg == null ? "" : " (before it: " + beforePkg + "/" + beforeCls + ", " + (lastTs - beforeTs) + " ms earlier)"));
        showCover();
        openOurs();
        // 1.78: after the remote's Home key Android holds back starts from the background for a
        // few seconds (app-switch protection) and ours was lost — Yandex TV: power-on and the
        // voice «Домой» came back to us, the Home key never did («opening ours», Yandex stayed).
        // Looked at again once the hold is over. 1.79: counted from the moment the stock home
        // came up (5 s), not from when we noticed it (Jalal: «более 5 сек даже»).
        openedAt = SystemClock.elapsedRealtime();
        long first = Math.max(300, lastTs + 5100 - System.currentTimeMillis());
        h.removeCallbacks(again);
        h.postDelayed(again, first);
        h.postDelayed(again, first + 1500);
    }

    // ── 1.79: a picture of our home over the stock one while Android holds our start back ──

    static final String SNAP = "home_snap.jpg";
    private android.view.View cover;

    /** The launcher's last frame, kept where the watch works: shown at once over the stock home. */
    static void snapshot(android.app.Activity a) {
        if (!on || android.os.Build.VERSION.SDK_INT < 26) return;
        try {
            final android.view.View d = a.getWindow().getDecorView();
            int w = d.getWidth() / 2, ht = d.getHeight() / 2;
            if (w <= 0 || ht <= 0) return;
            final android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, ht, android.graphics.Bitmap.Config.ARGB_8888);
            final java.io.File f = new java.io.File(a.getCacheDir(), SNAP);
            android.view.PixelCopy.request(a.getWindow(), b, r -> {
                if (r != android.view.PixelCopy.SUCCESS) { b.recycle(); return; }
                new Thread(() -> {
                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
                        b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o);
                    } catch (Throwable ignored) {
                    } finally {
                        b.recycle();
                    }
                }).start();
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            HomeKeyService.log("watch: snapshot " + t);
        }
    }

    /** Takes the keys too (nothing reaches the stock home under it); gone when ours resumes or
     *  after 9 s at the latest. */
    private void showCover() {
        if (cover != null) return;
        try {
            java.io.File f = new java.io.File(getCacheDir(), SNAP);
            if (!f.exists() || !Mouse.canOverlay(this)) return;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
            if (b == null) return;
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            iv.setImageBitmap(b);
            iv.setFocusable(true);
            iv.setOnKeyListener((v, k, e) -> true);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    android.graphics.PixelFormat.OPAQUE);
            ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).addView(iv, lp);
            iv.requestFocus();
            cover = iv;
            h.removeCallbacks(hideCover);
            h.postDelayed(hideCover, 9000);
        } catch (Throwable t) {
            HomeKeyService.log("watch: cover " + t);
        }
    }

    private final Runnable hideCover = () -> {
        android.view.View c = cover;
        cover = null;
        if (c == null) return;
        try { ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).removeView(c); } catch (Throwable ignored) {}
    };

    /** Our home is up: the picture goes. */
    static void coverOff() {
        HomeWatch s = self;
        if (s != null) s.h.post(s.hideCover);
    }

    private String frontPkg;
    private String leftFor;
    private long openedAt;

    private final Runnable again = new Runnable() {
        @Override public void run() {
            try {
                if (SystemClock.elapsedRealtime() - openedAt > 10_000) return;
                check(); // fresh events first (and the usual reaction if the home came up anew)
                if (frontPkg == null || !homePkgs.contains(frontPkg)) return; // ours or another app is in front
                if (leftNoKey != null) return; // 2.62: left on purpose (came up without the Home key)
                if (SystemClock.elapsedRealtime() < pausedUntil) return;
                HomeKeyService.log("watch: " + frontPkg + " still in front, opening ours again");
                openOurs();
            } catch (Throwable t) {
                HomeKeyService.log("watch: " + t);
            }
        }
    };

    private void openOurs() {
        try {
            startActivity(new Intent(this, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Throwable x) {
            HomeKeyService.log("watch: " + x);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        on = false;
        self = null;
        if (screenOn != null) try { unregisterReceiver(screenOn); } catch (Throwable ignored) {}
        if (services != null) try { getContentResolver().unregisterContentObserver(services); } catch (Throwable ignored) {}
        if (homeKey != null) try { unregisterReceiver(homeKey); } catch (Throwable ignored) {}
        hideCover.run();
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
