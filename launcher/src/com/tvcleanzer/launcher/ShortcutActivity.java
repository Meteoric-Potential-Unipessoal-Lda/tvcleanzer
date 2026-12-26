package com.tvcleanzer.launcher;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/** 3.12: opens a shortcut (see {@link Shortcuts}) and is gone. Every place that starts an app by
 *  its intent (the home, «Запущенные», voice) starts a shortcut through here. Not exported: only
 *  the launcher itself opens it. */
public final class ShortcutActivity extends Activity {
    static final String KEY = "key";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String key = getIntent() != null ? getIntent().getStringExtra(KEY) : null;
        Shortcuts.Item it = Shortcuts.find(this, key);
        if (it == null || !Shortcuts.open(this, it)) {
            Toast.makeText(this, "pin".equals(it != null ? it.kind : "")
                    ? T.t("Этот ярлык открывается, только когда лаунчер TVCleanzer — главный экран ТВ")
                    : T.t("Ярлык больше не открывается: удалите его и добавьте снова"), Toast.LENGTH_LONG).show();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
