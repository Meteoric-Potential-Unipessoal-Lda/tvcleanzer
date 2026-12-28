package com.tvcleanzer.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

/**
 * 3.23 «Не гасить экран после заставки»: Android's own timer over the screensaver
 * (Settings.Secure sleep_timeout, 30 minutes on MiTV-AFKR0: the frame went black by itself) and the
 * one that works even over a video (attentive_timeout). Off = -1; the values before come back.
 */
final class ScreenSleep {
    private ScreenSleep() {}

    static final String SLEEP = "sleep_timeout", ATTENTIVE = "attentive_timeout";
    static final int HALF_HOUR = 1_800_000;

    static boolean kept(Context c) {
        ContentResolver r = c.getContentResolver();
        return Settings.Secure.getInt(r, SLEEP, 0) < 0 && Settings.Secure.getInt(r, ATTENTIVE, -1) <= 0;
    }

    /** False: no permission to write (given from the phone with the launcher). */
    static boolean keep(Context c, boolean on) {
        ContentResolver r = c.getContentResolver();
        SharedPreferences sp = c.getSharedPreferences("screen_sleep", Context.MODE_PRIVATE);
        try {
            if (on) {
                int s = Settings.Secure.getInt(r, SLEEP, HALF_HOUR), a = Settings.Secure.getInt(r, ATTENTIVE, -1);
                if (s > 0) sp.edit().putInt("sleep", s).apply();
                sp.edit().putInt("attentive", a).apply();
                Settings.Secure.putInt(r, SLEEP, -1);
                if (a > 0) Settings.Secure.putInt(r, ATTENTIVE, -1);
            } else {
                Settings.Secure.putInt(r, SLEEP, sp.getInt("sleep", HALF_HOUR));
                int a = sp.getInt("attentive", -1);
                if (a > 0) Settings.Secure.putInt(r, ATTENTIVE, a);
            }
            return true;
        } catch (Exception e) {
            HomeKeyService.log("screen sleep: " + e);
            return false;
        }
    }
}
