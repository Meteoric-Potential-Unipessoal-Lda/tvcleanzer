package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 2.01: «Защищённое соединение» right on the TV. A QR code and the 4-digit code; the owner
 *  confirms on the phone in the partner's bot; the TV asks the partner's API itself, puts Happ
 *  on and hands it the profile. The same see-through panel as the launcher's settings. */
public class SecureActivity extends Activity {
    private static final int OFFER = 0, LOADING = 1, CODE = 2, PERMIT = 3, INSTALL = 4, DONE = 5, EXPIRED = 6, FAILED = 7;
    private static final String INSTALLED = "com.tvcleanzer.launcher.HAPP_INSTALLED";

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private LinearLayout panel, body;
    private int stage = OFFER;
    private boolean destroyed, slideIn = true, polling;

    private PartnerTv.Config config;
    private PartnerTv.Session session;
    private String deepLink, happPkg, failText, statusText;
    private boolean confirmed;
    private int installPc = -1;
    private TextView statusView;
    private ProgressBar bar;
    private boolean routed;
    private String tvCodeNote;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        IntentFilter f = new IntentFilter(INSTALLED);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(installed, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installed, f);
        show(OFFER);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        try { unregisterReceiver(installed); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // back from «Разрешить установку»: go on
        if (stage == PERMIT && canInstall()) install();
        if (stage == CODE && session != null) { main.removeCallbacks(pollTick); main.post(pollTick); }
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    // ── screens ──────────────────────────────────────────────────────────────

    private void show(int s) {
        stage = s;
        if (destroyed) return;
        Skin skin = prefs.skin();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.52f));
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(Ui.dp(this, 28), Ui.dp(this, 40), Ui.dp(this, 28), Ui.dp(this, 18)); // 2.06: higher again (Alexander: «текст "Настройки" выше»)
        p.setBackgroundColor(Ui.panel(prefs.skin(), new int[]{0x99, 0xB3, 0xCC, 0xDD, 0xEE, 0xFF}[prefs.panelDim()]));
        panel = p;
        root.addView(p, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.48f));
        TextView title = Ui.text(this, 26, 0xFFFFFFFF, "sans-serif-medium");
        title.setText(T.t("Защищённое соединение"));
        p.addView(title);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Ui.dp(this, 16);
        p.addView(body, blp);
        TextView foot = Ui.text(this, 12, 0xB8FFFFFF, "sans-serif");
        foot.setText(T.t("ОК — выбрать · Назад — закрыть"));
        p.addView(foot);
        statusView = null;
        bar = null;
        switch (s) {
            case OFFER: offer(skin); break;
            case LOADING: line(T.t("Получаем код…"), 17, 0xE6FFFFFF); spinner(); break;
            case CODE: code(skin); break;
            case PERMIT: permit(); break;
            case INSTALL: installing(); break;
            case DONE: done(skin); break;
            case EXPIRED: expired(); break;
            default: failed(); break;
        }
        setContentView(root);
        if (slideIn) {
            slideIn = false;
            if (prefs.anim() != 2) {
                p.setTranslationX(getResources().getDisplayMetrics().widthPixels * 0.48f);
                p.animate().translationX(0).setDuration(280)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
            }
        } else if (prefs.anim() != 2) {
            body.setTranslationX(Ui.dp(this, 50));
            body.setAlpha(0f);
            body.animate().translationX(0).alpha(1f).setDuration(220).start();
        }
        View first = firstFocusable(body);
        if (first != null) first.requestFocus();
    }

    private void offer(Skin skin) {
        line(T.t("Зарубежные приложения на телевизоре работают стабильно, российские идут напрямую."), 17, 0xE6FFFFFF);
        gap(14);
        note(skin, T.t("Настраивается с телефона за минуту: наведите камеру на QR-код"));
        note(skin, T.t("Приложение Happ телевизор поставит сам"));
        note(skin, T.t("Пробный период и условия — в Telegram-боте партнёра"));
        gap(16);
        button(T.t("Подключить"), true, this::begin);
        gap(10);
        line(T.t("Партнёрский сервис. TVCleanzer не видит ваш трафик."), 12, 0x99FFFFFF);
    }

    private void code(Skin skin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int q = Ui.dp(this, 200);
        QrView qr = new QrView(this, QrCode.encode(session.qrUrl));
        row.addView(qr, new LinearLayout.LayoutParams(q, q));
        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = Ui.dp(this, 20);
        row.addView(steps, slp);
        steps.addView(wrap(T.t("1. Наведите камеру телефона на QR-код и откройте Telegram"), 14, 0xFFFFFFFF));
        TextView s2 = wrap(T.t("2. В боте нажмите этот код:"), 14, 0xFFFFFFFF);
        s2.setPadding(0, Ui.dp(this, 8), 0, 0);
        steps.addView(s2);
        TextView big = Ui.text(this, 52, skin.accent, "sans-serif-medium");
        big.setLetterSpacing(0.18f);
        big.setText(session.confirmCode);
        steps.addView(big);
        TextView s3 = wrap(T.t("3. Включите пробный период или выберите срок"), 14, 0xFFFFFFFF);
        s3.setPadding(0, Ui.dp(this, 4), 0, 0);
        steps.addView(s3);
        body.addView(row);
        gap(14);
        statusView = wrap(statusText(), 14, 0xE6FFFFFF);
        body.addView(statusView);
        gap(10);
        line(T.t("Нет Telegram? На странице по QR-коду есть «Настроить вручную»."), 12, 0x99FFFFFF);
        gap(12);
        button(T.t("Новый код"), false, this::begin);
    }

    private String statusText() {
        if (statusText != null) return statusText;
        return confirmed ? T.t("Код подтверждён. Включите пробный период или оплатите в боте…")
                : T.t("Ждём, когда вы нажмёте код в боте…");
    }

    private void permit() {
        line(T.t("Чтобы поставить приложение Happ, телевизору нужно разрешить установку из TVCleanzer Launcher. Это нужно один раз."), 16, 0xE6FFFFFF);
        gap(16);
        button(T.t("Разрешить"), true, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                failText = T.t("Этот телевизор не открывает разрешение на установку. Поставьте Happ из TVCleanzer на телефоне.");
                show(FAILED);
            }
        });
    }

    private void installing() {
        line(T.t("Ставим приложение Happ"), 18, 0xFFFFFFFF);
        gap(14);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(Math.max(0, installPc));
        body.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 10)));
        gap(14);
        line(T.t("Телевизор спросит разрешение на установку — нажмите «Установить»."), 15, 0xD9FFFFFF);
    }

    private void done(Skin skin) {
        line(T.t("Готово, профиль добавлен в Happ"), 20, 0xFFFFFFFF);
        gap(10);
        line(T.t("Откройте Happ и нажмите «Подключить». В первый раз Android спросит разрешение — нажмите «ОК»."), 15, 0xD9FFFFFF);
        gap(16);
        button(T.t("Открыть Happ"), true, () -> {
            Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(happPkg);
            if (i == null) i = getPackageManager().getLaunchIntentForPackage(happPkg);
            if (i != null) try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
        });
        gap(8);
        if (config != null && config.routingB64 != null) {
            button(routed ? T.t("Умная маршрутизация добавлена") : T.t("Умная маршрутизация: добавить"), false, () -> {
                if (view("happ://routing/onadd/" + config.routingB64)) routed = true;
                show(DONE);
            });
            line(T.t("Российские сервисы напрямую, зарубежные — через защищённое соединение"), 12, 0x99FFFFFF);
            gap(8);
        }
        if (tvCodeNote != null) {
            line(tvCodeNote, 13, 0xE6FFFFFF);
            gap(6);
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        final EditText in = new EditText(this);
        in.setHint(T.t("Код из Happ"));
        in.setHintTextColor(0x80FFFFFF);
        in.setTextColor(0xFFFFFFFF);
        in.setSingleLine(true);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        r.addView(in, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView send = button(null, T.t("Отправить"), false, () -> sendCode(in.getText().toString()));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.leftMargin = Ui.dp(this, 10);
        r.addView(send, sp);
        line(T.t("Не добавилось? В Happ: «+» → «Поделиться с ТВ» → «Поделиться через Веб», введите 5 знаков:"), 12, 0x99FFFFFF);
        body.addView(r);
    }

    private void expired() {
        line(T.t("Код устарел"), 20, 0xFFFFFFFF);
        gap(10);
        line(T.t("Код действует 15 минут. Получите новый — профиль, если уже оформлен, никуда не денется."), 15, 0xD9FFFFFF);
        gap(16);
        button(T.t("Новый код"), true, this::begin);
    }

    private void failed() {
        line(failText == null ? T.t("Не получилось. Проверьте интернет на телевизоре и попробуйте ещё раз.") : failText, 16, 0xE6FFFFFF);
        gap(16);
        button(T.t("Попробовать ещё раз"), true, this::begin);
    }

    // ── steps ────────────────────────────────────────────────────────────────

    private void begin() {
        main.removeCallbacks(pollTick);
        session = null;
        deepLink = null;
        confirmed = false;
        statusText = null;
        show(LOADING);
        new Thread(() -> {
            try {
                if (config == null) config = PartnerTv.config();
                PartnerTv.Session s = PartnerTv.start();
                main.post(() -> {
                    session = s;
                    show(CODE);
                    main.postDelayed(pollTick, 3000);
                });
            } catch (PartnerTv.Fail f) {
                fail(f.status == 429 || f.status == 503 ? T.t("Сервис сейчас занят. Попробуйте через минуту.")
                        : T.t("Не получилось получить код. Попробуйте ещё раз."));
            } catch (Exception e) {
                fail(null);
            }
        }).start();
    }

    private void fail(String text) {
        main.post(() -> { failText = text; show(FAILED); });
    }

    private final Runnable pollTick = new Runnable() {
        @Override public void run() {
            if (destroyed || stage != CODE || session == null || polling) return;
            if (System.currentTimeMillis() > session.expiresAtMs) { show(EXPIRED); return; }
            polling = true;
            final PartnerTv.Session s = session;
            new Thread(() -> {
                int next = 3000;
                try {
                    PartnerTv.Poll p = PartnerTv.poll(s.pollToken);
                    next = p.pollAfterMs;
                    main.post(() -> {
                        polling = false;
                        if (s != session) return;
                        if ("ready".equals(p.status)) { deepLink = p.deepLink; ready(); return; }
                        if ("expired".equals(p.status)) { show(EXPIRED); return; }
                        statusText = null;
                        if (p.confirmed != confirmed) { confirmed = p.confirmed; }
                        if (statusView != null) statusView.setText(statusText());
                    });
                } catch (PartnerTv.Fail f) {
                    if (f.status == 410 || f.status == 401) { main.post(() -> { polling = false; show(EXPIRED); }); return; }
                    next = 6000;
                    main.post(() -> polling = false);
                } catch (Exception e) {
                    next = 6000;
                    main.post(() -> {
                        polling = false;
                        statusText = T.t("Нет связи с сервисом, пробуем ещё…");
                        if (statusView != null) statusView.setText(statusText);
                        statusText = null;
                    });
                }
                final int d = next;
                main.postDelayed(this, d);
            }).start();
        }
    };

    /** The profile is ready: Happ on the TV, then the link into it. */
    private void ready() {
        main.removeCallbacks(pollTick);
        happPkg = installedHapp();
        if (happPkg != null) { deliver(); return; }
        if (config == null || config.apkUrl == null) {
            failText = T.t("Не получилось узнать, откуда ставить Happ. Попробуйте ещё раз.");
            show(FAILED);
            return;
        }
        if (!canInstall()) { show(PERMIT); return; }
        install();
    }

    private String installedHapp() {
        java.util.List<String> all = new java.util.ArrayList<>();
        all.add(config != null ? config.packageId : PartnerTv.HAPP);
        if (config != null) all.addAll(config.legacy);
        for (String p : all) {
            try { getPackageManager().getPackageInfo(p, 0); return p; } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean canInstall() {
        return android.os.Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void install() {
        installPc = 0;
        show(INSTALL);
        final String url = config.apkUrl;
        new Thread(() -> {
            try {
                File apk = PartnerTv.download(this, url, pc -> main.post(() -> {
                    installPc = pc;
                    if (bar != null) bar.setProgress(pc);
                }));
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int id = pi.createSession(sp);
                PackageInstaller.Session s = pi.openSession(id);
                OutputStream o = s.openWrite("happ", 0, apk.length());
                InputStream in = new FileInputStream(apk);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                in.close();
                s.fsync(o);
                o.close();
                Intent done = new Intent(INSTALLED).setPackage(getPackageName());
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(this, id, done, fl);
                s.commit(pend.getIntentSender());
                s.close();
                HomeKeyService.log("secure: Happ sent to the installer");
            } catch (Exception e) {
                HomeKeyService.log("secure: Happ install failed: " + e.getClass().getSimpleName());
                fail(T.t("Не получилось скачать или поставить Happ. Проверьте интернет и место на телевизоре."));
            }
        }).start();
    }

    private final BroadcastReceiver installed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) try { startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                return;
            }
            new File(getCacheDir(), "happ.apk").delete();
            HomeKeyService.log("secure: installer status " + st);
            if (st == PackageInstaller.STATUS_SUCCESS) {
                happPkg = installedHapp();
                if (happPkg == null) happPkg = config != null ? config.packageId : PartnerTv.HAPP;
                deliver();
            } else {
                failText = T.t("Happ не поставился. Если вы нажали «Отмена», попробуйте ещё раз.");
                show(FAILED);
            }
        }
    };

    private void deliver() {
        if (deepLink == null) { show(EXPIRED); return; }
        boolean ok = view(deepLink);
        deepLink = null; // not kept longer than needed
        if (!ok) {
            tvCodeNote = T.t("Happ не принял профиль сам — введите код из Happ ниже.");
        }
        show(DONE);
    }

    /** A link opened in Happ itself (the partner: the package always named). Never logged. */
    private boolean view(String link) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(happPkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            HomeKeyService.log("secure: Happ did not open the link: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private void sendCode(String raw) {
        final PartnerTv.Session s = session;
        if (s == null || System.currentTimeMillis() > s.expiresAtMs) { show(EXPIRED); return; }
        tvCodeNote = T.t("Отправляем…");
        show(DONE);
        new Thread(() -> {
            String note;
            try {
                PartnerTv.sendTvCode(s.pollToken, raw);
                note = T.t("Отправлено. Если в Happ ничего не появилось, обновите код в Happ и введите новый.");
            } catch (PartnerTv.Fail f) {
                note = "TV_CODE_INVALID".equals(f.code) ? T.t("Нужно ровно 5 букв или цифр с экрана Happ.")
                        : "TV_CODE_REJECTED".equals(f.code) ? T.t("Happ не принял код. Обновите код в Happ и введите новый.")
                        : f.status == 409 ? T.t("Профиль ещё не готов. Закончите оформление в боте.")
                        : f.status == 410 ? T.t("Код устарел, получите новый.")
                        : T.t("Не получилось отправить код. Попробуйте ещё раз.");
            } catch (Exception e) {
                note = T.t("Нет связи с сервисом. Попробуйте ещё раз.");
            }
            final String n = note;
            main.post(() -> { tvCodeNote = n; if (stage == DONE) show(DONE); });
        }).start();
    }

    // ── bits ─────────────────────────────────────────────────────────────────

    private TextView wrap(String text, float sp, int color) {
        TextView t = Ui.text(this, sp, color, "sans-serif");
        t.setSingleLine(false);
        t.setEllipsize(null);
        t.setLineSpacing(0, 1.15f);
        t.setText(text);
        return t;
    }

    private void line(String text, float sp, int color) {
        body.addView(wrap(text, sp, color));
    }

    private void gap(int dp) {
        body.addView(new View(this), new LinearLayout.LayoutParams(1, Ui.dp(this, dp)));
    }

    private void spinner() {
        gap(14);
        ProgressBar pb = new ProgressBar(this);
        body.addView(pb, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
    }

    private void note(Skin skin, String text) {
        TextView t = wrap("•  " + text, 15, 0xFFFFFFFF);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        t.setBackground(Ui.round(0x14FFFFFF, Ui.dp(this, 12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        body.addView(t, lp);
    }

    private TextView button(String text, boolean primary, Runnable action) {
        TextView t = button(body, text, primary, action);
        return t;
    }

    private TextView button(ViewGroup into, String text, boolean primary, Runnable action) {
        final TextView t = Ui.text(this, primary ? 18 : 15, 0xFFFFFFFF, "sans-serif-medium");
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        t.setFocusable(true);
        t.setClickable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false);
        final float r = Ui.dp(this, 14);
        final int rest = primary ? 0x33FFFFFF : 0x14FFFFFF;
        t.setBackground(Ui.round(rest, r));
        t.setOnFocusChangeListener((v, has) -> {
            int sel = prefs.selColor();
            v.setBackground(Ui.round(has ? sel : rest, r));
            t.setTextColor(has ? Ui.ink(sel) : 0xFFFFFFFF);
        });
        t.setOnClickListener(v -> action.run());
        if (into != null) {
            into.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return t;
    }

    private static View firstFocusable(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v.isFocusable()) return v;
            if (v instanceof ViewGroup) {
                View f = firstFocusable((ViewGroup) v);
                if (f != null) return f;
            }
        }
        return null;
    }

    /** The QR code on a white card with its quiet zone. */
    private static final class QrView extends View {
        private final boolean[][] m;
        private final Paint dark = new Paint();

        QrView(Context c, boolean[][] m) {
            super(c);
            this.m = m;
            dark.setColor(0xFF000000);
            dark.setAntiAlias(false);
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(0xFFFFFFFF);
            if (m == null) return;
            int n = m.length + 8;
            float cell = Math.min(getWidth(), getHeight()) / (float) n;
            for (int y = 0; y < m.length; y++)
                for (int x = 0; x < m.length; x++)
                    if (m[y][x]) c.drawRect((x + 4) * cell, (y + 4) * cell, (x + 5) * cell + 0.5f, (y + 5) * cell + 0.5f, dark);
        }
    }
}
