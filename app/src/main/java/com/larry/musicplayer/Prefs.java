package com.larry.musicplayer;

import android.content.Context;
import android.content.SharedPreferences;

/** Small settings store: car Bluetooth, auto-start, last track, last volume. */
public final class Prefs {

    private static final String FILE = "pulse";
    public static final int DEFAULT_VOLUME = -1;

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String carMac(Context c) { return sp(c).getString("car_mac", ""); }
    public static String carName(Context c) { return sp(c).getString("car_name", ""); }
    public static void setCar(Context c, String mac, String name) {
        sp(c).edit().putString("car_mac", mac == null ? "" : mac)
                .putString("car_name", name == null ? "" : name).apply();
    }

    public static boolean autoStart(Context c) { return sp(c).getBoolean("auto_start", true); }
    public static void setAutoStart(Context c, boolean v) {
        sp(c).edit().putBoolean("auto_start", v).apply();
    }

    public static int lastIndex(Context c) { return sp(c).getInt("last_index", 0); }
    public static void setLastIndex(Context c, int i) {
        sp(c).edit().putInt("last_index", i).apply();
    }

    public static int volume(Context c) { return sp(c).getInt("volume", DEFAULT_VOLUME); }
    public static void setVolume(Context c, int v) {
        sp(c).edit().putInt("volume", v).apply();
    }

    /** JSON array of selected folder paths (ordered: that is the play order). */
    public static String foldersJson(Context c) { return sp(c).getString("folders", "[]"); }
    public static void setFoldersJson(Context c, String json) {
        sp(c).edit().putString("folders", json == null ? "[]" : json).apply();
    }

    /** JSON array of saved playlists: [{"name":"...","folders":["Music/A/","Music/B/"]}]. */
    public static String playlistsJson(Context c) { return sp(c).getString("playlists", "[]"); }
    public static void setPlaylistsJson(Context c, String json) {
        sp(c).edit().putString("playlists", json == null ? "[]" : json).apply();
    }

    public static void logEvent(Context c, String s) {
        try {
            org.json.JSONArray a = new org.json.JSONArray(sp(c).getString("events", "[]"));
            String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            a.put(ts + " " + s);
            while (a.length() > 40) a.remove(0);
            sp(c).edit().putString("events", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }
    public static String events(Context c) { return sp(c).getString("events", "[]"); }
    public static void clearEvents(Context c) { sp(c).edit().putString("events", "[]").apply(); }

    public static void setLastError(Context c, String s) {
        sp(c).edit().putString("last_error", s == null ? "" : s).apply();
    }
    public static String lastError(Context c) { return sp(c).getString("last_error", ""); }

    public static String activePlaylist(Context c) { return sp(c).getString("active_playlist", ""); }
    public static void setActivePlaylist(Context c, String name) {
        sp(c).edit().putString("active_playlist", name == null ? "" : name).apply();
    }

    // ---------------------------------------------------------------- v2

    public static String tplaylistsJson(Context c) { return sp(c).getString("tplaylists", "[]"); }
    public static void setTplaylistsJson(Context c, String j) {
        sp(c).edit().putString("tplaylists", j == null ? "[]" : j).apply();
    }

    /** "folder" = folder filter mode, "playlist" = an active track playlist. */
    public static String queueMode(Context c) { return sp(c).getString("queue_mode", "folder"); }
    public static void setQueueMode(Context c, String m) {
        sp(c).edit().putString("queue_mode", m == null ? "folder" : m).apply();
    }
    public static String activeTpl(Context c) { return sp(c).getString("active_tpl", ""); }
    public static void setActiveTpl(Context c, String n) {
        sp(c).edit().putString("active_tpl", n == null ? "" : n).apply();
    }

    /** 0 = off, 1 = repeat all, 2 = repeat one. */
    public static int repeatMode(Context c) { return sp(c).getInt("repeat_mode", 1); }
    public static void setRepeatMode(Context c, int m) {
        sp(c).edit().putInt("repeat_mode", Math.max(0, Math.min(2, m))).apply();
    }

    public static boolean crossfadeEnabled(Context c) { return sp(c).getBoolean("crossfade", true); }
    public static void setCrossfadeEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("crossfade", v).apply();
    }

    public static boolean resumeEnabled(Context c) { return sp(c).getBoolean("resume_pos", true); }
    public static void setResumeEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("resume_pos", v).apply();
    }

    public static int position(Context c, long id) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp(c).getString("positions", "{}"));
            if (!o.has(String.valueOf(id))) return 0;
            return o.optInt(String.valueOf(id), 0);
        } catch (Exception e) { return 0; }
    }

    public static void setPosition(Context c, long id, int ms) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp(c).getString("positions", "{}"));
            o.put(String.valueOf(id), Math.max(0, ms));
            sp(c).edit().putString("positions", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static int rating(Context c, long id) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp(c).getString("ratings", "{}"));
            return o.optInt(String.valueOf(id), 0);
        } catch (Exception e) { return 0; }
    }

    public static void setRating(Context c, long id, int r) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp(c).getString("ratings", "{}"));
            if (r <= 0) o.remove(String.valueOf(id));
            else o.put(String.valueOf(id), Math.min(5, r));
            sp(c).edit().putString("ratings", o.toString()).apply();
        } catch (Exception ignored) { }
    }
}
