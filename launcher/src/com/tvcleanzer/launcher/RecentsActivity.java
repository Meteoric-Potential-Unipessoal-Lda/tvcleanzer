package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * «Запущенные»: our own recent-apps row, for TVs whose firmware has no recents screen (most
 * Android TV ≤ 11 do nothing on the Recents key). Apps by last use, from usage stats — the
 * phone app grants us that access over ADB (`appops set … GET_USAGE_STATS allow`).
 * OK opens an app, Menu (or a long OK) closes it, «Закрыть все» frees memory; Back leaves.
 */
public class RecentsActivity extends Activity {
    private static final int MAX = 12;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout row;
    private TextView note;
    private List<AppEntry> shown = new ArrayList<>();

    /** Apps closed here, with the time: usage stats keep the last use, so a closed app came
     *  back on the next open (#9). It stays out until it is used again. Its own file: a change
     *  in the launcher's settings redraws the home screen. */
    private static android.content.SharedPreferences closedPrefs(Context c) {
        return c.getSharedPreferences("recents_closed", Context.MODE_PRIVATE);
    }

    static void markClosed(Context c, List<String> pkgs) {
        android.content.SharedPreferences.Editor ed = closedPrefs(c).edit();
        long now = System.currentTimeMillis();
        for (String p : pkgs) ed.putLong(p, now);
        ed.apply();
    }

    /** 3.24: our own note of what was opened (the Home-key service sees every window). A Xiaomi
     *  MZTU1 gave no usage records at all after the launcher was updated, until a reboot, and the
     *  list was empty (Mc.ArTaK, 28.12.2026). Its own file, as above. */
    private static android.content.SharedPreferences seenPrefs(Context c) {
        return c.getSharedPreferences("recents_seen", Context.MODE_PRIVATE);
    }

