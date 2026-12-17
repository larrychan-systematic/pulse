package com.larry.musicplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Foreground playback service backed by ExoPlayer (media3).
 *  - whole queue is handed to ExoPlayer as one playlist (gapless + repeat all/one)
 *  - optional fade out at the end of a track and fade in at the start of the next
 *  - remembers per-track position
 */
public class PlayerService extends Service {

    public static final String ACTION_STATE = "com.larry.musicplayer.STATE";
    public static final String ACTION_PLAY = "com.larry.musicplayer.PLAY";
    public static final String ACTION_PLAY_INDEX = "com.larry.musicplayer.PLAY_INDEX";
    public static final String ACTION_TOGGLE = "com.larry.musicplayer.TOGGLE";
    public static final String ACTION_PAUSE = "com.larry.musicplayer.PAUSE";
    public static final String ACTION_NEXT = "com.larry.musicplayer.NEXT";
    public static final String ACTION_PREV = "com.larry.musicplayer.PREV";
    public static final String ACTION_STOP = "com.larry.musicplayer.STOP";
    public static final String ACTION_SEEK = "com.larry.musicplayer.SEEK";
    public static final String ACTION_RELOAD = "com.larry.musicplayer.RELOAD";
    public static final String ACTION_REPEAT = "com.larry.musicplayer.REPEAT";
    public static final String EXTRA_INDEX = "index";
    public static final String EXTRA_POS = "pos";

    public static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 7;

    private static final int FADE_OUT_MS = 1500;
    private static final int FADE_IN_MS = 700;

