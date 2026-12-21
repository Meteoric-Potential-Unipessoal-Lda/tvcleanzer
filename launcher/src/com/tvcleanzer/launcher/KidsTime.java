package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;

/**
 * 2.39: time in the kids mode (Илья: «родительский контроль с таймером, как в Projectivy»; the
 * mockup the owner approved). How long the kids' apps may be on screen a day, a bedtime when
 * the TV in kids mode shows «Пора спать», a warning before the end. Counted by the Home-key
 * service while an app (not our home) is on a lit screen; a day begins when the bedtime ends
 * (07:00 by default). More time only by the parent's PIN (KidsLockActivity) or from the phone.
 * Like the kids mode itself, not a real lock: it holds while our Home-key service runs.
 */
final class KidsTime {
    private KidsTime() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("kidsTime", Context.MODE_PRIVATE);
    }

    // ── what the parent set (in the launcher's own settings) ──

    /** Minutes a day; 0: no limit. */
    static int limit(Prefs p)      { return Math.max(0, p.sp.getInt("kidsLimit", 0)); }
    /** Bedtime start, minutes after midnight; -1: none. */
    static int bedFrom(Prefs p)    { return p.sp.getInt("kidsBedFrom", -1); }
    /** Bedtime end (and the new day), minutes after midnight. */
    static int bedTo(Prefs p)      { return clamp(p.sp.getInt("kidsBedTo", 7 * 60), 0, 24 * 60 - 1); }
    /** Warn this many minutes before the end; 0: no warning. */
    static int warn(Prefs p)       { return Math.max(0, p.sp.getInt("kidsWarn", 5)); }

    static void setLimit(Prefs p, int m)   { p.sp.edit().putInt("kidsLimit", Math.max(0, m)).apply(); }
    static void setBedFrom(Prefs p, int m) { p.sp.edit().putInt("kidsBedFrom", m < 0 ? -1 : clamp(m, 0, 24 * 60 - 1)).apply(); }
    static void setBedTo(Prefs p, int m)   { p.sp.edit().putInt("kidsBedTo", clamp(m, 0, 24 * 60 - 1)).apply(); }
    static void setWarn(Prefs p, int m)    { p.sp.edit().putInt("kidsWarn", Math.max(0, m)).apply(); }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Anything to watch over at all. */
    static boolean active(Prefs p) { return p.kids() && (limit(p) > 0 || bedFrom(p) >= 0 || !appLimits(p).isEmpty()); }

    // ── 2.88: minutes a day for single apps (Евгений Маркевич: «таймер на каждое приложение») ──

    /** pkg -> minutes a day, from «pkg=30,pkg=60». */
    static java.util.Map<String, Integer> appLimits(Prefs p) {
        java.util.Map<String, Integer> res = new java.util.HashMap<>();
        String raw = p.sp.getString("appLimits", "");
        if (raw == null || raw.isEmpty()) return res;
        for (String part : raw.split(",")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            try {
                int m = Integer.parseInt(part.substring(i + 1).trim());
                if (m > 0) res.put(part.substring(0, i).trim(), Math.min(m, 24 * 60));
            } catch (NumberFormatException ignored) {}
        }
        return res;
    }

    static void setAppLimits(Prefs p, String raw) {
        StringBuilder b = new StringBuilder();
        if (raw != null) for (String part : raw.split(",")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            String pkg = part.substring(0, i).trim();
            if (!pkg.matches("[A-Za-z0-9_.]+")) continue;
            try {
                int m = Integer.parseInt(part.substring(i + 1).trim());
                if (m <= 0) continue;
                if (b.length() > 0) b.append(',');
                b.append(pkg).append('=').append(Math.min(m, 24 * 60));
            } catch (NumberFormatException ignored) {}
        }
        p.sp.edit().putString("appLimits", b.toString()).apply();
    }

    static long appUsedMs(Context c, Prefs p, String pkg) { roll(c, p); return sp(c).getLong("u_" + pkg, 0); }

    static synchronized void addAppUsed(Context c, Prefs p, String pkg, long ms) {
        if (ms <= 0) return;
        roll(c, p);
        SharedPreferences s = sp(c);
        s.edit().putLong("u_" + pkg, s.getLong("u_" + pkg, 0) + ms).apply();
    }

    /** Time left today for [pkg]; Long.MAX_VALUE when the app has no limit of its own. */
    static long appLeftMs(Context c, Prefs p, String pkg) {
        Integer lim = appLimits(p).get(pkg);
        if (lim == null || lim <= 0) return Long.MAX_VALUE;
        roll(c, p);
        SharedPreferences s = sp(c);
        if (s.getBoolean("allDay", false)) return Long.MAX_VALUE;
        return lim * 60_000L + s.getLong("x_" + pkg, 0) - s.getLong("u_" + pkg, 0);
    }

    /** More time for one app today (from the phone). */
    static void extendApp(Context c, Prefs p, String pkg, int min) {
        roll(c, p);
        SharedPreferences s = sp(c);
        Integer lim = appLimits(p).get(pkg);
        long over = lim == null ? 0 : Math.max(0, s.getLong("u_" + pkg, 0) - lim * 60_000L - s.getLong("x_" + pkg, 0));
        s.edit().putLong("x_" + pkg, s.getLong("x_" + pkg, 0) + over + min * 60_000L).apply();
        HomeKeyService.log("kids: more time for " + pkg + ": " + min + " min");
    }

    // ── today's count ──

    /** The day's key: the date of the moment the last bedtime ended. */
    private static String dayKey(Prefs p, long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now - bedTo(p) * 60_000L);
        return c.get(Calendar.YEAR) + "-" + c.get(Calendar.DAY_OF_YEAR);
    }

    /** A new day: the count, the extra time and the warning start over. */
    private static void roll(Context c, Prefs p) {
        String k = dayKey(p, System.currentTimeMillis());
        SharedPreferences s = sp(c);
        if (!k.equals(s.getString("day", ""))) {
            SharedPreferences.Editor e = s.edit();
            for (String key : s.getAll().keySet()) if (key.startsWith("u_") || key.startsWith("x_")) e.remove(key);
            e.apply();
            s.edit().putString("day", k).putLong("used", 0).putLong("extra", 0).putBoolean("warned", false)
                    .putBoolean("allDay", false).apply();
        }
    }

    static long usedMs(Context c, Prefs p) { roll(c, p); return sp(c).getLong("used", 0); }

    static synchronized void addUsed(Context c, Prefs p, long ms) {
        if (ms <= 0) return;
        roll(c, p);
        SharedPreferences s = sp(c);
        s.edit().putLong("used", s.getLong("used", 0) + ms).apply();
    }

    /** Time left today in ms; Long.MAX_VALUE without a limit (or «до конца дня» given). */
    static long leftMs(Context c, Prefs p) {
        int lim = limit(p);
        if (lim <= 0) return Long.MAX_VALUE;
        roll(c, p);
        SharedPreferences s = sp(c);
        if (s.getBoolean("allDay", false)) return Long.MAX_VALUE;
        return lim * 60_000L + s.getLong("extra", 0) - s.getLong("used", 0);
    }

    /** More time today ([min] < 0: to the end of the day). */
    static void extend(Context c, Prefs p, int min) {
        roll(c, p);
        SharedPreferences s = sp(c);
        if (min < 0) {
            s.edit().putBoolean("allDay", true).apply();
        } else {
            // time already over the limit is forgiven first: +15 gives 15 from now
            long over = Math.max(0, s.getLong("used", 0) - limit(p) * 60_000L - s.getLong("extra", 0));
            s.edit().putLong("extra", s.getLong("extra", 0) + over + min * 60_000L).putBoolean("warned", false).apply();
        }
        HomeKeyService.log("kids: more time " + (min < 0 ? "to the end of the day" : min + " min"));
    }

    // ── bedtime ──

    static boolean bedNow(Context c, Prefs p) {
        int from = bedFrom(p), to = bedTo(p);
        if (from < 0 || from == to) return false;
        if (System.currentTimeMillis() < sp(c).getLong("bedOpenUntil", 0)) return false;
        Calendar k = Calendar.getInstance();
        int now = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
        return from < to ? now >= from && now < to : now >= from || now < to;
    }

    /** «Открыть по PIN» at bedtime: open until this bedtime ends. */
    static void openBedtime(Context c, Prefs p) {
        Calendar k = Calendar.getInstance();
        int to = bedTo(p);
        int now = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
        k.set(Calendar.HOUR_OF_DAY, to / 60);
        k.set(Calendar.MINUTE, to % 60);
        k.set(Calendar.SECOND, 0);
        if (now >= to) k.add(Calendar.DAY_OF_YEAR, 1);
        sp(c).edit().putLong("bedOpenUntil", k.getTimeInMillis()).apply();
        HomeKeyService.log("kids: bedtime opened by PIN");
    }

    /** 2.66: the limit or the bedtime was set anew: earlier allowances end (see ConfigReceiver). */
    static void rulesChanged(Context c, boolean limit, boolean bed) {
        if (!limit && !bed) return;
        SharedPreferences s = sp(c);
        final boolean wasOpen = s.getLong("bedOpenUntil", 0) > System.currentTimeMillis();
        SharedPreferences.Editor e = s.edit();
        if (limit) e.putBoolean("allDay", false).putLong("extra", 0).putBoolean("warned", false);
        if (bed) e.remove("bedOpenUntil");
        e.apply();
        HomeKeyService.log("kids: new " + (limit ? "limit " : "") + (bed ? "bedtime " : "") + "— earlier allowances ended"
                + (bed && wasOpen ? " (bedtime had been opened by PIN)" : ""));
    }

    // ── the verdict ──

    static final int FREE = 0, TIME_OVER = 1, BEDTIME = 2;

    static int state(Context c) {
        Prefs p = new Prefs(c);
        if (!active(p)) return FREE;
        if (bedNow(c, p)) return BEDTIME;
        if (leftMs(c, p) <= 0) return TIME_OVER;
        return FREE;
    }

    /** The warning once a day, when [warn] minutes or less are left. */
    static boolean warnNow(Context c, Prefs p) {
        int w = warn(p);
        long left = leftMs(c, p);
        if (w <= 0 || left == Long.MAX_VALUE || left <= 0 || left > w * 60_000L) return false;
        SharedPreferences s = sp(c);
        if (s.getBoolean("warned", false)) return false;
        s.edit().putBoolean("warned", true).apply();
        return true;
    }

    static String hhmm(int m) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", m / 60, m % 60);
    }

    /** «1 ч 30 мин», «45 мин». */
    static String dur(long ms) {
        long m = Math.max(0, (ms + 30_000) / 60_000);
        if (m >= 60) return m % 60 == 0 ? T.f("{0} ч", m / 60) : T.f("{0} ч {1} мин", m / 60, m % 60);
        return T.f("{0} мин", m);
    }

    /** For the settings and the report: «38 мин из 1 ч 30 мин». */
    static String today(Context c) {
        Prefs p = new Prefs(c);
        int lim = limit(p);
        long used = usedMs(c, p);
        if (lim <= 0) return T.f("Сегодня: {0}", dur(used));
        return T.f("Сегодня: {0} из {1}", dur(used), dur(lim * 60_000L + sp(c).getLong("extra", 0)));
    }
}