    static void saw(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(c.getPackageName()) || pkg.equals("android")
                || pkg.equals("com.android.systemui")) return;
        try { seenPrefs(c).edit().putLong(pkg, System.currentTimeMillis()).apply(); } catch (Throwable ignored) {}
    }

    /** Android 14 lets an app close only its own processes (killBackgroundProcesses for another
     *  package does nothing): «закрытие не работает, приложения как будто висят в памяти». */
    static boolean cannotClose() { return Build.VERSION.SDK_INT >= 34; }

    /** Apps with sound or video going now, as far as the media sessions are open to us. */
    static List<android.media.session.MediaController> playing(Context c) {
        List<android.media.session.MediaController> out = new ArrayList<>();
        try {
            android.media.session.MediaSessionManager m =
                    (android.media.session.MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (android.media.session.MediaController k
                    : m.getActiveSessions(new android.content.ComponentName(c, NowPlayingListener.class))) {
                android.media.session.PlaybackState s = k.getPlaybackState();
                if (s != null && s.getState() == android.media.session.PlaybackState.STATE_PLAYING
                        && !c.getPackageName().equals(k.getPackageName())) out.add(k);
            }
        } catch (Throwable ignored) {} // not allowed: «Продолжить просмотр» and «Сейчас играет» are off
        return out;
    }

    /** Closed by the owner here: what it plays is stopped first. A radio keeps a service that no
     *  launcher may kill, and it played on (Radio Record, MiTV-MOOQ0, 29.12.2026). [pkg] null: all. */
    static void hush(Context c, String pkg) {
        for (android.media.session.MediaController k : playing(c)) {
            if (pkg != null && !pkg.equals(k.getPackageName())) continue;
            try {
                k.getTransportControls().stop();
                HomeKeyService.log("recents: stopped what plays in " + k.getPackageName());
            } catch (Throwable ignored) {}
        }
    }

    /** Apps the TV owner used lately, most recent first; empty without usage access. */
    static List<AppEntry> recent(Context c) {
        List<AppEntry> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 22) return out;
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3L * 24 * 3600_000, now);
            if (stats == null) stats = Collections.emptyList();
            int unknown = 0, hidden = 0;
            Map<String, Long> last = new HashMap<>();
            Map<String, ?> closed = closedPrefs(c).getAll();
            for (UsageStats s : stats) {
                if (s.getLastTimeUsed() <= 0 || s.getTotalTimeInForeground() <= 0) continue;
                Long old = last.get(s.getPackageName());
                if (old == null || s.getLastTimeUsed() > old) last.put(s.getPackageName(), s.getLastTimeUsed());
            }
            // 3.13: the day's totals can lag behind on Android 14 (Haier FF Pro: six apps «closed and
            // not opened since» while they had been opened again, the list stayed empty — Roman).
            // The events say when an app really came to the front, at once.
            int fresh = 0;
            try {
                android.app.usage.UsageEvents ev = usm.queryEvents(now - 3L * 24 * 3600_000, now);
                android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
                while (ev != null && ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    if (e.getEventType() != android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) continue;
                    Long old = last.get(e.getPackageName());
                    if (old == null || e.getTimeStamp() > old) { last.put(e.getPackageName(), e.getTimeStamp()); fresh++; }
                }
            } catch (Throwable ignored) {}
            // 3.24: and what we saw open ourselves
            int own = 0;
            Map<String, ?> seen = seenPrefs(c).getAll();
            android.content.SharedPreferences.Editor old3 = null;
            for (Map.Entry<String, ?> s : seen.entrySet()) {
                long at = s.getValue() instanceof Long ? (Long) s.getValue() : 0;
                if (at > now + 60_000 || now - at > 3L * 24 * 3600_000) {
                    if (old3 == null) old3 = seenPrefs(c).edit();
                    old3.remove(s.getKey());
                    continue;
                }
                Long old = last.get(s.getKey());
                if (old == null || at > old) { last.put(s.getKey(), at); own++; }
            }
            if (old3 != null) old3.apply();
            Map<String, AppEntry> apps = new HashMap<>();
            for (AppEntry a : AppEntry.loadAll(c)) if (!apps.containsKey(a.pkg)) apps.put(a.pkg, a);
            List<String> pkgs = new ArrayList<>(last.keySet());
            Collections.sort(pkgs, (a, b) -> Long.compare(last.get(b), last.get(a)));
            // 3.23: the app in a small window is running for sure: first, whatever was «closed»
            String pip = Pip.app(c);
            if (pip != null && apps.get(pip) != null) out.add(apps.get(pip));
            // 3.24: so is what plays now, a radio in the background: it was «closed» and gone from
            // the list while it went on playing
            for (android.media.session.MediaController k : playing(c)) {
                AppEntry a = apps.get(k.getPackageName());
                if (a != null && !out.contains(a)) out.add(a);
            }
            for (String p : pkgs) {
                AppEntry a = apps.get(p);
                if (p.equals(pip) || a != null && out.contains(a)) continue;
                if (p.equals(c.getPackageName())) continue;
                // 2.71: the TV's settings are not an app to jump back to (hakxer, TCL 50C725)
                if (NOT_APPS.contains(p)) continue;
                if (a == null) { unknown++; continue; }
                Object at = closed.get(p);
                // 2.61: a mark from a clock that ran ahead is not a mark (it hid the app until that time)
                if (at instanceof Long && (Long) at > now + 60_000) at = null;
                // 3.13: «closed» lasts a day at most: an empty list for good was worse than an old app
                if (at instanceof Long && now - (Long) at > 24L * 3600_000) at = null;
                if (at instanceof Long && (Long) at >= last.get(p)) { hidden++; continue; } // closed, not used since
                out.add(a);
                if (out.size() >= MAX) break;
            }
            // 2.61: what the list was made of, for the report (a Xiaomi MZTU1: the system had
            // the records, the list was empty, and nothing said why)
            why = stats.size() + " records, " + last.size() + " apps used, " + unknown + " not on the home screen, "
                    + hidden + " closed and not opened since, " + out.size() + " shown, " + fresh + " fresher from events, " + own + " from our own notes";
        } catch (Throwable t) {
            why = "failed: " + t;
        }
        return out;
    }
    private static final java.util.Set<String> NOT_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.android.tv.settings", "com.android.settings", "com.tcl.settings"));

    /** Said where the owner asks us to close something on Android 14+. */
    static String a14() {
        return T.t("На Android 14 и новее система не даёт лаунчеру выгружать чужие приложения. Это делает TVCleanzer на телефоне: «Очистка» → «Ускорить телевизор».");
    }

    /** How the last list came to be (for the log). */
    static volatile String why = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (new Prefs(this).kids()) {
            // 1.41: kids mode — recent apps would be a way to every app (the phone's «Запущенные»
            // starts this screen too): home instead
            try { startActivity(new android.content.Intent(this, HomeActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
            finish();
            return;
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xE6080B12);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Ui.dp(this, 48);
        col.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(T.t("Недавние приложения"));
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        col.addView(title);

        note = new TextView(this);
        note.setTextColor(0x99FFFFFF);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        note.setText(T.t("ОК — открыть, «Меню» или долгое ОК — закрыть")
                + (cannotClose() ? "\n" + a14() : ""));
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.topMargin = Ui.dp(this, 6);
        nlp.bottomMargin = Ui.dp(this, 28);
        col.addView(note, nlp);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row);
        col.addView(hs, new LinearLayout.LayoutParams(-2, -2));

        TextView all = new TextView(this);
        all.setText(T.t("Закрыть все"));
        all.setTextColor(0xFFFFFFFF);
        all.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        int ph = Ui.dp(this, 22), pv = Ui.dp(this, 10);
        all.setPadding(ph, pv, ph, pv);
        all.setFocusable(true);
        all.setBackground(Ui.round(0x33FFFFFF, Ui.dp(this, 22)));
        all.setOnFocusChangeListener((v, f) -> {
            int sel = Ui.sel(this);
            v.setBackground(Ui.round(f ? sel : 0x33FFFFFF, Ui.dp(this, 22)));
            ((TextView) v).setTextColor(f ? Ui.ink(sel) : 0xFFFFFFFF);
        });
        all.setOnClickListener(v -> {
            note.setText(T.t("Закрываем…"));
            List<String> gone = new ArrayList<>();
            for (AppEntry a : shown) gone.add(a.pkg);
            markClosed(this, gone);
            new Thread(() -> {
                hush(this, null);
                long mb = Memory.free(this);
                ui.post(() -> {
                    android.widget.Toast.makeText(this, cannotClose() ? a14() : mb > 0 ? T.f("Освобождено {0} МБ", mb) : T.t("Лишнего в памяти нет"),
                            cannotClose() ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT).show();
                    finish();
                });
            }).start();
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
        alp.topMargin = Ui.dp(this, 32);
        col.addView(all, alp);

        root.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        setContentView(root);

        new Thread(() -> {
            List<AppEntry> list = recent(this);
            HomeKeyService.log("recents: " + why);
            ui.post(() -> fill(list));
        }).start();
    }

    private void fill(List<AppEntry> list) {
        if (isFinishing()) return;
        shown = new ArrayList<>(list);
        if (list.isEmpty()) {
            // 2.60: no access and nothing running are two things (a Xiaomi MZTU1 owner: «Список
            // недоступен» with the access given: «Освобождать память по Домой» had closed every app)
            if (!HomeKeyService.usageAccess(this))
                note.setText(T.t("Список недоступен: подключите телефон с TVCleanzer к телевизору один раз, и он откроет доступ."));
            else if (new Prefs(this).freeOnHome())
                note.setText(T.t("Запущенных приложений нет: «Освобождать память по «Домой»» закрывает их при выходе на главный экран."));
            else
                note.setText(T.t("Запущенных приложений нет."));
            return;
        }
        PackageManager pm = getPackageManager();
        int w = Ui.dp(this, 168), h = Ui.dp(this, 94), gap = Ui.dp(this, 14);
        for (AppEntry a : list) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setFocusable(true);
            int p = Ui.dp(this, 6);
            card.setPadding(p, p, p, p);
            card.setBackground(Ui.round(0x00000000, Ui.dp(this, 16)));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Drawable icon = IconArt.icon(pm, a);
            Bitmap art = IconArt.tile(icon, w, h);
            if (art != null) iv.setImageBitmap(art); else iv.setImageDrawable(icon);
            iv.setBackground(Ui.round(0xFF1E2430, Ui.dp(this, 12)));
            iv.setClipToOutline(Build.VERSION.SDK_INT >= 21);
            card.addView(iv, new LinearLayout.LayoutParams(w, h));
            TextView t = new TextView(this);
            t.setText(a.label);
            t.setTextColor(0xCCFFFFFF);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(w, -2);
            tlp.topMargin = Ui.dp(this, 8);
            card.addView(t, tlp);
            card.setOnFocusChangeListener((v, f) -> {
                v.setBackground(Ui.round(f ? 0x40FFFFFF : 0x00000000, Ui.dp(this, 16)));
                v.animate().scaleX(f ? 1.06f : 1f).scaleY(f ? 1.06f : 1f).setDuration(120).start();
            });
            card.setOnClickListener(v -> {
                try {
                    startActivity(a.launchIntent());
                } catch (Throwable ignored) {}
                finish();
            });
            card.setOnLongClickListener(v -> { close(card, a); return true; });
            card.setOnKeyListener((v, code, e) -> {
                if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) { close(card, a); return true; }
                return false;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = gap;
            row.addView(card, lp);
        }
        row.getChildAt(0).requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int dir = e.getAction() == KeyEvent.ACTION_DOWN ? Ui.focusDir(e.getKeyCode()) : 0;
        View before = dir != 0 ? getCurrentFocus() : null;
        boolean handled = super.dispatchKeyEvent(e);
        if (handled && dir != 0) Ui.navSound(before, getCurrentFocus(), dir);
        return handled;
    }

    /** Closes one app (background processes; the app goes when it is not on screen). */
    private void close(View card, AppEntry a) {
        hush(this, a.pkg);
        try {
            ((ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).killBackgroundProcesses(a.pkg);
        } catch (Throwable ignored) {}
        markClosed(this, java.util.Collections.singletonList(a.pkg));
        shown.remove(a);
        int i = row.indexOfChild(card);
        row.removeView(card);
        if (row.getChildCount() == 0) { finish(); return; }
        row.getChildAt(Math.min(i, row.getChildCount() - 1)).requestFocus();
    }
}
