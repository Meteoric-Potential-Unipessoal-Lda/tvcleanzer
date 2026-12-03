package com.tvcleanzer.launcher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 2.01: the partner's TV API, called from the TV itself («Защищённое соединение»). Never logs
 *  the poll token, the 4-digit code, the profile link or the deep link (the partner's rule). */
final class PartnerTv {
    static final String REF = "ppnmx6rdeq";
    static final String CLIENT = "tvcleanzer-tv";
    static final String HAPP = "su.happ.proxyutility";

    private static final List<String> mirrors = new ArrayList<>();
    static {
        mirrors.add("https://lk-proxy-v4-nhl6mjns2a-ew.a.run.app/api/partner-tv");
        mirrors.add("https://lokavpn.com/api/partner-tv");
    }

    private static final Pattern PKG = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$");
    private static final Pattern B64 = Pattern.compile("^[A-Za-z0-9+/=_-]+$");

    static final class Fail extends Exception {
        final int status;
        final String code;
        Fail(int status, String code) {
            super("partner tv: " + status + " " + code);
            this.status = status;
            this.code = code;
        }
    }

    static final class Config {
        String packageId = HAPP;
        final List<String> legacy = new ArrayList<>();
        String apkUrl;
        String routingB64;
    }

    static final class Session {
        String confirmCode, pollToken, qrUrl;
        long expiresAtMs;
    }

    static final class Poll {
        String status = "pending";
        boolean confirmed;
        int pollAfterMs = 3000;
        String deepLink;
    }

    static Config config() throws IOException, Fail {
        JSONObject j = call("GET", "/config", null, null);
        Config c = new Config();
        JSONObject tv = j.optJSONObject("tvClient");
        if (tv != null) {
            String p = tv.optString("packageId", HAPP);
            if (PKG.matcher(p).matches()) c.packageId = p;
            JSONArray l = tv.optJSONArray("legacyPackageIds");
            if (l != null) for (int i = 0; i < l.length(); i++) {
                String q = l.optString(i, "");
                if (PKG.matcher(q).matches()) c.legacy.add(q);
            }
            String apk = tv.optString("apkUrl", "");
            if (apk.startsWith("https://") && !apk.matches(".*\\s.*")) c.apkUrl = apk;
            String r = tv.optString("routingProfileB64", "");
            if (!r.isEmpty() && B64.matcher(r).matches()) c.routingB64 = r;
        }
        JSONArray m = j.optJSONArray("apiMirrors");
        if (m != null) {
            List<String> fresh = new ArrayList<>();
            for (int i = 0; i < m.length(); i++) {
                String u = m.optString(i, "");
                if (u.startsWith("https://") && !u.matches(".*\\s.*")) fresh.add(u.replaceAll("/+$", ""));
            }
            if (!fresh.isEmpty()) synchronized (mirrors) { mirrors.clear(); mirrors.addAll(fresh); }
        }
        return c;
    }

    static Session start() throws IOException, Fail {
        JSONObject body = new JSONObject();
        try {
            body.put("ref", REF);
            body.put("client", CLIENT);
        } catch (Exception ignored) {}
        JSONObject j = call("POST", "/sessions", body.toString(), null);
        Session s = new Session();
        s.confirmCode = j.optString("confirmCode", "");
        s.pollToken = j.optString("pollToken", "");
        String q = j.optString("qrUrl", "");
        if (q.isEmpty()) q = j.optString("botUrl", "");
        s.qrUrl = q.startsWith("https://") ? q : "";
        s.expiresAtMs = System.currentTimeMillis() + Math.max(60, j.optInt("expiresIn", 900)) * 1000L;
        if (!s.confirmCode.matches("\\d{4}") || s.pollToken.isEmpty() || s.qrUrl.isEmpty()) throw new Fail(200, "BAD_ANSWER");
        return s;
    }

    static Poll poll(String token) throws IOException, Fail {
        JSONObject j = call("POST", "/sessions/poll", "{}", token);
        Poll p = new Poll();
        p.status = j.optString("status", "pending");
        p.confirmed = j.optBoolean("confirmed", false);
        p.pollAfterMs = Math.max(1500, Math.min(15000, j.optInt("pollAfterMs", 3000)));
        String d = j.optString("deepLink", "");
        if ("ready".equals(p.status)) {
            if (!d.startsWith("happ://add/https://") || d.matches(".*[\\s'\"].*")) throw new Fail(200, "BAD_LINK");
            p.deepLink = d;
        }
        return p;
    }

    static void sendTvCode(String token, String raw) throws IOException, Fail {
        String code = raw.replaceAll("[\\s-]", "");
        if (!code.matches("[A-Za-z0-9]{5}")) throw new Fail(400, "TV_CODE_INVALID");
        JSONObject body = new JSONObject();
        try { body.put("tvCode", code); } catch (Exception ignored) {}
        call("POST", "/sessions/send-tv-code", body.toString(), token);
    }

    /** The mirrors in turn on a network error; an answer from the server is final. */
    private static JSONObject call(String method, String path, String body, String token) throws IOException, Fail {
        List<String> list;
        synchronized (mirrors) { list = new ArrayList<>(mirrors); }
        IOException last = null;
        for (String base : list) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(base + path).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestMethod(method);
                c.setRequestProperty("Accept", "application/json");
                if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
                if (body != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    OutputStream o = c.getOutputStream();
                    o.write(body.getBytes("UTF-8"));
                    o.close();
                }
                int st = c.getResponseCode();
                InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
                String text = in == null ? "" : read(in);
                JSONObject j;
                try { j = new JSONObject(text.isEmpty() ? "{}" : text); } catch (Exception e) { j = new JSONObject(); }
                if (st >= 400) {
                    String code = j.optString("code", "");
                    HomeKeyService.log("partner tv: " + path + " → " + st + (code.isEmpty() ? "" : " " + code));
                    throw new Fail(st, code);
                }
                return j;
            } catch (IOException e) {
                last = e;
                HomeKeyService.log("partner tv: " + path + " via " + host(base) + " failed: " + e.getClass().getSimpleName());
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw last != null ? last : new IOException("no mirror");
    }

    private static String host(String u) {
        try { return new URL(u).getHost(); } catch (Exception e) { return "?"; }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    interface Progress { void at(int percent); }

    /** Happ's APK into the launcher's cache; checked to be a zip (an APK starts with PK). */
    static File download(Context ctx, String url, Progress p) throws IOException {
        File out = new File(ctx.getCacheDir(), "happ.apk");
        HttpURLConnection c = null;
        String u = url;
        try {
            for (int hop = 0; hop < 6; hop++) {
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000);
                c.setReadTimeout(30000);
                int st = c.getResponseCode();
                if (st / 100 == 3) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    c = null;
                    if (loc == null || !loc.startsWith("https://")) throw new IOException("redirect");
                    u = loc;
                    continue;
                }
                if (st != 200) throw new IOException("HTTP " + st);
                break;
            }
            if (c == null) throw new IOException("redirects");
            long total = c.getContentLength();
            InputStream in = c.getInputStream();
            OutputStream o = new FileOutputStream(out);
            byte[] buf = new byte[64 * 1024];
            long got = 0;
            int n, last = -1;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                got += n;
                if (total > 0) {
                    int pc = (int) (got * 100 / total);
                    if (pc != last) { last = pc; p.at(pc); }
                }
            }
            o.close();
            in.close();
        } finally {
            if (c != null) c.disconnect();
        }
        java.io.FileInputStream f = new java.io.FileInputStream(out);
        int a = f.read(), b = f.read();
        f.close();
        if (a != 'P' || b != 'K' || out.length() < 100_000) {
            out.delete();
            throw new IOException("not an apk");
        }
        return out;
    }
}
