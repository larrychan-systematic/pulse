package com.larry.musicplayer;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** MediaStore scan restricted to mp3 and flac, with folder filtering. */
public final class Library {

    private Library() {}

    public static List<Track> scan(Context c) {
        List<Track> out = new ArrayList<>();
        Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        boolean modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;

        List<String> cols = new ArrayList<>();
        cols.add(MediaStore.Audio.Media._ID);          // 0
        cols.add(MediaStore.Audio.Media.TITLE);        // 1
        cols.add(MediaStore.Audio.Media.ARTIST);       // 2
        cols.add(MediaStore.Audio.Media.ALBUM);        // 3
        cols.add(MediaStore.Audio.Media.DURATION);     // 4
        cols.add(MediaStore.Audio.Media.DISPLAY_NAME); // 5
        cols.add(MediaStore.Audio.Media.MIME_TYPE);    // 6
        if (modern) cols.add(MediaStore.Audio.Media.RELATIVE_PATH); // 7
        else cols.add(MediaStore.Audio.Media.DATA);                 // 7

        String sel = "(" + MediaStore.Audio.Media.MIME_TYPE + "=? OR "
                + MediaStore.Audio.Media.MIME_TYPE + "=? OR "
                + MediaStore.Audio.Media.DISPLAY_NAME + " LIKE ? OR "
                + MediaStore.Audio.Media.DISPLAY_NAME + " LIKE ?)";
        String[] args = {"audio/mpeg", "audio/flac", "%.mp3", "%.flac"};
        String sort = MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC";
        try (Cursor cur = c.getContentResolver()
                .query(base, cols.toArray(new String[0]), sel, args, sort)) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                String mime = cur.getString(6);
                String name = cur.getString(5);
                String ext = extension(name != null ? name : "");
                boolean ok = "flac".equals(ext) || "mp3".equals(ext)
                        || "audio/flac".equals(mime) || "audio/mpeg".equals(mime);
                if (!ok) continue;
                Track t = new Track();
                t.id = cur.getLong(0);
                t.title = safe(cur.getString(1));
                t.artist = safe(cur.getString(2));
                t.album = safe(cur.getString(3));
                t.durationMs = cur.getLong(4);
                t.name = safe(name);
                t.uri = ContentUris.withAppendedId(base, t.id);
                if (t.title.isEmpty()) t.title = t.name;
                String f = safe(cur.getString(7));
                t.folder = modern ? f : parentOf(f);
                out.add(t);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** All folders that contain at least one track, in a stable order. */
    public static List<String> foldersOf(List<Track> all) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (Track t : all) set.add(t.folder);
        List<String> list = new ArrayList<>(set);
        Collections.sort(list, String.CASE_INSENSITIVE_ORDER);
        return list;
    }

    /**
     * Filter to the selected folders. Order: folders in the order they were picked, tracks
     * alphabetical inside each folder, so several folders play through in sequence.
     */
    public static List<Track> applyFilter(List<Track> all, List<String> folders) {
        List<Track> out = new ArrayList<>();
        Comparator<Track> byTitle = (a, b) -> a.title.compareToIgnoreCase(b.title);
        if (folders == null || folders.isEmpty()) {
            out.addAll(all);
            Collections.sort(out, byTitle);
            return out;
        }
        for (String f : folders) {
            List<Track> part = new ArrayList<>();
            for (Track t : all) if (f.equals(t.folder)) part.add(t);
            Collections.sort(part, byTitle);
            out.addAll(part);
        }
        return out;
    }

    /** Short display name of a folder path. */
    public static String folderName(String folder) {
        if (folder == null) return "";
        String f = folder;
        while (f.endsWith("/")) f = f.substring(0, f.length() - 1);
        int i = f.lastIndexOf('/');
        return i >= 0 ? f.substring(i + 1) : f;
    }

    private static String parentOf(String path) {
        if (path == null) return "";
        int i = path.lastIndexOf('/');
        return i > 0 ? path.substring(0, i) : "";
    }

    private static String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
