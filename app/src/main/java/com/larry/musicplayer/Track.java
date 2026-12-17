package com.larry.musicplayer;

import android.net.Uri;

/** One playable file. Only mp3 / flac ever reach this class. */
public class Track {
    public long id;
    public String title = "";
    public String artist = "";
    public String album = "";
    public String name = "";
    public long durationMs;
    public String folder = "";
    public Uri uri;

    public String display() {
        if (artist == null || artist.isEmpty() || "<unknown>".equals(artist)) return title;
        return title + " — " + artist;
    }
}
