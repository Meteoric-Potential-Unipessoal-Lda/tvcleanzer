package com.tvcleanzer.launcher;

import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

/**
 * 3.12 «Выключить изображение»: a black screen over everything while the sound goes on (proninmkb,
 * 4PDA: «как повесить на кнопку отключение изображения?» — radio, music, a match to listen to).
 * Drawn by the Home key service as its own overlay; any remote key takes it away. Started by a
 * remote key («Кнопки пульта») or by the phone's remote (ConfigReceiver --es screen off).
 * The panel's light stays on: Android gives apps no way to switch the backlight itself.
 */
final class Blackout {
    private Blackout() {}

    private static View view;
    private static WindowManager wm;
    /** The key that switched it on: its own release is not «bring it back». */
    static boolean skipUp;
    private static final Handler H = new Handler(Looper.getMainLooper());

    static boolean on() { return view != null; }

    static void show(HomeKeyService s) { show(s, true); }

    static void show(final HomeKeyService s, final boolean byKey) {
        H.post(() -> {
            if (view != null || s == null || android.os.Build.VERSION.SDK_INT < 22) return;
            try {
                wm = (WindowManager) s.getSystemService(android.content.Context.WINDOW_SERVICE);
                View v = new View(s);
                v.setBackgroundColor(0xFF000000);
                v.setFocusable(false);
                v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                        PixelFormat.OPAQUE);
                wm.addView(v, lp);
                view = v;
                skipUp = byKey;
                s.updateKeyFilter(); // the keys must reach us to bring the picture back
                HomeKeyService.log("blackout: on" + (byKey ? " (key)" : " (phone)"));
            } catch (Throwable t) {
                view = null;
                HomeKeyService.log("blackout: " + t);
            }
        });
    }

    static void off() {
        H.post(() -> {
            View v = view;
            view = null;
            skipUp = false;
            if (v != null && wm != null) {
                try { wm.removeViewImmediate(v); } catch (Throwable ignored) {}
                HomeKeyService.log("blackout: off");
            }
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
        });
    }
}
