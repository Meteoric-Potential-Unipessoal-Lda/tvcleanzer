package com.tvcleanzer.launcher;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.util.List;
import java.util.Locale;

/**
 * RAM on the home screen and a «free it» button (owners asked for what the stock «Recent apps»
 * screen of some TVs has). A launcher can only ask Android to close apps that sit in the
 * background (KILL_BACKGROUND_PROCESSES, granted at install): what is on screen, playing, the
 * keyboard and the TV's own persistent services are never touched — the system keeps them.
 */
final class Memory {
    private Memory() {}

    /** {available, total} bytes. */
    static long[] read(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return new long[]{mi.availMem, mi.totalMem};
    }

    /** «ОЗУ 1,2 / 1,5 ГБ»: used of total. */
    static String label(Context c) {
        long[] m = read(c);
        double gb = 1024.0 * 1024 * 1024;
        String used = String.format(Locale.getDefault(), "%.1f", (m[1] - m[0]) / gb);
        String total = String.format(Locale.getDefault(), "%.1f", m[1] / gb);
        return T.f("ОЗУ {0} / {1} ГБ", used, total);
    }

    /** Asks Android to close every app now in the background. Returns how many MB came free
     *  (call off the UI thread: it waits a moment for the system to settle). */
    static long free(Context c) { return free(c, null, Long.MAX_VALUE); }

    private static volatile long freedAt;

    /** On the way home, off the main thread: everything in the background but [keep] (the app
     *  just left, so a film goes on where it was). At most once in 30 s. */
    /** 2.96: whatever may keep the remote paired or its keys working is never closed: a Xiaomi
     *  China TV (MiTV-MFFU0, Ruslan, 23.12.2026) kept losing its remote. Not proven to be this
     *  kill; a remote is not something to risk for memory. */
    static boolean remotePkg(String p) {
        return p.contains("remote") || p.contains("rcu") || p.contains(".rc.") || p.endsWith(".rc")
                || p.contains("controller") || p.contains("peripheral") || p.contains("airkan")
                || p.contains("keyhandler") || p.contains("hid") || p.contains("ble")
                || p.contains("voicecontrol") || p.contains("pairing")
                || p.startsWith("com.xiaomi.mitv.") || p.startsWith("com.mitv.") && p.contains("service");
    }

    /** 3.22: when the owner last opened an app from our home (uptime). The closing goes through
     *  every package and takes seconds on a weak TV; an app opened meanwhile lost its helpers or
     *  its background half («вылетали приложения» with this setting on, 27.12.2026; not proven). */
    static volatile long openedAt;

    /** 3.22: what other apps lean on: Google's services, the web view, the data providers. They
     *  start again at once, so closing them frees nothing, and an app using them may go too. */
    static boolean sharedPkg(String p) {
        return p.equals("com.google.android.gms") || p.equals("com.google.android.gsf")
                || p.contains("webview") || p.equals("com.android.chrome")
                || p.contains(".providers.") || p.contains("mediaprovider");
    }

    static void freeSoon(final Context c, final String keep, final long homeAt) {
        long now = android.os.SystemClock.uptimeMillis();
        if (openedAt > homeAt) return; // already in another app
        if (now - freedAt < 30_000) return;
        freedAt = now;
        Thread t = new Thread(() -> {
            try {
                // 1.89: out of «Запущенные» too, all but the one kept (an owner with the setting on:
                // «из недавних приложения не пропали»)
                try {
                    java.util.List<String> gone = new java.util.ArrayList<>();
                    for (AppEntry a : RecentsActivity.recent(c)) if (!a.pkg.equals(keep)) gone.add(a.pkg);
                    if (!gone.isEmpty()) RecentsActivity.markClosed(c, gone);
                } catch (Throwable ignored) {}
                long mb = free(c.getApplicationContext(), keep, homeAt);
                HomeKeyService.log("memory: " + mb + " MB freed on the way home, kept " + keep
                        + (openedAt > homeAt ? ", stopped: an app was opened" : ""));
            } catch (Throwable ignored) {}
        }, "tvc-free");
        t.setDaemon(true);
        t.start();
    }

