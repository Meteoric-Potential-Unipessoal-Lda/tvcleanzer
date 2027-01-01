package com.bytv.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * HOME shim for Chinese Xiaomi TVs. The firmware only lets whitelisted package names hold the Home
 * button; com.bytv.launcher is on that list. This activity has no UI (Theme.NoDisplay): it opens the
 * real TVCleanzer Launcher's home screen and finishes at once, so the Home button lands on our
 * launcher. The real launcher (com.tvcleanzer.launcher) stays installed and is what the phone app
 * configures — this shim is only the doorway past Xiaomi's HOME filter.
 */
public class HomeActivity extends Activity {

    private static final String REAL_PKG = "com.tvcleanzer.launcher";
    private static final String REAL_HOME = "com.tvcleanzer.launcher.HomeActivity";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        open();
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        open();
        finish();
    }

    private void open() {
        // Prefer the exact home activity; fall back to the package's launch intent so a renamed
        // or moved HomeActivity still brings the launcher up rather than a black screen.
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setClassName(REAL_PKG, REAL_HOME);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(REAL_PKG);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
            }
        } catch (Exception ignored) {
        }
    }
}
