package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.OutputStream;

/** 3.33: «Настройки» → «Система» → «Обновление лаунчера»: checks, downloads, hands over to Android's
 *  own installer (which asks the owner). See LauncherUpdate. */
public class UpdateActivity extends Activity {
    private static final String INSTALLED = "com.tvcleanzer.launcher.UPDATED";
    private static final int CHECK = 0, NEWEST = 1, OFFER = 2, PERMIT = 3, LOAD = 4, NO_NET = 5, FAILED = 6;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private LinearLayout body;
    private ProgressBar bar;
    private LauncherUpdate.Found found;
    private int stage;
    private boolean gone;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        IntentFilter f = new IntentFilter(INSTALLED);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(installed, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installed, f);
        check();
    }

    @Override
    protected void onDestroy() {
        gone = true;
        main.removeCallbacksAndMessages(null);
        try { unregisterReceiver(installed); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (stage == PERMIT && canInstall()) load(); // back from «Разрешить»
    }

    private boolean canInstall() {
        return android.os.Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void check() {
        show(CHECK);
        new Thread(() -> {
            try {
                final LauncherUpdate.Found f = LauncherUpdate.latest();
                main.post(() -> {
                    found = f;
                    show(f.code > LauncherUpdate.current(this) ? OFFER : NEWEST);
                });
            } catch (Throwable e) {
                HomeKeyService.log("update: " + e);
                main.post(() -> show(NO_NET));
            }
        }).start();
    }

    private void load() {
        if (!canInstall()) { show(PERMIT); return; }
        show(LOAD);
        new Thread(() -> {
            try {
                File apk = LauncherUpdate.download(this, found, pc -> main.post(() -> { if (bar != null) bar.setProgress(pc); }));
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(getPackageName());
                int id = pi.createSession(sp);
                PackageInstaller.Session s = pi.openSession(id);
                OutputStream o = s.openWrite("launcher", 0, apk.length());
                LauncherUpdate.write(apk, o);
                s.fsync(o);
                o.close();
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent done = PendingIntent.getBroadcast(this, id, new Intent(INSTALLED).setPackage(getPackageName()), fl);
                s.commit(done.getIntentSender());
                s.close();
                //noinspection ResultOfMethodCallIgnored
                apk.delete(); // the session has its own copy
                HomeKeyService.log("update: " + found.name + " handed to the installer");
            } catch (Throwable e) {
                HomeKeyService.log("update: " + e);
                main.post(() -> show(FAILED));
            }
        }).start();
    }

    private final BroadcastReceiver installed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                // the installer's screen is not a stock screen to be replaced
                HomeKeyService.quiet(120_000);
                if (confirm != null) try { startActivity(confirm); } catch (Exception e) { show(FAILED); }
                return;
            }
            HomeKeyService.log("update: installer status " + st + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            // on success Android has stopped us already; anything read here is «no»
            if (st != PackageInstaller.STATUS_SUCCESS) show(FAILED);
        }
    };

    private void show(int s) {
        stage = s;
        if (gone) return;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.52f));
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(Ui.dp(this, 28), Ui.dp(this, 40), Ui.dp(this, 28), Ui.dp(this, 18));
        p.setBackgroundColor(Ui.panel(prefs.skin(), new int[]{0x99, 0xB3, 0xCC, 0xDD, 0xEE, 0xFF}[prefs.panelDim()]));
        root.addView(p, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.48f));
        TextView title = Ui.text(this, 26, 0xFFFFFFFF, "sans-serif-medium");
        title.setText(T.t("Обновление лаунчера"));
        p.addView(title);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = Ui.dp(this, 16);
        p.addView(body, lp);
        TextView foot = Ui.text(this, 12, 0xB8FFFFFF, "sans-serif");
        foot.setText(T.t("ОК — выбрать · Назад — закрыть"));
        p.addView(foot);
        bar = null;
        String mine = version(LauncherUpdate.current(this));
        TextView first = null;
        switch (s) {
            case CHECK:
                body.addView(new ProgressBar(this), new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
                break;
            case NEWEST:
                line(T.f("У вас последняя версия: {0}", mine));
                break;
            case OFFER:
                line(T.f("Вышла версия {0}, у вас {1}. Настройки сохранятся.", found.name, mine));
                first = button(T.t("Обновить"), this::load);
                break;
            case PERMIT:
                line(T.t("Чтобы обновить лаунчер, разрешите установку из TVCleanzer Launcher. Это нужно один раз."));
                first = button(T.t("Разрешить"), () -> {
                    try {
                        HomeKeyService.quiet(120_000);
                        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        show(FAILED);
                    }
                });
                break;
            case LOAD:
                bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100);
                body.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 10)));
                line(T.t("Телевизор спросит разрешение на установку — нажмите «Установить»."));
                break;
            case NO_NET:
                line(T.t("Не получилось проверить. Посмотрите, есть ли интернет и верная ли дата на телевизоре."));
                first = button(T.t("Попробовать ещё раз"), this::check);
                break;
            default:
                line(T.t("Обновление не установилось. Попробуйте ещё раз или обновите лаунчер с телефона в TVCleanzer."));
                first = button(T.t("Попробовать ещё раз"), this::check);
        }
        setContentView(root);
        if (first != null) first.requestFocus();
    }

    /** 333 → «3.33», as everywhere. */
    static String version(int code) {
        return code / 100 + "." + String.format(java.util.Locale.ROOT, "%02d", code % 100);
    }

    private void line(String text) {
        TextView t = Ui.text(this, 17, 0xE6FFFFFF, "sans-serif");
        t.setSingleLine(false);
        t.setEllipsize(null);
        t.setLineSpacing(0, 1.15f);
        t.setText(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = lp.bottomMargin = Ui.dp(this, 8);
        body.addView(t, lp);
    }

    private TextView button(String text, final Runnable action) {
        final TextView t = Ui.text(this, 18, 0xFFFFFFFF, "sans-serif-medium");
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        t.setFocusable(true);
        t.setClickable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false);
        final float r = Ui.dp(this, 14);
        t.setBackground(Ui.round(0x33FFFFFF, r));
        t.setOnFocusChangeListener((v, has) -> {
            int sel = prefs.selColor();
            v.setBackground(Ui.round(has ? sel : 0x33FFFFFF, r));
            t.setTextColor(has ? Ui.ink(sel) : 0xFFFFFFFF);
        });
        t.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        body.addView(t, lp);
        return t;
    }
}
