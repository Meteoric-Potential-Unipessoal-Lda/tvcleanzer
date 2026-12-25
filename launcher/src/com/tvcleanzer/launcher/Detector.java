package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * 3.03: the launcher notices for itself when «Домой» does not reach it (step 2 of the
 * self-diagnosis; step 1 is «Диагностика» in the phone app). While the keys are caught, every Home
 * press comes to HomeKeyService first. A stock home that comes up without a press we saw means
 * someone took Home before us: in practice another accessibility service that filters keys
 * (tvQuickActions on a RockTek box, Button Mapper, Key Mapper). Twice in 10 minutes, with such a
 * service on, is a case: it is written down for the phone (StateProvider «detCase») and the home
 * screen shows a card with the way out. «Не показывать» mutes that app for good.
 */
final class Detector {
    private Detector() {}

    static final String CASE = "detCase", AT = "detAt", SHOWN = "detShown", MUTED = "detMuted";
    /** Settings keys the home screen must not rebuild for. */
    static boolean own(String key) {
        return CASE.equals(key) || AT.equals(key) || SHOWN.equals(key) || MUTED.equals(key);
    }

    private static final long WINDOW_MS = 10 * 60_000L, REPEAT_SHOW_MS = 6 * 3600_000L;
    /** Known key catchers first (their own names), then any other service is a suspect. */
    private static final String[][] KNOWN = {
            {"dev.vodik7.tvquickactions", "tvQuickActions"},
            {"flar2.homebutton", "Button Mapper"},
            {"io.github.sds100.keymapper", "Key Mapper"},
            {"com.remotemapper", "Remote Mapper"},
    };
    private static final String READERS = "(?i).*(talkback|marvin|screenreader|voiceguide|brailleback).*";

    private static long firstMiss;
    private static int misses;

    /** A stock home came up while the keys are caught and no Home press of ours came before it. */
    static void missedHome(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (now - firstMiss > WINDOW_MS) { firstMiss = now; misses = 0; }
        misses++;
        HomeKeyService.log("detector: Home did not reach us (" + misses + " in 10 min)");
        if (misses < 2) return;
        String pkg = suspect(c);
        if (pkg == null) { HomeKeyService.log("detector: no other key catcher on"); return; }
        Prefs p = new Prefs(c);
        if (pkg.equals(p.sp.getString(CASE, ""))) return;
        HomeKeyService.log("detector: case mapper " + pkg);
        p.sp.edit().putString(CASE, pkg).putLong(AT, System.currentTimeMillis()).apply();
    }

    /** Another enabled accessibility service that is not ours and not a screen reader. */
    static String suspect(Context c) {
        String list;
        try {
            list = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (Throwable t) {
            return null;
        }
        if (list == null || list.isEmpty()) return null;
        String other = null;
        for (String s : list.split(":")) {
            int i = s.indexOf('/');
            String pkg = i > 0 ? s.substring(0, i) : s;
            if (pkg.isEmpty() || pkg.equals(c.getPackageName()) || s.matches(READERS)) continue;
            for (String[] k : KNOWN) if (k[0].equals(pkg)) return pkg;
            if (other == null) other = pkg;
        }
        return other;
    }

    static String label(Context c, String pkg) {
        for (String[] k : KNOWN) if (k[0].equals(pkg)) return k[1];
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable t) {
            return pkg;
        }
    }

    /** The case is gone when that service is off again (the owner fixed it). */
    private static boolean stillOn(Context c, String pkg) {
        try {
            String list = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return list != null && (":" + list).contains(":" + pkg + "/");
        } catch (Throwable t) {
            return true;
        }
    }

    /** On the home screen's return: the card, at most once in 6 hours, never for a muted app. */
    static void maybeShow(final Activity a, final Prefs p) {
        final SharedPreferences sp = p.sp;
        final String pkg = sp.getString(CASE, "");
        if (pkg.isEmpty() || p.kids()) return;
        if (!stillOn(a, pkg)) {
            sp.edit().remove(CASE).remove(AT).apply();
            HomeKeyService.log("detector: " + pkg + " is off now, case closed");
            return;
        }
        if (("," + sp.getString(MUTED, "") + ",").contains("," + pkg + ",")) return;
        long now = System.currentTimeMillis();
        if (now - sp.getLong(SHOWN, 0) < REPEAT_SHOW_MS) return;
        sp.edit().putLong(SHOWN, now).apply();
        String name = label(a, pkg);
        try {
            new AlertDialog.Builder(a, Ui.dlg(a))
                    .setTitle(T.t("«Домой» перехватывает другое приложение"))
                    .setMessage(T.f("Похоже, кнопку «Домой» забирает «{0}» и открывает родной экран раньше лаунчера. Уберите в нём действие на «Домой» или выключите его в «Спец. возможностях».", name))
                    .setPositiveButton(T.t("Открыть настройки"), (d, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable t) {
                            HomeKeyService.log("detector: no accessibility settings " + t);
                        }
                    })
                    .setNeutralButton(T.t("Не показывать"), (d, w) -> {
                        String m = sp.getString(MUTED, "");
                        sp.edit().putString(MUTED, m.isEmpty() ? pkg : m + "," + pkg).apply();
                        HomeKeyService.log("detector: card muted for " + pkg);
                    })
                    .setNegativeButton(T.t("Позже"), null)
                    .show();
            HomeKeyService.log("detector: card shown for " + pkg);
        } catch (Throwable t) {
            HomeKeyService.log("detector: card failed " + t);
        }
    }
}