    private ExoPlayer player;
    private final List<Track> queue = new ArrayList<>();
    private int index = -1;
    private int errorStreak;
    private int pendingSeek;
    private long fadeStartAt;
    private long lastId;
    private int lastPos;
    private boolean foreground;
    private MediaSession session;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onMediaItemTransition(MediaItem item, int reason) {
            if (lastId > 0) Prefs.setPosition(PlayerService.this, lastId, lastPos);
            index = player.getCurrentMediaItemIndex();
            Track t = queue.isEmpty() ? null : queue.get(Math.max(0, Math.min(index, queue.size() - 1)));
            pendingSeek = 0;
            if (t != null && Prefs.resumeEnabled(PlayerService.this)) {
                int saved = Prefs.position(PlayerService.this, t.id);
                if (saved > 5000 && saved < t.durationMs - 5000) pendingSeek = saved;
            }
            fadeStartAt = SystemClock.elapsedRealtime();
            if (t != null) {
                Prefs.setLastIndex(PlayerService.this, index);
                Prefs.logEvent(PlayerService.this, "ITEM #" + index + " " + t.title);
            }
            refreshUi();
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY) {
                if (pendingSeek > 0) {
                    player.seekTo(pendingSeek);
                    pendingSeek = 0;
                }
                fadeStartAt = SystemClock.elapsedRealtime();
                refreshUi();
            } else if (state == Player.STATE_ENDED) {
                // Repeat off: wrap to the first track and hold.
                index = 0;
                player.seekTo(0, 0);
                player.pause();
                fadeStartAt = SystemClock.elapsedRealtime();
                refreshUi();
            }
        }

        @Override
        public void onIsPlayingChanged(boolean playing) {
            if (playing) {
                handler.removeCallbacks(tick);
                handler.post(tick);
            } else {
                handler.removeCallbacks(tick);
            }
            refreshUi();
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            String code = error.getErrorCodeName();
            Prefs.setLastError(PlayerService.this, code + " :: " + title());
            Prefs.logEvent(PlayerService.this, "ERR " + code + " :: " + title());
            errorStreak++;
            if (errorStreak >= Math.max(1, queue.size())) {
                errorStreak = 0;
            } else {
                handler.postDelayed(PlayerService.this::next, 600);
            }
            refreshUi();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            Track t = currentTrack();
            if (t != null) {
                lastId = t.id;
                lastPos = position();
            }
            updateVolume();
            broadcastState();
            if (isPlaying()) handler.postDelayed(this, 200);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();

        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        player.addListener(listener);
        player.setRepeatMode(repeatMode());

        session = new MediaSession(this, "pulse");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { stopPlayback(); }
        });
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            ensureForeground();
            return START_STICKY;
        }
        String action = intent.getAction() == null ? ACTION_PLAY : intent.getAction();
        ensureForeground();
        switch (action) {
            case ACTION_PLAY:
                if (isPlaying()) break;
                if (player.getMediaItemCount() == 0) loadQueue(Prefs.lastIndex(this), true);
                else player.play();
                break;
            case ACTION_PLAY_INDEX: {
                int want = intent.getIntExtra(EXTRA_INDEX, 0);
                if (queue.isEmpty()) loadQueue(want, true);
                else if (want == index && isPlaying()) { /* already */ }
                else { player.seekTo(want, 0); player.play(); }
                break;
            }
            case ACTION_TOGGLE:
                if (isPlaying()) pause();
                else resume();
                break;
            case ACTION_PAUSE:
                pause();
                break;
            case ACTION_NEXT:
                if (queue.isEmpty()) loadQueue(Prefs.lastIndex(this), true);
                else next();
                break;
            case ACTION_PREV:
                if (queue.isEmpty()) loadQueue(Prefs.lastIndex(this), true);
                else prev();
                break;
            case ACTION_STOP:
                stopPlayback();
                break;
            case ACTION_SEEK:
                seekTo(intent.getIntExtra(EXTRA_POS, 0));
                break;
            case ACTION_REPEAT:
                player.setRepeatMode(repeatMode());
                refreshUi();
                break;
            case ACTION_RELOAD: {
                boolean wasPlaying = isPlaying();
                Track cur = currentTrack();
                long curId = cur == null ? -1 : cur.id;
                loadQueue(0, false);
                if (curId > 0) {
                    for (int i = 0; i < queue.size(); i++) {
                        if (queue.get(i).id == curId) { player.seekTo(i, 0); index = i; break; }
                    }
                }
                if (wasPlaying) player.play();
                refreshUi();
                break;
            }
            default:
                break;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (lastId > 0) Prefs.setPosition(this, lastId, lastPos);
        handler.removeCallbacksAndMessages(null);
        if (session != null) { session.setActive(false); session.release(); }
        if (player != null) {
            player.removeListener(listener);
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ------------------------------------------------------------------ queue

    private int repeatMode() {
        int m = Prefs.repeatMode(this);
        if (m == 0) return Player.REPEAT_MODE_OFF;
        if (m == 2) return Player.REPEAT_MODE_ONE;
        return Player.REPEAT_MODE_ALL;
    }

    private void loadQueue(int startIndex, boolean autoplay) {
        queue.clear();
        if ("playlist".equals(Prefs.queueMode(this))) {
            queue.addAll(PlaylistStore.tracks(this, Prefs.activeTpl(this)));
        } else {
            queue.addAll(Library.applyFilter(Library.scan(this), selectedFolders()));
        }
        if (queue.isEmpty()) {
            index = -1;
            refreshUi();
            return;
        }
        index = Math.max(0, Math.min(startIndex, queue.size() - 1));
        List<MediaItem> items = new ArrayList<>();
        for (Track t : queue) {
            items.add(new MediaItem.Builder()
                    .setUri(t.uri)
                    .setMediaId(String.valueOf(t.id))
                    .build());
        }
        player.setMediaItems(items, index, 0);
        player.setRepeatMode(repeatMode());
        player.prepare();
        if (autoplay) player.play();
        refreshUi();
    }

    private List<String> selectedFolders() {
        List<String> out = new ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(Prefs.foldersJson(this));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    private void playIndex(int i) {
        if (queue.isEmpty() || i >= queue.size()) {
            loadQueue(Math.max(0, i), true);
            return;
        }
        index = i;
        player.seekTo(i, 0);
        player.play();
        refreshUi();
    }

    private void resume() {
        if (player.getMediaItemCount() == 0) {
            loadQueue(Prefs.lastIndex(this), true);
            return;
        }
        player.play();
        refreshUi();
    }

    private void pause() {
        if (isPlaying()) {
            Track t = currentTrack();
            if (t != null) Prefs.setPosition(this, t.id, position());
            player.pause();
            refreshUi();
        }
    }

    private void next() {
        if (queue.isEmpty()) return;
        int cur = player.getCurrentMediaItemIndex();
        int n = queue.size();
        player.seekTo((cur + 1) % n, 0);
        player.play();
    }

    private void prev() {
        if (queue.isEmpty()) return;
        if (position() > 3000) { seekTo(0); return; }
        int cur = player.getCurrentMediaItemIndex();
        int n = queue.size();
        player.seekTo((cur - 1 + n) % n, 0);
        player.play();
    }

    private void seekTo(int ms) {
        try { player.seekTo(Math.max(0, ms)); } catch (Exception ignored) { }
        broadcastState();
    }

    private void stopPlayback() {
        Track t = currentTrack();
        if (t != null) Prefs.setPosition(this, t.id, position());
        handler.removeCallbacks(tick);
        try { player.stop(); } catch (Exception ignored) { }
        if (session != null) session.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_STOPPED, 0, 1f).build());
        stopForeground(true);
        foreground = false;
        stopSelf();
    }

    // ------------------------------------------------------------------ volume fades

    private void updateVolume() {
        float vol = 1f;
        if (Prefs.crossfadeEnabled(this)) {
            long now = SystemClock.elapsedRealtime();
            long since = now - fadeStartAt;
            if (fadeStartAt > 0 && since < FADE_IN_MS) {
                vol = Math.min(vol, 0.15f + 0.85f * (since / (float) FADE_IN_MS));
            }
            int dur = duration();
            int pos = position();
            if (dur > 0 && isPlaying()) {
                int remaining = dur - pos;
                if (remaining <= 0) vol = Math.min(vol, 0.0f);
                else if (remaining < FADE_OUT_MS) {
                    vol = Math.min(vol, Math.max(0.02f, remaining / (float) FADE_OUT_MS));
                }
            }
        }
        try { player.setVolume(vol); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ state

    private boolean isPlaying() {
        try { return player != null && player.isPlaying(); } catch (Exception e) { return false; }
    }

    private int position() {
        try {
            long p = player.getCurrentPosition();
            return p < 0 ? 0 : (int) p;
        } catch (Exception e) {
            return 0;
        }
    }

    private int duration() {
        try {
            long d = player.getDuration();
            if (d == C.TIME_UNSET || d < 0) {
                Track t = currentTrack();
                return t == null ? 0 : (int) t.durationMs;
            }
            return (int) d;
        } catch (Exception e) {
            return 0;
        }
    }

    private Track currentTrack() {
        if (queue.isEmpty()) return null;
        int i = index;
        try { i = player.getCurrentMediaItemIndex(); } catch (Exception ignored) { }
        if (i < 0 || i >= queue.size()) i = index;
        if (i < 0 || i >= queue.size()) return null;
        return queue.get(i);
    }

    private String title() {
        Track t = currentTrack();
        return t == null ? "" : t.title;
    }

    private void refreshUi() {
        broadcastState();
        updateSession();
        updateNotification();
    }

    private void broadcastState() {
        Track t = currentTrack();
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra("playing", isPlaying());
        i.putExtra("index", index);
        i.putExtra("size", queue.size());
        i.putExtra("pos", position());
        i.putExtra("dur", duration());
        i.putExtra("title", t == null ? "" : t.title);
        i.putExtra("artist", t == null ? "" : t.artist);
        sendBroadcast(i);
    }

    private void updateSession() {
        if (session == null) return;
        Track t = currentTrack();
        MediaMetadata.Builder md = new MediaMetadata.Builder();
        if (t != null) {
            md.putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
              .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
              .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
              .putLong(MediaMetadata.METADATA_KEY_DURATION, t.durationMs);
        }
        session.setMetadata(md.build());
        int state;
        int ps = player == null ? Player.STATE_IDLE : player.getPlaybackState();
        if (isPlaying()) state = PlaybackState.STATE_PLAYING;
        else if (ps == Player.STATE_BUFFERING) state = PlaybackState.STATE_BUFFERING;
        else if (ps == Player.STATE_READY) state = PlaybackState.STATE_PAUSED;
        else if (ps == Player.STATE_ENDED) state = PlaybackState.STATE_STOPPED;
        else state = PlaybackState.STATE_NONE;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(state, position(), 1f)
                .build());
    }

    // ------------------------------------------------------------------ notification

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.app_name),
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private void ensureForeground() {
        if (!foreground) {
            startForeground(NOTIF_ID, buildNotification());
            foreground = true;
        }
    }

    private PendingIntent pi(String action, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Track t = currentTrack();
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action prevA = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous), "上一首",
                pi(ACTION_PREV, 11)).build();
        Notification.Action playA = new Notification.Action.Builder(
                Icon.createWithResource(this, isPlaying()
                        ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                isPlaying() ? "暫停" : "播放", pi(ACTION_TOGGLE, 12)).build();
        Notification.Action nextA = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_next), "下一首",
                pi(ACTION_NEXT, 13)).build();

        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(t == null ? "未有歌曲" : t.title)
                .setContentText(t == null ? "PULSE · MP3 / FLAC" : t.display())
                .setContentIntent(openPi)
                .setOngoing(isPlaying())
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(prevA)
                .addAction(playA)
                .addAction(nextA)
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    private void updateNotification() {
        if (!foreground) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.notify(NOTIF_ID, buildNotification());
    }
}
