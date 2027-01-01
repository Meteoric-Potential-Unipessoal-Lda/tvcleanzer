package com.tvcleanzer.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Settings pushed from the TVCleanzer phone app over ADB. */
public class ConfigReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if ("com.tvcleanzer.launcher.PASTE".equals(intent.getAction())) {
            // Russian (any) text from the phone: `input text` only types Latin letters. The phone
            // puts it on the TV's clipboard through us, then presses Paste (0.42+).
            String text = intent.getStringExtra("text");
            if (text == null) return;
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("TVCleanzer", text));
                setResultCode(1);
            } catch (Throwable ignored) {}
            return;
        }
        if ("com.tvcleanzer.launcher.VOICE".equals(intent.getAction())) {
            // 2.23: voice commands from the phone — the plate and the inputs (HDMI n)
            HomeKeyService s = HomeKeyService.running;
            if (intent.hasExtra("hdmi")) {
                int n = intent.getIntExtra("hdmi", 1);
                boolean ok = s != null ? s.voiceInput(n) : HomeKeyService.openInputNumber(context, n);
                setResultCode(ok ? 1 : 2);
            }
            // 2.60: «переключи на ТВ» from the phone — the launcher's own «ТВ» (the tuner)
            if (intent.getBooleanExtra("tv", false)) {
                boolean ok = false;
                try {
                    Inputs.Item tv = Inputs.tv(context, true);
                    ok = tv != null && Inputs.open(context, tv);
                } catch (Throwable t) {
                    HomeKeyService.log("voice: TV failed " + t);
                }
                HomeKeyService.log("voice: TV → " + (ok ? "opened" : "not opened"));
                setResultCode(ok ? 1 : 2);
                return;
            }
            if (intent.hasExtra("state")) {
                if (s != null) { s.voice(intent.getStringExtra("state"), intent.getStringExtra("text")); if (!intent.hasExtra("hdmi")) setResultCode(1); }
            }
            return;
        }
        if (!"com.tvcleanzer.launcher.APPLY".equals(intent.getAction())) return;
        CrashGuard.reset(context); // 1.43: settings from the phone: a fresh try
        if (intent.hasExtra("mouse")) {
            // the virtual mouse: 1 through the Home-key service (gestures), 5 an ordinary overlay
            // whose touches the phone makes over ADB (0.79: a be311 box switches the service off
            // at once), 2 neither the service nor the overlay permission, 4 could not start
            HomeKeyService s = HomeKeyService.running;
            boolean on = intent.getBooleanExtra("mouse", false);
            if (!on) {
                if (s != null) s.mouse().stop();
                Mouse.plain(context).stop();
                setResultCode(1);
                return;
            }
            // 0.81: a service that has just (re)started may be one the firmware kills within a
            // second (be311: «the mouse works for a second»), so it carries the mouse only once it
            // has lived 8 s, or when there is no overlay permission to fall back on
            boolean settled = s != null
                    && android.os.SystemClock.elapsedRealtime() - HomeKeyService.connectedAt > 8000;
            if (s != null && android.os.Build.VERSION.SDK_INT >= 24 && (settled || !Mouse.canOverlay(context))) {
                Mouse.plain(context).stop();
                setResultCode(s.mouse().start() ? 1 : 4);
                return;
            }
            if (Mouse.canOverlay(context)) {
                if (s != null) s.mouse().stop();
                setResultCode(Mouse.plain(context).start() ? 5 : 4);
                return;
            }
            setResultCode(2);
            return;
        }
        if (intent.hasExtra("locale")) {
            // the TV's system language (0.59): the phone granted CHANGE_CONFIGURATION first
            String r = Locales.apply(intent.getStringExtra("locale"));
            setResultCode("ok".equals(r) ? 1 : 2);
            setResultData(r);
            return;
        }
        Prefs p = new Prefs(context);
        String skin = intent.getStringExtra("skin");
        if (skin != null) p.setSkin(Skin.byId(skin));
        if (intent.hasExtra("clean")) { // 3.35
            p.setClean(intent.getBooleanExtra("clean", false));
            p.bumpWallpaper(); // a live wallpaper leaves or comes back at once
        }
        if (intent.hasExtra("cinema")) p.setCinema(intent.getBooleanExtra("cinema", false)); // 3.36
        if (intent.hasExtra("tilt")) p.setTilt(intent.getBooleanExtra("tilt", false));
        if (intent.hasExtra("clock24")) p.setClock24(intent.getBooleanExtra("clock24", true));
        if (intent.hasExtra("labels")) p.setLabelsAlways(intent.getBooleanExtra("labels", false));
        if (intent.getBooleanExtra("resetFavorites", false)) p.resetFavorites();
        if (intent.hasExtra("anim")) p.setAnim(intent.getIntExtra("anim", Prefs.ANIM_FULL));
        if (intent.hasExtra("ringAccent")) p.setRingAccent(intent.getBooleanExtra("ringAccent", false));
        if (intent.hasExtra("ringOff")) p.setRingOff(intent.getBooleanExtra("ringOff", false));
        if (intent.hasExtra("ringGlow")) p.setRingGlow(intent.getBooleanExtra("ringGlow", false));
        // an older phone app knows no «Точка»: what it picked (it always sends the frame) wins
        if (intent.hasExtra("ringDot")) p.setRingDot(intent.getBooleanExtra("ringDot", false));
        else if (intent.hasExtra("ringOff")) p.setRingDot(false);
        if (intent.hasExtra("memLabel")) p.setMemLabel(intent.getBooleanExtra("memLabel", true));
        if (intent.hasExtra("showClock")) p.setShowClock(intent.getBooleanExtra("showClock", true));
        if (intent.hasExtra("lanRemote")) {
            p.setLanRemote(intent.getBooleanExtra("lanRemote", true));
            LanRemote.ensure(context);
        }
        if (intent.hasExtra("dateBold")) p.setDateBold(intent.getBooleanExtra("dateBold", true));
        if (intent.hasExtra("dockButtons")) p.setDockButtons(intent.getBooleanExtra("dockButtons", true));
        if (intent.hasExtra("btBattery")) p.setBtBattery(intent.getBooleanExtra("btBattery", false));
        if (intent.hasExtra("nowPlaying")) p.setNowPlaying(intent.getBooleanExtra("nowPlaying", false));
        if (intent.hasExtra("weatherFx")) p.setWeatherFx(intent.getBooleanExtra("weatherFx", false));
        // 2.53: what only the TV's own settings could change, now from the phone too (Андрей:
        // «все функции и настройки — и в телефоне, и на телеке»)
        if (intent.hasExtra("nightMode") || intent.hasExtra("nightLevel") || intent.hasExtra("nightFrom") || intent.hasExtra("nightTo")) {
            if (intent.hasExtra("nightMode")) p.setNightMode(intent.getIntExtra("nightMode", p.nightMode()));
            if (intent.hasExtra("nightLevel")) p.setNightLevel(intent.getIntExtra("nightLevel", p.nightLevel()));
            if (intent.hasExtra("nightFrom")) p.setNightFrom(intent.getIntExtra("nightFrom", p.nightFrom()));
            if (intent.hasExtra("nightTo")) p.setNightTo(intent.getIntExtra("nightTo", p.nightTo()));
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateNight();
        }
        if (intent.hasExtra("freeOnHome")) p.setFreeOnHome(intent.getBooleanExtra("freeOnHome", false));
        // 3.17: the last two rows the phone did not have («-» : none)
        String cos = intent.getStringExtra("clockOverSkip");
        if (cos != null) {
            java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
            for (String x : cos.split(",")) if (x.matches("[A-Za-z0-9_.]+")) s.add(x);
            p.setClockOverSkipSet(s);
        }
        String wsk = intent.getStringExtra("watchSkip");
        if (wsk != null) {
            java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
            for (String x : wsk.split(",")) if (x.matches("[A-Za-z0-9_.]+")) s.add(x);
            p.setWatchSkipSet(s);
        }
        if (intent.getBooleanExtra("watchClear", false)) WatchHistory.clear(context);
        if (intent.hasExtra("lang")) p.setLang(intent.getStringExtra("lang"));
        if (intent.hasExtra("updTell")) p.setUpdTell(intent.getBooleanExtra("updTell", false));
        if (intent.hasExtra("light")) p.setLight(intent.getBooleanExtra("light", false));
        if (intent.hasExtra("gearTop")) p.setGearTop(intent.getBooleanExtra("gearTop", true));
        // 3.14: «Часы поверх приложений» set from the phone (the helper's «Сделать за меня» too)
        boolean co = false;
        if (intent.hasExtra("clockOver")) { p.setClockOver(intent.getBooleanExtra("clockOver", false)); co = true; }
        if (intent.hasExtra("clockOverCorner")) { p.setClockOverCorner(intent.getIntExtra("clockOverCorner", 0)); co = true; }
        if (intent.hasExtra("clockOverSize")) { p.setClockOverSize(intent.getIntExtra("clockOverSize", 1)); co = true; }
        if (intent.hasExtra("clockOverAlpha")) { p.setClockOverAlpha(intent.getIntExtra("clockOverAlpha", 1)); co = true; }
        if (co) ClockOver.restyle(context);
        // 3.14: these were on the TV only
        if (intent.hasExtra("clockInk")) p.setClockInkIdx(intent.getIntExtra("clockInk", 0));
        if (intent.hasExtra("homeHold")) p.setHomeHold(intent.getIntExtra("homeHold", 0));
        if (intent.hasExtra("nyCountdown")) p.setNyCountdown(intent.getBooleanExtra("nyCountdown", true));
        if (intent.hasExtra("liveFinish")) p.setLiveFinish(intent.getBooleanExtra("liveFinish", true));
        if (intent.hasExtra("sectionTitles")) p.setSectionTitles(intent.getBooleanExtra("sectionTitles", true));
        if (intent.hasExtra("gridTight")) p.setGridGap(intent.getBooleanExtra("gridTight", false) ? 2 : 0); // 3.22
        if (intent.hasExtra("gridGap")) p.setGridGap(intent.getIntExtra("gridGap", 0)); // 3.24
        if (intent.hasExtra("sortUse")) {
            p.setSortUse(intent.getBooleanExtra("sortUse", false));
            UseOrder.refresh(context, true);
        }
        if (intent.hasExtra("appsGlass")) p.setAppsGlass(intent.getBooleanExtra("appsGlass", true));
        // 2.39: the kids' time, from the phone
        // 2.66: a new limit or bedtime is the parent's latest word: what was allowed before it («до
        // конца дня», more minutes, this bedtime opened by PIN) ends with the old rule. An owner set
        // his own times and «телек ни в какую не хочет уходить в блок»: the evening's bedtime had been
        // opened by PIN until the morning, and that outlived every new time he sent.
        final int oldLimit = KidsTime.limit(p), oldFrom = KidsTime.bedFrom(p), oldTo = KidsTime.bedTo(p);
        if (intent.hasExtra("kidsLimit")) KidsTime.setLimit(p, intent.getIntExtra("kidsLimit", 0));
        if (intent.hasExtra("appLimits")) KidsTime.setAppLimits(p, intent.getStringExtra("appLimits"));
        if (intent.hasExtra("appExtend")) {
            // «pkg=15»: more minutes for one app today
            String v = intent.getStringExtra("appExtend");
            int i = v == null ? -1 : v.indexOf('=');
            if (i > 0) try { KidsTime.extendApp(context, p, v.substring(0, i), Integer.parseInt(v.substring(i + 1))); } catch (NumberFormatException ignored) {}
        }
        if (intent.hasExtra("kidsBedFrom")) KidsTime.setBedFrom(p, intent.getIntExtra("kidsBedFrom", -1));
        if (intent.hasExtra("kidsBedTo")) KidsTime.setBedTo(p, intent.getIntExtra("kidsBedTo", 7 * 60));
        KidsTime.rulesChanged(context, oldLimit != KidsTime.limit(p), oldFrom != KidsTime.bedFrom(p) || oldTo != KidsTime.bedTo(p));
        if (intent.hasExtra("kidsWarn")) KidsTime.setWarn(p, intent.getIntExtra("kidsWarn", 5));
        if (intent.hasExtra("kidsExtend")) KidsTime.extend(context, p, intent.getIntExtra("kidsExtend", 30));
        if (intent.hasExtra("watchRow")) p.setWatchRow(intent.getBooleanExtra("watchRow", false));
        if (intent.hasExtra("watchPos")) p.setWatchPos(intent.getIntExtra("watchPos", 0));
        if (intent.hasExtra("watchMax")) p.setWatchMax(intent.getIntExtra("watchMax", 0));
        if (intent.hasExtra("watchCompact")) p.setWatchCompact(intent.getBooleanExtra("watchCompact", false));
        if (intent.hasExtra("topBig")) p.setTopBig(intent.getBooleanExtra("topBig", false));
        if (intent.hasExtra("topLevel")) p.setTopLevel(intent.getBooleanExtra("topLevel", false));
        if (intent.hasExtra("powerIcon")) p.setPowerIcon(intent.getBooleanExtra("powerIcon", false));
        if (intent.hasExtra("showCity")) p.setShowCity(intent.getBooleanExtra("showCity", true));
        if (intent.hasExtra("showSky")) p.setShowSky(intent.getBooleanExtra("showSky", true));
        if (intent.hasExtra("tiles")) p.setTileSize(intent.getIntExtra("tiles", Prefs.TILES_NORMAL));
        if (intent.hasExtra("prayerOn")) p.setPrayerOn(intent.getBooleanExtra("prayerOn", false));
        if (intent.hasExtra("holOrth")) p.setHolOrth(intent.getBooleanExtra("holOrth", false));
        if (intent.hasExtra("holCath")) p.setHolCath(intent.getBooleanExtra("holCath", false));
        if (intent.hasExtra("holEk")) p.setHolEk(intent.getBooleanExtra("holEk", false)); // 3.14
        if (intent.hasExtra("prayerMethod")) p.setPrayerMethod(intent.getIntExtra("prayerMethod", 0));
        if (intent.hasExtra("prayerHanafi")) p.setPrayerHanafi(intent.getBooleanExtra("prayerHanafi", false));
        if (intent.hasExtra("prayerSunrise")) p.setPrayerSunrise(intent.getBooleanExtra("prayerSunrise", true));
        if (intent.hasExtra("prayerSound")) p.setPrayerSound(intent.getIntExtra("prayerSound", 1));
        if (intent.hasExtra("prayerBells")) p.setPrayerBells(intent.getIntExtra("prayerBells", 0b111101));
        if (intent.hasExtra("prayerBg")) p.setPrayerBg(intent.getIntExtra("prayerBg", 3));
        if (intent.hasExtra("prayerSize")) p.setPrayerSize(intent.getIntExtra("prayerSize", 1));
        if (intent.hasExtra("prayerShift")) p.setPrayerShift(intent.getIntExtra("prayerShift", 0));
        // 3.19: «Гороскоп» (the place first: it sets the small steps back to zero)
        if (intent.hasExtra("horoOn")) p.setHoroOn(intent.getBooleanExtra("horoOn", false));
        if (intent.hasExtra("horoSigns")) p.setHoroSigns(String.valueOf(intent.getStringExtra("horoSigns")));
        if (intent.hasExtra("horoTopics")) p.setHoroTopics(String.valueOf(intent.getStringExtra("horoTopics")));
        if (intent.hasExtra("horoSize")) p.setHoroSize(intent.getIntExtra("horoSize", 1));
        if (intent.hasExtra("horoPlace")) p.setHoroPlace(intent.getIntExtra("horoPlace", 2));
        if (intent.hasExtra("horoDx")) p.setHoroDx(intent.getIntExtra("horoDx", 0));
        if (intent.hasExtra("horoDy")) p.setHoroDy(intent.getIntExtra("horoDy", 0));
        if (intent.hasExtra("horoBg")) p.setHoroBg(intent.getIntExtra("horoBg", 3));
        if (intent.hasExtra("prayerFix")) p.setPrayerFix(intent.getIntExtra("prayerFix", 0));
        if (intent.hasExtra("prayerAdj")) {
            String[] s = String.valueOf(intent.getStringExtra("prayerAdj")).split(",");
            int[] a = new int[6];
            for (int i = 0; i < 6 && i < s.length; i++) { try { a[i] = Integer.parseInt(s[i].trim()); } catch (Exception ignored) {} }
            p.setPrayerAdj(a);
        }
        if (intent.hasExtra("azan") && "clear".equals(intent.getStringExtra("azan"))) Prayer.clearAzan(context);
        if ("test".equals(intent.getStringExtra("prayer"))) {
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.prayerTest();
        }
        if (intent.hasExtra("themeBg")) p.setThemeBg(intent.getIntExtra("themeBg", -1));
        if (intent.hasExtra("themeAccent")) p.setThemeAccent(intent.getIntExtra("themeAccent", -1));
        if (intent.hasExtra("themeSel")) p.setThemeSel(intent.getIntExtra("themeSel", 0));
        if (intent.hasExtra("panelDim")) p.setPanelDim(intent.getIntExtra("panelDim", 3));
        if (intent.hasExtra("fest")) p.setFestChoice(intent.getStringExtra("fest")); // 2.75
        // 2.88: one part of the look shown now, from the phone: «part=1» hides it, «part=0» shows it
        if (intent.hasExtra("festPart")) {
            String v = intent.getStringExtra("festPart");
            Fest shownNow = p.fest();
            int i = v == null ? -1 : v.lastIndexOf('=');
            if (shownNow != null && i > 0) p.setFestHidden(shownNow.id, v.substring(0, i), "1".equals(v.substring(i + 1)));
        }
        if (intent.hasExtra("festSound")) p.setFestSound(intent.getBooleanExtra("festSound", false)); // 2.81
        if (intent.hasExtra("festVol")) p.setFestVol(intent.getIntExtra("festVol", 100)); // 2.95
        if (intent.hasExtra("heroGlow")) p.setHeroGlow(intent.getIntExtra("heroGlow", 1));
        if (intent.hasExtra("gridFav")) p.setGridFav(intent.getIntExtra("gridFav", 0));
        if (intent.hasExtra("festOwn")) p.setFestOwn(intent.getBooleanExtra("festOwn", false)); // 2.85
        if (intent.hasExtra("festDecor")) p.setFestDecor(intent.getBooleanExtra("festDecor", false)); // 2.96
        if (intent.hasExtra("wallDim")) p.setWallDim(intent.getIntExtra("wallDim", 40));
        if (intent.hasExtra("ambient")) p.setAmbient(intent.getBooleanExtra("ambient", true));
        if (intent.hasExtra("inputs")) p.setInputsPos(intent.getIntExtra("inputs", Prefs.INPUTS_TOP));
        if (intent.hasExtra("favCols")) p.setFavCols(intent.getIntExtra("favCols", 0));
        if (intent.hasExtra("style")) p.setStyle(intent.getIntExtra("style", Prefs.STYLE_TILES));
        if (intent.hasExtra("icons")) p.setIcons(intent.getIntExtra("icons", Prefs.ICONS_AUTO));
        if (intent.hasExtra("skinAuto")) p.setSkinAuto(intent.getIntExtra("skinAuto", Prefs.SKIN_AUTO_OFF));
        if (intent.hasExtra("ambientSec")) p.setAmbientSec(intent.getIntExtra("ambientSec", 0));
        if (intent.hasExtra("clockPos")) p.setClockPos(intent.getIntExtra("clockPos", Prefs.CLOCK_CENTER));
        if (intent.hasExtra("clockSize")) p.setClockSize(intent.getIntExtra("clockSize", 100));
        if (intent.hasExtra("clockFont")) p.setClockFont(intent.getIntExtra("clockFont", 0));
        if (intent.hasExtra("weatherCity")) {
            String city = intent.getStringExtra("weatherCity");
            city = city == null ? "" : city.trim();
            if (city.length() > 40) city = city.substring(0, 40);
            float lat = intent.getFloatExtra("lat", 0f), lon = intent.getFloatExtra("lon", 0f);
            if (!city.equals(p.weatherCity()) || Math.abs(lat - p.weatherLat()) > 0.01f
                    || Math.abs(lon - p.weatherLon()) > 0.01f) {
                p.setWeatherPlace(city, lat, lon);
            }
        }
        if (intent.hasExtra("photoDel")) {
            // 2.29: chosen photos only, from the phone's «Выбрать фото» (a chat wish: not all or nothing)
            Photos.delete(context, intent.getStringExtra("photoDel"));
            p.bumpPhotos();
        }
        if (intent.hasExtra("photos")) {
            String what = intent.getStringExtra("photos");
            if ("clear".equals(what)) Photos.clear(context); else Photos.trim(context);
            p.bumpPhotos();
        }
        if (intent.hasExtra("music")) {
            if ("clear".equals(intent.getStringExtra("music"))) Music.clear(context); else Music.trim(context);
        }
        if (intent.hasExtra("frameMusic")) p.setFrameMusic(intent.getBooleanExtra("frameMusic", true));
        if (intent.hasExtra("frameLive")) p.setFrameLive(intent.getBooleanExtra("frameLive", false));
        if (intent.hasExtra("photoSec")) p.setPhotoSec(intent.getIntExtra("photoSec", 30));
        if (intent.hasExtra("homePhotos")) p.setHomePhotos(intent.getBooleanExtra("homePhotos", false));
        if (intent.hasExtra("splash")) p.setSplash(intent.getBooleanExtra("splash", true));
        if (intent.hasExtra("memPill")) p.setMemPill(intent.getBooleanExtra("memPill", true));
        if (intent.hasExtra("btPill")) p.setBtPill(intent.getBooleanExtra("btPill", true));
        if (intent.hasExtra("cleanBar")) p.setCleanBar(intent.getBooleanExtra("cleanBar", false));
        if (intent.hasExtra("heroTitle")) p.setHeroTitle(intent.getBooleanExtra("heroTitle", true));
        if (intent.hasExtra("greeting")) p.setGreeting(intent.getBooleanExtra("greeting", true));
        if (intent.hasExtra("barClock")) p.setBarClock(intent.getIntExtra("barClock", 0));
        if (intent.hasExtra("oneLine")) p.setOneLine(intent.getBooleanExtra("oneLine", false));
        if (intent.hasExtra("iconShape")) p.setIconShape(intent.getIntExtra("iconShape", Prefs.SHAPE_ROUNDED));
        if (intent.hasExtra("barStyle")) p.setBarStyle(intent.getIntExtra("barStyle", Prefs.BAR_MINI));
        if (intent.hasExtra("favAlign")) p.setFavAlign(intent.getIntExtra("favAlign", Prefs.FAV_START));
        if (intent.hasExtra("clockGlass")) p.setClockGlass(intent.getBooleanExtra("clockGlass", false));
        if (intent.hasExtra("noLabels")) p.setNoLabels(intent.getBooleanExtra("noLabels", false));
        if (intent.hasExtra("appsBelow")) p.setAppsBelow(intent.getBooleanExtra("appsBelow", false));
        if (intent.hasExtra("favBottom")) p.setFavBottom(intent.getBooleanExtra("favBottom", false));
        if (intent.hasExtra("shelf")) p.setShelf(intent.getIntExtra("shelf", Prefs.SHELF_GLASS));
        if (intent.hasExtra("glassPct")) p.setGlassPct(intent.getIntExtra("glassPct", -1));
        // 3.03 «Стиль иконок»; the owner's own plate colour comes as 0xRRGGBB from the phone app
        if (intent.hasExtra("iconStyle")) p.setIconStyle(intent.getIntExtra("iconStyle", 0));
        if (intent.hasExtra("iconPlate")) p.setIconPlate(intent.getIntExtra("iconPlate", 0));
        if (intent.hasExtra("iconPlateRgb")) p.setIconPlateRgb(intent.getIntExtra("iconPlateRgb", 0x1E293B));
        if (intent.hasExtra("iconPlateAlpha")) p.setIconPlateAlpha(intent.getIntExtra("iconPlateAlpha", 100));
        if (intent.hasExtra("glassDigits")) p.setGlassDigits(intent.getBooleanExtra("glassDigits", false));
        if (intent.hasExtra("stockOff")) {
            p.setStockOff(intent.getBooleanExtra("stockOff", false));
            // 1.77: pinned hard after the service started — ⚙ / Source / TV need the filter now
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
        }
        if (intent.hasExtra("volSmooth")) {
            p.setVolSmooth(intent.getBooleanExtra("volSmooth", false));
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
        }
        if (intent.hasExtra("keyFilter")) {
            p.setKeyFilter(intent.getBooleanExtra("keyFilter", true));
            HomeKeyService s = HomeKeyService.running;
            if (s != null) s.updateKeyFilter();
        }
        if (intent.hasExtra("prevDream")) {
            String d = intent.getStringExtra("prevDream");
            if (d != null && (d.isEmpty() || d.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))) p.setPrevDream(d);
        }
        if (intent.hasExtra("autostart")) {
            String a = intent.getStringExtra("autostart");
            // a package, or a TV input: «input:<TvInputInfo id>» (HDMI…) / «input:tv:<pkg>» (live TV)
            p.setPowerOn(a != null && (a.matches("[A-Za-z0-9_.]+") || a.matches("input:[A-Za-z0-9_.:/$-]+")) ? a : "");
        }

        String[] fav = intent.getStringArrayExtra("favorites");
        if (fav != null) p.setFavorites(clean(fav));
        String[] hid = intent.getStringArrayExtra("hidden");
        if (hid != null) p.setHidden(new HashSet<>(clean(hid)));

        // 3.12 «Своя картинка» on a tile: the phone wrote it (tileart/<key>), or takes it away
        String ta = intent.getStringExtra("tileArt");
        if (ta != null && ta.matches("[A-Za-z0-9_.]+")) TileArt.taken(context, ta);
        String tac = intent.getStringExtra("tileArtClear");
        if (tac != null && tac.matches("[A-Za-z0-9_.]+")) TileArt.clear(context, tac);
        // 3.12 «Выключить изображение» from the phone's remote (the TV has it on a remote key)
        String scr0 = intent.getStringExtra("screen");
        if ("off".equals(scr0)) Blackout.show(HomeKeyService.running, false);
        if ("on".equals(scr0)) Blackout.off();
        // 3.34: turned over by what the TV really shows, and said back: the phone kept its own idea of it,
        // and after the picture came back by the remote the button did nothing (Moartea, 31.12.2026)
        if ("toggle".equals(scr0)) {
            boolean was = Blackout.on();
            boolean can = HomeKeyService.running != null && android.os.Build.VERSION.SDK_INT >= 22;
            if (was) Blackout.off(); else if (can) Blackout.show(HomeKeyService.running, false);
            setResultData("screen:" + (was ? "on" : can ? "off" : "none"));
        }
        // 3.12: a shortcut removed from the phone (the TV has «Удалить ярлык» in the tile's menu)
        String scr = intent.getStringExtra("shortcutRemove");
        if (Shortcuts.isKey(scr)) Shortcuts.remove(context, scr);
        // 3.25: from the phone — a source as a tile, the app behind «ТВ», the app in the top bar
        String inp = intent.getStringExtra("inputFav");
        if (inp != null && !inp.isEmpty()) Shortcuts.addInput(context, inp);
        String tva = intent.getStringExtra("tvApp");
        if (tva != null && tva.matches("[A-Za-z0-9_.]*")) p.setTvApp(tva);
        String topa = intent.getStringExtra("topApp");
        if (topa != null && topa.matches("[A-Za-z0-9_.]*")) p.setTopApp(topa);
        if (intent.hasExtra("bigFocus")) p.setBigFocus(intent.getBooleanExtra("bigFocus", false));

        if (intent.hasExtra("wallpaper")) {
            if ("none".equals(intent.getStringExtra("wallpaper"))) Wallpaper.delete(context);
            p.bumpWallpaper(); // the phone wrote a new file (or removed it)
        }
        if (intent.hasExtra("liveWall")) {
            String lw = intent.getStringExtra("liveWall");
            if ("none".equals(lw)) LiveWall.delete(context);
            // 2.98: «more» — an extra video came (keep the newest), «extrasnone» — only the extra ones go
            if ("more".equals(lw)) LiveWall.trimExtras(context);
            if ("extrasnone".equals(lw)) LiveWall.clearExtras(context);
            // a new video (or none): the home screen picks it up. 3.18: not for the third and on:
            // they wait for their turn, and a batch from the phone restarted the playing one each time
            if (!"more".equals(lw) || LiveWall.count(context) <= 2) p.bumpWallpaper();
        }
        if (intent.hasExtra("liveRotate")) {
            p.setLiveRotate(intent.getBooleanExtra("liveRotate", false));
            p.bumpWallpaper();
        }
        if (intent.hasExtra("liveRotateMin")) p.setLiveRotateMin(intent.getIntExtra("liveRotateMin", 10));
        if (intent.hasExtra("liveWallOn")) p.setLiveWallOn(intent.getBooleanExtra("liveWallOn", true));
        if (intent.hasExtra("liveSound")) p.setLiveSound(intent.getBooleanExtra("liveSound", false));
        if (intent.hasExtra("liveVol")) p.setLiveVol(Math.max(0, Math.min(100, intent.getIntExtra("liveVol", 25))));

        String pin = intent.getStringExtra("pin");
        if (Pin.valid(pin)) p.setPin(pin);
        String[] kidsApps = intent.getStringArrayExtra("kidsApps");
        if (kidsApps != null) p.setKidsApps(new HashSet<>(clean(kidsApps)));
        if (intent.hasExtra("kids")) {
            boolean on = intent.getBooleanExtra("kids", false);
            final boolean was = p.kids();
            if (!on || p.hasPin()) p.setKids(on); // never lock without a PIN to get out
            if (!was && p.kids()) HomeKeyService.kidsNow(); // 2.85: what is on the screen now is checked too
        }
        // HomeActivity listens to SharedPreferences and redraws itself.
    }

    private static List<String> clean(String[] in) {
        List<String> out = new ArrayList<>();
        for (String s : in) {
            if (s != null && s.matches("[A-Za-z0-9_.]+") && !out.contains(s)) out.add(s);
        }
        return out;
    }
}
