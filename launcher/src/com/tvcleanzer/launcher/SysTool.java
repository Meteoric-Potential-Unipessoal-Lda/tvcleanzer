package com.tvcleanzer.launcher;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * 3.10: «Язык и время телевизора» of the phone app (Garchi, an XGIMI projector: the settings
 * offered only Chinese or English and a time zone fixed at +8, «через adb удалось… было бы удобно
 * через меню»).
 *
 * Not part of the launcher app: the phone runs it on the TV over ADB from a copy of this APK,
 *   CLASSPATH=/data/local/tmp/tvc_pad.apk app_process / com.tvcleanzer.launcher.SysTool <cmd> <arg>
 * as the shell user, which may change the configuration and the time zone (an app may not).
 *   locale ru-RU        the system language, at once (as Settings → Language does)
 *   tz Europe/Moscow    the time zone
 * Prints «ok …» or «e …» for the phone.
 */
public final class SysTool {
    public static void main(String[] a) {
        if (a.length < 2) { say("e usage"); return; }
        try {
            if (a[0].equals("locale")) locale(a[1]);
            else if (a[0].equals("tz")) tz(a[1]);
            else say("e unknown " + a[0]);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            say("e " + c);
        }
        System.exit(0);
    }

    private static void locale(String tag) throws Exception {
        Class<?> picker = Class.forName("com.android.internal.app.LocalePicker");
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            Object list = Class.forName("android.os.LocaleList").getMethod("forLanguageTags", String.class).invoke(null, tag);
            picker.getMethod("updateLocales", Class.forName("android.os.LocaleList")).invoke(null, list);
        } else {
            picker.getMethod("updateLocale", Locale.class).invoke(null, Locale.forLanguageTag(tag));
        }
        say("ok locale " + tag);
    }

    private static void tz(String id) throws Exception {
        if (java.util.TimeZone.getTimeZone(id).getID().equals("GMT") && !id.equals("GMT")) {
            say("e unknown zone " + id);
            return;
        }
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Object binder = sm.getMethod("getService", String.class).invoke(null, "alarm");
        Object alarm = Class.forName("android.app.IAlarmManager$Stub").getMethod("asInterface", android.os.IBinder.class)
                .invoke(null, binder);
        Method set = alarm.getClass().getMethod("setTimeZone", String.class);
        set.invoke(alarm, id);
        say("ok tz " + id);
    }

    private static void say(String s) {
        System.out.println(s);
        System.out.flush();
    }
}
