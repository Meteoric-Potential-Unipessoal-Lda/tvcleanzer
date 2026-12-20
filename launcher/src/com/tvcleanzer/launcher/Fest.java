package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;

/**
 * 2.75 «Оформление»: a festive or themed look of the home screen — its colours, a greeting and
 * animated decorations (snow, a garland, frost, pictures). The owner's idea (20.12.2026: «чтобы на
 * телеке тоже были оформления… и можно было добавлять»).
 *
 * A look is DATA, not code: one JSON object (see {@link #BUILT_IN}). A new look is a new object
 * here, or a pack — a folder «fests/&lt;id&gt;/» in the launcher's files with «look.json» and its
 * pictures — which needs no new launcher. What a look may hold is the list of layer types in
 * {@link FestView}; a look that asks for a type this launcher does not know still shows, without it.
 *
 * {"id":"…","name":"…","greeting":"…",
 *  "colors":{"top":"#RRGGBB","bottom":"#…","accent":"#…","tile":"#…"},
 *  "dates":["12-20..01-02"],            // when «Авто» shows it (month-day, the year wraps)
 *  "layers":[{"type":"particles",…},…]}  // drawn in this order; "z":"front" goes over the tiles
 */
final class Fest {
    static final String AUTO = "auto", OFF = "off";

    final String id, name, greeting;
    final int top, bottom, accent, tile;
    final int[] from, to; // month * 100 + day
    final JSONArray layers;
    /** A pack's folder (its pictures), null for a built-in look. */
    final File dir;

    private Fest(JSONObject o, File dir) throws Exception {
        id = o.getString("id");
        // a built-in name is one of the launcher's own words and is said in its language
        name = dir == null ? T.t(o.getString("name")) : o.getString("name");
        String g = o.optString("greeting", "");
        greeting = dir == null && !g.isEmpty() ? T.t(g) : g;
        JSONObject c = o.getJSONObject("colors");
        top = Color.parseColor(c.getString("top"));
        bottom = Color.parseColor(c.getString("bottom"));
        accent = Color.parseColor(c.getString("accent"));
        tile = c.has("tile") ? Color.parseColor(c.getString("tile")) : Skin.mix(bottom, 0xFFFFFFFF, 0.08f);
        JSONArray d = o.optJSONArray("dates");
        int n = d == null ? 0 : d.length();
        from = new int[n];
        to = new int[n];
        for (int i = 0; i < n; i++) {
            String[] p = d.getString(i).split("\\.\\.");
            from[i] = md(p[0]);
            to[i] = md(p.length > 1 ? p[1] : p[0]);
        }
        layers = o.optJSONArray("layers") == null ? new JSONArray() : o.getJSONArray("layers");
        this.dir = dir;
    }

    private static int md(String s) {
        String[] p = s.trim().split("-");
        return Integer.parseInt(p[0]) * 100 + Integer.parseInt(p[1]);
    }

    private boolean onDate(int today) {
        for (int i = 0; i < from.length; i++) {
            if (from[i] <= to[i] ? today >= from[i] && today <= to[i] : today >= from[i] || today <= to[i]) return true;
        }
        return false;
    }

