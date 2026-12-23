package com.tvcleanzer.launcher;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Current weather for the clock home screen. Open-Meteo (free, no key, no account): the phone
 * app geocodes the city the owner typed and sends its coordinates; the TV asks for the current
 * temperature and weather code every 30 minutes. Nothing about the owner is sent anywhere.
 */
final class Weather {
    private Weather() {}

    // 1.48: 15 minutes, was 30 (a Hyundai owner: «облачно» on the home screen while the forecast,
    // fetched just then, already said «морось»)
    static final long MAX_AGE_MS = 15 * 60 * 1000L;

    /** Network call: run off the UI thread. Returns true when fresh data was saved. */
    static boolean refreshIfStale(Prefs p) { return refreshIfStale(p, MAX_AGE_MS); }

    static boolean refreshIfStale(Prefs p, long maxAge) {
        if (!p.hasWeather()) return false;
        if (System.currentTimeMillis() - p.weatherTs() < maxAge) return false;
        String q = String.format(Locale.US,
                "api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code&timezone=auto",
                p.weatherLat(), p.weatherLon());
        localizeCity(p);
        String err;
        try {
            fetch("https://" + q, p);
            return true;
        } catch (Exception e) {
            err = name(e);
        }
        // Old TVs: no fresh root certificates or a broken clock, so HTTPS fails. The request
        // carries only the city coordinates, so plain HTTP is an acceptable fallback.
        try {
            fetch("http://" + q, p);
            return true;
        } catch (Exception e) {
            err += " / " + name(e);
        }
        // Open-Meteo unreachable from some networks: the Norwegian Met Institute as a second source.
        try {
            fetchMetNo(p);
            return true;
        } catch (Exception e) {
            p.setWeatherError(err + " / met.no " + name(e));
            return false;
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            // api.met.no asks every client to name itself
            c.setRequestProperty("User-Agent", "TVCleanzerLauncher/0.55 (dayavacorp@gmail.com)");
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static void fetchMetNo(Prefs p) throws Exception {
        String body = get(String.format(Locale.US,
                "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.3f&lon=%.3f",
                p.weatherLat(), p.weatherLon()));
        JSONObject first = new JSONObject(body).getJSONObject("properties")
                .getJSONArray("timeseries").getJSONObject(0).getJSONObject("data");
        double t = first.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature");
        String sym = "";
        JSONObject next = first.optJSONObject("next_1_hours");
        if (next == null) next = first.optJSONObject("next_6_hours");
        if (next != null) sym = next.getJSONObject("summary").optString("symbol_code", "");
        p.setWeatherNow((int) Math.round(t), wmo(sym));
    }

    /** met.no symbol ("lightrainshowers_day") → the WMO code that [describe] knows. 1.30: the
     *  strength too (light / heavy), so the icons tell drizzle-like rain from a downpour. */
    static int wmo(String sym) {
        String s = sym.replaceAll("_(day|night|polartwilight)$", "");
        boolean heavy = s.startsWith("heavy"), light = s.startsWith("light");
        if (s.contains("thunder")) return 96; // met.no's thunder always comes with rain, sleet or snow
        if (s.contains("snowshowers")) return heavy ? 86 : 85;
        if (s.contains("sleetshowers")) return heavy ? 67 : 66;
        if (s.contains("rainshowers")) return heavy ? 82 : light ? 80 : 81;
        if (s.contains("snow")) return heavy ? 75 : light ? 71 : 73;
        if (s.contains("sleet")) return heavy ? 67 : 66;
        if (s.contains("drizzle")) return 53;
        if (s.contains("rain")) return heavy ? 65 : light ? 61 : 63;
        if (s.equals("fog")) return 45;
        if (s.equals("cloudy")) return 3;
        if (s.equals("partlycloudy")) return 2;
        if (s.equals("fair")) return 1;
        if (s.equals("clearsky")) return 0;
        return 3;
    }

    /** A city found by name (typed on the TV). */
    /** 2.26: the city's name in the TV's language, once per city and language: the geocoder's
     *  result nearest to the saved coordinates (the phone sends the name as the owner typed it). */
    private static void localizeCity(Prefs p) {
        String lang = Locale.getDefault().getLanguage();
        String key = p.weatherCity() + "|" + lang;
        if (key.equals(p.cityLocKey())) return;
        java.util.List<Place> found = search(p.weatherCity());
        if (found == null) return; // no connection: next time
        String best = "";
        double bestD = 0.6; // degrees, ~50 km
        for (Place pl : found) {
            double d = Math.hypot(pl.lat - p.weatherLat(), pl.lon - p.weatherLon());
            if (d < bestD) { bestD = d; best = pl.city; }
        }
        p.setCityLoc(key, best);
    }

    static final class Place {
        final String city, label;
        final float lat, lon;
        Place(String city, String label, float lat, float lon) { this.city = city; this.label = label; this.lat = lat; this.lon = lon; }
    }

    /** Cities by name from Open-Meteo's geocoder, in the TV's language. Network: off the UI
     *  thread. Null when there is no connection, empty when nothing matched. */
    static java.util.List<Place> search(String name) {
        String lang = Locale.getDefault().getLanguage();
        String q;
        try {
            q = "geocoding-api.open-meteo.com/v1/search?count=8&format=json&language="
                    + (lang.isEmpty() ? "en" : lang) + "&name=" + java.net.URLEncoder.encode(name, "UTF-8");
        } catch (Exception e) {
            return null;
        }
        String body = null;
        for (String scheme : new String[]{"https://", "http://"}) {
            try { body = get(scheme + q); break; } catch (Exception ignored) {}
        }
        if (body == null) return null;
        java.util.List<Place> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray rs = new JSONObject(body).optJSONArray("results");
            if (rs == null) return out;
            for (int i = 0; i < rs.length(); i++) {
                JSONObject r = rs.getJSONObject(i);
                String city = r.optString("name");
                if (city.isEmpty()) continue;
                StringBuilder label = new StringBuilder(city);
                for (String k : new String[]{"admin1", "country"}) {
                    String v = r.optString(k);
                    if (!v.isEmpty() && !v.equals(city)) label.append(", ").append(v);
                }
                out.add(new Place(city, label.toString(), (float) r.getDouble("latitude"), (float) r.getDouble("longitude")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** A day of the forecast (1.42): local midnight, the WMO code, the highest and lowest. */
    static final class Day {
        final long dayMs;
        final int code, max, min;
        Day(long dayMs, int code, int max, int min) { this.dayMs = dayMs; this.code = code; this.max = max; this.min = min; }
    }

    /** The week ahead (ForecastActivity): Open-Meteo over HTTPS, then HTTP, then met.no. Network:
     *  off the UI thread. Null when nothing answered. */
    static java.util.List<Day> forecast(Prefs p) {
        String q = String.format(Locale.US,
                "api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=7",
                p.weatherLat(), p.weatherLon());
        for (String scheme : new String[]{"https://", "http://"}) {
            try {
                JSONObject d = new JSONObject(get(scheme + q)).getJSONObject("daily");
                org.json.JSONArray t = d.getJSONArray("time"), c = d.getJSONArray("weather_code"),
                        hi = d.getJSONArray("temperature_2m_max"), lo = d.getJSONArray("temperature_2m_min");
                java.util.List<Day> out = new java.util.ArrayList<>();
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US);
                for (int i = 0; i < t.length(); i++) {
                    if (c.isNull(i) || hi.isNull(i) || lo.isNull(i)) continue;
                    out.add(new Day(f.parse(t.getString(i)).getTime(), c.getInt(i),
                            (int) Math.round(hi.getDouble(i)), (int) Math.round(lo.getDouble(i))));
                }
                if (!out.isEmpty()) return out;
            } catch (Exception ignored) {}
        }
        try {
            return forecastMetNo(p);
        } catch (Exception e) {
            return null;
        }
    }

    /** met.no's hourly / 6-hourly series folded into days (local time): highest and lowest,
     *  and the sky of the hour nearest midday. */
    private static java.util.List<Day> forecastMetNo(Prefs p) throws Exception {
        org.json.JSONArray ts = new JSONObject(get(String.format(Locale.US,
                "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.3f&lon=%.3f",
                p.weatherLat(), p.weatherLon()))).getJSONObject("properties").getJSONArray("timeseries");
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        java.util.LinkedHashMap<Long, int[]> days = new java.util.LinkedHashMap<>(); // max, min, code, distance to noon
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int i = 0; i < ts.length(); i++) {
            JSONObject e = ts.getJSONObject(i);
            cal.setTime(iso.parse(e.getString("time")));
            int hour = cal.get(java.util.Calendar.HOUR_OF_DAY);
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
            cal.set(java.util.Calendar.MINUTE, 0);
            cal.set(java.util.Calendar.SECOND, 0);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            long day = cal.getTimeInMillis();
            JSONObject data = e.getJSONObject("data");
            int t = (int) Math.round(data.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature"));
            JSONObject next = data.optJSONObject("next_1_hours");
            if (next == null) next = data.optJSONObject("next_6_hours");
            int code = next == null ? -1 : wmo(next.getJSONObject("summary").optString("symbol_code", ""));
            int[] d = days.get(day);
            if (d == null) days.put(day, d = new int[]{t, t, -1, 99});
            d[0] = Math.max(d[0], t);
            d[1] = Math.min(d[1], t);
            if (code >= 0 && Math.abs(hour - 13) < d[3]) { d[2] = code; d[3] = Math.abs(hour - 13); }
        }
        java.util.List<Day> out = new java.util.ArrayList<>();
        for (java.util.Map.Entry<Long, int[]> en : days.entrySet()) {
            int[] d = en.getValue();
            // a day the series only touches (its last hours past midnight) is left out
            if (d[2] >= 0 && d[3] <= 4) out.add(new Day(en.getKey(), d[2], d[0], d[1]));
        }
        return out;
    }

    private static void fetch(String url, Prefs p) throws Exception {
        JSONObject cur = new JSONObject(get(url)).getJSONObject("current");
        p.setWeatherNow((int) Math.round(cur.getDouble("temperature_2m")), cur.getInt("weather_code"));
    }

    private static String name(Exception e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    /** "6° · облачно · Оренбург", or null when there is nothing (yet) to show. */
    static String line(Prefs p) {
        if (!p.hasWeather()) return null;
        if (p.weatherTs() == 0) return p.weatherError().isEmpty() ? null : city(p) + T.t("погода недоступна");
        if (System.currentTimeMillis() - p.weatherTs() > 6 * 60 * 60 * 1000L) return null; // too old
        int t = p.weatherTemp();
        return (t > 0 ? "+" : "") + t + "°" + (p.showSky() ? " · " + describe(p.weatherCode()) : "")
                + (p.showCity() ? " · " + p.cityName() : "");
    }

    /** «+16°» for the top bar's weather block (1.31), or null with no fresh answer. */
    static String temp(Prefs p) {
        if (!p.hasWeather() || p.weatherTs() == 0) return null;
        int t = p.weatherTemp();
        return (t > 0 ? "+" : "") + t + "°";
    }

    /** «Наманган · переменная облачность» under it (1.31), or «Наманган · погода недоступна». */
    static String detail(Prefs p) {
        if (!p.hasWeather()) return null;
        if (p.weatherTs() == 0) return city(p) + T.t("погода недоступна");
        // 2.94: the sky's word may be hidden; with the city hidden too there is nothing to show
        if (!p.showSky()) return p.showCity() ? p.cityName() : null;
        return city(p) + describe(p.weatherCode());
    }

    /** «Оренбург · », or nothing where the owner hid the city (1.41). */
    private static String city(Prefs p) { return p.showCity() ? p.cityName() + " · " : ""; }

    /** WMO weather interpretation codes (Open-Meteo). */
    static String describe(int code) {
        if (code == 0) return T.t("ясно");
        if (code <= 2) return T.t("переменная облачность");
        if (code == 3) return T.t("пасмурно");
        if (code == 45 || code == 48) return T.t("туман");
        if (code >= 51 && code <= 57) return T.t("морось");
        if (code >= 61 && code <= 67) return T.t("дождь");
        if (code >= 71 && code <= 77) return T.t("снег");
        if (code >= 80 && code <= 82) return T.t("ливень");
        if (code == 85 || code == 86) return T.t("снегопад");
        if (code >= 95) return T.t("гроза");
        return T.t("облачно");
    }
}
