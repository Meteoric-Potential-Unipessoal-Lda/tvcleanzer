package com.tvcleanzer.launcher;

import android.os.SystemClock;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * 3.08: «Геймпад» of the phone's remote (Alexey Gavr, TCL + a RetroArch build: «добавить в пульт
 * ещё геймпад… каждый раз подключать его к телеку не хочу»).
 *
 * Not part of the launcher app: the phone runs it on the TV over ADB, from a copy of this APK,
 *   exec:CLASSPATH=/data/local/tmp/tvc_pad.apk app_process / com.tvcleanzer.launcher.PadServer
 * so it runs as the shell user, which may inject input into any app (an app may not). The ADB
 * stream is its stdin/stdout:
 *   «d <keycode> <source>»  press and hold,
 *   «u <keycode> <source>»  let go,
 *   «p»                     answered with «p» (3.24: a TV gone to sleep is noticed),
 *   «q»                     quit.
 * A press stays held until its «u»: games read the state of a button, and `input keyevent` can
 * only tap. When the phone goes away stdin ends: everything still held is let go and the process
 * ends, so no button is left stuck in the game.
 */
public final class PadServer {
    private static Object manager;
    private static Method inject;
    /** keycode → {downTime, source} of the keys held now. */
    private static final Map<Integer, long[]> held = new HashMap<>();

    public static void main(String[] args) {
        try {
            init();
        } catch (Throwable t) {
            say("e " + t);
            return;
        }
        say("ok 2");
        if (args.length > 0 && args[0].equals("keys")) watch();
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
            String l;
            while ((l = in.readLine()) != null) {
                l = l.trim();
                lastLine = SystemClock.uptimeMillis();
                if (l.equals("q")) break;
                if (l.equals("p")) { say("p"); continue; } // 3.24: the phone asks whether we are still here
                if (!l.isEmpty()) handle(l);
            }
        } catch (Throwable ignored) {
        }
        releaseAll();
        System.exit(0);
    }

    private static volatile long lastLine;

    /** 3.24: run for the remote's keys, it ends after 90 seconds without one: a phone that left
     *  the Wi-Fi must not leave a process in the memory of a weak TV. */
    private static void watch() {
        lastLine = SystemClock.uptimeMillis();
        Thread t = new Thread(() -> {
            while (SystemClock.uptimeMillis() - lastLine < 90_000) {
                try { Thread.sleep(10_000); } catch (InterruptedException e) { return; }
            }
            System.exit(0);
        });
        t.setDaemon(true);
        t.start();
    }

    /** Android 14 moved injectInputEvent to InputManagerGlobal; before it was InputManager. */
    private static void init() throws Exception {
        Class<?> c;
        Object o;
        try {
            c = Class.forName("android.hardware.input.InputManagerGlobal");
            o = c.getMethod("getInstance").invoke(null);
        } catch (Throwable t) {
            c = Class.forName("android.hardware.input.InputManager");
            o = c.getMethod("getInstance").invoke(null);
        }
        inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        manager = o;
    }

    private static void handle(String l) {
        String[] p = l.split(" ");
        if (p.length < 3) return;
        int code, source;
        try {
            code = Integer.parseInt(p[1]);
            source = Integer.parseInt(p[2]);
        } catch (NumberFormatException e) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (p[0].equals("d")) {
            if (held.containsKey(code)) return;
            held.put(code, new long[]{now, source});
            send(now, now, KeyEvent.ACTION_DOWN, code, source);
        } else if (p[0].equals("u")) {
            long[] h = held.remove(code);
            if (h == null) return;
            send(h[0], now, KeyEvent.ACTION_UP, code, (int) h[1]);
        }
    }

    private static void releaseAll() {
        long now = SystemClock.uptimeMillis();
        for (Map.Entry<Integer, long[]> e : held.entrySet()) {
            send(e.getValue()[0], now, KeyEvent.ACTION_UP, e.getKey(), (int) e.getValue()[1]);
        }
        held.clear();
    }

    private static void send(long down, long at, int action, int code, int source) {
        KeyEvent ev = new KeyEvent(down, at, action, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source);
        try {
            Object ok = inject.invoke(manager, ev, 0); // 0: async, the press does not wait for the app
            if (Boolean.FALSE.equals(ok)) say("f " + code);
        } catch (Throwable t) {
            say("f " + code + " " + t);
        }
    }

    private static void say(String s) {
        System.out.println(s);
        System.out.flush();
    }
}
