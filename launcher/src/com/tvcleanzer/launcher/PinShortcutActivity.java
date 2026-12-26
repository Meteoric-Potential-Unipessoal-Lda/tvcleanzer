package com.tvcleanzer.launcher;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.widget.Toast;

/**
 * 3.12: Android 8+ asks the TV's home to pin a shortcut (an app's «Добавить на домашний экран»,
 * ShortcutManager.requestPinShortcut). The owner asked for it in that app, so it is taken at once
 * (no second question on the TV) and put at the end of the favourites.
 */
public final class PinShortcutActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 26) take();
        finish();
        overridePendingTransition(0, 0);
    }

    @TargetApi(26)
    private void take() {
        try {
            LauncherApps la = (LauncherApps) getSystemService(Context.LAUNCHER_APPS_SERVICE);
            LauncherApps.PinItemRequest req = la == null ? null : la.getPinItemRequest(getIntent());
            if (req == null || !req.isValid() || req.getRequestType() != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                HomeKeyService.log("pin shortcut: not a shortcut request");
                return;
            }
            ShortcutInfo si = req.getShortcutInfo();
            if (si == null) return;
            Drawable icon = null;
            try { icon = la.getShortcutIconDrawable(si, DisplayMetrics.DENSITY_XHIGH); } catch (Throwable ignored) {}
            if (!req.accept()) {
                HomeKeyService.log("pin shortcut: the system did not let it in");
                return;
            }
            Shortcuts.Item it = new Shortcuts.Item();
            it.kind = "pin";
            it.pkg = si.getPackage();
            it.scId = si.getId();
            CharSequence l = si.getShortLabel();
            if (l == null || l.length() == 0) l = si.getLongLabel();
            it.label = l == null ? si.getId() : l.toString();
            Shortcuts.add(this, it, icon);
            Toast.makeText(this, T.f("«{0}» на главном экране", it.label), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            HomeKeyService.log("pin shortcut: " + t);
        }
    }
}
