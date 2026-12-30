package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

/**
 * 1.85: one place that says which firmware this is and what the launcher does on it.
 *
 * Until now every fix asked its own question («is it a Xiaomi?», «is launcherx installed?») in
 * its own place, so a fix made for one TV changed all the others that answered the same way
 * (1.77: the Source key for a MiTV-MOOQ0 took the smooth volume from every MiTV-MSSP1).
 * A rule now names the platform it is for, and the report says which rule was taken and why.
 * To change the behaviour of one firmware, change its line here — not a shared condition.
 */
final class Policy {
    private Policy() {}

    static final String YANDEX = "yandex", SBER = "sber", XIAOMI_CN = "xiaomi-cn", XIAOMI_GTV = "xiaomi-gtv",
            XIAOMI_ATV = "xiaomi-atv", GOOGLE_TV = "googletv", ANDROID_TV = "androidtv", BOX = "box";

    private static boolean has(Context c, String pkg) {
        try { c.getPackageManager().getApplicationInfo(pkg, 0); return true; } catch (Throwable t) { return false; }
    }

    /** The kind of firmware, by who owns the home screen on it. */
    static String platform(Context c) {
        if (has(c, "com.yandex.tv.home")) return YANDEX;
        if (has(c, "ru.sberdevices.starlauncher")) return SBER;
        boolean gtv = has(c, "com.google.android.apps.tv.launcherx");
        boolean atv = has(c, "com.google.android.tvlauncher") || has(c, "com.google.android.leanbacklauncher");
        if (Prefs.xiaomi()) {
            // the Chinese firmware: its own home, no Google one (HOME allow-list, STR sleep)
            if (has(c, "com.mitv.tvhome") && !gtv && !atv) return XIAOMI_CN;
            return gtv ? XIAOMI_GTV : XIAOMI_ATV;
        }
        return gtv ? GOOGLE_TV : atv ? ANDROID_TV : BOX;
    }

