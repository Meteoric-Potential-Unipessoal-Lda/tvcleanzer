package com.tvcleanzer.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 3.19: «Гороскоп»: the forecast of the day by the astrologer Marina, for Russian only, off until
 * the owner turns it on. One file with the whole day (/v1/days/<date>/all.json): one request a day,
 * and the server never learns whose sign it is. The contract: GOROSKOP_SERVICE.md.
 */
final class Horoscope {
    private Horoscope() {}

    /** Marina's service, no slash at the end. Empty until it exists: the section stays hidden, and
     *  only a test TV (five times OK on «О лаунчере») shows it, on trial texts. */
    static final String BASE = "";

    static final String[] SIGNS = {"aries", "taurus", "gemini", "cancer", "leo", "virgo", "libra", "scorpio", "sagittarius", "capricorn", "aquarius", "pisces"};
    static final String[] SIGN_NAMES = {"Овен", "Телец", "Близнецы", "Рак", "Лев", "Дева", "Весы", "Скорпион", "Стрелец", "Козерог", "Водолей", "Рыбы"};
    static final String[] TOPICS = {"general", "love", "money", "work"};
    static final String[] TOPIC_NAMES = {"Общий", "Любовь", "Деньги", "Работа"};
    static final int MAX_SIGNS = 4;

    /** Where the QR code may lead: a changed file on the server must not send people anywhere else. */
    private static final String[] LINKS = {"t.me", "telegram.me", "instagram.com", "vk.com", "vk.ru", "youtube.com", "youtu.be", "taplink.cc", "dzen.ru"};

    static boolean available(Prefs p) { return "ru".equals(T.lang()) && (!BASE.isEmpty() || p.horoTest()); }

    static boolean shown(Prefs p) { return available(p) && p.horoOn() && !p.kids(); }

    static int signIndex(String id) {
        for (int i = 0; i < SIGNS.length; i++) if (SIGNS[i].equals(id)) return i;
        return -1;
    }

    static final class Day {
        String date, author = "", title = "", url, urlLabel;
        final List<String> topics = new ArrayList<>(), names = new ArrayList<>();
        JSONObject texts;

        String text(String topic, String sign) {
            JSONObject t = texts.optJSONObject(topic);
            return t == null ? "" : clean(t.optString(sign, ""), 400);
        }

        /** The owner's topics that the day has; when none, its first one. */
        List<String> pick(List<String> wanted) {
            List<String> out = new ArrayList<>();
            for (String t : topics) if (wanted.contains(t)) out.add(t);
            if (out.isEmpty() && !topics.isEmpty()) out.add(topics.get(0));
            return out;
        }

        String name(String topic) { int i = topics.indexOf(topic); return i < 0 ? topic : names.get(i); }

        /** «Прогноз: астролог Марина» */
        String by() { return author.isEmpty() ? "" : "Прогноз: " + (title.isEmpty() ? "" : title + " ") + author; }
    }

    private static Day cache;

