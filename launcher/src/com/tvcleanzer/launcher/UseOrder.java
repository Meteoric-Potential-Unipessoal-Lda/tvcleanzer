package com.tvcleanzer.launcher;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 3.22 «Порядок приложений: По использованию» (Optimus Prime): the apps below the favourites, the most
 * used first. Worked out once a day and only while the owner is in another app: icons that change
 * places before one's eyes cannot be found by habit. Two weeks count, an app's day for an hour at
 * most, so that one long film does not outweigh what is opened every evening.
 */
final class UseOrder {
    private UseOrder() {}

    private static final long DAY = 24L * 3600_000, HOUR = 3600_000;
    private static volatile boolean busy;

    /** [now]: at once (just switched on), else when the last one is a day old. */
    static void refresh(Context c, boolean now) {
        final Context app = c.getApplicationContext();
        final Prefs p = new Prefs(app);
        if (!p.sortUse() || busy || android.os.Build.VERSION.SDK_INT < 22) return;
        long age = System.currentTimeMillis() - p.useOrderAt();
        if (!now && age >= 0 && age < DAY - 2 * HOUR) return;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                List<String> l = compute(app);
                if (l.isEmpty()) HomeKeyService.log("order by use: no usage records, own order kept");
                else p.setUseOrder(l, System.currentTimeMillis());
            } catch (Throwable e) {
                HomeKeyService.log("order by use: " + e);
            } finally {
                busy = false;
            }
        }, "tvc-use");
        t.setDaemon(true);
        t.start();
    }

    private static List<String> compute(Context c) {
        UsageStatsManager m = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        List<UsageStats> stats = m.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 14 * DAY, now);
        final Map<String, Long> score = new HashMap<>();
        if (stats != null) for (UsageStats s : stats) {
            long ms = s.getTotalTimeInForeground();
            if (ms < 5_000 || c.getPackageName().equals(s.getPackageName())) continue;
            // a day it was opened at all counts for ten minutes more
            long add = Math.min(ms, HOUR) + HOUR / 6;
            Long old = score.get(s.getPackageName());
            score.put(s.getPackageName(), old == null ? add : old + add);
        }
        List<String> out = new ArrayList<>(score.keySet());
        Collections.sort(out, (a, b) -> {
            int d = Long.compare(score.get(b), score.get(a));
            return d != 0 ? d : a.compareTo(b);
        });
        return out;
    }
}
