package com.tvcleanzer.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.Set;

/**
 * State for the TVCleanzer phone app, over ADB:
 *   content query --uri content://com.tvcleanzer.launcher.state/apps
 *   content query --uri content://com.tvcleanzer.launcher.state/settings
 *   content query --uri content://com.tvcleanzer.launcher.state/inputs
 *   content write --uri content://com.tvcleanzer.launcher.state/wallpaper < photo.jpg
 * Protected by android.permission.DUMP: ADB shell has it, ordinary apps don't.
 */
public class StateProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (getContext() == null) return null;
        Prefs p = new Prefs(getContext());
        p.ignoreLight = true; // 2.55: the stored choices, not what «Лёгкий режим» shows
        String path = uri.getLastPathSegment();
        if ("settings".equals(path)) {
            MatrixCursor c = new MatrixCursor(new String[]{"key", "value"});
            c.addRow(new Object[]{"skin", p.skin().id});
            c.addRow(new Object[]{"kids", p.kids() ? 1 : 0});
            c.addRow(new Object[]{"pin", p.hasPin() ? 1 : 0});
            c.addRow(new Object[]{"wallpaper", Wallpaper.exists(getContext()) ? 1 : 0});
            c.addRow(new Object[]{"liveWall", LiveWall.exists(getContext()) ? 1 : 0});
            c.addRow(new Object[]{"liveWallOn", p.liveWallOn() ? 1 : 0});
            // 2.98: how many live wallpapers there are and whether they take turns
            c.addRow(new Object[]{"liveWalls", LiveWall.count(getContext())});
            c.addRow(new Object[]{"liveRotate", p.liveRotate() ? 1 : 0});
            c.addRow(new Object[]{"liveRotateMin", p.liveRotateMin()});
            c.addRow(new Object[]{"liveSound", p.liveSound() ? 1 : 0});
            c.addRow(new Object[]{"version", version()});
            c.addRow(new Object[]{"passport", Policy.passport(getContext(), p)}); // 1.85
            c.addRow(new Object[]{"anim", p.anim()});
            c.addRow(new Object[]{"ringAccent", p.ringAccent() ? 1 : 0});
            c.addRow(new Object[]{"ringOff", p.ringOff() ? 1 : 0});
            c.addRow(new Object[]{"ringGlow", p.ringGlow() ? 1 : 0});
            c.addRow(new Object[]{"ringDot", p.ringDot() ? 1 : 0});
            c.addRow(new Object[]{"memLabel", p.memLabel() ? 1 : 0});
            c.addRow(new Object[]{"showClock", p.showClock() ? 1 : 0});
            c.addRow(new Object[]{"dateBold", p.dateBold() ? 1 : 0});
            c.addRow(new Object[]{"showCity", p.showCity() ? 1 : 0});
            c.addRow(new Object[]{"showSky", p.showSky() ? 1 : 0});
            c.addRow(new Object[]{"powerIcon", p.powerIcon() ? 1 : 0});
            c.addRow(new Object[]{"topBig", p.topBig() ? 1 : 0});
            c.addRow(new Object[]{"topLevel", p.topLevel() ? 1 : 0});
            c.addRow(new Object[]{"btBattery", p.btBattery() ? 1 : 0});
            c.addRow(new Object[]{"dockButtons", p.dockButtons() ? 1 : 0});
            c.addRow(new Object[]{"nowPlaying", p.nowPlaying() ? 1 : 0});
            c.addRow(new Object[]{"weatherFx", p.weatherFx() ? 1 : 0});
            c.addRow(new Object[]{"watchRow", p.watchRow() ? 1 : 0});
            c.addRow(new Object[]{"kidsLimit", KidsTime.limit(p)});
            c.addRow(new Object[]{"appLimits", p.sp.getString("appLimits", "")});
            c.addRow(new Object[]{"kidsBedFrom", KidsTime.bedFrom(p)});
            c.addRow(new Object[]{"kidsBedTo", KidsTime.bedTo(p)});
            c.addRow(new Object[]{"kidsWarn", KidsTime.warn(p)});
            c.addRow(new Object[]{"kidsUsedMin", KidsTime.usedMs(getContext(), p) / 60_000});
            // 2.53: the rest of the TV's settings, so the phone shows (and keeps) what is set here
            c.addRow(new Object[]{"nightMode", p.nightMode()});
            c.addRow(new Object[]{"nightLevel", p.nightLevel()});
            c.addRow(new Object[]{"nightFrom", p.nightFrom()});
            c.addRow(new Object[]{"nightTo", p.nightTo()});
            c.addRow(new Object[]{"freeOnHome", p.freeOnHome() ? 1 : 0});
            c.addRow(new Object[]{"gearTop", p.gearTop() ? 1 : 0});
            // 3.14: «Часы поверх приложений» from the phone too (it was on the TV only)
            c.addRow(new Object[]{"clockOver", p.clockOver() ? 1 : 0});
            c.addRow(new Object[]{"clockOverCorner", p.clockOverCorner()});
            c.addRow(new Object[]{"clockOverSize", p.clockOverSize()});
            c.addRow(new Object[]{"clockOverAlpha", p.clockOverAlpha()});
            c.addRow(new Object[]{"clockInk", p.clockInkIdx()});
            c.addRow(new Object[]{"watchSkip", android.text.TextUtils.join("|", p.watchSkipSet())}); // 3.21
            c.addRow(new Object[]{"clockOverSkip", android.text.TextUtils.join("|", p.clockOverSkipSet())}); // 3.17
            c.addRow(new Object[]{"lang", p.lang()});
            c.addRow(new Object[]{"homeHold", p.homeHold()});
            c.addRow(new Object[]{"nyCountdown", p.nyCountdown() ? 1 : 0});
            c.addRow(new Object[]{"liveFinish", p.liveFinish() ? 1 : 0});
            c.addRow(new Object[]{"sectionTitles", p.sectionTitles() ? 1 : 0});
            c.addRow(new Object[]{"appsGlass", p.appsGlass() ? 1 : 0});
            c.addRow(new Object[]{"gridTight", p.gridTight() ? 1 : 0}); // 3.22
            c.addRow(new Object[]{"gridGap", p.gridGap()}); // 3.24
            c.addRow(new Object[]{"bigFocus", p.bigFocus() ? 1 : 0}); // 3.25
            c.addRow(new Object[]{"tvApp", p.tvApp().isEmpty() ? "-" : p.tvApp()});
            c.addRow(new Object[]{"topApp", p.topApp().isEmpty() ? "-" : p.topApp()});
            c.addRow(new Object[]{"sortUse", p.sortUse() ? 1 : 0});
            c.addRow(new Object[]{"lanRemote", p.lanRemote() ? 1 : 0});
            c.addRow(new Object[]{"liveVol", p.liveVol()});
            c.addRow(new Object[]{"volSmooth", HomeKeyService.volumeFiltered(getContext(), p) ? 0 : 1});
            c.addRow(new Object[]{"keysMapped", p.keyMap().size()});
            c.addRow(new Object[]{"kidsOn", p.kids() ? 1 : 0});
            c.addRow(new Object[]{"updTell", p.updTell() ? 1 : 0});
            c.addRow(new Object[]{"light", p.lightOn() ? 1 : 0});
            c.addRow(new Object[]{"watchPos", p.watchPos()});
            c.addRow(new Object[]{"watchCompact", p.watchCompact() ? 1 : 0});
            c.addRow(new Object[]{"watchMax", p.watchMax()});
            c.addRow(new Object[]{"tiles", p.tileSize()});
            c.addRow(new Object[]{"wallDim", p.wallDim()});
            c.addRow(new Object[]{"panelDim", p.panelDim()});
            // 2.75: the look chosen, the one shown now, and what this TV has (id=name, …)
            c.addRow(new Object[]{"fest", p.festChoice()});
            c.addRow(new Object[]{"festSound", p.festSound() ? 1 : 0});
            c.addRow(new Object[]{"festVol", p.festVol()});
            c.addRow(new Object[]{"heroGlow", p.heroGlow()});
            c.addRow(new Object[]{"gridFav", p.gridFav()});
            c.addRow(new Object[]{"festOwn", p.festOwn() ? 1 : 0});
            c.addRow(new Object[]{"festDecor", p.festDecor() ? 1 : 0});
            Fest shown = p.fest();
            c.addRow(new Object[]{"festNow", shown == null ? "-" : shown.id});
            // 2.88: the shown look's parts for the phone: «name~shown name~0/1|…» (1: switched off)
            if (shown != null) {
                StringBuilder ps = new StringBuilder();
                java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
                for (int i = 0; i < shown.layers.length(); i++) {
                    org.json.JSONObject lo = shown.layers.optJSONObject(i);
                    String n = lo == null ? "" : lo.optString("name");
                    if (n.isEmpty() || !seen.add(n) || n.contains("|") || n.contains("~")) continue;
                    ps.append(ps.length() > 0 ? "|" : "").append(n).append('~').append(T.t(n).replace('|', ' ').replace('~', ' '))
                            .append('~').append(p.festHidden(shown.id, n) ? 1 : 0);
                }
                c.addRow(new Object[]{"festParts", ps.toString()});
            }
            StringBuilder fl = new StringBuilder();
            for (Fest f : Fest.all(getContext())) fl.append(fl.length() > 0 ? "|" : "").append(f.id).append('=').append(f.name.replace('|', ' ').replace(',', ' '));
            c.addRow(new Object[]{"fests", p.clean() ? "" : fl.toString()});
            c.addRow(new Object[]{"clean", p.clean() ? 1 : 0}); // 3.35
            c.addRow(new Object[]{"cinema", p.cinema() ? 1 : 0}); // 3.36
            c.addRow(new Object[]{"tilt", p.tilt() ? 1 : 0});
            c.addRow(new Object[]{"themeBg", p.themeBg()});
            c.addRow(new Object[]{"themeAccent", p.themeAccent()});
            c.addRow(new Object[]{"themeSel", p.themeSel()});
            c.addRow(new Object[]{"prayerOn", p.prayerOn() ? 1 : 0});
            c.addRow(new Object[]{"holOrth", p.holOrth() ? 1 : 0});
            c.addRow(new Object[]{"holCath", p.holCath() ? 1 : 0});
            c.addRow(new Object[]{"holEk", p.holEk() ? 1 : 0});
            c.addRow(new Object[]{"prayerMethod", p.prayerMethod()});
            c.addRow(new Object[]{"prayerHanafi", p.prayerHanafi() ? 1 : 0});
            c.addRow(new Object[]{"prayerSunrise", p.prayerSunrise() ? 1 : 0});
            c.addRow(new Object[]{"prayerSound", p.prayerSound()});
            c.addRow(new Object[]{"prayerBells", p.prayerBells()});
            c.addRow(new Object[]{"prayerFix", p.prayerFix()});
            c.addRow(new Object[]{"prayerAdj", p.prayerAdjText()});
            c.addRow(new Object[]{"prayerBg", p.prayerBg()});
            c.addRow(new Object[]{"prayerSize", p.prayerSize()});
            c.addRow(new Object[]{"prayerShift", p.prayerShift()});
            // 3.19: the phone shows «Гороскоп» only where this says so (Russian)
            c.addRow(new Object[]{"horoAvail", Horoscope.available(p) ? 1 : 0});
            c.addRow(new Object[]{"horoOn", p.horoOn() ? 1 : 0});
            c.addRow(new Object[]{"horoSigns", android.text.TextUtils.join("+", p.horoSigns())});
            c.addRow(new Object[]{"horoTopics", android.text.TextUtils.join("+", p.horoTopics())});
            c.addRow(new Object[]{"horoSize", p.horoSize()});
            c.addRow(new Object[]{"horoPlace", p.horoPlace()});
            c.addRow(new Object[]{"horoDx", p.horoDx()});
            c.addRow(new Object[]{"horoDy", p.horoDy()});
            c.addRow(new Object[]{"horoBg", p.horoBg()});
            c.addRow(new Object[]{"azan", Prayer.azanFile(getContext()) != null ? 1 : 0});
            c.addRow(new Object[]{"ambient", p.ambient() ? 1 : 0});
            c.addRow(new Object[]{"clock24", p.clock24() ? 1 : 0});
            c.addRow(new Object[]{"labels", p.labelsAlways() ? 1 : 0});
            c.addRow(new Object[]{"inputs", p.inputsPos()});
            c.addRow(new Object[]{"favCols", p.favCols()});
            c.addRow(new Object[]{"style", p.style()});
            c.addRow(new Object[]{"icons", p.icons()});
            c.addRow(new Object[]{"skinAuto", p.skinAuto()});
            c.addRow(new Object[]{"ambientSec", p.ambientSec()});
            c.addRow(new Object[]{"clockPos", p.clockPos()});
            c.addRow(new Object[]{"clockSize", p.clockSize()});
            c.addRow(new Object[]{"clockFont", p.clockFont()});
            c.addRow(new Object[]{"weatherCity", p.hasWeather() ? p.weatherCity() : "-"});
            c.addRow(new Object[]{"lat", p.weatherLat()});
            c.addRow(new Object[]{"lon", p.weatherLon()});
            c.addRow(new Object[]{"weatherErr", p.weatherError().isEmpty() ? "-" : p.weatherError()});
            c.addRow(new Object[]{"weatherAt", p.weatherTs()});
            c.addRow(new Object[]{"autostart", p.powerOn().isEmpty() ? "-" : p.powerOn()});
            c.addRow(new Object[]{"photos", Photos.count(getContext())});
            c.addRow(new Object[]{"photoSec", p.photoSec()});
            c.addRow(new Object[]{"music", Music.count(getContext())});
            c.addRow(new Object[]{"frameMusic", p.frameMusic() ? 1 : 0});
            c.addRow(new Object[]{"frameLive", p.frameLive() ? 1 : 0});
            c.addRow(new Object[]{"homePhotos", p.homePhotos() ? 1 : 0});
            c.addRow(new Object[]{"splash", p.splash() ? 1 : 0});
            c.addRow(new Object[]{"appsBelow", p.appsBelow() ? 1 : 0});
            c.addRow(new Object[]{"heroTitle", p.heroTitle() ? 1 : 0});
            c.addRow(new Object[]{"greeting", p.greeting() ? 1 : 0});
            c.addRow(new Object[]{"barClock", p.barClock()});
            c.addRow(new Object[]{"oneLine", p.oneLine() ? 1 : 0});
            c.addRow(new Object[]{"iconShape", p.iconShape()});
            c.addRow(new Object[]{"barStyle", p.barStyle()});
            c.addRow(new Object[]{"favAlign", p.favAlign()});
            c.addRow(new Object[]{"clockGlass", p.clockGlass() ? 1 : 0});
            c.addRow(new Object[]{"noLabels", p.noLabels() ? 1 : 0});
            c.addRow(new Object[]{"memPill", p.memPill() ? 1 : 0});
            c.addRow(new Object[]{"btPill", p.btPill() ? 1 : 0});
            c.addRow(new Object[]{"cleanBar", p.cleanBar() ? 1 : 0});
            c.addRow(new Object[]{"favBottom", p.favBottom() ? 1 : 0});
            c.addRow(new Object[]{"shelf", p.shelf()});
            c.addRow(new Object[]{"glassPct", p.glassPct()});
            c.addRow(new Object[]{"iconStyle", p.iconStyle()});
            c.addRow(new Object[]{"iconPlate", p.iconPlate()});
            c.addRow(new Object[]{"iconPlateRgb", p.iconPlateRgb()});
            c.addRow(new Object[]{"iconPlateAlpha", p.iconPlateAlpha()});
            c.addRow(new Object[]{"detCase", p.sp.getString(Detector.CASE, "").isEmpty() ? "-" : p.sp.getString(Detector.CASE, "")});
            c.addRow(new Object[]{"glassDigits", p.glassDigits() ? 1 : 0});
            c.addRow(new Object[]{"prevDream", p.prevDream().isEmpty() ? "-" : p.prevDream()});
            return c;
        }
        if ("backup".equals(path)) {
            MatrixCursor c = new MatrixCursor(new String[]{"data", "tag"}); // 3.36
            c.addRow(new Object[]{Backup.export(p), p.sp.getString(Backup.TAG, "-")});
            return c;
        }
        if ("tileart".equals(path)) {
            // 3.12: tiles with the owner's own picture, for the phone's «Своя картинка»
            MatrixCursor c = new MatrixCursor(new String[]{"key"});
            for (String k : TileArt.keys(getContext())) c.addRow(new Object[]{k});
            return c;
        }
        if ("photos".equals(path)) {
            // 2.29: the photo frame's photos, for the phone's «Выбрать фото» (thumbnails: openFile thumb/<name>)
            MatrixCursor c = new MatrixCursor(new String[]{"name", "size"});
            for (File f : Photos.list(getContext())) c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        }
        if ("inputs".equals(path)) {
            // HDMI/AV and «ТВ», for «when the TV is switched on, open …» on the phone (0.31+)
            MatrixCursor c = new MatrixCursor(new String[]{"id", "label"});
            for (Inputs.Item it : Inputs.load(getContext())) {
                c.addRow(new Object[]{it.id, it.label.replace('\n', ' ')});
            }
            return c;
        }
        // apps: label last, so commas in names don't break parsing on the phone
        MatrixCursor c = new MatrixCursor(new String[]{"pkg", "fav", "hidden", "kids", "label"});
        List<String> favs = p.favorites();
        Set<String> hidden = p.hidden();
        Set<String> kids = p.kidsApps();
        for (AppEntry a : AppEntry.loadAll(getContext())) {
            c.addRow(new Object[]{a.pkg, favs.indexOf(a.pkg), hidden.contains(a.pkg) ? 1 : 0,
                    kids.contains(a.pkg) ? 1 : 0, a.label.replace('\n', ' ')});
        }
        return c;
    }

    /** The phone streams a new background photo here ("w" only). */
    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String seg = uri.getLastPathSegment();
        java.util.List<String> parts = uri.getPathSegments();
        if (getContext() != null && !mode.contains("w") && parts.size() == 2 && "thumb".equals(parts.get(0))) {
            // 2.29: content read --uri …/thumb/<name>: a small copy of one photo for the phone
            File src = Photos.find(getContext(), parts.get(1));
            if (src == null) throw new FileNotFoundException(uri.toString());
            return ParcelFileDescriptor.open(Photos.thumb(getContext(), src), ParcelFileDescriptor.MODE_READ_ONLY);
        }
        if (getContext() != null && mode.contains("w") && "wallvideo".equals(seg)) {
            // «Живые обои» (0.61+); ConfigReceiver --es liveWall set redraws the home screen
            return ParcelFileDescriptor.open(LiveWall.internal(getContext()), ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() != null && mode.contains("w") && "wallvideomore".equals(seg)) {
            // 2.98: one more live wallpaper; ConfigReceiver --es liveWall more trims and redraws
            return ParcelFileDescriptor.open(LiveWall.newExtra(getContext()), ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() != null && mode.contains("w") && !parts.isEmpty() && "music".equals(parts.get(0))) {
            // a track for the photo frame (0.61+): .../music/<ext>; ConfigReceiver --es music added trims
            File f = Music.newFile(getContext(), parts.size() > 1 ? parts.get(1) : "mp3");
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() != null && mode.contains("w") && !parts.isEmpty() && "azan".equals(parts.get(0))) {
            // 2.08: the owner's azan for «Время намаза»: .../azan/<ext>, one file, the old one goes
            File f = Prayer.newAzanFile(getContext(), parts.size() > 1 ? parts.get(1) : "mp3");
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() != null && mode.contains("w") && parts.size() == 2 && "tileart".equals(parts.get(0))
                && parts.get(1).matches("[A-Za-z0-9_.]+")) {
            // 3.12: a tile's own picture; ConfigReceiver --es tileArt <key> then draws it
            return ParcelFileDescriptor.open(TileArt.file(getContext(), parts.get(1)), ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() != null && mode.contains("w") && "cast".equals(seg)) {
            // a photo / video for the TV screen, from the phone's remote (0.42+)
            return ParcelFileDescriptor.open(CastActivity.file(getContext()), ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        if (getContext() == null || !mode.contains("w") || !("wallpaper".equals(seg) || "photo".equals(seg))) {
            throw new FileNotFoundException(uri.toString());
        }
        // "photo": one more picture for the photo frame (ConfigReceiver --es photos added trims to MAX)
        File f = "photo".equals(seg) ? Photos.newFile(getContext()) : Wallpaper.internal(getContext());
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY
                | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
    }

    private int version() {
        try {
            return getContext().getPackageManager()
                    .getPackageInfo(getContext().getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    @Override public String getType(Uri uri) { return null; }
    /** 3.36: content insert --uri …/restore --bind data:s:<text> --bind tag:s:<n> [--bind other:i:1] */
    @Override public Uri insert(Uri uri, ContentValues v) {
        if (getContext() == null || v == null || !"restore".equals(uri.getLastPathSegment())) return null;
        Integer other = v.getAsInteger("other");
        String data = v.getAsString("data"), tag = v.getAsString("tag");
        if (data == null || tag == null) return null;
        return Backup.restore(getContext(), data, other != null && other == 1, tag) ? uri : null;
    }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