    static String dateKey(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "horoscope.json"); }

    /** Today's forecast, or null: yesterday's is never shown. */
    static synchronized Day today(Context c) {
        String d = dateKey(Calendar.getInstance());
        if (cache != null && d.equals(cache.date)) return cache;
        cache = null;
        if (BASE.isEmpty()) return cache = trial(d);
        try {
            File f = file(c);
            if (!f.isFile()) return null;
            try (InputStream in = new FileInputStream(f)) { return cache = parse(read(in), d); }
        } catch (Throwable t) {
            return null;
        }
    }

    private static long nextTry;
    private static int fails;
    private static final int JITTER_MS = new java.util.Random().nextInt(30 * 60_000);

    /** Is it time to ask? After midnight every TV waits its own while, up to half an hour, so they do
     *  not all come at once; a TV with no forecast yet asks right away. */
    static boolean due(Context c) {
        if (BASE.isEmpty() || SystemClock.elapsedRealtime() < nextTry || today(c) != null) return false;
        Calendar n = Calendar.getInstance();
        long since = (n.get(Calendar.HOUR_OF_DAY) * 60L + n.get(Calendar.MINUTE)) * 60_000L;
        return since >= JITTER_MS || !file(c).isFile();
    }

    /** Network call: off the UI thread. True when today's forecast is here. */
    static boolean refresh(Context c) {
        String d = dateKey(Calendar.getInstance());
        String path = BASE.replaceFirst("^https?://", "") + "/v1/days/" + d + "/all.json", err = "";
        // HTTPS first; old TVs have no fresh root certificates or a wrong clock: plain HTTP then, as
        // with the weather (nothing about the owner is in the request)
        for (String scheme : new String[]{"https://", "http://"}) {
            try {
                String body = get(scheme + path);
                Day day = parse(body, d);
                File tmp = new File(c.getFilesDir(), "horoscope.tmp");
                try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(body.getBytes("UTF-8")); }
                if (!tmp.renameTo(file(c))) throw new java.io.IOException("not saved");
                synchronized (Horoscope.class) { cache = day; }
                fails = 0;
                return true;
            } catch (Exception e) {
                err += (err.isEmpty() ? "" : " / ") + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        // the TV has just been switched on and Wi-Fi is not up yet: soon again, then once an hour
        int[] wait = {1, 5, 15, 60};
        nextTry = SystemClock.elapsedRealtime() + wait[Math.min(fails++, wait.length - 1)] * 60_000L;
        HomeKeyService.log("horoscope: not loaded (" + err + ")");
        return false;
    }

    static Day parse(String body, String date) throws Exception {
        JSONObject o = new JSONObject(body);
        if (o.optInt("version") != 1 || !date.equals(o.optString("date"))) throw new Exception("not today's file");
        Day d = new Day();
        d.date = date;
        d.texts = o.getJSONObject("forecasts");
        JSONArray t = o.getJSONArray("topics");
        for (int i = 0; i < t.length() && d.topics.size() < 6; i++) {
            JSONObject x = t.getJSONObject(i);
            String id = x.getString("id");
            if (d.texts.optJSONObject(id) == null || d.topics.contains(id)) continue;
            d.topics.add(id);
            d.names.add(clean(x.optString("name", id), 24));
        }
        if (d.topics.isEmpty()) throw new Exception("no topics");
        JSONObject a = o.optJSONObject("author");
        if (a != null) {
            d.author = str(a, "name", 40);
            d.title = str(a, "title", 30);
            String u = str(a, "url", 200);
            if (allowed(u)) {
                d.url = u;
                d.urlLabel = str(a, "url_label", 40);
                if (d.urlLabel.isEmpty()) d.urlLabel = u.replaceFirst("^https://(www\\.)?", "").replaceFirst("/$", "");
            }
        }
        return d;
    }

    private static String str(JSONObject o, String k, int max) { return o.isNull(k) ? "" : clean(o.optString(k, ""), max); }

    static boolean allowed(String u) {
        try {
            java.net.URI x = new java.net.URI(u);
            if (!"https".equals(x.getScheme()) || x.getHost() == null || x.getUserInfo() != null) return false;
            String h = x.getHost().toLowerCase(Locale.US);
            for (String l : LINKS) if (h.equals(l) || h.endsWith("." + l)) return true;
        } catch (Exception ignored) {}
        return false;
    }

    private static String clean(String s, int max) {
        s = s.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return s.length() <= max ? s : s.substring(0, max - 1).trim() + "…";
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "TVCleanzerLauncher");
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            b.write(buf, 0, n);
            if (b.size() > 256 * 1024) throw new java.io.IOException("too large");
        }
        return b.toString("UTF-8");
    }

    // ── trial texts for a test TV, until the service is there ──

    private static Day trial(String date) {
        try {
            String[][] w = {{
                    "День подойдёт для дел, которые давно откладывали. Начните с самого короткого: дальше пойдёт легче.",
                    "Утром не спешите с ответами. К середине дня появится деталь, которая всё расставит по местам.",
                    "Много разговоров и мало тишины. Оставьте себе полчаса без телефона, и вечер будет спокойнее.",
                    "Домашние дела сегодня идут быстрее обычного. Попросите о помощи: откажут вряд ли.",
            }, {
                    "Сегодня лучше спросить прямо, чем додумывать. Короткий разговор вечером снимет то, что копилось всю неделю.",
                    "Небольшой знак внимания сработает лучше длинных объяснений.",
                    "Старая тема может всплыть снова. Не отвечайте сразу, дайте себе время до вечера.",
            }, {
                    "Не торопитесь с крупной покупкой: к вечеру найдётся вариант спокойнее.",
                    "Проверьте подписки и мелкие списания. Там найдётся лишнее.",
                    "Хороший день, чтобы записать расходы за месяц и увидеть картину целиком.",
            }, {
                    "Одно дело, доведённое до конца, сегодня важнее пяти начатых.",
                    "Коллеге понадобится совет. Он вернётся к вам помощью уже на этой неделе.",
                    "Встречу лучше перенести на вторую половину дня: утром не хватит данных.",
            }};
            JSONObject f = new JSONObject();
            JSONArray topics = new JSONArray();
            for (int t = 0; t < TOPICS.length; t++) {
                JSONObject one = new JSONObject();
                for (int s = 0; s < SIGNS.length; s++) one.put(SIGNS[s], w[t][(s + t) % w[t].length]);
                f.put(TOPICS[t], one);
                topics.put(new JSONObject().put("id", TOPICS[t]).put("name", TOPIC_NAMES[t]));
            }
            JSONObject o = new JSONObject().put("version", 1).put("date", date).put("topics", topics).put("forecasts", f)
                    .put("author", new JSONObject().put("name", "пробный текст").put("title", "").put("url", "https://t.me/zherdyevofficial"));
            return parse(o.toString(), date);
        } catch (Exception e) {
            return null;
        }
    }

    // ── the signs, drawn in one line (24 × 24) ──

    private static final String[] GLYPHS = {
            "M 12 20 L 12 9 C 12 5 9.5 3.5 7.5 3.5 C 5.5 3.5 4.5 5 4.5 7 C 4.5 9 5.7 10 7 10 M 12 9 C 12 5 14.5 3.5 16.5 3.5 C 18.5 3.5 19.5 5 19.5 7 C 19.5 9 18.3 10 17 10",
            "M 5 4 C 6 8 8.5 10 12 10 C 15.5 10 18 8 19 4 M 7 15 C 7 20.77 17 20.77 17 15 C 17 9.23 7 9.23 7 15",
            "M 6 4 C 10 5.5 14 5.5 18 4 M 6 20 C 10 18.5 14 18.5 18 20 M 9.5 5 L 9.5 19 M 14.5 5 L 14.5 19",
            "M 5 9 C 5 11.89 10 11.89 10 9 C 10 6.11 5 6.11 5 9 M 14 15 C 14 17.89 19 17.89 19 15 C 19 12.11 14 12.11 14 15 M 5 8 C 8 4 14 3.5 19 6 M 19 16 C 16 20 10 20.5 5 18",
            "M 5 14 C 5 17.46 11 17.46 11 14 C 11 10.54 5 10.54 5 14 M 10.5 12.5 C 9 9 8 4.5 12.5 4.5 C 17 4.5 17 9 15 13 C 13 17 14 20 18 19",
            "M 4 5 C 5.5 5 6 6 6 7 L 6 17 M 6 8 C 6 6 10 5 10 8 L 10 17 M 10 8 C 10 6 14 5 14 8 L 14 16 C 14 18 15.5 20 18 20 M 14 11 C 16 8 19 9.5 18.5 12.5 C 18 15.5 15 18 12 20",
            "M 4 20 L 20 20 M 4 16 L 9 16 C 7.5 15 6.5 13.3 6.5 11.3 C 6.5 4.95 17.5 4.95 17.5 11.3 C 17.5 13.3 16.5 15 15 16 L 20 16",
            "M 4 5 C 5.5 5 6 6 6 7 L 6 17 M 6 8 C 6 6 10 5 10 8 L 10 17 M 10 8 C 10 6 14 5 14 8 L 14 16 C 14 18 15 19 17 19 L 20 19 M 18 17 L 20 19 L 18 21",
            "M 5 19 L 19 5 M 12 5 L 19 5 L 19 12 M 7 12 L 12 17",
            "M 4 5 C 6 5 7 7 7 9 L 7 15 M 7 9 C 7 6 12 5 12 9 L 12 16 C 12 19 10.5 20.5 8.5 20.5 M 12 15 C 12 16.76 13.44 18.2 15.2 18.2 C 13.5 18.2 12 17 12 15",
            "M 3 10 L 6.5 7 L 10 10 L 13.5 7 L 17 10 L 20.5 7 M 3 17 L 6.5 14 L 10 17 L 13.5 14 L 17 17 L 20.5 14",
            "M 6 4 C 9.5 9 9.5 15 6 20 M 18 4 C 14.5 9 14.5 15 18 20 M 5 12 L 19 12",
    };

    static final class Glyph extends View {
        private final Path path = new Path(), scaled = new Path();
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int sign = -1;

        Glyph(Context c, int color) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(color);
        }

        void sign(int i) {
            if (i == sign || i < 0 || i >= GLYPHS.length) return;
            sign = i;
            path.reset();
            String[] t = GLYPHS[i].split(" ");
            for (int k = 0; k < t.length; ) {
                char op = t[k++].charAt(0);
                int n = op == 'C' ? 6 : 2;
                float[] v = new float[n];
                for (int j = 0; j < n; j++) v[j] = Float.parseFloat(t[k++]);
                if (op == 'M') path.moveTo(v[0], v[1]);
                else if (op == 'L') path.lineTo(v[0], v[1]);
                else path.cubicTo(v[0], v[1], v[2], v[3], v[4], v[5]);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float k = Math.min(getWidth(), getHeight()) / 24f;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(k, k);
            path.transform(m, scaled);
            line.setStrokeWidth(1.6f * k);
            c.drawPath(scaled, line);
        }
    }
}
