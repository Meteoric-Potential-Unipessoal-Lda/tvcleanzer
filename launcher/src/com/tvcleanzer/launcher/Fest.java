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
    /** 2.76: frames a second the look asks for (a heavy picture asks for fewer). */
    final int fps;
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
        fps = o.optInt("fps", 30);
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
        // 2.77: the looks are photographs now, with cut-out things moving over them (snowflakes, leaves,
        // petals, bats, bursts) and the photo's own lights alive («ты сделал всё реалистично? или вот так
        // игрушечно?»). The pictures are res/drawable-nodpi/fx_*; "pts" are places in the 1920×1080 photo.
        // 2.76: the New Year's night itself — before «Новый год», so that «Авто» takes it on those two days
        "{'id':'salute','name':'Салют','greeting':'С Новым годом!',"
        + "'colors':{'top':'#060714','bottom':'#151B3E','accent':'#FFD166','tile':'#1C2350'},"
        + "'dates':['12-31..01-01'],'layers':["
        + "{'type':'photo','file':'fx_bg_city','dim':0.05,'shade':0.2},"
        + "{'type':'twinkle','box':[0,0,1920,560],'count':30,'size':[5,10],'colors':['#FFFFFF'],'alpha':0.8,'speed':0.9},"
        + "{'type':'twinkle','box':[0,800,1920,868],'count':46,'size':[7,14],'colors':['#FFE2A8','#FFFFFF','#FFC27A'],'alpha':0.8,'speed':1.3},"
        + "{'type':'fireworks','file':'fx_fireworks','cells':6,'every':1.3,'area':[0.30,0.07,0.97,0.56]}]}",

        "{'id':'newyear','name':'Новый год','greeting':'С Новым годом!',"
        + "'colors':{'top':'#07122B','bottom':'#15356B','accent':'#FFD166','tile':'#1B2C55'},"
        + "'dates':['12-20..01-05'],'layers':["
        + "{'type':'photo','file':'fx_bg_square','dim':0.12},"
        + "{'type':'twinkle','pts':[1423,145,1408,155,1437,155,1415,171,1432,171,1401,269,1498,405,1367,409,1501,414,1335,429,1338,447,1514,448,1522,452,1519,466,1695,470,1439,477,1540,493,1556,503,1314,553,1487,557,1511,558,1306,575,1886,575,1775,618,1763,626,1875,627,1862,628,1884,629,1733,630,1797,631,1816,631,1849,637,1211,644,1786,646,1543,650,1730,650,1565,651,1582,655,1211,659,1395,661,1293,663,1325,667,1556,675,1182,682,1261,693,1288,694,1198,695,1161,697,1153,700,1206,710,1198,712,1612,713,1895,732,1553,740,1634,750,1334,753,1249,755,1633,765,1360,784,1287,787,1606,790,1477,796,1386,798,1507,808,1511,819],'size':[10,20],'colors':['#FFE9A8','#FFFFFF','#FFD27A'],'alpha':0.9,'speed':1.7},"
        + "{'type':'particles','shape':'dot','count':110,'size':[2,5],'speed':[18,60],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','shape':'image','file':'fx_flakes','cells':15,'count':12,'size':[10,22],'speed':[14,34],'drift':28,'spin':0.3,'alpha':[0.55,0.95]},"
        + "{'type':'image','z':'front','file':'fx_garland','width':1920,'anchor':'top','margin':-30},"
        + "{'type':'twinkle','z':'front','mode':'breathe','pts':[18,30,82,58,152,58,216,32,259,28,324,54,394,55,458,28,500,28,564,55,635,57,699,30,744,32,810,59,880,58,960,29,1039,58,1109,59,1175,32,1220,30,1284,57,1355,55,1419,28,1461,28,1525,55,1595,54,1660,28,1703,32,1767,58,1837,58,1901,30],'cols':['#FF3532','#FFA240','#40FF89','#4895FF','#FF3D4A','#FFA442','#40FF8B','#4490FF','#FF3D47','#FFA342','#42FF86','#4993FF','#FF3C3F','#FFA441','#3FFF8A','#3390FF','#3FFF8A','#FFA441','#FF3C3F','#4993FF','#42FF86','#FFA342','#FF3D47','#4490FF','#40FF8B','#FFA442','#FF3D4A','#4895FF','#40FF89','#FFA240','#FF3532'],'size':[34,34],'alpha':0.55,'speed':1.3}]}",

        "{'id':'xmas','name':'Рождество','greeting':'Светлого Рождества',"
        + "'colors':{'top':'#1A0B0D','bottom':'#4A1A16','accent':'#F2C879','tile':'#3A1D1B'},"
        + "'dates':['01-06..01-08'],'layers':["
        + "{'type':'photo','file':'fx_bg_xmas','dim':0.08},"
        + "{'type':'twinkle','pts':[1546,88,1512,95,1542,107,1516,110,1519,155,1542,172,1492,176,1481,202,1558,217,1579,239,1610,243,1472,246,1504,273,1636,368,1566,388,1495,389,1646,401,1515,407,1404,408,1518,434,1594,444,1609,452,1579,454,1628,463,1367,473,1695,474,1462,487,1544,502,1474,509,1662,548,1732,554,1577,564,1440,569,1602,573,1548,592,1443,617,1438,632,1360,641,1418,643,1739,651,1386,658,1467,658,1754,658,1612,668,1309,672,1482,676,1574,676,1556,685,1322,695,1318,730,1674,731,1560,733,1737,735,1513,737,1497,741,1657,745,1762,753,1697,785,1421,788,1266,791,1345,792,1789,799,1294,806,1357,806,1479,807,1589,818,1555,827,1636,830,1719,843,1680,855],'size':[10,22],'colors':['#FFE9A8','#FFFFFF','#FFC56B'],'alpha':0.9,'speed':1.5},"
        + "{'type':'twinkle','mode':'flicker','pts':[1672,985,1742,975,1690,930],'size':[90,130],'colors':['#FFB45A'],'alpha':0.22,'speed':1},"
        + "{'type':'particles','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.5,'upright':true,'tint':'#FFD9A0','count':16,'size':[8,26],'speed':[-14,-5],'drift':22,'alpha':[0.08,0.3]}]}",

        // no dates: a season lasts months, and «Авто» must not repaint an owner's theme that long
        "{'id':'winter','name':'Зима','greeting':'',"
        + "'colors':{'top':'#0C1D33','bottom':'#4E7FB0','accent':'#BFE6FF','tile':'#254A72'},"
        + "'layers':["
        + "{'type':'photo','file':'fx_bg_forest','dim':0.34},"
        + "{'type':'image','file':'fx_frost','width':1920,'anchor':'center','fill':true,'alpha':0.45},"
        + "{'type':'particles','shape':'dot','count':100,'size':[2,5],'speed':[18,60],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','shape':'image','file':'fx_flakes','cells':15,'count':16,'size':[12,30],'speed':[14,34],'drift':28,'spin':0.3,'alpha':[0.55,0.95]}]}",

        // 2.76: the looks below have no season («Сердечки» and «Хэллоуин» have their days)
        "{'id':'hearts','name':'Сердечки','greeting':'',"
        + "'colors':{'top':'#2A0A1A','bottom':'#7A1F45','accent':'#FF8FB3','tile':'#4E1A34'},"
        + "'dates':['02-14','03-08'],'layers':["
        + "{'type':'photo','file':'fx_bg_roses','dim':0.08},"
        + "{'type':'twinkle','mode':'breathe','pts':[1590,35,1750,115,1625,190,1380,320,1630,430,1430,450,1270,435,1750,510,1230,690,310,190,130,270],"
        + "'size':[40,70],'colors':['#FFB7C8','#FFD9A0','#FF8FB3'],'alpha':0.22,'speed':0.7},"
        + "{'type':'particles','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.6,'upright':true,'count':14,'size':[10,34],'speed':[-16,-5],'drift':24,'tint':'#FFB7C8','alpha':[0.08,0.28]},"
        + "{'type':'particles','shape':'image','file':'fx_hearts','cells':8,'upright':true,'wobble':12,'count':20,'size':[12,34],'speed':[-60,-18],'drift':26,'alpha':[0.6,0.95]}]}",

        "{'id':'halloween','name':'Хэллоуин','greeting':'Счастливого Хэллоуина',"
        + "'colors':{'top':'#150A22','bottom':'#3A1A52','accent':'#FF8A1F','tile':'#2A1840'},"
        + "'dates':['10-31'],'layers':["
        + "{'type':'photo','file':'fx_bg_halloween','dim':0.05},"
        + "{'type':'glow','count':7,'colors':['#8A5CFF','#B9A6E8'],'alpha':0.05,'size':[520,1040],'speed':9},"
        + "{'type':'twinkle','mode':'flicker','pts':[1605,665,1690,690,1545,745,1480,795,1880,760,1825,825,1410,855,1265,890,1755,910],"
        + "'size':[60,86],'colors':['#FF8A1F','#FFA63C'],'alpha':0.30,'speed':1},"
        + "{'type':'twinkle','mode':'flicker','pts':[1795,350],'size':[110,110],'colors':['#FFC978'],'alpha':0.22,'speed':0.6},"
        + "{'type':'particles','shape':'image','file':'fx_bats','cells':6,'flap':13,'upright':true,'count':7,'size':[40,92],'speed':[0,0],'vx':[70,150],'both':true,'drift':26,"
        + "'area':[-160,30,2080,600],'alpha':[0.9,1]}]}",

        "{'id':'fireplace','name':'Камин','greeting':'',"
        + "'colors':{'top':'#140806','bottom':'#3A1408','accent':'#FFB15A','tile':'#3A1C12'},'layers':["
        + "{'type':'photo','file':'fx_bg_fireplace','dim':0.04,'zoom':0.02},"
        + "{'type':'twinkle','mode':'flicker','pts':[1520,640],'size':[330,330],'colors':['#FF7A1F'],'alpha':0.26,'speed':1},"
        + "{'type':'twinkle','mode':'flicker','pts':[1500,930,1180,880],'size':[280,360],'colors':['#FF8A2A'],'alpha':0.11,'speed':0.8},"
        + "{'type':'particles','shape':'image','file':'fx_embers','cells':4,'add':true,'pulse':3,'count':16,'size':[4,10],'speed':[-95,-40],'drift':14,'spin':0.6,"
        + "'area':[1380,360,1680,680],'alpha':[0.6,1]}]}",

        "{'id':'starry','name':'Звёздная ночь','greeting':'',"
        + "'colors':{'top':'#05081A','bottom':'#101B45','accent':'#C9D6FF','tile':'#1B2650'},'layers':["
        + "{'type':'photo','file':'fx_bg_milky','dim':0.0,'shade':0.15},"
        + "{'type':'twinkle','box':[0,0,1920,600],'count':70,'size':[5,12],'colors':['#FFFFFF','#DDE6FF','#FFE9C8'],'alpha':0.9,'speed':0.9},"
        + "{'type':'comet','every':14}]}",

        "{'id':'underwater','name':'Под водой','greeting':'',"
        + "'colors':{'top':'#0E7C8C','bottom':'#032634','accent':'#7FF0E0','tile':'#0B4A58'},'layers':["
        + "{'type':'photo','file':'fx_bg_underwater','dim':0.2},"
        + "{'type':'rays','count':7,'alpha':0.09},"
        + "{'type':'particles','shape':'dot','count':50,'size':[1,3],'speed':[-10,8],'drift':20,'colors':['#D8FFF8'],'alpha':[0.12,0.4]},"
        + "{'type':'particles','shape':'image','file':'fx_bubbles','cells':4,'upright':true,'wobble':6,'count':26,'size':[5,24],'speed':[-85,-25],'drift':18,'alpha':[0.45,0.9]}]}",

        "{'id':'aurora','name':'Северное сияние','greeting':'',"
        + "'colors':{'top':'#03101C','bottom':'#0B2A3A','accent':'#7CFFCB','tile':'#0F3340'},'layers':["
        + "{'type':'photo','file':'fx_bg_aurora','dim':0.0,'shade':0.15},"
        + "{'type':'twinkle','box':[0,0,1920,520],'count':50,'size':[5,11],'colors':['#FFFFFF','#DDE6FF'],'alpha':0.85,'speed':0.9},"
        + "{'type':'twinkle','mode':'breathe','pts':[1330,330,1420,200,1560,110,1700,190,1500,330,1250,430,1640,60,1820,120],"
        + "'size':[220,340],'colors':['#3CFFB0','#56FFC2','#8A6CFF'],'alpha':0.10,'speed':0.45}]}",

        "{'id':'sakura','name':'Сакура','greeting':'',"
        + "'colors':{'top':'#2A1430','bottom':'#7A3B63','accent':'#FFB7D5','tile':'#4A2548'},'layers':["
        + "{'type':'photo','file':'fx_bg_sakura','dim':0.06},"
        + "{'type':'particles','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.5,'upright':true,'tint':'#FFC2DD','count':12,'size':[12,36],'speed':[4,12],'drift':26,'alpha':[0.06,0.22]},"
        + "{'type':'particles','shape':'image','file':'fx_petals','cells':12,'tumble':true,'count':38,'size':[9,20],'speed':[32,86],'vx':[-42,-10],'drift':40,'spin':0.7,'alpha':[0.7,1]}]}",

        "{'id':'neon','name':'Неоновый дождь','greeting':'',"
        + "'colors':{'top':'#0A0618','bottom':'#1B0B3A','accent':'#FF4FD8','tile':'#241048'},'layers':["
        + "{'type':'photo','file':'fx_bg_neon','dim':0.06},"
        + "{'type':'twinkle','mode':'flicker','pts':[1280,190,1220,440,1630,620,1580,370],'size':[130,200],'colors':['#FF3FB8'],'alpha':0.16,'speed':0.35},"
        + "{'type':'twinkle','mode':'flicker','pts':[1460,120,1320,460,1800,250],'size':[130,200],'colors':['#34E7FF'],'alpha':0.14,'speed':0.3},"
        + "{'type':'particles','shape':'streak','count':150,'size':[26,70],'speed':[800,1000],'vx':[224,280],'drift':0,'colors':['#BFEFFF','#FFFFFF'],'alpha':[0.10,0.34]}]}",

        "{'id':'matrix','name':'Матрица','greeting':'','fps':12,"
        + "'colors':{'top':'#020805','bottom':'#04180C','accent':'#3CFF7A','tile':'#0B2A17'},'layers':["
        + "{'type':'matrix','columns':30,'color':'#3CFF7A'}]}",

        "{'id':'cosmos','name':'Космос','greeting':'',"
        + "'colors':{'top':'#05030F','bottom':'#1A0F3A','accent':'#B79CFF','tile':'#241A4A'},'layers':["
        + "{'type':'photo','file':'fx_bg_cosmos','dim':0.0,'shade':0.15},"
        + "{'type':'twinkle','box':[0,0,1920,480],'count':60,'size':[5,12],'colors':['#FFFFFF','#E0D6FF','#CFE4FF'],'alpha':0.9,'speed':0.9},"
        + "{'type':'twinkle','box':[0,480,1100,1080],'count':30,'size':[5,11],'colors':['#FFFFFF','#E0D6FF'],'alpha':0.85,'speed':0.9},"
        + "{'type':'twinkle','mode':'breathe','pts':[1560,330,1680,200,1320,260],'size':[260,360],'colors':['#8A5CFF','#5C7BFF'],'alpha':0.08,'speed':0.35},"
        + "{'type':'comet','every':9}]}",

        "{'id':'autumn','name':'Осень','greeting':'',"
        + "'colors':{'top':'#1A0F08','bottom':'#5A2E12','accent':'#FFB347','tile':'#4A2A16'},'layers':["
        + "{'type':'photo','file':'fx_bg_autumn','dim':0.26},"
        + "{'type':'particles','shape':'spark','count':26,'size':[2,5],'speed':[-10,6],'drift':26,'colors':['#FFE2A8'],'alpha':[0.15,0.5]},"
        + "{'type':'particles','shape':'image','file':'fx_leaves','cells':12,'tumble':true,'count':24,'size':[16,36],'speed':[40,100],'vx':[-50,30],'drift':50,'spin':0.8,'alpha':[0.85,1]}]}",
    };

    /** The built-in looks' words, named here so that the translations are made for them. */
    static String[] words() {
        return new String[]{T.t("Новый год"), T.t("Рождество"), T.t("Зима"), T.t("С Новым годом!"), T.t("Светлого Рождества"),
                T.t("Салют"), T.t("Сердечки"), T.t("Хэллоуин"), T.t("Счастливого Хэллоуина"), T.t("Камин"), T.t("Звёздная ночь"),
                T.t("Под водой"), T.t("Северное сияние"), T.t("Сакура"), T.t("Неоновый дождь"), T.t("Матрица"), T.t("Космос"), T.t("Осень")};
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
