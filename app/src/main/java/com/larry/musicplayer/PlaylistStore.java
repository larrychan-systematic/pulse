package com.larry.musicplayer;

import android.content.ContentUris;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Track-level playlists: ordered lists of songs saved as JSON. */
public final class PlaylistStore {

    private PlaylistStore() {}

    public static JSONArray all(Context c) {
        try {
            return new JSONArray(Prefs.tplaylistsJson(c));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void saveAll(Context c, JSONArray a) {
        Prefs.setTplaylistsJson(c, a.toString());
    }

    public static List<String> names(Context c) {
        List<String> out = new ArrayList<>();
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(o.optString("name"));
        }
        return out;
    }

    public static List<Track> tracks(Context c, String name) {
        List<Track> out = new ArrayList<>();
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !name.equals(o.optString("name"))) continue;
            JSONArray ts = o.optJSONArray("tracks");
            if (ts == null) continue;
            for (int j = 0; j < ts.length(); j++) {
                Track t = fromJson(ts.optJSONObject(j));
                if (t != null) out.add(t);
            }
        }
        return out;
    }

    public static void save(Context c, String name, List<Track> tracks) {
        JSONArray all = all(c);
        JSONArray ts = new JSONArray();
        for (Track t : tracks) ts.put(toJson(t));
        JSONObject obj = new JSONObject();
        try {
            obj.put("name", name);
            obj.put("tracks", ts);
        } catch (Exception ignored) { }
        boolean replaced = false;
        try {
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.optJSONObject(i);
                if (o != null && name.equals(o.optString("name"))) {
                    all.put(i, obj);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) all.put(obj);
        } catch (Exception ignored) { }
        saveAll(c, all);
    }

    public static void delete(Context c, String name) {
        JSONArray all = all(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o != null && !name.equals(o.optString("name"))) out.put(o);
        }
        saveAll(c, out);
    }

    public static JSONObject toJson(Track t) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", t.id);
            o.put("title", t.title);
            o.put("artist", t.artist);
            o.put("album", t.album);
            o.put("dur", t.durationMs);
            o.put("folder", t.folder);
            o.put("uri", t.uri == null ? "" : t.uri.toString());
        } catch (Exception ignored) { }
        return o;
    }

    public static Track fromJson(JSONObject o) {
        if (o == null) return null;
        Track t = new Track();
        t.id = o.optLong("id");
        t.title = o.optString("title");
        t.artist = o.optString("artist");
        t.album = o.optString("album");
        t.durationMs = o.optLong("dur");
        t.folder = o.optString("folder");
        String u = o.optString("uri");
        if (u == null || u.isEmpty()) {
            if (t.id <= 0) return null;
            t.uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, t.id);
        } else {
            t.uri = Uri.parse(u);
        }
        return t;
    }
}
