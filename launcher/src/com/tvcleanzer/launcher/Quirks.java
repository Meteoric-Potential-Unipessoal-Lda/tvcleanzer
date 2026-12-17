package com.tvcleanzer.launcher;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/**
 * 2.59: what is done differently on one TV — and only there.
 *
 * The rule of the project (docs/MODELS.md): a fix made for one TV names that TV. It is one row
 * of RULES with a scope («model:…», «brand:…», «device:…», a platform of Policy), never a change
 * of a condition that every other TV also passes through. Code asks «is there a rule for this
 * key on this TV?» and otherwise does what it always did, so a new row cannot change any TV its
 * scope does not name. The «?» report lists the rows taken (Policy.passport).
 *
 * A scope is one or more words joined by «+», all of which must match:
 *   googletv                    a platform (Policy.platform)
 *   brand:tcl                   Build.BRAND or Build.MANUFACTURER, whole word, any case
 *   model:MiTV-MSSP1            Build.MODEL; a trailing * matches the rest («model:YNDX-*»)
 *   device:at30a6               Build.DEVICE (the board), same wildcard
 *   sdk:30   sdk:-28   sdk:31-  Android version: exactly, up to, from
 * The most exact row wins (device/model > brand > platform); equal rows: the first one written.
 */
final class Quirks {
    private Quirks() {}

    // ── the keys: what may differ. Each is asked in exactly one place. ──

    /** HomeActivity: the remote's Search / microphone key on our home screen.
     *  «ours» (as always): we open the TV's assistant; «system»: left to Android untouched. */
    static final String SEARCH_KEY = "searchKey";
    /** Policy.keys: «on» / «off» — catch the remote's keys, whatever the platform's rule says. */
    static final String KEYS_CAUGHT = "keysCaught";
    /** HomeKeyService: «off» — a stock home that comes up after voice is replaced as before 2.59. */
    static final String VOICE_SESSION = "voiceSession";
    /** HomeWatch: «on» — a stock home that comes up right after the TV's voice assistant, or
     *  (2.62) without the remote's Home key before it, is left. */
    static final String VOICE_WATCH = "voiceWatch";
    /** Inputs.tv: the package that shows live TV here, asked before the ones found by themselves. */
    static final String TV_APP = "tvApp";

    /** scope, key, value, why (who, when — so the row can be taken out when it is not needed). */
    private static final String[][] RULES = {
            // {"model:Smart TV Pro+googletv", SEARCH_KEY, "system", "example: owner N, 14.12.2026"},
            {"device:magritte+yandex", VOICE_WATCH, "on",
                    "Дмитрий Хижов, 15.12.2026: Alice's videos open inside Yandex's home and ours covered them"},
    };

    // ── asking ──

    /** The value written for this TV, or null: no rule, do what was always done. */
    static String get(Context c, String key) {
        return pick(RULES, key, Policy.platform(c), Build.BRAND, Build.MANUFACTURER, Build.MODEL, Build.DEVICE,
                Build.VERSION.SDK_INT);
    }

    static boolean is(Context c, String key, String value) {
        return value.equals(get(c, key));
    }

    /** For the report: «searchKey=system (model:…: why)», or «none». */
    static String applied(Context c) {
        StringBuilder b = new StringBuilder();
        String pf = Policy.platform(c);
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (String[] r : RULES) seen.add(r[1]);
        for (String key : seen) {
            String[] row = row(RULES, key, pf, Build.BRAND, Build.MANUFACTURER, Build.MODEL, Build.DEVICE, Build.VERSION.SDK_INT);
            if (row == null) continue;
            if (b.length() > 0) b.append(", ");
            b.append(key).append('=').append(row[2]).append(" (").append(row[0]).append(": ").append(row[3]).append(')');
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    // ── matching (plain, tested without a TV: tools/quirks_test) ──

    static String pick(String[][] rules, String key, String platform, String brand, String maker, String model,
                       String device, int sdk) {
        String[] r = row(rules, key, platform, brand, maker, model, device, sdk);
        return r == null ? null : r[2];
    }

    private static String[] row(String[][] rules, String key, String platform, String brand, String maker,
                                String model, String device, int sdk) {
        String[] best = null;
        int bestScore = 0;
        for (String[] r : rules) {
            if (r == null || r.length < 4 || !key.equals(r[1])) continue;
            int s = match(r[0], platform, brand, maker, model, device, sdk);
            if (s > bestScore) { bestScore = s; best = r; }
        }
        return best;
    }

    /** How exact [scope] is for this TV; 0 = it is not for this TV. */
    static int match(String scope, String platform, String brand, String maker, String model, String device, int sdk) {
        if (scope == null) return 0;
        int score = 0;
        for (String raw : scope.split("\\+")) {
            String s = low(raw);
            if (s.isEmpty()) return 0;
            int one;
            if (s.startsWith("model:")) one = like(s.substring(6), low(model)) ? 8 : 0;
            else if (s.startsWith("device:")) one = like(s.substring(7), low(device)) ? 8 : 0;
            else if (s.startsWith("brand:")) {
                String w = s.substring(6);
                one = !w.isEmpty() && (w.equals(low(brand)) || w.equals(low(maker))) ? 4 : 0;
            } else if (s.startsWith("sdk:")) one = sdk(s.substring(4), sdk) ? 1 : 0;
            else one = s.equals(low(platform)) ? 2 : 0;
            if (one == 0) return 0;
            score += one;
        }
        return score;
    }

    private static boolean like(String want, String have) {
        if (want.isEmpty() || have.isEmpty()) return false;
        return want.endsWith("*") ? have.startsWith(want.substring(0, want.length() - 1)) : have.equals(want);
    }

    private static boolean sdk(String want, int sdk) {
        try {
            if (want.startsWith("-")) return sdk <= Integer.parseInt(want.substring(1));
            if (want.endsWith("-")) return sdk >= Integer.parseInt(want.substring(0, want.length() - 1));
            return sdk == Integer.parseInt(want);
        } catch (Throwable t) {
            return false;
        }
    }

    private static String low(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