    static long free(Context c, String keep, long homeAt) {
        long before = read(c)[0];
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        PackageManager pm = c.getPackageManager();
        String ime = "";
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (s != null && s.contains("/")) ime = s.substring(0, s.indexOf('/'));
        } catch (Throwable ignored) {}
        List<ApplicationInfo> all;
        try { all = pm.getInstalledApplications(0); } catch (Throwable e) { return 0; }
        // 2.84: never the TV's own home screens. Where the stock home cannot be switched off
        // (TCL Google TV: HDMI is shown by launcherx) every Home press goes through it first;
        // killed here, it started cold on the next press and came up several times in a row —
        // the service then took it for a firmware that fights and stood aside for two minutes
        // (John_Uze, TCL Smart TV Pro, Android 14, 20.12.2026: «очистка по кнопке домой —
        // основная проблема»). Not proven on his TV; the kill itself was pointless anyway.
        java.util.Set<String> homes = new java.util.HashSet<>();
        try {
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(
                    new android.content.Intent(android.content.Intent.ACTION_MAIN)
                            .addCategory(android.content.Intent.CATEGORY_HOME), 0)) {
                if (ri.activityInfo != null) homes.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {}
        // 2.84: nor a VPN app. With the launcher on, video through AmneziaVPN stalled as if the
        // VPN had dropped, on a YaOS TV and two X96Q boxes (pro100hartens, 21.12.2026). Whether
        // this kill is what dropped it is not proven; a tunnel is not something to close for memory.
        try {
            for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(
                    new android.content.Intent("android.net.VpnService"), 0)) {
                if (ri.serviceInfo != null) homes.add(ri.serviceInfo.packageName);
            }
        } catch (Throwable ignored) {}
        // 2.88: the box's own front light. On a Homatics Box R 4K Plus the light was found off
        // with key_led_lamp_state=false after optimising and came back only when put back by
        // hand (21.12.2026). The light service is never closed, and the light keys are read now
        // and put back below if closing apps changed them.
        java.util.Map<String, String> lights = lightKeys(c);
        for (ApplicationInfo ai : all) {
            String p = ai.packageName;
            if (openedAt > homeAt) break; // 3.22
            if (homes.contains(p) || sharedPkg(p)) continue;
            if (lightPkg(p)) continue;
            if (p.equals(c.getPackageName()) || p.equals(ime) || p.equals("android") || p.equals(keep)
                    || (ai.flags & ApplicationInfo.FLAG_PERSISTENT) != 0
                    || p.contains("inputmethod") || p.contains("tvinput") || p.contains("tv.input")
                    || p.contains("systemui") || p.contains("bluetooth") || remotePkg(p)) continue;
            try { am.killBackgroundProcesses(p); } catch (Throwable ignored) {}
        }
        try { Thread.sleep(900); } catch (InterruptedException ignored) {}
        if (!lights.isEmpty()) {
            java.util.Map<String, String> now = lightKeys(c);
            for (java.util.Map.Entry<String, String> e : lights.entrySet()) {
                if (e.getValue().equals(now.get(e.getKey()))) continue;
                try {
                    Settings.Global.putString(c.getContentResolver(), e.getKey(), e.getValue());
                    HomeKeyService.log("memory: light " + e.getKey() + " put back to " + e.getValue());
                } catch (Throwable ignored) {}
            }
        }
        long after = read(c)[0];
        return Math.max(0, (after - before) / (1024 * 1024));
    }

    private static final java.util.regex.Pattern LIGHT_KEY = java.util.regex.Pattern.compile(
            "(^|_)(led|lamp|light_strip|breath_light|ambient_light)(_|$)",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** A package that drives the box's front light or LED strip. */
    static boolean lightPkg(String p) {
        String l = p.toLowerCase(java.util.Locale.ROOT);
        return l.contains(".led") || l.contains("led.") || l.contains("ledservice") || l.contains("lamp")
                || l.contains("breathlight") || l.contains("lightstrip") || l.contains("ambilight")
                || l.contains("droidlogic") || l.contains("systemcontrol");
    }

    /** Global settings that drive the front light, as key -> value. */
    static java.util.Map<String, String> lightKeys(Context c) {
        java.util.Map<String, String> res = new java.util.HashMap<>();
        android.database.Cursor cur = null;
        try {
            cur = c.getContentResolver().query(Settings.Global.CONTENT_URI,
                    new String[]{"name", "value"}, null, null, null);
            if (cur == null) return res;
            while (cur.moveToNext()) {
                String k = cur.getString(0), v = cur.getString(1);
                if (k == null || v == null || v.length() > 200) continue;
                if (LIGHT_KEY.matcher(k).find()) res.put(k, v);
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return res;
    }
}
