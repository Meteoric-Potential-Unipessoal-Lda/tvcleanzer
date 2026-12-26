package com.tvcleanzer.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Parcelable;

/**
 * 3.12: the old way an app puts a shortcut on the home (com.android.launcher.action.INSTALL_SHORTCUT,
 * still sent by many apps on Android 7 and older, and by those that target old Android). The sender
 * needs the INSTALL_SHORTCUT permission (see the manifest).
 */
public final class InstallShortcutReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent data) {
        try {
            Intent target = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
            String name = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
            if (target == null) return;
            Drawable icon = null;
            Parcelable bmp = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
            if (bmp instanceof Bitmap) icon = new BitmapDrawable(c.getResources(), (Bitmap) bmp);
            if (icon == null) {
                Parcelable res = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
                if (res instanceof Intent.ShortcutIconResource) {
                    Intent.ShortcutIconResource r = (Intent.ShortcutIconResource) res;
                    try {
                        android.content.res.Resources rs = c.getPackageManager().getResourcesForApplication(r.packageName);
                        icon = rs.getDrawable(rs.getIdentifier(r.resourceName, null, null), null);
                    } catch (Throwable ignored) {}
                }
            }
            if (icon == null && target.getComponent() != null) {
                try { icon = c.getPackageManager().getActivityIcon(target.getComponent()); } catch (Throwable ignored) {}
            }
            Shortcuts.Item it = new Shortcuts.Item();
            it.kind = "intent";
            it.uri = target.toUri(Intent.URI_INTENT_SCHEME);
            it.label = name == null || name.trim().isEmpty() ? T.t("Ярлык") : name.trim();
            Shortcuts.add(c, it, icon);
        } catch (Throwable t) {
            HomeKeyService.log("install shortcut: " + t);
        }
    }
}
