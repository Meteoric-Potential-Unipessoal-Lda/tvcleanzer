package com.tvcleanzer.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 2.25, voice from the TV's own remote — phase 2, step 1: what this TV allows. Three checks,
 * each result on screen and in the launcher's log (so «Сообщить о проблеме» brings it):
 *  1. the remote's microphone / search / assistant key — does it reach us at all (the firmware
 *     often keeps it for Google Assistant or its own voice search);
 *  2. the microphone — can we record (RECORD_AUDIO, granted by the phone over ADB), from which
 *     device, and is there any sound;
 *  3. speech recognition on the TV — is there a service, and what it heard.
 */
public class VoiceTestActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView keyLine, micLine, recLine, gLine, hint;
    private boolean googleTried;
    private static final int GOOGLE = 8;
    /** 2.29: the Google window could not open / heard the owner (the verdict at the end). */
    private boolean googleFailed, googleWorks;
    private int gotKey = -1;
    private boolean keyStep;
    private android.speech.SpeechRecognizer rec;
    private static final int PERM = 7;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs prefs = new Prefs(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.background(prefs.skin()));
        int pad = Math.round(getResources().getDisplayMetrics().widthPixels * 0.06f);
        root.setPadding(pad, pad, pad, pad);
        TextView title = Ui.text(this, 32, 0xFFFFFFFF, "sans-serif-medium");
        title.setText(T.t("Голос с пульта: проверка"));
        root.addView(title);
        hint = line(root, 20, 0xFFFFFFFF);
        LinearLayout.LayoutParams hl = (LinearLayout.LayoutParams) hint.getLayoutParams();
        hl.topMargin = Ui.dp(this, 18);
        hl.bottomMargin = Ui.dp(this, 22);
        keyLine = line(root, 18, 0xCCFFFFFF);
        micLine = line(root, 18, 0xCCFFFFFF);
        recLine = line(root, 18, 0xCCFFFFFF);
        gLine = line(root, 18, 0xCCFFFFFF);
        TextView foot = line(root, 14, 0x80FFFFFF);
        ((LinearLayout.LayoutParams) foot.getLayoutParams()).topMargin = Ui.dp(this, 26);
        foot.setText(T.t("Результат попадёт в отчёт: на телефоне «Помощь» → «Сообщить о проблеме». «Назад» — выйти."));
        setContentView(root);
        keyLine.setText("1. " + T.t("Кнопка микрофона") + ": …");
        micLine.setText("2. " + T.t("Микрофон") + ": …");
        recLine.setText("3. " + T.t("Распознавание речи") + ": …");
        gLine.setText("4. " + T.t("Окно голоса Google") + ": …");
        HomeKeyService.log("voice test: start, sdk " + android.os.Build.VERSION.SDK_INT + ", " + android.os.Build.MODEL);
        stepKey();
    }

    private TextView line(LinearLayout root, float sp, int color) {
        TextView t = Ui.text(this, sp, color, "sans-serif");
        t.setSingleLine(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        root.addView(t, lp);
        return t;
    }

    // ── 1. the key ──
    private void stepKey() {
        keyStep = true;
        HomeKeyService.voiceUntil = 0;
        hint.setText(T.t("Нажмите на пульте кнопку микрофона (или поиска / Ассистента)…"));
        HomeKeyService s = HomeKeyService.running;
        if (s != null) {
            HomeKeyService.learn = code -> ui.post(() -> key(code, "service"));
            s.updateKeyFilter();
        }
        ui.postDelayed(() -> noKey("none in 15 s (service " + (s != null) + ")"), 15_000);
    }

    private void noKey(String why) {
        if (!keyStep) return;
        keyStep = false;
        stopLearn();
        keyLine.setText("1. " + T.t("Кнопка микрофона") + ": " + T.t("не дошла — телевизор оставляет её себе. Голос можно будет повесить на другую кнопку."));
        HomeKeyService.log("voice test: key — " + why);
        ui.postDelayed(this::stepMic, 1200);
    }

    /** 3.25: the button opened the TV's own assistant over the test: that is the answer. The test
     *  went on waiting for a key and looked broken (kein2007, TCL Smart TV Pro). */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && keyStep && HomeKeyService.inVoice()) noKey("it opens the TV's own assistant");
    }

    private void key(int code, String via) {
        if (!keyStep) return;
        keyStep = false;
        stopLearn();
        gotKey = code;
        String name = KeyEvent.keyCodeToString(code);
        keyLine.setText("1. " + T.t("Кнопка микрофона") + ": " + T.f("дошла — {0}", name + " (" + code + ")"));
        HomeKeyService.log("voice test: key " + name + " " + code + " via " + via);
        ui.postDelayed(this::stepMic, 1200);
    }

    private void stopLearn() {
        HomeKeyService.learn = null;
        HomeKeyService s = HomeKeyService.running;
        if (s != null) s.updateKeyFilter();
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (keyStep && code != KeyEvent.KEYCODE_BACK && Ui.focusDir(code) == 0
                && code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) {
            key(code, "screen");
            return true;
        }
        return super.onKeyDown(code, e);
    }

    // ── 2. the microphone ──
    private boolean micAllowed() {
        return android.os.Build.VERSION.SDK_INT < 23
                || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void stepMic() {
        if (!micAllowed() && android.os.Build.VERSION.SDK_INT >= 23) {
            hint.setText(T.t("Телевизор спросит разрешение на микрофон — нажмите «Разрешить»."));
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, PERM);
            return;
        }
        record();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        if (req != PERM) return;
        if (micAllowed()) record();
        else {
            micLine.setText("2. " + T.t("Микрофон") + ": " + T.t("нет разрешения. Откройте TVCleanzer на телефоне рядом с этим ТВ — он выдаст его сам."));
            HomeKeyService.log("voice test: mic — permission denied");
            ui.postDelayed(this::stepRec, 1200);
        }
    }

    private void record() {
        hint.setText(T.t("Говорите в пульт 4 секунды — что угодно…"));
        new Thread(() -> {
            String result;
            int peak = 0;
            String dev = "?";
            android.media.AudioRecord ar = null;
            try {
                int rate = 16000;
                int buf = Math.max(android.media.AudioRecord.getMinBufferSize(rate,
                        android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT), 4096);
                ar = new android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                        android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, buf * 2);
                if (ar.getState() != android.media.AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("not initialized");
                ar.startRecording();
                short[] s = new short[buf / 2];
                long end = System.currentTimeMillis() + 4000;
                while (System.currentTimeMillis() < end) {
                    int n = ar.read(s, 0, s.length);
                    for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs((int) s[i]));
                    final int lv = peak;
                    ui.post(() -> micLine.setText("2. " + T.t("Микрофон") + ": " + T.f("слушаю, громкость {0}%", lv * 100 / 32767)));
                }
                if (android.os.Build.VERSION.SDK_INT >= 24 && ar.getRoutedDevice() != null) {
                    android.media.AudioDeviceInfo d = ar.getRoutedDevice();
                    dev = d.getProductName() + " / type " + d.getType();
                }
                result = peak > 800 ? T.f("есть звук ({0}%), устройство: {1}", peak * 100 / 32767, dev)
                        : T.f("записывается, но тихо ({0}%) — у ТВ нет микрофона для приложений. Устройство: {1}", peak * 100 / 32767, dev);
            } catch (Throwable t) {
                result = T.f("не открывается ({0})", t.getClass().getSimpleName());
                dev = String.valueOf(t);
            } finally {
                if (ar != null) { try { ar.stop(); } catch (Throwable ignored) {} ar.release(); }
            }
            final String r = result;
            HomeKeyService.log("voice test: mic peak " + peak + ", device " + dev);
            ui.post(() -> {
                micLine.setText("2. " + T.t("Микрофон") + ": " + r);
                ui.postDelayed(this::stepRec, 1200);
            });
        }).start();
    }

    // ── 3. speech recognition ──
    // 2.34: every recognition service on the TV in turn, not only the default one (Xiaomi
    // MOOQ0 has katniss and «ru.local.tvvoice»; the default answered error 7 and the other was
    // never asked). Each one gets its own «открой ютуб».
    private final List<android.content.ComponentName> recs = new ArrayList<>();
    private final StringBuilder recSum = new StringBuilder();
    private int recIdx, recToken;

    /** 2.59: Google's voice search is on the TV but switched off or hidden. */
    private String hidden;
    static final String HIDDEN_HINT = "голосовой поиск Google на этом ТВ скрыт или выключен. Верните его: TVCleanzer на телефоне → История → вернуть «Голосовой поиск Google».";

    /** A known speech recognizer that is part of this firmware but disabled or hidden for the
     *  owner (pm disable-user / pm uninstall -k --user 0); null when none is. */
    static String hiddenVoice(android.content.Context c) {
        for (String p : new String[]{"com.google.android.katniss", "com.google.android.googlequicksearchbox"}) {
            try {
                android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(p,
                        android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES | android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
                boolean installed = (ai.flags & android.content.pm.ApplicationInfo.FLAG_INSTALLED) != 0;
                if (!installed || !ai.enabled) return p;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private void stepRec() {
        recs.clear();
        try {
            for (android.content.pm.ResolveInfo ri : getPackageManager().queryIntentServices(
                    new Intent("android.speech.RecognitionService"), 0)) {
                recs.add(new android.content.ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name));
            }
        } catch (Throwable ignored) {}
        boolean available = false;
        try { available = android.speech.SpeechRecognizer.isRecognitionAvailable(this); } catch (Throwable ignored) {}
        HomeKeyService.log("voice test: recognizer available " + available + ", services " + recs);
        if (!available && recs.isEmpty()) {
            // 2.59: «no service» was also said where Google's voice search had been hidden by a
            // cleaning (three reports with «services []» on TVs that have an assistant)
            hidden = hiddenVoice(this);
            HomeKeyService.log("voice test: no recognizer; hidden on this TV: " + hidden);
            recLine.setText("3. " + T.t("Распознавание речи") + ": " + (hidden != null ? T.t(HIDDEN_HINT)
                    : T.t("на этом ТВ нет службы распознавания.")));
            done();
            return;
        }
        if (!micAllowed()) {
            recLine.setText("3. " + T.f("Распознавание речи: есть ({0}), но без разрешения на микрофон не проверить.", names()));
            done();
            return;
        }
        recSum.setLength(0);
        recIdx = 0;
        tryRec();
    }

    private String names() {
        StringBuilder b = new StringBuilder();
        for (android.content.ComponentName c : recs) b.append(b.length() > 0 ? ", " : "").append(c.getPackageName());
        return b.length() == 0 ? "—" : b.toString();
    }

    /** The next service, or the summary when all were tried. */
    private void tryRec() {
        if (rec != null) {
            try { rec.destroy(); } catch (Throwable ignored) {}
            rec = null;
        }
        final int n = Math.max(1, recs.size());
        if (recIdx >= n) {
            recLine.setText("3. " + T.t("Распознавание речи") + ":\n" + recSum);
            done();
            return;
        }
        final android.content.ComponentName comp = recs.isEmpty() ? null : recs.get(recIdx);
        final String who = comp == null ? T.t("по умолчанию") : comp.getPackageName();
        final int token = ++recToken;
        hint.setText(T.f("Скажите в пульт: «открой ютуб» — служба {0} из {1}", recIdx + 1, n));
        recLine.setText("3. " + T.t("Распознавание речи") + ": " + who + " — " + T.t("слушаю…"));
        // a service that never answers must not stop the test
        ui.postDelayed(() -> { if (token == recToken) recDone(who, T.t("не ответила за 12 с"), "timeout"); }, 12000);
        try {
            rec = comp == null ? android.speech.SpeechRecognizer.createSpeechRecognizer(this)
                    : android.speech.SpeechRecognizer.createSpeechRecognizer(this, comp);
            rec.setRecognitionListener(new android.speech.RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle p) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int err) {
                    // 2.60: 6 and 7 are «heard nothing»: usual where the remote's microphone belongs
                    // to the system, and step 4 decides (MECOOL KM6: «ошибка 7» read as a failure
                    // with the voice working)
                    if (token == recToken) recDone(who, err == 6 || err == 7
                            ? T.t("не услышала пульт — так бывает, решает шаг 4") : T.f("ошибка {0}", err), "error " + err);
                }
                @Override public void onResults(Bundle r) {
                    if (token != recToken) return;
                    ArrayList<String> w = r.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    String heard = w == null || w.isEmpty() || w.get(0) == null ? "" : w.get(0);
                    recDone(who, heard.isEmpty() ? T.t("ничего не услышал") : T.f("работает — «{0}»", heard), "heard «" + heard + "»");
                }
                @Override public void onPartialResults(Bundle r) {
                    if (token != recToken) return;
                    ArrayList<String> w = r.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    if (w != null && !w.isEmpty()) recLine.setText("3. " + T.t("Распознавание речи") + ": " + who + " — " + w.get(0));
                }
                @Override public void onEvent(int t, Bundle p) {}
            });
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            rec.startListening(i);
        } catch (Throwable t) {
            recDone(who, T.f("не запускается ({0})", t.getClass().getSimpleName()), "failed " + t);
        }
    }

    private void recDone(String who, String line, String log) {
        recToken++; // late answers of this one are not counted
        HomeKeyService.log("voice test: recognizer " + who + " " + log);
        recSum.append(recSum.length() > 0 ? "\n" : "").append("   ").append(who).append(": ").append(line);
        recIdx++;
        ui.postDelayed(this::tryRec, 800);
    }

    private void done() {
        // 2.27, step 4: Google's own voice window. On Google TV the remote's microphone belongs to
        // the system (Haier FF Pro: our recording was silent, the recognizer said «no match»), but
        // the system's window hears the remote and can hand the words back to us.
        if (!googleTried) {
            googleTried = true;
            ui.postDelayed(this::stepGoogle, 1500);
            return;
        }
        // 2.29: one plain answer first (HARPER 75Q850TS: no recognizer at all, the lines alone
        // did not say that voice from this remote cannot work)
        String verdict = googleWorks
                ? T.t("Голос с пульта работает: Кнопки пульта → кнопка → Голос, или «Голос с пульта» в настройках.")
                : hidden != null ? T.t("Голос с пульта не работает, потому что голосовой поиск Google скрыт или выключен. Верните его в TVCleanzer на телефоне: Диагностика → «Вернуть голос».")
                : T.t("Голос с пульта на этом ТВ не заработает. Говорите в телефон: TVCleanzer → Пульт → микрофон.");
        hint.setText(verdict + "\n" + T.t("Готово. Отправьте отчёт с телефона: «Помощь» → «Сообщить о проблеме»."));
        HomeKeyService.log("voice test: done, works " + googleWorks);
    }

    private void stepGoogle() {
        hint.setText(T.t("Откроется окно Google — скажите в пульт: «открой ютуб»…"));
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, T.t("Скажите: «открой ютуб»"));
            startActivityForResult(i, GOOGLE);
            HomeKeyService.log("voice test: google window asked");
        } catch (Throwable t) {
            googleFailed = true;
            gLine.setText("4. " + T.t("Окно голоса Google") + ": " + (t instanceof android.content.ActivityNotFoundException
                    ? T.t("на этом ТВ его нет") : T.f("не открывается ({0})", t.getClass().getSimpleName())));
            HomeKeyService.log("voice test: google window failed " + t);
            done();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != GOOGLE || googleFailed) return; // 2.29: a late «cancelled» after a window that never opened
        ArrayList<String> w = data == null ? null : data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        String heard = w == null || w.isEmpty() ? "" : w.get(0);
        gLine.setText("4. " + T.t("Окно голоса Google") + ": " + (heard.isEmpty()
                ? T.f("ничего не вернуло (код {0})", res) : T.f("работает — «{0}»", heard)));
        googleWorks = !heard.trim().isEmpty();
        HomeKeyService.log("voice test: google window result " + res + " «" + heard + "»");
        done();
    }

    @Override
    protected void onDestroy() {
        keyStep = false;
        stopLearn();
        ui.removeCallbacksAndMessages(null);
        if (rec != null) { try { rec.destroy(); } catch (Throwable ignored) {} rec = null; }
        super.onDestroy();
    }
}
