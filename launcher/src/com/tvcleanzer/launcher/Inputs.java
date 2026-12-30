package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** TV inputs (HDMI, AV…) from the Android TV Input Framework, plus «ТВ»: the TV's own live TV. */
final class Inputs {
    static final class Item {
        final String id, label;
        /** Set for «ТВ» (opens the TV's live TV app); null for HDMI/AV (tuned by input id). */
        final Intent open;
        /** «ТВ»: ways to land on the antenna/cable itself, tried before [open]. Launching the TV
         *  app alone shows its last source — often HDMI 1 (an owner: «выбираю ТВ — включается
         *  HDMI 1»). */
        final List<Intent> first = new ArrayList<>();
        Item(String id, String label) { this(id, label, null); }
        Item(String id, String label, Intent open) { this.id = id; this.label = label; this.open = open; }
    }

    /** 2.96: something is plugged in and on at this input (HDMI with a signal). The TV says it
     *  through the Input Framework; not every firmware does: then nothing is lit, as before. */
    static boolean connected(Context c, String id) {
        if (Build.VERSION.SDK_INT < 24 || id == null || id.startsWith("tv:") || id.startsWith("vendor:")) return false;
        try {
            android.media.tv.TvInputManager tim = (android.media.tv.TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            return tim != null && tim.getInputState(id) == android.media.tv.TvInputManager.INPUT_STATE_CONNECTED;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Apps that may say they view a TV address and are not the TV's player. */
    private static final java.util.regex.Pattern NOT_PLAYERS = java.util.regex.Pattern.compile(
            "kinopoisk|\\.ivi\\.|okko|more\\.play|wink|rt\\.video|youtube|ytplayer|netflix|rutube|vkvideo|com\\.vk\\.|kion|mtstv|premier|ru\\.start|megogo|browser|chrome|explorer|filemanager");

    /** Opens [i]: the tuner channel / tuner input first, the TV app as the last resort. */
    /** 3.00: players of this request that are switched off or removed for this user
     *  (MATCH_DISABLED_COMPONENTS 0x200 also matches a whole app turned off with pm disable-user,
     *  MATCH_UNINSTALLED_PACKAGES 0x2000 one taken away with pm uninstall --user 0, as cleaning does). A Haier FF Pro (Android 14, MediaTek):
     *  every HDMI and AV gave «nobody answers; 0 other app(s)» — the TV's player was off. */
    private static String switchedOffPlayers(PackageManager pm, Intent std) {
        try {
            StringBuilder b = new StringBuilder();
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(std, 0x200 | 0x2000)) {
                if (ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                boolean on = true;
                try { on = pm.getApplicationInfo(p, 0).enabled; } catch (Throwable t) { on = false; }
                if (!on && b.indexOf(p) < 0) b.append(b.length() == 0 ? "" : ", ").append(p);
            }
            return b.length() == 0 ? "" : "; switched off: " + b;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 2.71: an intent in a few words, for the report. */
    private static String say(Intent t) {
        if (t == null) return "?";
        String who = t.getComponent() != null ? t.getComponent().flattenToShortString() : t.getPackage();
        return (who != null ? who : "anyone") + (t.getAction() != null ? " " + t.getAction() : "")
                + (t.getData() != null ? " " + t.getData() : "");
    }

    static boolean open(Context c, Item i) {
        if (i.open == null && i.id != null && i.id.startsWith("vendor:")) {
            Item v = vendorSources(c, i.id.substring(7));
            if (v == null) v = vendorSources(c, null);
            if (v == null) return false;
            i = v;
        }
        for (Intent t : i.first) {
            // 2.71: said in the report. This way was silent: «HDMI не работают» (a HARTENS) and
            // «кнопка TV не срабатывает» (two Sony) came with not a line about what was opened.
            try {
                c.startActivity(t);
                HomeKeyService.log("input " + i.id + ": opened the first way, " + say(t));
                return true;
            } catch (Throwable e) {
                HomeKeyService.log("input " + i.id + ": the first way refused (" + say(t) + ") — " + e.getClass().getSimpleName());
            }
        }
        Intent std = intent(i);
        if (i.open == null) {
            if (jmgo(c, i)) return true;
            PackageManager pm = c.getPackageManager();
            // 1.86: the TV's own player, not whatever installed app says it views such an address.
            // ES Explorer took the request on a HARPER 75Q850TS (MediaTek, Android 11): its windows
            // flashed at every input, and with it removed came «Не удалось открыть HDMI».
            // 2.67: Yandex TV — its own screen for an HDMI input first. Its «Эфир» also answers the
            // standard request below, as a system app, and shows its TV channels whatever the input
            // (YNDX-00102: «на любую кнопку включает ТВ»); the screen the remote's Source key opens is
            // SourcePlaybackActivity, and it needs Yandex's permission (asked for in the manifest).
            if (Build.VERSION.SDK_INT >= 24 && std.getData() != null
                    && android.media.tv.TvContract.isChannelUriForPassthroughInput(std.getData())) {
                for (Intent direct : directPlayers(c, std.getData(), i.label)) {
                    if (direct.getComponent() == null || !"com.yandex.tv.live".equals(direct.getComponent().getPackageName())
                            || direct.getAction() == null || !direct.getAction().startsWith("yandex.")) continue;
                    try {
                        c.startActivity(direct);
                        HomeKeyService.log("input " + i.id + ": Yandex's own screen (" + direct.getAction() + ")");
                        return true;
                    } catch (Throwable t) {
                        HomeKeyService.log("input " + i.id + ": Yandex's own screen refused — " + t.getClass().getSimpleName());
                    }
                }
            }
            java.util.List<android.content.pm.ResolveInfo> all = pm.queryIntentActivities(std, 0);
            String sys = null;
            for (android.content.pm.ResolveInfo ri : all) {
                if (ri.activityInfo != null && ri.activityInfo.applicationInfo != null
                        && (ri.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
                    // 2.62: a film service built into the firmware is not the TV's player. On a
                    // HARTENS (Yandex TV) every HDMI opened Кинопоиск: it is a system app there and
                    // says it views such addresses (an owner: «при выборе HDMI загружается КиноПоиск»)
                    if (NOT_PLAYERS.matcher(ri.activityInfo.packageName).find()) {
                        HomeKeyService.log("input " + i.id + ": " + ri.activityInfo.packageName + " answers but is not a TV player, skipped");
                        continue;
                    }
                    sys = ri.activityInfo.packageName;
                    break;
                }
            }
            if (sys != null) {
                try {
                    c.startActivity(new Intent(std).setPackage(sys));
                    HomeKeyService.log("input " + i.id + ": opened by " + sys);
                    return true;
                } catch (Throwable ignored) {}
            } else {
                // nobody of the TV's own answers: its known players by name, then as before
                for (String pkg : LIVE_TV) {
                    Intent t = new Intent(std).setPackage(pkg);
                    try {
                        if (pm.resolveActivity(t, 0) != null) { c.startActivity(t); return true; }
                    } catch (Throwable ignored) {}
                }
            }
            if (sys == null) {
                // Nobody answers the standard "view an input" (TCL G10: only Google TV's home
                // could open HDMI, our tiles bounced back). Hand the same request to the TV's
                // own player by name: TCL's TVActivity takes it (VIV, Smart TV Pro, tested).
                // 1.87: each of them in turn — one that refuses (not open to other apps) is skipped
                for (Intent direct : directPlayers(c, std.getData(), i.label)) {
                    String who = direct.getComponent() == null ? "?" : direct.getComponent().getShortClassName();
                    try {
                        c.startActivity(direct);
                        HomeKeyService.log("input " + i.id + ": handed to " + who + " (" + direct.getAction() + ")");
                        return true;
                    } catch (Throwable t) {
                        // in the report: a terminal on a phone could not get this out of a Dexp's owner
                        HomeKeyService.log("input " + i.id + ": " + who + " refused — " + t.getClass().getSimpleName());
                    }
                }
                HomeKeyService.log("input " + i.id + ": nobody of the TV's own answers; " + all.size() + " other app(s)"
                        + switchedOffPlayers(pm, std));
            }
        }
        try {
            c.startActivity(std);
            return true;
        } catch (Throwable e) {
            // 1.91: nobody opened the input itself — the firmware's own source screen at least,
            // not «Не удалось открыть HDMI» (HARPER 75Q850TS)
            if (i.open == null) {
                Item v = vendorSources(c, null);
                if (v != null) {
                    try {
                        c.startActivity(v.open);
                        HomeKeyService.log("input " + i.id + ": the TV's own source screen instead, " + v.id);
                        return true;
                    } catch (Throwable t) {
                        HomeKeyService.log("input " + i.id + ": " + v.id + " refused — " + t.getClass().getSimpleName());
                    }
                }
            }
            return false;
        }
    }

    /** 3.31: JMGO projectors: nobody answers «view an input», their own screen takes the input's name
     *  (aerial-tv issue 1481, a JMGO H931: com.jmgo.tv/.MainActivity, inputSrc=HDMI2). The other
     *  half of their firmwares carries com.sparkle.* names (O90A, Grant Manukyan, 30.12.2026). */
    private static boolean jmgo(Context c, Item i) {
        if (BootReceiver.hippo(c) == null) return false;
        String src = jmgoSource(i.label, i.id);
        if (src == null) return false;
        for (String p : new String[]{"com.jmgo.tv", "com.sparkle.tv"}) {
            for (String cls : new String[]{p + ".MainActivity", "com.jmgo.tv.MainActivity"}) {
                try {
                    c.startActivity(new Intent().setComponent(new android.content.ComponentName(p, cls))
                            .putExtra("inputSrc", src).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.log("input " + i.id + ": JMGO's own screen, " + p + "/" + cls + " " + src);
                    return true;
                } catch (Throwable t) {
                    HomeKeyService.log("input " + i.id + ": " + p + "/" + cls + " — " + t.getClass().getSimpleName());
                }
            }
        }
        return false;
    }

    /** «HDMI2» from the label, else from MediaTek's number (HW5 = HDMI 1); null: not an HDMI. */
    static String jmgoSource(String label, String id) {
        if (id == null || !id.toLowerCase(java.util.Locale.ROOT).contains("hdmi")) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)hdmi\\s*(\\d)").matcher(label == null ? "" : label);
        if (m.find()) return "HDMI" + m.group(1);
        m = java.util.regex.Pattern.compile("/HW(\\d+)$").matcher(id);
        if (m.find()) {
            int n = Integer.parseInt(m.group(1)) - 4;
            if (n >= 1 && n <= 4) return "HDMI" + n;
        }
        return null;
    }

    /** Players that open an input when asked by name, with the passthrough URI as data. */
    private static final String[][] DIRECT = {
            {"com.tcl.tv", "com.tcl.tv.TVActivity"},
            // 1.85, untested: Yandex TV shows an input in this activity when the remote's Source
            // key picks one, and nobody answers the standard request there («Не удалось открыть
            // Кабельное ТВ», Dexp U43G9000CG, Android 9). Refused → we fall through as before.
            // 1.87: with Yandex's own action, as its «Настройки и входы» panel starts it (seen on the
            // Dexp: act=yandex.intent.action.TV_SOURCE_PLAYBACK cmp=…SourcePlaybackActivity, has
            // extras — their names are not known yet, the usual ones are sent)
            {"com.yandex.tv.live", "com.yandex.tv.live.playback.SourcePlaybackActivity", "yandex.intent.action.TV_SOURCE_PLAYBACK"},
            {"com.yandex.tv.live", "com.yandex.tv.live.playback.SourcePlaybackActivity"},
            // 1.86, untested: MediaTek's Live TV, the player of HARPER / Dexp and other MTK sets
            {"com.mediatek.wwtv.tvcenter", "com.mediatek.wwtv.tvcenter.nav.TurnkeyUiMainActivity"},
            // 2.26: Xiaomi's China firmware (MiTV «baymax», MediaTek): its source menu starts
            // ExternalSourceActivity with Xiaomi's own PLAY action (seen in a tester's log; the
            // extras' names are not known yet, the usual ones are sent). Refused → as before.
            {"com.xiaomi.mitv.tvplayer", "com.xiaomi.mitv.tvplayer.ExternalSourceActivity", "com.xiaomi.mitv.tvplayer.PLAY"},
    };

    /** 2.27: Xiaomi's own number for an input (its log: HDMI1 = 23, HDMI2 = 24, HDMI3 = 25,
     *  TV = 1, AV = 2), from the input's label; -1 if not known. */
    static int xiaomiSource(String label, String id) {
        if (label != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)hdmi\\s*(\\d)").matcher(label);
            if (m.find()) return 22 + Integer.parseInt(m.group(1));
            if (label.trim().equalsIgnoreCase("AV")) return 2;
        }
        // a renamed input («Приставка»): MediaTek's HW5 / HW6 / HW7 are HDMI 1 / 2 / 3 (same log)
        if (id != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("/HW(\\d+)$").matcher(id);
            if (m.find()) { int n = Integer.parseInt(m.group(1)) - 4; if (n >= 1 && n <= 4) return 22 + n; }
        }
        return -1;
    }

    private static List<Intent> directPlayers(Context c, android.net.Uri data, String label) {
        List<Intent> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        for (String[] d : DIRECT) {
            Intent i = new Intent(d.length > 2 ? d[2] : Intent.ACTION_VIEW, data)
                    .setComponent(new android.content.ComponentName(d[0], d[1]))
                    // a running player keeps its input when the request only reaches onNewIntent:
                    // start it afresh (tested: worked only after the player was closed)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            // the input id as an extra too: some builds read it from there (tested to work as well)
            String id = Build.VERSION.SDK_INT >= 24 && android.media.tv.TvContract.isChannelUriForPassthroughInput(data)
                    && data.getPathSegments().size() > 1
                    ? data.getPathSegments().get(1) : null;
            if (id != null) {
                i.putExtra("inputId", id);
                i.putExtra("android.media.tv.extra.INPUT_ID", id);
                if (d.length > 2) for (String k : new String[]{"input_id", "INPUT_ID", "sourceId", "source_id", "tv_input_id", "input", "source", "inputSource"}) i.putExtra(k, id);
                // 2.67: the names found in Yandex's own player (an owner's magritte, 16.12.2026); which
                // of them it reads is not known — the start itself was refused until 2.67 (see the manifest)
                if ("com.yandex.tv.live".equals(d[0])) {
                    i.putExtra("com.yandex.devices.ITEM_INPUT_ID", id);
                    i.putExtra("hdmi_input_id", id);
                }
            }
            if ("com.xiaomi.mitv.tvplayer".equals(d[0])) {
                int src = xiaomiSource(label, id);
                if (src > 0) for (String k : new String[]{"source", "input", "inputSource", "sourceType", "source_type", "src"}) i.putExtra(k, src);
            }
            try {
                if (pm.resolveActivity(i, 0) != null) out.add(i);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    /** The first channel of the TV's tuner (needs READ_EPG_DATA, granted by the phone app over
     *  ADB; without it the query fails and we fall back). */
    private static Intent firstChannel(Context c, String tunerId, String pkg) {
        if (tunerId == null) return null;
        android.database.Cursor cur = null;
        try {
            cur = c.getContentResolver().query(TvContract.buildChannelsUriForInput(tunerId),
                    new String[]{TvContract.Channels._ID}, TvContract.Channels.COLUMN_BROWSABLE + "=1",
                    null, null);
            if (cur == null || !cur.moveToFirst()) {
                if (cur != null) cur.close();
                cur = c.getContentResolver().query(TvContract.buildChannelsUriForInput(tunerId),
                        new String[]{TvContract.Channels._ID}, null, null, null);
            }
            if (cur == null || !cur.moveToFirst()) return null;
            // 1.73: started afresh — a player left on HDMI took the channel only in onNewIntent
            // and stayed on HDMI (Rustem: «после HDMI обратно на эфир не выходит»)
            Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUri(cur.getLong(0)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            if (pkg != null) i.setPackage(pkg);
            return i;
        } catch (Throwable t) {
            return null;
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
    }

    /** Live TV apps of common firmwares, tried after whatever answers "view a channel". */
    private static final String[] LIVE_TV = {
            "com.mediatek.wwtv.tvcenter", "com.google.android.tv", "com.android.tv", "com.sony.dtv.tvx",
            "org.droidtv.playtv", "com.xiaomi.mitv.tvplayer", "com.droidlogic.tvsource", "com.tcl.tv",
            // Sber (Салют ТВ / StarOS): «Смотреть ТВ» — starlivetv (an owner's Sber TV, CVTE am30ah:
            // no «ТВ» in our launcher, the stock one had it); Yandex TV: «Эфир»
            "ru.sberdevices.starlivetv", "ru.sberdevices.tv", "com.yandex.tv.live",
            // 2.72: Cultraview boards (Vekta, CV9256): the tuner's own player
            "com.cultraview.livetv",
    };

    /** 2.72: players the firmware starts by name, with no launch entry of their own (see [launch]). */
    // 2.85: Salute TV's «Смотреть ТВ» too (january73, 4PDA #143–145: a Sber TV on a MediaTek board — the
    // list «Что открывать по „ТВ“» offered tvcenter and ru.sberdevices.tv, and not starlivetv, the one
    // that shows the broadcast there: it has no launch entry on that firmware)
    private static final Set<String> NO_ENTRY = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.cultraview.livetv", "ru.sberdevices.starlivetv"));
    private static final Set<String> noEntrySaid = new java.util.HashSet<>();

    /** Package names that look like a live TV app on firmwares we don't know yet. */
    private static final java.util.regex.Pattern LIVE_LIKE = java.util.regex.Pattern.compile(
            "livetv|tvplayer|tvcenter|tv\\.live|\\.live$|\\.dtv\\.|atvplayer|tvview", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** How to open [p]: its TV or phone launcher entry, else its first exported main screen
     *  (live TV apps of some firmwares have no icon of their own — only the stock home opens them). */
    private static Intent launch(PackageManager pm, String p) {
        Intent i = null;
        try {
            if (Build.VERSION.SDK_INT >= 21) i = pm.getLeanbackLaunchIntentForPackage(p);
            if (i == null) i = pm.getLaunchIntentForPackage(p);
            if (i == null) {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).setPackage(p), 0)) {
                    if (ri.activityInfo == null || !ri.activityInfo.exported) continue;
                    i = new Intent(Intent.ACTION_MAIN)
                            .setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
                    break;
                }
            }
            // 2.72: a player with no «main» entry at all, started by the firmware by its name
            // (Vekta LD-32SF4850BS, Cultraview: com.cultraview.livetv/.MainActivity, opened only
            // by com.cultraview.tvboot — «ТВ» offered ТВ24 alone and autostart into TV had
            // nothing to start). Its exported screen, «Main…» first. Only for the players named in
            // NO_ENTRY: a firmware's nameless «…livetv» service picked this way would become
            // «ТВ» on TVs where another app is the right one today.
            if (i == null && NO_ENTRY.contains(p)) {
                android.content.pm.ActivityInfo pick = null;
                android.content.pm.PackageInfo pi = pm.getPackageInfo(p, PackageManager.GET_ACTIVITIES);
                if (pi.activities != null) for (android.content.pm.ActivityInfo ai : pi.activities) {
                    if (!ai.exported || !ai.enabled) continue;
                    if (pick == null) pick = ai;
                    if (ai.name.endsWith(".MainActivity")) { pick = ai; break; }
                }
                if (pick != null) i = new Intent().setClassName(pick.packageName, pick.name);
                if (noEntrySaid.add(p)) {
                    HomeKeyService.log(pick != null ? "tv: " + p + " has no launch entry, opened by its screen " + pick.name
                            : "tv: " + p + " has no screen other apps may open (" + (pi.activities == null ? 0 : pi.activities.length) + " in all)");
                }
            }
        } catch (Throwable ignored) {}
        return i;
    }

    private Inputs() {}

    /** Our own TV input (TclInput, switched on on TCL for the boot start): never a source. */
    private static boolean ours(Context c, TvInputInfo info) {
        try {
            return info.getServiceInfo() != null && c.getPackageName().equals(info.getServiceInfo().packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 1.83: the TV's own tuner, not an app's. VLC and VK Video register «channel preview»
     *  inputs that Android types as tuners too; VLC came first on a MiTV-MSSP1, and «ТВ» tried
     *  to open it — the player fell back to the last HDMI (Рустем: «ТВ» stayed on HDMI 1, while
     *  the passthrough of the MediaTek tuner, HW0 or HW5, switched to the antenna at once). */
    private static boolean realTuner(Context c, TvInputInfo info) {
        if (ours(c, info) || info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_TUNER) return false;
        // 1.85: nor a screen receiver. TCL ships AirPlay as a system input typed as a tuner; it
        // came first on a 55C6K and «ТВ» opened AirPlay instead of the channels (two owners
        // the day 1.83 went out).
        return !screenReceiver(info) && system(info);
    }

    private static boolean screenReceiver(TvInputInfo info) {
        String id = String.valueOf(info.getId()).toLowerCase(java.util.Locale.ROOT);
        for (String no : new String[]{"airplay", "cast", "mirror", "miracast", "dlna", "homekit"})
            if (id.contains(no)) return true;
        return false;
    }

    private static boolean system(TvInputInfo info) {
        try {
            android.content.pm.ServiceInfo si = info.getServiceInfo();
            return si != null && si.applicationInfo != null
                    && (si.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String lastSaid;

    static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        boolean tuner = false;
        String tunerId = null;
        try {
            TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            if (tim != null) {
                // 2.57: a device on HDMI-CEC (an Xbox) is its own input, a child of its HDMI port:
                // the source showed twice («Xbox» and «HDMI 2», Xiaomi MOOQ0, Николай). The port
                // stays, the child is left out when its parent is listed too.
                java.util.Set<String> ids = new java.util.HashSet<>();
                for (TvInputInfo info : tim.getTvInputList()) ids.add(info.getId());
                // 3.00: the whole list into the report, once per change — a Xiaomi MiTV4-ANSM0
                // (Android 6) showed only «HDMI 2» of its three ports, and nothing said why
                StringBuilder said = new StringBuilder();
                for (TvInputInfo info : tim.getTvInputList()) {
                    CharSequence sl = null;
                    try { sl = info.loadLabel(c); } catch (Throwable ignored) {}
                    boolean hid = false;
                    try { hid = Build.VERSION.SDK_INT >= 24 && info.isHidden(c); } catch (Throwable ignored) {}
                    said.append(said.length() == 0 ? "" : " | ").append(info.getId()).append(" «").append(sl)
                            .append("» type ").append(info.getType()).append(info.isPassthroughInput() ? " pass" : "")
                            .append(info.getParentId() != null ? " parent " + info.getParentId() : "")
                            .append(hid ? " hidden" : "");
                }
                if (!said.toString().equals(lastSaid)) {
                    lastSaid = said.toString();
                    HomeKeyService.log("tv inputs: " + (said.length() == 0 ? "none" : said));
                }
                for (TvInputInfo info : tim.getTvInputList()) {
                    if (ours(c, info)) continue; // 1.43: TclInput
                    if (info.getParentId() != null && ids.contains(info.getParentId())) continue;
                    if (!info.isPassthroughInput()) {
                        if (realTuner(c, info)) {
                            tuner = true;
                            if (tunerId == null) tunerId = info.getId();
                        }
                        continue; // tuners and apps: reached through «ТВ» below
                    }
                    // isHidden: Android 7+; on 5–6 it threw and the whole list came out empty
                    if (Build.VERSION.SDK_INT >= 24 && info.isHidden(c)) continue;
                    CharSequence l = null;
                    if (Build.VERSION.SDK_INT >= 24) l = info.loadCustomLabel(c);
                    if (l == null || l.length() == 0) l = info.loadLabel(c);
                    out.add(new Item(info.getId(), l == null ? T.t("Вход") : l.toString()));
                }
            }
        } catch (Throwable ignored) {}
        // «ТВ» first: owners looked for the antenna among the sources (a chat question; the
        // CVTE service-menu code is typed in the picture settings while a TV source plays).
        // 1.90: HDMI 1, 2, 3, 4 — in the order of their numbers. The TV lists its inputs as it
        // likes («ТВ, HDMI 3, HDMI 4, HDMI 1, HDMI 2», an owner: «раз 10 уже писал»). Inputs of one
        // kind are put by number where the first of them stood; the kinds keep the TV's order.
        try {
            final List<String> kinds = new ArrayList<>();
            for (Item it : out) { String k = it.label.replaceAll("\\d+", "#"); if (!kinds.contains(k)) kinds.add(k); }
            java.util.Collections.sort(out, (x, y) -> {
                int kx = kinds.indexOf(x.label.replaceAll("\\d+", "#")), ky = kinds.indexOf(y.label.replaceAll("\\d+", "#"));
                if (kx != ky) return kx - ky;
                return Long.compare(num(x.label), num(y.label));
            });
        } catch (Throwable ignored) {}
        // 1.90: TVs that keep their inputs to themselves. A HiSilicon / CVTE set (HiDPT SMART_TV,
        // Android 9) lists nothing in Android's TV input service; its Source key opens the
        // firmware's own screen, started as MAIN + TV_HOME (seen: com.cvte.tv.setting/
        // .TvSettingActivity). With no input of our own to show, that screen is offered as «Источник».
        if (out.isEmpty()) {
            Item v = vendorSources(c, null);
            if (v != null) out.add(v);
        }
        Item tv = tunerId == null ? tv(c, tuner) : tv(c, tuner, tunerId);
        if (tv != null) out.add(0, tv);
        // 2.26: the TV lists only its HDMI inputs to apps, its antenna, AV, YPbPr, SCART and VGA
        // live in the firmware's own source screen (a CVTE/MStar set on Android 7: «после
        // установки лаунчера пропадают кнопки выбора источника, кроме hdmi»). Offer that screen too.
        if (tv == null && !out.isEmpty() && (out.get(0).id == null || !out.get(0).id.startsWith("vendor:"))) {
            Item v = vendorSources(c, null);
            if (v != null) out.add(new Item(v.id, T.t("Все источники (ТВ, AV…)"), v.open));
        }
        return out;
    }

    /** The firmware's own «choose a source» screen as an item; [only] = the component kept in
     *  its id (for autostart and mapped keys), null = whichever system app answers. */
    static Item vendorSources(Context c, String only) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.TV_HOME");
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                if ((ri.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0) continue;
                if (ri.activityInfo.packageName.equals(c.getPackageName())) continue;
                // 2.22: only a TV's own source screen. On an Android box (no inputs of its own)
                // a file manager answered TV_HOME, and «Источник» opened it (a tester, a box on a
                // Samsung: «при нажатии на источник открывается файловый менеджер»)
                if (!looksLikeSources(ri.activityInfo.packageName + "/" + ri.activityInfo.name)) continue;
                android.content.ComponentName cn = new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                if (only != null && !only.equals(cn.flattenToShortString())) continue;
                Intent open = new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.TV_HOME")
                        .setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                // 1.91: named for what it is. On the HiDPT this screen is the TV's own picture — it shows
                // the last input at once, and its list of inputs is a panel inside it that only the
                // remote's Source key brings up (focus stays in TvSettingActivity with the list open)
                return new Item("vendor:" + cn.flattenToShortString(), T.t("ТВ / HDMI"), open);
            }
            // 1.91: source screens known by name, where the firmware starts them without any action
            // (HARPER 75Q850TS, Cultraview: its Source key → com.cultraview.setting/.SourceActivity)
            for (String[] k : VENDOR_SOURCES) {
                android.content.ComponentName cn = new android.content.ComponentName(k[0], k[0] + k[1]);
                if (only != null && !only.equals(cn.flattenToShortString())) continue;
                try {
                    android.content.pm.ActivityInfo ai = pm.getActivityInfo(cn, 0);
                    if (ai == null || !ai.exported || !ai.enabled) continue;
                } catch (Throwable t) {
                    continue;
                }
                return new Item("vendor:" + cn.flattenToShortString(), T.t("Источник"),
                        new Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean looksLikeSources(String cmp) {
        String l = cmp.toLowerCase(java.util.Locale.US);
        for (String bad : new String[]{"file", "explorer", "manager", "gallery", "music", "video", "browser", "launcher", "home.", "market"})
            if (l.contains(bad) && !l.contains("tvsetting") && !l.contains("source")) return false;
        for (String good : new String[]{"tv", "source", "input", "hdmi", "setting", "cvte", "mstar", "mediatek", "cultraview", "hisense", "skyworth"})
            if (l.contains(good)) return true;
        return false;
    }

    private static final String[][] VENDOR_SOURCES = {
            {"com.cultraview.setting", ".SourceActivity"},
    };

    private static long num(String label) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(label);
        try { return m.find() ? Long.parseLong(m.group()) : 0; } catch (Throwable t) { return 0; }
    }

    /** «ТВ» with its tuner looked up again (for the remote's TV key and autostart). */
    static Item tv(Context c, boolean tuner) {
        String tunerId = null;
        try {
            TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            if (tim != null) for (TvInputInfo info : tim.getTvInputList()) {
                if (ours(c, info)) continue;
                if (realTuner(c, info)) { tunerId = info.getId(); break; }
            }
            // 1.91: no tuner of the usual kind — the firmware may list its tuner among the
            // inputs (MiTV-MSSP0, Android 9: «ТВ» opened the player on the last source, AV,
            // «Нет сигнала», while the same «ТВ» in the list of inputs showed the cable)
            if (tunerId == null && tim != null) for (TvInputInfo info : tim.getTvInputList()) {
                if (ours(c, info) || !info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_TUNER) continue;
                if (screenReceiver(info) || !system(info)) continue;
                tunerId = info.getId();
                HomeKeyService.log("tv: the tuner is listed as an input, " + tunerId);
                break;
            }
        } catch (Throwable ignored) {}
        return tv(c, tuner || tunerId != null, tunerId);
    }

    /** The app that shows live TV: whoever handles "view a channel", else a known one when
     *  the TV has a tuner. Null on boxes without either. */
    static final String SBER_LIVE = "ru.sberdevices.starlivetv";

    private static Item tv(Context c, boolean tuner, String tunerId) {
        try {
            PackageManager pm = c.getPackageManager();
            Set<String> cand = new LinkedHashSet<>();
            // the owner's own choice first (long OK on «ТВ»): on a Sber TV the app found by itself
            // opened but never showed the broadcast (#22)
            String own = new Prefs(c).tvApp();
            if (!own.isEmpty()) cand.add(own);
            // 2.59: then the one written for this very TV (Quirks), before the ones found by themselves
            String ruled = Quirks.get(c, Quirks.TV_APP);
            if (ruled != null && !ruled.isEmpty()) cand.add(ruled);
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(TvContract.buildChannelUri(1), TvContract.Channels.CONTENT_ITEM_TYPE);
            for (ResolveInfo ri : pm.queryIntentActivities(view, 0)) {
                if (!ri.activityInfo.packageName.equals(c.getPackageName())) cand.add(ri.activityInfo.packageName);
            }
            if (tuner || !cand.isEmpty()) {
                for (String p : LIVE_TV) cand.add(p);
                // unknown firmwares: installed apps named like a live TV player
                try {
                    for (android.content.pm.ApplicationInfo ai : pm.getInstalledApplications(0)) {
                        if (LIVE_LIKE.matcher(ai.packageName).find() && !ai.packageName.equals(c.getPackageName())) cand.add(ai.packageName);
                    }
                } catch (Throwable ignored) {}
            }
            // 2.85: KONKA / DEXP on MStar, Android 6 (F55D8100K, Artur Shikhov, 21.12.2026): the firmware
            // has no TV input service at all («Can't find service: tv_input»), so no input and no tuner is
            // seen, and the remote's Source key (178) does nothing over a home that is not KONKA's. The
            // TV and its sources live in a screen of the stock home; opened by its name it shows the last
            // source (terminal, tested by the owner: «включился hdmi»). The owner's own choice still wins.
            if (own.isEmpty()) {
                Intent k = konkaTv(pm);
                if (k != null) return new Item("tv:" + KONKA_HOME, T.t("ТВ"), k);
            }
            // 2.89: SaluteTV / Sber (at30a6, CVTE on Amlogic, Android 13; viper inc, 22.12.2026). The
            // broadcast lives in Sber's own player, which has no launcher entry: «ТВ» fell through to
            // the TV settings app and showed the last source («HDMI3»). Sber's own home opens it with
            // VIEW livetv://playback/channel (caught on the owner's TV with dumpsys activity recents);
            // the same request is made here. The owner's own choice still wins.
            if (own.isEmpty()) {
                Intent sber = new Intent(Intent.ACTION_VIEW, Uri.parse("livetv://playback/channel"))
                        .setPackage(SBER_LIVE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (!pm.queryIntentActivities(sber, 0).isEmpty()) {
                    HomeKeyService.log("tv: " + SBER_LIVE + " by livetv://playback/channel");
                    return new Item("tv:" + SBER_LIVE, T.t("ТВ"), sber);
                }
            }
            for (String p : cand) {
                Intent i = launch(pm, p);
                if (i != null) {
                    Item item = new Item("tv:" + p, T.t("ТВ"), i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    // 3.25: the owner gave «ТВ» to an app that is no TV player (Artem Teplov:
                    // Кинопоиск with its channels): just opened, never handed the tuner
                    if (p.equals(own) && !tvCandidates(c).contains(p)) return item;
                    Intent ch = firstChannel(c, tunerId, p);
                    if (ch != null && !pm.queryIntentActivities(ch, 0).isEmpty()) item.first.add(ch);
                    // 1.93: MediaTek's player with no channels in Android's own list (Xiaomi keeps
                    // them to itself): asked for «the channels», not for the tuner as an input.
                    // Asked for the input (1.83–1.92) it showed the broadcast and stayed in its
                    // HDMI mode — no channel switching, an HDMI menu (MiTV-MSSP1, three owners and
                    // a store review). «The channels» put it into TV mode at once (terminal, tested).
                    if (ch == null && "com.mediatek.wwtv.tvcenter".equals(p)) {
                        Intent all = new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI)
                                .setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        if (!pm.queryIntentActivities(all, 0).isEmpty()) {
                            item.first.add(all);
                            HomeKeyService.log("tv: " + p + " is asked for the channels");
                        }
                    }
                    // 3.02: never on Philips. Its player took the tuner's passthrough address as an
                    // unknown source: a black screen, «Other», the channel keys dead (TPM171E,
                    // Roman, every morning on the «ТВ» autostart). Started as itself, it plays the
                    // last channel, as the remote's Source key does.
                    if (tunerId != null && !"org.droidtv.playtv".equals(p)) {
                        // the tuner as an input: MediaTek / AOSP Live TV switch the source to it
                        // 1.91: handed to the player as it is, not started afresh. A MiTV-MSSP0
                        // (Android 9) with its player cleared first fell out to the home screen and
                        // stayed on the last source («Нет сигнала», AV); the same request without
                        // the clearing brought the cable back, on HW0 and on HW5 (terminal, tested).
                        Intent src = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(tunerId))
                                .setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        if (!pm.queryIntentActivities(src, 0).isEmpty()) item.first.add(src);
                    }
                    return item;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final String KONKA_HOME = "com.konka.leanback.trunk";

    /** KONKA's own TV screen, when this firmware has it and lets other apps open it. */
    static Intent konkaTv(PackageManager pm) {
        try {
            android.content.pm.ActivityInfo ai = pm.getActivityInfo(
                    new android.content.ComponentName(KONKA_HOME, KONKA_HOME + ".app.TvActivity"), 0);
            if (ai != null && ai.exported && ai.enabled) {
                return new Intent().setClassName(KONKA_HOME, ai.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Every app that could be the live TV here, for the owner to pick from (long OK on «ТВ»):
     *  whoever handles "view a channel", the known live TV apps, the ones named like one. */
    static List<String> tvCandidates(Context c) {
        List<String> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Set<String> cand = new LinkedHashSet<>();
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(TvContract.buildChannelUri(1), TvContract.Channels.CONTENT_ITEM_TYPE);
            for (ResolveInfo ri : pm.queryIntentActivities(view, 0)) cand.add(ri.activityInfo.packageName);
            for (String p : LIVE_TV) cand.add(p);
            try {
                for (android.content.pm.ApplicationInfo ai : pm.getInstalledApplications(0)) {
                    if (LIVE_LIKE.matcher(ai.packageName).find()) cand.add(ai.packageName);
                }
            } catch (Throwable ignored) {}
            cand.remove(c.getPackageName());
            for (String p : cand) if (launch(pm, p) != null) out.add(p);
        } catch (Throwable ignored) {}
        return out;
    }

    static Intent intent(Item i) {
        if (i.open != null) return i.open;
        return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(i.id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
