package com.tvcleanzer.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * 3.14: «Экадаши» in «Религии» (Frank Drebin, the chat: «если есть время намаза, то можно
 * прикрутить Экадаши? Геолокация есть»).
 *
 * The fast falls on the 11th lunar day (tithi) of each half of the lunar month, a tithi being 12°
 * of the Moon's way ahead of the Sun. Which civil day it is depends on the sunrise at the place,
 * so it is worked out for the weather city. The Vaishnava rule: the 11th tithi must hold already
 * at arunodaya, 96 minutes before the sunrise; when the 10th still lasts then, or the 11th touches
 * no sunrise at all, the fast moves to the next day; of two such sunrises the second counts. The
 * fast also moves to the 12th when the 12th (Vyanjuli) or the full / new moon day after it
 * (Pakshavardhini) holds two sunrises. The four Mahadvadashis that hang on a star (nakshatra) are
 * not covered: there the date may differ by a day. Checked against drikpanchang.com's ISKCON
 * dates: all 24 of 2026 for New Delhi, 16 for Lancaster, California.
 */
final class Ekadashi {
    private Ekadashi() {}

    private static String cacheKey = "";
    private static boolean cacheVal;

    static synchronized boolean on(Prefs p, Calendar c) {
        double lat = p.weatherLat(), lon = p.weatherLon();
        if (lat == 0 && lon == 0) {
            // no city chosen: the clock's zone tells the longitude well enough
            lat = 50;
            lon = TimeZone.getDefault().getOffset(c.getTimeInMillis()) / 3600_000.0 * 15;
        }
        int y = c.get(Calendar.YEAR), m = c.get(Calendar.MONTH) + 1, d = c.get(Calendar.DAY_OF_MONTH);
        String k = y + "-" + m + "-" + d + "@" + lat + "," + lon;
        if (!k.equals(cacheKey)) {
            cacheVal = fast(jd0(y, m, d), lat, lon);
            cacheKey = k;
        }
        return cacheVal;
    }

    /** Is the day that starts at [jd] (0h UT of its date) a fast at this place? */
    static boolean fast(double jd, double lat, double lon) {
        int s = tithi(rise(jd, lat, lon)), prev = tithi(rise(jd - 1, lat, lon));
        if (s == 11) {
            // the 10th still on at arunodaya: tomorrow; a second sunrise in the 11th: that one
            return atDawn(jd, lat, lon) == 11 && tithi(rise(jd + 1, lat, lon)) != 11 && !moves(jd, lat, lon);
        }
        if (prev == 11) return atDawn(jd - 1, lat, lon) != 11 || moves(jd - 1, lat, lon);
        return s == 12 && prev == 10; // the 11th came and went between two sunrises
    }

    /** The day [jd] is a clean 11th, but the fast is kept on the 12th after it. */
    private static boolean moves(double jd, double lat, double lon) {
        int before = tithi(rise(jd + 1, lat, lon));
        if (before != 12) return false;
        for (int i = 2; i <= 6; i++) {
            double r = rise(jd + i, lat, lon);
            // three minutes past the sunrise: a tithi ending right at it is no second sunrise
            if (tithi(r + 3 / 1440.0) == before && (before == 12 || before == 15)) return true;
            before = tithi(r);
        }
        return false;
    }

    private static int atDawn(double jd, double lat, double lon) {
        return tithi(rise(jd, lat, lon) - 96 / 1440.0);
    }

    /** The lunar day 1…15 of its half of the month. */
    static int tithi(double jdUt) {
        double t = (jdUt + 70 / 86400.0 - 2451545.0) / 36525;
        double a = fix(moon(t) - sun(t));
        return (int) Math.floor(a / 12) % 15 + 1;
    }

    static double sun(double t) {
        double m = 357.52911 + 35999.05029 * t;
        return fix(280.46646 + 36000.76983 * t + (1.914602 - 0.004817 * t) * sin(m)
                + 0.019993 * sin(2 * m) + 0.000289 * sin(3 * m) - 0.00569);
    }

    /** The Moon's longitude, the main terms (Meeus, ch. 47): good to about a minute of arc. */
    static double moon(double t) {
        double l = 218.3164477 + 481267.88123421 * t;
        double d = 297.8501921 + 445267.1114034 * t;
        double m = 357.5291092 + 35999.0502909 * t;
        double n = 134.9633964 + 477198.8675055 * t;
        double f = 93.2720950 + 483202.0175233 * t;
        double e = 1 - 0.002516 * t;
        return fix(l + 6.288774 * sin(n) + 1.274027 * sin(2 * d - n) + 0.658314 * sin(2 * d)
                + 0.213618 * sin(2 * n) - 0.185116 * e * sin(m) - 0.114332 * sin(2 * f)
                + 0.058793 * sin(2 * d - 2 * n) + 0.057066 * e * sin(2 * d - m - n)
                + 0.053322 * sin(2 * d + n) + 0.045758 * e * sin(2 * d - m)
                - 0.040923 * e * sin(m - n) - 0.034720 * sin(d) - 0.030383 * e * sin(m + n)
                + 0.015327 * sin(2 * d - 2 * f) - 0.012528 * sin(n + 2 * f) + 0.010980 * sin(n - 2 * f)
                + 0.010675 * sin(4 * d - n) + 0.010034 * sin(3 * n) + 0.008548 * sin(4 * d - 2 * n)
                - 0.007888 * e * sin(2 * d + m - n) - 0.006766 * e * sin(2 * d + m)
                - 0.005163 * sin(d - n) + 0.004987 * e * sin(d + m) + 0.004036 * e * sin(2 * d - m + n));
    }

    /** The sunrise as a Julian day (UT). Where the Sun does not rise or set: six in the morning. */
    static double rise(double jd, double lat, double lon) {
        double at = jd + (6 - lon / 15) / 24;
        for (int i = 0; i < 2; i++) {
            double t = (at - 2451545.0) / 36525, l = sun(t), ob = 23.4393 - 0.013 * t;
            double dec = Math.toDegrees(Math.asin(sin(ob) * sin(l)));
            double ra = Math.toDegrees(Math.atan2(cos(ob) * sin(l), cos(l)));
            double eq = fix(280.46646 + 36000.76983 * t - 0.00569 - ra + 180) - 180; // degrees
            double h = (sin(-0.833) - sin(lat) * sin(dec)) / (cos(lat) * cos(dec));
            if (h > 1 || h < -1) return jd + (6 - lon / 15) / 24;
            at = jd + (12 - lon / 15 - eq / 15 - Math.toDegrees(Math.acos(h)) / 15) / 24;
        }
        return at;
    }

    static double jd0(int y, int m, int d) {
        if (m <= 2) { y--; m += 12; }
        int a = y / 100;
        return Math.floor(365.25 * (y + 4716)) + Math.floor(30.6001 * (m + 1)) + d + (2 - a + a / 4) - 1524.5;
    }

    private static double fix(double a) { a %= 360; return a < 0 ? a + 360 : a; }
    private static double sin(double a) { return Math.sin(Math.toRadians(a)); }
    private static double cos(double a) { return Math.cos(Math.toRadians(a)); }
}
