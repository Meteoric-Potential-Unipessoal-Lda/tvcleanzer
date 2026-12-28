package com.tvcleanzer.launcher;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.Map;

/**
 * 3.23: which app plays in a small window over the home screen (picture in picture). Zona on
 * MiTV-AFKR0: the window says «press Home twice», we take Home for ourselves, and «Запущенные» did
 * not show Zona. An app in a small window is paused and never stopped; an ordinary one is stopped as
 * soon as the home covers it. So: the last activity that was paused, not stopped, and can do it.
 */
final class Pip {
    private Pip() {}

    private static final int SUPPORTS_PIP = 0x400000; // ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE

    /** Null where nothing plays in a window, or it cannot be told (Android 9 and older). */
    static String app(Context c) {
        if (Build.VERSION.SDK_INT < 29) return null;
        try {
            long now = System.currentTimeMillis();
            long from = now - Math.min(6L * 3600_000, SystemClock.elapsedRealtime()); // not from before the start
            UsageEvents ev = ((UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE)).queryEvents(from, now);
            Map<String, Long> paused = new HashMap<>();
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev != null && ev.hasNextEvent()) {
                ev.getNextEvent(e);
                String key = e.getPackageName() + "/" + e.getClassName();
                switch (e.getEventType()) {
                    case UsageEvents.Event.ACTIVITY_PAUSED: paused.put(key, e.getTimeStamp()); break;
                    case UsageEvents.Event.ACTIVITY_RESUMED:
                    case UsageEvents.Event.ACTIVITY_STOPPED:
                    case 24 /* ACTIVITY_DESTROYED */: paused.remove(key); break;
                    case UsageEvents.Event.DEVICE_SHUTDOWN: paused.clear(); break;
                    default:
                }
            }
            String best = null;
            long at = 0;
            for (Map.Entry<String, Long> p : paused.entrySet()) {
                if (p.getValue() <= at || now - p.getValue() < 800) continue; // just leaving: not stopped yet
                String pkg = p.getKey().substring(0, p.getKey().indexOf('/'));
                if (pkg.equals(c.getPackageName()) || !can(c, pkg, p.getKey().substring(pkg.length() + 1))) continue;
                best = pkg;
                at = p.getValue();
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean can(Context c, String pkg, String cls) {
        try {
            ActivityInfo i = c.getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
            return (i.flags & SUPPORTS_PIP) != 0;
        } catch (Throwable t) {
            return false;
        }
    }
}
