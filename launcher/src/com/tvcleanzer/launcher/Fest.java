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
    /** 2.81: the look's sound that goes round (a res/raw name, "" — none), how loud, and whether its fireworks bang. */
    final String sound;
    /** 2.85: a clip that goes round under the tiles (a res/raw name, "" — none);
     *  the look's photo is its first frame. See {@link FestVideo}. */
    final String video;
    final float volume;
    final boolean pops;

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
        sound = o.optString("sound", "");
        video = o.optString("video", "");
        volume = (float) Math.max(0, Math.min(1, o.optDouble("volume", 0.35)));
        pops = o.optBoolean("pops");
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
        "{'id':'salute','name':'Салют','greeting':'С Новым годом!','pops':true,"
        + "'colors':{'top':'#060714','bottom':'#151B3E','accent':'#FFD166','tile':'#1C2350'},"
        + "'dates':['12-31..01-01'],'layers':["
        + "{'type':'photo','file':'fx_bg_city','dim':0.05,'shade':0.2},"
        + "{'type':'twinkle','box':[0,0,1920,560],'count':30,'size':[5,10],'colors':['#FFFFFF'],'alpha':0.8,'speed':0.9},"
        + "{'type':'twinkle','box':[0,800,1920,868],'count':46,'size':[7,14],'colors':['#FFE2A8','#FFFFFF','#FFC27A'],'alpha':0.8,'speed':1.3},"
        + "{'type':'show','name':'Салют','files':['fx_fw_small','fx_fireworks','fx_fw_big'],'cells':[10,18,2],'cols':[5,6,2],"
        + "'area':[0.14,0.10,0.96,0.50],'horizon':0.815}]}",

        "{'id':'newyear','name':'Новый год','greeting':'С Новым годом!',"
        + "'colors':{'top':'#07122B','bottom':'#15356B','accent':'#FFD166','tile':'#1B2C55'},"
        + "'dates':['12-20..01-05'],'layers':["
        + "{'type':'photo','file':'fx_bg_square','dim':0.12},"
        + "{'type':'twinkle','pts':[1423,145,1408,155,1437,155,1415,171,1432,171,1401,269,1498,405,1367,409,1501,414,1335,429,1338,447,1514,448,1522,452,1519,466,1695,470,1439,477,1540,493,1556,503,1314,553,1487,557,1511,558,1306,575,1886,575,1775,618,1763,626,1875,627,1862,628,1884,629,1733,630,1797,631,1816,631,1849,637,1211,644,1786,646,1543,650,1730,650,1565,651,1582,655,1211,659,1395,661,1293,663,1325,667,1556,675,1182,682,1261,693,1288,694,1198,695,1161,697,1153,700,1206,710,1198,712,1612,713,1895,732,1553,740,1634,750,1334,753,1249,755,1633,765,1360,784,1287,787,1606,790,1477,796,1386,798,1507,808,1511,819],'size':[10,20],'colors':['#FFE9A8','#FFFFFF','#FFD27A'],'alpha':0.9,'speed':1.7},"
        + "{'type':'particles','name':'Снег','shape':'dot','count':110,'size':[2,5],'speed':[18,60],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','name':'Снег','shape':'image','file':'fx_flakes','cells':15,'count':12,'size':[10,22],'speed':[14,34],'drift':28,'spin':0.3,'alpha':[0.55,0.95]},"
        + "{'type':'image','name':'Гирлянда','z':'front','file':'fx_garland','width':1920,'anchor':'top','margin':-30,'alpha':0.62},"
        + "{'type':'twinkle','name':'Гирлянда','z':'front','mode':'garland','hold':24,'pts':[18,30,82,58,152,58,216,32,259,28,324,54,394,55,458,28,500,28,564,55,635,57,699,30,744,32,810,59,880,58,960,29,1039,58,1109,59,1175,32,1220,30,1284,57,1355,55,1419,28,1461,28,1525,55,1595,54,1660,28,1703,32,1767,58,1837,58,1901,30],'cols':['#FF3532','#FFA240','#40FF89','#4895FF','#FF3D4A','#FFA442','#40FF8B','#4490FF','#FF3D47','#FFA342','#42FF86','#4993FF','#FF3C3F','#FFA441','#3FFF8A','#3390FF','#3FFF8A','#FFA441','#FF3C3F','#4993FF','#42FF86','#FFA342','#FF3D47','#4490FF','#40FF8B','#FFA442','#FF3D4A','#4895FF','#40FF89','#FFA240','#FF3532'],'size':[36,36],'alpha':0.6,'speed':1}]}",

        // 2.82: the room is dressed now — a window with snow behind it, a fir garland, a wreath, stockings
        // (Sergey: «стены пустые»)
        "{'id':'xmas','name':'Рождество','greeting':'Светлого Рождества',"
        + "'colors':{'top':'#1A0B0D','bottom':'#4A1A16','accent':'#F2C879','tile':'#3A1D1B'},"
        + "'dates':['01-06..01-08'],'layers':["
        + "{'type':'photo','file':'fx_bg_xmas','dim':0.24,'shade':0.3},"
        + "{'type':'particles','name':'Снег','shape':'dot','count':46,'size':[2,4],'speed':[45,95],'drift':8,'colors':['#FFFFFF'],'alpha':[0.5,0.95],'area':[700,196,932,636]},"
        + "{'type':'twinkle','pts':[1387,159,1425,159,1745,195,1527,198,1601,206,1612,229,1746,253,1684,254,1564,262,1493,291,1554,326,1541,342,1478,356,1608,369,1462,390,1575,391,1492,430,1431,450,1526,490,1576,497,1674,497,1544,501,1472,507,1486,518,1607,533,1431,546,1689,564,1710,566,1415,578,1567,581,1622,582,1541,593,1432,603,1702,604,1541,611,1701,629,1411,636,1496,639,1523,639,1727,647,1381,650,1612,655,1538,660,1669,660,1591,665,1726,675,1567,676,1691,687,1538,688,1385,721,1424,729,1354,733,1601,754,1371,765,1593,769,1605,770,1504,781,1346,796,1380,802,1339,810,1768,812,1423,817,1643,821,1802,821,1598,832,1511,834,1678,852,1656,857,1719,857,1519,861],'size':[10,22],'colors':['#FFE9A8','#FFFFFF','#FFC56B'],'alpha':0.9,'speed':1.5},"
        + "{'type':'twinkle','pts':[1840,71,1002,83,1319,89,995,94,1318,101,662,135,1302,135,1632,137,1452,141,1670,145,1127,146,1550,149,1242,155,1593,156,647,159,884,159,1387,159,1425,159,804,170,1482,171,1700,179,1546,183,1577,183,1745,195,1527,198,1164,202,1601,206,1701,222,1612,229,1543,241,1746,253,1684,254,1564,262,1675,264,1527,278,649,279,1493,291,1580,324,1554,326,640,328],'size':[9,18],'colors':['#FFE9A8','#FFF4D6'],'alpha':0.85,'speed':1.1},"
        + "{'type':'twinkle','mode':'flicker','pts':[1150,880,1184,836,1220,876,1590,976,1630,984],'size':[70,100],'colors':['#FFB45A'],'alpha':0.24,'speed':1},"
        // 3.15: the lights sink too. They rose, right across the window: «снег идёт вверх, а не вниз» (Man Ocean, MIBOX4)
        + "{'type':'particles','name':'Блики','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.5,'upright':true,'tint':'#FFD9A0','count':12,'size':[8,24],'speed':[5,14],'drift':22,'alpha':[0.06,0.22]}]}",

        // no dates: a season lasts months, and «Авто» must not repaint an owner's theme that long
        "{'id':'winter','name':'Зима','greeting':'',"
        + "'colors':{'top':'#0C1D33','bottom':'#4E7FB0','accent':'#BFE6FF','tile':'#254A72'},"
        + "'layers':["
        + "{'type':'photo','file':'fx_bg_forest','dim':0.34},"
        + "{'type':'image','name':'Иней','file':'fx_frost','width':1920,'anchor':'center','fill':true,'alpha':0.45},"
        + "{'type':'particles','name':'Снег','shape':'dot','count':100,'size':[2,5],'speed':[18,60],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','name':'Снег','shape':'image','file':'fx_flakes','cells':15,'count':16,'size':[12,30],'speed':[14,34],'drift':28,'spin':0.3,'alpha':[0.55,0.95]}]}",

        // 2.76: the looks below have no season («Сердечки» and «Хэллоуин» have their days)
        "{'id':'hearts','name':'Сердечки','greeting':'',"
        + "'colors':{'top':'#2A0A1A','bottom':'#7A1F45','accent':'#FF8FB3','tile':'#4E1A34'},"
        + "'dates':['02-14','03-08'],'layers':["
        + "{'type':'photo','file':'fx_bg_roses','dim':0.08},"
        + "{'type':'twinkle','mode':'breathe','pts':[1590,35,1750,115,1625,190,1380,320,1630,430,1430,450,1270,435,1750,510,1230,690,310,190,130,270],"
        + "'size':[40,70],'colors':['#FFB7C8','#FFD9A0','#FF8FB3'],'alpha':0.22,'speed':0.7},"
        + "{'type':'particles','name':'Блики','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.6,'upright':true,'count':14,'size':[10,34],'speed':[-16,-5],'drift':24,'tint':'#FFB7C8','alpha':[0.08,0.28]},"
        + "{'type':'particles','name':'Сердечки','shape':'image','file':'fx_hearts','cells':8,'upright':true,'wobble':12,'pop':true,'count':24,'size':[12,34],'speed':[-60,-18],'drift':26,'alpha':[0.6,0.95]}]}",

        "{'id':'halloween','name':'Хэллоуин','greeting':'Счастливого Хэллоуина','sound':'fx_wind','volume':0.2,"
        + "'colors':{'top':'#150A22','bottom':'#3A1A52','accent':'#FF8A1F','tile':'#2A1840'},"
        + "'dates':['10-31'],'layers':["
        + "{'type':'photo','file':'fx_bg_halloween','dim':0.05},"
        + "{'type':'glow','count':7,'colors':['#8A5CFF','#B9A6E8'],'alpha':0.05,'size':[520,1040],'speed':9},"
        + "{'type':'twinkle','mode':'flicker','pts':[1605,665,1690,690,1545,745,1480,795,1880,760,1825,825,1410,855,1265,890,1755,910],"
        + "'size':[60,86],'colors':['#FF8A1F','#FFA63C'],'alpha':0.30,'speed':1},"
        + "{'type':'twinkle','mode':'flicker','pts':[1795,350],'size':[110,110],'colors':['#FFC978'],'alpha':0.22,'speed':0.6},"
        + "{'type':'particles','name':'Летучие мыши','shape':'image','file':'fx_bats','cells':6,'flap':13,'upright':true,'count':7,'size':[40,92],'speed':[0,0],'vx':[70,150],'both':true,'drift':26,"
        + "'area':[-160,30,2080,600],'alpha':[0.9,1]},"
        // 2.81: ghosts of our own (green and pale), drifting
        + "{'type':'particles','name':'Привидения','shape':'image','file':'fx_ghosts','cells':6,'upright':true,'wobble':7,'face':true,'both':true,'pulse':0.8,'count':3,'size':[52,92],"
        + "'speed':[0,0],'vx':[16,38],'drift':34,'area':[-200,120,2120,760],'alpha':[0.5,0.8]}]}",

        // 2.81: the hearth over the whole screen (Sergey: «камин на весь экран, и звук потрескивания»)
        "{'id':'fireplace','name':'Камин','greeting':'','sound':'fx_fire','volume':0.4,'video':'fx_hearth_v',"
        + "'colors':{'top':'#140806','bottom':'#3A1408','accent':'#FFB15A','tile':'#3A1C12'},'layers':["
        // 2.85: the hearth close up, and its fire is a film («огонь ахуенный… крупным планом», the owner). The photo is
        // the film's first frame; the glow and the sparks below are seen only where the film can't play
        + "{'type':'photo','file':'fx_bg_fireplace','dim':0.22,'shade':0.35,'zoom':0},"
        + "{'type':'twinkle','mode':'flicker','pts':[1050,480,860,640,1260,640],'size':[460,560],'colors':['#FF7A1F'],'alpha':0.10,'speed':1},"
        + "{'type':'particles','name':'Искры','shape':'image','file':'fx_embers','cells':4,'add':true,'pulse':3,'count':18,'size':[4,10],'speed':[-120,-50],'drift':18,'spin':0.6,"
        + "'area':[700,60,1400,700],'alpha':[0.6,1]}]}",

        "{'id':'starry','name':'Звёздная ночь','greeting':'',"
        + "'colors':{'top':'#05081A','bottom':'#101B45','accent':'#C9D6FF','tile':'#1B2650'},'layers':["
        + "{'type':'photo','file':'fx_bg_milky','dim':0.0,'shade':0.15},"
        + "{'type':'twinkle','box':[0,0,1920,600],'count':70,'size':[5,12],'colors':['#FFFFFF','#DDE6FF','#FFE9C8'],'alpha':0.9,'speed':0.9},"
        + "{'type':'comet','name':'Кометы','every':14}]}",

        "{'id':'underwater','name':'Под водой','greeting':'','sound':'fx_sea','volume':0.18,"
        + "'colors':{'top':'#0E7C8C','bottom':'#032634','accent':'#7FF0E0','tile':'#0B4A58'},'layers':["
        + "{'type':'photo','file':'fx_bg_underwater','dim':0.2},"
        + "{'type':'rays','name':'Лучи света','count':7,'alpha':0.09},"
        + "{'type':'particles','shape':'dot','count':50,'size':[1,3],'speed':[-10,8],'drift':20,'colors':['#D8FFF8'],'alpha':[0.12,0.4]},"
        + "{'type':'particles','name':'Пузырьки','shape':'image','file':'fx_bubbles','cells':4,'upright':true,'wobble':6,'count':26,'size':[5,24],'speed':[-85,-25],'drift':18,'alpha':[0.45,0.9]},"
        // 2.81: fish — nobody's characters, just reef fish; one comes to look at you now and then
        + "{'type':'particles','name':'Рыбы','shape':'image','file':'fx_jelly','upright':true,'wobble':5,'count':2,'size':[30,46],'speed':[-16,-8],'drift':20,'alpha':[0.55,0.8]},"
        + "{'type':'particles','name':'Рыбы','shape':'image','file':'fx_fish','cells':4,'upright':true,'wobble':4,'face':true,'both':true,'count':6,'size':[34,70],'speed':[0,0],"
        + "'vx':[26,64],'drift':14,'area':[-200,130,2120,900],'alpha':[0.9,1]},"
        + "{'type':'flyby','name':'Рыбы','file':'fx_school','width':300,'every':38,'first':9,'speed':95,'y':[0.25,0.7],'bob':10,'both':true},"
        + "{'type':'peek','name':'Рыбы','file':'fx_peek','width':300,'every':45}]}",

        // 2.85: an aquarium; the fish are frames of real swimming and of a real turn («ахуенно красивый аквариум», the owner)
        "{'id':'aquarium','name':'Аквариум','greeting':'','sound':'fx_sea','volume':0.12,"
        + "'colors':{'top':'#0C3A4A','bottom':'#04202B','accent':'#8FE8D8','tile':'#0E3F4E'},'layers':["
        + "{'type':'photo','file':'fx_bg_aquarium','dim':0.1,'shade':0.4,'zoom':0.0},"
        + "{'type':'fish','name':'Рыбы','water':'#1E5A6E','area':[150,230,1770,800],'kinds':[['fx_aq_discus',2,210,20,0,'fx_aqt_discus'],['fx_aq_oscar',1,250,26,0,'fx_aqt_oscar'],['fx_aq_angel',2,170,16,0,'fx_aqt_angel'],['fx_aq_betta',1,200,14,0,'fx_aqt_betta'],['fx_aq_tang',1,170,32,0,'fx_aqt_tang'],['fx_aq_tetra',9,66,44,1,'fx_aqt_tetra'],['fx_aq_gourami',2,150,22,0,'fx_aqt_gourami'],['fx_aq_barb',5,88,38,1,'fx_aqt_barb']],'frames':12,'tframes':28,'tscale':0.65},"
        + "{'type':'particles','name':'Пузырьки','shape':'image','file':'fx_bubbles','cells':4,'upright':true,'wobble':6,'count':14,'size':[3,10],'speed':[-210,-120],'drift':7,'area':[250,150,320,935],'alpha':[0.5,0.9]},"
        + "{'type':'particles','shape':'dot','count':36,'size':[1,3],'speed':[-8,6],'drift':16,'colors':['#D8FFF8'],'alpha':[0.1,0.32]}]}",

        // 2.85: a dark anime warrior whose red eyes follow the tile in focus (the owner: «тёмный стиль аниме,
        // красные глаза, которые двигаются по мере переключения приложений, типа следят»). Its own character
        "{'id':'warrior','name':'Воин','greeting':'','sound':'','volume':0,"
        + "'colors':{'top':'#0B0B0E','bottom':'#1A0A0C','accent':'#FF3B3B','tile':'#221216'},'layers':["
        + "{'type':'photo','file':'fx_bg_warrior','dim':0,'shade':0.35,'zoom':0.01},"
        // 2.87: the night lives — mist drifting on the left and low, the blood moon breathing, a red light behind him
        + "{'type':'mist','name':'Туман','area':[-200,240,1300,1080],'count':9,'size':[260,620],'speed':[7,20],'alpha':0.11,'colors':['#8C929C','#6E6A72']},"
        + "{'type':'twinkle','mode':'breathe','pts':[417,207],'size':[300,300],'colors':['#FF3A2A'],'alpha':0.22,'speed':0.5},"
        + "{'type':'twinkle','mode':'breathe','pts':[1640,620,1900,420],'size':[700,900],'colors':['#C81E1E'],'alpha':0.10,'speed':0.35},"
        + "{'type':'eyes','iris':'fx_war_iris','lids':'fx_war_lids','at':[1230,340,310,90],'color':'#FF2A2A','glow':0.85,'farX':1300,'farY':520,"
        + "'eyes':[[1486.4,372.6,43,17,3,6],[1295,392.6,38,14,3,5]]},"
        + "{'type':'particles','name':'Искры','shape':'image','file':'fx_embers','cells':4,'add':true,'pulse':3,'count':34,'size':[3,9],'speed':[-90,-25],'drift':34,'spin':0.6,"
        + "'area':[0,180,1920,1080],'alpha':[0.5,1]},"
        // ash: grey flakes falling slowly through the night
        + "{'type':'particles','name':'Пепел','shape':'dot','count':40,'size':[2,4],'speed':[10,26],'drift':22,'colors':['#8A8A90','#5E5A60'],"
        + "'area':[0,0,1920,1080],'alpha':[0.25,0.6]}]}",

        // 2.81: the lights over the whole sky and brighter, with the wind (Sergey)
        "{'id':'aurora','name':'Северное сияние','greeting':'','sound':'fx_wind','volume':0.3,"
        + "'colors':{'top':'#03101C','bottom':'#0B2A3A','accent':'#7CFFCB','tile':'#0F3340'},'layers':["
        + "{'type':'photo','file':'fx_bg_aurora','dim':0.10,'shade':0.3,'zoom':0.01},"
        + "{'type':'clip','file':'fx_aurora','cells':30,'cols':6,'fps':3.5,'add':true,'pingpong':true,'at':[0,0,1920,750]},"
        + "{'type':'twinkle','box':[0,0,1920,560],'count':50,'size':[5,11],'colors':['#FFFFFF','#DDE6FF'],'alpha':0.85,'speed':0.9},"
        + "{'type':'flyby','name':'Персонажи','file':'fx_queen','width':380,'every':80,'first':25,'speed':150,'y':[0.14,0.30],'bob':12}]}",

        "{'id':'sakura','name':'Сакура','greeting':'',"
        + "'colors':{'top':'#2A1430','bottom':'#7A3B63','accent':'#FFB7D5','tile':'#4A2548'},'layers':["
        + "{'type':'photo','file':'fx_bg_sakura','dim':0.06},"
        + "{'type':'particles','name':'Блики','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':0.5,'upright':true,'tint':'#FFC2DD','count':12,'size':[12,36],'speed':[4,12],'drift':26,'alpha':[0.06,0.22]},"
        + "{'type':'particles','name':'Лепестки','shape':'image','file':'fx_petals','cells':12,'tumble':true,'count':38,'size':[9,20],'speed':[32,86],'vx':[-42,-10],'drift':40,'spin':0.7,'alpha':[0.7,1]}]}",

        "{'id':'neon','name':'Неоновый дождь','greeting':'',"
        + "'colors':{'top':'#0A0618','bottom':'#1B0B3A','accent':'#FF4FD8','tile':'#241048'},'layers':["
        + "{'type':'photo','file':'fx_bg_neon','dim':0.06},"
        // the signs' light was taken out of the photo into four pictures (pink and blue, the near and the far
        // side of the street, each with its glow and its reflection on the road) and is added back, more or less of it
        + "{'type':'clip','file':'fx_neon_p1','add':true,'at':[0,0,1920,1080],'pulse':[0.12,1],'speed':0.42,'phase':0.0,'buzz':true},"
        + "{'type':'clip','file':'fx_neon_c1','add':true,'at':[0,0,1920,1080],'pulse':[0.15,1],'speed':0.33,'phase':2.1},"
        + "{'type':'clip','file':'fx_neon_p2','add':true,'at':[0,0,1920,1080],'pulse':[0.18,1],'speed':0.37,'phase':4.0},"
        + "{'type':'clip','file':'fx_neon_c2','add':true,'at':[0,0,1920,1080],'pulse':[0.12,1],'speed':0.47,'phase':5.3,'buzz':true},"
        + "{'type':'particles','name':'Дождь','shape':'streak','count':150,'size':[26,70],'speed':[800,1000],'vx':[224,280],'drift':0,'colors':['#BFEFFF','#FFFFFF'],'alpha':[0.10,0.34]}]}",

        "{'id':'matrix','name':'Матрица','greeting':'','fps':12,"
        + "'colors':{'top':'#020805','bottom':'#04180C','accent':'#3CFF7A','tile':'#0B2A17'},'layers':["
        + "{'type':'matrix','columns':30,'color':'#3CFF7A'}]}",

        "{'id':'cosmos','name':'Космос','greeting':'',"
        + "'colors':{'top':'#05030F','bottom':'#1A0F3A','accent':'#B79CFF','tile':'#241A4A'},'layers':["
        + "{'type':'photo','file':'fx_bg_cosmos','dim':0.0,'shade':0.15},"
        + "{'type':'twinkle','box':[0,0,1920,480],'count':60,'size':[5,12],'colors':['#FFFFFF','#E0D6FF','#CFE4FF'],'alpha':0.9,'speed':0.9},"
        + "{'type':'twinkle','box':[0,480,1100,1080],'count':30,'size':[5,11],'colors':['#FFFFFF','#E0D6FF'],'alpha':0.85,'speed':0.9},"
        + "{'type':'twinkle','mode':'breathe','pts':[1560,330,1680,200,1320,260],'size':[260,360],'colors':['#8A5CFF','#5C7BFF'],'alpha':0.08,'speed':0.35},"
        + "{'type':'orbit','at':[1440,780],'radii':[640,170],'tilt':-27,'count':34,'speed':0.022,'size':[5,11],'colors':['#FFFFFF','#FFE9C8','#E0D6FF'],'alpha':0.8},"
        + "{'type':'comet','name':'Кометы','every':9}]}",

        "{'id':'autumn','name':'Осень','greeting':'',"
        + "'colors':{'top':'#1A0F08','bottom':'#5A2E12','accent':'#FFB347','tile':'#4A2A16'},'layers':["
        + "{'type':'photo','file':'fx_bg_autumn','dim':0.26},"
        + "{'type':'particles','name':'Блики','shape':'spark','count':26,'size':[2,5],'speed':[-10,6],'drift':26,'colors':['#FFE2A8'],'alpha':[0.15,0.5]},"
        + "{'type':'particles','name':'Листья','shape':'image','file':'fx_leaves','cells':12,'tumble':true,'count':24,'size':[16,36],'speed':[40,100],'vx':[-50,30],'drift':50,'spin':0.8,'alpha':[0.85,1]}]}",

        // 2.81: three themes asked for (Sergey): the sea-robbers' bay, Pushkin's oak, Gogol's farm.
        // Our own pictures — no film's frames or characters in them.
        "{'id':'pirates','name':'Пираты','greeting':'','sound':'fx_sea','volume':0.3,"
        + "'colors':{'top':'#050B14','bottom':'#10283A','accent':'#FFC56B','tile':'#14293A'},'layers':["
        + "{'type':'photo','file':'fx_bg_pirates','dim':0.04},"
        + "{'type':'twinkle','box':[0,0,1500,380],'count':26,'size':[5,10],'colors':['#FFFFFF'],'alpha':0.7,'speed':0.8},"
        + "{'type':'twinkle','box':[1100,640,1700,820],'count':30,'size':[6,14],'colors':['#FFFFFF','#DDE9FF'],'alpha':0.6,'speed':1.6},"
        + "{'type':'twinkle','mode':'flicker','pts':[1614,534,1569,549,1340,555,1653,562,1293,605,1549,655,1573,655,1595,655,1614,656,1514,659,1163,660,1493,662],'size':[34,52],'colors':['#FFB45A'],'alpha':0.34,'speed':0.5},"
        + "{'type':'twinkle','pts':[1606,865,1699,866,1631,876,1642,879,1694,880,1665,883,1733,884,1643,889,1619,891,1667,891,1606,894,1656,894,1629,895,1644,899,1675,901,1604,993],'size':[10,20],'colors':['#FFE9A8','#FFFFFF'],'alpha':0.9,'speed':1.9},"
        + "{'type':'flyby','name':'Персонажи','file':'fx_boat','width':200,'every':70,'first':20,'speed':26,'y':[0.63,0.68],'bob':5,'alpha':0.85}]}",

        "{'id':'lukomorye','name':'Лукоморье','greeting':'','sound':'fx_sea','volume':0.22,"
        + "'colors':{'top':'#0A1426','bottom':'#1C3350','accent':'#F2C879','tile':'#1B2C44'},'layers':["
        + "{'type':'photo','file':'fx_bg_oak','dim':0.04},"
        + "{'type':'twinkle','box':[0,0,1300,420],'count':34,'size':[5,10],'colors':['#FFFFFF','#DDE6FF'],'alpha':0.8,'speed':0.8},"
        + "{'type':'twinkle','box':[100,690,1300,900],'count':20,'size':[6,12],'colors':['#FFFFFF'],'alpha':0.45,'speed':1.4},"
        + "{'type':'twinkle','pts':[1520,415,1494,427,1231,429,1482,432,1505,432,1449,436,1464,445,1443,469,1333,478,1445,487,1467,502,1495,537,1690,548,1531,563,1322,605,1431,640,1272,641,1660,659,1514,665,1473,676,1497,680,1441,686,1454,692,1400,698,1368,700,1377,714],'size':[10,18],'colors':['#FFE08A','#FFF4C8'],'alpha':0.85,'speed':1.3},"
        + "{'type':'particles','name':'Блики','shape':'image','file':'fx_bokeh','cells':4,'add':true,'pulse':1.6,'upright':true,'tint':'#E8FF7A','count':22,'size':[4,9],"
        + "'speed':[-12,10],'drift':36,'area':[1150,260,1900,960],'alpha':[0.5,1]}]}",

        "{'id':'dikanka','name':'Диканька','greeting':'','sound':'fx_dikanka','volume':0.35,"
        + "'colors':{'top':'#0A1428','bottom':'#24406A','accent':'#FFD98A','tile':'#1C3052'},'layers':["
        + "{'type':'photo','file':'fx_bg_dikanka','dim':0.10},"
        + "{'type':'twinkle','box':[0,0,1920,520],'count':40,'size':[5,10],'colors':['#FFFFFF','#DDE6FF'],'alpha':0.8,'speed':0.8},"
        + "{'type':'twinkle','mode':'flicker','pts':[1568,665,1679,668,1430,676,1568,681,1679,681,1680,694,1568,695,1273,696,1286,737,1552,740,1534,772,1701,774,1728,774,1504,781],'size':[30,46],'colors':['#FFB45A'],'alpha':0.26,'speed':0.4},"
        + "{'type':'twinkle','box':[0,820,1900,1080],'count':40,'size':[4,8],'colors':['#FFFFFF','#CFE4FF'],'alpha':0.8,'speed':1.8},"
        + "{'type':'particles','name':'Снег','shape':'dot','count':80,'size':[2,5],'speed':[16,50],'drift':16,'colors':['#FFFFFF'],'alpha':[0.3,0.85]},"
        + "{'type':'particles','name':'Снег','shape':'image','file':'fx_flakes','cells':15,'count':8,'size':[10,20],'speed':[14,30],'drift':26,'spin':0.3,'alpha':[0.5,0.9]},"
        // 2.87: a story instead of two flights at random (Andrey: «ведьма звёзды собирает, а чёрт крадёт месяц,
        // и становится темно, только свет из избы»). Over everything: the dark covers the snow too
        + "{'type':'tale','name':'Персонажи','period':80,'witch':'fx_witch','witchW':260,'imp':'fx_imp','impEmpty':'fx_imp_empty','impW':480,"
        + "'impMoon':[0.151,0.450],'moon':[1221,205],'sky':'fx_dk_sky','skyAt':[959,0,503,456],'dark':0.72,'stars':26,"
        + "'windows':[1562,678,1686,678,1276,691,1204,693,1428,675]}]}",
    };

    /** The built-in looks' words, named here so that the translations are made for them. */
    static String[] words() {
        return new String[]{T.t("Новый год"), T.t("Рождество"), T.t("Зима"), T.t("С Новым годом!"), T.t("Светлого Рождества"),
                T.t("Салют"), T.t("Сердечки"), T.t("Хэллоуин"), T.t("Счастливого Хэллоуина"), T.t("Камин"), T.t("Звёздная ночь"),
                T.t("Под водой"), T.t("Аквариум"), T.t("Воин"), T.t("Туман"), T.t("Пепел"), T.t("Северное сияние"), T.t("Сакура"), T.t("Неоновый дождь"), T.t("Матрица"), T.t("Космос"), T.t("Осень"),
                T.t("Пираты"), T.t("Лукоморье"), T.t("Диканька"),
                // 2.85: the parts of a look that can be switched off one by one (Alexander, chat)
                T.t("Снег"), T.t("Гирлянда"), T.t("Салют"), T.t("Блики"), T.t("Сердечки"), T.t("Летучие мыши"), T.t("Привидения"), T.t("Искры"),
                T.t("Кометы"), T.t("Лучи света"), T.t("Пузырьки"), T.t("Рыбы"), T.t("Персонажи"), T.t("Лепестки"), T.t("Дождь"), T.t("Листья"), T.t("Иней")};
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

    /** 2.80: the look's photograph — the "file" of its first "photo" layer; null if it has none. */
    String photo() {
        for (int i = 0; i < layers.length(); i++) {
            JSONObject o = layers.optJSONObject(i);
            if (o != null && "photo".equals(o.optString("type")) && !o.optString("file").isEmpty()) return o.optString("file");
        }
        return null;
    }

    /** How much that photo is darkened, 0…1. */
    float photoDim() {
        for (int i = 0; i < layers.length(); i++) {
            JSONObject o = layers.optJSONObject(i);
            if (o != null && "photo".equals(o.optString("type"))) return (float) o.optDouble("dim", 0.2);
        }
        return 0.2f;
    }
}
