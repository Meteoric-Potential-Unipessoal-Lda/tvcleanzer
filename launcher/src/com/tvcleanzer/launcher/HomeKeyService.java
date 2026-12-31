package com.tvcleanzer.launcher;

import java.util.Calendar;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps TVCleanzer Launcher as the home screen on firmwares that hard-wire
 * Home to their own launcher (same idea as HomeKey on Xiaomi):
 *  - Home key on the remote opens our launcher;
 *  - if the stock launcher pops up by itself (boot, wake, after HDMI) we
 *    replace it, unless the user opened it on purpose from our launcher.
 */
public class HomeKeyService extends AccessibilityService {
    /** Set by HomeActivity when the user starts the stock launcher from a tile. */
    static volatile String allowedStockPkg;

    /** The running instance, for ConfigReceiver (key filter switched from the phone). */
    static volatile HomeKeyService running;

    /** When it last connected (elapsedRealtime): a be311 box switches it off a second later. */
    static volatile long connectedAt;

    /** «Кнопки пульта»: KeyMapActivity waits for one press of the button to assign. */
    interface KeyLearn { void key(int code); }
    static volatile KeyLearn learn;
    /** Remote keys that open an app (Prefs.keyMap), cached for the key path. */
    private static volatile java.util.Map<Integer, String> keyMap = new java.util.HashMap<>();

    /** The key's id for «Кнопки пульта»: its key code, or SCAN_BASE + scan code for a button
     *  Android has no code for. */
    static final int SCAN_BASE = 100000;
    static int keyId(KeyEvent e) {
        int code = e.getKeyCode();
        return code == KeyEvent.KEYCODE_UNKNOWN && e.getScanCode() > 0 ? SCAN_BASE + e.getScanCode() : code;
    }

