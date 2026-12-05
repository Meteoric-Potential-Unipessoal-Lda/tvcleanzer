package com.tvcleanzer.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 2.39: «Время на сегодня закончилось» / «Пора спать» over everything in the kids mode (the
 * approved mockup). Back does nothing; Home brings the home, which sends it here again. «Продлить
 * по PIN» gives +15 / +30 min / +1 h / to the end of the day; at bedtime «Открыть по PIN» opens
 * the TV until the bedtime ends. Goes away by itself when the phone gives more time.
 */
public class KidsLockActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int shownState = -1;
    private long startedAt;

    /** Shows it (from the Home-key service or the home), at most once a second. */
    static void show(Context c, String why) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastShown < 1000) return;
        lastShown = now;
        HomeKeyService.log("kids: locked (" + why + ")");
        try {
            c.startActivity(new Intent(c, KidsLockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Throwable t) {
            HomeKeyService.log("kids: lock screen failed " + t);
        }
    }
    private static long lastShown;
    static volatile boolean up;

    private final Runnable check = new Runnable() {
        @Override public void run() {
            int st = KidsTime.state(KidsLockActivity.this);
            if (st == KidsTime.FREE) { leave(); return; }
            if (st != shownState) build(st);
            ui.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        startedAt = android.os.SystemClock.uptimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        up = true;
        ui.removeCallbacks(check);
        ui.post(check);
    }

    @Override
    protected void onPause() {
        up = false;
        ui.removeCallbacks(check);
        super.onPause();
    }

    private void leave() {
        Intent home = new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(home); } catch (Throwable ignored) {}
        finish();
    }

    private void build(final int st) {
        shownState = st;
        Prefs prefs = new Prefs(this);
        Skin skin = prefs.skin();
        boolean bed = st == KidsTime.BEDTIME;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.6f);
        bg.setColors(new int[]{Skin.mix(0xFF0B1020, skin.accent, 0.18f), 0xFF05070D});
        root.setBackground(bg);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(getResources().getIdentifier(bed ? "kids_moon" : "kids_timer", "drawable", getPackageName()));
        icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int ip = Ui.dp(this, 26);
        icon.setPadding(ip, ip, ip, ip);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x0FFFFFFF);
        ring.setStroke(Ui.dp(this, 2), Ui.withAlpha(skin.accent, 0x99));
        icon.setBackground(ring);
        int is = Ui.dp(this, 110);
        root.addView(icon, new LinearLayout.LayoutParams(is, is));

        TextView title = Ui.text(this, 34, 0xFFFFFFFF, "sans-serif-medium");
        title.setGravity(Gravity.CENTER);
        title.setText(bed ? T.t("Пора спать") : T.t("Время на сегодня закончилось"));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Ui.dp(this, 20);
        root.addView(title, tl);

        TextView sub = Ui.text(this, 17, 0xB8FFFFFF, "sans-serif");
        sub.setGravity(Gravity.CENTER);
        String until = KidsTime.hhmm(KidsTime.bedTo(prefs));
        sub.setText(bed ? T.f("Телевизор снова можно будет включить в {0}", until)
                : T.f("Завтра с {0} снова можно смотреть", until));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = Ui.dp(this, 8);
        root.addView(sub, sl);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        View more = button(bed ? T.t("Открыть по PIN") : T.t("Продлить по PIN"), skin);
        more.setOnClickListener(v -> askPin(bed));
        View off = button(T.t("Выключить телевизор"), skin);
        off.setOnClickListener(v -> powerOff());
        btns.addView(more);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-2, -2);
        ol.leftMargin = Ui.dp(this, 14);
        btns.addView(off, ol);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.topMargin = Ui.dp(this, 28);
        root.addView(btns, bl);

        TextView hint = Ui.text(this, 12, 0x73FFFFFF, "sans-serif");
        hint.setText(T.t("Кнопки «Назад» и «Домой» этот экран не закрывают"));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.topMargin = Ui.dp(this, 14);
        root.addView(hint, hl);

        setContentView(root);
        more.requestFocus();
    }

    private View button(String text, Skin skin) {
        final TextView t = Ui.text(this, 17, 0xFFFFFFFF, "sans-serif-medium");
        t.setText(text);
        t.setPadding(Ui.dp(this, 24), Ui.dp(this, 13), Ui.dp(this, 24), Ui.dp(this, 13));
        final float r = Ui.dp(this, 14);
        final int sel = skin.accent, ink = Ui.ink(sel);
        t.setBackground(Ui.round(0x14FFFFFF, r));
        t.setFocusable(true);
        t.setClickable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false);
        t.setOnFocusChangeListener((v, has) -> {
            v.setBackground(Ui.round(has ? sel : 0x14FFFFFF, r));
            t.setTextColor(has ? ink : 0xFFFFFFFF);
            v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(150).start();
        });
        return t;
    }

    private void askPin(final boolean bed) {
        final Prefs p = new Prefs(this);
        if (!p.hasPin()) { leave(); return; }
        Pin.ask(this, T.t("PIN родителя"), pin -> {
            if (!p.checkPin(pin)) {
                Toast.makeText(this, T.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (bed) {
                KidsTime.openBedtime(this, p);
                leave();
                return;
            }
            final int[] mins = {15, 30, 60, -1};
            Ui.menu(this, T.t("Продлить на сколько?"), new String[]{T.f("+{0} мин", 15), T.f("+{0} мин", 30),
                    T.f("+{0} ч", 1), T.t("До конца дня")}, i -> {
                KidsTime.extend(this, p, mins[i]);
                leave();
            });
        });
    }

    private void powerOff() {
        HomeKeyService s = HomeKeyService.running;
        boolean ok = false;
        try {
            if (s != null) ok = s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
        } catch (Throwable ignored) {}
        if (!ok) Toast.makeText(this, T.t("Выключите телевизор кнопкой питания на пульте"), Toast.LENGTH_LONG).show();
    }

    @Override
    public void onBackPressed() {
        // stays: the time is over
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        // keys that would lead elsewhere are not let through (the Home key is the service's)
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_APP_SWITCH || k == KeyEvent.KEYCODE_MENU
                || k == KeyEvent.KEYCODE_SEARCH || k == KeyEvent.KEYCODE_SETTINGS) {
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