    // ── the looks that come with the launcher ───────────────────────────────────────────────────
    // Sizes are in pixels of a 1920-wide screen, speeds in such pixels a second.
    private static final String[] BUILT_IN = {
        "{'id':'newyear','name':'Новый год','greeting':'С Новым годом!',"
        + "'colors':{'top':'#07122B','bottom':'#15356B','accent':'#FFD166','tile':'#1B2C55'},"
        + "'dates':['12-20..01-05'],'layers':["
        + "{'type':'glow','count':14,'colors':['#6FA8FF'],'alpha':0.08,'size':[120,380],'speed':6},"
        + "{'type':'particles','shape':'dot','count':110,'size':[2,6],'speed':[20,70],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','shape':'flake','count':10,'size':[14,26],'speed':[14,30],'drift':26,'spin':0.4,'colors':['#FFFFFF'],'alpha':[0.4,0.7]},"
        + "{'type':'garland','z':'front','bulbs':24,'blink':1.3,'colors':['#FF5A5F','#FFD166','#4FD1A5','#5B8CFF']}]}",

        "{'id':'xmas','name':'Рождество','greeting':'Светлого Рождества',"
        + "'colors':{'top':'#1A0B0D','bottom':'#4A1A16','accent':'#F2C879','tile':'#3A1D1B'},"
        + "'dates':['01-06..01-08'],'layers':["
        + "{'type':'glow','count':18,'colors':['#FFB347','#FFD27A','#FF8A5B'],'alpha':0.10,'size':[100,340],'speed':5},"
        + "{'type':'fir','anchor':'right','height':560,'lights':34,'colors':['#FFD27A','#FF6B6B','#FFF1B8']},"
        + "{'type':'particles','shape':'spark','count':60,'size':[3,8],'speed':[-16,-6],'drift':20,'colors':['#FFE6B0'],'alpha':[0.2,0.75]},"
        + "{'type':'branches','z':'front','lights':9,'colors':['#FFD27A']}]}",

        // no dates: a season lasts months, and «Авто» must not repaint an owner's theme that long
        "{'id':'winter','name':'Зима','greeting':'',"
        + "'colors':{'top':'#0C1D33','bottom':'#4E7FB0','accent':'#BFE6FF','tile':'#254A72'},"
        + "'layers':["
        + "{'type':'glow','count':12,'colors':['#FFFFFF'],'alpha':0.06,'size':[240,600],'speed':4},"
        + "{'type':'frost','alpha':0.30},"
        + "{'type':'particles','shape':'dot','count':90,'size':[2,5],'speed':[16,50],'drift':14,'colors':['#FFFFFF'],'alpha':[0.3,0.9]},"
        + "{'type':'particles','shape':'flake','count':16,'size':[18,44],'speed':[10,26],'drift':30,'spin':0.3,'colors':['#FFFFFF'],'alpha':[0.35,0.75]}]}",
    };

    /** The built-in looks' words, named here so that the translations are made for them. */
    static String[] words() {
        return new String[]{T.t("Новый год"), T.t("Рождество"), T.t("Зима"), T.t("С Новым годом!"), T.t("Светлого Рождества")};
    }

    private static Fest[] list;

    /** Built-in looks first (a festive one before the season it falls in), then the packs. */
    static synchronized Fest[] all(Context c) {
        if (list != null) return list;
        ArrayList<Fest> out = new ArrayList<>();
        for (String s : BUILT_IN) {
            try { out.add(new Fest(new JSONObject(s.replace('\'', '"')), null)); }
            catch (Throwable t) { HomeKeyService.log("look: a built-in one is broken: " + t); }
        }
        try {
            File[] dirs = c == null ? null : new File(c.getFilesDir(), "fests").listFiles();
            if (dirs != null) for (File d : dirs) {
                File f = new File(d, "look.json");
                if (!f.isFile() || f.length() > 200_000) continue;
                try {
                    byte[] b = new byte[(int) f.length()];
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        int n = 0;
                        while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
                    }
                    Fest x = new Fest(new JSONObject(new String(b, "UTF-8")), d);
                    boolean dup = false;
                    for (Fest e : out) if (e.id.equals(x.id)) dup = true;
                    if (!dup) out.add(x);
                } catch (Throwable t) {
                    HomeKeyService.log("look: pack " + d.getName() + " not read: " + t);
                }
            }
        } catch (Throwable ignored) {}
        return list = out.toArray(new Fest[0]);
    }

    /** A pack was added or removed: read the list again. */
    static synchronized void reload() { list = null; cachedKey = null; }

    private static long todayAt;
    private static int todayIs;
    private static String cachedKey;
    private static Fest cached;

    /** The look to show now: the owner's choice, or with «Авто» the first one whose dates hold
     *  today; null — the plain theme. */
    static Fest active(Context c, String choice) {
        if (choice == null || OFF.equals(choice)) return null;
        // asked for many times a screen (every colour goes through it): the date is read twice a minute
        long up = android.os.SystemClock.uptimeMillis();
        if (up - todayAt > 30_000 || todayAt == 0) {
            Calendar now = Calendar.getInstance();
            todayIs = (now.get(Calendar.MONTH) + 1) * 100 + now.get(Calendar.DAY_OF_MONTH);
            todayAt = up;
        }
        int today = todayIs;
        String key = choice + "/" + today;
        synchronized (Fest.class) {
            if (key.equals(cachedKey) && list != null) return cached;
        }
        return find(c, choice, today, key);
    }

    private static Fest find(Context c, String choice, int today, String key) {
        Fest found = null;
        for (Fest f : all(c)) {
            if (AUTO.equals(choice) ? f.onDate(today) : f.id.equals(choice)) { found = f; break; }
        }
        synchronized (Fest.class) { cachedKey = key; cached = found; }
        return found;
    }

    Skin skin(Skin base) { return Skin.fest(base, this); }
}
