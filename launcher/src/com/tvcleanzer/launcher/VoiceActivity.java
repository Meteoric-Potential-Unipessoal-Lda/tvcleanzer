package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 2.29: voice from the remote (phase 2). A button of the owner's choice («Кнопки пульта» →
 * «Голос») or the settings row opens Google's own voice window — the one step the voice check
 * proved working on TVs whose microphone is closed to apps (Haier FF Pro: «Открой YouTube»
 * heard). What it heard becomes one action on this TV, by the same rules as the phone app.
 * The window itself is see-through: the owner keeps seeing the picture.
 */
public class VoiceActivity extends Activity {
    private static final int ASK = 1;
    /** A second press while the window is up does not open another one. */
    private static long startedAt;
    /** 2.30: Google's window that never hears anything is closed after this (Damir, MiTV-MSSP1:
     *  the Mi key opened it, the remote sent no sound, the window hung over the home screen). */
    private static final long GIVE_UP_MS = 15_000;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean answered;
    private final Runnable giveUp = () -> {
        if (answered || isFinishing()) return;
        answered = true;
        HomeKeyService.log("voice: remote, no answer in " + GIVE_UP_MS / 1000 + " s — window closed");
        try { finishActivity(ASK); } catch (Throwable ignored) {}
        Toast.makeText(getApplicationContext(),
                T.t("Пульт не передал звук. На этом ТВ микрофон пульта работает только со своей кнопкой — говорите в телефон: TVCleanzer → Пульт → микрофон"),
                Toast.LENGTH_LONG).show();
        finish();
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return; // recreated while Google's window is up: its answer still comes here
        if (SystemClock.uptimeMillis() - startedAt < 1500) { finish(); return; }
        startedAt = SystemClock.uptimeMillis();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language())
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, T.t("Скажите, что сделать"));
        try {
            startActivityForResult(i, ASK);
            HomeKeyService.voiceAsked(this); // 2.59: a search it opens on the stock home is left alone
            HomeKeyService.log("voice: remote, recognizer window opened");
            h.postDelayed(giveUp, GIVE_UP_MS);
        } catch (ActivityNotFoundException e) {
            String hidden = VoiceTestActivity.hiddenVoice(this);
            HomeKeyService.log("voice: remote, no recognizer on this TV; hidden: " + hidden);
            tell(hidden != null ? T.t("Голос с пульта не работает, потому что голосовой поиск Google скрыт или выключен. Верните его в TVCleanzer на телефоне: Диагностика → «Вернуть голос».")
                    : T.t("На этом телевизоре нет распознавания речи. Говорите в телефон: TVCleanzer → Голос"));
            finish();
        } catch (Throwable t) {
            HomeKeyService.log("voice: remote, recognizer failed " + t);
            tell(T.t("Распознавание речи не запустилось"));
            finish();
        }
    }

    /** Russian commands; on a Russian-speaking TV the recognizer listens in Russian. */
    private static String language() {
        String l = Locale.getDefault().getLanguage();
        if (l.equals("ru") || l.equals("be") || l.equals("kk") || l.equals("ky") || l.equals("uz") || l.isEmpty()) return "ru-RU";
        return Locale.getDefault().toString().replace('_', '-');
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != ASK || answered) return;
        answered = true;
        h.removeCallbacks(giveUp);
        ArrayList<String> heard = null;
        try {
            if (data != null) heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        } catch (Throwable ignored) {}
        HomeKeyService.log("voice: remote, result " + result + ", " + (heard == null ? 0 : heard.size()) + " phrase(s)");
        if (heard == null || heard.isEmpty() || heard.get(0) == null || heard.get(0).trim().isEmpty()) {
            // cancelled with Back, or nothing heard: quietly back to what was on screen
            finish();
            return;
        }
        final Context app = getApplicationContext();
        List<AppEntry> apps;
        try { apps = AppEntry.loadAll(app); } catch (Throwable t) { apps = new ArrayList<>(); }
        // the first phrase that is a command; else the first one (a search or «не понял»)
        VoiceCommand cmd = null;
        for (String h : heard) {
            if (h == null || h.trim().isEmpty()) continue;
            VoiceCommand c = VoiceCommand.parse(h, apps);
            if (c.kind != VoiceCommand.Kind.UNKNOWN && c.kind != VoiceCommand.Kind.SEARCH) { cmd = c; break; }
            if (cmd == null) cmd = c;
        }
        finish();
        overridePendingTransition(0, 0);
        if (cmd == null) return;
        final VoiceCommand c = cmd;
        final String said = cmd.heard.trim();
        // after this window is gone: «назад», media keys and new screens go to what is on screen
        new Handler(Looper.getMainLooper()).postDelayed(() -> run(app, c, said), 250);
    }

    static void run(Context c, VoiceCommand cmd, String heard) {
        HomeKeyService.log("voice: remote, «" + heard + "» → " + cmd.kind + (cmd.n != 0 ? " " + cmd.n : "")
                + (cmd.app != null ? " " + cmd.app.pkg : ""));
        String done;
        try {
            done = act(c, cmd);
        } catch (Throwable t) {
            HomeKeyService.log("voice: remote, failed " + t);
            done = null;
        }
        HomeKeyService s = HomeKeyService.running;
        if (done != null) {
            if (s != null) s.voice("done", done, true);
            else Toast.makeText(c, done, Toast.LENGTH_SHORT).show();
        } else {
            if (s != null) s.voice("miss", heard, true);
            else Toast.makeText(c, T.t("Не понял") + ": «" + heard + "»", Toast.LENGTH_LONG).show();
        }
    }

    /** Does it; returns the words for the chip, or null for «не понял». */
    private static String act(Context c, VoiceCommand cmd) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        switch (cmd.kind) {
            case OPEN_APP:
                c.startActivity(cmd.app.launchIntent());
                return cmd.app.label;
            case VOL_UP:
            case VOL_DOWN: {
                int dir = cmd.kind == VoiceCommand.Kind.VOL_UP ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
                for (int i = 0; i < cmd.n; i++) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, i == cmd.n - 1 ? AudioManager.FLAG_SHOW_UI : 0);
                }
                return (cmd.kind == VoiceCommand.Kind.VOL_UP ? T.t("Громче") : T.t("Тише")) + " · " + cmd.n;
            }
            case VOL_SET: {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                // «громкость 20» on a 100-step TV is 20; on a 15-step one, the same share of it
                int v = max >= 100 ? Math.min(cmd.n, max) : Math.round(cmd.n * max / 100f);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, v)), AudioManager.FLAG_SHOW_UI);
                return T.f("Громкость {0}", String.valueOf(cmd.n));
            }
            case MUTE:
                if (android.os.Build.VERSION.SDK_INT >= 23) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                } else {
                    media(am, KeyEvent.KEYCODE_VOLUME_MUTE);
                }
                return T.t("Звук");
            case HDMI:
                return HomeKeyService.openInputNumber(c, cmd.n) ? "HDMI " + cmd.n : null;
            case HOME:
                c.startActivity(new Intent(c, HomeActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
                return T.t("Главный экран");
            case BACK: {
                HomeKeyService s = HomeKeyService.running;
                if (s == null) return null;
                s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                return T.t("Назад");
            }
            case POWER: {
                HomeKeyService s = HomeKeyService.running;
                if (s == null) return null;
                s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
                return T.t("Выключение");
            }
            case PLAY_PAUSE: media(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); return T.t("Пауза / продолжить");
            case NEXT: media(am, KeyEvent.KEYCODE_MEDIA_NEXT); return T.t("Следующее");
            case PREV: media(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS); return T.t("Предыдущее");
            case FORWARD: media(am, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); return T.t("Вперёд");
            case REWIND: media(am, KeyEvent.KEYCODE_MEDIA_REWIND); return T.t("Назад");
            case SETTINGS:
                c.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return T.t("Настройки");
            case SEARCH:
                return search(c, cmd);
            case ASK: {
                // 2.60: the TV's own assistant takes the words; a TV without one searches as before
                Intent ask = new Intent("android.search.action.GLOBAL_SEARCH")
                        .putExtra(SearchManager.QUERY, cmd.query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    if (c.getPackageManager().resolveActivity(ask, 0) != null) {
                        HomeKeyService.voiceAsked(c); // its window over the stock home is left alone
                        c.startActivity(ask);
                        HomeKeyService.log("voice: the question went to the TV's assistant");
                        return "«" + cmd.query + "»";
                    }
                } catch (Throwable t) {
                    HomeKeyService.log("voice: the assistant did not take the question " + t);
                }
                return search(c, cmd);
            }
            case SOURCE:
                // 2.34: the home's own list of inputs (as the remote's Source key where we answer it)
                c.startActivity(new Intent(c, HomeActivity.class).putExtra(HomeActivity.EXTRA_INPUTS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                return T.t("Источник");
            case TV: {
                // 2.60: the same «ТВ» as the tile — the tuner, not the TV app's last input
                Inputs.Item tv = Inputs.tv(c, true);
                return tv != null && Inputs.open(c, tv) ? T.t("ТВ") : null;
            }
            case OK: case UP: case DOWN: case LEFT: case RIGHT: {
                // 2.60: the arrows and OK through the Home-key service; Android gives an app
                // these presses only from version 13
                HomeKeyService s = HomeKeyService.running;
                if (s == null || android.os.Build.VERSION.SDK_INT < 33) return null;
                int act = cmd.kind == VoiceCommand.Kind.OK ? 20 : cmd.kind == VoiceCommand.Kind.UP ? 16
                        : cmd.kind == VoiceCommand.Kind.DOWN ? 17 : cmd.kind == VoiceCommand.Kind.LEFT ? 18 : 19;
                boolean ok = true;
                for (int i = 0; i < Math.max(1, cmd.n); i++) ok &= s.performGlobalAction(act);
                return ok ? "OK" : null;
            }
            default:
                // SLEEP, SLEEP_CANCEL, CH_UP, CH_DOWN, UNKNOWN: not from the launcher
                return null;
        }
    }

    private static void media(AudioManager am, int code) {
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    /** In the named app; with none named, in YouTube (as on the phone). */
    private static String search(Context c, VoiceCommand cmd) {
        if (cmd.query.isEmpty()) return null;
        List<AppEntry> apps;
        try { apps = AppEntry.loadAll(c); } catch (Throwable t) { apps = new ArrayList<>(); }
        AppEntry app = cmd.app != null ? cmd.app : VoiceCommand.youtube(apps);
        if (app == null) return null;
        String label = "«" + cmd.query + "» · " + app.label;
        if (app.pkg.contains("youtube")) {
            try {
                String url = "https://www.youtube.com/results?search_query=" + Uri.encode(cmd.query);
                c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(app.pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return label;
            } catch (Throwable ignored) {}
            try {
                c.startActivity(new Intent(Intent.ACTION_SEARCH)
                        .setClassName(app.pkg, "com.google.android.apps.youtube.tv.activity.ShellActivity")
                        .putExtra(SearchManager.QUERY, cmd.query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return label;
            } catch (Throwable ignored) {}
        }
        // 2.51: the app's search page by its own web address, where one is known (as the phone)
        String url = searchUrl(app.pkg, cmd.query);
        if (url != null) {
            try {
                c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(app.pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("voice: search link taken by " + app.pkg);
                return label;
            } catch (Throwable ignored) {
                HomeKeyService.log("voice: search link not taken by " + app.pkg);
            }
        }
        try {
            c.startActivity(new Intent(Intent.ACTION_SEARCH).setPackage(app.pkg)
                    .putExtra(SearchManager.QUERY, cmd.query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return label;
        } catch (Throwable ignored) {}
        // no search screen: at least the app
        try {
            c.startActivity(app.launchIntent());
            return app.label;
        } catch (Throwable ignored) {}
        return null;
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(giveUp);
        super.onDestroy();
    }

    /** The same list as the phone's AdbPackageManager.appSearchUrl. */
    static String searchUrl(String pkg, String query) {
        String[][] urls = {
                {"kinopoisk", "https://hd.kinopoisk.ru/search?text="},
                {"ru.more.play", "https://okko.tv/search/"},
                {"ru.ivi.", "https://www.ivi.ru/search/?q="},
                {"ru.rt.video", "https://wink.ru/search?query="},
                {"ru.mts.mtstv", "https://kion.ru/search?text="},
                {"premier", "https://premier.one/search?query="},
                {"ru.start.", "https://start.ru/search?q="},
                {"com.vk.", "https://vkvideo.ru/?q="},
                {"vkvideo", "https://vkvideo.ru/?q="},
                {"rutube", "https://rutube.ru/search/?query="},
        };
        for (String[] u : urls) if (pkg.contains(u[0])) return u[1] + Uri.encode(query);
        return null;
    }

    private void tell(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }

    /** From the key map or the settings row. */
    static void start(Context c) {
        try {
            c.startActivity(new Intent(c, VoiceActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Throwable t) {
            HomeKeyService.log("voice: remote, cannot open " + t);
        }
    }
}
