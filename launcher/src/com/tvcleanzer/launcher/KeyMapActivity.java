package com.tvcleanzer.launcher;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * «Кнопки пульта»: a remote button (Netflix, Prime Video, an app key without a use) opens an
 * app of the owner's choice (a review asked for YouTube on the Netflix key). The button is
 * learned through the Home key service; buttons the firmware keeps for itself never reach it,
 * and then the screen says so. Keys of navigation, volume and power can't be taken.
 */
public class KeyMapActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private LinearLayout list;
    private TextView status;
    private int learned = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.background(prefs.skin()));
        int pad = Math.round(getResources().getDisplayMetrics().widthPixels * 0.05f);
        root.setPadding(pad, pad, pad, pad);
        TextView title = Ui.text(this, 34, 0xFFFFFFFF, "sans-serif-medium");
        title.setText(T.t("Кнопки пульта"));
        root.addView(title);
        status = Ui.text(this, 16, 0x99FFFFFF, "sans-serif");
        status.setSingleLine(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(this, 8);
        slp.bottomMargin = Ui.dp(this, 20);
        root.addView(status, slp);
        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        showMappings();
    }

    @Override
    protected void onDestroy() {
        HomeKeyService.learn = null;
        HomeKeyService s = HomeKeyService.running;
        if (s != null) s.updateKeyFilter();
        super.onDestroy();
    }

    /** 2.72: back from the TV's list of services — the hint and the «Включить» row go once it is on. */
    @Override
    protected void onResume() {
        super.onResume();
        if (list != null && learned < 0 && HomeKeyService.learn == null) showMappings();
    }

    private void showMappings() {
        learned = -1;
        HomeKeyService.learn = null;
        list.removeAllViews();
        // 2.94: Yandex TV throws every outside accessibility service out at once, and has no list of
        // services to switch it on in (DEXP 24HEY1-W: «Включить» found no screen, «назначить не
        // даёт, пишет что лаунчер не главный», 23.12.2026). Said as it is; Home is caught by the watch.
        if (HomeKeyService.running == null && Policy.YANDEX.equals(Policy.platform(this))) {
            status.setText(T.t("На Яндекс ТВ прошивка сразу отключает службы сторонних приложений, поэтому назначить кнопки пульта нельзя. Кнопку «Домой» лаунчер ловит сам."));
            return;
        }
        status.setText(HomeKeyService.running == null
                // 2.72: says where on the phone, and the row below opens the TV's own list of
                // services. It said «на вкладке „Лаунчер“», where nothing has that name: an owner
                // (and the author) looked for a switch and found none
                ? T.f("Нужна служба кнопки «Домой» TVCleanzer. Включите её строкой ниже или с телефона: «{0}» → «{1}» → «{2}».",
                        T.t("Лаунчер"), T.t("Лаунчер на телевизоре"), T.t("Сделать главным ещё раз"))
                : T.t("Кнопка пульта может открывать любое приложение. ОК на строке — убрать назначение."));
        if (HomeKeyService.running == null) {
            row(T.t("Кнопка «Домой» всегда сюда"), T.t("Включить"), () -> {
                android.widget.Toast.makeText(this, T.t("Включите «TVCleanzer Launcher» в списке служб"),
                        android.widget.Toast.LENGTH_LONG).show();
                try {
                    startActivity(new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    HomeKeyService.log("keys: no accessibility settings: " + e);
                }
            });
        }
        row(T.t("Назначить кнопку"), "+", this::learn);
        Map<Integer, String> map = prefs.keyMap();
        List<Integer> codes = new ArrayList<>(map.keySet());
        Collections.sort(codes);
        for (final int code : codes) {
            final String pkg = map.get(code);
            row(keyName(code), appName(pkg), () -> {
                prefs.removeKey(code);
                HomeKeyService s = HomeKeyService.running;
                if (s != null) s.updateKeyFilter();
                showMappings();
            });
        }
        list.getChildAt(0).requestFocus();
    }

    /** Waits for one press of the remote button to be assigned. */
    private void learn() {
        HomeKeyService s = HomeKeyService.running;
        if (s == null) { showMappings(); return; }
        list.removeAllViews();
        status.setText(T.t("Нажмите на пульте кнопку, которую хотите назначить…"));
        HomeKeyService.learn = code -> ui.post(() -> picked(code));
        s.updateKeyFilter();
        ui.postDelayed(() -> {
            if (learned < 0 && HomeKeyService.learn != null) {
                HomeKeyService.learn = null;
                status.setText(T.t("Кнопка не дошла до лаунчера: телевизор оставляет её себе. Попробуйте другую."));
                row(T.t("Назад"), "", this::showMappings);
                list.getChildAt(0).requestFocus();
            }
        }, 12_000);
    }

    private void picked(int code) {
        if (learned >= 0) return;
        if (!HomeKeyService.remappable(code)) {
            status.setText(T.f("Эту кнопку ({0}) занять нельзя: она нужна для управления. Нажмите другую.", keyName(code)));
            return; // still listening
        }
        learned = code;
        HomeKeyService.learn = null;
        status.setText(T.f("Кнопка {0}: какое приложение открывать?", keyName(code)));
        list.removeAllViews();
        // 2.29: voice — Google's voice window, what is said becomes a TV action
        // 2.59: the remote's own voice key given to our «Голос» no longer opens the TV's assistant
        // (owners took it for «the launcher broke the voice search»): said before it is chosen
        final int kc = code < HomeKeyService.SCAN_BASE ? code : 0;
        final boolean ownVoice = kc == android.view.KeyEvent.KEYCODE_SEARCH
                || kc == android.view.KeyEvent.KEYCODE_VOICE_ASSIST || kc == android.view.KeyEvent.KEYCODE_ASSIST;
        row("🎤 " + T.t("Голос"), ownVoice ? T.t("Родной голосовой поиск на этой кнопке перестанет работать")
                : T.t("Команды голосом"), () -> {
            prefs.putKey(code, "voice:");
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
            showMappings();
        });
        // 3.12: the picture off, the sound on (proninmkb, 4PDA: «повесить на кнопку отключение
        // изображения»); any key brings it back. The phone's remote has the same button.
        row(T.t("Выключить изображение"), T.t("Экран чёрный, звук идёт; любая кнопка — обратно"), () -> {
            prefs.putKey(code, "screenoff:");
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
            showMappings();
        });
        // 2.53: running apps — one key to jump between them (Ragimov, chat)
        row(T.t("Запущенные"), T.t("Переключение между приложениями"), () -> {
            prefs.putKey(code, "recents:");
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
            showMappings();
        });
        // 1.73: a TV input too — «ТВ», HDMI 1, HDMI 2… (Ivan Ivanovich: an intercom on HDMI,
        // switched to by one button)
        try {
            for (final Inputs.Item in : Inputs.load(this)) {
                row(in.label, T.t("Источник"), () -> {
                    prefs.putKey(code, "input:" + in.id);
                    HomeKeyService s = HomeKeyService.running;
                    if (s != null) s.updateKeyFilter();
                    showMappings();
                });
            }
        } catch (Throwable ignored) {}
        List<AppEntry> apps = AppEntry.loadAll(this);
        Collections.sort(apps, (a, b) -> a.label.compareToIgnoreCase(b.label));
        for (final AppEntry a : apps) {
            if (a.pkg.equals(getPackageName())) continue;
            row(a.label, "", () -> {
                prefs.putKey(code, a.pkg);
                HomeKeyService s = HomeKeyService.running;
                if (s != null) s.updateKeyFilter();
                showMappings();
            });
        }
        if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && (learned >= 0 || HomeKeyService.learn != null)) {
            showMappings();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private String appName(String pkg) {
        if (pkg.startsWith("voice:")) return T.t("Голос");
        if (pkg.startsWith("recents:")) return T.t("Запущенные");
        if (pkg.startsWith("screenoff:")) return T.t("Выключить изображение");
        if (pkg.startsWith("input:")) {
            String id = pkg.substring(6);
            try {
                for (Inputs.Item it : Inputs.load(this)) if (it.id.equals(id)) return it.label;
            } catch (Throwable ignored) {}
            return T.t("Источник");
        }
        try {
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    static String keyName(int code) {
        if (code >= HomeKeyService.SCAN_BASE) return T.f("Кнопка {0}", "#" + (code - HomeKeyService.SCAN_BASE));
        String s = KeyEvent.keyCodeToString(code);
        if (s.startsWith("KEYCODE_")) s = s.substring(8);
        return s.replace('_', ' ');
    }

    private void row(String name, String value, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = Ui.dp(this, 22), pv = Ui.dp(this, 14);
        row.setPadding(ph, pv, ph, pv);
        row.setFocusable(true);
        row.setClickable(true);
        float radius = Ui.dp(this, 14);
        row.setBackground(Ui.round(0x14FFFFFF, radius));
        TextView n = Ui.text(this, 19, 0xFFFFFFFF, "sans-serif-medium");
        n.setText(name);
        TextView v = Ui.text(this, 17, 0x99FFFFFF, "sans-serif");
        v.setText(value);
        row.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(v);
        final int sel = Ui.sel(this), ink = Ui.ink(sel); // 2.05: «Цвет выделения»
        row.setOnFocusChangeListener((x, has) -> {
            x.setBackground(Ui.round(has ? sel : 0x14FFFFFF, radius));
            n.setTextColor(has ? ink : 0xFFFFFFFF);
            v.setTextColor(has ? (ink & 0xFFFFFF) | 0xCC000000 : 0x99FFFFFF);
        });
        row.setOnClickListener(x -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(this, 8);
        list.addView(row, lp);
    }
}
