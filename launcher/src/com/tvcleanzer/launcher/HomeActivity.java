package com.tvcleanzer.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The home screen: clock, favourites row, all apps grid. */
public class HomeActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String[] DEFAULT_FAVORITES = {
            "com.google.android.youtube.tv", "com.netflix.ninja", "ru.kinopoisk",
            "ru.ivi.client", "com.spotify.tv.android", "org.videolan.vlc",
            "com.plexapp.android", "com.android.vending", "com.android.tv.settings",
    };
    /** Per tile size (Prefs.TILES_*): apps per row and favourites visible at once. */
    private static final int[] GRID_COLUMNS = {7, 6, 5};
    // 1.61: one more per row in every size (Roman: «средние и мелкие всё равно большеваты»)
    private static final int[] FAV_VISIBLE = {6, 5, 4};

    private Prefs prefs;
    private PackageManager pm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<String, Drawable> artCache = new HashMap<>();
    private final Map<String, Boolean> bannerCache = new HashMap<>();
    /** «Витрина»: the blurred colour wash behind the focused app, per package. */
    private final Map<String, android.graphics.Bitmap> heroCache = new HashMap<>();
    private TextView heroTitle;
    private final android.widget.ImageView[] heroViews = new android.widget.ImageView[2];
    private int heroFront;
    private String heroPkg;
    private float heroAlpha = 0.95f;
    private final Runnable heroUpdate = this::updateHero;
    private List<AppEntry> apps = new ArrayList<>();
    /** The "Apps" grid as shown (own order first), for moving tiles left/right. */
    private List<AppEntry> gridOrder = new ArrayList<>();
    private List<AppEntry> favorites = new ArrayList<>();
    private final Set<String> homeApps = new java.util.HashSet<>();
    private List<Inputs.Item> inputs = new ArrayList<>();
    private android.graphics.Bitmap wallBitmap;
    private String wallKey = "";
    private android.widget.ImageView wallView;
    private int homePhotoIdx;

    private FrameLayout root;
    /** Holds [root] and, on top while the launcher starts, the loading screen. */
    private FrameLayout frame;
    private SplashView splash;
    private boolean appsLoaded, wallPending;
    private ScrollView scroll;
    private View favTitle, favShelf;   // the favourites block of the tiles home (null without one)
    /** The first row of apps under the favourites (0.96: ▼ from the favourites lands there at once). */
    private LinearLayout firstGridRow;
    private boolean focusHooked;
    private boolean resumed, dirty;
    private boolean entered;                       // entrance animation played
    /** Clock style: the full app grid is open ("All apps"); Back or Home returns to the clock. */
    private boolean showGrid;
    private TextView weatherView;
    /** 1.31, the top bar as on UMID's picture: the weather's picture and a big temperature beside
     *  the date, [weatherView] the city and the sky under both. Null in the other layouts. */
    private android.widget.ImageView weatherPic;
    private TextView weatherTemp;
    private View weatherDiv;
    private int weatherPicPx;
    /** 1.35: the block's day and date as plain text, set by us (TextClocks there stayed empty on
     *  UMID's TCL, Android 12, even with a width), checked every minute while the home is up. */
    private TextView blockDay, blockDate;
    private final Runnable blockDateTick = new Runnable() {
        @Override public void run() {
            updateBlockDate();
            if (resumed && blockDay != null) main.postDelayed(this, 60_000L);
        }
    };

    private void updateBlockDate() {
        if (blockDay == null || blockDate == null) return;
        java.util.Date now = new java.util.Date();
        java.util.Locale l = java.util.Locale.getDefault();
        blockDay.setText(new java.text.SimpleDateFormat("EEEE", l).format(now));
        blockDate.setText(new java.text.SimpleDateFormat(
                android.text.format.DateFormat.getBestDateTimePattern(l, "dMMMM"), l).format(now));
    }
    /** The «·» before the weather in the one-line clock: hidden with it. */
    private View weatherSep;
    private final List<View> ambientGlows = new ArrayList<>();
    private android.animation.ValueAnimator ambientAnim;

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String pkg = i.getData() != null ? i.getData().getSchemeSpecificPart() : null;
            if (pkg != null) {
                for (java.util.Iterator<String> it = artCache.keySet().iterator(); it.hasNext(); ) {
                    if (it.next().startsWith(pkg + "#")) it.remove();
                }
                for (java.util.Iterator<String> it = bannerCache.keySet().iterator(); it.hasNext(); ) {
                    if (it.next().startsWith(pkg + "#")) it.remove();
                }
                heroCache.remove(pkg);
            }
            reloadApps();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        Glyphs.init(this);
        super.onCreate(b);
        // 1.43: crashed twice lately (CrashGuard): the TV's own home for a few minutes, never a loop
        CrashGuard.install(this);
        if (CrashGuard.standingAside(this) && CrashGuard.openStockHome(this)) {
            aside = true;
            finish();
            return;
        }
        CrashGuard.started(this);
        TclInput.ensure(this); // 1.43: TCL lets apps with a TV input start at boot
        prefs = new Prefs(this);
        pm = getPackageManager();
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackground(Ui.background(prefs.skin()));
        frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (prefs.splash()) {
            splash = new SplashView(this, prefs.skin());
            frame.addView(splash, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            main.postDelayed(hideSplash, 7000);     // never stay longer than this
        }
        setContentView(frame);

        prefs.sp.registerOnSharedPreferenceChangeListener(this);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
        // after a reboot Wi-Fi comes up after the home screen: keep the pill (and weather) current
        try { registerReceiver(netChanged, new IntentFilter("android.net.conn.CONNECTIVITY_CHANGE")); } catch (Exception ignored) {}
        // 2.99: the USB icon comes and goes with the stick
        try {
            IntentFilter mf = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
            mf.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
            mf.addAction(Intent.ACTION_MEDIA_REMOVED);
            mf.addAction(Intent.ACTION_MEDIA_EJECT);
            mf.addDataScheme("file");
            registerReceiver(mediaChanged, mf);
        } catch (Exception ignored) {}
        watchNetwork();
        watchBluetooth();
        reloadApps();
        maybeChooseInput(getIntent());
    }

    @Override
    protected void onDestroy() {
        if (inputCallback != null && android.os.Build.VERSION.SDK_INT >= 21) {
            try {
                ((android.media.tv.TvInputManager) getSystemService(TV_INPUT_SERVICE))
                        .unregisterCallback((android.media.tv.TvInputManager.TvInputCallback) inputCallback);
            } catch (Throwable ignored) {}
            inputCallback = null;
        }
        if (aside) { super.onDestroy(); return; }
        if (nowPlaying != null) nowPlaying.pause();
        if (weatherFx != null) weatherFx.stop();
        if (festBack != null) festBack.stop();
        if (festFront != null) festFront.stop();
        if (festFilm != null) festFilm.stop();
        CrashGuard.settled(this); // a normal close is no crash
        main.removeCallbacks(settle);
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this);
        try { unregisterReceiver(packages); } catch (Exception ignored) {}
        try { unregisterReceiver(netChanged); } catch (Exception ignored) {}
        try { unregisterReceiver(mediaChanged); } catch (Exception ignored) {}
        unwatchNetwork();
        if (btReceiver != null) {
            try { unregisterReceiver(btReceiver); } catch (Exception ignored) {}
            btReceiver = null;
        }
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        HomeWatch.coverOff(); // 1.79: the picture of us over the stock home has done its job
        // 1.84: back on ours — the stock home opened on purpose is over (where the Home-key
        // service does not run, nothing else cleared it and the watch would leave it for good)
        if (HomeKeyService.running == null) HomeKeyService.allowedStockPkg = null;
        if (aside) return;
        resumed = true;
        LauncherUpdate.maybeTell(this); // 3.33
        liveAgain = 0;
        // a start that reached the screen and lived a few seconds is a good one (short: a box that
        // kills the home's process often — be311 — must not count as crashing)
        main.removeCallbacks(settle);
        main.postDelayed(settle, 5000);
        armFrame();
        LanRemote.ensure(this); // 1.40: the phone's remote over Wi-Fi
        if (weatherFx != null) weatherFx.start();
        if (festBack != null) festBack.start();
        if (festFront != null) festFront.start();
        if (festFilm != null) festFilm.start();
        if (nowPlaying != null) nowPlaying.resume();
        showBattery();
        HomeWatch.ensure(this); // 1.39: be311 / com.master.t972 — the box drops the Home-key service
        bootKeep();
        // 1.85: said once where the default went back to the TV's own volume
        if (!prefs.keysHintShown()) {
            prefs.setKeysHintShown();
            if (Policy.volumeBackToTv(this, prefs)) {
                Toast.makeText(this, T.t("Громкость снова плавная, как у телевизора. Нужны кнопка «Источник» или двойное «Домой» — настройки лаунчера → «Громкость при зажатии» → «Шагами»"),
                        Toast.LENGTH_LONG).show();
            }
            HomeKeyService hs = HomeKeyService.running;
            if (hs != null) hs.updateKeyFilter();
        }
        KeeperJob.schedule(this); // 1.50: a force stop (an update) cancels it
        // 3.03: «Домой» taken by another app, seen by the detector: the card with the way out
        main.postDelayed(() -> { if (resumed) Detector.maybeShow(this, prefs); }, 1500);
        if (blockDay != null) { main.removeCallbacks(blockDateTick); main.post(blockDateTick); }
        if (prefs.nextSkinIfDue()) dirty = true; // «Автосмена темы»
        // 2.37: the players' listener is allowed but Android has not connected it (a TCL
        // BeyondTV after the launcher's update: access given, nothing ever recorded): ask again
        if ((prefs.watchRow() || prefs.nowPlaying()) && !NowPlayingListener.connected
                && android.os.Build.VERSION.SDK_INT >= 24 && NowPlaying.allowed(this)
                && android.os.SystemClock.elapsedRealtime() - rebindAsked > 60_000) {
            rebindAsked = android.os.SystemClock.elapsedRealtime();
            try {
                android.service.notification.NotificationListenerService.requestRebind(
                        new android.content.ComponentName(this, NowPlayingListener.class));
                HomeKeyService.log("watch: the players' listener was not connected, asked to rebind");
            } catch (Throwable t) {
                HomeKeyService.log("watch: rebind failed " + t);
            }
        }
        // 2.39: the kids' time is over / bedtime: the lock screen, not the home
        if (KidsTime.state(this) != KidsTime.FREE && !KidsLockActivity.up) KidsLockActivity.show(this, "home");
        // 2.31: something new to continue (watched while we were away): the row follows
        // 2.49: only when what the row shows changed — a rebuild puts the focus back and a press
        // that falls into it lands elsewhere (a tester's video: OK on the YouTube card opened
        // Google Play, the first favourite, the home having been rebuilt that moment)
        if (WatchHistory.rev != watchBuiltRev && prefs.watchRow() && !prefs.kids()) {
            watchBuiltRev = WatchHistory.rev;
            if (!WatchHistory.shown(this).equals(watchShown)) dirty = true;
        }
        // 2.74: a video wallpaper that played before and then failed is tried again when the home
        // comes back. The TV's tuner takes the only decoder while channels are flipped, and the
        // photo stayed until the TV was switched off and on (hakxer, TCL 50C725: «видеообои
        // отваливаются после пролистывания каналов»).
        if (liveFailedRev != -1 && LiveWall.everPlayed
                && android.os.SystemClock.uptimeMillis() - liveFailedAt > 15000) {
            HomeKeyService.log("live wallpaper: failed earlier after playing, trying again");
            liveFailedRev = -1;
            wallKey = "";
            dirty = true;
        }
        // 2.75: the day changed while the home was away: a look's dates may have begun or ended
        { if (!festSay(prefs.fest()).equals(festShown)) dirty = true; }
        if (inputsStale) { inputsStale = false; reloadApps(); }
        if (dirty) { dirty = false; build(); } else startAmbient();
        main.removeCallbacks(liveStop);
        if (liveWall != null) liveWall.play();
        if (prayerCard != null) { main.removeCallbacks(prayerTick); main.post(prayerTick); }
        main.removeCallbacks(horoTick);
        main.post(this::placeHoro);
        maybeAutostart();
        main.removeCallbacks(weatherTick);
        main.post(weatherTick);
        main.removeCallbacks(memTick);
        main.post(memTick); // right away: the TV may have slept for hours
        main.removeCallbacks(homePhotoTick);
        main.postDelayed(homePhotoTick, Math.max(30, prefs.photoSec()) * 1000L);
    }

    /** The home screen is drawn (apps listed, photo decoded): let the loading screen go,
     *  after it has been up for at least a moment so it doesn't just flash. */
    private void maybeHideSplash() {
        if (splash == null || splash.leaving() || !appsLoaded || wallPending) return;
        main.removeCallbacks(hideSplash);
        main.postDelayed(hideSplash, Math.max(0, 1600 - splash.age()));
    }

    private final Runnable hideSplash = new Runnable() {
        @Override public void run() {
            final SplashView s = splash;
            if (s == null || s.leaving()) return;
            main.removeCallbacks(this);
            s.dismiss(() -> {
                frame.removeView(s);
                if (splash == s) splash = null;
                View f = getCurrentFocus();
                if (f == null) root.requestFocus();
            });
        }
    };

    /** Home background through the photo-frame photos, one every photoSec (at least 30 s). */
    private final Runnable homePhotoTick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            long every = Math.max(30, prefs.photoSec()) * 1000L;
            final List<java.io.File> list = prefs.homePhotos() && !prefs.kids() ? Photos.list(HomeActivity.this)
                    : new ArrayList<java.io.File>();
            if (list.size() > 1 && wallView != null) {
                homePhotoIdx = (homePhotoIdx + 1) % list.size();
                final java.io.File f = list.get(homePhotoIdx);
                io.execute(() -> {
                    final android.graphics.Bitmap b = Photos.load(HomeActivity.this, f);
                    main.post(() -> {
                        final android.widget.ImageView v = wallView;
                        if (b == null || v == null) return;
                        wallBitmap = b;
                        // frame-by-frame, like the photo frame: View animations follow the TV's
                        // animation scale (often 0) and the photos would just "click"
                        fade(v, 1f, 0f, 700, () -> {
                            v.setImageBitmap(b);
                            fade(v, 0f, 1f, 900, null);
                        });
                    });
                });
            }
            main.postDelayed(this, every);
        }
    };

    private void fade(final View v, final float from, final float to, final long ms, final Runnable end) {
        final long start = android.os.SystemClock.uptimeMillis();
        main.post(new Runnable() {
            @Override public void run() {
                float t = Math.min(1f, (android.os.SystemClock.uptimeMillis() - start) / (float) ms);
                float e = t * t * (3f - 2f * t);
                v.setAlpha(from + (to - from) * e);
                if (t < 1f) main.postDelayed(this, 16);
                else if (end != null) end.run();
            }
        });
    }

    /** The home screen can stay open for hours: re-check the weather every 10 minutes while visible. */
    private final Runnable weatherTick = new Runnable() {
        @Override public void run() {
            updateWeatherView(); // 1.48: what the forecast screen fetched meanwhile
            refreshWeather();
            // No reading yet (new city, network not up after boot): try again in a minute.
            long next = prefs.hasWeather() && prefs.weatherTs() == 0 ? 60 * 1000L : 10 * 60 * 1000L;
            if (resumed) main.postDelayed(this, next);
        }
    };

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (aside) return;
        if (showGrid) { showGrid = false; build(); }
        // 2.71: Home pressed on the home screen itself goes to the first tile, as Back does and as
        // the stock home did (hakxer, TCL 50C725). Coming back from an app the place is kept:
        // then we were paused long before this. «Just paused» counts as on screen — Home on our
        // own home pauses and resumes us on some TVs (a Philips Google TV, 2.54).
        // 3.30: Home over our own settings too: the cursor stayed on ⚙ (hakxer)
        boolean onHome = resumed || SystemClock.uptimeMillis() - pausedAt < 1500 || SettingsActivity.onScreen();
        if (onHome && !intent.getBooleanExtra(EXTRA_INPUTS, false) && scroll != null) {
            scroll.smoothScrollTo(0, 0);
            focusFirst();
        }
        maybeChooseInput(intent);
    }

    /** 2.71: when this screen last left the front (uptime, ms). */
    private long pausedAt;
    private String lastWallSaid;

    /** The remote's Source key, answered by our key service where the stock home is off. */
    static final String EXTRA_INPUTS = "inputs";

    private void maybeChooseInput(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_INPUTS, false)) return;
        intent.removeExtra(EXTRA_INPUTS);
        if (!appsLoaded) { chooseInputPending = true; return; } // the list is still loading
        if (inputs.isEmpty()) {
            Toast.makeText(this, T.t("Источники не найдены"), Toast.LENGTH_SHORT).show();
            return;
        }
        chooseInput();
    }

    private boolean chooseInputPending;

    private void refreshWeather() {
        if (!prefs.hasWeather()) return;
        io.execute(() -> {
            if (Weather.refreshIfStale(prefs)) main.post(this::updateWeatherView);
        });
    }

    /** 1.71: the one-line weather — its picture and its words side by side, each centred on its own
     *  (Sergey: the line was built round the picture and the words sat below the plate's middle). */
    private android.widget.ImageView weatherLinePic;
    private LinearLayout weatherChip;

    /** 1.71: the letters drawn a little up so they sit in the middle of their line: TV fonts keep
     *  room above the letters for accents, and the words sat below the glass's middle (Sergey:
     *  «весь текст ниже центра рамки»). Digits are the yardstick; after layout, as the clock's size
     *  may still change. */
    private static void liftGlyphs(final TextView t) {
        t.post(() -> {
            android.graphics.Paint p = t.getPaint();
            android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
            android.graphics.Rect b = new android.graphics.Rect();
            p.getTextBounds("0123456789", 0, 10, b);
            float box = t.getIncludeFontPadding() ? (fm.top + fm.bottom) / 2f : (fm.ascent + fm.descent) / 2f;
            float off = (b.top + b.bottom) / 2f - box;
            t.setTranslationY(off > 0 ? -off : 0);
        });
    }

    private LinearLayout weatherChip(TextView tv) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        weatherLinePic = new android.widget.ImageView(this);
        weatherLinePic.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int s = Math.round(tv.getTextSize() * 1.3f);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(s, s);
        ip.rightMargin = Math.round(tv.getTextSize() * 0.4f);
        chip.addView(weatherLinePic, ip);
        chip.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        weatherChip = chip;
        return chip;
    }

    private void updateWeatherView() {
        if (root != null) root.post(this::inkClock);
        if (weatherView == null) return;
        if (weatherTemp != null) {
            updateWeatherBlock();
            return;
        }
        String w = Weather.line(prefs);
        weatherView.setText(w == null ? "" : w);
        weatherView.setVisibility(w == null ? View.GONE : View.VISIBLE);
        if (weatherLinePic != null && weatherChip != null && weatherView.getParent() == weatherChip) {
            android.graphics.drawable.Drawable d = w == null ? null : WeatherIcons.icon(this, prefs, weatherView.getTextSize());
            weatherLinePic.setImageDrawable(d);
            weatherLinePic.setVisibility(d == null ? View.GONE : View.VISIBLE);
            weatherChip.setVisibility(w == null ? View.GONE : View.VISIBLE);
            if (d != null && weatherChip.hasFocus() || weatherChip.isFocused()) focusInk(weatherChip, true);
        } else {
            WeatherIcons.apply(this, prefs, weatherView); // 1.30: the pack's picture before the text
        }
        if (weatherSep != null) weatherSep.setVisibility(w == null ? View.GONE : View.VISIBLE);
    }

    // ── 1.32: the photo frame when the TV does not start it ─────────────────────────────
    // Xiaomi MiTV-AFKR0 (Android 14): the frame is the TV's screensaver and opens on request, but
    // the TV never started it after the idle time. While the home screen is in front and nobody
    // presses anything, we open it ourselves half a minute after the time the TV should have.
    // Where the TV does start it, the home screen is covered (no window focus) and nothing happens.
    private final Runnable frameTick = () -> {
        if (!resumed || !hasWindowFocus()) return;
        HomeKeyService.log("frame: the TV did not start its screensaver, opening the photo frame");
        try {
            startActivity(new Intent(this, FrameActivity.class));
        } catch (Exception e) {
            HomeKeyService.log("frame: " + e);
        }
    };

    /** Idle time before our own photo frame, or 0: only when the frame is the TV's screensaver. */
    private long frameDelayMs() {
        try {
            android.content.ContentResolver cr = getContentResolver();
            String comp = Settings.Secure.getString(cr, "screensaver_components");
            if (comp == null || !comp.contains("PhotoDream")) return 0;
            if (Settings.Secure.getInt(cr, "screensaver_enabled", 1) == 0) return 0;
            long off = Settings.System.getLong(cr, Settings.System.SCREEN_OFF_TIMEOUT, 0);
            if (off <= 0 || off > 6 * 60 * 60 * 1000L) return 0;
            return off + 30_000L;
        } catch (Exception e) {
            return 0;
        }
    }

    private void armFrame() {
        main.removeCallbacks(frameTick);
        long d = frameDelayMs();
        if (d > 0) main.postDelayed(frameTick, d);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        bootTouched = true;
        if (aside) return;
        if (resumed) armFrame(); // a key pressed: the idle time starts again
    }

    /** The system's power menu (switch off, restart — whatever the TV offers), which only an
     *  accessibility service may open. */
    private void powerMenu() {
        // 1.73: a TCL 55C745 shows the menu ~10 s after the call; presses meanwhile each opened
        // one more (Serg: «5 раз вылетает то самое меню»). One call, then wait for it.
        long now = android.os.SystemClock.uptimeMillis();
        if (now - powerAsked < 12000) return;
        powerAsked = now;
        HomeKeyService s = HomeKeyService.running;
        // 3.30: on a Sony with Android 9–12 the remote cannot move over the TV's own power menu, only an
        // air mouse can (ДМИТРИЙ ТV СОМ, 30.12.2026); before Android 13 a service may not press ▲▼ for it.
        // There the choice is ours: off by the service, restart pressed in the TV's menu by name.
        if (s != null && sonyPower()) {
            powerAsked = 0;
            Ui.menu(this, T.t("Питание"), new String[]{T.t("Выключить"), T.t("Перезагрузить"), T.t("Меню питания телевизора")}, i -> {
                HomeKeyService k = HomeKeyService.running;
                if (k == null) return;
                if (i == 0) k.sleepNow();
                else if (i == 1) k.restartTv();
                else k.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
            });
            return;
        }
        boolean ok = false;
        try {
            if (s != null) ok = s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
        } catch (Throwable t) {
            HomeKeyService.log("power: " + t);
        }
        if (!ok) {
            powerAsked = 0;
            android.widget.Toast.makeText(this, T.t("Меню питания открывается, когда включена служба «TVCleanzer: кнопка Домой» (Настройки → Специальные возможности)."),
                    android.widget.Toast.LENGTH_LONG).show();
            // 2.34: and straight to where it is switched on (Яндекс ТВ drops the service: HARTENS)
            HomeKeyService.log("power: no Home-key service, opening its settings");
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                try { startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
            }
        } else {
            android.widget.Toast.makeText(this, T.t("Открываю меню питания…"), android.widget.Toast.LENGTH_SHORT).show();
            // 2.98: on some TVs and the Android TV emulator the system power dialog opens with
            // nothing highlighted, so the remote can't reach «Выключить»/«Перезагрузить» (a tester:
            // «нет фокуса на плашку с выключением»). On Android 13+ we nudge focus into it with the
            // service's own D-pad once it actually shows — which can be ~10 s later on a TCL 55C745,
            // so we wait for the focus to leave us rather than a fixed delay.
            powerNudge = android.os.Build.VERSION.SDK_INT >= 33;
        }
    }

    private static boolean sonyPower() {
        int sdk = android.os.Build.VERSION.SDK_INT;
        return sdk >= 28 && sdk < 33 && (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND)
                .toLowerCase(java.util.Locale.ROOT).contains("sony");
    }

    /** When the power menu was last asked for (uptime ms); cleared once it shows. */
    private long powerAsked;
    /** The system power dialog was opened and still needs a D-pad nudge to show its focus. */
    private boolean powerNudge;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            powerAsked = 0; // a menu (the power one too) took the focus
            if (powerNudge) { powerNudge = false; main.postDelayed(this::nudgePowerFocus, 450); }
        }
    }

    /** Move focus onto the system power dialog's first tile: one D-pad down to make a tile light up,
     *  then up so the top one («Выключить») is the selected one — never «центр», which would fire it. */
    private void nudgePowerFocus() {
        HomeKeyService s = HomeKeyService.running;
        if (s == null || android.os.Build.VERSION.SDK_INT < 33) return;
        try {
            s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_DOWN);
            main.postDelayed(() -> {
                HomeKeyService s2 = HomeKeyService.running;
                if (s2 != null) try {
                    s2.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DPAD_UP);
                } catch (Throwable ignored) {}
            }, 160);
        } catch (Throwable t) {
            HomeKeyService.log("power focus: " + t);
        }
    }

    /** 1.43: standing aside after crashes (CrashGuard): nothing else runs in this instance. */
    private boolean aside;
    private final Runnable settle = () -> CrashGuard.settled(this);

    /** The TV's assistant (Google Assistant / Gemini), else Android's voice search. False when
     *  neither answers: the key goes on to Android. */
    private boolean openAssistant(int deviceId) {
        // 3.03: Google TV pinned hard: the assistant's window lived in launcherx, now switched off
        if (HomeKeyService.googleTvPinned(this)) {
            HomeKeyService.log("search key: own voice window (Google TV home off)");
            VoiceActivity.start(this);
            return true;
        }
        Intent[] tries = {
                new Intent(Intent.ACTION_ASSIST).putExtra(Intent.EXTRA_ASSIST_INPUT_DEVICE_ID, deviceId),
                new Intent("android.speech.action.WEB_SEARCH"),
        };
        for (Intent i : tries) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("search key: " + i.getAction());
                return true;
            } catch (Exception ignored) {}
        }
        HomeKeyService.log("search key: no assistant answered");
        return false;
    }

    /** 1.42: OK on the weather opens the week's forecast (a Play review). The weather can take
     *  the focus then, with a soft plate while it has it; not in kids mode. */
    private void forecastOnOk(View v) {
        if (!prefs.hasWeather() || prefs.kids()) return;
        notFirst.add(v);
        // the plate reaches a little past the text (negative insets): no padding, so nothing on the
        // screen moves (the block's place was tuned with UMID)
        // 1.61: a one-line weather inside the thin clock glass: the plate keeps inside it (Sergey:
        // «обводка ниже рамки блока»)
        final int ph = Ui.dp(this, 12), pv = v instanceof TextView && prefs.oneLine() ? Ui.dp(this, 2) : Ui.dp(this, 6);
        final float r = Ui.dp(this, 200); // 1.55: a full pill (an owner: «нет полного закругления»)
        // 1.57: the two-line block a rounded card, not a capsule (Karaganda: «здесь менее закруглённые»)
        final boolean line = v instanceof TextView || v == weatherChip;
        final float rr = line ? r : Ui.dp(this, 18);
        v.setFocusable(true);
        v.setClickable(true);
        // 1.50: Android 8+ also drew its own grey focus band over the whole view (the full-width
        // «полоса» on Xiaomi MSSP1): only our plate
        if (android.os.Build.VERSION.SDK_INT >= 26) v.setDefaultFocusHighlightEnabled(false);
        v.setOnFocusChangeListener((x, has) -> {
            // 1.48: around the words, not the whole width (a Xiaomi MSSP1, layout «Планшет»: the
            // line stretched across the screen)
            int[] lr = textSpan(x);
            // 1.62: a one-line weather: the plate as tall as its row, so it sits in the middle of the
            // clock's glass (Sergey: «выделение погоды выровнять по вертикали блока»)
            // 1.70: the two-line block's plate closer around it (Alexander: «слишком близко к краю»)
            // 2.01: the two-line block's plate wider around it (Alexander: «на погоде рамку больше»)
            int it = line ? -pv : -Ui.dp(this, 10), ib = it;
            final int hp = line ? ph : Ui.dp(this, 16);
            if (line && prefs.oneLine() && x.getParent() instanceof View) {
                View prow = (View) x.getParent();
                it = -x.getTop() - Ui.dp(this, 2);
                ib = -(prow.getHeight() - x.getBottom()) - Ui.dp(this, 2);
            }
            // 1.50: an InsetDrawable gives the view its insets as padding: the text moved (negative:
            // the weather picture cut off on the left, Hyundai) — this one gives none
            // 1.67: the picked weather grows a little, like a tile (Karaganda: «лучше сделать
            // увеличение текста при выборе»); the one-line one less, it sits in the clock's glass
            // 1.69: not in the one-line glass — it pushed past the glass into the corner (Sergey: «косяк»)
            // 2.01: the two-line block grows too, like the buttons (Alexander)
            // 2.15: the one-line weather grows too (a tester: «нет увеличения текста у погоды»)
            float grow = !has ? 1f : !line ? 1.08f : prefs.oneLine() ? 1.08f : 1.15f;
            // 1.86: a line at the screen's left edge grows to the right. Grown about its middle, a
            // long line («-6° · переменная облачность») went past the edge and the plate's corner was
            // cut off (TCL Smart TV Pro, the «Часы» look)
            if (grow > 1f && x.getWidth() > 0) {
                int left = 0;
                for (View q = x; q != null; q = q.getParent() instanceof View ? (View) q.getParent() : null) left += q.getLeft();
                boolean edge = left + lr[0] - hp - x.getWidth() * (grow - 1f) / 2f < Ui.dp(this, 10);
                x.setPivotX(edge ? Math.max(0, lr[0]) : x.getWidth() / 2f);
                x.setPivotY(x.getHeight() / 2f);
            }
            if (prefs.anim() == Prefs.ANIM_OFF) {
                x.setScaleX(grow);
                x.setScaleY(grow);
            } else {
                x.animate().scaleX(grow).scaleY(grow).setDuration(160).start();
            }
            // 1.69: the plate with the tiles' white outline (Sergey: «единого стиля нет»)
            android.graphics.drawable.GradientDrawable plate = new android.graphics.drawable.GradientDrawable();
            // 1.70: white with dark letters, as every picked pill and chip (Alexander: «просто белым,
            // как у всего остального»)
            plate.setColor((Ui.sel(this) & 0xFFFFFF) | 0xF2000000); // 2.06: «Цвет выделения»
            plate.setCornerRadius(rr);
            focusInk(x, has);
            x.setBackground(has ? new android.graphics.drawable.InsetDrawable(plate,
                    lr[0] - hp, it, lr[1] - hp, ib) {
                @Override public boolean getPadding(android.graphics.Rect p) {
                    p.set(0, 0, 0, 0);
                    return false;
                }
            } : null);
            // 1.56: nothing up the line cuts it (Sergey: the pill's right end was cut square by the
            // glass block's padding)
            android.view.ViewParent up = x.getParent();
            for (int k = 0; k < 4 && up instanceof ViewGroup; k++, up = up.getParent()) {
                ((ViewGroup) up).setClipChildren(false);
                ((ViewGroup) up).setClipToPadding(false);
            }
        });
        v.setOnClickListener(x -> {
            try {
                startActivity(new Intent(this, ForecastActivity.class));
            } catch (Exception e) {
                HomeKeyService.log("forecast: " + e);
            }
        });
    }

    /** 1.70: the picked weather dark on its white plate — text, picture, divider; back when left. */
    private int ink() { int i = Ui.ink(Ui.sel(this)); return i == 0xFF111111 ? 0xFF1C2028 : i; }
    private final java.util.Map<TextView, Object[]> inkWas = new java.util.WeakHashMap<>();
    /** 2.71: what a picked weather picture is multiplied by: a grey on a light plate, 0 (nothing) on a dark one. */
    private int wxShade() { return android.graphics.Color.red(ink()) < 0x80 ? 0xFFA9B0BD : 0; }

    private void focusInk(View v, boolean on) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (on) {
                // colour, shadow radius, dx, dy, shadow colour — as they were
                if (!inkWas.containsKey(t)) inkWas.put(t, new Object[]{t.getCurrentTextColor(),
                        t.getShadowRadius(), t.getShadowDx(), t.getShadowDy(), t.getShadowColor()});
                t.setTextColor(ink());
                t.setShadowLayer(0, 0, 0, 0);
            } else {
                Object[] s = inkWas.remove(t);
                if (s != null) {
                    t.setTextColor((Integer) s[0]);
                    t.setShadowLayer((Float) s[1], (Float) s[2], (Float) s[3], (Integer) s[4]);
                }
            }
            WeatherIcons.tint(t, on ? wxShade() : 0);
        } else if (v == weatherPic || v == weatherLinePic) {
            // 2.71: the weather's picture keeps its colours when picked. It was painted over with
            // the ink — a black blot for a sun and a cloud (GUGA33, Sony X90L). On a light plate
            // it is only darkened, so that a white cloud still shows; on a dark one left as it is.
            int sh = wxShade();
            if (on && sh != 0) ((android.widget.ImageView) v).setColorFilter(sh, android.graphics.PorterDuff.Mode.MULTIPLY);
            else ((android.widget.ImageView) v).clearColorFilter();
        } else if (v instanceof android.widget.ImageView) {
            if (on) ((android.widget.ImageView) v).setColorFilter(ink(), android.graphics.PorterDuff.Mode.SRC_ATOP);
            else ((android.widget.ImageView) v).clearColorFilter();
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) focusInk(g.getChildAt(i), on);
        } else if (v == weatherDiv) {
            v.setBackgroundColor(on ? 0x40000000 : 0x40FFFFFF);
        }
    }

    /** How far the text sits in from the view's left and right edges (0, 0 when unknown). */
    private static int[] textSpan(View x) {
        int[] out = {0, 0};
        if (!(x instanceof TextView)) return out;
        TextView t = (TextView) x;
        int w = t.getWidth();
        if (w == 0 || t.getText() == null) return out;
        // the words' own width (pictures in spans counted), placed by the view's gravity
        int text = (int) Math.ceil(android.text.Layout.getDesiredWidth(t.getText(), t.getPaint()));
        int inL = t.getTotalPaddingLeft(), inR = t.getTotalPaddingRight(), avail = w - inL - inR;
        if (text <= 0 || text >= avail) return out;
        int g = Gravity.getAbsoluteGravity(t.getGravity(), t.getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK;
        int a = g == Gravity.CENTER_HORIZONTAL ? inL + (avail - text) / 2 : g == Gravity.RIGHT ? w - inR - text : inL;
        int b = a + text;
        if (t.getCompoundDrawables()[0] != null) a = t.getPaddingLeft();
        if (a < 0 || b <= a || b > t.getWidth()) return out;
        out[0] = a;
        out[1] = t.getWidth() - b;
        return out;
    }

    /** The top bar's weather block (1.31): picture, «+16°», a line, and «📍 Наманган · ясно» under. */
    private void updateWeatherBlock() {
        boolean any = Weather.line(prefs) != null;
        String temp = any ? Weather.temp(prefs) : null;
        Drawable pic = any ? WeatherIcons.picture(this, prefs, weatherPicPx) : null;
        weatherPic.setImageDrawable(pic);
        weatherPic.setVisibility(pic == null ? View.GONE : View.VISIBLE);
        if (temp == null) {
            weatherTemp.setText("");
        } else {
            // «+16» medium, the «°» thin, as on the picture
            android.text.SpannableString ts = new android.text.SpannableString(temp);
            int dg = temp.length() - 1;
            ts.setSpan(new android.text.style.TypefaceSpan("sans-serif-light"), dg, temp.length(), 0);
            // 2.00: no colour of its own — it stayed white on the white plate when picked (Alexander)
            weatherTemp.setText(ts);
        }
        weatherTemp.setVisibility(temp == null ? View.GONE : View.VISIBLE);
        weatherDiv.setVisibility(any ? View.VISIBLE : View.GONE);
        String detail = any ? Weather.detail(prefs) : null;
        weatherView.setText(detail == null ? "" : WeatherIcons.withPin(detail, weatherView));
        weatherView.setVisibility(detail == null ? View.GONE : View.VISIBLE);
    }

    /** 2.99 «Цвет часов»: the clock, the date and the weather in the owner's colour, each keeping its
     *  own brightness; on a dark colour a light halo instead of the dark shadow. White: nothing to do. */
    private void inkClock() {
        try {
            int ink = prefs.clockInk();
            if ((ink & 0xFFFFFF) == 0xFFFFFF || root == null) return;
            boolean dark = Ui.ink(ink) == 0xFFFFFFFF;
            java.util.ArrayList<TextView> list = new java.util.ArrayList<>();
            collectClocks(root, list);
            for (TextView v : new TextView[]{weatherView, weatherTemp, blockDay, blockDate}) if (v != null && !list.contains(v)) list.add(v);
            for (TextView v : list) {
                int a = v.getCurrentTextColor() >>> 24;
                v.setTextColor((Math.max(a, 0xCC) << 24) | (ink & 0xFFFFFF));
                if (dark) v.setShadowLayer(Ui.dp(this, 10), 0, 0, 0x99FFFFFF);
            }
        } catch (Throwable t) {
            HomeKeyService.log("clock ink: " + t);
        }
    }

    private static void collectClocks(View v, java.util.List<TextView> out) {
        if (v instanceof TextClock) { out.add((TextView) v); return; }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectClocks(g.getChildAt(i), out);
        }
    }

    private TextClock bigClock(float sizeSp) {
        TextClock clock = prefs.glassDigits() ? new GlassClock(this) : new TextClock(this);
        String fmt = prefs.clock24() ? "HH:mm" : "h:mm";
        clock.setFormat24Hour(fmt);
        clock.setFormat12Hour(fmt);
        clock.setTextSize(sizeSp * prefs.clockSize() / 100f);
        clock.setTextColor(0xFFFFFFFF);
        clock.setIncludeFontPadding(false);
        clock.setSingleLine(true);
        clock.setLetterSpacing(-0.02f);
        clock.setShadowLayer(Ui.dp(this, 12), 0, Ui.dp(this, 2), 0x66000000);
        clock.setTypeface(Prefs.clockFace(prefs.clockFont()));
        return clock;
    }

    private TextClock dateLine(String fmt) {
        TextClock t = new TextClock(this);
        t.setFormat12Hour(fmt);
        t.setFormat24Hour(fmt);
        t.setAllCaps(true);
        t.setLetterSpacing(0.12f);
        t.setTextSize(15);
        t.setTextColor(0xB3FFFFFF);
        t.setSingleLine(true);
        t.setEllipsize(null);
        t.setIncludeFontPadding(false);
        // the last letter's spacing is not counted in the measured width: give it room
        t.setPadding(0, 0, Ui.dp(this, 6), 0);
        // 1.33: as wide as the longest day or date of the week ahead. A wrap_content clock is
        // measured before its text arrives; inside the weather block (1.31) the date stayed at
        // nothing on UMID's TV («день недели и число нет там»)
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault());
            java.util.Calendar c = java.util.Calendar.getInstance();
            float max = 0;
            for (int i = 0; i < 7; i++) {
                max = Math.max(max, t.getPaint().measureText(f.format(c.getTime()).toUpperCase(java.util.Locale.getDefault())));
                c.add(java.util.Calendar.DAY_OF_MONTH, 1);
            }
            t.setMinWidth(Math.round(max) + Ui.dp(this, 10));
        } catch (Exception ignored) {}
        return t;
    }

    /** Big clock never wider than the screen or taller than a third of it ("Огромные" on 720p TVs). */
    private static void fitClock(TextClock c, int maxW, int maxH) {
        android.graphics.Paint p = new android.graphics.Paint(c.getPaint());
        float size = c.getTextSize();
        p.setTextSize(size);
        float w = p.measureText("88:88");
        // 2.14: the digits' own height, not the font's line (ascent…descent is ~1.7× taller): with
        // the line «Крупнее» and «Огромные» were both cut to the same size (a tester)
        android.graphics.Rect b = new android.graphics.Rect();
        p.getTextBounds("88:88", 0, 5, b);
        float h = b.height() * 1.2f;
        float k = Math.min(1f, Math.min(maxW / Math.max(1f, w), maxH / Math.max(1f, h)));
        if (k < 1f) c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * k * 0.97f);
    }

    /** The clock home's time in one line (0.82, an owner's photos: the row took the middle of the
     *  screen and cut the date): a small glass plate up in the top corner, the same height and
     *  glass as the status icons on the other side — «18:49 · понедельник, 23 ноября · +15° …». */
    private void clockRow(int screenW, int screenH, int padH, boolean center) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 1.65: the corner's size (28 + 2×4 dp since 1.59) — Sergey: «панель погоды в один размер
        // с панелью иконок справа»
        // 2.95: the line follows «Размер часов», 1.3× by default (FoxEye: «делают строку малюсенькой»)
        final float k = Math.max(1f, Math.min(2.2f, prefs.clockSize() / 100f * 1.3f));
        final int h = Ui.dp(this, 28 * k), pv = Ui.dp(this, 4 * k);
        row.setBackground(prefs.clockGlass() ? clockGlass(row) : glass(row, glassR()));
        row.setPadding(Ui.dp(this, 16), pv, Ui.dp(this, 14), pv);
        // 0.85: exactly as tall as the icons' plate on the other side (an owner: the two plates
        // did not look alike), whatever the clock size setting

        TextClock big = bigClock(Math.round(20 * k));
        big.setTextSize(20 * k);
        big.setIncludeFontPadding(false);
        big.setShadowLayer(0, 0, 0, 0);
        big.setLetterSpacing(0f);
        big.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        fitClock(big, Math.round(screenW * 0.12f * k), Ui.dp(this, 20 * k)); // 2.14: digits' height now
        liftGlyphs(big);
        row.addView(big, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(dot(), dotLp());
        final String fmt = "EEEE, d MMMM";
        TextClock date = new TextClock(this);
        date.setFormat12Hour(fmt);
        date.setFormat24Hour(fmt);
        date.setTextSize(16 * k);
        date.setTextColor(0xE6FFFFFF);
        date.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        date.setSingleLine(true);
        date.setIncludeFontPadding(false);
        // a wrap_content clock is measured before its text arrives on some TVs and the date came
        // out cut («23 ноябр»): room for the longest day of the coming week
        float w = 0;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int i = 0; i < 7; i++) {
            w = Math.max(w, date.getPaint().measureText(String.valueOf(android.text.format.DateFormat.format(fmt, cal))));
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        date.setMinWidth(Math.round(w) + Ui.dp(this, 4));
        liftGlyphs(date);
        row.addView(date, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView sep = dot();
        weatherSep = sep;
        row.addView(sep, dotLp());
        weatherView = Ui.text(this, Math.round(16 * k), 0xE6FFFFFF, "sans-serif-medium");
        weatherView.setSingleLine(true);
        weatherView.setIncludeFontPadding(false);
        liftGlyphs(weatherView);
        row.addView(weatherChip(weatherView), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        forecastOnOk(weatherChip);
        updateWeatherView();

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                h + 2 * pv, Gravity.TOP | (center ? Gravity.CENTER_HORIZONTAL : Gravity.START));
        // level with the status icons in the other corner
        lp.topMargin = Math.max(Ui.dp(this, 12), Math.round(dm.heightPixels * 0.028f));
        if (!center) lp.leftMargin = Math.max(Ui.dp(this, 16), Math.round(dm.widthPixels * 0.02f));
        root.addView(row, lp);
        // 3.15: a holiday or the New Year countdown, a small line right under the row
        TextView ev = eventView();
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | (center ? Gravity.CENTER_HORIZONTAL : Gravity.START));
        el.topMargin = lp.topMargin + h + 2 * pv + Ui.dp(this, 8);
        el.leftMargin = center ? 0 : lp.leftMargin + Ui.dp(this, 16);
        root.addView(ev, el);
    }

    /** 3.15: the line of «Часы и док»: a holiday, Ekadashi or the New Year countdown — no «Добрый вечер». */
    private TextView eventView() {
        TextView ev = Ui.text(this, 15, 0xD9FFFFFF, "sans-serif-medium");
        ev.setSingleLine(true);
        ev.setLetterSpacing(0.12f);
        ev.setShadowLayer(Ui.dp(this, 8), 0, 0, 0x66000000);
        String s = eventLine();
        ev.setText(s == null ? "" : s.toUpperCase());
        if (s == null) ev.setVisibility(View.GONE);
        greetView = ev;
        greetEvents = true;
        return ev;
    }

    private TextView dot() {
        TextView t = Ui.text(this, 16, 0x80FFFFFF, "sans-serif-medium");
        t.setText("·");
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout.LayoutParams dotLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = Ui.dp(this, 10);
        p.rightMargin = Ui.dp(this, 10);
        return p;
    }

    /** Clock style: date, a big clock and the weather in the middle; a glass dock below. */
    private void buildClockHome(Skin skin, int screenW, int padH, int padV, int anim, int ringColor, String focusPkg) {
        boolean center = prefs.clockPos() == Prefs.CLOCK_CENTER;
        prayerAnchor = null;
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(center ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        int textGravity = center ? Gravity.CENTER_HORIZONTAL : Gravity.START;
        int screenH = getResources().getDisplayMetrics().heightPixels;

        // «Дата и погода: в одну строку» (0.76): the time with the date and the weather beside it
        // (an owner: the stacked block took half the screen)
        weatherSep = null;
        greetView = null;
        if (!prefs.showClock()) {
            weatherView = null;   // 1.22: «Часы, дата и погода» off: only the dock
        } else if (prefs.oneLine()) {
            clockRow(screenW, screenH, padH, center);
        } else {
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, d MMMM");
        date.setFormat24Hour("EEEE, d MMMM");
        date.setTextSize(20);
        date.setTextColor(0xD9FFFFFF);
        date.setShadowLayer(Ui.dp(this, 8), 0, 0, 0x66000000);
        date.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        // Full width, one line: wrap_content clocks were measured before their text arrived on
        // some TVs and showed "2" instead of "20:52" (owners' photos).
        date.setSingleLine(true);
        date.setGravity(textGravity);
        // 3.15: the holidays, Ekadashi and the New Year countdown here too: only «Плитки» and «Витрина»
        // had them (a subscriber: «а как включить время до нового года, чтобы показывало?»)
        TextView ev = eventView();
        ev.setGravity(textGravity);
        ev.setPadding(0, 0, 0, Ui.dp(this, 6));
        mid.addView(ev, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mid.addView(date, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextClock big = bigClock(150);
        prayerAnchor = big; // 2.11: the prayer column stands level with the big clock
        big.setSingleLine(true);
        big.setGravity(textGravity);
        // 2.14: room left for the prayer column at the right, so a huge clock does not run under it
        int clockW = screenW - 2 * padH;
        if (prefs.prayerOn()) {
            int col = Math.round(Math.min(screenW * 0.24f, Ui.dp(this, 300)) * new float[]{0.8f, 1f, 1.2f, 1.4f, 1.6f}[prefs.prayerSize()])
                    + Ui.dp(this, 24);
            clockW -= center ? 2 * col : col;
        }
        fitClock(big, Math.max(screenW / 3, clockW), Math.round(screenH * 0.34f));
        mid.addView(big, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        weatherView = Ui.text(this, 26, 0xD9FFFFFF, "sans-serif-medium"); // 1.67: 26 sp (was 20)
        weatherView.setShadowLayer(Ui.dp(this, 8), 0, 0, 0x66000000);
        weatherView.setGravity(textGravity);
        // 1.51: as wide as its words (centred by «mid» when the clock is in the middle): the focus
        // plate was a band across the whole screen on a Xiaomi MSSP1 even after 1.50
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Ui.dp(this, 6);
        mid.addView(weatherView, wlp);
        forecastOnOk(weatherView);
        updateWeatherView();

        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        mlp.topMargin = Math.round(screenH * 0.12f);
        mid.setPadding(padH, 0, padH, 0);
        if (prefs.clockGlass()) glassBehind(mid, center, padH);
        root.addView(mid, mlp);
        // 2.68: «Сейчас играет» under the clock's block, on the clock's side. At the top right it lay
        // over the big clock (the same photos: the plate across «17»). A slot of its own, not inside
        // «mid»: the clock's glass must not grow around the plate, which has its own.
        if (prefs.nowPlaying()) {
            final FrameLayout slot = new FrameLayout(this);
            slot.setClipChildren(false);
            slot.setClipToPadding(false);
            final FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | (center ? Gravity.CENTER_HORIZONTAL : Gravity.START));
            if (!center) nlp.leftMargin = padH;
            nlp.topMargin = mlp.topMargin;
            mid.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or, ob) -> {
                int want = b + Ui.dp(this, 14);
                if (want != nlp.topMargin) {
                    nlp.topMargin = want;
                    slot.post(() -> { if (slot.getParent() != null) slot.setLayoutParams(nlp); });
                }
            });
            root.addView(slot, nlp);
            npSlot = slot;
        }
        }

        // Dock: inputs, favourites (icons), settings, all apps
        favGridCols = 0; // one row in the dock: ▲▼ do not move a favourite here
        LinearLayout dock = row();
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackground(glass(dock, glassR()));
        int dp18 = Ui.dp(this, 10); // 1.56: 10 dp (was 14), a thinner dock glass
        dock.setPadding(dp18, dp18, dp18, prefs.noLabels() ? dp18 : Ui.dp(this, 8));
        // the tile size setting works here too: compact / normal / large dock icons
        // 0.76 smaller (an owner: «нижний блок огромнейший»); «Размер плиток» still scales it
        final float[] dockScale = {0.8f, 1f, 1.2f};
        // 1.65: bigger (Sergey: «шарики мелкие»)
        int icon = Math.round(Math.max(Ui.dp(this, 64), Math.round(screenW * 0.05f)) * dockScale[prefs.tileSize()]);
        int gap = Ui.dp(this, 12);
        List<AppTile> tiles = new ArrayList<>();
        List<View> order = new ArrayList<>();

        final boolean withInput = !inputs.isEmpty() && prefs.inputsPos() != Prefs.INPUTS_HIDDEN;
        // 1.46 (a chat wish: «как эти иконки убрать»): ⚙ and ⋯ can leave the dock for the corner
        final boolean dockButtons = prefs.dockButtons();
        final int extras = (withInput ? 1 : 0) + (dockButtons ? 2 : 0);
        final boolean round = prefs.icons() != Prefs.ICONS_BANNERS && prefs.iconShape() == Prefs.SHAPE_CIRCLE;
        // Like a Mac's dock: few apps — bigger icons (the size setting still scales them).
        // 2.28: up to 12 (Areg: «больше 7 иконок»); the fit loop below still shrinks or drops some
        int n = Math.min(12, favorites.size());
        icon = Math.round(icon * (n <= 4 ? 1.12f : n <= 6 ? 1.05f : 1f));
        // The whole dock must fit the screen (a centred dock wider than the screen loses both
        // ends): shrink the icons, then show fewer favourites, if needed.
        int avail = screenW - 2 * padH - 2 * dp18;
        while (n > 0 && (avail - gap * (n + extras - 1)) / (n + extras) < Ui.dp(this, 44)) n--;
        icon = Math.min(icon, (avail - gap * Math.max(0, n + extras - 1)) / Math.max(1, n + extras));
        if (withInput) {
            AppTile in = dockButton(Glyphs.INPUT, T.t("Источник"), icon, skin, anim, ringColor, round);
            in.setOnClickListener(v -> chooseInput());
            order.add(in);
        }
        for (int k = 0; k < n; k++) {
            // 1.52: «Названия под всеми плитками» here too (a Haier owner: only the focused one had it)
            AppTile t = tile(favorites.get(k), icon, icon, skin, prefs.labelsAlways(), 12, 1.12f, anim, ringColor);
            tiles.add(t);
            order.add(t);
        }
        AppTile gear = dockButton(Glyphs.GEAR, T.t("Настройки"), icon, skin, anim, ringColor, round);
        wireGear(gear);
        AppTile all = dockButton(Glyphs.MORE, T.t("Все приложения"), icon, skin, anim, ringColor, round);
        all.setOnClickListener(v -> { showGrid = true; build(); });
        if (dockButtons) {
            order.add(gear);
            order.add(all);
        }

        for (int i = 0; i < order.size(); i++) {
            View v = order.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = gap;
            lp.gravity = Gravity.CENTER_VERTICAL;
            dock.addView(v, lp);
        }
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dlp.bottomMargin = Math.max(padV, Math.round(getResources().getDisplayMetrics().heightPixels * 0.07f));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.addView(dock);
        // 2.31 «Продолжить просмотр» right above the dock, in the same glass
        // 2.33: square; smaller under the big clock so the two do not meet
        boolean bigClock = prefs.showClock() && !prefs.oneLine();
        View watch = watchRow(skin, Math.round(screenW * (bigClock ? 0.17f : 0.215f)), screenW - 2 * padH,
                anim, ringColor, true, prefs.sectionTitles(), true);
        if (watch != null) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClipChildren(false);
            col.setClipToPadding(false);
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.bottomMargin = Ui.dp(this, 14);
            col.addView(watch, wl);
            // 2.32: its own width, in the middle — a vertical LinearLayout's default is «as wide as
            // the column», which was the row's: the dock started at the row's left edge and ran
            // off the screen (the owner's Xiaomi, «Часы и док»)
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl.gravity = Gravity.CENTER_HORIZONTAL;
            col.addView(hs, dl);
            root.addView(col, dlp);
            // 2.75: the clock block comes down from the top, this column up from the bottom, and on
            // a small screen they met: the card lay over the weather line (Дмитрий Катунин, Xiaomi
            // A32, «Часы и док»). The clock block moves up as far as it can; if that is not enough,
            // the card gets smaller.
            final View midF = mid, colF = col, watchF = watch;
            final int minTop = Math.round(screenH * 0.03f);
            root.post(() -> {
                try {
                    if (midF.getHeight() == 0 || colF.getHeight() == 0) return;
                    int over = midF.getBottom() - colF.getTop() + Ui.dp(this, 10);
                    if (over <= 0) return;
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) midF.getLayoutParams();
                    int lift = Math.max(0, Math.min(over, lp.topMargin - minTop));
                    if (lift > 0) { lp.topMargin -= lift; midF.setLayoutParams(lp); }
                    int left = over - lift;
                    if (left > 0 && watchF.getHeight() > 0) {
                        float sc = Math.max(0.6f, 1f - left / (float) watchF.getHeight());
                        watchF.setPivotX(watchF.getWidth() / 2f);
                        watchF.setPivotY(watchF.getHeight());
                        watchF.setScaleX(sc);
                        watchF.setScaleY(sc);
                    }
                    HomeKeyService.log("dock: the clock met «Продолжить просмотр» by " + over + " px: clock up " + lift
                            + (left > 0 ? ", the card smaller" : ""));
                } catch (Throwable ignored) {}
            });
        } else {
            root.addView(hs, dlp);
        }
        // Wi-Fi / VPN, Bluetooth and the TV's settings up in the corner, like a tablet (the dock
        // has the gear already)
        // the corner whatever «Верхняя панель» says (that choice is hidden in «Часы», 0.98)
        if (!dockButtons) corner(skin, true, true); // the gear and «all apps» go up to the corner
        else corner(skin, prefs.cleanBar()); // 1.52: «Только шестерёнка вверху» — the gear up there

        View target = null;
        for (AppTile t : tiles) if (t.app.pkg.equals(focusPkg)) { target = t; break; }
        if (target == null) target = tiles.isEmpty() ? all : tiles.get(0);
        target.requestFocus();
        if (target instanceof AppTile && ((AppTile) target).app.pkg.equals(movingPkg)) ((AppTile) target).setMoving(true);
        if (!entered) {
            entered = true;
            for (int i = 0; i < tiles.size(); i++) tiles.get(i).enter(i);
        }
        loadArt(tiles, true);
        if (resumed) startAmbient();
    }

    /**
     * «Витрина»: the focused app's own colours fill the screen behind a big title, with one row
     * of large tiles (favourites) and all apps below. Same spirit as premium TV boxes, own design:
     * no foreign logos, fonts or layout copied.
     */
    private void buildShowcaseHome(Skin skin, int screenW, int padH, int padV, int anim, int ringColor, String focusPkg) {
        final Set<String> hidden = prefs.hidden();
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        final int size = prefs.tileSize();
        final int perRow = GRID_COLUMNS[size] - 1;     // 6 / 5 / 4 large tiles across
        final int contentW = screenW - 2 * padH;
        final int gap = Ui.dp(this, 20);
        final int tw = (contentW - gap * (perRow - 1)) / perRow;
        final int th = tw * 3 / 5;

        // The colour wash: two layers that cross-fade when the focus moves.
        // 2.90: a look («Новый год» and the others) is a photograph too: the wash over it at 95 % hid it
        // almost entirely (Haier Android TV DVB, Anton033, 22.12.2026). Over a look it is as light as over
        // the owner's own wallpaper.
        heroAlpha = heroAlpha(wallBitmap != null || festBack != null);
        for (int i = 0; i < 2; i++) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            iv.setAlpha(0f);
            heroViews[i] = iv;
            root.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        heroFront = 0;
        heroPkg = null;
        // 3.36: the focused app's own picture, large, melting into the colours on the left and below
        cinemaView = null;
        AppTile.tilt = prefs.tilt();
        if (prefs.cinema() && prefs.heroGlow() > 0) {
            cinemaView = new android.widget.ImageView(this);
            cinemaView.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            cinemaView.setAlpha(0f);
            int cw = Math.round(screenW * 0.5f);
            root.addView(cinemaView, new FrameLayout.LayoutParams(cw, cw * 9 / 16, Gravity.TOP | Gravity.RIGHT));
        }
        // shades: dark at the bottom (the tiles), a little at the top (clock) and on the left (title)
        View down = new View(this);
        down.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x59000000, 0x00000000, 0x00000000, 0xB305070D, 0xF205070D}));
        root.addView(down, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        View side = new View(this);
        side.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x99000000, 0x00000000, 0x00000000}));
        root.addView(side, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        favTitle = null;
        favShelf = null;
        scroll = new ScrollView(this);
        hookFavScroll();
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setPadding(padH, padV, padH, padV * 3);
        scroll.addView(page);
        cornerTop = padV; // 1.65: «Витрина» too — the corner level with the clock's glass, the bar clear of it
        page.addView(topBar(skin));
        cornerTop = -1;
        final int inputsPos = prefs.inputsPos();
        if (inputsPos == Prefs.INPUTS_TOP) addInputs(page);
        // 2.68: «Сейчас играет» in the page here too, as in «Плитки» since 2.12. At the top right it
        // lay over the date and the weather (Александр Александрович, 1.3.300: «Радио Monte Carlo»
        // across «-16°» and «пятница 18 декабря»).
        if (prefs.nowPlaying()) {
            npSlot = new FrameLayout(this);
            npSlot.setClipChildren(false);
            npSlot.setClipToPadding(false);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(this, 22);
            page.addView(npSlot, sl);
        }

        // Big title of the focused app (can be switched off: «only takes room», owners said);
        // the old «ОК — открыть · …» hint line is gone for the same reason.
        final boolean showTitle = prefs.heroTitle();
        heroTitle = Ui.text(this, 46, 0xFFFFFFFF, "sans-serif");
        heroTitle.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        heroTitle.setShadowLayer(Ui.dp(this, 12), 0, Ui.dp(this, 2), 0x80000000);
        heroTitle.setSingleLine(true);
        heroTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                Math.round(contentW * 0.7f), ViewGroup.LayoutParams.WRAP_CONTENT);
        // Close under the clock: two full rows of tiles fit on the first screen (owners' wish:
        // «minimalism», nothing between the clock and the apps but the colours).
        hlp.topMargin = Math.round(screenH * 0.05f);
        page.addView(heroTitle, hlp);
        if (!showTitle) {
            heroTitle.setVisibility(View.GONE);
            View air = new View(this);
            page.addView(air, new LinearLayout.LayoutParams(1, Ui.dp(this, 10)));
        }

        final AppTile.Hook hook = this::showcaseFocused;
        final int zoomPad = Math.round(th * 0.09f) + Ui.dp(this, 8) + (prefs.ringGlow() ? Math.round(th * 0.2f) : 0);
        List<AppTile> tiles = new ArrayList<>();

        // 2.31 «Продолжить просмотр»: no glass here, like the favourites; its title goes up into
        // the big heading while a card is selected
        final View watch = watchRow(skin, Math.round(contentW * 0.235f), contentW, anim, ringColor,
                false, prefs.sectionTitles(), false);
        if (watch != null && (prefs.watchPos() == 0 || favorites.isEmpty())) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.topMargin = Ui.dp(this, 14);
            page.addView(watch, wl);
        }

        // One row of large tiles: the favourites
        favGridCols = 0;
        if (!favorites.isEmpty()) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            hs.setClipChildren(false);
            hs.setClipToPadding(false);
            // the zoomed tile and its ring stay whole at both ends
            hs.setPadding(zoomPad, zoomPad, zoomPad, zoomPad);
            LinearLayout row = row();
            for (int i = 0; i < favorites.size(); i++) {
                AppTile t = tile(favorites.get(i), tw, th, skin, false, 15, 1.15f, anim, ringColor); // 0.92: 15 % lift in «Витрина»
                t.hook = hook;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.leftMargin = gap;
                row.addView(t, lp);
                tiles.add(t);
            }
            hs.addView(row);
            favShelf = hs;
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(this, 18) - zoomPad;
            slp.leftMargin = -zoomPad;
            slp.rightMargin = -zoomPad;
            page.addView(hs, slp);
        }
        if (watch != null && watch.getParent() == null) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.topMargin = Ui.dp(this, 10);
            page.addView(watch, wl);
        }

        // All other apps, same tiles, a grid below
        List<AppEntry> rest = new ArrayList<>();
        for (AppEntry a : apps) if (!favorites.contains(a) && !hidden.contains(a.pkg)) rest.add(a);
        rest = ordered(rest);
        gridOrder = rest;
        // 3.22 «Плотное», as in «Плитки»
        final boolean tight = prefs.gridTight();
        final int tg = Ui.dp(this, prefs.gridGapDp());
        final int gcols = tight ? AppTile.tightCols(this, contentW, perRow, tw, tg, 1.15f, ringColor) : perRow;
        final int gw = tight ? AppTile.tightWidth(this, contentW, gcols, tg, 1.15f, ringColor) : tw;
        gridCols = gcols;
        if (!rest.isEmpty()) {
            // no «Приложения» heading here: the tiles speak for themselves
            LinearLayout row = null;
            View firstRow = null;
            for (int i = 0; i < rest.size(); i++) {
                if (i % gcols == 0) {
                    row = row();
                    if (!tight || i == 0) row.setPadding(0, Ui.dp(this, 12) + Math.round(th * 0.06f), 0, tight ? 0 : Ui.dp(this, 4));
                    page.addView(row);
                    if (firstRow == null) { firstRow = row; firstGridRow = row; }
                }
                AppTile t = tile(rest.get(i), gw, tight ? gw * 3 / 5 : th, skin, prefs.labelsAlways(), 14, 1.15f, anim, ringColor);
                t.hook = hook;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i % gcols > 0) lp.leftMargin = tight ? tg - 2 * t.getPaddingLeft() : gap;
                if (tight && i >= gcols && i % gcols == 0) tightRow(row, t, tg);
                row.addView(t, lp);
                tiles.add(t);
            }
            // «Витрина» with only the favourites on the first screen; ▼ brings the rest (a
            // Grundig owner: the other apps crowded the showcase)
            if (prefs.appsBelow() && favShelf != null) pushBelow(favShelf, favShelf, firstRow, prefs.favBottom());
        } else if (prefs.appsBelow() && prefs.favBottom() && favShelf != null) {
            // 1.81: every other app hidden — no apps to push, the favourites still go low
            pushBelow(favShelf, favShelf, null, true);
        }
        if (inputsPos == Prefs.INPUTS_BOTTOM) addInputs(page);
        if (apps.isEmpty()) {
            TextView empty = Ui.text(this, 18, 0x99FFFFFF, "sans-serif");
            empty.setText(T.t("Загружаем приложения…"));
            page.addView(empty);
        }
        root.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        AppTile target = null;
        for (AppTile t : tiles) if (t.app.pkg.equals(focusPkg)) { target = t; break; }
        if (target == null && !tiles.isEmpty()) target = tiles.get(0);
        if (target != null) {
            target.requestFocus();
            if (target.app.pkg.equals(movingPkg)) target.setMoving(true);
            showcaseFocused(target);
        }
        if (!entered) {
            entered = true;
            for (int i = 0; i < tiles.size(); i++) tiles.get(i).enter(i);
        }
        loadArt(tiles, true);
        if (resumed) startAmbient();
    }

    /** 2.95 «Подсветка витрины»: off, soft (the default now: FoxEye, «закрывает свечением фон») or strong as before. */
    private float heroAlpha(boolean overPicture) {
        int g = prefs.heroGlow();
        if (g == 0) return 0f;
        if (g == 1) return overPicture ? 0.22f : 0.6f;
        return overPicture ? 0.45f : 0.95f;
    }

    /** Title at once; the background a moment later (fast scrolling does not flash colours). */
    private void showcaseFocused(AppTile t) {
        if (heroTitle == null) return;
        heroTitle.setText(t.app.label);
        heroPkg = t.app.pkg;
        if (cinemaView != null && !heroPkg.equals(cinemaPkg)) cinemaView.animate().alpha(0f).setDuration(prefs.anim() == Prefs.ANIM_OFF ? 0 : 160).start();
        main.removeCallbacks(heroUpdate);
        main.postDelayed(heroUpdate, heroCache.containsKey(t.app.pkg) ? 60 : 160);
    }

    private void updateHero() {
        final String pkg = heroPkg;
        if (pkg == null || heroViews[0] == null) return;
        updateCinema(pkg);
        android.graphics.Bitmap b = heroCache.get(pkg);
        if (b != null) { showHero(b); return; }
        AppEntry found = null;
        for (AppEntry a : apps) if (a.pkg.equals(pkg)) { found = a; break; }
        if (found == null) return;
        final AppEntry app = found;
        io.execute(() -> {
            Drawable d = app.loadBanner(pm);
            if (d == null) d = IconArt.icon(pm, app);
            final android.graphics.Bitmap w = IconArt.wash(d);
            main.post(() -> {
                if (w == null) return;
                if (heroCache.size() > 24) heroCache.clear();
                heroCache.put(pkg, w);
                if (pkg.equals(heroPkg)) showHero(w);
            });
        });
    }

    private android.widget.ImageView cinemaView;
    private String cinemaPkg;

    private void updateCinema(final String pkg) {
        final android.widget.ImageView v = cinemaView;
        if (v == null) return;
        AppEntry found = null;
        for (AppEntry a : apps) if (a.pkg.equals(pkg)) { found = a; break; }
        if (found == null) return;
        final AppEntry app = found;
        io.execute(() -> {
            Drawable d = app.loadBanner(pm);
            // an icon alone would be a blurred square this large: the colours are enough there
            final android.graphics.Bitmap b = d == null ? null : IconArt.cinema(d);
            main.post(() -> {
                if (v != cinemaView || !pkg.equals(heroPkg)) return;
                v.animate().cancel();
                cinemaPkg = b == null ? null : pkg;
                v.setImageBitmap(b);
                // the banner carries the app's name itself: not twice
                if (heroTitle != null) heroTitle.setAlpha(b == null ? 1f : 0f);
                if (b == null) { v.setAlpha(0f); return; }
                if (prefs.anim() == Prefs.ANIM_OFF) { v.setAlpha(1f); return; }
                v.setAlpha(0f);
                v.setTranslationX(Ui.dp(this, 24));
                v.animate().alpha(1f).translationX(0f).setDuration(420).start();
            });
        });
    }

    private void showHero(android.graphics.Bitmap b) {
        android.widget.ImageView front = heroViews[heroFront], back = heroViews[1 - heroFront];
        if (front == null || back == null || front.getParent() == null) return;
        if (front.getTag() == b && front.getAlpha() > 0f) return;
        back.setImageBitmap(b);
        back.setTag(b);
        int dur = prefs.anim() == Prefs.ANIM_OFF ? 0 : (prefs.anim() == Prefs.ANIM_SOFT ? 700 : 450);
        back.animate().cancel();
        front.animate().cancel();
        if (dur == 0) {
            back.setAlpha(heroAlpha);
            front.setAlpha(0f);
        } else {
            back.setAlpha(0f);
            back.animate().alpha(heroAlpha).setDuration(dur).start();
            front.animate().alpha(0f).setDuration(dur).start();
        }
        heroFront = 1 - heroFront;
    }

    /** 2.85: a look with eyes («Воин») turns them to the tile in focus — after the row has scrolled to it. */
    private void festGaze(final View now) {
        final FestView fv = festBack;
        if (fv == null || now == null) return;
        now.postDelayed(() -> {
            try {
                if (!now.isAttachedToWindow()) return;
                int[] p = new int[2];
                now.getLocationOnScreen(p);
                fv.gaze(p[0] + now.getWidth() / 2f, p[1] + now.getHeight() / 2f);
            } catch (Throwable ignored) {}
        }, 120);
    }

    /** Back up to a favourite from the apps below: show the clock and the top bar too
     *  (owners had to press Up three more times to see them). Hooked once per window. */
    private void hookFavScroll() {
        if (focusHooked) return;
        focusHooked = true;
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            festGaze(now);
            final ScrollView sc = scroll;
            if (now != null && sc != null && favShelf != null && sc.getScrollY() > 0
                    && isInside(now, favShelf) && (was == null || !isInside(was, favShelf))) {
                // 2.36: up only as far as the favourites stay whole on the screen. With
                // «Продолжить просмотр» above them they can end below the first screen: the old
                // scroll to the very top hid the selected favourite (a tester's video, «Плитки»,
                // apps on the second screen — the selection went off the screen)
                sc.post(() -> {
                    View shelf = favShelf;
                    if (shelf == null || !(sc.getChildAt(0) instanceof ViewGroup)) return;
                    android.graphics.Rect r = new android.graphics.Rect(0, 0, shelf.getWidth(), shelf.getHeight());
                    try {
                        ((ViewGroup) sc.getChildAt(0)).offsetDescendantRectToMyCoords(shelf, r);
                    } catch (IllegalArgumentException notThere) {
                        return;
                    }
                    int need = Math.max(0, r.bottom + Ui.dp(this, 24) - sc.getHeight());
                    if (need < sc.getScrollY()) sc.smoothScrollTo(0, need);
                });
            }
        });
    }

    private void chooseInput() {
        if (inputs.size() == 1) { openInput(inputs.get(0)); return; }
        String[] names = new String[inputs.size()];
        for (int i = 0; i < names.length; i++) names[i] = inputs.get(i).label;
        Ui.menu(this, T.t("Источник"), names, which -> openInput(inputs.get(which)));
    }

    /** Long OK on «ТВ»: which app shows the broadcast. On a Sber TV the one found by itself
     *  opened but showed no broadcast, only the remote's TV key did (#22). */
    private void chooseTvApp() {
        if (prefs.kids()) return;
        final List<String> pk = Inputs.tvCandidates(this);
        final String own = prefs.tvApp();
        final String[] names = new String[pk.size() + 2];
        names[pk.size() + 1] = (!own.isEmpty() && !pk.contains(own) ? "✓ " + Ui.appName(this, own) + "  ·  " : "") + T.t("Другое приложение…");
        names[0] = (own.isEmpty() ? "✓ " : "") + T.t("Автоматически");
        for (int i = 0; i < pk.size(); i++) {
            String p = pk.get(i), l = p;
            try {
                l = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0)));
            } catch (Throwable ignored) {}
            names[i + 1] = (p.equals(own) ? "✓ " : "") + (l.equals(p) ? p : l + "  ·  " + p);
        }
        Ui.menu(this, T.t("Что открывать по «ТВ»"), names, w -> {
            if (w == pk.size() + 1) {
                Ui.pickApp(this, T.t("Что открывать по «ТВ»"), T.t("Автоматически"), own, prefs::setTvApp);
                return;
            }
            prefs.setTvApp(w == 0 ? "" : pk.get(w - 1)); // the list is read again by the settings' listener
        });
    }

    /** 3.25: a long OK on a source: a tile of its own among the favourites (Роман); «ТВ» also has
     *  the choice of its app, as before. */
    private void inputMenu(final Inputs.Item it) {
        if (prefs.kids()) return;
        final boolean tv = it.id.startsWith("tv:");
        String[] names = tv ? new String[]{T.t("Добавить в избранное"), T.t("Что открывать по «ТВ»")}
                : new String[]{T.t("Добавить в избранное")};
        Ui.menu(this, it.label, names, w -> {
            if (w == 1) { chooseTvApp(); return; }
            // the favourites were never changed: what is on the screen is written down first
            if (!prefs.hasFavorites()) saveFavorites(favorites);
            if (Shortcuts.addInput(this, it.id) != null) {
                Toast.makeText(this, T.t("Добавлено в избранное"), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 3.25 «Приложение вверху»: its icon in the top bar, always there (Artem Teplov, Славка,
     *  Евгений). Null: none chosen, or it is gone from the TV. */
    private TopIcon topAppIcon(boolean mini) {
        final AppEntry a = topAppEntry();
        if (a == null) return null;
        TopIcon t = new TopIcon(this, TopIcon.TV, 0, mini);
        Drawable d = a.loadIcon(pm);
        if (d != null) t.picture(d.getConstantState() != null ? d.getConstantState().newDrawable(getResources()).mutate() : d);
        t.setContentDescription(a.label);
        t.setOnClickListener(v -> launch(a));
        return t;
    }

    private AppEntry topAppEntry() {
        String pkg = prefs.topApp();
        if (pkg.isEmpty() || prefs.kids() || prefs.cleanBar()) return null;
        return appOf(pkg);
    }

    private void openInput(Inputs.Item it) {
        Memory.openedAt = SystemClock.uptimeMillis(); // 3.33: the owner has chosen, see alwaysHome
        HomeKeyService.quiet(15000);
        if (!Inputs.open(this, it)) Toast.makeText(this, T.f("Не удалось открыть {0}", it.label), Toast.LENGTH_SHORT).show();
    }

    /** First Home after a boot: open the app chosen to start with the TV (once per boot). */
    private int rebuildsTold;

    private void maybeAutostart() {
        String pkg = prefs.autostart();
        if (pkg.isEmpty() || prefs.kids() || android.os.SystemClock.elapsedRealtime() > 5 * 60 * 1000L) return;
        int boot = Settings.Global.getInt(getContentResolver(), "boot_count", -1);
        if (boot < 0 || boot == prefs.autostartBoot()) return;
        prefs.setAutostartBoot(boot);
        openAutostart(this, pkg);
    }

    static boolean openAutostart(android.content.Context c, String pkg) {
        HomeKeyService.quiet(20000); // let the app / input come up without being replaced
        // A TV input: the TV is just a screen for a box on HDMI (a chat wish: Sber TV + Mi Stick).
        if (pkg.startsWith("input:")) {
            String id = pkg.substring(6);
            if (id.startsWith("tv:")) {
                Inputs.Item tv = Inputs.tv(c, true);
                return tv != null ? Inputs.open(c, tv) : openAutostart(c, id.substring(3));
            }
            return Inputs.open(c, new Inputs.Item(id, id));
        }
        android.content.pm.PackageManager pm = c.getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onPause() {
        if (aside) { super.onPause(); return; }
        HomeWatch.snapshot(this); // 1.79: what to show at once when the stock home pushes in
        resumed = false;
        pausedAt = SystemClock.uptimeMillis();
        if (weatherFx != null) weatherFx.stop();
        if (festBack != null) festBack.stop();
        if (festFront != null) festFront.stop();
        if (festFilm != null) festFilm.stop();
        if (nowPlaying != null) nowPlaying.pause();
        main.removeCallbacks(frameTick);
        main.removeCallbacks(blockDateTick);
        main.removeCallbacks(weatherTick);
        main.removeCallbacks(memTick);
        main.removeCallbacks(homePhotoTick);
        main.removeCallbacks(prayerTick);
        main.removeCallbacks(horoTick);
        stopAmbient();
        // 2.54: a moment later, not at once — Home on our own home pauses and resumes us, and the
        // video went black for a second and started over (Андрей, Philips Google TV)
        main.removeCallbacks(liveStop);
        main.postDelayed(liveStop, 700); // then the decoder goes back to the app in front
        super.onPause();
        bootTuner();
    }

    // ── 3.16: a boot where the TV has dropped the Home-key service ──
    // CHiQ AI PONT (Sergo, 27.12.2026, launcher 3.15): the service was off after a restart, and with
    // it the rule that brings our home over the tuner (3.10). The boot broadcast comes late or never
    // on some firmwares; our home itself is started by Android.

    private static boolean bootKept, bootReopened, bootTouched;

    private static boolean booting() {
        return android.os.SystemClock.elapsedRealtime() < HomeKeyService.BOOT_WINDOW_MS;
    }

    /** The service put back from our home, a moment after it is up. */
    private void bootKeep() {
        // at any time, not only at boot: a CHiQ AI PONT starts nothing of ours by itself (no boot
        // broadcast, an empty log two minutes in, 27.12.2026): the first Home brings the service back
        if (bootKept || HomeKeyService.running != null) return;
        bootKept = true;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                Thread.sleep(4000);
                HomeKeyService.log("boot: from our home");
                BootReceiver.keep(app);
            } catch (Throwable t) {
                HomeKeyService.log("boot: " + t);
            }
        }).start();
    }

    /** The TV put its own player over our home at boot, no key pressed, no service: ours again, once.
     *  With «При включении ТВ» set to anything else, or in the kids mode, nothing is done. */
    private void bootTuner() {
        if (bootReopened || bootTouched || HomeKeyService.running != null || !booting()
                || !prefs.autostart().isEmpty() || prefs.kids()) return; // «Всегда главный экран» too
        final android.content.Context app = getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (bootReopened || bootTouched || resumed || HomeKeyService.running != null) return;
            String top = lastForeground(app);
            boolean tv = top != null && HomeKeyService.TV_PLAYERS.contains(top);
            HomeKeyService.log("boot: " + top + " over our home, no service" + (tv ? ": opening ours" : ", left"));
            if (!tv) return;
            bootReopened = true;
            try {
                app.startActivity(new Intent(app, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                HomeKeyService.log("boot: " + t);
            }
        }, 3000);
    }

    /** The app that came to the front last (usage events), null when not known. */
    static String lastForeground(android.content.Context c) {
        if (!HomeKeyService.usageAccess(c)) return null;
        String last = null;
        try {
            android.app.usage.UsageStatsManager u =
                    (android.app.usage.UsageStatsManager) c.getSystemService("usagestats");
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents ev = u.queryEvents(now - 180_000, now);
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.getPackageName();
            }
        } catch (Throwable t) {
            HomeKeyService.log("boot: " + t);
        }
        return last;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (Backup.restoring) return; // 3.36: one redraw after all of them
        // Fresh weather or the once-per-boot marker: no need to redraw the whole screen.
        if (key != null && (key.equals(Prefs.W_TEMP) || key.equals(Prefs.W_CODE) || key.equals(Prefs.W_TS)
                || key.equals(Prefs.W_ERR)
                || key.equals(Prefs.AUTOSTART_BOOT))) {
            main.post(this::updateWeatherView);
            // 1.46: rain turned to snow: «Погода на обоях» follows
            if (prefs.weatherFx() && fxKindFor() != fxShown) { if (resumed) main.post(this::build); else dirty = true; }
            return;
        }
        if (quietOrder && (Prefs.ORDER.equals(key) || Prefs.FAVORITES.equals(key) || "sortUse".equals(key))) return;
        if ("useOrderAt".equals(key)) return; // 3.22
        if ("sortUse".equals(key)) UseOrder.refresh(this, true);
        // 3.12: a shortcut came or went: the app list is read again (it builds the home itself)
        if (Shortcuts.PREF.equals(key) || "tvApp".equals(key)) { if (live()) main.post(this::reloadApps); else inputsStale = true; return; }
        // 3.19: «Гороскоп» is a card of its own over the home: nothing else is drawn anew
        if (key != null && key.startsWith("horo")) { if (main != null) main.post(this::placeHoro); return; }
        // 2.08: «Время намаза» — the service wakes at the next prayer with the new settings
        if (key != null && key.startsWith("prayer") && main != null) main.post(this::placePrayer);
        if (key != null && (key.startsWith("prayer") || Prefs.W_CITY.equals(key) || Prefs.W_LAT.equals(key))) {
            HomeKeyService s = HomeKeyService.running;
            if (s != null) main.post(s::schedulePrayer);
        }
        // 1.86: the launcher's own notes change nothing on the screen. Every one of them rebuilt
        // the whole home — all tiles made anew, focus put back — and a press that fell into the
        // rebuild was lost (MiTV-MOEU1: «OK не срабатывает с первого нажатия», three rebuilds a
        // minute in the report; the same on a Xiaomi A50, «чаще всего на главном экране»).
        // 3.18: + the live wallpapers' turn: the home was built anew at every change of the video
        // (MiTV-AFKR0, 4K videos: «home rebuilt: setting liveIndex»)
        if (key != null && (key.equals("liveIndex") || key.equals("volTwice") || key.equals("volTwice185") || key.equals("keysHint185") || key.equals("freeOnHome") || key.equals("panelDim")
                || key.equals("serviceWanted") || key.equals("serviceWanted316") || key.equals(Prefs.PREV_DREAM) || Detector.own(key))) return;
        { rebuildsTold++; HomeKeyService.log("home rebuilt: setting " + key + (resumed ? "" : " (on return)")); }
        // A new city: fetch its weather right away.
        if (Prefs.W_CITY.equals(key) && resumed) main.post(this::refreshWeather);
        // Settings screen or the phone app changed something.
        // 1.87: once for a burst. The phone app sends its settings in one go and every changed
        // one rebuilt the whole home («home built #8, #9» in the same second, MiTV-MOEU1).
        if (live()) { main.removeCallbacks(rebuildSoon); main.postDelayed(rebuildSoon, 120); } else dirty = true;
    }

    /** 1.94: the settings panel is see-through — the home under it is paused but on the screen
     *  and follows every change at once. */
    private boolean visible;

    private boolean live() {
        return resumed || (visible && SettingsActivity.showing);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override
    protected void onStop() {
        visible = false;
        UseOrder.refresh(this, false); // 3.22: once a day, on the way into another app
        super.onStop();
    }

    private final Runnable rebuildSoon = new Runnable() {
        @Override public void run() { if (live()) build(); else dirty = true; }
    };

    /** Home must never close itself; Back jumps to the top instead. */
    @Override
    public void onBackPressed() {
        if (aside) return;
        if (showGrid) { showGrid = false; build(); return; }
        if (scroll != null && scroll.getScrollY() > 0) {
            scroll.smoothScrollTo(0, 0);
            focusFirst();
        }
    }

    /** 3.16: the pointer of an air mouse at the edge scrolls (EdgeScroll). */
    private EdgeScroll edge;

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        if (!aside && (e.getSource() & android.view.InputDevice.SOURCE_CLASS_POINTER) != 0) {
            if (edge == null) edge = new EdgeScroll(this);
            edge.event(e);
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (edge != null) edge.stop();
        if (aside) return super.dispatchKeyEvent(e);
        // 1.43: the remote's Search key (TCL, Android 11: it reached the home and nothing happened)
        // opens the TV's assistant, as the stock home does (the idea from couch-tv, VoiceKeys)
        // 1.69: the voice keys too (igor i, Mi Box S 2nd gen: the mic opened a tile's menu)
        if ((e.getKeyCode() == KeyEvent.KEYCODE_SEARCH || e.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST
                || e.getKeyCode() == KeyEvent.KEYCODE_ASSIST)
                // 2.59: on a TV written so (Quirks) the key is Android's own, we do not touch it
                && !Quirks.is(this, Quirks.SEARCH_KEY, "system")) {
            // 2.59: what the assistant shows next (its results on the stock home) is left alone
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) HomeKeyService.voiceAsked(this);
            if (e.getAction() == KeyEvent.ACTION_UP && e.getRepeatCount() == 0 && !e.isCanceled()) {
                if (prefs.kids() || openAssistant(e.getDeviceId())) return true;
                return super.dispatchKeyEvent(e);
            }
            return true;
        }
        // 2.85: KONKA / DEXP: the Source key reaches the home and the firmware shows its sources only in
        // its own TV screen — opened from here, as KONKA's home does
        if (e.getKeyCode() == KeyEvent.KEYCODE_TV_INPUT && !prefs.kids()) {
            Intent konka = Inputs.konkaTv(getPackageManager());
            if (konka != null) {
                if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) {
                    try { startActivity(konka); HomeKeyService.log("konka: Source on the home, its TV screen opened"); }
                    catch (Throwable t) { HomeKeyService.log("konka: its TV screen refused — " + t.getClass().getSimpleName()); }
                }
                return true;
            }
        }
        // a key while loading: skip the loading screen, the press only does that
        if (splash != null && !splash.leaving()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) hideSplash.run();
            return true;
        }
        if (movingPkg != null && handleMoveKey(e)) return true;
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                okHeld = true;
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                okHeld = false;
                okSwallow = false; // the release reached us, not the menu
                if (afterOk != null) {
                    final Runnable r = afterOk;
                    afterOk = null;
                    main.post(r);
                    return true; // this release belonged to the long press
                }
            }
        }
        int dir = e.getAction() == KeyEvent.ACTION_DOWN ? Ui.focusDir(code) : 0;
        View before = dir != 0 ? getCurrentFocus() : null;
        // 1.13: ◀ / ▶ at the end of the favourites stays there. The system looked further, outside
        // the bar, and found an app of the grid below: holding ◀ back to the start, the page
        // dropped to the apps (UMID's video: «с конца в начало — не должно вниз спуститься»)
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
                && e.getAction() == KeyEvent.ACTION_DOWN && before instanceof AppTile
                && favShelf instanceof ViewGroup && inside(before, favShelf)) {
            View nx = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) favShelf, before,
                    code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
            if (nx == null) return true;
        }
        // 2.31: the same at the ends of «Продолжить просмотр»
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
                && e.getAction() == KeyEvent.ACTION_DOWN && before instanceof WatchCard
                && before.getParent() instanceof View && before.getParent().getParent() instanceof ViewGroup) {
            View nx = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) before.getParent().getParent(), before,
                    code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
            if (nx == null) return true;
        }
        // 0.96: ▼ from the one-row favourites goes straight to the app below (an owner: with «apps on
        // the second screen» it took two presses — the first only scrolled the page)
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN && favGridCols == 0
                && before instanceof AppTile && favShelf != null && inside(before, favShelf)) {
            // 1.12: the first row of apps below the shelf is looked up now, among the tiles that
            // are on the page at this moment (a kept row could be an old one: scrolled to the right
            // end of the favourites, ▼ did nothing — UMID's video; at the left end the system's
            // own search found the app straight below)
            int[] p = new int[2];
            before.getLocationOnScreen(p);
            int fx = p[0] + before.getWidth() / 2;
            favShelf.getLocationOnScreen(p);
            int shelfBottom = p[1] + favShelf.getHeight();
            java.util.ArrayList<View> all = root.getFocusables(View.FOCUS_DOWN);
            int rowTop = Integer.MAX_VALUE;
            for (View c : all) {
                if (!(c instanceof AppTile || c instanceof WatchCard) || inside(c, favShelf) || !c.isShown()) continue;
                c.getLocationOnScreen(p);
                if (p[1] >= shelfBottom - 2) rowTop = Math.min(rowTop, p[1]);
            }
            View best = null;
            int bd = Integer.MAX_VALUE;
            for (View c : all) {
                if (!(c instanceof AppTile || c instanceof WatchCard) || inside(c, favShelf) || !c.isShown()) continue;
                c.getLocationOnScreen(p);
                if (Math.abs(p[1] - rowTop) > Ui.dp(this, 12)) continue;
                int d = Math.abs(p[0] + c.getWidth() / 2 - fx);
                if (d < bd) { bd = d; best = c; }
            }
            if (best != null && best.requestFocus()) {
                // the whole row in view with room for the lift and the dot below
                best.requestRectangleOnScreen(new android.graphics.Rect(0, 0, best.getWidth(),
                        best.getHeight() + Ui.dp(this, 36)));
                Ui.navSound(before, best, View.FOCUS_DOWN);
                return true;
            }
        }
        boolean handled = super.dispatchKeyEvent(e);
        if (handled && dir != 0) Ui.navSound(before, getCurrentFocus(), dir);
        return handled;
    }

    private static boolean inside(View v, View parent) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == parent) return true;
        return false;
    }

    // ── Long OK: the menu opens when OK is let go (#15: on THOMSON the menu that opened under
    // a still-held OK froze, Back did nothing). Held too long — it opens anyway. ──
    // 1.79: «too long» is 0.45 s now, not 1.5 (Sergey, MECOOL KM6: «очень долго, надо зажал
    // чуток и оно само появилось»); the still-held OK's repeats and its release are swallowed by
    // the menu, so nothing in it is pressed or flooded (the THOMSON freeze).

    private boolean okHeld;
    private Runnable afterOk;
    private boolean okSwallow;

    private void whenOkReleased(final Runnable r) {
        if (!okHeld) { r.run(); return; }
        afterOk = r;
        main.postDelayed(() -> {
            if (afterOk == r) {
                afterOk = null;
                okHeld = false;
                okSwallow = true;
                r.run();
            }
        }, 450);
    }

    private static boolean okKey(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    // ── Move mode: ◀ ▶ (and ▲ ▼ in the grid) carry the tile, OK / Back put it down ──

    private String movingPkg;
    private boolean movingFav;
    private int gridCols = 4;
    private int favGridCols = 0;

    private void startMove(AppEntry a, boolean fav, AppTile t) {
        movingPkg = a.pkg;
        movingFav = fav;
        t.setMoving(true);
        t.requestFocus();
        Toast.makeText(this, T.t("Двигайте стрелками, ОК — готово"), Toast.LENGTH_SHORT).show();
    }

    private void stopMove() {
        movingPkg = null;
        View f = getCurrentFocus();
        if (f instanceof AppTile) ((AppTile) f).setMoving(false);
    }

    private boolean handleMoveKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_HOME) { stopMove(); return false; }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true; // the whole press is ours
        int step;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: step = -1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: step = 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: step = movingFav ? -favGridCols : -gridCols; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: step = movingFav ? favGridCols : gridCols; break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                stopMove();
                return true;
            default:
                return true;
        }
        if (step == 0) return true;
        List<AppEntry> list = new ArrayList<>(movingFav ? favorites : gridOrder);
        int j = -1;
        for (int k = 0; k < list.size(); k++) if (list.get(k).pkg.equals(movingPkg)) { j = k; break; }
        if (j < 0) { stopMove(); return true; }
        int to = Math.max(0, Math.min(list.size() - 1, j + step));
        if (to == j) return true;
        AppEntry a = list.remove(j);
        list.add(to, a);
        // The tiles change places on screen as they are: no redraw of the whole home screen, so
        // nothing blinks (#52) and a held arrow can't outrun the redraw and put the tile back (#8).
        boolean moved = reorderInPlace(list);
        if (moved) {
            if (movingFav) favorites = list; else gridOrder = list;
        }
        quietOrder = moved;
        try {
            if (movingFav) saveFavorites(list); else saveOrder(list); // otherwise the screen redraws
        } finally {
            quietOrder = false;
        }
        return true;
    }

    /** Set while a move saves an order the screen already shows. */
    private boolean quietOrder;

    /** Puts the tiles of one section into [list]'s order, each into the next tile's slot. */
    private boolean reorderInPlace(List<AppEntry> list) {
        Set<String> want = new java.util.HashSet<>();
        for (AppEntry a : list) want.add(a.pkg);
        List<AppTile> found = new ArrayList<>();
        collectTiles(root, want, found);
        if (found.size() != list.size()) return false;
        Map<String, AppTile> byPkg = new HashMap<>();
        for (AppTile t : found) if (byPkg.put(t.app.pkg, t) != null) return false;
        int n = found.size();
        ViewGroup[] parents = new ViewGroup[n];
        int[] at = new int[n];
        ViewGroup.LayoutParams[] lps = new ViewGroup.LayoutParams[n];
        for (int i = 0; i < n; i++) {
            AppTile t = found.get(i);
            if (!(t.getParent() instanceof ViewGroup) || byPkg.get(list.get(i).pkg) == null) return false;
            parents[i] = (ViewGroup) t.getParent();
            at[i] = parents[i].indexOfChild(t);
            lps[i] = t.getLayoutParams(); // the slot's margins stay with the slot
        }
        AppTile mover = byPkg.get(movingPkg);
        // removing the focused tile would hand focus to the top of the screen (the page jumps):
        // with descendants blocked focus just goes quiet until the tile asks for it back
        int focusRule = root.getDescendantFocusability();
        root.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        try {
            for (int i = n - 1; i >= 0; i--) parents[i].removeView(found.get(i));
            for (int i = 0; i < n; i++) parents[i].addView(byPkg.get(list.get(i).pkg), at[i], lps[i]);
        } finally {
            root.setDescendantFocusability(focusRule);
        }
        if (mover != null) {
            mover.setMoving(true);
            mover.requestFocus();
        }
        return true;
    }

    private static void collectTiles(View v, Set<String> want, List<AppTile> out) {
        if (v instanceof AppTile) {
            if (want.contains(((AppTile) v).app.pkg)) out.add((AppTile) v);
            return;
        }
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) collectTiles(g.getChildAt(i), want, out);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (aside) return super.onKeyDown(keyCode, e);
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            // which remote key the TV calls Menu (a mic key on some boxes): in the report
            HomeKeyService.log("menu key: scan " + e.getScanCode() + ", device " + e.getDeviceId());
            if (prefs.kids()) return true;
            View f = getCurrentFocus();
            if (f instanceof AppTile) { showOptions((AppTile) f); return true; }
        }
        return super.onKeyDown(keyCode, e);
    }

    // ── Data ────────────────────────────────────────────────────────────────

    private void reloadApps() {
        io.execute(() -> {
            final List<AppEntry> list = AppEntry.loadAll(this);
            final List<Inputs.Item> ins = Inputs.load(this);
            final Set<String> homes = new java.util.HashSet<>();
            try {
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                    homes.add(ri.activityInfo.packageName);
                }
            } catch (Throwable ignored) {}
            main.post(() -> {
                apps = list;
                inputs = ins;
                homeApps.clear();
                homeApps.addAll(homes);
                build();
                appsLoaded = true;
                maybeHideSplash();
                if (chooseInputPending) {
                    chooseInputPending = false;
                    if (!inputs.isEmpty()) chooseInput();
                }
            });
        });
    }

    private List<AppEntry> resolveFavorites(Set<String> hidden) {
        Map<String, AppEntry> byPkg = new HashMap<>();
        for (AppEntry a : apps) byPkg.put(a.pkg, a);
        List<AppEntry> out = new ArrayList<>();
        if (prefs.hasFavorites()) {
            for (String k : prefs.favorites()) {
                AppEntry a = byPkg.get(k);
                if (a != null && !hidden.contains(k)) out.add(a);
            }
            return out;
        }
        // First start: popular streaming apps that are installed, then TV apps.
        for (String k : DEFAULT_FAVORITES) {
            AppEntry a = byPkg.get(k);
            if (a != null && !hidden.contains(k) && !homeApps.contains(k) && out.size() < 6) out.add(a);
        }
        for (AppEntry a : apps) {
            if (out.size() >= 6) break;
            if (a.leanback && !out.contains(a) && !hidden.contains(a.pkg) && !homeApps.contains(a.pkg)) out.add(a);
        }
        return out;
    }

    /** Own order first (Prefs.order), then the rest in their usual (alphabetical) order. */
    private List<AppEntry> ordered(List<AppEntry> in) {
        Map<String, AppEntry> byPkg = new HashMap<>();
        for (AppEntry a : in) byPkg.put(a.pkg, a);
        List<AppEntry> out = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        if (prefs.sortUse()) keys.addAll(prefs.useOrder()); // 3.22: the most used first, then as set by hand
        keys.addAll(prefs.order());
        for (String k : keys) {
            AppEntry a = byPkg.remove(k);
            if (a != null) out.add(a);
        }
        for (AppEntry a : in) if (byPkg.containsKey(a.pkg)) out.add(a);
        return out;
    }

    private void saveOrder(List<AppEntry> list) {
        List<String> keys = new ArrayList<>();
        for (AppEntry a : list) keys.add(a.pkg);
        prefs.setOrder(keys);
        // 3.22: moved by hand: from now on the order is the owner's, starting with what is on the screen
        if (prefs.sortUse()) {
            prefs.setSortUse(false);
            Toast.makeText(this, T.t("Порядок приложений теперь свой"), Toast.LENGTH_LONG).show();
        }
    }

    private void saveFavorites(List<AppEntry> list) {
        List<String> keys = new ArrayList<>();
        for (AppEntry a : list) keys.add(a.pkg);
        // 3.34: a favourite the TV did not list at this moment (an app being updated, the list not read
        // whole after a start) is kept, not lost for good: «избранное само уменьшилось до одного
        // приложения» (Евгений, Mi TV P1, 30.12.2026). Only what is on the screen can be taken away.
        java.util.Set<String> listed = new java.util.HashSet<>();
        for (AppEntry a : apps) listed.add(a.pkg);
        java.util.Set<String> hidden = prefs.hidden();
        if (prefs.hasFavorites()) {
            for (String k : prefs.favorites()) {
                if (!keys.contains(k) && (!listed.contains(k) || hidden.contains(k))) keys.add(k);
            }
        }
        prefs.setFavorites(keys);
    }

    // ── UI ──────────────────────────────────────────────────────────────────

    private int buildsTold;

    private void build() {
        AppTile.boost = prefs.bigFocus() ? 1.18f : 1f; // 3.25
        if (root != null) root.post(this::inkClock); // 2.99 «Цвет часов», once the layout is made
        // 1.86: who rebuilt the home, in the report (the first is the start; the rest are what a
        // lost press or a «мерцание раз в 5–10 секунд» would come from)
        // 1.88: always — the ten were spent in the first minutes and the rebuilds that mattered
        // (MiTV-MOEU1, 17:52:00 and 17:52:12) came with no reason in the report
        {
            buildsTold++;
            try {
                StackTraceElement[] st = new Throwable().getStackTrace();
                StringBuilder who = new StringBuilder();
                for (int k = 1; k < Math.min(4, st.length); k++) who.append(k > 1 ? " < " : "").append(st[k].getMethodName()).append(':').append(st[k].getLineNumber());
                HomeKeyService.log("home built #" + buildsTold + ": " + who);
            } catch (Throwable ignored) {}
        }
        watchBuiltRev = WatchHistory.rev;
        watchShown = WatchHistory.shown(this);
        blockDay = null;
        blockDate = null;
        main.removeCallbacks(blockDateTick);
        weatherPic = null;
        weatherLinePic = null;
        weatherChip = null;
        weatherTemp = null;
        weatherDiv = null;
        String focusPkg = null;
        View cf = getCurrentFocus();
        if (cf instanceof AppTile) focusPkg = ((AppTile) cf).app.pkg;
        // 2.49: a card of «Продолжить просмотр» keeps the focus through a rebuild
        final String watchFocus = cf instanceof WatchCard ? ((WatchCard) cf).item.pkg : null;
        if (watchFocus != null) main.post(() -> {
            View card = findWatchCard(root, watchFocus);
            if (card != null) card.requestFocus();
        });

        final Skin skin = prefs.skin();
        final boolean labelsAlways = prefs.labelsAlways();
        final Set<String> hidden = prefs.hidden();
        final boolean kids = prefs.kids();
        favorites = kids ? new ArrayList<AppEntry>() : resolveFavorites(hidden);
        // 2.95: «Все приложения» without the favourites shelf, they are in the list with the rest
        // (Artyom: «Избранное и так на рабочем столе»)
        if (showGrid && prefs.gridFav() == 1) favorites = new ArrayList<AppEntry>();
        final int size = prefs.tileSize();
        final int anim = prefs.anim();
        // «Без рамки» (0.89): the selected app only grows; with animations off
        // it grows at once, without the movement (3.22; before, a white frame came instead)
        // «Свечение» (0.92): 1 — AppTile draws a halo in the app's colour, shown with animations off too
        final int ringColor = prefs.ringDot() ? AppTile.RING_DOT
                : prefs.ringGlow() ? 1
                : prefs.ringOff() ? 0
                : prefs.ringAccent() ? skin.accent : 0xF2FFFFFF;
        final int cols = kids ? 4 : GRID_COLUMNS[size];
        gridCols = cols;
        // 1.62: one or two favourites more than fit — all of them in the row, a little smaller,
        // rather than the last one cut at the edge (Alexander, Philips)
        // 1.63: two more for «Мелкие», one for the others — so the sizes still differ (Alexander:
        // «мелкие и обычные не меняются»)
        final int favExtra = size == Prefs.TILES_COMPACT ? 2 : 1;
        int fv = favorites.size() > FAV_VISIBLE[size] && favorites.size() <= FAV_VISIBLE[size] + favExtra
                ? favorites.size() : FAV_VISIBLE[size];
        // 3.30: the three sizes always differ: with six favourites «Мелкие» and «Обычные» both came to six
        // in the row, with five «Обычные» and «Крупные» to five (Alexey Boyko, Haier)
        final int nfv = favorites.size() == FAV_VISIBLE[Prefs.TILES_NORMAL] + 1 ? favorites.size() : FAV_VISIBLE[Prefs.TILES_NORMAL];
        if (size == Prefs.TILES_COMPACT) fv = Math.max(fv, nfv + 1);
        else if (size != Prefs.TILES_NORMAL) fv = Math.min(fv, nfv - 1);
        final int favVisible = fv;

        // Own photo as background: decode off the UI thread, then redraw.
        // With "change the home background" on, the photo-frame photos take turns instead.
        final List<java.io.File> photoList = !kids && prefs.homePhotos() ? Photos.list(this) : new ArrayList<java.io.File>();
        // «Живые обои»: the phone's video under everything (not with home photos, not for kids)
        if (liveFailedRev != prefs.wallpaperRev()) liveFailedRev = -1; // a new video: try it again
        final boolean live = !kids && photoList.isEmpty() && prefs.liveWallOn() && LiveWall.exists(this)
                && liveFailedRev != prefs.wallpaperRev();
        showLiveWall(live, prefs.wallpaperRev());
        String key = photoList.isEmpty() ? "w" + prefs.wallpaperRev() : "p" + prefs.photoRev();
        if (!key.equals(wallKey)) {
            wallKey = key;
            wallPending = true;
            io.execute(() -> {
                final android.graphics.Bitmap b = photoList.isEmpty() ? Wallpaper.load(this)
                        : Photos.load(this, photoList.get(homePhotoIdx % photoList.size()));
                main.post(() -> { wallBitmap = b; wallPending = false; build(); maybeHideSplash(); });
            });
        }

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int padH = Math.round(screenW * 0.05f);          // TV overscan-safe margin
        int padV = Math.round(screenW * 0.03f);
        int gap = Ui.dp(this, 22);
        int contentW = screenW - 2 * padH;
        // 1.56: the one-row favourites' own insets and gaps (1.55 made them 14 dp and left a slice
        // of the next tile showing at the end — Alexander, Philips)
        int favW = (contentW - 2 * Ui.dp(this, 14) - Ui.dp(this, 6) * (favVisible - 1)) / favVisible;
        int favH = favW * 9 / 16;
        int tileW = (contentW - gap * (cols - 1)) / cols;
        int tileH = tileW * 9 / 16;

        stopAmbient();
        ambientGlows.clear();
        root.removeAllViews();
        firstGridRow = null;
        root.setBackground(live ? null : Ui.background(skin));

        // 2.72: said once per value — a Homatics Box R 4K Plus (Android 14) redrew on every new
        // «Затемнение обоев» and the picture stayed as it was (fine on 2.61, nothing here changed since)
        final String wallSaid = prefs.wallDim() + "/" + live + "/" + (wallBitmap != null) + "/" + prefs.nightMode();
        if (!wallSaid.equals(lastWallSaid)) {
            lastWallSaid = wallSaid;
            HomeKeyService.log("wall: dim " + prefs.wallDim() + "%, video " + live + ", photo "
                    + (wallBitmap == null ? "none" : wallBitmap.getWidth() + "x" + wallBitmap.getHeight())
                    + ", night mode " + prefs.nightMode() + ", style " + prefs.style() + ", kids " + kids);
        }
        if (live) {
            wallView = null;
            View dim = new View(this);
            dim.setBackgroundColor(Math.round(prefs.wallDim() * 2.55f) << 24);
            root.addView(dim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else if (wallBitmap != null) {
            android.widget.ImageView wp = new android.widget.ImageView(this);
            wp.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            wp.setImageBitmap(wallBitmap);
            wallView = wp;
            root.addView(wp, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            View dim = new View(this);
            // keeps text readable on any photo; the owner picks how much (0–90 %)
            dim.setBackgroundColor(Math.round(prefs.wallDim() * 2.55f) << 24);
            root.addView(dim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            wallView = null;
            // Accent glow in the top-right corner
            View glow = new View(this);
            int gs = Math.round(screenW * 0.7f);
            glow.setBackground(Ui.glow(skin.accent, gs / 2f));
            FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(gs, gs, Gravity.TOP | Gravity.END);
            glp.topMargin = -gs / 2;
            glp.rightMargin = -gs / 3;
            root.addView(glow, glp);
            ambientGlows.add(glow);
            if (prefs.ambient() && anim != Prefs.ANIM_OFF) {
                // a second, softer glow low on the left: the two drift slowly ("live" background)
                View glow2 = new View(this);
                int gs2 = Math.round(screenW * 0.55f);
                glow2.setBackground(Ui.glow(skin.accent, gs2 / 2f));
                glow2.setAlpha(.7f);
                FrameLayout.LayoutParams g2 = new FrameLayout.LayoutParams(gs2, gs2, Gravity.BOTTOM | Gravity.START);
                g2.bottomMargin = -gs2 / 2;
                g2.leftMargin = -gs2 / 4;
                root.addView(glow2, g2);
                ambientGlows.add(glow2);
            }
        }
        // 3.00: over the owner's own picture (video or photo) the bottom shade follows «Затемнение
        // обоев» — at 0 % it was still there and the video looked 15–25 % darker than the same file
        // in the screensaver (Xiaomi MiTV-AFKR0: «все настройки перепробовал»). Full at 40 % and up.
        final float vigK = (live || wallBitmap != null) ? Math.min(1f, prefs.wallDim() / 40f) : 1f;
        if (vigK > 0f) {
            View vig = new View(this);
            vig.setBackground(Ui.vignette());
            vig.setAlpha(vigK);
            root.addView(vig, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        // 2.75 «Оформление»: the look's decorations — one layer here, under the tiles and the clock,
        // and one over the whole screen (the garland), which takes no focus and no presses
        if (festBack != null) festBack.stop();
        if (festFront != null) { festFront.stop(); frame.removeView(festFront); }
        festBack = festFront = null;
        if (festFilm != null) { festFilm.release(); festFilm = null; }
        final Fest fest = prefs.fest();
        // 2.96 «Только украшения»: the season's look, its decorations alone, colours untouched
        final Fest decor = fest == null && !kids && prefs.festDecor() ? Fest.active(this, Fest.AUTO) : null;
        festShown = festSay(fest);
        if (decor != null) {
            final boolean move = prefs.anim() != Prefs.ANIM_OFF;
            if (FestView.has(decor, false)) {
                festBack = new FestView(this, decor, false, move, true);
                root.addView(festBack, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                if (resumed) festBack.start();
            }
            if (FestView.has(decor, true)) {
                festFront = new FestView(this, decor, true, move, true);
                frame.addView(festFront, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                if (resumed) festFront.start();
            }
        }
        if (fest != null) {
            final boolean move = prefs.anim() != Prefs.ANIM_OFF;
            if (FestView.has(fest, false)) {
                festBack = new FestView(this, fest, false, move);
                root.addView(festBack, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                if (resumed) festBack.start();
                // 2.85: a look that is a film («Камин»): the clip over the look's photo, under the tiles. Not over
                // the owner's own wallpaper, and not with the animation off — then the photo alone
                if (move && !(prefs.festOwn() && prefs.ownBackground())) {
                    festFilm = FestVideo.of(this, fest);
                    if (festFilm != null) {
                        root.addView(festFilm, new FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                        if (resumed) festFilm.start();
                    }
                }
            }
            festGaze(getCurrentFocus());
            if (FestView.has(fest, true)) {
                festFront = new FestView(this, fest, true, move);
                frame.addView(festFront, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                if (resumed) festFront.start();
            }
        }
        // 1.46 «Погода на обоях»: over the wallpaper, under everything else
        if (weatherFx != null) weatherFx.stop();
        weatherFx = null;
        // 2.75: not together with a look — its own snow is enough
        int fxKind = kids || fest != null || decor != null ? WeatherFx.NONE : fxKindFor();
        fxShown = fxKind;
        if (fxKind != WeatherFx.NONE) {
            weatherFx = new WeatherFx(this, fxKind);
            root.addView(weatherFx, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (resumed) weatherFx.start();
        }
        // 2.15: after the page exists — called before it, «Сейчас играет» went into the last build's
        // (gone) place and vanished on every change (a tester: «постоянно пропадает»)
        main.post(() -> { placeNowPlaying(); placePrayer(); placeHoro(); });

        heroTitle = null;
        heroViews[0] = heroViews[1] = null;
        main.removeCallbacks(heroUpdate);
        npSlot = null;
        if (!kids && prefs.style() == Prefs.STYLE_CLOCK && !showGrid) {
            buildClockHome(skin, screenW, padH, padV, anim, ringColor, focusPkg);
            return;
        }
        if (!kids && prefs.style() == Prefs.STYLE_SHOWCASE) {
            buildShowcaseHome(skin, screenW, padH, padV, anim, ringColor, focusPkg);
            return;
        }

        favTitle = null;
        favShelf = null;
        scroll = new ScrollView(this);
        hookFavScroll();
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setPadding(padH, padV, padH, padV * 3);
        scroll.addView(page);

        cornerTop = padV;
        page.addView(kids ? kidsBar() : topBar(skin));
        cornerTop = -1;

        final int inputsPos = prefs.inputsPos();
        if (!kids && inputsPos == Prefs.INPUTS_TOP) addInputs(page);

        // 2.12: «Сейчас играет» in the page, above the favourites, which move down while it shows
        // (a tester: «как в стандартном лаунчере Android TV»); nothing plays — it takes no room
        if (!kids && prefs.nowPlaying()) {
            npSlot = new FrameLayout(this);
            npSlot.setClipChildren(false);
            npSlot.setClipToPadding(false);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sl.topMargin = Ui.dp(this, 22);
            page.addView(npSlot, sl);
        }

        // 2.31 «Продолжить просмотр», as wide a card as a fifth of the row
        // 2.35: wide cards, about a quarter of the row each (fewer: the glass is as wide as they are)
        final View watch = kids ? null : watchRow(skin,
                Math.round(contentW * 0.235f), contentW,
                anim, ringColor, true, prefs.sectionTitles(), prefs.favAlign() != Prefs.FAV_FULL);
        if (watch != null && (prefs.watchPos() == 0 || favorites.isEmpty())) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.topMargin = Ui.dp(this, 26);
            page.addView(watch, wl);
        }

        List<AppTile> tiles = new ArrayList<>();
        if (!favorites.isEmpty()) {
            favTitle = sectionTitle(T.t("Избранное"), Ui.dp(this, 30));
            // «Названия разделов» off: no heading, the shelf keeps the heading's place
            if (!prefs.sectionTitles()) favTitle.setVisibility(View.GONE);
            page.addView(favTitle);
            FrameLayout shelf = new FrameLayout(this);
            favShelf = shelf;
            shelf.setBackground(glass(shelf, glassR()));
            shelf.setClipChildren(true);
            final int fc = prefs.favCols();
            // «Рамка избранного» (0.68): as wide as its tiles, on the left or in the middle (owners:
            // «зачем она на всю ширину?»), or the whole width; a grid always fills the width
            // 1.52: a grid is as wide as its tiles too (Sergey: «рамка очень большая», the tiles
            // spread over the whole width). 1.53: in the middle — «слева» is the default nobody
            // chose for a grid (Roman: «док панель не по центру»); «на всю ширину» stays as it was
            // 1.62: one row too (Alexander: round icons «влево уходит» — it was narrower than the screen)
            final int favAlign = prefs.favAlign() == Prefs.FAV_FULL ? Prefs.FAV_FULL : Prefs.FAV_CENTER;
            final boolean roundFav = prefs.icons() != Prefs.ICONS_BANNERS && prefs.iconShape() == Prefs.SHAPE_CIRCLE;
            LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(
                    favAlign == Prefs.FAV_FULL ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (favAlign == Prefs.FAV_CENTER) {
                shp.gravity = Gravity.CENTER_HORIZONTAL;
                ((LinearLayout.LayoutParams) favTitle.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
            }
            shp.topMargin = Ui.dp(this, 12);
            int inset = Ui.dp(this, 22);
            favGridCols = fc;
            int favRow = fc;
            if (fc > 0) {
                // Several rows, fc per row: more favourites at a glance (owners asked for 6–8).
                LinearLayout grid = new LinearLayout(this);
                grid.setOrientation(LinearLayout.VERTICAL);
                grid.setClipChildren(false);
                grid.setClipToPadding(false);
                // 1.52: closer together, a thinner frame, and «Размер плиток» counts here too (the
                // grid's tiles are never bigger than the apps' tiles of that size)
                // 1.54: closer still (Sergey: «меньше расстояние между плитками»)
                final int ggap = Ui.dp(this, 10), ginset = Ui.dp(this, 12);
                grid.setPadding(ginset, Ui.dp(this, 6), ginset, Ui.dp(this, 6));
                int fw = (contentW - 2 * ginset - ggap * (fc - 1)) / fc;
                // 1.65: «Размер плиток» in rows: a share of the full width, so «Обычные» and
                // «Крупные» differ even with many per row (Sergey: «обычные и крупные одинаковые»)
                if (favAlign != Prefs.FAV_FULL) fw = Math.min(Math.round(fw * new float[]{0.72f, 0.86f, 1f}[size]), tileW * (size + 3) / 3);
                // 2.88: more favourites than a row of the grid holds, and the screen has room for
                // all of them in one line at nearly the same size: one line, not a second row
                // (Sergey, a big TV: the seventh icon went down to a row of its own)
                final int nf = favorites.size();
                if (nf > fc) {
                    int one = (contentW - 2 * ginset - ggap * (nf - 1)) / nf;
                    if (one >= fw * 0.8f) {
                        fw = Math.min(fw, one);
                        favRow = nf;
                    }
                }
                favGridCols = favRow;
                int fh = fw * 9 / 16;
                if (roundFav) fw = fh = Math.min(fw, Math.round(fh * 1.2f)); // circles, see the one-row case
                LinearLayout row = null;
                for (int i = 0; i < favorites.size(); i++) {
                    if (i % favRow == 0) {
                        row = row();
                        row.setPadding(0, Ui.dp(this, 2), 0, 0); // 1.60: the tiles carry their own room
                        grid.addView(row);
                    }
                    AppTile t = tile(favorites.get(i), fw, fh, skin, labelsAlways, favRow >= 6 ? 12 : 13, roundFav ? 1.15f : 1.1f, anim, ringColor);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    // 1.60: the gap the eye sees is between the CARDS: each tile keeps room for its
                    // zoom on both sides, which the gap used to add to (Sergey: «расстояние не
                    // изменилось»). 12 dp card to card; the zoom (≈7 % of a card) still fits.
                    if (i % favRow > 0) lp.leftMargin = Ui.dp(this, 12) - 2 * t.getPaddingLeft();
                    row.addView(t, lp);
                    tiles.add(t);
                }
                if (!tiles.isEmpty()) {
                    int room = tiles.get(0).getPaddingLeft();
                    int side = Math.max(0, Ui.dp(this, 12) - room), up = Math.max(0, Ui.dp(this, 8) - room);
                    // 2.60: names hidden: as much glass below the cards as above them (Sergey's
                    // photo: 6 dp more below). Above a card: up + the row's 2 dp + its zoom room;
                    // below it only the zoom room is left once the name is gone
                    boolean bare = prefs.noLabels() && !showGrid;
                    grid.setPadding(side, up, side, bare ? up + Ui.dp(this, 2) : Ui.dp(this, 8));
                }
                shelf.setClipChildren(false);
                shelf.addView(grid);
                page.addView(shelf, shp);
            } else {
            // 1.55: one row closer together and a thinner frame too (Sergey: «рамка меньше не стала»)
            inset = Ui.dp(this, 14);
            // 1.59: 6 dp — each tile already keeps room for its zoom around the card, so the
            // eye saw that room plus the gap (Sergey: «расстояние так и не изменилось»)
            final int fgap = Ui.dp(this, 12);
            // 1.15: apps keep off the bar's ends, the one cut at an end is cut inside the glass
            final HorizontalScrollView hs = new FavScroll(this, inset + Ui.dp(this, 4), Ui.dp(this, 10));
            // 1.62: the cards exactly in the middle of the glass, measured once laid out (Sergey:
            // «не по центру по вертикали»); the name's room below limits the shift
            hs.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or, ob) -> {
                AppTile t0 = firstTile(v);
                if (t0 == null) return;
                int above = v.getPaddingTop() + t0.getTop() + t0.getPaddingTop();
                int below = v.getHeight() - above - t0.cardHeight();
                int d = (below - above) / 2;
                d = Math.max(-v.getPaddingTop(), Math.min(d, v.getPaddingBottom()));
                if (Math.abs(d) < 2) return;
                final int dd = d;
                v.post(() -> v.setPadding(v.getPaddingLeft(), v.getPaddingTop() + dd, v.getPaddingRight(), v.getPaddingBottom() - dd));
            });
            // 2.33: FavScroll cuts the ends itself; above and below, «Свечение» may leave the glass
            // (Виктор, Haier: the halo was cut by the shelf's edge)
            // 3.30: «Увеличение: сильное» too: the tile grows past its own room, and the first one lost its
            // left edge (Тагир's video, 30.12.2026)
            final boolean haloOut = prefs.ringGlow() || AppTile.boost > 1f;
            hs.setClipChildren(!haloOut);
            if (haloOut) shelf.setClipChildren(false);
            hs.setClipToPadding(false);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            // room for the focused tile's zoom (≈8 %) so the glass never cuts it or its name
            // 1.59: the tile keeps the zoom's room itself; the glass adds only a little
            int zoomPad = Math.round(favH * 0.04f) + Ui.dp(this, 2);
            // «Свечение»: the halo stays whole (1.56: a third of it — the frame grew huge with it on)
            if (prefs.ringGlow()) zoomPad += Math.round(favH * 0.12f);
            hs.setPadding(inset, Ui.dp(this, 16) + zoomPad, inset, Ui.dp(this, 12) + zoomPad);
            LinearLayout row = row();
            final int fs = roundFav ? Math.round(favH * 1.2f) : 0;
            for (int i = 0; i < favorites.size(); i++) {
                AppTile t = roundFav ? tile(favorites.get(i), fs, fs, skin, labelsAlways, 14, 1.15f, anim, ringColor)
                        : tile(favorites.get(i), favW, favH, skin, labelsAlways, 15, 1.08f, anim, ringColor);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.leftMargin = fgap - 2 * t.getPaddingLeft(); // 1.60: card to card, see the grid
                row.addView(t, lp);
                tiles.add(t);
            }
            hs.addView(row);
            // as much glass above the cards as below them (0.97, an owner's photo): the name under a
            // card (shown or waiting for the focus) counts as part of the room below
            if (!tiles.isEmpty()) {
                AppTile t0 = tiles.get(tiles.size() - 1);
                // 1.14: a lower bar (UMID: «бар чуть уменьшить по высоте»), 8 dp less above and below
                int bottom = Ui.dp(this, 3) + zoomPad; // 1.56: 3 dp (was 6)
                // 1.56: half the name's room above, not all of it (a thinner frame)
                // 1.61: the cards in the middle of the glass (Sergey: «немного выше, не по центру»):
                // as much glass above the card as below its name's room
                int top = Math.max(Ui.dp(this, 2), bottom + t0.roomBelow() - t0.getPaddingTop());
                int side = Math.max(0, inset - t0.getPaddingLeft()); // 1.60: the tile's own room counts
                hs.setPadding(side, top, side, bottom);
            }
            shelf.addView(hs);
            page.addView(shelf, shp);
            }
        }
        if (watch != null && watch.getParent() == null) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.topMargin = Ui.dp(this, 22);
            page.addView(watch, wl);
        }

        List<AppEntry> rest = new ArrayList<>();
        Set<String> allowed = prefs.kidsApps();
        for (AppEntry a : apps) {
            if (kids ? allowed.contains(a.pkg) : (!favorites.contains(a) && !hidden.contains(a.pkg))) rest.add(a);
        }
        if (!kids) rest = ordered(rest);
        gridOrder = rest;
        if (kids && rest.isEmpty() && !apps.isEmpty()) {
            TextView none = Ui.text(this, 18, 0x99FFFFFF, "sans-serif");
            none.setSingleLine(false);
            none.setText(T.t("Для детского режима ещё не выбраны приложения. Выйдите по PIN и выберите их в настройках."));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(this, 40);
            page.addView(none, nlp);
        }
        if (!rest.isEmpty()) {
            final TextView appsTitle = sectionTitle(kids ? T.t("Можно смотреть") : T.t("Приложения"), Ui.dp(this, 26));
            if (!kids && !prefs.sectionTitles()) appsTitle.setVisibility(View.GONE);
            page.addView(appsTitle);
            View firstRow = null;
            LinearLayout row = null;
            // 1.61: «Матовое» — the apps below in a glass of their own too (Sergey)
            LinearLayout appsBox = null;
            if (!kids && prefs.shelf() == Prefs.SHELF_FROST && prefs.appsGlass()) {
                appsBox = new LinearLayout(this);
                appsBox.setOrientation(LinearLayout.VERTICAL);
                appsBox.setClipChildren(false);
                appsBox.setClipToPadding(false);
                int bp = Ui.dp(this, 14);
                appsBox.setPadding(bp, Ui.dp(this, 2), bp, Ui.dp(this, 10));
                appsBox.setBackground(glass(appsBox, glassR()));
                // 1.62: as wide as its rows, in the middle (Sergey: «сузить блок»)
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.gravity = Gravity.CENTER_HORIZONTAL;
                blp.topMargin = Ui.dp(this, 8);
                page.addView(appsBox, blp);
            }
            // 0.89: «Круглые» makes the apps below circles too (an owner: like the favourites);
            // each circle sits in the middle of its column so the grid keeps its lines
            final boolean roundRest = prefs.icons() != Prefs.ICONS_BANNERS && prefs.iconShape() == Prefs.SHAPE_CIRCLE;
            // 0.91: as big as the favourites' circles (an owner: «как в доке», they were small)
            final int rs = Math.min(tileW, Math.round(favH * 1.2f));
            // 3.22 «Плотное» (Optimus Prime: «между ними просвет большой и по вертикали и по горизонтали»):
            // between the cards lay the gap and both tiles' zoom room, about half a card. The cards
            // stay about as large and the room goes to more of them in a row.
            final boolean tight = !kids && prefs.gridTight();
            final float ts = roundRest ? 1.15f : 1.12f;
            final int tg = Ui.dp(this, prefs.gridGapDp()), tavail = contentW - (appsBox != null ? 2 * Ui.dp(this, 14) : 0);
            final int gcols = tight ? AppTile.tightCols(this, tavail, cols, roundRest ? rs : tileW, tg, ts, ringColor) : cols;
            final int gw = tight ? AppTile.tightWidth(this, tavail, gcols, tg, ts, ringColor) : tileW;
            gridCols = gcols;
            for (int i = 0; i < rest.size(); i++) {
                if (i % gcols == 0) {
                    row = row();
                    if (appsBox != null) row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
                    else if (!tight || i == 0) row.setPadding(0, Ui.dp(this, 12) + Math.round(tileH * 0.05f), 0, tight ? 0 : Ui.dp(this, 4));
                    (appsBox != null ? appsBox : page).addView(row);
                    if (firstRow == null) { firstRow = row; firstGridRow = row; }
                }
                AppTile t = roundRest
                        ? tile(rest.get(i), tight ? gw : rs, tight ? gw : rs, skin, kids || labelsAlways,
                                kids ? 16 : (size == Prefs.TILES_COMPACT ? 12 : 13), 1.15f, anim, ringColor)
                        : tile(rest.get(i), gw, tight ? gw * 9 / 16 : tileH, skin, kids || labelsAlways,
                                kids ? 16 : (size == Prefs.TILES_COMPACT ? 12 : 13), kids ? 1.08f : 1.12f, anim, ringColor);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        roundRest && !tight ? tileW : ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                // 1.62: in the matte glass the apps are as close as the favourites (card to card)
                if (i % gcols > 0) lp.leftMargin = tight ? tg - 2 * t.getPaddingLeft() : appsBox != null ? Ui.dp(this, 12) - 2 * t.getPaddingLeft() : gap;
                if (tight && i >= gcols && i % gcols == 0) tightRow(row, t, tg);
                row.addView(t, lp);
                tiles.add(t);
            }
            // "Apps on the second screen": the first screen shows only the top and favourites,
            // the grid starts just below it (▼ scrolls down to it)
            // 1.82: not on the «all apps» screen of «Часы и док» (showGrid): there every app is
            // the point, and the tiles' «на втором экране» pushed them down (Максим)
            if (!kids && !showGrid && prefs.appsBelow()) {
                View favTop = favTitle != null && favTitle.getVisibility() == View.VISIBLE ? favTitle : favShelf;
                pushBelow(favTop, favShelf, appsTitle.getVisibility() == View.VISIBLE ? appsTitle
                        : appsBox != null ? appsBox : firstRow,
                        prefs.favBottom());
            }
        } else if (!kids && !showGrid && prefs.appsBelow() && prefs.favBottom() && favShelf != null) {
            // 1.81: VlV (TCL Smart TV Pro) hid every app outside the favourites: with no grid
            // nothing was laid out below and «избранное внизу» never moved the shelf
            pushBelow(favTitle != null && favTitle.getVisibility() == View.VISIBLE ? favTitle : favShelf,
                    favShelf, null, true);
        }

        // 2.95: «Все приложения» with the favourites below all the apps
        if (!kids && showGrid && prefs.gridFav() == 2 && favShelf != null && favShelf.getParent() == page) {
            if (favTitle != null && favTitle.getParent() == page) { page.removeView(favTitle); page.addView(favTitle); }
            page.removeView(favShelf);
            page.addView(favShelf);
        }

        if (!kids && inputsPos == Prefs.INPUTS_BOTTOM) addInputs(page);

        if (apps.isEmpty()) {
            TextView empty = Ui.text(this, 18, 0x99FFFFFF, "sans-serif");
            empty.setText(T.t("Загружаем приложения…"));
            page.addView(empty);
        }

        root.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Restore focus to the same app, otherwise the first favourite.
        AppTile target = null;
        for (AppTile t : tiles) if (t.app.pkg.equals(focusPkg)) { target = t; break; }
        if (target == null && !tiles.isEmpty()) target = tiles.get(0);
        if (target != null) {
            target.requestFocus();
            if (target.app.pkg.equals(movingPkg)) target.setMoving(true);
        }

        if (!entered) {
            entered = true;
            for (int i = 0; i < tiles.size(); i++) tiles.get(i).enter(i);
        }
        loadArt(tiles, false);
        if (resumed) startAmbient();
    }

    private View topBar(Skin skin) {
        LinearLayout bar = new FitRow(this); // 1.99: shrinks to the screen when it does not fit
        topBarView = bar;
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView greet = Ui.text(this, 15, 0xB3FFFFFF, "sans-serif-medium");
        greetView = greet;
        greetEvents = false;
        // 2.75: a look may bring its own words («С Новым годом!»)
        final Fest gf = prefs.fest();
        greet.setText(greetLine().toUpperCase());
        if (greet.getText().length() == 0) greet.setVisibility(View.GONE);
        greet.setLetterSpacing(0.16f);
        greet.setPadding(0, 0, Ui.dp(this, 8), 0);
        // «Приветствие» off: no greeting line (owners asked to drop it, 0.61)
        // 2.23: small clock beside the tall weather block — the greeting right over the time, not
        // over the whole row (it hung far above the clock: «приветствие выше на самых мелких часах»)
        // 3.09: the line also carries the New Year countdown, shown even with the greeting off
        final boolean greetLine = prefs.greeting() || prefs.nyCountdown() || prefs.holOrth() || prefs.holCath() || prefs.holEk();
        final boolean greetOnClock = greetLine && prefs.showClock() && !prefs.oneLine() && prefs.barClock() == 2;
        if (greetLine && !greetOnClock) left.addView(greet); else if (!greetLine) greetView = null;

        final boolean oneLine = prefs.oneLine();
        // 1.60: one line with the small clock — the time in the line's own size, bold (Sergey: «шрифт
        // часов как у погоды, но жирный»): the glass is no taller than the corner's
        final boolean tinyClock = oneLine && prefs.barClock() == 2;
        final int clockSp = tinyClock ? 26 : new int[]{64, 46, 32}[prefs.barClock()];
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextClock tc = bigClock(clockSp);
        // (1.60 forced bold here; 1.64: the «Шрифт часов» choice applies — Sergey: «шрифт часов не
        // меняется, если они мелкие»)
        if (greetOnClock) {
            LinearLayout clockCol = new LinearLayout(this);
            clockCol.setOrientation(LinearLayout.VERTICAL);
            // 3.10: its own width. Added without params a line in a vertical column is match_parent
            // and gets the clock's width: «ДО НОВОГО ГОДА…» over the small clock showed as «ДО Н…»
            // (DravenHeLL, 4K TV)
            clockCol.addView(greet, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.topMargin = Ui.dp(this, 2);
            clockCol.addView(tc, cl);
            timeRow.addView(clockCol);
        } else {
            timeRow.addView(tc);
        }

        View divider = new View(this);
        divider.setBackgroundColor(0x40FFFFFF);
        LinearLayout.LayoutParams dvp = new LinearLayout.LayoutParams(Ui.dp(this, 1),
                Ui.dp(this, oneLine ? Math.min(28, clockSp * 0.6f) : Math.min(44, clockSp * 0.75f)));
        dvp.leftMargin = Ui.dp(this, 20);
        dvp.rightMargin = Ui.dp(this, 20);
        timeRow.addView(divider, dvp);

        // Day and date as two one-line clocks: one two-line clock with letter spacing was measured
        // a few pixels short on some TVs and broke «ВОСКРЕСЕНЬЕ» into «ВОСКРЕСЕНЬ / Е».
        // «Дата и погода: в одну строку»: «ПЯТНИЦА, 22 НОЯБРЯ  ☁ +5°» beside the clock
        LinearLayout dateCol = new LinearLayout(this);
        dateCol.setOrientation(oneLine ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        dateCol.setGravity(Gravity.CENTER_VERTICAL);
        TextClock dayLine = dateLine(oneLine ? "EEEE, d MMMM" : "EEEE");
        // 1.69: one line: no room kept for the week's longest date — the TV shows it in small
        // letters, the room was measured in capitals (Sergey: «много пустого места»)
        if (oneLine) {
            dayLine.setTextSize(18); // 2.95 (FoxEye: «малюсенькой»)
            dayLine.setMinWidth(0);
            liftGlyphs(dayLine);
            liftGlyphs(tc);
        }
        dateCol.addView(dayLine);
        if (!oneLine) {
            TextClock dayMonth = dateLine("d MMMM");
            LinearLayout.LayoutParams dml = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dml.topMargin = Ui.dp(this, 3);
            dateCol.addView(dayMonth, dml);
        }
        weatherView = Ui.text(this, oneLine ? 18 : 15, 0xB3FFFFFF, "sans-serif-medium");
        if (oneLine) {
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.leftMargin = Ui.dp(this, 18);
            liftGlyphs(weatherView);
            dateCol.addView(weatherChip(weatherView), wl);
            forecastOnOk(weatherChip);
            timeRow.addView(dateCol);
        } else {
            // 1.31 (UMID's picture): the weather's picture and a big «+16°», a line, then the day
            // and the date; under them «📍 Наманган · переменная облачность». No weather: the date
            // alone, as before.
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            float tempSp = Math.max(20, clockSp * 0.44f);
            weatherPicPx = Math.round(android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, Math.max(28, clockSp * 0.66f), dm));
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            weatherPic = new android.widget.ImageView(this);
            weatherPic.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(weatherPicPx, weatherPicPx);
            pl.rightMargin = Ui.dp(this, 10);
            top.addView(weatherPic, pl);
            weatherTemp = Ui.text(this, tempSp, 0xFFFFFFFF, "sans-serif-medium");
            weatherTemp.setSingleLine(true);
            weatherTemp.setIncludeFontPadding(false);
            weatherTemp.setShadowLayer(Ui.dp(this, 8), 0, Ui.dp(this, 1), 0x55000000);
            top.addView(weatherTemp, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            weatherDiv = new View(this);
            weatherDiv.setBackgroundColor(0x40FFFFFF);
            LinearLayout.LayoutParams wd = new LinearLayout.LayoutParams(Ui.dp(this, 1),
                    Math.round(android.util.TypedValue.applyDimension(
                            android.util.TypedValue.COMPLEX_UNIT_SP, tempSp * 1.25f, dm)));
            wd.leftMargin = Ui.dp(this, 18);
            wd.rightMargin = Ui.dp(this, 18);
            top.addView(weatherDiv, wd);
            // the day and the date as plain text (1.35), see blockDay
            LinearLayout days = new LinearLayout(this);
            days.setOrientation(LinearLayout.VERTICAL);
            days.setGravity(Gravity.CENTER_VERTICAL);
            // 1.37 (UMID): as bold as the weather line under it; 1.38: or thin («Шрифт даты»)
            String df = prefs.dateBold() ? "sans-serif-medium" : "sans-serif-light";
            blockDay = Ui.text(this, 16, 0xE6FFFFFF, df);
            blockDate = Ui.text(this, 16, 0xE6FFFFFF, df);
            for (TextView tv : new TextView[]{blockDay, blockDate}) {
                tv.setSingleLine(true);
                tv.setIncludeFontPadding(false);
                tv.setLetterSpacing(0.02f);
                tv.setShadowLayer(Ui.dp(this, 6), 0, Ui.dp(this, 1), 0x55000000);
            }
            // 1.86: with its own width. Added without params a line in a column is match_parent and
            // the column does not count it: the block was as wide as the date, and a day longer than
            // the date was cut («воскрес…», «понедел…» — five owners on 29–30.11)
            days.addView(blockDay, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams dl2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl2.topMargin = Ui.dp(this, 4);
            days.addView(blockDate, dl2);
            updateBlockDate();
            if (resumed) main.postDelayed(blockDateTick, 60_000L);
            top.addView(days);
            // 1.36, the real cause (UMID: «когда город меняю — дата появляется»): added without
            // params, a row in a vertical layout is match_parent, and a wrap_content column does not
            // count such a child: the block was as wide as the city line and cut the date off
            block.addView(top, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            weatherView.setSingleLine(true);
            weatherView.setIncludeFontPadding(false);
            weatherView.setTextColor(0xE6FFFFFF); // the city line as bright as on the picture
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wl.topMargin = Ui.dp(this, 8);
            block.addView(weatherView, wl);
            forecastOnOk(block);
            timeRow.addView(block);
        }
        updateWeatherView();
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // 1.71: none in one line — the 4 dp pushed the whole line below the glass's middle (Sergey: «криво»)
        // 3.16: a line above (the New Year countdown, a holiday) is often wider than the clock and runs
        // over the weather block; its plate reaches 10 dp up and grows a little: room for it (a tester's
        // photo, 27.12.2026: «ДО НОВОГО ГОДА: 4 ДН 16 Ч» half covered)
        boolean over = !oneLine && greetLine && !greetOnClock && greet.getVisibility() == View.VISIBLE;
        trp.topMargin = oneLine && !prefs.greeting() ? 0 : Ui.dp(this, over ? 18 : 4);
        // 1.22: «Часы, дата и погода» off: no clock, date or weather up top, only the icons
        if (prefs.showClock()) left.addView(timeRow, trp); else weatherView = null;
        clockGlassView = null;
        if (prefs.clockGlass() && prefs.showClock()) {
            clockGlassView = left;
            left.setBackground(clockGlass(left));
            // 1.56: a thinner glass under the clock (Sergey: «рамки стекла огромные везде»)
            // 1.60: one line — as thin as the corner's glass (Sergey: «рамка часов толще кнопок»)
            // 1.69: 5 dp, the picked weather's plate sits inside the glass (Alexander: «выезжает за границы»)
            // 2.15: roomier, the grown weather plate stays inside (a tester: «стекло сделай размером больше»)
            if (prefs.oneLine()) left.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 26), Ui.dp(this, 10));
            else left.setPadding(Ui.dp(this, 26), Ui.dp(this, 16), Ui.dp(this, 30), Ui.dp(this, 18));
            bar.addView(left, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        } else {
            bar.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        memPill = null;
        btPill = null;
        btIcon = null;
        netPill = null;
        netIcon = null;
        netMini = null;
        vpnMini = null;
        memIcon = null;
        usbIcon = null;
        if (prefs.barStyle() == Prefs.BAR_MINI) {
            corner(skin, true);
            return bar;
        }
        final LinearLayout iconRow = new FitRow(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        iconRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        iconRow.setClipChildren(false);
        iconRow.setClipToPadding(false);
        if (prefs.memPill() && prefs.barStyle() == Prefs.BAR_ICONS) {
            // round icons: memory is a round icon too (0.80, an owner: no «ОЗУ …» word among the
            // circles); its numbers show beside it while selected, OK frees memory
            final TextView label = Ui.text(this, 15, 0xE6FFFFFF, "sans-serif-medium");
            label.setText(Memory.label(this));
            label.setSingleLine(true);
            label.setVisibility(View.GONE);
            memPill = label;
            LinearLayout.LayoutParams llp = pillLp();
            llp.rightMargin = Ui.dp(this, 10);
            iconRow.addView(label, llp);
            label.setGravity(Gravity.CENTER_VERTICAL);
            // 2.99: a USB stick is in (Артём: «оставить значок USB если флешка подключена»)
            TopIcon usb = new TopIcon(this, TopIcon.USB, TopIcon.IDLE);
            usb.setBackground(glass(usb, Ui.dp(this, 200)));
            usb.setOnClickListener(v -> openUsb());
            usb.setVisibility(usbIn() ? View.VISIBLE : View.GONE);
            usbIcon = usb;
            {
                int us = Ui.dp(this, prefs.topBig() ? 46 : 38);
                LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(us, us);
                up.rightMargin = Ui.dp(this, 14);
                iconRow.addView(usb, up);
            }
            TopIcon mem = new TopIcon(this, TopIcon.MEM, memStatus());
            mem.setBackground(glass(mem, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.01: the home's «Стекло» (Alexander)
            memIcon = mem;
            mem.hook = has -> label.setVisibility(prefs.memLabel() && (has || freeing) ? View.VISIBLE : View.GONE);
            mem.setOnClickListener(v -> freeMemory());
            int is = Ui.dp(this, prefs.topBig() ? 46 : 38);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(is, is);
            mp.rightMargin = Ui.dp(this, 14);
            iconRow.addView(mem, mp);
        } else if (prefs.memPill()) {
            Pill mem = new Pill(this, Memory.label(this)).small();
            mem.rest(() -> glass(mem, Ui.dp(this, 30)));
            memPill = mem;
            mem.setOnClickListener(v -> freeMemory());
            LinearLayout.LayoutParams mp = pillLp();
            mp.rightMargin = Ui.dp(this, 14);
            iconRow.addView(mem, mp);
        }

        // Bluetooth (0.63, asked in the chat): on / off / what is connected; OK switches it
        btPill = null;
        btIcon = null;
        btBatteryView = null;
        int bts = prefs.btPill() && !prefs.cleanBar() ? Bt.state(this) : Bt.NONE;
        if (bts != Bt.NONE) {
            int is = Ui.dp(this, prefs.topBig() ? 46 : 38);
            final boolean icons = prefs.barStyle() == Prefs.BAR_ICONS;
            LinearLayout.LayoutParams bp = icons ? new LinearLayout.LayoutParams(is, is) : pillLp();
            bp.rightMargin = Ui.dp(this, 14);
            if (icons) {
                TopIcon bt = new TopIcon(this, bts == Bt.OFF ? TopIcon.BT_OFF : TopIcon.BT, btColour(bts));
                bt.setBackground(glass(bt, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.01: the home's «Стекло» (Alexander)
                btIcon = bt;
                bt.setOnClickListener(v -> bluetoothMenu());
                iconRow.addView(bt, bp);
            } else {
                Pill bt = new Pill(this, btLabel(bts)).small();
                bt.rest(() -> glass(bt, Ui.dp(this, 30)));
                btPill = bt;
                bt.setOnClickListener(v -> bluetoothMenu());
                iconRow.addView(bt, bp);
            }
            // 2.98: the remote's charge beside the Bluetooth icon in the top bar too — a refactor had
            // left it only in «Мини в углу» (zambaa, Sony Bravia: «после обновления заряд пропал»)
            if (prefs.btBattery()) {
                TextView bl = Ui.text(this, 13, 0xF2FFFFFF, "sans-serif-medium");
                bl.setSingleLine(true);
                bl.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.gravity = Gravity.CENTER_VERTICAL;
                blp.rightMargin = Ui.dp(this, 14);
                btBatteryView = bl;
                iconRow.addView(bl, blp);
                showBattery();
            }
            btShown = bts;
        }

        netPill = null;
        netIcon = null;
        vpnIconBar = null;
        if (!prefs.cleanBar() && prefs.barStyle() == Prefs.BAR_ICONS) {
            // round icons instead of words; the network one in a status colour
            int[] ns = netState();
            int is = Ui.dp(this, prefs.topBig() ? 46 : 38);
            // 2.98: the Wi-Fi/Ethernet icon always, plus a SEPARATE VPN icon when a VPN is up — as
            // «Мини в углу» already did (yutal1907: «в „значки“ при VPN не видно иконки Wi-Fi»)
            TopIcon net = new TopIcon(this, baseNetGlyph(ns), baseNetColour(ns));
            net.setBackground(glass(net, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.01: the home's «Стекло» (Alexander)
            netIcon = net;
            // 3.02: the network settings — the VPN has its own icon next to it now (yutal1907:
            // «при нажатии на WIFI открывает приложение VPN»)
            net.setOnClickListener(v -> openSettings(Settings.ACTION_WIFI_SETTINGS));
            iconRow.addView(net, new LinearLayout.LayoutParams(is, is));
            TopIcon vpnBar = new TopIcon(this, TopIcon.VPN_PLATE, vpnBarColour(ns));
            vpnBar.setBackground(glass(vpnBar, Ui.dp(this, 200)));
            vpnIconBar = vpnBar;
            vpnBar.setOnClickListener(v -> Vpn.open(this)); // the VPN app itself, like the corner's VPN icon
            vpnBar.setOnLongClickListener(v -> { Vpn.choose(this, null); return true; });
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(is, is);
            vlp.leftMargin = Ui.dp(this, 14);
            iconRow.addView(vpnBar, vlp);
            vpnBar.setVisibility(ns[3] == 1 ? View.VISIBLE : View.GONE);
            TopIcon own = topAppIcon(false);
            if (own != null) {
                own.setBackground(glass(own, Ui.dp(this, 200)));
                LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(is, is);
                op.leftMargin = Ui.dp(this, 14);
                iconRow.addView(own, op);
            }
            TopIcon tv = new TopIcon(this, TopIcon.TV, 0);
            tv.setBackground(glass(tv, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.01: the home's «Стекло» (Alexander)
            tv.setOnClickListener(v -> openSettings(Settings.ACTION_SETTINGS));
            tv.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(is, is);
            tp.leftMargin = Ui.dp(this, 14);
            iconRow.addView(tv, tp);
        } else if (!prefs.cleanBar()) {
            Pill net = new Pill(this, networkLabel()).small();
            net.rest(() -> glass(net, Ui.dp(this, 30)));
            netPill = net;
            net.setOnClickListener(v -> netClick());
            iconRow.addView(net, pillLp());

            final AppEntry own = topAppEntry();
            if (own != null) {
                Pill op = new Pill(this, own.label).small();
                op.rest(() -> glass(op, Ui.dp(this, 30)));
                op.setOnClickListener(v -> launch(own));
                LinearLayout.LayoutParams ol = pillLp();
                ol.leftMargin = Ui.dp(this, 14);
                iconRow.addView(op, ol);
            }

            Pill tvSettings = new Pill(this, T.t("Настройки ТВ")).small();
            tvSettings.rest(() -> glass(tvSettings, Ui.dp(this, 30)));
            tvSettings.setOnClickListener(v -> openSettings(Settings.ACTION_SETTINGS));
            tvSettings.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
            LinearLayout.LayoutParams pp = pillLp();
            pp.leftMargin = Ui.dp(this, 14);
            iconRow.addView(tvSettings, pp);
        }

        if (prefs.powerIcon() && prefs.barStyle() == Prefs.BAR_WORDS && !prefs.cleanBar()) {
            // 2.16: in «Текст» too (a tester: «кнопки питания нет, когда текст выбран»)
            final Pill pw = new Pill(this, T.t("Питание")).small();
            pw.rest(() -> glass(pw, Ui.dp(this, 30)));
            pw.setOnClickListener(v -> powerMenu());
            LinearLayout.LayoutParams wp = pillLp();
            wp.leftMargin = Ui.dp(this, 14);
            iconRow.addView(pw, wp);
        }
        if (prefs.powerIcon() && prefs.barStyle() == Prefs.BAR_ICONS) {
            // 1.73: in «Значки» too (Serg, TCL 55C745: the power button went away with them)
            TopIcon pw = new TopIcon(this, TopIcon.POWER, 0);
            pw.setBackground(glass(pw, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.01: the home's «Стекло» (Alexander)
            pw.setOnClickListener(v -> powerMenu());
            int is = Ui.dp(this, prefs.topBig() ? 46 : 38);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(is, is);
            wp.leftMargin = Ui.dp(this, 14);
            iconRow.addView(pw, wp);
        }

        if (prefs.cleanBar() || prefs.gearTop()) {
            GearButton gear = new GearButton(this, skin.accent);
            gear.setBackground(glass(gear, Ui.dp(this, 200))); // 2.20: a circle at any size (UMID: «более квадратные»); 2.16: the home's «Стекло» (a tester)
            int gs = Ui.dp(this, prefs.topBig() ? 46 : 38);
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(gs, gs);
            gp.leftMargin = Ui.dp(this, 14);
            wireGear(gear);
            iconRow.addView(gear, gp);
        }
        // 2.00: the words or icons have a line of their own at the very top, the clock, the date
        // and the weather under them: a weather line across the whole width no longer pushes them
        // off the screen, whatever its size (Alexander: «у кого-то 43 дюйма, у кого-то 85»)
        if (iconRow.getChildCount() == 0) return bar;
        // 2.20: «Рядом с часами» — the icons on the clock's line, as before 2.00 (UMID: «стали выше»)
        if (prefs.topLevel()) {
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.gravity = Gravity.TOP;
            rl.leftMargin = Ui.dp(this, 16);
            bar.addView(iconRow, rl);
            return bar;
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = Ui.dp(this, 6);
        ilp.topMargin = -Ui.dp(this, 12); // 2.01: closer to the screen's top (Alexander: «текст слишком низко»)
        col.addView(iconRow, ilp);
        col.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return col;
    }

    /** The gear: launcher settings; with «Только шестерёнка вверху» the TV's own settings, and
     *  holding OK on it opens the launcher's. */
    /** Mini top bar (0.68, the default): small white symbols in the screen's top-right corner on
     *  one shared glass panel (0.72, the project's icon pack: Wi-Fi, the VPN plate only while a
     *  VPN is on, Bluetooth, the TV's settings, the gear), memory as a word first. Fixed: stays
     *  when the page scrolls. The dock home has its own gear. */
    private void corner(Skin skin, boolean withGear) { corner(skin, withGear, false); }

    private static AppTile firstTile(View hs) {
        if (!(hs instanceof ViewGroup) || ((ViewGroup) hs).getChildCount() == 0) return null;
        View row = ((ViewGroup) hs).getChildAt(0);
        if (!(row instanceof ViewGroup) || ((ViewGroup) row).getChildCount() == 0) return null;
        View t = ((ViewGroup) row).getChildAt(0);
        return t instanceof AppTile ? (AppTile) t : null;
    }

    /** 1.61: every glass on the screen has the same corners (Sergey: «скругление разное»). */
    private float glassR() { return Ui.dp(this, 16); }

    /** The glass under a block: «Матовое» (1.54) over a photo shows that photo blurred; its piece
     *  of the photo follows the page as it scrolls. */
    /** 2.95: the glass under the clock is seen on any wallpaper: with the clear or the default thin
     *  glass it is a dark plate (FoxEye: «Стекло под часами только чуть сдвигает часы, ничего не меняет»). */
    private android.graphics.drawable.Drawable clockGlass(View host) {
        int sh = prefs.shelf();
        if (sh == Prefs.SHELF_CLEAR || (sh == Prefs.SHELF_GLASS && prefs.glassPct() < 0)) {
            return Ui.shelf(glassR(), Prefs.SHELF_DARK, 50);
        }
        return glass(host, glassR());
    }

    private android.graphics.drawable.Drawable glass(View host, float r) {
        android.graphics.drawable.Drawable plain = Ui.shelf(r, prefs.shelf(), prefs.glassPct());
        if (prefs.shelf() != Prefs.SHELF_FROST || prefs.homePhotos()) return plain;
        // 2.80: a look with a photograph covers the wallpaper, so the glass blurs the look's photo
        // (Sergey, 20.12.2026: «стекло матовое не делается на этих живых обоях»)
        final Fest look = prefs.fest();
        if (look != null && look.photo() != null) {
            android.graphics.Bitmap fw = festWall(look);
            android.util.DisplayMetrics fm = getResources().getDisplayMetrics();
            android.graphics.Bitmap fb = fw == null ? null : Frost.blurred(fw, fm.widthPixels, fm.heightPixels);
            if (fb == null) return plain;
            final Frost f = new Frost(host, fb, r, Math.round(Math.min(0.6f, look.photoDim() + 0.12f) * 255), plain);
            host.getViewTreeObserver().addOnScrollChangedListener(f::invalidateSelf);
            host.addOnLayoutChangeListener((v, l, t, r2, bb, ol, ot, or, ob) -> f.invalidateSelf());
            host.postDelayed(f::invalidateSelf, 700);
            return f;
        }
        if (liveWall != null) {
            // 1.67: over a video too (Sergey): its frames, read back now and then (TextureView only)
            if (!liveWall.frames()) return plain;
            final Frost v = Frost.overVideo(host, r, Math.round(prefs.wallDim() * 2.55f), plain);
            host.getViewTreeObserver().addOnScrollChangedListener(v::invalidateSelf);
            return v;
        }
        if (wallBitmap == null) return plain;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        android.graphics.Bitmap b = Frost.blurred(wallBitmap, dm.widthPixels, dm.heightPixels);
        if (b == null) return plain;
        final Frost f = new Frost(host, b, r, Math.round(prefs.wallDim() * 2.55f), plain);
        // 1.57: a background keeps its first drawing until the drawable itself says it changed
        // (Sergey: the top of the photo showed in the favourites' glass until he scrolled)
        host.getViewTreeObserver().addOnScrollChangedListener(f::invalidateSelf);
        host.addOnLayoutChangeListener((v, l, t, r2, bb, ol, ot, or, ob) -> f.invalidateSelf());
        host.postDelayed(f::invalidateSelf, 700);
        host.postDelayed(f::invalidateSelf, 1600);
        return f;
    }

    private String festWallId;
    private android.graphics.Bitmap festWallBmp;

    /** 2.80: the look's photo, small (it is only blurred), read once for a look. */
    private android.graphics.Bitmap festWall(Fest f) {
        if (f.id.equals(festWallId)) return festWallBmp;
        festWallId = f.id;
        festWallBmp = null;
        try {
            String file = f.photo();
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false;
            o.inSampleSize = 4;
            if (file.indexOf('.') < 0) {
                int id = getResources().getIdentifier(file, "drawable", getPackageName());
                if (id != 0) festWallBmp = android.graphics.BitmapFactory.decodeResource(getResources(), id, o);
            } else if (f.dir != null && !file.contains("/") && !file.contains("..")) {
                festWallBmp = android.graphics.BitmapFactory.decodeFile(new java.io.File(f.dir, file).getPath(), o);
            }
        } catch (Throwable t) {
            HomeKeyService.log("look " + f.id + ": its photo for the glass was not read: " + t);
        }
        return festWallBmp;
    }

    /** 1.52: the corner's top in «Плитки» = the page's top, level with the clock's glass (Sergey:
     *  «погода и часы всегда ниже верхних значков»); -1 elsewhere. */
    private int cornerTop = -1;
    /** The clock's glass in «Плитки» (1.57): the corner sits level with its middle. */
    private View clockGlassView;
    /** The «Плитки» top bar (1.63): kept clear of the corner icons on its right. */
    private View topBarView;

    /** [withMore]: «Все приложения» in the corner too (the dock without ⚙ and ⋯, 1.46). */
    private void corner(Skin skin, boolean withGear, boolean withMore) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        // 1.57: smaller (Sergey: «верхние кнопки сделать меньше»), 32 dp (was 36)
        final int h = Ui.dp(this, 28), gap = Ui.dp(this, 4), ph = Ui.dp(this, 7), pv = Ui.dp(this, 4); // 1.59: 28 dp
        // one glass under all of them, the same look as every other glass on the screen («Стекло»)
        row.setBackground(glass(row, glassR())); // 1.61: one rounding for every glass (Sergey)
        row.setPadding(ph, pv, ph, pv);
        final boolean clean = prefs.cleanBar();
        List<View> items = new ArrayList<>();
        if (prefs.memPill() && !clean) {
            // memory as an icon like the others (0.74: the words «ОЗУ 1,1 / 1,7 ГБ» stood out in
            // the panel); its numbers show beside it while it is selected; OK frees memory
            final TextView label = Ui.text(this, 14, 0xF2FFFFFF, "sans-serif-medium");
            label.setText(Memory.label(this));
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 2), 0);
            label.setVisibility(View.GONE);
            memPill = label;
            TopIcon usb = new TopIcon(this, TopIcon.USB, TopIcon.IDLE, true);
            usb.setOnClickListener(v -> openUsb());
            usb.setVisibility(usbIn() ? View.VISIBLE : View.GONE);
            usbIcon = usb;
            items.add(usb);
            TopIcon mem = new TopIcon(this, TopIcon.MEM, memStatus(), true);
            memIcon = mem;
            mem.hook = has -> label.setVisibility(prefs.memLabel() && (has || freeing) ? View.VISIBLE : View.GONE);
            mem.setOnClickListener(v -> freeMemory());
            items.add(label);
            items.add(mem);
        }
        if (!clean) {
            TopIcon net = new TopIcon(this, TopIcon.WIFI, 0, true);
            netMini = net;
            net.setOnClickListener(v -> openSettings(Settings.ACTION_WIFI_SETTINGS));
            items.add(net);
            TopIcon vpn = new TopIcon(this, TopIcon.VPN_PLATE, 0, true);
            vpnMini = vpn;
            vpn.setOnClickListener(v -> Vpn.open(this)); // the VPN app itself (0.78)
            // 1.41: a long OK picks which app it opens (TCL 50C655: it opened another VPN app)
            vpn.setOnLongClickListener(v -> { Vpn.choose(this, null); return true; });
            items.add(vpn);
            TopIcon own = topAppIcon(true);
            if (own != null) items.add(own);
        }
        int bts = prefs.btPill() && !clean ? Bt.state(this) : Bt.NONE;
        if (bts != Bt.NONE) {
            TopIcon bt = new TopIcon(this, bts == Bt.OFF ? TopIcon.BT_OFF : TopIcon.BT, btColour(bts), true);
            btIcon = bt;
            btShown = bts;
            bt.setOnClickListener(v -> bluetoothMenu());
            items.add(bt);
            if (prefs.btBattery()) {
                // 1.46: the remote's charge beside its icon (shown when a device tells it)
                TextView bl = Ui.text(this, 13, 0xF2FFFFFF, "sans-serif-medium");
                bl.setSingleLine(true);
                bl.setGravity(Gravity.CENTER_VERTICAL);
                bl.setPadding(0, 0, Ui.dp(this, 4), 0);
                btBatteryView = bl;
                showBattery();
                items.add(bl);
            }
        }
        if (!clean) {
            TopIcon tv = new TopIcon(this, TopIcon.TV, 0, true);
            tv.setOnClickListener(v -> openSettings(Settings.ACTION_SETTINGS));
            tv.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
            items.add(tv);
        }
        if (prefs.powerIcon()) {
            // 1.42: the TV's own power menu (switch off, restart) through the Home-key service
            TopIcon pw = new TopIcon(this, TopIcon.POWER, 0, true);
            pw.setOnClickListener(v -> powerMenu());
            items.add(pw);
        }
        if (withMore) {
            TopIcon more = new TopIcon(this, Glyphs.MORE, 0, true);
            more.setOnClickListener(v -> { showGrid = true; build(); });
            items.add(more);
        }
        // 1.70: «Шестерёнка лаунчера вверху» off — in «Мини в углу» too (Alexander)
        if (withGear && (clean || prefs.gearTop())) {
            TopIcon gear = new TopIcon(this, TopIcon.GEAR, 0, true);
            wireGear(gear);
            items.add(gear);
        }
        if (items.isEmpty()) return;
        for (int i = 0; i < items.size(); i++) {
            View v = items.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    v instanceof TopIcon ? h : ViewGroup.LayoutParams.WRAP_CONTENT, h);
            if (i > 0) lp.leftMargin = gap;
            row.addView(v, lp);
        }
        if (netMini != null) miniNet(netMini);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        clp.topMargin = cornerTop >= 0 ? cornerTop : Math.max(Ui.dp(this, 12), Math.round(dm.heightPixels * 0.028f));
        clp.rightMargin = Math.max(Ui.dp(this, 16), Math.round(dm.widthPixels * 0.02f));
        row.setTranslationZ(Ui.dp(this, 30)); // over the page that scrolls under it
        // 1.59: no shadow from that lift — the corner's glass looked unlike the clock's (Sergey)
        row.setOutlineProvider(null);
        // (1.57 centred it on the clock's glass; 1.58 back to level with its top — Roman: lower, it
        // covered the favourites on the second screen.) 1.60: centred on a ONE-LINE clock's glass
        // only, a few dp at most (Sergey: «из-за этого она ниже»)
        // 1.63: the top bar ends where the corner begins (Roman: «ОЗУ 1,2 / 1,7 ГБ» showed over the
        // one-line weather)
        final View bar = cornerTop >= 0 ? topBarView : null;
        if (bar != null) {
            row.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or, ob) -> v.post(() -> {
                // 2.89: measured from the edge of the room the bar is given, not from the bar's
                // own right side. That side grows with this very padding when the bar is squeezed
                // (FitRow lays it out at its natural width), so every change of the corner (the
                // memory pill's words on «Освободить») added more padding and the clock, date and
                // weather came out smaller each time (Alexey Boyko, Haier FF Pro)
                View parent = bar.getParent() instanceof View ? (View) bar.getParent() : null;
                if (parent == null) return;
                int[] a = new int[2], c = new int[2];
                v.getLocationOnScreen(a);
                parent.getLocationOnScreen(c);
                int rm = bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? ((ViewGroup.MarginLayoutParams) bar.getLayoutParams()).rightMargin : 0;
                int need = Math.max(0, c[0] + parent.getWidth() - parent.getPaddingRight() - rm - a[0] + Ui.dp(this, 12));
                if (Math.abs(bar.getPaddingRight() - need) > 2) {
                    bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), need, bar.getPaddingBottom());
                }
            }));
        }
        final View align = cornerTop >= 0 && prefs.oneLine() ? clockGlassView : null;
        if (align != null) {
            // 2.64: the one-line clock's glass exactly as tall as the corner's. With the same rounding
            // a taller glass is another shape: about 41 dp against 36 on Sergey's photo («стекло под
            // погодой другой формы», asked three times since 2.60; roomier since 2.15). Not thinner
            // than 4 dp around the line, so the picked weather's plate keeps inside.
            final int minPad = Ui.dp(this, 4);
            align.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or, ob) -> {
                int rh = row.getHeight();
                if (rh > 0) {
                    int content = v.getHeight() - v.getPaddingTop() - v.getPaddingBottom();
                    final int top = Math.max(minPad, (rh - content) / 2), bottom = Math.max(minPad, rh - content - top);
                    if (top != v.getPaddingTop() || bottom != v.getPaddingBottom()) {
                        v.post(() -> v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), bottom));
                        return;
                    }
                }
                row.setTranslationY(Math.max(0, Math.min(Ui.dp(this, 10), (v.getHeight() - row.getHeight()) / 2)));
            });
            row.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or, ob) -> {
                if (b - t != ob - ot) align.requestLayout();
            });
        }
        root.addView(row, clp);
    }

    /** The mini network icon: Wi-Fi or Ethernet, orange without internet; the VPN plate beside
     *  it only while a VPN is on. */
    private void miniNet(TopIcon t) {
        int[] s = netState();
        int glyph = s[2] == NET_OFF ? TopIcon.OFFLINE : s[4] == 2 ? TopIcon.ETHERNET : TopIcon.WIFI;
        int st = s[2] == NET_OFF ? TopIcon.OFF : s[2] == NET_NO_INTERNET ? TopIcon.BAD : TopIcon.OK;
        t.set(glyph, st);
        if (vpnMini != null) {
            int want = s[3] == 1 ? View.VISIBLE : View.GONE;
            vpnMini.set(TopIcon.VPN_PLATE, s[2] == NET_NO_INTERNET ? TopIcon.BAD : TopIcon.VPN_COLOR);
            if (vpnMini.getVisibility() != want) vpnMini.setVisibility(want);
        }
    }

    /** A word in the corner panel (memory): white, the pack's focus frame round it. */
    private TextView miniText(String s, int h) {
        final TextView t = Ui.text(this, 14, 0xF2FFFFFF, "sans-serif-medium");
        t.setText(s);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        t.setFocusable(true);
        t.setClickable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false);
        final android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setColor(0x21FFFFFF);
        ring.setCornerRadius(h * 0.31f);
        ring.setStroke(Math.max(2, Math.round(h * 0.035f)), 0xE6FFFFFF);
        t.setOnFocusChangeListener((v, has) -> t.setBackground(has ? ring : null));
        return t;
    }

    /** A dock button that is not an app: a grey square (or circle) with a glyph, exactly the
     *  size of the app icons beside it; its name shows under it on focus. */
    private AppTile dockButton(int glyph, String label, int size, Skin skin, int anim, int ringColor, boolean round) {
        AppTile t = new AppTile(this, AppEntry.special("tvcleanzer:dock" + glyph, label), size, size, skin, false, 12,
                1.12f, anim, ringColor);
        t.setArt(new Glyphs.Face(glyph, round), true);
        t.setRound(round);
        if (prefs.noLabels()) t.hideLabel();
        return t;
    }

    /** Glass under the big clock, date and weather (clock home): as wide as the longest line. */
    private void glassBehind(final LinearLayout mid, final boolean center, final int padH) {
        final View glass = new View(this);
        glass.setBackground(clockGlass(glass));
        root.addView(glass, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.START));
        final int gp = Ui.dp(this, 30);
        mid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float cw = 0;
            int top = Integer.MAX_VALUE, bottom = 0;
            for (int i = 0; i < mid.getChildCount(); i++) {
                View ch = mid.getChildAt(i);
                if (!(ch instanceof TextView) || ch.getVisibility() != View.VISIBLE) continue;
                TextView tv = (TextView) ch;
                if (tv.getLayout() == null || tv.getText().length() == 0) continue;
                cw = Math.max(cw, tv.getLayout().getLineWidth(0));
                top = Math.min(top, ch.getTop());
                bottom = Math.max(bottom, ch.getBottom());
            }
            if (cw <= 0) return;
            int w = Math.round(cw) + 2 * gp;
            int x = center ? l + (r - l - w) / 2 : l + padH - gp;
            int y = t + top - gp / 2, hh = bottom - top + gp;
            final FrameLayout.LayoutParams gl = (FrameLayout.LayoutParams) glass.getLayoutParams();
            if (gl.width == w && gl.height == hh && gl.leftMargin == Math.max(0, x) && gl.topMargin == Math.max(0, y)) return;
            gl.width = w;
            gl.height = hh;
            gl.leftMargin = Math.max(0, x);
            gl.topMargin = Math.max(0, y);
            glass.post(() -> glass.setLayoutParams(gl));
        });
    }

    private void wireGear(View gear) {
        if (prefs.cleanBar()) {
            // OK asks which settings: holding OK was the only way into the launcher's own ones,
            // and nobody knew it (a Yandex TV owner: «пропала шестерёнка», the gear always
            // opened the TV panel); long press stays as a shortcut
            gear.setOnClickListener(v -> Ui.menu(this, null,
                    new String[]{T.t("Настройки ТВ"), T.t("Настройки лаунчера")}, which -> {
                        if (which == 0) openSettings(Settings.ACTION_SETTINGS);
                        else startActivity(new Intent(this, SettingsActivity.class));
                    }));
            gear.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
        } else {
            gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        }
    }

    private View kidsBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, 15, prefs.skin().accent, "sans-serif-medium");
        t.setText(T.t("ДЕТСКИЙ РЕЖИМ"));
        t.setLetterSpacing(0.16f);
        left.addView(t);
        TextClock clock = new TextClock(this);
        String fmt = prefs.clock24() ? "HH:mm" : "h:mm";
        clock.setFormat24Hour(fmt);
        clock.setFormat12Hour(fmt);
        clock.setTextSize(64);
        clock.setTextColor(0xFFFFFFFF);
        clock.setTypeface(android.graphics.Typeface.create("sans-serif-thin", android.graphics.Typeface.NORMAL));
        left.addView(clock);
        bar.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Pill exit = new Pill(this, T.t("Выйти"));
        exit.setOnClickListener(v -> Pin.ask(this, T.t("PIN, чтобы выйти из детского режима"), pin -> {
            if (prefs.checkPin(pin)) prefs.setKids(false);
            else Toast.makeText(this, T.t("Неверный PIN"), Toast.LENGTH_SHORT).show();
        }));
        bar.addView(exit);
        return bar;
    }

    private Pill netPill;
    private TopIcon netIcon;
    /** 2.98: the separate VPN icon shown beside the network one in «Значки» (GONE when no VPN). */
    private TopIcon vpnIconBar;
    private int baseNetGlyph(int[] ns) {
        return ns[2] == NET_OFF ? TopIcon.OFFLINE : ns[4] == 2 ? TopIcon.ETHERNET : TopIcon.WIFI;
    }
    private int baseNetColour(int[] ns) { return ns[3] == 1 ? TopIcon.OK : ns[1]; }
    private int vpnBarColour(int[] ns) { return ns[2] == NET_NO_INTERNET ? TopIcon.BAD : TopIcon.VPN_COLOR; }
    private TextView memPill;
    private TopIcon netMini, vpnMini, memIcon, usbIcon;

    /** Orange when the TV is nearly out of memory. */
    private int memStatus() {
        try {
            long[] m = Memory.read(this);
            if (m[1] <= 0) return 0;
            long used = (m[1] - m[0]) * 100 / m[1];
            // green plenty, orange getting full, red nearly out (OK frees it)
            return used >= 90 ? TopIcon.OFF : used >= 75 ? TopIcon.BAD : TopIcon.OK;
        } catch (Throwable t) {
            return 0;
        }
    }
    private TextView greetView;
    /** 3.15: the line shows events only («Часы и док»), not the greeting. */
    private boolean greetEvents;

    /** Every pill of the top bar: one height (the gear's), centred on one line. */
    private LinearLayout.LayoutParams pillLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 36)); // 2.01: smaller (Alexander)
        // 1.98: «Текст» sits at the top of the bar, level with the top of the clock block, not in
        // its middle (a tester: «текст выше»)
        lp.gravity = prefs.barStyle() == Prefs.BAR_WORDS ? Gravity.TOP : Gravity.CENTER_VERTICAL;
        return lp;
    }

    /** Greeting, network and memory follow the clock: the TV sleeps for hours and wakes up
     *  to an old screen (owners saw «Добрый вечер» at night, «Нет сети» with Wi-Fi up). */
    private void refreshStatus() {
        if (greetView != null) {
            // 3.09: the look's own words stay (before, the first refresh put «Добрый вечер» over them)
            String g = greetEvents ? eventLine() : greetLine();
            g = g == null ? "" : g.toUpperCase();
            if (!g.contentEquals(greetView.getText())) greetView.setText(g);
            int vis = g.isEmpty() ? View.GONE : View.VISIBLE;
            if (greetView.getVisibility() != vis) greetView.setVisibility(vis);
        }
        if (netPill != null) {
            CharSequence n = networkLabel();
            int colour = netState()[1];
            if (!n.toString().equals(netPill.getText().toString()) || colour != netPillColour) netPill.setText(n);
            netPillColour = colour;
        }
        if (netIcon != null) {
            int[] ns = netState();
            netIcon.set(baseNetGlyph(ns), baseNetColour(ns));
            if (vpnIconBar != null) {
                vpnIconBar.setVisibility(ns[3] == 1 ? View.VISIBLE : View.GONE);
                if (ns[3] == 1) vpnIconBar.set(TopIcon.VPN_PLATE, vpnBarColour(ns));
            }
        }
        if (netMini != null) miniNet(netMini);
        if (memPill != null && !freeing) memPill.setText(Memory.label(this));
        if (memIcon != null) memIcon.set(TopIcon.MEM, memStatus());
        if (usbIcon != null) {
            int want = usbIn() ? View.VISIBLE : View.GONE;
            if (usbIcon.getVisibility() != want) usbIcon.setVisibility(want);
        }
        if (btPill != null || btIcon != null) {
            int st = Bt.state(this);
            if (btPill != null) {
                CharSequence l = btLabel(st);
                if (st != btShown || !l.toString().equals(btPill.getText().toString())) btPill.setText(l);
            }
            if (btIcon != null) btIcon.set(st == Bt.OFF ? TopIcon.BT_OFF : TopIcon.BT, btColour(st));
            btShown = st;
        }
        showBattery();
    }

    // ── 1.46 «Дополнительно» ──
    private TextView btBatteryView;
    private int fxShown;

    /** What «Погода на обоях» draws now (NONE: off, no fresh weather, animations off). */
    private int fxKindFor() {
        return prefs.weatherFx() && prefs.anim() != Prefs.ANIM_OFF && Weather.line(prefs) != null
                ? WeatherFx.kind(prefs.weatherCode()) : WeatherFx.NONE;
    }
    private WeatherFx weatherFx;
    private FestView festBack, festFront;
    private FestVideo festFilm;
    /** The look the last build drew ("" — none): midnight may change it. */
    private String festShown = "";

    /** What the look on screen depends on; a change redraws the home. 2.96: «Только украшения» too. */
    private String festSay(Fest fest) {
        if (fest != null) return fest.id + "|" + prefs.festKey();
        if (!prefs.festDecor()) return "";
        Fest d = Fest.active(this, Fest.AUTO);
        return d == null ? "decor:none" : "decor:" + d.id + "|" + prefs.festKey();
    }
    private NowPlaying nowPlaying;

    /** «80%» beside the Bluetooth icon, orange at 20 % and below; hidden when nothing tells. */
    private void showBattery() {
        TextView v = btBatteryView;
        if (v == null) return;
        int l = Bt.battery(this);
        // 1.48: Android 7–8.0 has no getBatteryLevel: the remote's own battery service, now and then
        // 1.54: every Android version. 2.04: even when Android tells a figure — the remote's own
        // service is asked now and then and wins (Android said 99 %, the TV 63 %, Роман)
        Bt.refreshLegacy(this, this::showBattery);
        v.setVisibility(l < 0 ? View.GONE : View.VISIBLE);
        if (l >= 0) {
            v.setText(l + "%");
            v.setTextColor(l <= 20 ? 0xFFFB923C : 0xF2FFFFFF);
        }
    }

    /** The «Сейчас играет» card in the top right corner, under the icons; above every layout. */
    // ── 2.08: «Время намаза» beside the big clock ──

    private View prayerCard, prayerAnchor;
    private FrameLayout npSlot;
    private final Runnable prayerTick = new Runnable() {
        @Override public void run() { placePrayer(); }
    };

    /** The column of the day's prayers («Часы и док»), or one line with the next one (other looks),
     *  at the top right; drawn again every half minute while the home screen is in front. */
    private void placePrayer() {
        main.removeCallbacks(prayerTick);
        if (prayerCard != null) { frame.removeView(prayerCard); prayerCard = null; }
        if (!prefs.prayerOn() || prefs.kids()) return;
        Calendar day = Calendar.getInstance();
        Skin skin = prefs.skin();
        long now = System.currentTimeMillis();
        long[] next = Prayer.next(prefs, now, false);
        int nowMin = day.get(Calendar.HOUR_OF_DAY) * 60 + day.get(Calendar.MINUTE);
        // 2.11: after Isha the column shows tomorrow, with Fajr picked (a tester: at night only the
        // last line had any colour)
        if (next != null) {
            Calendar a = Calendar.getInstance();
            a.setTimeInMillis(next[1]);
            if (a.get(Calendar.DAY_OF_YEAR) != day.get(Calendar.DAY_OF_YEAR)) {
                day = a;
                nowMin = -1;
            }
        }
        int[] t = Prayer.today(prefs, day);
        boolean full = prefs.style() == Prefs.STYLE_CLOCK;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, full ? 16 : 12);
        box.setPadding(pad, Ui.dp(this, full ? 10 : 8), pad, Ui.dp(this, full ? 10 : 8));
        float r = Ui.dp(this, full ? 20 : 18);
        // 2.10: the owner picks the ground so the words read on any photo (Andrey)
        // 2.11: a scale of darkness (a tester: «чёрный фон немножко регулировать шкалой»)
        int bgLevel = prefs.prayerBg();
        if (bgLevel == 0) box.setBackground(glass(box, r));
        else box.setBackground(Ui.round(new int[]{0, 0x33, 0x66, 0x99, 0xCC, 0xF2}[bgLevel] << 24, r));
        if (t == null) {
            TextView no = Ui.text(this, 14, 0xE6FFFFFF, "sans-serif-medium");
            no.setText(T.t("Время намаза: укажите город для погоды"));
            box.addView(no);
        } else if (!full) {
            TextView one = Ui.text(this, 16, 0xF2FFFFFF, "sans-serif-medium");
            if (next != null) {
                Calendar a = Calendar.getInstance();
                a.setTimeInMillis(next[1]);
                one.setText(Prayer.name((int) next[0]) + " " + Prayer.hm(a.get(Calendar.HOUR_OF_DAY) * 60 + a.get(Calendar.MINUTE))
                        + " · " + Prayer.inTime(next[1] - now));
            }
            box.addView(one);
        } else {
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = Ui.text(this, 16, skin.accent, "sans-serif-medium"); // 2.11: in the theme's colour
            title.setText(T.t("Время намаза"));
            head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView city = Ui.text(this, 12, 0xB3FFFFFF, "sans-serif");
            city.setText(prefs.cityName());
            city.setPadding(Ui.dp(this, 10), 0, 0, 0);
            head.addView(city);
            box.addView(head);
            TextView hij = Ui.text(this, 12, 0xB3FFFFFF, "sans-serif");
            hij.setText(Prayer.hijri(day));
            hij.setPadding(0, Ui.dp(this, 1), 0, Ui.dp(this, 5));
            box.addView(hij);
            int nextIdx = -1;
            if (next != null) {
                Calendar a = Calendar.getInstance();
                a.setTimeInMillis(next[1]);
                if (a.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)) nextIdx = (int) next[0];
            }
            for (int i = 0; i < 6; i++) {
                if (i == Prayer.SUNRISE && !prefs.prayerSunrise()) continue;
                if (t[i] < 0) continue;
                boolean isNext = i == nextIdx, past = t[i] <= nowMin && !isNext;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
                int ink = isNext ? Ui.ink(skin.accent) : 0xFFFFFFFF;
                int timeInk = isNext ? ink : skin.accent; // 2.11: the times in the theme's colour too
                if (isNext) row.setBackground(Ui.round(skin.accent, Ui.dp(this, 10)));
                TextView n = Ui.text(this, 15, ink, isNext ? "sans-serif-medium" : "sans-serif");
                n.setText(Prayer.name(i));
                TextView v = Ui.text(this, 16, timeInk, "sans-serif-medium");
                v.setText(Prayer.hm(t[i]));
                v.setPadding(Ui.dp(this, 18), 0, 0, 0);
                row.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(v);
                if (past) row.setAlpha(0.5f);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rl.topMargin = Ui.dp(this, 1);
                box.addView(row, rl);
            }
            if (next != null) {
                TextView foot = Ui.text(this, 14, skin.accent, "sans-serif-medium");
                foot.setText(Prayer.name((int) next[0]) + " " + Prayer.inTime(next[1] - now));
                foot.setPadding(Ui.dp(this, 4), Ui.dp(this, 5), 0, 0);
                box.addView(foot);
            }
        }
        // 2.11: readable on any photo — a soft shadow under every line (a tester: «чтобы видно было хорошо текст»)
        shadowAll(box);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                full ? Math.round(Math.min(dm.widthPixels * 0.24f, Ui.dp(this, 300))) : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.topMargin = Math.max(Ui.dp(this, 12), Math.round(dm.heightPixels * 0.028f)) + Ui.dp(this, 50)
                + (nowPlaying != null && nowPlaying.getParent() == frame && nowPlaying.getVisibility() == View.VISIBLE ? Ui.dp(this, 96) : 0);
        // 2.10: tighter; 2.11: only below «Сейчас играет» while it is shown (it is hidden when nothing plays)
        lp.rightMargin = Math.max(Ui.dp(this, 16), Math.round(dm.widthPixels * 0.02f));
        box.setTranslationZ(Ui.dp(this, 30));
        // 2.11: larger for big TVs, and a nudge up or down (the same tester: «побольше» and «двигать
        // вверх-вниз, смотря какой телевизор»); grown from its top right corner, so it stays in place
        final float scale = new float[]{0.8f, 1f, 1.2f, 1.4f, 1.6f}[prefs.prayerSize()];
        if (scale != 1f) {
            box.setPivotY(0);
            box.addOnLayoutChangeListener((v, l, tp, rt, b, ol, ot, orr, ob) -> v.setPivotX(v.getWidth()));
            box.setScaleX(scale);
            box.setScaleY(scale);
        }
        final int shift = prefs.prayerShift() * Ui.dp(this, 16);
        lp.topMargin = Math.max(0, lp.topMargin + shift);
        frame.addView(box, lp);
        prayerCard = box;
        // 2.11: level with the big clock (a tester: «колонку поднять на уровне часов — шикарно на любом телевизоре»)
        final View anchor = full ? prayerAnchor : null;
        final int minTop = lp.topMargin;
        if (anchor != null) box.post(() -> {
            if (prayerCard != box || anchor.getParent() == null || anchor.getHeight() == 0) return;
            int[] a = new int[2], f = new int[2];
            anchor.getLocationInWindow(a);
            frame.getLocationInWindow(f);
            int top = a[1] - f[1] + Math.round(anchor.getHeight() * 0.08f);
            int want = nowPlaying != null && nowPlaying.getParent() == frame && nowPlaying.getVisibility() == View.VISIBLE ? minTop
                    : Math.max(0, Math.max(Math.max(Ui.dp(this, 12), Math.round(dm.heightPixels * 0.028f)) + Ui.dp(this, 44), top) + shift);
            if (want != lp.topMargin) {
                lp.topMargin = want;
                box.setLayoutParams(lp);
            }
        });
        if (resumed) main.postDelayed(prayerTick, 30_000);
    }

    // ── 3.19: «Гороскоп»: a card at one of nine places, OK opens it on the whole screen ──

    private FrameLayout horoCard;
    private int horoTurn;
    private boolean horoLoading, horoScroll;
    private float horoY; // where the card stands with the home scrolled to the top
    private final Runnable horoTick = () -> { horoTurn++; placeHoro(); };

    private void placeHoro() {
        main.removeCallbacks(horoTick);
        Horoscope.Day day = Horoscope.shown(prefs) && !showGrid ? Horoscope.today(this) : null;
        if (Horoscope.shown(prefs) && day == null && !horoLoading && Horoscope.due(this)) {
            horoLoading = true;
            io.execute(() -> {
                final boolean ok = Horoscope.refresh(this);
                main.post(() -> { horoLoading = false; if (ok) placeHoro(); });
            });
        }
        if (resumed && Horoscope.shown(prefs)) main.postDelayed(horoTick, 20_000);
        if (day == null) {
            if (horoCard != null) {
                boolean had = horoCard.isFocused();
                frame.removeView(horoCard);
                horoCard = null;
                if (had) root.requestFocus();
            }
            return;
        }
        if (horoCard == null) {
            horoCard = new FrameLayout(this);
            final FrameLayout card = horoCard;
            card.setFocusable(true);
            card.setClickable(true);
            card.setTranslationZ(Ui.dp(this, 29));
            card.setOnFocusChangeListener((v, has) ->
                    card.setForeground(has ? Ui.ring(Ui.sel(this), Ui.dp(this, 2), Ui.dp(this, 20)) : null));
            frame.addView(card);
        }
        Skin skin = prefs.skin();
        List<String> signs = prefs.horoSigns(), topics = day.pick(prefs.horoTopics());
        int size = prefs.horoSize();
        // the short looks have one topic at a time: they take turns too
        int k = horoTurn % (signs.size() * (size == 2 ? 1 : topics.size()));
        final String sign = signs.get(k % signs.size()), topic = topics.get(size == 2 ? 0 : k / signs.size());
        int si = Horoscope.signIndex(sign);
        String name = Horoscope.SIGN_NAMES[si];
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;

        LinearLayout box = new LinearLayout(this);
        Horoscope.Glyph g = new Horoscope.Glyph(this, skin.accent);
        g.sign(si);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        if (size == 2) {
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(Ui.dp(this, 18), Ui.dp(this, 15), Ui.dp(this, 18), Ui.dp(this, 14));
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(g, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
            words.setPadding(Ui.dp(this, 12), 0, 0, 0);
            words.addView(horoText(name, 22, 0xFFFFFFFF, "sans-serif-medium", 1));
            words.addView(horoText("Сегодня, " + new java.text.SimpleDateFormat("d MMMM", new java.util.Locale("ru")).format(new java.util.Date()),
                    13, 0xCCFFFFFF, "sans-serif", 1));
            head.addView(words);
            box.addView(head);
            // as many lines as the screen has room for; the rest is a press of OK away
            int lines = new int[]{9, 6, 4, 3}[Math.min(topics.size(), 4) - 1];
            for (String t : topics) {
                TextView h = horoText(day.name(t), 13, skin.accent, "sans-serif-medium", 1);
                h.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 2));
                box.addView(h);
                box.addView(horoText(day.text(t, sign), 15, 0xFFFFFFFF, "sans-serif", lines));
            }
            if (!day.by().isEmpty()) {
                TextView by = horoText(day.by(), 12, 0xB3FFFFFF, "sans-serif", 1);
                by.setPadding(0, Ui.dp(this, 9), 0, 0);
                box.addView(by);
            }
        } else {
            boolean one = size == 0;
            box.setGravity(one ? Gravity.CENTER_VERTICAL : Gravity.TOP);
            box.setPadding(Ui.dp(this, 14), Ui.dp(this, one ? 8 : 11), Ui.dp(this, 16), Ui.dp(this, one ? 8 : 11));
            box.addView(g, new LinearLayout.LayoutParams(Ui.dp(this, one ? 20 : 28), Ui.dp(this, one ? 20 : 28)));
            words.setPadding(Ui.dp(this, 10), 0, 0, 0);
            String title = name + " · " + day.name(topic);
            if (one) {
                words.setOrientation(LinearLayout.HORIZONTAL);
                TextView h = horoText(title, 14, 0xFFFFFFFF, "sans-serif-medium", 1);
                h.setPadding(0, 0, Ui.dp(this, 10), 0);
                words.addView(h);
            } else words.addView(horoText(title, 15, 0xFFFFFFFF, "sans-serif-medium", 1));
            TextView t = horoText(day.text(topic, sign), 14, 0xE6FFFFFF, "sans-serif", one ? 1 : 3);
            if (one) words.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            else words.addView(t);
            box.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        shadowAll(box);
        float r = Ui.dp(this, 20);
        int bg = prefs.horoBg();
        horoCard.setBackground(bg == 0 ? glass(horoCard, r) : Ui.round(new int[]{0, 0x33, 0x66, 0x99, 0xCC, 0xF2}[bg] << 24, r));
        horoCard.removeAllViews();
        horoCard.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        horoCard.setContentDescription("Гороскоп: " + name);
        horoCard.setOnClickListener(v -> startActivity(new Intent(this, HoroActivity.class).putExtra("sign", sign).putExtra("topic", topic)));

        int place = prefs.horoPlace(), col = place % 3, row = place / 3;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(sw * new float[]{0.46f, 0.30f, 0.34f}[size]),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (col == 0 ? Gravity.LEFT : col == 1 ? Gravity.CENTER_HORIZONTAL : Gravity.RIGHT)
                        | (row == 0 ? Gravity.TOP : row == 1 ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM));
        int side = Math.max(Ui.dp(this, 16), Math.round(sw * 0.02f)), edge = Math.max(Ui.dp(this, 12), Math.round(sh * 0.028f));
        lp.leftMargin = lp.rightMargin = side;
        lp.bottomMargin = edge;
        boolean playing = nowPlaying != null && nowPlaying.getParent() == frame && nowPlaying.getVisibility() == View.VISIBLE;
        lp.topMargin = row == 0 ? edge + Ui.dp(this, 50) + (col == 2 && playing ? Ui.dp(this, 96) : 0) : edge;
        horoCard.setLayoutParams(lp);
        final FrameLayout card = horoCard;
        card.setTranslationX(prefs.horoDx() * Ui.dp(this, 16));
        horoY = prefs.horoDy() * Ui.dp(this, 16);
        horoScrolled();
        // the prayer times stand at the top right too: under them, not over
        if (place == 2 && prayerCard != null) card.post(() -> {
            if (card != horoCard || prayerCard == null) return;
            float end = prayerCard.getTop() + prayerCard.getHeight() * prayerCard.getScaleY() + Ui.dp(this, 10);
            if (card.getTop() < end) { horoY += end - card.getTop(); horoScrolled(); }
        });
        if (!horoScroll) {
            horoScroll = true;
            frame.getViewTreeObserver().addOnScrollChangedListener(this::horoScrolled);
        }
    }

    /** The card goes up with the tiles, or it would lie over them. */
    private void horoScrolled() {
        if (horoCard == null) return;
        boolean tiles = scroll != null && scroll.getParent() == root;
        float y = horoY - (tiles ? scroll.getScrollY() : 0);
        if (horoCard.getTranslationY() != y) horoCard.setTranslationY(y);
    }

    private TextView horoText(String s, float sp, int color, String family, int lines) {
        TextView t = Ui.text(this, sp, color, family);
        if (lines > 1) {
            t.setSingleLine(false);
            t.setMaxLines(lines);
            t.setLineSpacing(0, 1.18f);
        }
        t.setText(s);
        return t;
    }

    private void shadowAll(View v) {
        if (v instanceof TextView) ((TextView) v).setShadowLayer(Ui.dp(this, 4), 0, Ui.dp(this, 1), 0xCC000000);
        else if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) shadowAll(((ViewGroup) v).getChildAt(i));
    }

    private void placeNowPlaying() {
        boolean want = prefs.nowPlaying() && !prefs.kids();
        if (!want) {
            if (nowPlaying != null) {
                nowPlaying.pause();
                frame.removeView(nowPlaying);
                nowPlaying = null;
            }
            return;
        }
        if (nowPlaying == null) nowPlaying = new NowPlaying(this);
        // 2.12: in the tiles page when it has a place for it, else at the top right as before
        ViewGroup home = npSlot != null ? npSlot : frame;
        if (nowPlaying.getParent() != home) {
            if (nowPlaying.getParent() != null) ((ViewGroup) nowPlaying.getParent()).removeView(nowPlaying);
            if (npSlot != null) {
                nowPlaying.setTranslationZ(0);
                npSlot.addView(nowPlaying, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
                lp.topMargin = Math.max(Ui.dp(this, 12), Math.round(dm.heightPixels * 0.028f)) + Ui.dp(this, 58);
                lp.rightMargin = Math.max(Ui.dp(this, 16), Math.round(dm.widthPixels * 0.02f));
                nowPlaying.setTranslationZ(Ui.dp(this, 31));
                frame.addView(nowPlaying, lp);
            }
        }
        // 2.12: the home's glass, like the favourites and the corner (a tester: «отличается от всего»)
        nowPlaying.setBackground(glass(nowPlaying, glassR()));
        if (resumed) nowPlaying.resume();
    }
    private boolean freeing;

    // ── Bluetooth pill / icon (0.63) ──
    private Pill btPill;
    private TopIcon btIcon;
    private int btShown;
    private android.content.BroadcastReceiver btReceiver;

    /** Blue: something is connected; white: on; grey: off. */
    private static int btColour(int st) {
        return st == Bt.CONNECTED ? TopIcon.VPN_COLOR : st == Bt.OFF ? TopIcon.IDLE : 0;
    }

    private CharSequence btLabel(int st) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("\u25CF  ");
        int c = btColour(st);
        sb.setSpan(new android.text.style.ForegroundColorSpan(c == 0 ? 0xFFFFFFFF : c), 0, 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb.append(Bt.label(this, st));
    }

    /** Turned on or off, a device connected or gone: the pill follows at once. */
    private void watchBluetooth() {
        if (btReceiver != null || Bt.adapter(this) == null) return;
        btReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, Intent i) {
                main.removeCallbacks(netRefresh);
                main.postDelayed(netRefresh, 700);
            }
        };
        IntentFilter f = new IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, f, android.content.Context.RECEIVER_EXPORTED);
            else registerReceiver(btReceiver, f);
        } catch (Throwable t) {
            btReceiver = null;
        }
    }

    /** OK on the pill: switch it, or open the TV's Bluetooth settings (pair a device). */
    private void bluetoothMenu() {
        final boolean on = Bt.state(this) != Bt.OFF;
        java.util.List<String> names = Bt.withBattery(this); // 1.46: «Пульт · 80%» where it tells
        // 2.53: each device on its own line at the top of the menu. In the title they were cut
        // after the first one («Bluetooth: Пульт · 8…»), so the remote's and the headphones'
        // percent were gone (Павел, a review: «раньше видел заряд, сейчас просто меню»).
        final int devs = names.size();
        // 2.87: a pairing screen of its own where the TV has one (MECOOL KM6, Android 10: its «Пульты и
        // аксессуары» is only a page inside the settings, no screen of its own to open — Sergey)
        final Intent pair = on ? pairScreen() : null;
        // 3.26: switching off is last, and always asked about. It was the first line, and without a
        // question when the remote was not seen as connected (Кирилл: Bluetooth off, the remote dead,
        // a restart does not bring it back)
        final java.util.List<String> acts = new java.util.ArrayList<>();
        if (!on) acts.add(T.t("Включить Bluetooth"));
        acts.add(T.t("Настройки Bluetooth"));
        if (pair != null) acts.add(T.t("Подключить пульт или наушники"));
        if (on) acts.add(T.t("Скрыть телевизор от чужих устройств"));
        if (on) acts.add(T.t("Выключить Bluetooth"));
        String[] items = new String[devs + acts.size()];
        for (int i = 0; i < devs; i++) items[i] = "• " + names.get(i);
        for (int i = 0; i < acts.size(); i++) items[devs + i] = acts.get(i);
        Ui.menu(this, "Bluetooth", items, picked -> {
                    if (picked < devs) { // a device line: its settings
                        openBluetoothSettings();
                        return;
                    }
                    String act = acts.get(picked - devs);
                    if (act.equals(T.t("Подключить пульт или наушники"))) {
                        try { startActivity(pair); HomeKeyService.log("bt: pairing screen"); }
                        catch (Throwable t) { openBluetoothSettings(); }
                    } else if (act.equals(T.t("Скрыть телевизор от чужих устройств"))) {
                        hideBluetooth(this);
                    } else if (act.equals(T.t("Настройки Bluetooth"))) {
                        openBluetoothSettings();
                    } else if (on) {
                        AlertDialog d = new AlertDialog.Builder(this, Ui.dlg(this))
                                .setTitle(T.t("Выключить Bluetooth?"))
                                .setMessage(T.t("Если пульт работает по Bluetooth, он перестанет отвечать. Включить обратно можно с телефона: TVCleanzer → «Очистка» → ⋮ → «Включить Bluetooth на ТВ»."))
                                .setPositiveButton(T.t("Выключить"), (d2, w2) -> { HomeKeyService.log("bt: switched off by the owner"); switchBluetooth(false); })
                                .setNegativeButton(T.t("Отмена"), null)
                                .show();
                        android.widget.Button no = d.getButton(AlertDialog.BUTTON_NEGATIVE);
                        if (no != null) no.requestFocus();
                    } else {
                        switchBluetooth(true);
                    }
                });
    }

    /** 2.87: the TV settings' own «add an accessory» screen (it searches for remotes, headphones, gamepads). */
    private Intent pairScreen() {
        for (String cmp : new String[]{"com.android.tv.settings/.accessories.AddAccessoryActivity",
                "com.google.android.tv.settings/.accessories.AddAccessoryActivity"}) {
            try {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(cmp);
                android.content.pm.ActivityInfo ai = getPackageManager().getActivityInfo(cn, 0);
                if (ai != null && ai.exported) return new Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /** 2.16: the TV's own «Пульты и аксессуары» first — on Android TV the phone's Bluetooth action
     *  lands on the settings' first page (a tester: «просто в настройки перекидывает»). */
    private void openBluetoothSettings() {
        // 2.18: started directly, no resolve check (Android 11+ hid the settings app from it, so
        // every candidate was skipped); then any «accessories» screen the settings app exports
        java.util.List<String> cands = new java.util.ArrayList<>(java.util.Arrays.asList(
                "com.android.tv.settings/.accessories.AccessoriesActivity",
                "com.android.tv.settings/.connectedaccessories.ConnectedAccessoriesActivity",
                "com.google.android.tv.settings/.accessories.AccessoriesActivity"));
        for (String pkg : new String[]{"com.android.tv.settings", "com.google.android.tv.settings"}) {
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES);
                if (pi.activities != null) for (android.content.pm.ActivityInfo ai : pi.activities) {
                    String n = ai.name, l = n.toLowerCase(java.util.Locale.US);
                    if (!ai.exported || !(l.contains("accessor") || l.contains("remote"))) continue;
                    // 2.86: the class's own name, not its package: every screen of the settings' «accessories»
                    // package matched by its path, and on MECOOL KM6 a device picker came first («Choose device»,
                    // Sergey's video: «не много не туда заходит»)
                    String own = l.substring(l.lastIndexOf('.') + 1);
                    if (own.contains("add") || own.contains("pair") || own.contains("rename") || own.contains("unpair")
                            || own.contains("detail") || own.contains("dialog") || own.contains("picker") || own.contains("choose")
                            || own.contains("scan") || own.contains("search") || own.contains("discover") || own.contains("select")) continue;
                    // 2.81: one accessory's own page — it wants to be told which one and closes at once
                    // without it (MECOOL KM6, Android 10: «в настройки блютуз не зайти», seven presses in the log)
                    if (l.endsWith(".bluetoothaccessoryactivity")) continue;
                    cands.add(pkg + "/" + n);
                }
            } catch (Throwable ignored) {}
        }
        btTry(cands, 0);
    }

    /** 2.81: a screen that started and closed by itself is not an opened one: a moment later the
     *  home screen is looked at, and if it is still in front the next screen is tried. */
    private void btTry(final java.util.List<String> cands, int from) {
        for (int i = from; i < cands.size(); i++) {
            String cmp = cands.get(i);
            try {
                startActivity(new Intent().setComponent(android.content.ComponentName.unflattenFromString(cmp))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("bt settings: " + cmp);
                final int next = i + 1;
                main.postDelayed(() -> {
                    if (!resumed || !hasWindowFocus() || isFinishing()) return; // it is on the screen
                    HomeKeyService.log("bt settings: " + cmp + " did not stay, the next one");
                    btTry(cands, next);
                }, 1200);
                return;
            } catch (Throwable ignored) {}
        }
        HomeKeyService.log("bt settings: no accessories screen, the Bluetooth action");
        openSettings(Settings.ACTION_BLUETOOTH_SETTINGS);
    }

    /** 1.99: shared with the settings panel. */
    static void hideBluetooth(android.app.Activity a) {
        if (Bt.hide(a)) {
            Toast.makeText(a, T.t("Телевизор спросит, можно ли показывать его 1 секунду: нажмите «Разрешить». Через секунду его перестанут видеть чужие телефоны и колонки."),
                    Toast.LENGTH_LONG).show();
        } else if (Bt.adapter(a) != null) {
            Toast.makeText(a, T.t("Разрешите доступ к устройствам рядом и нажмите ещё раз"), Toast.LENGTH_LONG).show();
        }
    }

    private void switchBluetooth(boolean on) {
        if (Bt.set(this, on)) {
            main.postDelayed(netRefresh, 1500);
            return;
        }
        // Android 13+: only the system switches it; turning on may still be asked for
        if (on) {
            try {
                startActivity(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE));
                main.postDelayed(netRefresh, 3000);
                return;
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, T.t("На этом телевизоре Bluetooth переключается в его настройках"), Toast.LENGTH_LONG).show();
        openSettings(Settings.ACTION_BLUETOOTH_SETTINGS);
    }

    // ── «Живые обои» (0.61+): a video view under [root] in [frame], kept across redraws ──
    private LiveWall liveWall;
    private final Runnable liveStop = () -> { if (!resumed && liveWall != null) liveWall.stop(); };
    /** The wallpaper revision whose video could not play here: the photo is shown instead. */
    private long liveFailedRev = -1;
    private long liveFailedAt;
    /** 3.30: how many times it was tried again since the home came up. */
    private int liveAgain;
    private final Runnable liveRetry = () -> {
        if (!resumed || liveFailedRev == -1) return;
        HomeKeyService.log("live wallpaper: failed, trying again (" + liveAgain + ")");
        liveFailedRev = -1;
        wallKey = "";
        build();
    };
    private long liveRev;

    private void showLiveWall(boolean on, long rev) {
        Frost.liveGone(); // the glasses of the last build are gone with it
        if (!on) {
            if (liveWall != null) {
                liveWall.stop();
                frame.removeView(liveWall);
                liveWall = null;
            }
            return;
        }
        if (liveWall == null) {
            liveWall = new LiveWall(this);
            liveWall.retry = () -> main.post(() -> { // 1.48: once more, through a SurfaceView
                showLiveWall(false, 0);
                build();
            });
            liveWall.listener = why -> main.post(() -> {
                liveFailedRev = prefs.wallpaperRev();
                liveFailedAt = android.os.SystemClock.uptimeMillis();
                // 3.30: the TV gives its decoder back some seconds after the channels: tried again while
                // we are on screen, not only on the next way home (hakxer, TCL 50C725, 4PDA)
                if (LiveWall.everPlayed && resumed && liveAgain < 3) {
                    liveAgain++;
                    main.postDelayed(liveRetry, liveAgain * 5000L);
                }
                wallKey = ""; // load the photo now
                build();
            });
            frame.addView(liveWall, 0, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            frame.setBackground(Ui.background(prefs.skin())); // until the first frame
            liveRev = rev;
        } else if (rev != liveRev) {
            liveRev = rev;
            liveWall.reload();
        }
        if (resumed) liveWall.play();
    }
    private int netPillColour;

    /** Network changes as they happen (Android 7+): VPN on/off and «no internet» send no
     *  CONNECTIVITY_CHANGE, the pill waited for the 10-second tick or showed old news. */
    private Object netCallback;
    private final Runnable netRefresh = this::refreshStatus;

    private void watchNetwork() {
        if (android.os.Build.VERSION.SDK_INT < 24) return;
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.ConnectivityManager.NetworkCallback cb = new android.net.ConnectivityManager.NetworkCallback() {
                private void later() {
                    main.removeCallbacks(netRefresh);
                    main.postDelayed(netRefresh, 700);
                }
                @Override public void onAvailable(android.net.Network n) { later(); }
                @Override public void onLost(android.net.Network n) { later(); }
                @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) { later(); }
            };
            cm.registerDefaultNetworkCallback(cb);
            netCallback = cb;
        } catch (Throwable ignored) {}
    }

    private void unwatchNetwork() {
        if (netCallback == null || android.os.Build.VERSION.SDK_INT < 24) return;
        try {
            ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE))
                    .unregisterNetworkCallback((android.net.ConnectivityManager.NetworkCallback) netCallback);
        } catch (Throwable ignored) {}
        netCallback = null;
    }

    /** RAM pill: closes background apps, then says how much came free. */
    private void freeMemory() {
        if (freeing) return;
        freeing = true;
        if (memPill != null) memPill.setText(T.t("Освобождаем память…"));
        io.execute(() -> {
            // 1.88: the list of «Запущенные» is emptied too, as «Закрыть все» there does. The apps
            // were closed, yet stayed in the list (an owner: «иконка очистки не очищает запущенное»)
            try {
                List<String> gone = new ArrayList<>();
                for (AppEntry a : RecentsActivity.recent(this)) gone.add(a.pkg);
                if (!gone.isEmpty()) RecentsActivity.markClosed(this, gone);
            } catch (Throwable ignored) {}
            final long mb = Memory.free(this);
            main.post(() -> {
                freeing = false;
                if (memPill != null) memPill.setText(Memory.label(this));
                Toast.makeText(this, RecentsActivity.cannotClose() ? RecentsActivity.a14()
                        : mb >= 10 ? T.f("Освобождено {0} МБ", String.valueOf(mb)) : T.t("Лишнего в памяти нет"),
                        RecentsActivity.cannotClose() ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            });
        });
    }

    private final Runnable memTick = new Runnable() {
        @Override public void run() {
            refreshStatus();
            if (resumed) main.postDelayed(this, 10 * 1000L);
        }
    };

    private final BroadcastReceiver mediaChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            main.postDelayed(HomeActivity.this::refreshStatus, 800);
        }
    };

    /** 2.99: a USB stick or card is mounted (not the TV's own memory). */
    private boolean usbIn() {
        for (String base : new String[]{"/storage", "/mnt/usb", "/mnt/media_rw"}) {
            java.io.File[] fs = new java.io.File(base).listFiles();
            if (fs == null) continue;
            for (java.io.File f : fs) {
                String n = f.getName();
                if (n.equals("emulated") || n.equals("self") || n.startsWith(".") || n.startsWith("sdcard")
                        || n.equals("legacy") || n.equals("obb") || !f.isDirectory()) continue;
                // the TV's own memory under another name (a link to emulated) is not a stick
                try { if (f.getCanonicalPath().contains("/emulated")) continue; } catch (Throwable ignored) {}
                return true;
            }
        }
        return false;
    }

    /** The TV's own file browser if there is one (Xiaomi's, Google's), else our photo picker over the stick. */
    private void openUsb() {
        android.content.pm.PackageManager pm = getPackageManager();
        for (String pkg : new String[]{"com.xiaomi.mitv.mediaexplorer", "com.mitv.mediaexplorer", "com.android.tv.mediaexplorer",
                "com.lonelycatgames.Xplore", "com.alphainventor.filemanager", "com.google.android.documentsui",
                "com.android.documentsui", "com.tcl.MultiScreenInteraction_TV", "com.cvte.tv.media"}) {
            try {
                Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (i == null) i = pm.getLaunchIntentForPackage(pkg);
                if (i != null) { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
            } catch (Throwable ignored) {}
        }
        try { startActivity(new Intent(this, FilesActivity.class)); } catch (Throwable ignored) {}
    }

    private final BroadcastReceiver netChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            main.postDelayed(() -> {
                refreshStatus();
                refreshWeather();
            }, 1500);
        }
    };

    private static boolean vpnOn(android.net.ConnectivityManager cm) {
        try {
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** What the network pill / icon shows: 0 no network, 1 network without internet, 2 online, 3 VPN. */
    static final int NET_OFF = 0, NET_NO_INTERNET = 1, NET_OK = 2, NET_VPN = 3;

    /** {glyph, colour, kind, vpn 0/1, link: 0 other, 1 Wi-Fi, 2 Ethernet} for the network icon and pill.
     *  One colour per state everywhere (owners asked to tell them apart at a glance, 0.61):
     *  green online, blue VPN, orange connected without internet, red no network. */
    private void netClick() {
        if (netState()[3] == 1) Vpn.open(this);
        else openSettings(Settings.ACTION_WIFI_SETTINGS);
    }

    @SuppressWarnings("deprecation")
    private int[] netState() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) return new int[]{TopIcon.OFFLINE, TopIcon.OFF, NET_OFF, 0, 0};
            boolean vpn = vpnOn(cm) || ni.getType() == android.net.ConnectivityManager.TYPE_VPN;
            int link = linkOf(cm, ni);
            boolean online = true;
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                online = nc == null || nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            }
            if (vpn) {
                return new int[]{TopIcon.VPN, online ? TopIcon.VPN_COLOR : TopIcon.BAD,
                        online ? NET_VPN : NET_NO_INTERNET, 1, link};
            }
            int glyph = link == 2 ? TopIcon.ETHERNET : TopIcon.WIFI;
            return new int[]{glyph, online ? TopIcon.OK : TopIcon.BAD, online ? NET_OK : NET_NO_INTERNET, 0, link};
        } catch (Throwable t) {
            return new int[]{TopIcon.WIFI, 0, NET_OK, 0, 1};
        }
    }

    /** Wi-Fi or Ethernet under the active network (with a VPN on, the active one is the VPN). */
    @SuppressWarnings("deprecation")
    private static int linkOf(android.net.ConnectivityManager cm, android.net.NetworkInfo ni) {
        if (ni.getType() == android.net.ConnectivityManager.TYPE_ETHERNET) return 2;
        if (ni.getType() == android.net.ConnectivityManager.TYPE_WIFI) return 1;
        try {
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) return 2;
                if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return 1;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    /** The network pill's text: a dot in the state colour, the link, «нет интернета» when it
     *  has none, and the «🔒 VPN» badge. */
    private CharSequence networkLabel() {
        try {
            int[] s = netState();
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("\u25CF  ");
            sb.setSpan(new android.text.style.ForegroundColorSpan(s[1] == 0 ? TopIcon.OK : s[1]), 0, 1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (s[2] == NET_OFF) return sb.append(T.t("Нет сети"));
            sb.append(s[4] == 2 ? "Ethernet" : s[4] == 1 ? "Wi-Fi" : T.t("В сети"));
            if (s[2] == NET_NO_INTERNET) sb.append(" \u00B7 ").append(T.t("нет интернета"));
            if (s[3] == 1) {
                int at = sb.length();
                sb.append('\uFFFC');
                sb.setSpan(new VpnBadge(getResources().getDisplayMetrics().density), at, at + 1,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return sb;
        } catch (Throwable t) {
            return T.t("Сеть");
        }
    }

    /** Blue capsule with a padlock and «VPN» (the VPN colour everywhere), drawn inside the network pill's text. */
    static final class VpnBadge extends android.text.style.ReplacementSpan {
        private final float dp;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        VpnBadge(float density) { dp = density; }

        private void prep(android.graphics.Paint base) {
            p.set(base);
            p.setTextSize(base.getTextSize() * 0.7f);
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        }
        private float lockW() { return p.getTextSize() * 0.62f; }
        private float boxW() { return 7 * dp + lockW() + 4 * dp + p.measureText("VPN") + 8 * dp; }

        @Override public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end,
                                     android.graphics.Paint.FontMetricsInt fm) {
            prep(paint);
            return Math.round(9 * dp + boxW());
        }

        @Override public void draw(android.graphics.Canvas c, CharSequence text, int start, int end,
                                   float x, int top, int y, int bottom, android.graphics.Paint paint) {
            prep(paint);
            float h = p.getTextSize() * 1.55f;
            float cy = y + (paint.ascent() + paint.descent()) / 2f;
            float l = x + 9 * dp, w = boxW();
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(TopIcon.VPN_COLOR);
            c.drawRoundRect(new android.graphics.RectF(l, cy - h / 2, l + w, cy + h / 2), h / 2, h / 2, p);
            // padlock: shackle arc + body
            float lw = lockW(), lx = l + 7 * dp;
            float bodyH = lw * 0.72f, bodyTop = cy - bodyH * 0.25f;
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(new android.graphics.RectF(lx, bodyTop, lx + lw, bodyTop + bodyH), lw * 0.15f, lw * 0.15f, p);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, lw * 0.14f));
            float sr = lw * 0.3f, scx = lx + lw / 2;
            c.drawArc(new android.graphics.RectF(scx - sr, bodyTop - sr * 1.6f, scx + sr, bodyTop + sr * 0.4f), 180, 180, false, p);
            c.drawLine(scx - sr, bodyTop - sr * 0.6f, scx - sr, bodyTop, p);
            c.drawLine(scx + sr, bodyTop - sr * 0.6f, scx + sr, bodyTop, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            c.drawText("VPN", lx + lw + 4 * dp, cy - (p.ascent() + p.descent()) / 2f, p);
        }
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) {}
        }
    }

    /** 3.09: what the line over the clock says: the New Year countdown in December (a projector
     *  owner: «не хватает одного момента — это отсчёт до нового года»), else the greeting. */
    private String greetLine() {
        String ev = eventLine();
        if (ev != null) return ev;
        if (!prefs.greeting()) return "";
        Fest gf = prefs.fest();
        return gf != null && !gf.greeting.isEmpty() ? gf.greeting : greeting();
    }

    /** A holiday, Ekadashi or the New Year countdown; null — nothing of the kind now. */
    private String eventLine() {
        // 3.10: a holiday today comes first, then tomorrow's, then the New Year countdown
        String hol = Holidays.today(prefs);
        if (hol != null) return T.f("Сегодня: {0}", hol);
        // 3.14: the eve before the countdown: all December «Завтра» was never seen with it on
        String next = Holidays.tomorrow(prefs);
        if (next != null) return T.f("Завтра: {0}", next);
        String ny = prefs.nyCountdown() ? newYearLine() : null;
        return ny;
    }

    static String newYearLine() {
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.MONTH), d = c.get(Calendar.DAY_OF_MONTH);
        if (m == Calendar.JANUARY && d == 1) return T.t("С Новым годом!");
        if (m != Calendar.DECEMBER) return null;
        Calendar ny = Calendar.getInstance();
        ny.clear();
        ny.set(c.get(Calendar.YEAR) + 1, Calendar.JANUARY, 1, 0, 0, 0);
        long min = Math.max(1, (ny.getTimeInMillis() - c.getTimeInMillis() + 59999) / 60000);
        long days = min / 1440, h = (min % 1440) / 60, mm = min % 60;
        String left = days > 0 ? T.f("{0} дн {1} ч", days, h) : h > 0 ? T.f("{0} ч {1} мин", h, mm) : T.f("{0} мин", mm);
        return T.f("До Нового года: {0}", left);
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 23 || h < 5) return T.t("Доброй ночи");
        if (h < 12) return T.t("Доброе утро");
        if (h < 18) return T.t("Добрый день");
        return T.t("Добрый вечер");
    }

    /** 2.96: the sources' pills on screen, to light the ones with a signal as it comes and goes. */
    private final List<Pill> inputPills = new ArrayList<>();
    private Object inputCallback;

    private void watchInputs() {
        if (android.os.Build.VERSION.SDK_INT < 21 || inputCallback != null) return;
        try {
            android.media.tv.TvInputManager tim = (android.media.tv.TvInputManager) getSystemService(TV_INPUT_SERVICE);
            if (tim == null) return;
            android.media.tv.TvInputManager.TvInputCallback cb = new android.media.tv.TvInputManager.TvInputCallback() {
                @Override public void onInputStateChanged(String inputId, int state) {
                    for (Pill p : inputPills) {
                        if (inputId.equals(p.getTag())) p.live(state == android.media.tv.TvInputManager.INPUT_STATE_CONNECTED);
                    }
                }
                // 3.00: a port the TV lists only while a box on it is on (Xiaomi MiTV4-ANSM0, Amlogic,
                // Android 6: «HDMI3» came only after Home was pressed) — the sources follow at once
                @Override public void onInputAdded(String inputId) { inputsChanged("added " + inputId); }
                @Override public void onInputRemoved(String inputId) { inputsChanged("removed " + inputId); }
            };
            tim.registerCallback(cb, new android.os.Handler(android.os.Looper.getMainLooper()));
            inputCallback = cb;
        } catch (Throwable ignored) {}
    }

    private void inputsChanged(String what) {
        HomeKeyService.log("tv input " + what);
        main.removeCallbacks(inputsReload);
        main.postDelayed(inputsReload, 1500); // a box often registers a port and its CEC child together
    }

    private boolean inputsStale;
    private final Runnable inputsReload = () -> {
        if (isFinishing()) return;
        if (resumed) reloadApps(); else inputsStale = true; // not rebuilt behind another app
    };

    private void addInputs(LinearLayout page) {
        inputPills.clear();
        if (inputs.isEmpty()) return;
        watchInputs();
        {
            page.addView(sectionTitle(T.t("Источники"), Ui.dp(this, 26)));
            HorizontalScrollView ins = new HorizontalScrollView(this);
            ins.setHorizontalScrollBarEnabled(false);
            ins.setClipChildren(false);
            ins.setClipToPadding(false);
            ins.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 4));
            LinearLayout irow = row();
            for (int i = 0; i < inputs.size(); i++) {
                final Inputs.Item it = inputs.get(i);
                final Pill pill = new Pill(this, it.label);
                pill.rest(() -> glass(pill, Ui.dp(this, 30))); // 2.15: the home's glass (a tester: «у источников не меняется стекло»)
                pill.setOnClickListener(v -> openInput(it));
                pill.setOnLongClickListener(v -> { whenOkReleased(() -> { if (!isFinishing()) inputMenu(it); }); return true; });
                pill.setTag(it.id);
                pill.live(Inputs.connected(this, it.id)); // 2.96: a signal on this HDMI
                inputPills.add(pill);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) ip.leftMargin = Ui.dp(this, 12);
                irow.addView(pill, ip);
            }
            ins.addView(irow);
            page.addView(ins);
        }
    }

    /**
     * Apps on the second screen: [appsTop] (the apps heading or their first row) is pushed just
     * below the bottom of the screen; with [favBottom] the favourites sit low on the first one.
     * Worked out from the views' places in the page on every layout, not once from screen
     * coordinates: those were taken before the page had settled (the weather line or the
     * art came in later) and the shelf sometimes jumped down «for no reason» (an owner's report).
     */
    private void pushBelow(final View favTop, final View favShelf, final View appsTop, final boolean favBottom) {
        // 1.81: no apps below (all hidden) — only the favourites go low, watched on the shelf
        final View anchor = appsTop != null ? appsTop : favShelf;
        if (anchor == null) return;
        final int[] extra = {0, 0}; // added to favTop / appsTop top margins
        final int[] told = {0}; // 1.77: «избранное внизу» lines in the report (TCL owner: it stayed up)
        anchor.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (!anchor.isAttachedToWindow()) {
                    anchor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    return;
                }
                ScrollView sc = scroll;
                int screenH = sc != null && sc.getHeight() > 0 ? sc.getHeight() : getResources().getDisplayMetrics().heightPixels;
                if (anchor.getHeight() == 0) return;
                int fe = 0;
                if (favBottom && favTop != null && favShelf != null && favShelf.getHeight() > 0) {
                    int baseBottom = favShelf.getBottom() - extra[0];
                    fe = Math.max(0, screenH - Ui.dp(HomeActivity.this, 40) - baseBottom);
                }
                if (favBottom && told[0] < 4) {
                    told[0]++;
                    HomeKeyService.log("fav bottom: screen " + screenH + ", shelf " + (favShelf == null ? "none"
                            : favShelf.getTop() + "-" + favShelf.getBottom() + " in " + favShelf.getParent().getClass().getSimpleName())
                            + ", top " + (favTop == favShelf ? "shelf" : "title") + ", lift " + fe + " (had " + extra[0] + ")");
                }
                if (Math.abs(fe - extra[0]) > 1 && favTop != null) {
                    LinearLayout.LayoutParams fl = (LinearLayout.LayoutParams) favTop.getLayoutParams();
                    fl.topMargin += fe - extra[0];
                    extra[0] = fe;
                    favTop.setLayoutParams(fl);
                }
                if (appsTop == null) return;
                int baseTop = appsTop.getTop() - extra[0] - extra[1];
                int ae = Math.max(0, screenH + Ui.dp(HomeActivity.this, 26) - (baseTop + fe));
                if (Math.abs(ae - extra[1]) > 1) {
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) appsTop.getLayoutParams();
                    lp.topMargin += ae - extra[1];
                    extra[1] = ae;
                    appsTop.setLayoutParams(lp);
                }
            }
        });
    }

    private TextView sectionTitle(String s, int topMargin) {
        TextView t = Ui.text(this, 17, 0xB3FFFFFF, "sans-serif-medium");
        t.setText(s);
        t.setLetterSpacing(0.02f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        t.setLayoutParams(lp);
        return t;
    }

    /** 3.22 «Плотное»: this row right under the one above: [g] between the cards where names are off,
     *  the name and a little air where it is kept (t: the row's first tile). */
    private void tightRow(LinearLayout row, AppTile t, int g) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getLayoutParams();
        lp.topMargin = prefs.noLabels() ? g - t.getPaddingTop() - t.getPaddingBottom() : g / 2 - t.getPaddingTop();
        row.setPadding(0, 0, 0, 0);
        row.setLayoutParams(lp);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setClipChildren(false);
        r.setClipToPadding(false);
        return r;
    }

    private AppTile tile(AppEntry a, int w, int h, Skin skin, boolean labelsAlways, float sp, float scale,
                         int anim, int ringColor) {
        AppTile t = new AppTile(this, a, w, h, skin, labelsAlways, sp, scale, anim, ringColor);
        if (prefs.noLabels() && !showGrid) t.hideLabel();
        t.setOnClickListener(v -> launch(a));
        t.setOnLongClickListener(v -> {
            if (!prefs.kids()) showOptions(t);
            return true;
        });
        return t;
    }

    // ── Live background: the accent glows drift slowly while Home is visible ──

    private void startAmbient() {
        if (ambientAnim != null || ambientGlows.size() < 2 || !prefs.ambient()
                || prefs.anim() == Prefs.ANIM_OFF || wallBitmap != null) return;
        final View a = ambientGlows.get(0), b = ambientGlows.get(1);
        // 2.96: three times the way it went (january73: «как ни пытался увидеть, не могу»)
        final float dx = getResources().getDisplayMetrics().widthPixels * 0.18f;
        ambientAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        int sec = prefs.ambientSec();
        ambientAnim.setDuration(sec > 0 ? sec * 1000L : (prefs.anim() == Prefs.ANIM_SOFT ? 22000 : 14000));
        ambientAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        ambientAnim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        ambientAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        ambientAnim.addUpdateListener(v -> {
            float f = (float) v.getAnimatedValue();
            a.setTranslationX(-dx * f);
            a.setTranslationY(dx * 0.5f * f);
            a.setAlpha(0.6f + 0.4f * f);
            a.setScaleX(1f + 0.15f * f);
            a.setScaleY(1f + 0.15f * f);
            b.setTranslationX(dx * (1f - f));
            b.setTranslationY(-dx * 0.4f * (1f - f));
            b.setAlpha(0.35f + 0.5f * (1f - f));
            b.setScaleX(1.15f - 0.15f * f);
            b.setScaleY(1.15f - 0.15f * f);
        });
        ambientAnim.start();
    }

    private void stopAmbient() {
        if (ambientAnim != null) { ambientAnim.cancel(); ambientAnim = null; }
    }

    /** [squareTiles]: the dock and «Витрина» (icons look right there); wide tiles keep the
     *  TV banners unless the owner chose icons everywhere ([Prefs.icons]). Apps without a
     *  banner always get their own icon on a plate, never a tiny icon in an empty card. */
    /** The «Стиль иконок» the cached pictures were drawn for: another one clears the cache. */
    private String artSig = "";

    private void loadArt(List<AppTile> tiles, boolean squareTiles) {
        final int mode = prefs.icons();
        final boolean small = mode == Prefs.ICONS_SMALL; // the icon at its own size on the card (review request)
        // 3.03 «Стиль иконок»: one plate for all, or the theme's colour (not for «Маленькие значки»)
        final int istyle = small ? Prefs.ISTYLE_ORIGINAL : prefs.iconStyle();
        final int plateC = prefs.iconPlateColor(), plateA = prefs.iconPlateAlpha();
        final boolean glass = prefs.iconPlate() == Prefs.PLATE_GLASS;
        final int tintC = prefs.skin().accent;
        // 3.12: + the owner's own tile pictures (TileArt): a new one draws every tile anew
        final String sig = (istyle == Prefs.ISTYLE_ORIGINAL ? "" : istyle + ":" + Integer.toHexString(plateC) + ":"
                + plateA + ":" + glass + ":" + Integer.toHexString(tintC)) + "|" + TileArt.rev(prefs);
        if (!sig.equals(artSig)) {
            // the old pictures would only take memory (boxes with 1 GB)
            artCache.clear();
            bannerCache.clear();
            artSig = sig;
        }
        final boolean see = istyle == Prefs.ISTYLE_PLATE && (glass || plateA < 100);
        for (final AppTile t : tiles) {
            final int cw = t.cardW(), ch = t.cardH();
            final boolean sq = squareTiles || Math.abs(cw - ch) < cw * 0.2f; // 0.88: round favourites in «Плитки»
            final boolean useIcons = small || mode == Prefs.ICONS_ON || (mode == Prefs.ICONS_AUTO && sq);
            final boolean round = useIcons && prefs.iconShape() == Prefs.SHAPE_CIRCLE; // round icons (owners asked)
            final String k = t.app.pkg + "#" + (small ? "s" : useIcons ? "i" : "b") + (round ? "o" : "") + cw + "x" + ch
                    + (istyle != Prefs.ISTYLE_ORIGINAL ? "y" + istyle : "");
            Drawable cached = artCache.get(k);
            if (cached != null) {
                boolean fills = Boolean.TRUE.equals(bannerCache.get(k));
                t.setArt(cached, fills);
                if (round && !small) t.setRound(fills);
                else if (see && fills) t.setClear();
                continue;
            }
            if (istyle != Prefs.ISTYLE_ORIGINAL) {
                io.execute(() -> {
                    Drawable icon = IconArt.icon(pm, t.app);
                    android.graphics.Bitmap b;
                    if (istyle == Prefs.ISTYLE_PLATE) {
                        b = IconArt.onPlate(icon, cw, ch, round, plateC, plateA, glass);
                    } else {
                        // the picture the owner's «Иконки приложений» would give, in the theme's colour
                        android.graphics.Bitmap src = round ? IconArt.roundTile(icon, cw, ch)
                                : useIcons ? IconArt.tile(icon, t.app.loadBanner(pm), cw, ch) : null;
                        if (src == null && !round) {
                            Drawable bn = t.app.loadBanner(pm);
                            src = bn != null ? IconArt.banner(bn, cw, ch) : IconArt.tile(icon, null, cw, ch);
                        }
                        b = IconArt.tint(src, tintC);
                    }
                    android.graphics.drawable.BitmapDrawable bd = null;
                    if (b != null) {
                        bd = new android.graphics.drawable.BitmapDrawable(getResources(), b);
                        bd.setFilterBitmap(true);
                    }
                    final Drawable art = bd != null ? bd : icon;
                    final boolean fills = bd != null;
                    main.post(() -> {
                        if (art == null) return;
                        artCache.put(k, art);
                        bannerCache.put(k, fills);
                        t.setArt(art, fills);
                        if (round) t.setRound(fills);
                        else if (see && fills) t.setClear();
                    });
                });
                continue;
            }
            if (round) {
                io.execute(() -> {
                    Drawable icon = IconArt.icon(pm, t.app);
                    android.graphics.Bitmap b = small ? IconArt.circle(icon, Math.round(ch * 0.6f))
                            : IconArt.roundTile(icon, cw, ch);
                    final Drawable art = b == null ? icon : new android.graphics.drawable.BitmapDrawable(getResources(), b);
                    final boolean fills = !small && b != null;
                    main.post(() -> {
                        if (art == null) return;
                        artCache.put(k, art);
                        bannerCache.put(k, fills);
                        t.setArt(art, fills);
                        t.setRound(fills);
                    });
                });
                continue;
            }
            io.execute(() -> {
                Drawable d = useIcons ? null : t.app.loadBanner(pm);
                boolean banner = d != null;
                if (banner && !small) {
                    android.graphics.Bitmap fb = IconArt.banner(d, cw, ch);
                    if (fb != null) {
                        android.graphics.drawable.BitmapDrawable bd =
                                new android.graphics.drawable.BitmapDrawable(getResources(), fb);
                        bd.setFilterBitmap(true);
                        d = bd;
                    }
                }
                if (small) d = IconArt.icon(pm, t.app);
                if (d == null) {
                    android.graphics.Bitmap b = IconArt.tile(IconArt.icon(pm, t.app), t.app.loadBanner(pm), cw, ch);
                    if (b != null) {
                        android.graphics.drawable.BitmapDrawable bd =
                                new android.graphics.drawable.BitmapDrawable(getResources(), b);
                        bd.setFilterBitmap(true);
                        d = bd;
                        banner = true; // fills the card like a banner
                    }
                }
                if (d == null) d = t.app.loadIcon(pm);
                final Drawable art = d;
                final boolean fills = banner;
                main.post(() -> {
                    if (art == null) return;
                    artCache.put(k, art);
                    bannerCache.put(k, fills);
                    t.setArt(art, fills);
                });
            });
        }
    }

    private static boolean isInside(View v, View parent) {
        for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null) {
            if (p == parent) return true;
        }
        return false;
    }

    /** Views that take the focus but are not where «to the top» should land (the weather). */
    private final java.util.Set<View> notFirst = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<View, Boolean>());

    private void focusFirst() {
        if (scroll == null) return;
        // 2.73: the first tile of the page itself. «The next one down from the page» was asked
        // for, which is nothing when the focus already sits inside it: the page went up and the
        // focus stayed out of sight below (hakxer, TCL 50C725: «курсора нет, он остаётся внизу»).
        java.util.ArrayList<View> all = new java.util.ArrayList<>();
        scroll.addFocusables(all, View.FOCUS_DOWN);
        // 2.95: the first favourite before anything above it: with the top panel's icons (not
        // «мини в углу») Home put the focus on the first icon (january73, 4PDA)
        if (favShelf != null && favShelf.isShown()) {
            for (View v : all) {
                if (v != scroll && !notFirst.contains(v) && v.isShown() && isInside(v, favShelf) && v.requestFocus()) return;
            }
        }
        for (View v : all) {
            // 2.74: not the weather — Home on the home screen sent the focus there, not to the
            // first favourite (hakxer: «курсор улетает на погоду»)
            if (v != scroll && !notFirst.contains(v) && v.isShown() && v.requestFocus()) return;
        }
        View v = scroll.focusSearch(View.FOCUS_DOWN);
        if (v != null) v.requestFocus();
    }

    /** 3.21: a wallpaper with sound lets the audio output go before the app opens, not 0.7 s into
     *  its start: a music app was thrown out twice (MiTV-AFKR0, as our player closed under it). */
    @Override
    public void startActivity(Intent i, android.os.Bundle o) {
        boolean ours = i != null && i.getComponent() != null && getPackageName().equals(i.getComponent().getPackageName());
        if (!ours) Memory.openedAt = SystemClock.uptimeMillis(); // 3.22: stop closing apps
        if (!ours && liveWall != null && prefs != null && prefs.liveVol() > 0) {
            liveWall.stop();
            // nothing opened after all: the wallpaper goes on
            main.postDelayed(() -> { if (resumed && liveWall != null) liveWall.play(); }, 2500);
        }
        super.startActivity(i, o);
    }

    private void launch(AppEntry a) {
        // Opening the TV's own launcher on purpose: don't bounce back from it.
        HomeKeyService.allowedStockPkg = homeApps.contains(a.pkg) ? a.pkg : null;
        try {
            startActivity(a.launchIntent());
            RecentsActivity.saw(this, a.pkg); // 3.24: without the Home-key service too
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, T.f("Не удалось открыть {0}", a.label), Toast.LENGTH_SHORT).show();
        }
    }

    // ── 2.31 «Продолжить просмотр» ────────────────────────────────────────

    private int watchBuiltRev = -1;
    private String watchShown = "";

    private static View findWatchCard(View v, String pkg) {
        if (v instanceof WatchCard) return ((WatchCard) v).item.pkg.equals(pkg) ? v : null;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = findWatchCard(g.getChildAt(i), pkg);
                if (f != null) return f;
            }
        }
        return null;
    }
    private long rebindAsked = -60_000;

    private AppEntry appOf(String pkg) {
        for (AppEntry a : apps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    /** The row of what was left unfinished (WatchHistory), in this home's look: the theme's tile
     *  colour and accent, the same glass, highlight and animations as the app tiles. Null when
     *  off, for kids, or when there is nothing to continue. [cardW] is a card with its zoom room. */
    private View watchRow(Skin skin, int cardW, int availW, int anim, int ringColor, boolean inGlass, boolean titled, boolean center) {
        if (prefs.kids() || !prefs.watchRow()) return null;
        List<WatchHistory.Item> items = new ArrayList<>();
        java.util.Set<String> onePerApp = new java.util.HashSet<>(), watchSkip = prefs.watchSkipSet();
        for (WatchHistory.Item it : WatchHistory.list(this)) {
            // an app since removed: not shown (the list of apps may still be loading)
            // 2.44: a nameless card of a player that names its items (the old «YouTube» one) is left out
            if (it.nt && WatchHistory.namesItems(this, it.pkg)) continue;
            // 2.46: one card a player, its last item (the list is newest first)
            if (!onePerApp.add(it.pkg) || watchSkip.contains(it.pkg)) continue;
            if (apps.isEmpty() || appOf(it.pkg) != null) items.add(it);
        }
        if (items.isEmpty()) return null;
        // 2.33: «Сколько карточек» — Авто: 5 on a big TV, 4 otherwise (the owner: «максимум 5, там 4»)
        // 2.35: never more than fit across the screen at this size (the owner: «5 в настройках, а
        // влезает 3 — будет 3»); Авто is as many as fit, at most 5
        int room = WatchCard.room(this, cardW, ringColor, anim);
        int step = cardW + Ui.dp(this, 12) - 2 * room;
        int edges = inGlass ? 2 * Math.max(0, Ui.dp(this, 14) - room) : 0;
        int fit = Math.max(1, Math.min(5, (availW - edges - cardW) / Math.max(1, step) + 1));
        int max = prefs.watchMax() > 0 ? Math.min(prefs.watchMax(), fit) : fit;
        if (items.size() > max) items = new ArrayList<>(items.subList(0, max));
        final boolean compact = prefs.watchCompact();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        if (center) box.setGravity(Gravity.CENTER_HORIZONTAL);
        if (titled) {
            TextView t = sectionTitle(T.t("Продолжить просмотр"), 0);
            if (center) ((LinearLayout.LayoutParams) t.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
            box.addView(t);
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        LinearLayout row = row();
        final List<WatchCard> cards = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            final WatchHistory.Item it = items.get(i);
            AppEntry a = appOf(it.pkg);
            final WatchCard c = new WatchCard(this, it, a != null ? a.label : it.pkg, cardW, skin, ringColor, anim, compact);
            c.setOnClickListener(v -> openWatch(it));
            c.setOnLongClickListener(v -> {
                whenOkReleased(() -> { if (!isFinishing()) watchMenu(it); });
                return true;
            });
            if (heroTitle != null) c.focusHook = () -> { if (heroTitle != null) heroTitle.setText(it.title); };
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Ui.dp(this, 12) - 2 * c.getPaddingLeft();
            row.addView(c, lp);
            cards.add(c);
        }
        hs.addView(row);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(
                center ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (inGlass) {
            FrameLayout shelf = new FrameLayout(this);
            shelf.setClipChildren(false);
            shelf.setClipToPadding(false);
            int side = Math.max(0, Ui.dp(this, 14) - cards.get(0).getPaddingLeft());
            int vert = Math.max(0, Ui.dp(this, 12) - cards.get(0).getPaddingTop());
            shelf.setPadding(side, vert, side, vert + (compact ? 0 : Ui.dp(this, 6)));
            shelf.setBackground(glass(shelf, glassR()));
            shelf.addView(hs);
            hl.topMargin = titled ? Ui.dp(this, 12) : 0;
            box.addView(shelf, hl);
        } else {
            hl.topMargin = titled ? Ui.dp(this, 4) : 0;
            hl.leftMargin = -cards.get(0).getPaddingLeft();
            box.addView(hs, hl);
        }
        // pictures and round icons off the screen's thread
        final android.content.pm.PackageManager pm = getPackageManager();
        io.execute(() -> {
            for (final WatchCard c : cards) {
                android.graphics.Bitmap b = null;
                try {
                    if (!android.text.TextUtils.isEmpty(c.item.art)) b = android.graphics.BitmapFactory.decodeFile(c.item.art);
                } catch (Throwable ignored) {}
                android.graphics.drawable.Drawable ic = null;
                try {
                    AppEntry a = appOf(c.item.pkg);
                    ic = a != null ? IconArt.icon(pm, a) : pm.getApplicationIcon(c.item.pkg);
                } catch (Throwable ignored) {}
                int cw = c.cardWidth();
                final android.graphics.Bitmap fb = b;
                final android.graphics.Bitmap badge = IconArt.circle(ic, Math.max(Ui.dp(this, 24), Math.round(cw * 0.1f)));
                final android.graphics.Bitmap big = b != null ? null : IconArt.circle(ic, Math.round(cw * 9 / 16 * 0.42f));
                final android.graphics.Bitmap colours = b != null ? null : IconArt.wash(ic);
                final int glowC = ic != null ? Glow.colourOf(ic) : 0;
                main.post(() -> c.setPictures(fb, badge, big, colours, glowC));
            }
        });
        return box;
    }

    /** 2.90: a player's own request (PendingIntent) sent from the home. On Android 14 the sender's
     *  right to open a screen is no longer lent without asking: the player, sitting in the background,
     *  had its own screen blocked without a word (Haier FF Pro, Vimu, «Продолжить просмотр» did
     *  nothing, 22.12.2026). The home is in front, so it lends its right explicitly. */
    static void sendFromHome(android.content.Context ctx, android.app.PendingIntent pi) throws android.app.PendingIntent.CanceledException {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            o.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            pi.send(ctx, 0, null, null, null, null, o.toBundle());
        } else {
            pi.send();
        }
    }

    /** OK on a card: the player's own way back to that item if it gave one; YouTube by the
     *  video's id; else the app (Лайт, for one, opens on the film where it stopped). */
    private void openWatch(WatchHistory.Item it) {
        // 2.42: whatever opens it, the player is moved to the card's place when it shows this title
        WatchHistory.wantPlace(it);
        // 2.94: a film handed to an outside player by a catalog (МирКино → Vimu, Just Player, DDD):
        // the player closes its film screen on Home and knows no way back, the catalog keeps the
        // place. The catalog is opened (Evgen, Haier FF Pro: «на всех плеерах главный экран»)
        if (it.via != null && !it.via.isEmpty() && !it.via.equals(it.pkg)) {
            AppEntry va = appOf(it.via);
            Intent vi = va != null ? va.launchIntent() : getPackageManager().getLeanbackLaunchIntentForPackage(it.via);
            if (vi == null) vi = getPackageManager().getLaunchIntentForPackage(it.via);
            if (vi != null) {
                try {
                    HomeKeyService.allowedStockPkg = null;
                    startActivity(vi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.log("watch: open " + it.via + ", the app " + it.pkg + " was opened from");
                    return;
                } catch (Throwable t) {
                    HomeKeyService.log("watch: open " + it.via + " failed " + t);
                }
            }
        }
        android.app.PendingIntent pi = WatchHistory.opener(it);
        if (pi != null) {
            try {
                sendFromHome(this, pi);
                HomeKeyService.log("watch: open " + it.pkg + " by the player's own intent");
                // 2.90: if the player still stays behind the home (a player that refuses its own
                // request), its app is brought to the front the usual way
                main.postDelayed(() -> {
                    if (!resumed) return;
                    HomeKeyService.log("watch: " + it.pkg + " did not come up by its intent, opening the app");
                    AppEntry la = appOf(it.pkg);
                    Intent li = la != null ? la.launchIntent() : getPackageManager().getLeanbackLaunchIntentForPackage(it.pkg);
                    if (li == null) li = getPackageManager().getLaunchIntentForPackage(it.pkg);
                    if (li == null) return;
                    try {
                        HomeKeyService.allowedStockPkg = null;
                        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) {}
                }, 1800);
                return;
            } catch (Throwable t) {
                HomeKeyService.log("watch: the player's intent failed " + t);
            }
        }
        if (WatchHistory.isYouTube(it.pkg) && it.mid != null && it.mid.matches("[A-Za-z0-9_-]{11}")) {
            try {
                Uri u = Uri.parse("https://www.youtube.com/watch?v=" + it.mid + "&t=" + it.pos / 1000 + "s");
                startActivity(new Intent(Intent.ACTION_VIEW, u).setPackage(it.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("watch: open " + it.pkg + " by the video's id");
                return;
            } catch (Throwable t) {
                HomeKeyService.log("watch: youtube link failed " + t);
            }
        }
        // 2.48: the player still holds this very item (YouTube paused in the background — the usual
        // case: watched, went home, came back): its app comes to the front where it was and goes
        // on playing, instead of a search (a tester's video: the YouTube card opened the search)
        final android.media.session.MediaController live = NowPlayingListener.live(this, it.pkg, it.title, it.nt);
        if (live != null) {
            AppEntry la = appOf(it.pkg);
            Intent li = la != null ? la.launchIntent() : getPackageManager().getLeanbackLaunchIntentForPackage(it.pkg);
            if (li == null) li = getPackageManager().getLaunchIntentForPackage(it.pkg);
            if (li != null) {
                try {
                    HomeKeyService.allowedStockPkg = null;
                    startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.log("watch: open " + it.pkg + ", its session still holds the item");
                    main.postDelayed(() -> {
                        try {
                            android.media.session.PlaybackState ps = live.getPlaybackState();
                            if (ps == null || ps.getState() != android.media.session.PlaybackState.STATE_PLAYING) {
                                live.getTransportControls().play();
                                HomeKeyService.log("watch: " + it.pkg + " asked to play on");
                            }
                        } catch (Throwable ignored) {}
                    }, 1500);
                    return;
                } catch (Throwable t) {
                    HomeKeyService.log("watch: bring the app back failed " + t);
                }
            }
        }
        // 2.43: Wink by the film's number (a tester's «stepup»: wink.ru/media_items/<id> opened
        // the film's own page in the app)
        if (it.pkg.equals("ru.rt.video.app.tv") && it.mid != null && it.mid.matches("\\d{3,}")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://wink.ru/media_items/" + it.mid))
                        .setPackage(it.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("watch: open " + it.pkg + " by the film's number");
                return;
            } catch (Throwable t) {
                HomeKeyService.log("watch: wink link failed " + t);
            }
        }
        // 2.49: YouTube without the video's id, watched lately: YouTube itself brought back — it
        // drops its session on the way home (TCL), but its screen with the video stays
        // 2.60: Yandex TV's YouTube (a TUVIO with 904 MB) gives no id and drops its session at home.
        // Still in memory, it goes on with the video when brought back; thrown out, it starts on
        // its first page (the owner: «кидает на главную»). So: bring it back, and if it is not
        // playing this title a few seconds later, its search for the title.
        if (it.pkg.equals(WatchHistory.YANDEX_YT)) {
            AppEntry ya = appOf(it.pkg);
            Intent yi = ya != null ? ya.launchIntent() : getPackageManager().getLeanbackLaunchIntentForPackage(it.pkg);
            if (yi != null) {
                try {
                    final long asked = System.currentTimeMillis();
                    startActivity(yi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.log("watch: open " + it.pkg + " back where it was, the search if it is not playing this");
                    main.postDelayed(() -> {
                        try {
                            for (WatchHistory.Item o : WatchHistory.list(this))
                                if (o.pkg.equals(it.pkg) && o.at >= asked && android.text.TextUtils.equals(o.title, it.title)) return;
                            Uri u = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(it.title));
                            startActivity(new Intent(Intent.ACTION_VIEW, u).setPackage(it.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            HomeKeyService.log("watch: " + it.pkg + " is not playing it, searching the title");
                        } catch (Throwable t) {
                            HomeKeyService.log("watch: yandex youtube search failed " + t);
                        }
                    }, 7000);
                    return;
                } catch (Throwable t) {
                    HomeKeyService.log("watch: yandex youtube back failed " + t);
                }
            }
        }
        if (it.pkg.contains("youtube") && System.currentTimeMillis() - it.at < 2 * 3600_000L) {
            AppEntry ya = appOf(it.pkg);
            Intent yi = ya != null ? ya.launchIntent() : getPackageManager().getLeanbackLaunchIntentForPackage(it.pkg);
            if (yi != null) {
                try {
                    startActivity(yi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.log("watch: open " + it.pkg + " back where it was (watched lately)");
                    return;
                } catch (Throwable t) {
                    HomeKeyService.log("watch: youtube back failed " + t);
                }
            }
        }
        // 2.40: YouTube without the video's id (a TCL BeyondTV gives none): its search for the
        // title — the video is the first result — rather than whatever YouTube had last
        if (WatchHistory.isYouTube(it.pkg)) {
            try {
                Uri u = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(it.title));
                startActivity(new Intent(Intent.ACTION_VIEW, u).setPackage(it.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                HomeKeyService.log("watch: open " + it.pkg + " by searching the title");
                return;
            } catch (Throwable t) {
                HomeKeyService.log("watch: youtube search failed " + t);
            }
        }
        AppEntry a = appOf(it.pkg);
        if (a != null) {
            HomeKeyService.log("watch: open " + it.pkg + " (the app)");
            launch(a);
            return;
        }
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(it.pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(it.pkg);
        try {
            if (i == null) throw new ActivityNotFoundException();
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Toast.makeText(this, T.f("Не удалось открыть {0}", it.pkg), Toast.LENGTH_SHORT).show();
        }
    }

    /** Long OK on a card. */
    private void watchMenu(final WatchHistory.Item it) {
        String[] items = {T.t("Продолжить"), T.t("Открыть приложение"), T.t("Убрать из списка"),
                T.t("Больше не показывать это приложение"), T.t("Очистить весь список"), T.t("Скрыть ряд")};
        android.app.AlertDialog d = Ui.menu(this, it.title, items, which -> {
            switch (which) {
                case 0: openWatch(it); break;
                case 1: {
                    AppEntry a = appOf(it.pkg);
                    if (a != null) launch(a);
                    break;
                }
                case 2: WatchHistory.remove(this, it.pkg, it.title); build(); break;
                case 3: {
                    java.util.Set<String> s = prefs.watchSkipSet();
                    s.add(it.pkg);
                    WatchHistory.remove(this, it.pkg, it.title);
                    prefs.setWatchSkipSet(s); // the settings listener redraws the home
                    Toast.makeText(this, T.f("Вернуть можно здесь: {0}", T.t("Настройки") + " → " + T.t("Плеер и история")), Toast.LENGTH_LONG).show();
                    break;
                }
                case 4: WatchHistory.clear(this); build(); break;
                case 5:
                    prefs.setWatchRow(false); // the settings listener redraws the home
                    Toast.makeText(this, T.t("Вернуть ряд: настройки лаунчера → «Продолжить просмотр»"), Toast.LENGTH_LONG).show();
                    break;
            }
        });
        // the OK that opened it may still be down: its repeats and release are not a pick (#15)
        d.setOnKeyListener((dd, code, ev) -> {
            if (okSwallow && okKey(code)) {
                if (ev.getAction() == KeyEvent.ACTION_UP) okSwallow = false;
                return true;
            }
            okSwallow = false;
            return false;
        });
    }

    // ── Long-press / Menu: edit favourites, hide, app info ─────────────────

    private void showOptions(final AppTile t) {
        whenOkReleased(() -> { if (!isFinishing()) showOptionsNow(t); });
    }

    private void showOptionsNow(AppTile t) {
        final AppEntry a = t.app;
        final boolean fav = favorites.contains(a);
        final List<String> items = new ArrayList<>();
        // actions by position: the labels are translated ([T])
        final List<String> acts = new ArrayList<>();
        // 3.12: a shortcut of another app (Shortcuts): no autostart, no app info, its own «Удалить ярлык»
        final boolean sc = Shortcuts.isKey(a.pkg);
        acts.add(fav ? "unfav" : "fav");
        acts.add("move");
        final boolean auto = a.pkg.equals(prefs.autostart());
        if (!sc) acts.add(auto ? "noauto" : "auto");
        acts.add("hide");
        if (!sc) acts.add("info");
        items.add(fav ? T.t("Убрать из избранного") : T.t("Добавить в избранное"));
        items.add(T.t("Переместить"));
        if (!sc) items.add(auto ? T.t("Не открывать при включении ТВ") : T.t("Открывать при включении ТВ"));
        items.add(T.t("Скрыть с главного экрана"));
        if (!sc) items.add(T.t("О приложении"));
        if (sc) {
            acts.add("delshortcut");
            items.add(T.t("Удалить ярлык"));
        }
        // 3.12: the owner's own picture on this tile, chosen here from a flash drive or the TV's
        // memory (the phone app has the same in «Лаунчер на ТВ» → Избранное)
        acts.add("art");
        items.add(T.t("Своя картинка"));
        if (TileArt.has(this, a.pkg)) {
            acts.add("artreset");
            items.add(T.t("Вернуть стандартную картинку"));
        }
        // 2.99 «Удалить» on the tile (a tester: «при зажатии кнопки на значке приложения пункт удалить»):
        // only for apps the owner installed — the firmware's own apps the TV's dialog refuses anyway
        if (!sc && !userApp(a.pkg).isEmpty()) {
            acts.add("uninstall");
            items.add(T.t("Удалить"));
        }

        // 2.15: rows like the settings panel's — the picked one in the selection colour, larger words
        // (a tester: «сделай как во всём интерфейсе, плохо видно, а кнопки совсем не видно»)
        final AlertDialog[] dlg = new AlertDialog[1];
        final SettingsActivity.Pick[] onPick = new SettingsActivity.Pick[1];
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 16));
        final int msel = prefs.selColor(), mink = Ui.ink(msel);
        final float mr = Ui.dp(this, 14);
        for (int k = 0; k < items.size(); k++) {
            final int which = k;
            // 2.99: the settings panel's rows (15 → 17.5 picked, the faint plate), as Ui.menu since 2.98
            final TextView row = Ui.text(this, 15, 0xFFFFFFFF, "sans-serif-medium");
            row.setText(items.get(k));
            row.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
            row.setBackground(Ui.round(0x14FFFFFF, mr));
            row.setFocusable(true);
            row.setClickable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) row.setDefaultFocusHighlightEnabled(false);
            row.setOnFocusChangeListener((x, has) -> {
                x.setBackground(Ui.round(has ? msel : 0x14FFFFFF, mr));
                row.setTextColor(has ? mink : 0xFFFFFFFF);
                Ui.size(row, has ? 17.5f : 15);
            });
            row.setOnClickListener(x -> {
                if (dlg[0] != null) dlg[0].dismiss();
                if (onPick[0] != null) onPick[0].set(which);
            });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.topMargin = k == 0 ? 0 : Ui.dp(this, 8);
            menu.addView(row, rl);
        }
        onPick[0] = (which) -> {
                    String choice = acts.get(which);
                    List<AppEntry> favs = new ArrayList<>(favorites);
                    int i = favs.indexOf(a);
                    switch (choice) {
                        case "unfav": favs.remove(a); saveFavorites(favs); break;
                        case "fav": favs.add(a); saveFavorites(favs); break;
                        case "move":
                            startMove(a, fav, t);
                            break;
                        case "auto":
                            prefs.setAutostart(a.pkg);
                            Toast.makeText(this, T.f("{0} будет открываться при включении телевизора", a.label), Toast.LENGTH_LONG).show();
                            break;
                        case "noauto":
                            prefs.setAutostart("");
                            break;
                        case "delshortcut":
                            Shortcuts.remove(this, a.pkg);
                            break;
                        case "art":
                            try {
                                startActivity(new Intent(this, FilesActivity.class).putExtra(FilesActivity.MODE, FilesActivity.TILE)
                                        .putExtra(FilesActivity.KEY, a.pkg));
                            } catch (Throwable ignored) {}
                            break;
                        case "artreset":
                            TileArt.clear(this, a.pkg);
                            break;
                        case "hide": {
                            Set<String> h = prefs.hidden();
                            h.add(a.pkg);
                            favs.remove(a);
                            saveFavorites(favs);
                            prefs.setHidden(h);
                            break;
                        }
                        case "info":
                            try {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", a.pkg, null)));
                            } catch (Exception ignored) {}
                            break;
                        case "uninstall":
                            // the TV's own dialog asks and removes it; the list refreshes on PACKAGE_REMOVED
                            try {
                                Intent del = new Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null));
                                del.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(del);
                            } catch (Exception e) {
                                try {
                                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", a.pkg, null)));
                                } catch (Exception ignored) {}
                            }
                            break;
                    }
                };
        dlg[0] = new AlertDialog.Builder(this, Ui.dlg(this))
                .setTitle(a.label)
                .setView(menu)
                .setCancelable(true)
                // Back always closes it, whatever the firmware's dialog does with the key (#15)
                .setOnKeyListener((d, code, ev) -> {
                    // 1.79: the OK that opened the menu is still down — its repeats and release are not presses
                    if (okSwallow && okKey(code)) {
                        if (ev.getAction() == KeyEvent.ACTION_UP) okSwallow = false;
                        return true;
                    }
                    okSwallow = false;
                    if (code == KeyEvent.KEYCODE_BACK && ev.getAction() == KeyEvent.ACTION_UP) {
                        d.dismiss();
                        return true;
                    }
                    return false;
                })
                .show();
        Ui.panelGround(dlg[0]);
        Ui.fit(dlg[0], Math.min(Ui.dp(this, 440), Math.round(getResources().getDisplayMetrics().widthPixels * 0.6f)));
    }

    /** The package if the owner installed it (not part of the firmware, not an update of a firmware app), else "". */
    private String userApp(String pkg) {
        try {
            android.content.pm.ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0
                    && !pkg.equals(getPackageName()) ? pkg : "";
        } catch (Throwable t) {
            return "";
        }
    }
}