    /** 3.02: com.mitv.tvhome is installed but does not answer MAIN + HOME. */
    static boolean patchWallUndeclared(Context c) {
        if (!has(c, "com.mitv.tvhome")) return false;
        try {
            for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                if ("com.mitv.tvhome".equals(ri.activityInfo.packageName)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** A decision and the rule it came from (for the report). */
    static final class Rule {
        final boolean on;
        final String why;
        Rule(boolean on, String why) { this.on = on; this.why = why; }
    }

    /**
     * Does the launcher catch the remote's keys for Home / ⚙ / Source (key mapping aside)?
     * Catching keys is all or nothing on Android: with it on, held Volume is stepped by us.
     * The owner's choice in the settings always wins.
     */
    static Rule keys(Context c, Prefs p) {
        boolean stockOff = HomeKeyService.stockHomeOff(c);
        if (p.volSmoothSet()) {
            if (p.volSmooth()) return new Rule(false, "owner: as the TV does");
            // 2.89: the owner's «Шагами» stands. The phone app turns the filter off after every
            // install where Home already opens us (to keep the TV's own volume), and the choice
            // read «Плавно» again after each update (Alexey Boyko, Haier FF Pro, 1.3.320)
            return new Rule(true, "owner: the launcher leads");
        }
        String pf = platform(c);
        // 2.59: a rule written for this very TV (Quirks) before the platform's own
        String q = Quirks.get(c, Quirks.KEYS_CAUGHT);
        if (q != null) return new Rule("on".equals(q), pf + ", this TV's own rule: keys " + q);
        // 3.27: see homeNeedsKeys
        if (BootReceiver.hippo(c) != null) return new Rule(true, pf + ", JMGO: Home needs catching");
        switch (pf) {
            case YANDEX: case SBER:
                // only a seen Home press lets us replace Alice's / Salute's home
                return new Rule(HomeKeyService.featureHomeOn(c), pf + ": Home needs catching");
            case GOOGLE_TV: case XIAOMI_GTV:
                // home on: the HOME role never sticks, Home must be caught (TCL 43V6C);
                // home off: nobody else answers ⚙, TV and Source (TCL C7L)
                if (stockOff) return new Rule(true, pf + ", Google TV home off: ⚙ and Source need catching");
                if (pf.equals(GOOGLE_TV)) return new Rule(HomeKeyService.googleTvHomeOn(c), pf + ", home on: Home needs catching");
                return new Rule(false, pf + ", home on: smooth volume (0.56)");
            case XIAOMI_ATV: case ANDROID_TV:
                // 1.85: the HOME role is ours here and Home works without catching. 1.77 switched
                // catching on for the Source key of one MiTV-MOOQ0 and every MSSP1 / Sony lost the
                // smooth volume. Back to the TV's own volume; Source and double Home are the
                // owner's choice («Ведёт лаунчер»), said once on the home screen.
                return new Rule(false, pf + ": HOME is ours, volume left to the TV");
            case XIAOMI_CN:
                // 3.02: not caught where PatchWall does not even declare HOME either. Tried on a
                // MiTV4-ANSM0 (Android 6, China 2061): with the filter on, Home never reached it —
                // the firmware takes the key below accessibility — and PatchWall is a system app
                // (uid 1000) that the shell may not switch off. Catching there only cost the
                // smooth volume.
                return new Rule(false, pf + ": smooth volume (0.56)" + (patchWallUndeclared(c) ? ", PatchWall not a HOME app" : ""));
            default:
                return new Rule(stockOff, pf + (stockOff ? ": stock home off" : ": nothing needs catching"));
        }
    }

    /** 2.97: Home opens the launcher here only while the launcher catches it: Google TV, Yandex
     *  and Sber with their own home on (the same platforms {@link #keys} catches keys for). */
    static boolean homeNeedsKeys(Context c) {
        if (HomeKeyService.stockHomeOff(c)) return false;
        String q = Quirks.get(c, Quirks.KEYS_CAUGHT);
        if (q != null) return "on".equals(q);
        // 3.27: a JMGO projector stops our launcher on every Home press and opens its own home
        // (O90A, Grant Manukyan, 29.12.2026); the press has to be taken before the firmware sees it
        if (BootReceiver.hippo(c) != null) return true;
        switch (platform(c)) {
            case YANDEX: case SBER: return HomeKeyService.featureHomeOn(c);
            case GOOGLE_TV: return HomeKeyService.googleTvHomeOn(c);
            default: return false;
        }
    }

    /** True where 1.85 changed the default from «the launcher leads» to the TV's own volume. */
    static boolean volumeBackToTv(Context c, Prefs p) {
        if (p.volSmoothSet() || !HomeKeyService.stockHomeOff(c)) return false;
        String pf = platform(c);
        return pf.equals(XIAOMI_ATV) || pf.equals(ANDROID_TV);
    }

    /** One line for the «?» report: what this TV is and what was decided for it. */
    static String passport(Context c, Prefs p) {
        StringBuilder b = new StringBuilder();
        try {
            b.append(platform(c)).append("; ").append(android.os.Build.FINGERPRINT)
                    .append("; device ").append(android.os.Build.DEVICE).append("; sdk ").append(android.os.Build.VERSION.SDK_INT)
                    // 2.59: what a rule for this TV is written by (Quirks), and the rules taken
                    .append("; brand ").append(android.os.Build.BRAND).append("; model ").append(android.os.Build.MODEL)
                    .append("; own rules ").append(Quirks.applied(c));
            String home = "?";
            try {
                ResolveInfo ri = c.getPackageManager().resolveActivity(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
                if (ri != null && ri.activityInfo != null) home = ri.activityInfo.packageName;
            } catch (Throwable ignored) {}
            Rule k = keys(c, p);
            b.append("; home ").append(home)
                    .append("; stock home off ").append(HomeKeyService.stockHomeOff(c))
                    .append("; keys caught ").append(k.on).append(" (").append(k.why).append(")")
                    .append("; mapped keys ").append(p.keyMap().size())
                    // 1.86: the filter is on for mapped keys whatever the rule says
                    .append(!k.on && !p.keyMap().isEmpty() ? " (so the filter is on, held volume in steps)" : "")
                    .append("; service ").append(HomeKeyService.running != null)
                    .append("; watch ").append(HomeWatch.on)
                    .append(CrashGuard.standingAside(c) ? "; standing aside after crashes" : "");
        } catch (Throwable t) {
            b.append(" ! ").append(t);
        }
        return b.toString();
    }
}
