package com.tvcleanzer.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/** 2.07: «Время намаза» — the five prayers and the sunrise for a place and a day, worked out on
 *  the TV itself (no internet, no other app: the owner of a Haier asked for them beside the big
 *  clock, from an app «Время намаза» whose data no other app can read). The usual astronomical
 *  method (as in PrayTimes): the sun's declination and the equation of time, a twilight angle for
 *  Fajr and Isha, the shadow length for Asr; at high latitudes the «angle-based» night portion. */
final class Prayer {
    static final int FAJR = 0, SUNRISE = 1, DHUHR = 2, ASR = 3, MAGHRIB = 4, ISHA = 5;

    static String name(int i) {
        switch (i) {
            case FAJR: return T.t("Фаджр");
            case SUNRISE: return T.t("Восход");
            case DHUHR: return T.t("Зухр");
            case ASR: return T.t("Аср");
            case MAGHRIB: return T.t("Магриб");
            default: return T.t("Иша");
        }
    }

    /** Ways of working it out: {Fajr angle, Isha angle or -minutes after Maghrib}. */
    // 2.63: {16, 15} — the Spiritual Administration of Muslims of Russia. An owner in Nazran: the times
    // were «неправильно»; his app's computed table («Назрань 2», December 2026) is this pair within
    // 1–2 minutes, while the default 18/17 gave Fajr 10 min early and Isha 12 min late.
    // 2.95: the last one is the printed table of Chechnya (PrayerTable), the angles only keep its place
    // 3.07: the last one is the printed table of Nazran (PrayerTable.nazran)
    static final double[][] METHODS = {{18, 17}, {19.5, 17.5}, {18.5, -90}, {15, 15}, {18, 18}, {16, 15}, {14.3, 16}, {16, 15}, {17.5, 15}};
    static final int TABLE_CHECHNYA = 6, TABLE_INGUSHETIA = 7;
    /** 3.14: Dagestan (Тагир, the chat). Worked out from the timetables of islamdag.ru for Makhachkala
     *  (March, May, December) and Derbent: Fajr 17.5°, Isha 15° and the minutes in DAG_FIX. A formula,
     *  not a table, so every town of the republic gets its own times. */
    static final int DAGESTAN = 8;
    private static final int[] DAG_FIX = {0, -2, 4, 1, 4, 0};

    static String[] methodNames() {
        return new String[]{T.t("Всемирная исламская лига"), T.t("Египет"), T.t("Умм аль-Кура (Мекка)"),
                T.t("ISNA (Северная Америка)"), T.t("Карачи"), T.t("Россия (ДУМ РФ)"),
                T.t("Чечня (таблица ДУМ ЧР)"), T.t("Ингушетия (таблица Назрани)"), T.t("Дагестан")};
    }

    /** Minutes from the day's midnight (local time of tz), for the six times; -1 if none. */
    static int[] times(double lat, double lon, Calendar day, TimeZone tz, int method, boolean hanafi, int fixMin) {
        int y = day.get(Calendar.YEAR), m = day.get(Calendar.MONTH) + 1, d = day.get(Calendar.DAY_OF_MONTH);
        if (method == TABLE_CHECHNYA || method == TABLE_INGUSHETIA) {
            Calendar noonT = Calendar.getInstance(tz);
            noonT.clear();
            noonT.set(y, m - 1, d, 12, 0, 0);
            // the table is in Moscow time (UTC+3); a TV on another zone moves it
            int shift = Math.round(tz.getOffset(noonT.getTimeInMillis()) / 60000f) - 180;
            int[] t = method == TABLE_INGUSHETIA ? PrayerTable.nazran(m, d) : PrayerTable.grozny(m, d);
            int[] out = new int[6];
            for (int i = 0; i < 6; i++) {
                int min = t[i] + shift + (i == SUNRISE ? 0 : fixMin);
                out[i] = ((min % 1440) + 1440) % 1440;
            }
            return out;
        }
        Calendar noon = Calendar.getInstance(tz);
        noon.clear();
        noon.set(y, m - 1, d, 12, 0, 0);
        double zone = tz.getOffset(noon.getTimeInMillis()) / 3600000.0;
        double jd = julian(y, m, d) - lon / (15 * 24.0);
        double[] mth = METHODS[Math.max(0, Math.min(method, METHODS.length - 1))];
        // first guess, then once more from the found times
        double[] t = {5, 6, 12, 13, 18, 18, 6};
        for (int pass = 0; pass < 2; pass++) {
            double[] p = new double[7];
            for (int i = 0; i < 7; i++) p[i] = t[i] / 24.0;
            double[] n = new double[7];
            n[0] = sunAngleTime(jd, lat, mth[0], p[0], true);
            n[1] = sunAngleTime(jd, lat, 0.833, p[1], true);
            n[2] = midDay(jd, p[2]);
            n[3] = asrTime(jd, lat, hanafi ? 2 : 1, p[3]);
            n[4] = sunAngleTime(jd, lat, 0.833, p[4], false); // sunset = Maghrib
            n[5] = mth[1] > 0 ? sunAngleTime(jd, lat, mth[1], p[5], false) : Double.NaN;
            n[6] = n[1];
            for (int i = 0; i < 7; i++) if (!Double.isNaN(n[i])) t[i] = n[i];
        }
        // to local time
        double[] h = new double[6];
        for (int i = 0; i < 6; i++) h[i] = t[i] + zone - lon / 15.0;
        if (mth[1] < 0) h[ISHA] = h[MAGHRIB] + (-mth[1]) / 60.0;
        // high latitudes: Fajr / Isha no further from the night's ends than angle/60 of the night
        double night = timeDiff(h[MAGHRIB], h[SUNRISE] + 24);
        double fajrP = mth[0] / 60.0 * night;
        if (Double.isNaN(h[FAJR]) || timeDiff(h[FAJR], h[SUNRISE]) > fajrP) h[FAJR] = h[SUNRISE] - fajrP;
        if (mth[1] > 0) {
            double ishaP = mth[1] / 60.0 * night;
            if (Double.isNaN(h[ISHA]) || timeDiff(h[MAGHRIB], h[ISHA]) > ishaP) h[ISHA] = h[MAGHRIB] + ishaP;
        }
        int[] out = new int[6];
        for (int i = 0; i < 6; i++) {
            if (Double.isNaN(h[i])) { out[i] = -1; continue; }
            double v = h[i];
            if (i == DHUHR) v += 1 / 60.0; // a minute past the zenith, as mosques print it
            if (method == DAGESTAN) v += DAG_FIX[i] / 60.0;
            int min = (int) Math.round(v * 60) + (i == SUNRISE ? 0 : fixMin);
            out[i] = ((min % 1440) + 1440) % 1440;
        }
        return out;
    }

