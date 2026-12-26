package com.tvcleanzer.launcher;

import java.util.Calendar;

/**
 * 3.10: «Религии» — Christian and Catholic holidays over the clock, each calendar switched on by
 * the owner (the phone's «Религии»: «Намаз, Христианские и Католические … чтобы каждый выбирал»).
 *
 * «Христианские» is the Orthodox calendar as kept in Russia (fixed feasts on the civil calendar,
 * Easter by the Julian reckoning); «Католические» the Roman one (Easter by the Gregorian
 * reckoning). Movable feasts are counted from that year's Easter, so the table holds for any year.
 */
final class Holidays {
    private Holidays() {}

    /** Today's holiday by the chosen calendars, or null. */
    static String today(Prefs p) {
        return on(p, Calendar.getInstance());
    }

    /** Tomorrow's, or null. */
    static String tomorrow(Prefs p) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_YEAR, 1);
        return on(p, c);
    }

    static String on(Prefs p, Calendar c) {
        String s = feast(p, c);
        if (!p.holEk() || !Ekadashi.on(p, c)) return s; // 3.14
        return s == null ? T.t("Экадаши") : s + " · " + T.t("Экадаши");
    }

    private static String feast(Prefs p, Calendar c) {
        int y = c.get(Calendar.YEAR), m = c.get(Calendar.MONTH) + 1, d = c.get(Calendar.DAY_OF_MONTH);
        if (p.holOrth()) {
            String s = orthodox(y, m, d);
            if (s != null) return s;
        }
        if (p.holCath()) return catholic(y, m, d);
        return null;
    }

    static String orthodox(int y, int m, int d) {
        int e = dayOfYear(y, orthodoxEaster(y)), t = dayOfYear(y, m * 100 + d);
        int k = t - e;
        if (k == 0) return T.t("Пасха");
        if (k == -7) return T.t("Вербное воскресенье");
        if (k == -55) return T.t("Масленица");
        if (k == -49) return T.t("Прощёное воскресенье");
        if (k == 39) return T.t("Вознесение Господне");
        if (k == 49) return T.t("Троица");
        switch (m * 100 + d) {
            case 107: return T.t("Рождество Христово");
            case 119: return T.t("Крещение Господне");
            case 215: return T.t("Сретение Господне");
            case 407: return T.t("Благовещение");
            case 819: return T.t("Преображение Господне");
            case 828: return T.t("Успение Богородицы");
            case 921: return T.t("Рождество Богородицы");
            case 927: return T.t("Воздвижение Креста Господня");
            case 1014: return T.t("Покров Пресвятой Богородицы");
            case 1204: return T.t("Введение во храм Богородицы");
            default: return null;
        }
    }

    static String catholic(int y, int m, int d) {
        int e = dayOfYear(y, westernEaster(y)), t = dayOfYear(y, m * 100 + d);
        int k = t - e;
        if (k == 0) return T.t("Пасха");
        if (k == -46) return T.t("Пепельная среда");
        if (k == -7) return T.t("Вербное воскресенье");
        if (k == -3) return T.t("Великий четверг");
        if (k == -2) return T.t("Страстная пятница");
        if (k == 39) return T.t("Вознесение Господне");
        if (k == 49) return T.t("Пятидесятница");
        if (k == 60) return T.t("Праздник Тела и Крови Христовых");
        switch (m * 100 + d) {
            case 106: return T.t("Богоявление");
            case 815: return T.t("Успение Девы Марии");
            case 1101: return T.t("День всех святых");
            case 1208: return T.t("Непорочное зачатие Девы Марии");
            case 1224: return T.t("Сочельник");
            case 1225: return T.t("Рождество Христово");
            default: return null;
        }
    }

    /** Gregorian Easter (Meeus/Jones/Butcher), as month*100+day. */
    static int westernEaster(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31, day = (h + l - 7 * m + 114) % 31 + 1;
        return month * 100 + day;
    }

    /** Orthodox Easter: the Julian reckoning (Meeus), moved onto the civil calendar. */
    static int orthodoxEaster(int y) {
        int a = y % 4, b = y % 7, c = y % 19, d = (19 * c + 15) % 30, e = (2 * a + 4 * b - d + 34) % 7;
        int month = (d + e + 114) / 31, day = (d + e + 114) % 31 + 1;
        int shift = y / 100 - y / 400 - 2; // 13 days in 1900–2099
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(y, month - 1, day);
        cal.add(Calendar.DAY_OF_YEAR, shift);
        return (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH);
    }

    private static int dayOfYear(int y, int md) {
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(y, md / 100 - 1, md % 100);
        return cal.get(Calendar.DAY_OF_YEAR);
    }
}