    /** Navigation, volume, power and digits stay what they are. */
    static boolean remappable(int code) {
        if (code >= SCAN_BASE) return true;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE: case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_TV_POWER: case KeyEvent.KEYCODE_UNKNOWN:
                return false;
            default:
                return !(code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9);
        }
    }

    /** Catch keys only where the phone app found it needed (Prefs.keyFilter): where Home opens
     *  us by itself the filter only costs key repeat. The redirect of a stock screen that pops
     *  up at power-on works without it. */
    void updateKeyFilter() {
        try {
            android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            int flag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            Prefs p = new Prefs(this);
            keyMap = p.keyMap();
            // 2.14: while the prayer plate is up — Back must reach us to close it (a tester: «назад не действует»)
            boolean want = !keyMap.isEmpty() || learn != null || volumeFiltered(this, p) || prayerView != null || Blackout.on();
            int nf = want ? info.flags | flag : info.flags & ~flag;

            if (nf != info.flags) {
                info.flags = nf;
                setServiceInfo(info);
            }
            // 1.77: what the system really holds (Ilez, TCL Android 12: «key filter true», yet no
            // key ever reached the filter)
            android.accessibilityservice.AccessibilityServiceInfo back = getServiceInfo();
            boolean on = back != null && (back.flags & flag) != 0;
            log("key filter " + want + " [" + (learn != null ? "a key is being learned" : !keyMap.isEmpty() && !Policy.keys(this, p).on
                    ? "mapped keys " + keyMap.size() + "; else " + Policy.keys(this, p).why : Policy.keys(this, p).why) + "]" + (on == want ? "" : " — the TV holds " + on)
                    + ", can filter: " + (back != null && (back.getCapabilities() & 8) != 0));
        } catch (Throwable t) {
            log("key filter: " + t);
        }
    }

    /** Would the filter be on for Home / ⚙ / Source alone (remote-key mapping aside)? Then held
     *  Volume moves one step. The owner's choice in the settings wins. Not chosen: smooth, except
     *  where catching keys is the only way something works —
     *   · Yandex / Sber homes (Alice, Salute): only a seen Home press lets us replace them;
     *   · Google TV with its home switched off: nobody else answers ⚙, TV and Source;
     *   · Google TV with its home on: Home itself (see googleTvHomeOn).
     *  Xiaomi is smooth (0.56: most complaints; Google TV models included) unless its stock
     *  home is off (1.77).
     *  Owners on Haier MatrixTV, Sony Bravia, DEXP, Xiaomi asked for it in the chat. */
    static boolean volumeFiltered(Context c, Prefs p) {
        // 1.85: decided in one place, per platform, with the reason ([Policy.keys])
        return Policy.keys(c, p).on;
    }

    /** Google TV with its home on: the HOME role never sticks to us there and the window path
     *  missed launcherx (TCL 43V6C, Android 12, 0.63: «скидывает на стоковый», service bound) —
     *  only a caught Home press opens us. */
    /** 3.03: Google TV pinned hard (launcherx switched off). The remote's voice search went
     *  through launcherx, and the mic then did nothing (TCL G10, SY: «Не работает голосовой
     *  набор»): our own voice window takes it, on Google's recogniser (katniss), which needs no
     *  launcherx. */
    static boolean googleTvPinned(Context c) {
        try {
            return !c.getPackageManager().getApplicationInfo("com.google.android.apps.tv.launcherx", 0).enabled;
        } catch (Throwable t) {
            return false; // no Google TV home at all: not this case
        }
    }

    static boolean googleTvHomeOn(Context c) {
        try {
            return c.getPackageManager().getApplicationInfo("com.google.android.apps.tv.launcherx", 0).enabled;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Yandex TV / Sber home installed and on. */
    static boolean featureHomeOn(Context c) {
        for (String p : FEATURE_HOMES) {
            try {
                if (c.getPackageManager().getApplicationInfo(p, 0).enabled) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private final Set<String> stockHomes = new HashSet<>();
    private long lastRedirect;
    private String lastPkg = "";
    /** 2.94: package → the app on screen right before it (see onWindow). */
    private static final java.util.Map<String, String> CAME_FROM = new java.util.HashMap<>();

    /** 2.94: the app [pkg] was opened from, if another app (not a home) handed over to it. */
    static String cameFrom(String pkg) {
        synchronized (CAME_FROM) { return CAME_FROM.get(pkg); }
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenOn;

    /** Firmware screens that come up by themselves at power-on or wake, outside the HOME
     *  role: Xiaomi PatchWall (BannerLogoB), Yandex and Sber homes, Google launchers. */
    static final Set<String> HIJACKERS = new HashSet<>(Arrays.asList(
            "com.mitv.tvhome.atv", "com.mitv.tvhome", "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx", "com.google.android.leanbacklauncher",
            "com.yandex.tv.home", "ru.sberdevices.starlauncher", "com.tcl.waterfall.overseas"));

    /** Apps that declare HOME but are opened as apps (a media centre's own shell): never replaced. */
    static final Set<String> APP_HOMES = new HashSet<>(Arrays.asList(
            // 3.31: JMGO's HDMI player says it is a home too: ours covered the picture
            "com.jmgo.tv", "com.sparkle.tv",
            "com.dunehd.app"));

    /** Homes that also host the TV's own features (Alice search, Sber assistant, Google TV
     *  search): replaced only right after Home / power-on / wake, never while the owner uses them.
     *  (Google TV's launcherx stays out: there it is the real home that Back returns to.) */
    static final Set<String> FEATURE_HOMES = new HashSet<>(Arrays.asList(
            "com.yandex.tv.home", "ru.sberdevices.starlauncher"));

    /** Until when a stock home that pops up is replaced without asking (uptime ms). Yandex TV
     *  starts its home a second or two AFTER ours on Home, and late after power-on. */
    private long armedUntil;
    private int armedRedirects;

    private void arm(long ms) {
        armedUntil = SystemClock.uptimeMillis() + ms;
        armedRedirects = 0;
    }

    // ── 2.59: the voice session ──
    // The TV's own voice search answers on its stock home (Google TV's results, Alice's list of
    // videos, PatchWall's search): that screen was taken for «the firmware put its home over
    // ours» and replaced, a few seconds after the owner had asked for it (the 2.5 s of keyAsked
    // are over long before the answer comes). While a voice session lasts, a stock home that
    // comes up by itself is left. Home pressed ends the session.

    /** Windows of the TVs' own voice assistants. */
    static final Set<String> VOICE_UIS = new HashSet<>(Arrays.asList(
            "com.google.android.katniss", "com.google.android.googlequicksearchbox", "com.yandex.tv.alice",
            "ru.sberdevices.assistant", "com.tcl.assistant", "com.xiaomi.voicecontrol",
            "com.haier.tv.intelligentvoice", "com.skyworth.angel.voice", "com.whaletv.aivoice"));
    static final long VOICE_SESSION_MS = 30_000;
    /** Until when (uptime ms) what comes up belongs to the voice assistant. */
    static volatile long voiceUntil;
    private static volatile boolean voiceOff, voiceAskedQuirk;

    /** The owner asked the TV's assistant (its key, its window on screen, our own voice window). */
    static void voiceAsked(Context c) {
        try {
            if (!voiceAskedQuirk) {
                voiceOff = Quirks.is(c, Quirks.VOICE_SESSION, "off");
                voiceAskedQuirk = true;
            }
            if (voiceOff) return;
            voiceUntil = SystemClock.uptimeMillis() + VOICE_SESSION_MS;
        } catch (Throwable ignored) {}
    }

    static boolean inVoice() { return SystemClock.uptimeMillis() < voiceUntil; }

    private boolean armed() { return SystemClock.uptimeMillis() < armedUntil; }

    /** The first minutes after boot: the stock home is often on screen before Android binds us. */
    static final long BOOT_WINDOW_MS = 3 * 60 * 1000L;

    @Override
    protected void onServiceConnected() {
        try {
            if (volTwice == -2) volTwice = new Prefs(this).volTwice();
            AudioManager am0 = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am0 != null) volIdle = am0.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (Throwable ignored) {}
        running = this;
        // 2.39: the kids' time (KidsTime) counted and watched from here
        handler.removeCallbacks(kidsTick);
        handler.postDelayed(kidsTick, 5000);
        connectedAt = SystemClock.elapsedRealtime();
        log("connected, " + SystemClock.elapsedRealtime() / 1000 + " s after boot");
        new Prefs(this).setServiceWanted(true);
        CrashGuard.install(this);
        TclInput.ensure(this);
        LanRemote.ensure(this); // 1.40: the phone's remote over Wi-Fi
        KeeperJob.schedule(this);
        updateKeyFilter();
        updateNight();
        schedulePrayer();
        refreshStockHomes();
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) { arm(90_000); checkFrontSoon(); }
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && new Prefs(this).homeAlways()) alwaysHome();
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) bootAudioWatch();
        else if (Healer.justWoke()) {
            // back a moment after the TV woke up: its own home may be up already
            Prefs wp = new Prefs(this);
            arm(60_000);
            if (wp.homeAlways()) alwaysHome();
            if (wp.autostart().isEmpty() || wp.kids()) checkFrontSoon();
        }
        screenOn = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                Healer.woke(c);
                frontTold = "";
                refreshStockHomes();
                arm(60_000);
                Prefs p = new Prefs(HomeKeyService.this);
                final String auto = p.autostart();
                if (p.homeAlways()) alwaysHome();
                if (!auto.isEmpty() && !p.kids()) {
                    // the TV woke up: the app chosen to start with the TV, unless a key comes first
                    // 2.29: the power key that woke the TV (its UP, a WAKEUP after it) is not «a key
                    // first» — it cancelled the autostart after standby (Марин Дима: HDMI 1)
                    lastActKeyAt = 0;
                    final long armed = SystemClock.uptimeMillis();
                    handler.postDelayed(() -> {
                        if (lastActKeyAt <= armed) {
                            boolean ok = HomeActivity.openAutostart(HomeKeyService.this, auto);
                            log("the TV woke up, autostart " + auto + (ok ? "" : " — not opened"));
                        } else {
                            log("the TV woke up, autostart skipped: a key came first");
                        }
                    }, 2500);
                } else {
                    checkFrontSoon();
                }
            }
        };
        try { registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON)); } catch (Throwable ignored) {}
    }

    /** Switched off: by the owner in the TV's settings (then BootReceiver leaves it off), or by
     *  the firmware right after a boot (then it is put back). */
    @Override
    public boolean onUnbind(Intent intent) {
        boolean booting = SystemClock.elapsedRealtime() < BOOT_WINDOW_MS;
        log("unbound" + (booting ? " right after boot" : ""));
        // 3.16: «the owner switched it off» only with the TV's settings on screen. A TV that drops the
        // service by itself (standby, memory) was taken for the owner too, and then nothing put it
        // back at the next boot (CHiQ AI PONT, 27.12.2026: service off, the TV stays on the tuner)
        // the TV going to sleep or just awake is not the owner either, whatever was on screen
        boolean asleep = Healer.justWoke();
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) asleep = true;
        } catch (Throwable ignored) {}
        boolean owner = !booting && !asleep && (TV_SETTINGS.contains(lastPkg) || settingsPkg(lastPkg));
        log("unbound over " + lastPkg + (owner ? ": the owner's choice" : ": not the owner's doing, to be put back"));
        if (owner) new Prefs(this).setServiceWanted(false);
        // 1.04: an unbound service can't touch the screen any more (a TCL: the pointer moved, no
        // click worked, «running false»); dropping the mouse makes the phone connect again, and
        // then it gets the plain pointer
        if (running == this) running = null;
        if (mouse != null) mouse.stop();
        if (!owner) {
            HomeWatch.ensure(getApplicationContext()); // keeps us awake meanwhile
            Healer.dropped(getApplicationContext(), SystemClock.elapsedRealtime() - connectedAt);
        }
        return super.onUnbind(intent);
    }

    private Mouse mouse;

    /** The virtual mouse (0.77): started by the phone, see Mouse. */
    Mouse mouse() {
        if (mouse == null) mouse = new Mouse(this);
        return mouse;
    }

    @Override
    public void onDestroy() {
        ClockOver.hide();
        Blackout.off(); // never a black screen left with nothing to take it away
        if (mouse != null) mouse.stop();
        if (running == this) running = null;
        handler.removeCallbacksAndMessages(null);
        removeNight();
        stopPrayer();
        if (voicePlate != null) voicePlate.hide();
        if (screenOn != null) try { unregisterReceiver(screenOn); } catch (Throwable ignored) {}
        bootAudioStop();
        super.onDestroy();
    }

    /** Power-on / wake: if a stock screen is in front, replace it (a few tries: firmwares
     *  bring their home up at different moments). A key press in between wins. */
    private void checkFrontSoon() {
        lastKeyAt = 0;
        final long armed = SystemClock.uptimeMillis();
        for (long d : new long[]{1500, 4000, 9000, 15000, 25000, 40000}) {
            handler.postDelayed(() -> {
                if (lastKeyAt > armed) return; // the user is already doing something
                String pkg = frontPackage();
                if (pkg != null && bootTvPlayer(pkg)) {
                    bootPlayerDone = true;
                    log("power-on after boot: " + pkg + " came up by itself, «При включении ТВ» is our home: opening it");
                    openHome();
                    return;
                }
                if (pkg != null && bootAutostart(pkg)) return;
                if (pkg != null && tvPlayers.contains(pkg) && !frontTold.equals(pkg)) {
                    frontTold = pkg;
                    log("power-on: the TV's own player " + pkg + " is in front, left"
                            + (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS ? " (boot)" : " (after sleep)"));
                }
                if (pkg == null || !isStock(pkg) || pkg.equals(allowedStockPkg)) return;
                // a home that also plays the inputs (TCL Google TV): only when its home screen is up —
                // or right after a boot, when it was there before us (TCL 55C745: «после перезагрузки
                // слетает»; an input chosen to start with the TV is opened by our home itself)
                boolean homeUp = pkg.equals(lastPkg) && stockHomeScreen(pkg, lastCls);
                boolean bootUnseen = SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && !pkg.equals(lastPkg);
                if (playsInputs.contains(pkg) && !homeUp && !bootUnseen) {
                    log("power-on: " + pkg + "/" + lastCls + " left (it plays the inputs)");
                    return;
                }
                if (fighting(pkg)) return;
                log("power-on: replacing " + pkg);
                openHome();
            }, d);
        }
    }

    /** 3.10: a TV that boots into its own player (the last source: the tuner with «Нет сигнала»;
     *  CHiQ AI PONT, MediaTek tvcenter, two owners in the DEXP chat: «после включения ТВ не
     *  загружается главный экран TVCleanzer», «после перезагрузки открывается в ТВ каналах»).
     *  Players are never replaced (an input the owner picked stays), but this one nobody picked:
     *  right after a cold boot, before any key, with «При включении ТВ» left at «Главный экран»,
     *  our home is opened once. An owner who wants the TV to start on the antenna picks «ТВ» there. */
    private boolean bootPlayerDone;

    private boolean bootTvPlayer(String pkg) {
        if (bootPlayerDone || SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS) return false;
        if (!tvPlayers.contains(pkg) || pkg.equals(getPackageName())) return false;
        Prefs p = new Prefs(this);
        return p.autostart().isEmpty() && !p.kids();
    }

    /** 3.33 «Всегда главный экран»: the TV woke up on a channel, HDMI or the app it was left in — our home
     *  instead (hakxer, TCL; speedracer, POLARLINE: always the last source). Looked at a few times, for
     *  the player comes up a moment after the screen; what the owner opens meanwhile stays. */
    private void alwaysHome() {
        final long from = SystemClock.uptimeMillis();
        lastActKeyAt = 0;
        final boolean[] done = {false};
        for (final long d : new long[]{1500, 3500, 6000, 9500}) {
            handler.postDelayed(() -> {
                if (done[0] || lastActKeyAt > from || Memory.openedAt > from) return;
                String pkg = frontPackage();
                if (pkg == null) return;
                if (pkg.equals(getPackageName())) { if (d >= 6000) done[0] = true; return; }
                if (pkg.equals("android") || pkg.equals("com.android.systemui") || inVoice()) return; // a dialog, not a screen
                log("power-on: " + pkg + " in front, «always our home»: opening it");
                openHome();
            }, d);
        }
    }

    private boolean bootAutoDone;
    private String frontTold = "";

    /** 3.33: the same cold boot into the TV's own player, but with an app or an input chosen in «При
     *  включении ТВ». Only our home opened that choice, and with the player in front our home never came
     *  up: the TV stayed on its last source (speedracer, POLARLINE Android 9, 30.12.2026). Opened from
     *  here, once per boot. An input our home has opened already is that very player: left alone. */
    private boolean bootAutostart(String pkg) {
        if (bootAutoDone || bootPlayerDone || SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS) return false;
        if (!tvPlayers.contains(pkg) || pkg.equals(getPackageName())) return false;
        final Prefs p = new Prefs(this);
        final String auto = p.autostart();
        if (auto.isEmpty() || p.kids() || auto.equals(pkg)) return false;
        int boot = android.provider.Settings.Global.getInt(getContentResolver(), "boot_count", -1);
        if (auto.startsWith("input:") && boot >= 0 && boot == p.autostartBoot()) return false;
        bootAutoDone = true;
        if (boot >= 0) p.setAutostartBoot(boot);
        boolean ok = HomeActivity.openAutostart(this, auto);
        log("power-on after boot: " + pkg + " came up by itself, opening the chosen " + auto + (ok ? "" : " — not opened"));
        return true;
    }

    private long lastKeyAt;
    /** 2.29: the last key pressed that is not power / wake / sleep (the autostart after standby). */
    private long lastActKeyAt;

    // ── 2.39: the kids' time ──

    /** The TV's own settings: closed in the kids mode (the time could be switched off there). */
    private static final Set<String> TV_SETTINGS = new HashSet<>(Arrays.asList(
            "com.android.tv.settings", "com.android.settings", "com.tcl.settings", "com.xiaomi.mitv.settings"));

    private static boolean notAnApp(String pkg, String cls) {
        return pkg.equals("android") || pkg.equals("com.android.systemui") || cls.startsWith("android.inputmethodservice.")
                || pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains(".ime");
    }

    /** A window came up: in the kids mode the lock screen when the time is over, and no TV settings. */
    /** 2.85: the kids' mode has just been switched on from the phone: the app on the screen is checked at
     *  once, not when the child leaves it (Evgeny Markevich: «включаю детский режим, а ютуб продолжает
     *  работать до тех пор, пока ребенок из него не выйдет»). */
    static void kidsNow() {
        final HomeKeyService s = running;
        if (s == null) return;
        try {
            final String pkg = s.lastPkg, cls = s.lastCls;
            if (pkg != null) s.kidsWindow(pkg, cls == null ? "" : cls);
        } catch (Throwable t) {
            log("kids: " + t);
        }
    }

    private void kidsWindow(String pkg, String cls) {
        try {
            if (pkg.equals(getPackageName()) || notAnApp(pkg, cls)) return;
            Prefs p = new Prefs(this);
            if (!p.kids()) return;
            if (TV_SETTINGS.contains(pkg) || settingsPkg(pkg)) {
                log("kids: the TV's settings closed (" + pkg + ")");
                openHome();
                android.widget.Toast.makeText(this, T.t("Настройки телевизора — только после выхода из детского режима (по PIN)"),
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            // 2.65: an app that is not one of the kids' — closed. The remote's own shortcut keys (Okko,
            // YouTube, ivi) open their apps past the launcher (an owner: «ребёнок нажимает эту кнопку
            // и попадает в ОККО, который ему был не доступен»). Only what opens as an app (has a start
            // screen): dialogs, the keyboard, the TV's panels and its voice assistant are not touched.
            if (!p.kidsApps().contains(pkg) && !stockHomes.contains(pkg) && !VOICE_UIS.contains(pkg) && startsAsApp(pkg)) {
                log("kids: " + pkg + " is not one of the kids' apps, closed");
                openHome();
                android.widget.Toast.makeText(this, T.t("Этого приложения нет в детском режиме"),
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            if (KidsTime.state(this) != KidsTime.FREE && !KidsLockActivity.up) {
                KidsLockActivity.show(this, pkg);
                return;
            }
            if (KidsTime.appLeftMs(this, p, pkg) <= 0) appTimeOver(pkg);
        } catch (Throwable t) {
            log("kids: " + t);
        }
    }

    /** 2.88: the app's own minutes for today are used up: home, and a word why. */
    private void appTimeOver(String pkg) {
        log("kids: " + pkg + ": its time for today is over, closed");
        openHome();
        String label = pkg;
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Throwable ignored) {}
        android.widget.Toast.makeText(this, T.f("Время для «{0}» на сегодня закончилось", label),
                android.widget.Toast.LENGTH_LONG).show();
    }

    private boolean startsAsApp(String pkg) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            return pm.getLaunchIntentForPackage(pkg) != null || pm.getLeanbackLaunchIntentForPackage(pkg) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private long kidsLastTick;

    /** Every 15 s: time on screen counted while an app (not our home) is up on a lit screen. */
    private final Runnable kidsTick = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            long now = SystemClock.elapsedRealtime();
            long dt = kidsLastTick == 0 ? 0 : Math.min(30_000, now - kidsLastTick);
            kidsLastTick = now;
            try {
                Prefs p = new Prefs(HomeKeyService.this);
                if (KidsTime.active(p)) {
                    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                    boolean lit = pm == null || pm.isInteractive();
                    String front = lastPkg == null ? "" : lastPkg;
                    boolean app = lit && !front.isEmpty() && !front.equals(getPackageName()) && !notAnApp(front, lastCls == null ? "" : lastCls);
                    int st = KidsTime.state(HomeKeyService.this);
                    if (app && st == KidsTime.FREE) KidsTime.addUsed(HomeKeyService.this, p, dt);
                    long appLeft = Long.MAX_VALUE;
                    if (app && st == KidsTime.FREE && KidsTime.appLimits(p).containsKey(front)) {
                        KidsTime.addAppUsed(HomeKeyService.this, p, front, dt);
                        appLeft = KidsTime.appLeftMs(HomeKeyService.this, p, front);
                    }
                    st = KidsTime.state(HomeKeyService.this);
                    if (st == KidsTime.FREE && app && appLeft <= 0) {
                        appTimeOver(front);
                    } else if (st != KidsTime.FREE && lit && !KidsLockActivity.up) {
                        KidsLockActivity.show(HomeKeyService.this, st == KidsTime.BEDTIME ? "bedtime" : "time is over");
                    } else if (app && KidsTime.warnNow(HomeKeyService.this, p)) {
                        kidsWarn(KidsTime.leftMs(HomeKeyService.this, p));
                    }
                }
            } catch (Throwable t) {
                log("kids tick: " + t);
            }
            handler.postDelayed(this, 15_000);
        }
    };

    private android.view.View kidsWarnView;

    /** «Осталось 5 минут» in the top right corner over the picture, 10 s. */
    private void kidsWarn(long leftMs) {
        try {
            final android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            if (kidsWarnView != null) { try { wm.removeView(kidsWarnView); } catch (Throwable ignored) {} }
            Skin skin = new Prefs(this).skin();
            android.widget.LinearLayout card = new android.widget.LinearLayout(this);
            card.setOrientation(android.widget.LinearLayout.VERTICAL);
            card.setBackground(Ui.round(0xE60E121C, Ui.dp(this, 18)));
            card.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 22), Ui.dp(this, 14));
            android.widget.TextView t = Ui.text(this, 18, 0xFFFFFFFF, "sans-serif-medium");
            t.setText(T.f("Осталось {0}", KidsTime.dur(leftMs)));
            t.setCompoundDrawablePadding(Ui.dp(this, 10));
            android.graphics.drawable.Drawable ic = getResources().getDrawable(
                    getResources().getIdentifier("kids_timer", "drawable", getPackageName()));
            if (ic != null) {
                ic.setBounds(0, 0, Ui.dp(this, 26), Ui.dp(this, 26));
                ic.setTint(skin.accent);
                t.setCompoundDrawables(ic, null, null, null);
            }
            card.addView(t);
            android.widget.TextView s = Ui.text(this, 13, 0xB3FFFFFF, "sans-serif");
            s.setText(T.t("Потом время на сегодня закончится"));
            android.widget.LinearLayout.LayoutParams sl = new android.widget.LinearLayout.LayoutParams(-2, -2);
            sl.topMargin = Ui.dp(this, 4);
            card.addView(s, sl);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            lp.x = Ui.dp(this, 28);
            lp.y = Ui.dp(this, 28);
            wm.addView(card, lp);
            kidsWarnView = card;
            log("kids: warned, " + leftMs / 60_000 + " min left");
            handler.postDelayed(() -> {
                if (kidsWarnView == card) {
                    try { wm.removeView(card); } catch (Throwable ignored) {}
                    kidsWarnView = null;
                }
            }, 10_000);
        } catch (Throwable t) {
            log("kids warn: " + t);
        }
    }

    /** Kids mode is on and [pkg] is not one of the kids' apps. */
    private boolean kidsLocked(String pkg) {
        Prefs p = new Prefs(this);
        return p.kids() && !p.kidsApps().contains(pkg);
    }

    /** 1.47: every window's content (the mouse finds the item under the pointer where the active
     *  window gives none — Haier FF Pro without ADB) only while the phone's mouse is in use over
     *  Wi-Fi. 1.45 asked for it always; kept narrow so Home handling stays as it was. */
    void allWindows(final boolean on) {
        handler.post(() -> {
            try {
                android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
                if (info == null || android.os.Build.VERSION.SDK_INT < 21) return;
                int f = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                int nf = on ? info.flags | f : info.flags & ~f;
                if (nf != info.flags) {
                    info.flags = nf;
                    setServiceInfo(info);
                    log("mouse: all windows " + on);
                }
            } catch (Throwable ignored) {}
        });
    }

    /** The app on screen (LanRemote's state line). */
    String frontPackageNow() { return frontPackage(); }

    private String frontPackage() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return null;
            CharSequence p = root.getPackageName();
            return p == null ? null : p.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean isStock(String pkg) {
        return !pkg.equals(getPackageName()) && !tvPlayers.contains(pkg)
                && (stockHomes.contains(pkg) || HIJACKERS.contains(pkg));
    }

    /** Apps that show HDMI / live TV. Some firmwares (TCL) let their TV player answer HOME too:
     *  we took it for the stock home and threw the owner back from every input (TCL C7L,
     *  Smart TV Pro: «источник включается и сразу летит в лаунчер»). Never replaced. */
    private final Set<String> tvPlayers = new HashSet<>();

    /** Google TV's launcherx answers «view an input» itself on TCL (the G10 board, 43V6C): as a
     *  TV player it was never replaced, so Home stayed on it (1.3.77 report). Now only the
     *  screens that play the inputs are left alone; its home screen is replaced like elsewhere. */
    private final Set<String> tvPlayerClasses = new HashSet<>();
    private final Set<String> playsInputs = new HashSet<>();
    private String lastCls = "";

    /** For «?» reports and adb: logcat -d -s TVCleanzerHome */
    static void log(String s) { android.util.Log.i("TVCleanzerHome", s); }

    /** Is [cls] of [pkg] the stock home screen itself (not a panel, not an input playing)? */
    private boolean stockHomeScreen(String pkg, String cls) {
        // 1.91: an on-screen keyboard is never a home screen. On a TOPDEVICE TDTV43CS06U the
        // stock launcher (com.family.atlas.launcher) is the keyboard too: every time it came up
        // in the browser, we took it for the stock home and threw the owner back to ours.
        if (cls != null && cls.startsWith("android.inputmethodservice.")) return false;
        // 2.29: the stock home's own video / music player is not its home screen (Homatics Box R
        // 4K Plus: a file opened in Dune's player showed for a second, then ours covered it)
        if (cls != null && mediaClasses.contains(cls)) return false;
        // 2.96: the stock home's guides are not its home screen: remote pairing, first setup,
        // update notes. On a Xiaomi China TV (MiTV-MFFU0, Ruslan, 23.12.2026) we kept covering
        // com.mitv.tvhome's UpdateGuideActivity in a loop, and the remote kept coming off.
        if (cls != null && GUIDE.matcher(cls).find()) return false;
        if (settingsPkg(pkg)) return settingsHome(cls) && homeClasses.contains(cls);
        if (pkg.equals(operatorHome)) return cls != null && homeClasses.contains(cls);
        if (!CLASS_STRICT.contains(pkg)) return true;
        return cls != null && homeClasses.contains(cls) && !tvPlayerClasses.contains(cls);
    }

    /** 3.16: a settings package. Some answer HOME too, with a fallback home inside (Fire OS
     *  com.amazon.tv.settings.v2, Xiaomi com.xiaomi.mitv.settings): on an AFTKRT every page of the
     *  stick's own settings was taken for the stock home and covered by ours (26.12.2026). */
    static boolean settingsPkg(String p) {
        return p != null && ("." + p + ".").contains(".settings.");
    }

    /** Of a settings package only the fallback home itself is a home screen. */
    static boolean settingsHome(String cls) {
        if (cls == null) return false;
        return cls.substring(cls.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.US).contains("home");
    }

    /** 3.04: the active window takes (nearly) the whole screen, not a side panel. */
    private boolean coversScreen() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            android.graphics.Rect r = new android.graphics.Rect();
            root.getBoundsInScreen(r);
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            boolean full = r.width() >= dm.widthPixels * 0.9f && r.height() >= dm.heightPixels * 0.9f;
            log("window " + r.width() + "x" + r.height() + " of " + dm.widthPixels + "x" + dm.heightPixels);
            return full;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final java.util.regex.Pattern GUIDE = java.util.regex.Pattern.compile(
            "(?i)(guide|pair|remote|bluetooth|\\bbt|rcu|wizard|oobe|setup|upgrade|updat|tutorial)");

    /** 3.16: a TV operator's home that is also its TV player, or "" (see refreshStockHomes). */
    private String operatorHome = "";

    /** The HOME activities of the stock launchers. Google TV draws its Inputs and Settings
     *  panels from the same package: only its home screen itself is replaced. */
    private final Set<String> homeClasses = new HashSet<>();

    /** 2.29: screens of the stock homes' packages that play files (VIEW video / audio). */
    private final Set<String> mediaClasses = new HashSet<>();

    /** Launchers whose other screens (panels, dialogs) belong to the TV, not to the home. */
    static final Set<String> CLASS_STRICT = new HashSet<>(Arrays.asList(
            "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher", "com.tcl.waterfall.overseas",
            // 3.02: Fire OS keeps its Settings inside the home package (MainSettingsActivity): we
            // replaced them and «Настройки» could not be opened at all (AFTKRT, 3 sticks, 25.12.2026)
            "com.amazon.tv.launcher"));

    /** Opening an input from our launcher: leave whatever comes up for a while (HDMI apps
     *  start through a chain of screens). Uptime ms. */
    static volatile long quietUntil;

    static void quiet(long ms) { quietUntil = SystemClock.uptimeMillis() + ms; }

    private void refreshTvPlayers() {
        tvPlayers.clear();
        tvPlayerClasses.clear();
        playsInputs.clear();
        PackageManager pm = getPackageManager();
        Intent[] probes = {
                new Intent(Intent.ACTION_VIEW, android.media.tv.TvContract.buildChannelUriForPassthroughInput("x")),
                new Intent(Intent.ACTION_VIEW).setDataAndType(android.media.tv.TvContract.buildChannelUri(1),
                        android.media.tv.TvContract.Channels.CONTENT_ITEM_TYPE),
        };
        for (Intent probe : probes) {
            try {
                for (ResolveInfo ri : pm.queryIntentActivities(probe, 0)) {
                    String p = ri.activityInfo.packageName;
                    if (CLASS_STRICT.contains(p)) {
                        playsInputs.add(p);
                        tvPlayerClasses.add(ri.activityInfo.name);
                        if (ri.activityInfo.targetActivity != null) tvPlayerClasses.add(ri.activityInfo.targetActivity);
                    } else {
                        tvPlayers.add(p);
                    }
                }
            } catch (Throwable ignored) {}
        }
        tvPlayers.addAll(TV_PLAYERS);
        tvPlayers.remove(getPackageName());
    }

    /** The TVs' own players, by name. */
    static final List<String> TV_PLAYERS = Arrays.asList("com.tcl.tv", "com.tcl.sourcemenu", "com.android.tv", "com.google.android.tv",
                "com.mediatek.wwtv.tvcenter", "com.droidlogic.tvsource", "com.xiaomi.mitv.tvplayer",
                "org.droidtv.playtv", "com.sony.dtv.tvx");

    private void refreshStockHomes() {
        refreshTvPlayers();
        stockHomes.clear();
        homeClasses.clear();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            List<ResolveInfo> list = getPackageManager()
                    .queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo ri : list) {
                String p = ri.activityInfo.packageName;
                // "android" = chooser, Settings has a fallback home on some TVs
                // 2.53: Dune HD's shell answers HOME too, but on a Homatics box it is an app the
                // owner opens on purpose: replaced the moment it came up (Leon Z, Box R 4K Plus)
                if (!p.equals(getPackageName()) && !p.equals("android") && !APP_HOMES.contains(p)
                        && !p.equals("com.android.settings") && !p.equals("com.android.tv.settings")) {
                    stockHomes.add(p);
                    homeClasses.add(ri.activityInfo.name);
                    if (ri.activityInfo.targetActivity != null) homeClasses.add(ri.activityInfo.targetActivity);
                }
            }
        } catch (Throwable ignored) {}
        // 3.16: the TV's own home that plays channels too (MTS B866, ru.mts.mtstv, 27.12.2026: «a TV
        // player, left» on every Home and power-on, ours never came up). Only the one Android itself
        // opens on Home: TCL's player answers HOME as well, but is not the home there. Opened from
        // our launcher it stays (allowedStockPkg), as any stock home.
        operatorHome = "";
        try {
            ResolveInfo def = getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            String d = def == null || def.activityInfo == null ? "" : def.activityInfo.packageName;
            if (stockHomes.contains(d) && tvPlayers.contains(d) && !settingsPkg(d)) {
                operatorHome = d;
                tvPlayers.remove(d);
            }
        } catch (Throwable ignored) {}
        // in case the system hides them from the HOME query (package visibility)
        homeClasses.add("com.google.android.apps.tv.launcherx.home.HomeActivity");
        // 2.29: a player inside a stock home's package (Dune on Homatics) is left alone
        mediaClasses.clear();
        for (String type : new String[]{"video/*", "audio/*", "video/mp4", "video/x-matroska"}) {
            try {
                Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("file:///sdcard/x"), type);
                for (ResolveInfo ri : getPackageManager().queryIntentActivities(view, 0)) {
                    if (!stockHomes.contains(ri.activityInfo.packageName)) continue;
                    String c = ri.activityInfo.targetActivity != null ? ri.activityInfo.targetActivity : ri.activityInfo.name;
                    if (!homeClasses.contains(c)) mediaClasses.add(c);
                    if (!homeClasses.contains(ri.activityInfo.name)) mediaClasses.add(ri.activityInfo.name);
                }
            } catch (Throwable ignored) {}
        }
        log("stock homes " + stockHomes + "; home screens " + homeClasses + "; players " + tvPlayers
                + "; inputs in " + playsInputs + " " + tvPlayerClasses + "; their players " + mediaClasses);
    }

    private int lastKeyCode;

    /** Keys that don't ask for a screen of their own: moving around, OK, Back, volume. Any other
     *  key (Settings, TV, Input, Guide, the firmware's own buttons) opens something on purpose,
     *  and on Google TV that something is often a panel of the stock home itself. */
    private static boolean plainKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE: case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP:
                return true;
            default:
                return false;
        }
    }

    /** A stock screen that comes up within moments of such a key was asked for: leave it. */
    private boolean keyAsked() {
        return !plainKey(lastKeyCode) && SystemClock.uptimeMillis() - lastKeyAt < 2500;
    }

    /** With the stock home switched off (pinned on Google TV) nobody answers the remote's
     *  Settings and TV keys any more: we do. */
    private boolean stockKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code != KeyEvent.KEYCODE_SETTINGS && code != KeyEvent.KEYCODE_TV && code != KeyEvent.KEYCODE_TV_INPUT) return false;
        if (!new Prefs(this).stockOff() && !stockHomeOff(this)) return false;
        // 2.74: the Source key is ours only where Google's home drew the input list and is now
        // off. A TV with its own source menu keeps it: ours opened as a screen over the picture,
        // once per press (hakxer, TCL: «выбор источника заменил системное меню… выкидывает на
        // домашний экран… сколько раз нажал, столько раз назад»).
        if (code == KeyEvent.KEYCODE_TV_INPUT && !stockHomeOff(this)) return false;
        // 2.53: ⚙ while live TV is up belongs to the TV app (its own bar: guide, favourites, picture);
        // we opened the system settings instead (Xiaomi MSSP3, TurnkeyUiMainActivity).
        if (code == KeyEvent.KEYCODE_SETTINGS && lastPkg != null && tvPlayers.contains(lastPkg)) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) {
            Intent i = null;
            if (code == KeyEvent.KEYCODE_SETTINGS) {
                i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            } else if (code == KeyEvent.KEYCODE_TV_INPUT) {
                // the stock home drew the input list: now ours does
                i = new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_INPUTS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            } else {
                Inputs.Item tv = Inputs.tv(this, true);
                // 2.71: the TV key, said in the report (two Sony owners: «кнопка TV не срабатывает»)
                if (tv == null) { log("TV key: no live TV app found, left to the TV"); return false; }
                quiet(15000);
                boolean ok = Inputs.open(this, tv);
                log("TV key: " + tv.id + (ok ? " asked for" : " could not be opened"));
                return true;
            }
            if (i == null) return false;
            try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
        }
        return true;
    }

    /** Google TV's home is switched off (pinned hard, or by hand): nobody else answers ⚙,
     *  TV and Source any more (TCL C7L owner: ⚙ dead after bringing the stock home back and forth). */
    static boolean stockHomeOff(Context c) {
        PackageManager pm = c.getPackageManager();
        boolean any = false;
        for (String p : new String[]{"com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher"}) {
            try {
                android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                any = true;
                if (ai.enabled) return false;
            } catch (Throwable ignored) {}
        }
        return any;
    }

    private Runnable volRepeat;
    private boolean volRanOut, volNoUp;

    private void stopVolRepeat() {
        if (volRepeat != null) handler.removeCallbacks(volRepeat);
        volRepeat = null;
    }

    /** Holding Volume with our key filter on moved the level one step only (Xiaomi MOEU1, Haier
     *  FF Pro: fine while the service was not running, broken again once it was). The remote's
     *  own repeats reach us as DOWN with repeatCount > 0 but go no further once filtered; 0.28
     *  stepped aside for them and nothing happened. Now every repeat is a volume step made here,
     *  and if a remote sends no repeats at all we keep stepping while the key is held.
     *  Check on a TV: logcat -d -s TVCleanzerVol */
    private boolean volumeKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        final int dir = code == KeyEvent.KEYCODE_VOLUME_UP ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        // 2.70: the first Volume events after the service starts, as they came (seregali, TCL
        // BeyondTV4: two steps a tap with keys mapped, and not one «volume tap» line to go by)
        if (volKeysLogged < 24 && (e.getRepeatCount() == 0 || e.getAction() == KeyEvent.ACTION_UP)) {
            volKeysLogged++;
            log("vol key " + (e.getAction() == KeyEvent.ACTION_DOWN ? "down" : e.getAction() == KeyEvent.ACTION_UP ? "up" : "?")
                    + " " + (dir == AudioManager.ADJUST_RAISE ? "+" : "-") + ", held " + (e.getEventTime() - e.getDownTime())
                    + " ms, device " + e.getDeviceId() + ", flags 0x" + Integer.toHexString(e.getFlags())
                    + ", kept " + volTwice + ", level " + volLevels());
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            stopVolRepeat();
            volRanOut = false;
            // 1.01: what a held Volume did (a Haier: one step only, and nothing in the report)
            long held = e.getEventTime() - e.getDownTime();
            if (held > 500) log("volume key held " + held + " ms: " + volRepeats + " repeats from the remote, "
                    + volSteps + " steps by us");
            // 1.74: how long this remote keeps a plain tap down (no repeats of its own)
            if (volRepeats == 0 && held > 0 && held < 1500) tapMs = tapMs == 0 ? held : Math.min(tapMs, held);
            final boolean tap = volRepeats == 0 && volSteps == 0;
            handler.removeCallbacks(volSettle);
            volSettle = () -> volSettled(tap);
            handler.postDelayed(volSettle, 700);
            return volTwice == 1;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (e.getRepeatCount() == 0 && volRanOut) {
            // 3.34: our stepping ran to its end and no UP ever came: this remote loses releases, and one
            // short press of «тише» went all the way down to silence. Never step by ourselves here again
            // (Виталий Нарин, MiTV-MZTU1, 31.12.2026: one press and the sound is off; a guess, the log says).
            volRanOut = false;
            volNoUp = true;
            log("volume: the release of the last press never came, no more steps of our own on this TV");
        }
        if (e.getRepeatCount() == 0) { volRepeats = 0; volSteps = 0; volTaps++; handler.removeCallbacks(volSettle); }
        if (e.getRepeatCount() > 0) {
            volRepeats++;
            stopVolRepeat(); // the remote repeats by itself: one step per repeat
            if (e.getRepeatCount() == 1) android.util.Log.i("TVCleanzerVol", "remote repeats");
            // 1.73: no faster than one step per VOL_GAP ms (Serg, TCL 55C745: «сильно быстрая»,
            // its remote repeats every ~50 ms)
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastVolStep >= VOL_GAP) volumeStep(dir);
            return true;
        }
        stopVolRepeat();
        if (volNoUp) return volTwice == 1 || volTwice == 3;
        volRepeat = new Runnable() {
            int steps;
            @Override public void run() {
                // the UP got lost: don't run away. 1.66: 25 steps (~3 s), not 100 — Ilnur's volume
                // kept rising long after the key was let go (#118)
                // 1.76: half the scale at least — a TCL (0–100) stopped at 26 while still held (Serg)
                if (++steps > volCap()) { stopVolRepeat(); volRanOut = true; return; }
                if (steps == 1) android.util.Log.i("TVCleanzerVol", "no repeats from the remote: stepping");
                volumeStep(dir);
                handler.postDelayed(this, VOL_GAP);
            }
        };
        // 600 ms, not 450: a slow remote's UP came after the first step (Dmitry: 2–3 steps a press).
        // 1.74: longer for a remote whose taps last longer — a TCL 55C745's quick press is held
        // 630–660 ms, so every tap got one step of ours after the TV's own (Serg: «два деления»)
        handler.postDelayed(volRepeat, tapMs == 0 ? 600 : Math.max(600, Math.min(1200, tapMs + 200)));
        // 1.75: a TV that already took this press before the filter: passing it on would step twice
        // 2.71: state 3 keeps the press and lets the release through (see volSettled)
        return volTwice == 1 || volTwice == 3;
    }

    /** 1.75: some firmwares change the volume as the key comes in — before an accessibility
     *  filter sees it — and again when the filter passes it on (TCL 55C745, Android 11: every tap
     *  moved two steps with our filter on, one with it off). Measured on plain taps: the level
     *  700 ms after the tap against the level after the last one. Two steps or more → keep
     *  Volume for ourselves (the TV's own pass still makes the one step); nothing at all while
     *  kept → give it back. */
    private static int volTwice = -2; // -2: not read from the settings yet
    private int volIdle = -1;
    private Runnable volSettle = () -> {};

    private int volCap() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) return Math.max(25, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2);
        } catch (Throwable ignored) {}
        return 25;
    }

    /** 1.76: the first taps say in the report what they did (Serg: still two steps a tap, and
     *  the 1.75 check never fired). */
    private int tapsLogged;

    private void volSettled(boolean tap) {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int was = volIdle;
            volIdle = now;
            // 1.81: judged on one tap alone. Two quick taps settle once and moved two steps the
            // ordinary way, which read as «the TV steps twice»: Volume was then kept by us and a
            // plain tap did nothing — only holding moved it (Арик, 1.3.198 / launcher 1.76).
            int taps = volTaps;
            volTaps = 0;
            // 2.70: every settle of the first ones is said, not only a lone clean tap
            if (settlesLogged < 12) {
                settlesLogged++;
                log("volume settle: " + taps + " press(es), plain tap " + tap + ", " + was + "→" + now + " of " + max
                        + ", kept " + volTwice + ", level " + volLevels());
            }
            if (taps != 1) return;
            if (tap && tapsLogged < 8) {
                tapsLogged++;
                log("volume tap: " + was + "→" + now + " of " + max + " (kept by us: " + (volTwice == 1) + ")");
            }
            if (!tap || was < 0) return;
            int d = Math.abs(now - was);
            // 1.85: a kept tap that changed nothing gives Volume back whatever the level reads.
            // A TCL (Android 11) whose volume is not on the music stream sat at a bound here, the
            // check below never ran, and every short press was swallowed for good (Y1: «при
            // коротком нажатии вообще не реагирует, при зажатии через секунду-две»).
            // 2 = settled for good: keeping was tried and did nothing, so this TV's taps are its
            // own business. Its report (1.83): «a tap moved 45→42 … kept by us now», two seconds
            // later «a kept tap changed nothing — passed on», and round again: the TV steps by
            // three, which read as «steps twice» each time, and every other tap was swallowed.
            if (volTwice == 1 && d == 0) {
                volTwice = 2;
                new Prefs(this).setVolTwice(2);
                log("volume: a kept tap changed nothing — left to the TV for good");
                return;
            }
            if (now <= 0 || now >= max || was <= 0 || was >= max) return;
            // 2.71: a TV that steps on the press and again on the release of a key that came
            // through the filter. seregali's TCL BeyondTV4 (Android 11), keys mapped so the filter
            // is on: a tap passed on moved 23→25, a tap kept whole moved nothing («a kept tap
            // changed nothing»), so both steps come after the filter. Keeping the press and
            // letting the release through should leave one. A lone release cannot hold the key
            // down, so nothing runs away if the guess is wrong; it is tried once and judged on
            // the next plain tap.
            if (volTwice == 3) {
                if (d == 1) {
                    volHalfBad = 0;
                    if (!volHalfSaid) { volHalfSaid = true; log("volume: press kept, release passed — one step a tap"); }
                } else if (++volHalfBad >= 3) {
                    // 2.73: three taps in a row, not one. seregali (TCL BeyondTV4, 2.71): «громкость
                    // пришла в норму», and some minutes later two steps again for good — one odd
                    // reading (a tap during a hold, a level that had not settled) had ended it.
                    volTwice = 2;
                    new Prefs(this).setVolTwice(2);
                    log("volume: press kept and release passed moved " + was + "→" + now + ", the third time running — left to the TV for good");
                } else {
                    log("volume: press kept and release passed moved " + was + "→" + now + " (" + volHalfBad + " of 3)");
                }
                return;
            }
            if (volTwice == 2 && d == 2 && !new Prefs(this).volHalfTried()) {
                volTwice = 3;
                Prefs p = new Prefs(this);
                p.setVolHalfTried();
                p.setVolTwice(3);
                log("volume: a tap moved " + was + "→" + now + " with keeping no help — trying press kept, release passed");
                return;
            }
            if (volTwice != 1 && volTwice != 2 && d >= 2) {
                volTwice = 1;
                new Prefs(this).setVolTwice(1);
                log("volume: a tap moved " + was + "→" + now + " — the TV takes Volume before the filter too; kept by us now");
            }
        } catch (Throwable t) {
            android.util.Log.w("TVCleanzerVol", "settle: " + t);
        }
    }

    private boolean volLogged;
    private boolean volHalfSaid;
    /** 2.73: taps in a row that did not move one step with the press kept (state 3). */
    private int volHalfBad;
    private int volKeysLogged, settlesLogged;

    /** 2.70: the level on every stream a TV may keep its volume on (a TCL keeps it off «music»). */
    private String volLevels() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return "?";
            return "music " + am.getStreamVolume(AudioManager.STREAM_MUSIC) + "/" + am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    + " system " + am.getStreamVolume(AudioManager.STREAM_SYSTEM)
                    + " ring " + am.getStreamVolume(AudioManager.STREAM_RING)
                    + (am.isVolumeFixed() ? " fixed" : "");
        } catch (Throwable t) {
            return "?";
        }
    }
    private int volRepeats, volSteps;
    /** 1.81: presses since the last settle check. */
    private int volTaps;
    /** 1.73: the shortest time between two of our volume steps. */
    private static final long VOL_GAP = 140;
    /** 1.74: the shortest plain tap of the Volume key seen (ms; 0 = none yet). */
    private static long tapMs;
    private long lastVolStep;
    /** 1.73: which way of stepping this TV answers to, found once: 0 not yet, 1 suggested,
     *  2 music stream, 3 set. Before, the level was read right after the suggested step; on a
     *  TCL 55C745 it changes a moment later, so the fallback stepped again — two steps a repeat
     *  (Serg: «через 2 идёт»). Now one way per step, and the first one is checked after a pause. */
    private static int volWay;

    /** 0.100: a Haier (Android 11, Google TV home on) — held Volume moved one step only: the first
     *  press is the system's own, the repeats are ours, and our «suggested» step changed nothing
     *  there. Now a step that changed nothing is made on the music stream directly, and the first
     *  hold says in the report (TVCleanzerHome) what happened. */
    private void volumeStep(int dir) {
        try {
            final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            volSteps++;
            lastVolStep = android.os.SystemClock.uptimeMillis();
            final int s = AudioManager.STREAM_MUSIC;
            final int max = am.getStreamMaxVolume(s), before = am.getStreamVolume(s);
            final boolean edge = dir == AudioManager.ADJUST_RAISE ? before >= max : before <= 0;
            final int way = volWay == 0 ? 1 : volWay;
            stepOnce(am, way, dir, before, max);
            if (volWay != 0 || edge) return;
            // the first step: did that way move the level? (asked a moment later, see volWay)
            handler.postDelayed(() -> {
                try {
                    if (volWay != 0) return;
                    int after = am.getStreamVolume(s);
                    if (after != before) {
                        volWay = way;
                    } else {
                        // try the next ways now, keep the first one that moves it
                        for (int w = way + 1; w <= 3 && volWay == 0; w++) {
                            stepOnce(am, w, dir, before, max);
                            if (am.getStreamVolume(s) != before) volWay = w;
                        }
                    }
                    if (!volLogged) {
                        volLogged = true;
                        log("volume held: " + before + "→" + am.getStreamVolume(s) + " of " + max + " (way "
                                + (volWay == 0 ? "none worked" : volWay == 1 ? "suggested" : volWay == 2 ? "music" : "set") + ")");
                    }
                } catch (Throwable t) {
                    android.util.Log.w("TVCleanzerVol", "check failed: " + t);
                }
            }, 250);
        } catch (Throwable t) {
            android.util.Log.w("TVCleanzerVol", "step failed: " + t);
            if (!volLogged) { volLogged = true; log("volume held: " + t); }
        }
    }

    private static void stepOnce(AudioManager am, int way, int dir, int before, int max) {
        final int s = AudioManager.STREAM_MUSIC;
        if (way == 1) {
            am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
        } else if (way == 2) {
            am.adjustStreamVolume(s, dir, AudioManager.FLAG_SHOW_UI);
        } else {
            int now = am.getStreamVolume(s);
            am.setStreamVolume(s, Math.max(0, Math.min(max, now + (dir == AudioManager.ADJUST_RAISE ? 1 : -1))),
                    AudioManager.FLAG_SHOW_UI);
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (bootAudioUntil > 0 && e.getAction() == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE || code == KeyEvent.KEYCODE_MUTE))
            bootAudioLog("key " + KeyEvent.keyCodeToString(code) + " from device " + e.getDeviceId());
        // 2.08: Back closes the prayer plate and stops its sound
        if (prayerView != null && code == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) stopPrayer();
            return true;
        }
        lastKeyAt = SystemClock.uptimeMillis();
        lastKeyCode = code;
        if (e.getAction() == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_POWER && code != KeyEvent.KEYCODE_TV_POWER
                && code != KeyEvent.KEYCODE_WAKEUP && code != KeyEvent.KEYCODE_SLEEP) {
            lastActKeyAt = lastKeyAt;
        }
        // 1.66: any other key ends our own Volume stepping (its UP may never have come)
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) stopVolRepeat();
        // 1.83: the rest of a press just learned (its repeats and UP) stays ours. The Mi key's UP
        // reached the Home path once learning was over: the app picker came up and the launcher
        // jumped home at once (Рустем, MiTV-MSSP1: «вылетает в лаунчер»)
        // 2.26: a button without an Android key code (KEYCODE_UNKNOWN) is told apart by its scan
        // code: a Xiaomi remote's Prime Video key could not be assigned («не в какую не хочет»)
        final int id = keyId(e);
        if (id == learnedKey && SystemClock.uptimeMillis() - learnedAt < 3000) {
            if (e.getAction() == KeyEvent.ACTION_UP) learnedKey = -1;
            return true;
        }
        KeyLearn l = learn;
        if (l != null && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            log("learn: key " + KeyEvent.keyCodeToString(code) + " " + code + ", scan " + e.getScanCode());
        }
        // 2.71: a key that cannot be taken is said on the screen at once. It was never told: the
        // screen waited 12 s and said «кнопка не дошла до лаунчера» about OK (FoxEye, MiTV-AESP0:
        // six tries, the log had «learn: key KEYCODE_DPAD_CENTER» each time). Back is left out:
        // it leaves the screen.
        if (l != null && !remappable(id) && code != KeyEvent.KEYCODE_BACK
                && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            l.key(id);
        }
        if (l != null && remappable(id)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                learnedKey = id;
                learnedAt = SystemClock.uptimeMillis();
                l.key(id);
            }
            return true;
        }
        // 3.12: the picture is off (Blackout): any key brings it back and does nothing else
        if (Blackout.on()) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (Blackout.skipUp) Blackout.skipUp = false; else Blackout.off();
            }
            return true;
        }
        String app = keyMap.get(id);
        // 1.41: in kids mode a key mapped to an app opens only the kids' apps
        if (app != null && !app.startsWith("voice:") && !app.startsWith("recents:") && !app.startsWith("screenoff:") && kidsLocked(app)) app = null;
        if (app != null) {
            if (app.startsWith("screenoff:")) {
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) Blackout.show(this);
            } else if (Shortcuts.isKey(app)) {
                // 3.12: a key mapped to another app's shortcut
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    Shortcuts.Item it = Shortcuts.find(this, app);
                    if (it != null) Shortcuts.open(this, it);
                }
            } else if (app.startsWith("recents:")) {
                // 2.53: a key mapped to «Запущенные» — jump between running apps (Ragimov, chat)
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    recentsAt = SystemClock.uptimeMillis();
                    recents();
                }
            } else if (app.startsWith("voice:")) {
                // 2.29: a key mapped to voice — Google's voice window, its words become a TV action
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) VoiceActivity.start(this);
            } else if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && app.startsWith("input:")) {
                // 1.73: a key mapped to a TV input (HDMI 1, «ТВ»…), opened as autostart does
                try { HomeActivity.openAutostart(this, app); } catch (Throwable ignored) {}
            } else if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                try {
                    android.content.Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(app);
                    if (i == null) i = getPackageManager().getLaunchIntentForPackage(app);
                    if (i != null) startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable ignored) {}
            }
            return true;
        }
        if (volumeKey(e)) return true;
        // 1.41: kids mode — the Recents key leads to every app (a TCL owner): swallowed
        if (code == KeyEvent.KEYCODE_APP_SWITCH && new Prefs(this).kids()) return true;
        if (stockKey(e)) return true;
        // 191 = the "Mi" button on Xiaomi remotes (elsewhere it is a gamepad key)
        boolean xiaomi = android.os.Build.MANUFACTURER.toLowerCase().contains("xiaomi");
        // 1.43: MiTV-MOOQ1's Mi-logo key is BUTTON_5 with scan code 580, not HOME (seen by couch-tv)
        boolean miKey = xiaomi && (code == 191 || (code == KeyEvent.KEYCODE_BUTTON_5 && e.getScanCode() == 580));
        // 1.43: crashed twice lately (CrashGuard): Home is the TV's own for a few minutes
        if ((code == KeyEvent.KEYCODE_HOME || miKey) && CrashGuard.standingAside(this)) return false;
        if (code != KeyEvent.KEYCODE_HOME && !miKey) {
            // the owner picked something (OK, Alice / voice key): leave the stock screens alone
            if (e.getAction() == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SEARCH
                    || code == KeyEvent.KEYCODE_VOICE_ASSIST || code == KeyEvent.KEYCODE_ASSIST)) {
                armedUntil = 0;
            }
            // 2.59: a voice key — what the assistant opens next is the owner's
            boolean voiceKey = code == KeyEvent.KEYCODE_SEARCH || code == KeyEvent.KEYCODE_VOICE_ASSIST
                    || code == KeyEvent.KEYCODE_ASSIST;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && voiceKey) {
                voiceAsked(this);
            }
            // 3.03: Google TV pinned hard: the mic opens our voice window, in any app (keys are
            // seen here only while they are caught)
            if (voiceKey && googleTvPinned(this) && !Quirks.is(this, Quirks.SEARCH_KEY, "system")) {
                if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) {
                    log("voice key: own voice window (Google TV home off)");
                    VoiceActivity.start(this);
                }
                return true;
            }
            return false;
        }
        voiceUntil = 0; // 2.59: Home ends a voice session — home is what is asked for now
        // 3.04: one press that comes twice. Remotes that talk both IR and Bluetooth (TCL Smart TV
        // Pro, UMID: «Домой теперь открывает недавние приложения», two «Home key caught» in the
        // same second) send each key from two input devices; the pair looked like «Домой» twice.
        // A second Home from another device within 350 ms (or the same device within 120 ms,
        // faster than a person presses twice) is the same press: both its down and up are dropped.
        if (code == KeyEvent.KEYCODE_HOME) {
            long t = e.getEventTime();
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                long gap = t - lastHomeDownAt;
                boolean other = e.getDeviceId() != lastHomeDevice;
                if (lastHomeDownAt > 0 && (gap < 120 || (other && gap < 350))) {
                    dupHomeDevice = e.getDeviceId();
                    log("Home again " + gap + " ms later from device " + e.getDeviceId() + (other ? " (another one)" : "") + ": the same press, dropped");
                    return true;
                }
                lastHomeDownAt = t;
                lastHomeDevice = e.getDeviceId();
                dupHomeDevice = Integer.MIN_VALUE;
            } else if (e.getAction() == KeyEvent.ACTION_UP && dupHomeDevice != Integer.MIN_VALUE
                    && e.getDeviceId() == dupHomeDevice && t - lastHomeDownAt < 1500) {
                dupHomeDevice = Integer.MIN_VALUE;
                return true;
            }
        }
        // Home held down = running apps too (a chat wish, together with the double press)
        if (code == KeyEvent.KEYCODE_HOME && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) {
            handler.removeCallbacks(homeHoldRun);
            if (homeHeld) return true; // 2.71: the timer below was first
            homeHeld = true;
            handler.removeCallbacks(freeOnHomeRun);
            lastHomeUp = 0;
            armedUntil = 0;
            homeHoldAction();
            return true;
        }
        if (code == KeyEvent.KEYCODE_HOME && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            homeHeld = false;
            log("Home key caught (device " + e.getDeviceId() + ")");
            // 2.71: a hold is told by the clock too. A remote that sends no repeats of Home never
            // got «Запущенные» by holding (hakxer, TCL 50C725: «на удержание не реагирует», the
            // double press worked).
            handler.removeCallbacks(homeHoldRun);
            handler.postDelayed(homeHoldRun, HOME_HOLD_MS);
            // 1.88: room for our home before it is drawn, where the owner asked for it
            // 1.89: only on the way out of an app. On our own home the first press of «Домой дважды»
            // closed everything and «Запущенные» came up empty (an owner: «на рабочем столе двойное
            // нажатие не выводит недавние, только в приложении»)
            // 2.57: a moment later, so a second press («Домой» twice) or a hold can call it off.
            // Freeing at once emptied «Запущенные» before they came up (Xiaomi MZTU1, Mc.ArTaK:
            // «по двойному нажатию нет списка недавних»)
            try {
                handler.removeCallbacks(freeOnHomeRun);
                if (!getPackageName().equals(lastPkg) && new Prefs(this).freeOnHome()) {
                    freeKeep = lastPkg;
                    handler.postDelayed(freeOnHomeRun, DOUBLE_HOME_MS + 250);
                }
            } catch (Throwable ignored) {}
        }
        if (e.getAction() == KeyEvent.ACTION_UP && code == KeyEvent.KEYCODE_HOME) handler.removeCallbacks(homeHoldRun);
        if (e.getAction() == KeyEvent.ACTION_UP && homeHeld && code == KeyEvent.KEYCODE_HOME) {
            homeHeld = false;
            return true; // the hold already opened running apps
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            long now = SystemClock.uptimeMillis();
            if (code == KeyEvent.KEYCODE_HOME && now - lastHomeUp < DOUBLE_HOME_MS) {
                // Home twice = running apps, as the stock firmware does. We take Home for
                // ourselves, so the system never saw the second press (Homatics Box 4K owner:
                // worked from the phone's remote, not from the real one).
                handler.removeCallbacks(freeOnHomeRun);
                lastHomeUp = 0;
                armedUntil = 0;
                recentsAt = now;
                if (!recents()) openHome();
                return true;
            }
            lastHomeUp = code == KeyEvent.KEYCODE_HOME ? now : 0;
            allowedStockPkg = null;
            arm(8000);
            // 2.71: a panel the firmware draws over everything is not an app: our home opened under
            // it and the panel stayed (hakxer, TCL 50C725: the picture settings of com.tcl.settings,
            // «убирается только кнопкой назад»). Back closes it, then home as usual.
            if (code == KeyEvent.KEYCODE_HOME && lastPkg != null && OVERLAY_PANELS.contains(lastPkg)) {
                log("Home over " + lastPkg + ": a panel over the screen, Back first");
                try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
                handler.postDelayed(() -> panelBack(1), 250);
                return true;
            }
            openHome();
        }
        return true; // consume both down and up
    }

    /** 3.30: the panel has pages of its own: one Back only went a page up and it stayed (hakxer). */
    private void panelBack(int n) {
        String front = frontPackage();
        if (n < 5 && front != null && OVERLAY_PANELS.contains(front)) {
            try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
            handler.postDelayed(() -> panelBack(n + 1), 250);
            return;
        }
        log("Home over a panel: closed after " + n + " Back");
        openHome();
    }

    /** 2.71: the firmware's own panels drawn over whatever is on screen (not activities). */
    private static final Set<String> OVERLAY_PANELS = new HashSet<>(Arrays.asList("com.tcl.settings"));
    /** 2.71: how long Home is held before it means «Запущенные». */
    private static final long HOME_HOLD_MS = 700;
    private final Runnable homeHoldRun = this::homeHoldFired;

    private void homeHoldFired() {
        if (homeHeld) return;
        homeHeld = true;
        handler.removeCallbacks(freeOnHomeRun);
        lastHomeUp = 0;
        armedUntil = 0;
        log("Home held " + HOME_HOLD_MS + " ms (no repeats from the remote)");
        homeHoldAction();
    }

    /** 3.02: the owner's choice for a held Home (Prefs.homeHold). */
    private void homeHoldAction() {
        int what = 0;
        try { what = new Prefs(this).homeHold(); } catch (Throwable ignored) {}
        if (what == 2) { log("Home held: nothing (owner's choice)"); return; }
        if (what == 1) { log("Home held: home (owner's choice)"); openHome(); return; }
        recentsAt = SystemClock.uptimeMillis();
        log("Home held: running apps");
        if (!recents()) openHome();
    }

    /** 1.83: the key whose press was just learned, until its UP. */
    private int learnedKey = -1;
    private long learnedAt;
    private static final long DOUBLE_HOME_MS = 450;
    /** 3.04: the last Home press's time and input device, and the device whose copy was dropped. */
    private long lastHomeDownAt;
    private int lastHomeDevice = Integer.MIN_VALUE, dupHomeDevice = Integer.MIN_VALUE;
    private String freeKeep;
    private final Runnable freeOnHomeRun = () -> {
        try { Memory.freeSoon(this, freeKeep, lastHomeDownAt); } catch (Throwable ignored) {}
    };
    private boolean homeHeld;
    private long lastHomeUp;
    /** On Google TV the running-apps panel belongs to the stock home: don't replace it. */
    private long recentsAt;

    /** Our own «Запущенные» row when the phone gave us usage access (many TVs have no recents
     *  screen at all), else the system's; false where neither exists. */
    private boolean recents() {
        // 1.41: kids mode — Home twice / held showed recent apps, a way to every app (a TCL
        // owner's review): home instead
        if (new Prefs(this).kids()) return false;
        if (usageAccess(this)) {
            // 3.23: a film in a small window: Home twice makes it full again, as the window itself says
            String pip = Pip.app(this);
            if (pip != null) {
                try {
                    Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pip);
                    if (i == null) i = getPackageManager().getLaunchIntentForPackage(pip);
                    if (i != null) {
                        allowedStockPkg = null;
                        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        log("Home twice: " + pip + " plays in a small window, full screen again");
                        return true;
                    }
                } catch (Throwable t) {
                    log("Home twice: " + pip + " did not open: " + t);
                }
            }
            try {
                startActivity(new Intent(this, RecentsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Throwable ignored) {}
        }
        try {
            return performGlobalAction(GLOBAL_ACTION_RECENTS);
        } catch (Throwable t) {
            return false;
        }
    }

    // ── Night mode: a warm, dimmer veil over everything (no root needed: an accessibility
    //    overlay sits above every app). Owners asked for it like Night Shift, 1–5, by time. ──

    // ── 2.08: «Время намаза» — a plate at the top and a sound when a prayer begins, over any app ──

    private android.view.View prayerView;
    private android.media.MediaPlayer azan;
    private long prayerFired;
    private final Runnable prayerTick = new Runnable() {
        @Override public void run() { schedulePrayer(); }
    };
    private final Runnable prayerHide = this::stopPrayer;

    /** Looks at the next prayer with the sound on; wakes at it (at most every 10 min, so a new
     *  place or a changed clock is picked up). */
    void schedulePrayer() {
        handler.removeCallbacks(prayerTick);
        Prefs p = new Prefs(this);
        if (!p.prayerOn()) return;
        long now = System.currentTimeMillis();
        long[] n = Prayer.next(p, now - 90_000, true);
        if (n == null) return;
        if (n[1] <= now && now - n[1] < 90_000 && prayerFired != n[1]) {
            prayerFired = n[1];
            firePrayer((int) n[0], n[1]);
            n = Prayer.next(p, now + 1000, true);
            if (n == null) return;
        }
        handler.postDelayed(prayerTick, Math.max(1000, Math.min(n[1] - now + 500, 10 * 60_000L)));
    }

    /** «Проверить» from the settings or the phone. */
    void prayerTest() {
        long[] n = Prayer.next(new Prefs(this), System.currentTimeMillis(), false);
        firePrayer(n == null ? Prayer.DHUHR : (int) n[0], n == null ? System.currentTimeMillis() : n[1]);
    }

    private void firePrayer(int i, long at) {
        stopPrayer();
        Prefs p = new Prefs(this);
        log("prayer: " + i + " at " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(at)));
        long showFor = 60_000;
        int sound = p.prayerSound();
        java.io.File own = sound == 2 ? Prayer.azanFile(this) : null;
        if (own != null) {
            try {
                azan = new android.media.MediaPlayer();
                azan.setAudioStreamType(AudioManager.STREAM_MUSIC);
                azan.setDataSource(own.getAbsolutePath());
                azan.setOnCompletionListener(m -> handler.postDelayed(prayerHide, 5000));
                azan.prepare();
                azan.start();
                showFor = Math.max(showFor, Math.min(6 * 60_000L, azan.getDuration() + 5000L));
            } catch (Throwable t) {
                log("prayer: azan failed " + t);
                if (azan != null) try { azan.release(); } catch (Throwable ignored) {}
                azan = null;
                sound = 1;
            }
        }
        if (sound == 1 || (sound == 2 && own == null)) signal();
        showPrayer(i, at, azan != null);
        handler.postDelayed(prayerHide, showFor);
    }

    /** Three soft double beeps over a few seconds. */
    private void signal() {
        try {
            final android.media.ToneGenerator tg = new android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            for (int k = 0; k < 3; k++) handler.postDelayed(() -> {
                try { tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 400); } catch (Throwable ignored) {}
            }, k * 1200L);
            handler.postDelayed(tg::release, 4500);
        } catch (Throwable t) {
            log("prayer: signal failed " + t);
        }
    }

    private void showPrayer(int i, long at, boolean playing) {
        if (android.os.Build.VERSION.SDK_INT < 22) return;
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            Skin skin = new Prefs(this).skin();
            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            int ph = Ui.dp(this, 26), pv = Ui.dp(this, 16);
            box.setPadding(ph, pv, ph, pv);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Ui.panel(skin, 0xE6));
            bg.setCornerRadius(Ui.dp(this, 22));
            bg.setStroke(Ui.dp(this, 2), (skin.accent & 0xFFFFFF) | 0x99000000);
            box.setBackground(bg);
            android.widget.TextView t = Ui.text(this, 24, 0xFFFFFFFF, "sans-serif-medium");
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(at);
            t.setText(T.f("Время намаза: {0} · {1}", Prayer.name(i),
                    Prayer.hm(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))));
            android.widget.TextView s = Ui.text(this, 15, 0xCCFFFFFF, "sans-serif");
            s.setText(playing ? T.t("Звучит азан · «Назад» — закрыть") : T.t("«Назад» — закрыть"));
            s.setPadding(0, Ui.dp(this, 4), 0, 0);
            box.addView(t);
            box.addView(s);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = Ui.dp(this, 28);
            wm.addView(box, lp);
            prayerView = box;
            updateKeyFilter();
        } catch (Throwable t) {
            log("prayer: plate failed " + t);
        }
    }

    /** 2.23: «Слушаю…» from the phone (voice commands). */
    private VoicePlate voicePlate;
    void voice(String state, String text) { voice(state, text, false); }

    /** 2.29: [remote] — said into the TV's own voice window (VoiceActivity), not the phone. */
    void voice(String state, String text, boolean remote) {
        if (voicePlate == null) voicePlate = new VoicePlate(this);
        voiceAsked(this); // 2.59: a search opened by voice on the stock home is left alone
        voicePlate.remote = remote;
        voicePlate.show(state, text);
    }

    /** 2.23: «Включи HDMI 2» said into the phone: input [n] of its kind (HDMI by default). */
    boolean voiceInput(int n) {
        return openInputNumber(this, n);
    }

    static boolean openInputNumber(android.content.Context c, int n) {
        java.util.List<Inputs.Item> all = Inputs.load(c);
        java.util.List<Inputs.Item> hdmi = new java.util.ArrayList<>();
        for (Inputs.Item it : all) {
            if (it.label != null && it.label.toUpperCase(java.util.Locale.ROOT).contains("HDMI")) hdmi.add(it);
        }
        Inputs.Item pick = null;
        for (Inputs.Item it : hdmi) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(it.label);
            if (m.find() && Integer.toString(n).equals(m.group())) { pick = it; break; }
        }
        if (pick == null && n >= 1 && n <= hdmi.size()) pick = hdmi.get(n - 1);
        if (pick == null) {
            log("voice: no HDMI " + n + " among " + all.size() + " input(s)");
            return false;
        }
        log("voice: HDMI " + n + " → " + pick.label);
        return Inputs.open(c, pick);
    }

    void stopPrayer() {
        handler.removeCallbacks(prayerHide);
        if (azan != null) {
            try { azan.stop(); } catch (Throwable ignored) {}
            try { azan.release(); } catch (Throwable ignored) {}
            azan = null;
        }
        if (prayerView != null) {
            try { ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).removeView(prayerView); } catch (Throwable ignored) {}
            prayerView = null;
            updateKeyFilter();
        }
    }

    private android.view.View nightView;
    private int nightShown = -1;
    private final Runnable nightTick = new Runnable() {
        @Override public void run() { updateNight(); }
    };

    /** Shows, changes or removes the veil to match the settings and the clock. */
    void updateNight() {
        handler.removeCallbacks(nightTick);
        Prefs p = new Prefs(this);
        int level = p.nightNow() ? p.nightLevel() : 0;
        if (level != nightShown) {
            removeNight();
            if (level > 0) addNight(level);
        }
        if (p.nightMode() == Prefs.NIGHT_SCHEDULE) handler.postDelayed(nightTick, 30_000);
    }

    private void addNight(int level) {
        if (android.os.Build.VERSION.SDK_INT < 22) return; // no accessibility overlay before 5.1
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            android.view.View v = new android.view.View(this);
            // warm amber over a little black: blue goes down first, brightness with it
            float a = level / 5f;
            int amber = Math.round(a * 0.30f * 255) << 24 | 0xFF8A1E;
            int dark = Math.round(a * 0.40f * 255) << 24;
            v.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                    new android.graphics.drawable.ColorDrawable(dark),
                    new android.graphics.drawable.ColorDrawable(amber)}));
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);
            wm.addView(v, lp);
            nightView = v;
            nightShown = level;
        } catch (Throwable t) {
            android.util.Log.w("TVCleanzerNight", "overlay: " + t);
            nightShown = 0;
        }
    }

    private void removeNight() {
        if (nightView != null) {
            try { ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).removeView(nightView); } catch (Throwable ignored) {}
            nightView = null;
        }
        nightShown = 0;
    }

    static boolean usageAccess(Context c) {
        if (android.os.Build.VERSION.SDK_INT < 22) return false;
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            @SuppressWarnings("deprecation")
            int mode = ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), c.getPackageName());
            return mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cs = event.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        CharSequence ecls = event.getClassName();
        String cls = ecls == null ? "" : ecls.toString();
        bootAudioWindow(pkg, cls);
        // «The owner is still in it»: Google TV draws its panels from the home package, so there
        // it means the same screen, not the same package (TCL Smart TV Pro, 0.65: a launcherx
        // screen came first and its home screen was then never replaced — «same true»)
        kidsWindow(pkg, cls);
        // 2.59: the TV's own assistant on screen — a voice session (see voiceAsked)
        if (VOICE_UIS.contains(pkg)) {
            if (!inVoice()) log(pkg + "/" + cls + ": the TV's voice assistant, a voice session");
            voiceAsked(this);
        }
        boolean wasSame = pkg.equals(lastPkg) && (!CLASS_STRICT.contains(pkg) || cls.equals(lastCls));
        final boolean fromOther = !pkg.equals(lastPkg); // 3.04: came from another app (or ours)
        if (fromOther) RecentsActivity.saw(this, pkg); // 3.24
        // 2.94: which app each one was opened from — a catalog that hands its film to an outside
        // player (МирКино → Vimu, Just Player, DDD: «открывает главный экран плеера», Evgen)
        if (!pkg.equals(lastPkg) && lastPkg != null && !lastPkg.isEmpty() && !lastPkg.equals(getPackageName())
                && !lastPkg.equals("com.android.systemui") && !lastPkg.equals("android")
                && !stockHomes.contains(lastPkg) && !HIJACKERS.contains(lastPkg)) {
            synchronized (CAME_FROM) { CAME_FROM.put(pkg, lastPkg); }
        } else if (!pkg.equals(lastPkg) && getPackageName().equals(lastPkg)) {
            // opened from our home: by itself, not handed over
            synchronized (CAME_FROM) { CAME_FROM.remove(pkg); }
        }
        lastPkg = pkg;
        lastCls = cls;
        ClockOver.follow(this, pkg, stockHomes); // 2.99 «Часы поверх приложений»
        boolean watch = HIJACKERS.contains(pkg) || stockHomes.contains(pkg);

        // The input opened from us is up: the quiet time has done its job. Whatever comes after
        // (the TCL player closing on «no signal», Home) is handled as usual — with the quiet
        // still on, launcherx's home stayed after an input (TCL 43V6C, 1.3.79).
        if (quietUntil > 0 && (tvPlayers.contains(pkg) || tvPlayerClasses.contains(lastCls))) {
            log(pkg + "/" + lastCls + ": the input is up");
            quietUntil = 0;
        }
        if (!isStock(pkg)) {
            if (watch) log(pkg + "/" + lastCls + ": a TV player, left");
            if (!pkg.equals(getPackageName()) && !pkg.equals("android")) allowedStockPkg = null;
            return;
        }
        if (pkg.equals(allowedStockPkg)) { log(pkg + ": opened from us"); return; }
        if (SystemClock.uptimeMillis() < quietUntil) {
            if (CLASS_STRICT.contains(pkg) && stockHomeScreen(pkg, lastCls)) {
                // Google TV's home screen while an input opens: a step on the way to the player,
                // or where the TV fell back to. Still there in a moment: it is the latter.
                final String homeCls = lastCls;
                log(pkg + ": home screen while an input opens, checking again");
                handler.postDelayed(() -> {
                    if (pkg.equals(lastPkg) && homeCls.equals(lastCls) && pkg.equals(frontPackage())
                            && !pkg.equals(allowedStockPkg) && !fighting(pkg)) {
                        log(pkg + ": still on its home screen, replacing");
                        quietUntil = 0;
                        openHome();
                    }
                }, 3000);
                return;
            }
            log(pkg + ": an input is opening");
            return;
        }
        // Google TV: its Inputs / Settings panels (and on TCL the inputs themselves) are this
        // package too; only its home screen goes
        if (!stockHomeScreen(pkg, lastCls)) {
            log(pkg + "/" + lastCls + ": not its home screen");
            // 3.04: TCL's G10 board (Smart TV Pro, UMID) brings launcherx up on a real Home press as
            // a bare «android.widget.FrameLayout» window, never naming its HomeActivity: with the
            // smooth volume (keys not caught) Home stayed on the stock screen. A panel of launcherx
            // (Inputs, Settings) covers only part of the screen; its home screen covers all of it.
            if ("com.google.android.apps.tv.launcherx".equals(pkg) && fromOther && !keyAsked()
                    && (lastCls.startsWith("android.widget.") || lastCls.startsWith("android.view."))) {
                final String genericCls = lastCls;
                handler.postDelayed(() -> {
                    if (!pkg.equals(lastPkg) || !genericCls.equals(lastCls)) return;
                    String front = frontPackage();
                    if (getPackageName().equals(front)) {
                        // 3.16: a late window of launcherx, told after ours had already replaced it. It
                        // was remembered as the screen in front, so the next Home, when launcherx names
                        // only such a plain window again, was «still in it» and was never looked at
                        // (Xiaomi MiTV-AFMU0, 27.12.2026: «через раз вылазит родной лаунчер»)
                        lastPkg = getPackageName();
                        lastCls = "";
                        return;
                    }
                    if (!pkg.equals(front)) return;
                    if (pkg.equals(allowedStockPkg) || inVoice() || SystemClock.uptimeMillis() - recentsAt < 4000) return;
                    if (!coversScreen()) { log(pkg + ": a panel, left"); return; }
                    if (fighting(pkg)) return;
                    log(pkg + ": full screen behind a plain window, its home screen: replacing");
                    openHome();
                }, 250); // 3.06: was 600 ms, the stock screen showed for a second (UMID)
            }
            return;
        }
        if (SystemClock.uptimeMillis() - recentsAt < 4000) return; // Home twice: running apps
        // Settings / TV / Input key: Google TV draws these panels from its own home (TCL owners
        // lost both buttons because we kept replacing that home)
        if (keyAsked()) { log(pkg + ": asked for by key " + lastKeyCode); return; }
        if (watch) log(pkg + "/" + lastCls + ": home screen up (armed " + armed() + ", same " + wasSame + ")");
        if (armed()) {
            // right after Home / power-on: the firmware put its screen over ours
            if (armedRedirects >= 6) return; // it keeps fighting: give up rather than loop
            armedRedirects++;
            long since = SystemClock.uptimeMillis() - lastRedirect;
            if (since < 1200) {
                handler.postDelayed(() -> {
                    String now = frontPackage();
                    if (now != null && isStock(now) && !now.equals(allowedStockPkg)) openHome();
                }, 1300 - since);
            } else {
                openHome();
            }
            return;
        }
        if (FEATURE_HOMES.contains(pkg) || wasSame) { log(pkg + ": the owner is in it, left"); return; }
        // 2.59: asked for by voice a moment ago (the assistant's results live on the stock home)
        if (inVoice()) { log(pkg + "/" + lastCls + ": came up in a voice session, left"); return; }
        if (SystemClock.uptimeMillis() - lastRedirect < 1500) {
            // 1.66: Home pressed on our own home (TCL Smart TV Pro, key filter off for the volume):
            // launcherx came up twice within a second — the second one was dropped by this guard
            // and Google TV stayed. Look again once the guard is over instead.
            final String guardCls = lastCls;
            long wait = 1600 - (SystemClock.uptimeMillis() - lastRedirect);
            log(pkg + ": loop guard, checking again");
            handler.postDelayed(() -> {
                if (pkg.equals(lastPkg) && guardCls.equals(lastCls) && pkg.equals(frontPackage())
                        && !pkg.equals(allowedStockPkg) && !fighting(pkg)) {
                    log(pkg + ": still on its home screen, replacing");
                    openHome();
                }
            }, Math.max(100, wait));
            return;
        }
        if (fighting(pkg)) return;
        // 3.03 detector: keys are caught, yet the stock home came up with no Home press of ours
        // and not after Back (Google TV returns there from apps): someone took Home before us
        if (!(lastKeyCode == KeyEvent.KEYCODE_BACK && SystemClock.uptimeMillis() - lastKeyAt < 3000)
                && volumeFiltered(this, new Prefs(this))) {
            Detector.missedHome(this);
        }
        log(pkg + ": replacing");
        openHome();
    }

    private long fightFrom, fightPauseUntil;
    private int fights;

    /** The stock home back again and again right after we replaced it: the firmware fights.
     *  Only the 1.5 s loop guard stood between the two homes, and a TCL Smart TV Pro (55C745)
     *  «стал тупить жёстко» after a reboot. More than 4 times in 20 s: leave it for 2 minutes
     *  (a Home press still opens ours). */
    private boolean fighting(String pkg) {
        long now = SystemClock.uptimeMillis();
        if (now < fightPauseUntil) { log(pkg + ": it keeps coming back, left for now"); return true; }
        if (now - fightFrom > 20000) { fightFrom = now; fights = 0; }
        if (++fights > 4) {
            fightPauseUntil = now + 120000;
            log(pkg + ": came back " + fights + " times in 20 s, left for 2 min");
            smoothHomeHint();
            return true;
        }
        return false;
    }


    private long smoothHintAt;

    /** 2.97: the stock home keeps winning because the owner chose the smooth volume, and with it
     *  the launcher stopped catching Home (TCL Smart TV Pro, Google TV, 2.89: «не встаёт на кнопку
     *  home», the log said «owner: as the TV does»). Say where to change it, at most every 6 hours. */
    private void smoothHomeHint() {
        try {
            Prefs p = new Prefs(this);
            if (!p.volSmoothSet() || !p.volSmooth() || !p.keyMap().isEmpty() || !Policy.homeNeedsKeys(this)) return;
            long now = SystemClock.elapsedRealtime();
            if (smoothHintAt != 0 && now - smoothHintAt < 6 * 3600_000L) return;
            smoothHintAt = now;
            log("home: lost to the stock home because the owner chose the smooth volume, hint shown");
            android.widget.Toast.makeText(this, T.t("«Домой» открывает экран телевизора: в лаунчере выбрана плавная громкость. Чтобы открывался лаунчер: настройки лаунчера → «Громкость при зажатии» → «Шагами»"),
                    android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            log("home hint: " + t);
        }
    }

    // ── 2.97: what happens to the sound right after boot ────────────────────────────────────
    // MrakoBes (Xiaomi MZTU1, 1.3.327): the volume plate with «mute» comes up at every power-on.
    // For the first 90 s after boot the report says who changed the volume or the mute, which
    // windows came up and which volume keys came, and what was playing.

    private BroadcastReceiver bootAudio;
    private long bootAudioUntil;
    private int bootAudioLines;
    private final Runnable bootAudioEnd = () -> { bootAudioLog("watch over"); bootAudioStop(); };

    private void bootAudioWatch() {
        try {
            bootAudioUntil = SystemClock.uptimeMillis() + 90_000;
            bootAudioLines = 0;
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                int s = AudioManager.STREAM_MUSIC;
                boolean muted = android.os.Build.VERSION.SDK_INT >= 23 && am.isStreamMute(s);
                bootAudioLog("start: music " + am.getStreamVolume(s) + " of " + am.getStreamMaxVolume(s)
                        + (muted ? ", muted" : "") + ", ringer " + am.getRingerMode()
                        + ", playing " + am.isMusicActive() + ", look sound " + new Prefs(this).festSound()
                        + ", video wall " + new Prefs(this).liveWallOn() + " (sound " + new Prefs(this).liveSound() + ")");
            }
            bootAudio = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String a = String.valueOf(i.getAction());
                    int type = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                    String what;
                    if (a.endsWith("STREAM_MUTE_CHANGED_ACTION")) {
                        what = "mute " + i.getBooleanExtra("android.media.EXTRA_STREAM_VOLUME_MUTED", false);
                    } else if (a.endsWith("VOLUME_CHANGED_ACTION")) {
                        what = "volume " + i.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
                                + "→" + i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1);
                    } else {
                        what = a.substring(a.lastIndexOf('.') + 1);
                    }
                    AudioManager am2 = (AudioManager) getSystemService(AUDIO_SERVICE);
                    bootAudioLog(what + (type >= 0 ? " (stream " + type + ")" : "") + ", front " + lastPkg
                            + (am2 != null ? ", playing " + am2.isMusicActive() : ""));
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction("android.media.VOLUME_CHANGED_ACTION");
            f.addAction("android.media.STREAM_MUTE_CHANGED_ACTION");
            f.addAction("android.media.MASTER_MUTE_CHANGED_ACTION");
            f.addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG);
            f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            registerReceiver(bootAudio, f);
            handler.postDelayed(bootAudioEnd, 90_000);
        } catch (Throwable t) {
            log("boot sound: " + t);
            bootAudioStop();
        }
    }

    private void bootAudioStop() {
        bootAudioUntil = 0;
        handler.removeCallbacks(bootAudioEnd);
        if (bootAudio != null) try { unregisterReceiver(bootAudio); } catch (Throwable ignored) {}
        bootAudio = null;
    }

    private void bootAudioWindow(String pkg, String cls) {
        if (bootAudioUntil == 0) return;
        if (SystemClock.uptimeMillis() > bootAudioUntil) { bootAudioStop(); return; }
        bootAudioLog("window " + pkg + "/" + cls);
    }

    private void bootAudioLog(String s) {
        if (bootAudioLines++ > 40) return;
        log("boot sound " + SystemClock.elapsedRealtime() / 1000 + " s: " + s);
    }

    private void openHome() {
        if (CrashGuard.standingAside(this)) { // 1.43: the TV's own home for a few minutes
            log("home: not opened, standing aside after crashes"); // 3.29: it was silent, a report could not say why
            return;
        }
        lastRedirect = SystemClock.uptimeMillis();
        lastPkg = getPackageName();
        lastCls = "";
        Intent i = new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try { startActivity(i); } catch (Throwable t) { log("home: " + t); }
        // 3.30: looked at again: some firmwares hold a start back for 5 s after Home or drop it. A Fire TV
        // AFTKRT said «replacing» and Amazon's home stayed (ДМИТРИЙ ТV СОМ, 30.12.2026).
        final long asked = lastRedirect;
        for (final long d : new long[]{1800, 5600}) {
            handler.postDelayed(() -> {
                if (lastRedirect != asked || lastKeyAt > asked + 400) return; // asked anew, or the owner acts
                String front = frontPackage();
                if (front == null || !isStock(front) || front.equals(allowedStockPkg) || inVoice()) return;
                if (!getPackageName().equals(lastPkg)) return; // another screen came up since: its own rules
                if (CLASS_STRICT.contains(front) && !coversScreen()) return; // a panel, not its home
                if (CrashGuard.standingAside(this)) return;
                log("home: " + front + " still in front after " + d + " ms, once more");
                try { startActivity(new Intent(i)); } catch (Throwable t) { log("home: " + t); }
            }, d);
        }
    }

    // ── 3.30: power on a TV whose own menu the remote cannot move over (HomeActivity.powerMenu) ──

    /** Off as the power key does it: the TV sleeps. */
    void sleepNow() {
        boolean ok = android.os.Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        log("power: off by the service" + (ok ? "" : " refused, the TV's menu"));
        if (!ok) performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
    }

    /** The TV's own power menu, and «Restart» pressed in it by its name in the TV's language. */
    void restartTv() {
        if (!performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)) { log("power: no menu"); return; }
        String name = null;
        try {
            android.content.res.Resources r = android.content.res.Resources.getSystem();
            int id = r.getIdentifier("global_action_restart", "string", "android");
            if (id != 0) name = r.getString(id);
        } catch (Throwable ignored) {}
        final String want = name;
        if (want == null || want.isEmpty()) { log("power: the TV does not name «restart»"); return; }
        pressRestart(want, 0);
    }

    private void pressRestart(final String want, final int n) {
        if (n > 24) { log("power: «" + want + "» not seen in the TV's menu"); return; }
        handler.postDelayed(() -> {
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                CharSequence p = root == null ? null : root.getPackageName();
                if (p != null && !getPackageName().contentEquals(p)) {
                    for (AccessibilityNodeInfo x : root.findAccessibilityNodeInfosByText(want)) {
                        AccessibilityNodeInfo c = x;
                        for (int i = 0; i < 5 && c != null && !c.isClickable(); i++) c = c.getParent();
                        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            log("power: «" + want + "» pressed");
                            return;
                        }
                    }
                }
            } catch (Throwable t) {
                log("power: " + t);
            }
            pressRestart(want, n + 1);
        }, 500);
    }

    @Override
    public void onInterrupt() {}
}