    // ── the sun ──────────────────────────────────────────────────────────────

    private static double julian(int y, int m, int d) {
        if (m <= 2) { y -= 1; m += 12; }
        double a = Math.floor(y / 100.0), b = 2 - a + Math.floor(a / 4.0);
        return Math.floor(365.25 * (y + 4716)) + Math.floor(30.6001 * (m + 1)) + d + b - 1524.5;
    }

    /** {declination, equation of time} for a Julian day. */
    private static double[] sun(double jd) {
        double D = jd - 2451545.0;
        double g = fixAngle(357.529 + 0.98560028 * D);
        double q = fixAngle(280.459 + 0.98564736 * D);
        double L = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g));
        double e = 23.439 - 0.00000036 * D;
        double ra = darctan2(dcos(e) * dsin(L), dcos(L)) / 15.0;
        double eqt = q / 15.0 - fixHour(ra);
        double decl = darcsin(dsin(e) * dsin(L));
        return new double[]{decl, eqt};
    }

    private static double midDay(double jd, double t) {
        return fixHour(12 - sun(jd + t)[1]);
    }

    private static double sunAngleTime(double jd, double lat, double angle, double t, boolean before) {
        double decl = sun(jd + t)[0];
        double noon = midDay(jd, t);
        double c = (-dsin(angle) - dsin(decl) * dsin(lat)) / (dcos(decl) * dcos(lat));
        if (c < -1 || c > 1) return Double.NaN;
        double T = darccos(c) / 15.0;
        return noon + (before ? -T : T);
    }

    private static double asrTime(double jd, double lat, double factor, double t) {
        double decl = sun(jd + t)[0];
        double angle = -darccot(factor + dtan(Math.abs(lat - decl)));
        return sunAngleTime(jd, lat, angle, t, false);
    }

    private static double timeDiff(double a, double b) { return fixHour(b - a); }
    private static double dsin(double d) { return Math.sin(Math.toRadians(d)); }
    private static double dcos(double d) { return Math.cos(Math.toRadians(d)); }
    private static double dtan(double d) { return Math.tan(Math.toRadians(d)); }
    private static double darcsin(double x) { return Math.toDegrees(Math.asin(x)); }
    private static double darccos(double x) { return Math.toDegrees(Math.acos(x)); }
    private static double darctan2(double y, double x) { return Math.toDegrees(Math.atan2(y, x)); }
    private static double darccot(double x) { return Math.toDegrees(Math.atan(1 / x)); }
    private static double fixAngle(double a) { a = a - 360 * Math.floor(a / 360); return a < 0 ? a + 360 : a; }
    private static double fixHour(double a) { a = a - 24 * Math.floor(a / 24); return a < 0 ? a + 24 : a; }

    // ── the Hijri date (the arithmetic «Kuwaiti» calendar: a day off the sighted moon at times) ──

    static String hijri(Calendar day) {
        int y = day.get(Calendar.YEAR), m = day.get(Calendar.MONTH) + 1, d = day.get(Calendar.DAY_OF_MONTH);
        long jd = (long) Math.floor(julian(y, m, d) + 0.5);
        long l = jd - 1948440 + 10632;
        long n = (l - 1) / 10631;
        l = l - 10631 * n + 354;
        long j = ((10985 - l) / 5316) * ((50 * l) / 17719) + (l / 5670) * ((43 * l) / 15238);
        l = l - ((30 - j) / 15) * ((17719 * j) / 50) - (j / 16) * ((15238 * j) / 43) + 29;
        int hm = (int) ((24 * l) / 709);
        int hd = (int) (l - (709 * hm) / 24);
        int hy = (int) (30 * n + j - 30);
        String[] months = {T.t("мухаррама"), T.t("сафара"), T.t("раби аль-авваля"), T.t("раби ас-сани"),
                T.t("джумада аль-уля"), T.t("джумада ас-сани"), T.t("раджаба"), T.t("шаабана"),
                T.t("рамадана"), T.t("шавваля"), T.t("зуль-када"), T.t("зуль-хиджа")};
        return hd + " " + months[Math.max(1, Math.min(12, hm)) - 1] + " " + hy;
    }

    // ── for the home screen and the service ──────────────────────────────────

    /** Today's six times for the owner's place and settings; null without a place. */
    static int[] today(Prefs p, Calendar day) {
        if (!p.hasWeather() || (p.weatherLat() == 0f && p.weatherLon() == 0f)) return null;
        int[] t = times(p.weatherLat(), p.weatherLon(), day, TimeZone.getDefault(), p.prayerMethod(), p.prayerHanafi(),
                p.prayerFix());
        int[] adj = p.prayerAdj();
        for (int i = 0; i < 6; i++) if (t[i] >= 0 && adj[i] != 0) t[i] = ((t[i] + adj[i]) % 1440 + 1440) % 1440;
        return t;
    }

    /** {index, epoch millis} of the next prayer (not the sunrise) from now; with bellsOnly, only
     *  those with the sound on. Null without a place. */
    static long[] next(Prefs p, long now, boolean bellsOnly) {
        for (int dayAdd = 0; dayAdd < 2; dayAdd++) {
            Calendar day = Calendar.getInstance();
            day.setTimeInMillis(now);
            day.add(Calendar.DAY_OF_YEAR, dayAdd);
            int[] t = today(p, day);
            if (t == null) return null;
            for (int i = 0; i < 6; i++) {
                if (i == SUNRISE || t[i] < 0) continue;
                if (bellsOnly && (p.prayerBells() & (1 << i)) == 0) continue;
                Calendar at = (Calendar) day.clone();
                at.set(Calendar.HOUR_OF_DAY, t[i] / 60);
                at.set(Calendar.MINUTE, t[i] % 60);
                at.set(Calendar.SECOND, 0);
                at.set(Calendar.MILLISECOND, 0);
                if (at.getTimeInMillis() > now) return new long[]{i, at.getTimeInMillis()};
            }
        }
        return null;
    }

    static String hm(int min) {
        return String.format(java.util.Locale.US, "%02d:%02d", min / 60, min % 60);
    }

    /** «через 1 ч 12 мин». */
    static String inTime(long ms) {
        long m = Math.max(1, (ms + 59_999) / 60_000);
        return m >= 60 ? T.f("через {0} ч {1} мин", m / 60, m % 60) : T.f("через {0} мин", m);
    }

    /** The owner's own azan, sent from the phone; null when none. */
    static java.io.File azanFile(android.content.Context c) {
        java.io.File[] dirs = {new java.io.File(c.getFilesDir(), "azan"),
                c.getExternalFilesDir(null) == null ? null : new java.io.File(c.getExternalFilesDir(null), "azan")};
        for (java.io.File d : dirs) {
            java.io.File[] fs = d == null ? null : d.listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.isFile() && f.length() > 1000) return f;
        }
        return null;
    }

    static java.io.File newAzanFile(android.content.Context c, String ext) {
        java.io.File d = new java.io.File(c.getFilesDir(), "azan");
        d.mkdirs();
        java.io.File[] old = d.listFiles();
        if (old != null) for (java.io.File f : old) f.delete();
        String e = ext == null || !ext.matches("[a-z0-9]{1,5}") ? "mp3" : ext;
        return new java.io.File(d, "azan." + e);
    }

    static void clearAzan(android.content.Context c) {
        java.io.File[] dirs = {new java.io.File(c.getFilesDir(), "azan"),
                c.getExternalFilesDir(null) == null ? null : new java.io.File(c.getExternalFilesDir(null), "azan")};
        for (java.io.File d : dirs) {
            java.io.File[] fs = d == null ? null : d.listFiles();
            if (fs != null) for (java.io.File f : fs) f.delete();
        }
    }
}
