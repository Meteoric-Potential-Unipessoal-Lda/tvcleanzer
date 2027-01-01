package com.tvcleanzer.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 3.36: every setting of the launcher as one text for the phone («Копии и сцены», TVCleanzer Pro):
 * {"v":1,"k":{"name":["b|i|l|f|s|S", value], …}}, gzip, base64url.
 * Never the PIN or whether the kids mode is on, and no passing state (weather, counters, revisions).
 * Pictures, videos and music stay on the TV.
 */
final class Backup {
    private Backup() {}

    /** The listener of the home screen waits while many settings change at once. */
    static volatile boolean restoring;
    static final String TAG = "restoreTag";
    private static final int MAX = 300_000;

    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            Prefs.PIN, Prefs.KIDS, Prefs.WALL_REV, Prefs.PHOTO_REV, Prefs.W_TEMP, Prefs.W_CODE, Prefs.W_TS, Prefs.W_ERR,
            Prefs.PREV_DREAM, Prefs.AUTOSTART_BOOT, Prefs.STOCK_OFF, Prefs.KEY_FILTER, TAG, Detector.CASE,
            "stuck", "stuckAt", "serviceWanted316", "useOrder", "useOrderAt", "updAt", "updTold", "volHalfTried273",
            "volTwice", "volTwice185", "attentive", "returns", "why", "whyAt", "restUntil", "sleep", "skinAt",
            "liveIndex", "cityLoc", "cityLocKey", "keysHint185", "surface", "warned", "bedOpenUntil", "used", "day"));
    /** What belongs to one TV: its inputs, remote and shortcuts. Not carried to another one. */
    private static final Set<String> OWN = new HashSet<>(Arrays.asList(
            Prefs.AUTOSTART, "homeAlways", "keyMap", "tvApp", Prefs.VOL_SMOOTH, "homeHold", Shortcuts.PREF));

    private static boolean skip(String k) { return SKIP.contains(k) || k.matches("[a-z]_.*"); }

    static String export(Prefs p) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, ?> e : p.sp.getAll().entrySet()) {
                Object v = e.getValue();
                if (v == null || skip(e.getKey())) continue;
                JSONArray a = new JSONArray();
                if (v instanceof Boolean) a.put("b").put(v);
                else if (v instanceof Integer) a.put("i").put(v);
                else if (v instanceof Long) a.put("l").put(v);
                else if (v instanceof Float) a.put("f").put(((Float) v).doubleValue());
                else if (v instanceof String) a.put("s").put(v);
                else if (v instanceof Set) {
                    JSONArray set = new JSONArray();
                    for (Object x : (Set<?>) v) set.put(String.valueOf(x));
                    a.put("S").put(set);
                } else continue;
                o.put(e.getKey(), a);
            }
            byte[] raw = new JSONObject().put("v", 1).put("k", o).toString().getBytes("UTF-8");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            GZIPOutputStream z = new GZIPOutputStream(out);
            z.write(raw);
            z.close();
            return Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Throwable t) {
            return "";
        }
    }

    /** All or nothing: a broken text changes nothing. [other]: the copy is from another TV. */
    static boolean restore(Context c, String text, boolean other, final String tag) {
        try {
            GZIPInputStream z = new GZIPInputStream(new ByteArrayInputStream(
                    Base64.decode(text, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = z.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX) return false;
            }
            JSONObject o = new JSONObject(out.toString("UTF-8"));
            if (o.optInt("v") != 1) return false;
            JSONObject k = o.getJSONObject("k");
            if (k.length() == 0) return false;
            final Prefs p = new Prefs(c);
            SharedPreferences.Editor e = p.sp.edit();
            for (String key : p.sp.getAll().keySet()) {
                if (!skip(key) && !(other && OWN.contains(key)) && !k.has(key)) e.remove(key); // back to its default
            }
            for (Iterator<String> it = k.keys(); it.hasNext(); ) {
                String key = it.next();
                if (skip(key) || (other && OWN.contains(key))) continue;
                JSONArray a = k.getJSONArray(key);
                switch (a.getString(0)) {
                    case "b": e.putBoolean(key, a.getBoolean(1)); break;
                    case "i": e.putInt(key, a.getInt(1)); break;
                    case "l": e.putLong(key, a.getLong(1)); break;
                    case "f": e.putFloat(key, (float) a.getDouble(1)); break;
                    case "s": e.putString(key, a.getString(1)); break;
                    case "S": {
                        Set<String> s = new HashSet<>();
                        JSONArray x = a.getJSONArray(1);
                        for (int i = 0; i < x.length(); i++) s.add(x.getString(i));
                        e.putStringSet(key, s);
                        break;
                    }
                    default: return false;
                }
            }
            e.putLong(Prefs.W_TS, 0); // another city: the weather is asked again
            restoring = true;
            final boolean ok = e.commit();
            // the changes are told on the main thread; after them one change redraws the home screen once
            new Handler(Looper.getMainLooper()).post(() -> {
                restoring = false;
                p.sp.edit().putString(TAG, tag).putInt(Prefs.WALL_REV, p.sp.getInt(Prefs.WALL_REV, 0) + 1).apply();
            });
            return ok;
        } catch (Throwable t) {
            restoring = false;
            return false;
        }
    }
}
