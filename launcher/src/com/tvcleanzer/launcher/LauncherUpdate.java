package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;

/**
 * 3.33: the launcher updated on the TV itself, without debugging and the phone (RODION, 31.12.2026:
 * «чтобы не приходилось каждый раз подключаться через отладку ради обновления»). The newest release on
 * GitHub carries launcher.json (the version and the file's SHA-256) and TVCleanzer-Launcher.apk.
 * Nothing is sent but the request itself, and nothing is installed without the owner: Android asks.
 */
final class LauncherUpdate {
    private LauncherUpdate() {}

    private static final String BASE =
            "https://github.com/Meteoric-Potential-Unipessoal-Lda/tvcleanzer/releases/latest/download/";
    private static final long DAY_MS = 24 * 3600_000L;

    static final class Found {
        int code;
        String name = "", sha256 = "";
    }

    interface Progress { void at(int percent); }

    static File file(Context c) { return new File(c.getCacheDir(), "launcher-update.apk"); }

    static int current(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE; // not known: nothing is newer
        }
    }

    /** What the newest release holds; newer or not is for the caller to say. Off the main thread. */
    static Found latest() throws Exception {
        HttpURLConnection c = open(BASE + "launcher.json");
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            InputStream in = c.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < 64 * 1024) b.write(buf, 0, n);
            JSONObject j = new JSONObject(b.toString("UTF-8").replace("\uFEFF", ""));
            Found f = new Found();
            f.code = j.getInt("code");
            f.name = j.getString("name");
            f.sha256 = j.getString("sha256").toLowerCase(java.util.Locale.ROOT);
            if (!f.name.matches("[0-9.]{1,12}") || !f.sha256.matches("[0-9a-f]{64}")) throw new IOException("answer");
            return f;
        } finally {
            c.disconnect();
        }
    }

    /** The file, checked: whole, ours, signed by the same key and newer than this one. */
    static File download(Context ctx, Found f, Progress p) throws Exception {
        File out = file(ctx);
        HttpURLConnection c = open(BASE + "TVCleanzer-Launcher.apk");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(out)) {
            long total = c.getContentLength(), got = 0;
            byte[] buf = new byte[64 * 1024];
            int n, last = -1;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
                int pc = total > 0 ? (int) (got * 100 / total) : 0;
                if (pc != last) { last = pc; p.at(pc); }
            }
        } finally {
            c.disconnect();
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format("%02x", b));
        String bad = !hex.toString().equals(f.sha256) ? "not whole" : check(ctx, out);
        if (bad != null) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw new IOException(bad);
        }
        return out;
    }

    private static String check(Context ctx, File apk) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo a = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
        PackageInfo b = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
        if (a == null || !ctx.getPackageName().equals(a.packageName)) return "not our file";
        if (a.versionCode <= b.versionCode) return "not newer";
        Signature[] x = a.signatures, y = b.signatures;
        if (x == null || y == null || x.length == 0
                || !new HashSet<>(Arrays.asList(x)).equals(new HashSet<>(Arrays.asList(y)))) return "another signature";
        return null;
    }

    static void write(File apk, OutputStream o) throws IOException {
        try (InputStream in = new FileInputStream(apk)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "TVCleanzer-Launcher");
            int st = c.getResponseCode();
            if (st == 200) return c;
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if (st / 100 != 3) throw new IOException("HTTP " + st);
            if (loc == null || !loc.startsWith("https://")) throw new IOException("redirect");
            u = loc;
        }
        throw new IOException("redirects");
    }

    private static volatile boolean busy;

    /** «Сообщать о новых версиях» (off by default): once a day from our home, one word per version. */
    static void maybeTell(final Context ctx) {
        final Prefs p = new Prefs(ctx);
        final long now = System.currentTimeMillis();
        if (!p.updTell() || busy || p.kids() || Math.abs(now - p.updAt()) < DAY_MS) return;
        busy = true;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                Found f = latest();
                p.setUpdAt(now);
                if (f.code > current(app) && f.code != p.updTold()) {
                    p.setUpdTold(f.code);
                    HomeKeyService.log("update: " + f.name + " is out");
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                            android.widget.Toast.makeText(app, T.f("Вышел лаунчер {0}. Обновить: Настройки → Система", f.name),
                                    android.widget.Toast.LENGTH_LONG).show());
                }
            } catch (Throwable e) {
                // no network: asked again in an hour, not at every visit home
                p.setUpdAt(now - DAY_MS + 3600_000L);
                HomeKeyService.log("update: not checked, " + e.getClass().getSimpleName());
            } finally {
                busy = false;
            }
        }, "tvc-update");
        t.setDaemon(true);
        t.start();
    }
}
