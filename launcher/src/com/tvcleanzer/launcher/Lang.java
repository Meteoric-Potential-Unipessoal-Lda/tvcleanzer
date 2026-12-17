package com.tvcleanzer.launcher;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;

import java.util.Locale;

/** 2.62: the launcher's own language. Empty = the TV's. The choice becomes the process's default
 *  locale, so the texts (T), dates and numbers all follow it. */
final class Lang {
    private Lang() {}

    /** "" is «as the TV», then every language T has a table for, Russian first. */
    static final String[] CODES = {"", "ru", "en", "uk", "es", "pt", "de", "fr", "it", "be", "kk", "uz", "hy", "az",
            "ka", "ky", "tr", "pl", "ro", "zh", "ja", "ko", "hi", "id", "vi", "th", "nl", "cs", "el", "hu", "sv"};
    /** Each in its own words: the owner may not read the language the launcher is in now. */
    static final String[] NAMES = {null, "Русский", "English", "Українська", "Español", "Português", "Deutsch",
            "Français", "Italiano", "Беларуская", "Қазақша", "Oʻzbekcha", "Հայերեն", "Azərbaycanca", "ქართული",
            "Кыргызча", "Türkçe", "Polski", "Română", "中文", "日本語", "한국어", "हिन्दी", "Bahasa Indonesia",
            "Tiếng Việt", "ไทย", "Nederlands", "Čeština", "Ελληνικά", "Magyar", "Svenska"};

    /** The TV's own language, whatever ours is set to. */
    static Locale system() {
        try {
            Configuration cfg = Resources.getSystem().getConfiguration();
            Locale l = Build.VERSION.SDK_INT >= 24 ? cfg.getLocales().get(0) : cfg.locale;
            if (l != null) return l;
        } catch (Throwable ignored) {}
        return Locale.getDefault();
    }

    /** Makes the owner's language (or the TV's) the default. Cheap: called with every Prefs. */
    static void apply(SharedPreferences sp) {
        try {
            String code = sp.getString("lang", "");
            Locale sys = system();
            Locale want;
            if (code == null || code.isEmpty() || code.equals(sys.getLanguage())) want = sys;
            else if (code.equals("zh")) want = Locale.SIMPLIFIED_CHINESE;
            else want = new Locale(code, sys.getCountry());
            if (!want.equals(Locale.getDefault())) Locale.setDefault(want);
        } catch (Throwable ignored) {}
    }
}
