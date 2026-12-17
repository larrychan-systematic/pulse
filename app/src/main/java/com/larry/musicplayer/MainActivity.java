package com.larry.musicplayer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** AIMP-flavoured single-screen player. */
public class MainActivity extends Activity {

    private static final int BG = 0xFF121212;
    private static final int PANEL = 0xFF1C1C1C;
    private static final int LINE = 0xFF2E2E2E;
    private static final int ORANGE = 0xFFFF8A00;
    private static final int ORANGE_SOFT = 0x33FF8A00;
    private static final int TEXT = 0xFFE8E8E8;
    private static final int MUTED = 0xFF8E8E8E;

    private static final int REQ_PERMS = 41;
    private static final int REQ_WRITE = 42;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Track> tracks = new ArrayList<>();
    private final List<Track> allTracks = new ArrayList<>();
    private final List<String> selFolders = new ArrayList<>();
    private final HashMap<Long, Integer> ratings = new HashMap<>();

    private TextView titleView, artistView, posView, durView, statusView, playView, carButton, volPct;
    private TextView listTitleView, errorView, repeatView;
    private Button selectBtn, bulkAddBtn;
    private LinearLayout bulkBar;
    private boolean selecting;
    private final HashSet<Long> selectedIds = new HashSet<>();
    private SeekBar seekBar, volBar;
    private ListView listView;
    private Switch autoSwitch;
    private TrackAdapter adapter;
    private AudioManager am;
    private boolean dragging;
    private int curIndex = -1;

    // drag state
    private int dragFrom = -1;
    private boolean dragMoved;

    // pending tag edit (after write-permission grant)
    private Track pendingTagTrack;
    private String pendingTagTitle, pendingTagArtist, pendingTagAlbum;

    private final BroadcastReceiver stateRecv = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent i) {
            boolean playing = i.getBooleanExtra("playing", false);
            int idx = i.getIntExtra("index", -1);
            int pos = i.getIntExtra("pos", 0);
            int dur = i.getIntExtra("dur", 0);
            String title = i.getStringExtra("title");
            String artist = i.getStringExtra("artist");

            playView.setText(playing ? "||" : "▶");
            titleView.setText(TextUtils.isEmpty(title) ? "未有歌曲" : title);
            artistView.setText(TextUtils.isEmpty(artist) ? "PULSE · MP3 / FLAC" : artist);
            posView.setText(fmt(pos));
            durView.setText(fmt(dur));
            if (!dragging) {
                seekBar.setMax(Math.max(dur, 1));
                seekBar.setProgress(Math.min(pos, Math.max(dur, 1)));
            }
            if (idx != curIndex) {
                curIndex = idx;
                adapter.notifyDataSetChanged();
                if (idx >= 0 && idx < tracks.size()) {
                    listView.setSelection(idx);
                }
            }
        }
    };

    private boolean isPlaylistMode() {
        return "playlist".equals(Prefs.queueMode(this));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        loadFoldersFromPrefs();
        buildUi();
        askPermissions();
        applySavedVolume();
        restoreVolumeBar();
        updateRepeatLabel();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ContextCompat.registerReceiver(this, stateRecv,
                new IntentFilter(PlayerService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED);
        refreshCarLabel();
        restoreVolumeBar();
        updateRepeatLabel();
        if (hasAudioPermission()) scan();
        refreshErrorBanner();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(stateRecv); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ ui

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(12);
        root.setPadding(pad, dp(10), pad, dp(8));

        // Title bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = new TextView(this);
        logo.setText("PULSE");
        logo.setTextColor(ORANGE);
        logo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        logo.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        logo.setLetterSpacing(0.18f);
        logo.setOnLongClickListener(v -> { showSettings(); return true; });
        bar.addView(logo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView formats = new TextView(this);
        formats.setText("MP3 · FLAC");
        formats.setTextColor(MUTED);
        formats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        formats.setTypeface(Typeface.MONOSPACE);
        bar.addView(formats);
        root.addView(bar);

        root.addView(divider(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // Now playing panel
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(round(PANEL, LINE, dp(4), dp(1)));
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));

        titleView = new TextView(this);
        titleView.setText("未有歌曲");
        titleView.setTextColor(TEXT);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        titleView.setMarqueeRepeatLimit(3);
        titleView.setSelected(true);
        panel.addView(titleView);

        artistView = new TextView(this);
        artistView.setText("PULSE · MP3 / FLAC");
        artistView.setTextColor(MUTED);
        artistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(2);
        panel.addView(artistView, aLp);

        seekBar = new SeekBar(this);
        seekBar.setMax(1);
        tint(seekBar);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(8);
        panel.addView(seekBar, sLp);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) posView.setText(fmt(progress));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                Intent i = new Intent(MainActivity.this, PlayerService.class)
                        .setAction(PlayerService.ACTION_SEEK)
                        .putExtra(PlayerService.EXTRA_POS, sb.getProgress());
                startService(i);
            }
        });

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        posView = mono("00:00", 10.5f, MUTED);
        durView = mono("00:00", 10.5f, MUTED);
        durView.setGravity(Gravity.END);
        timeRow.addView(posView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(durView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        panel.addView(timeRow);

        LinearLayout transport = new LinearLayout(this);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(6);

        Button prev = transportButton("|◀", false);
        playView = transportButton("▶", true);
        Button next = transportButton("▶|", false);
        prev.setOnClickListener(v -> send(PlayerService.ACTION_PREV));
        next.setOnClickListener(v -> send(PlayerService.ACTION_NEXT));
        playView.setOnClickListener(v -> send(PlayerService.ACTION_TOGGLE));
        transport.addView(prev);
        transport.addView(spacer(4));
        transport.addView(playView);
        transport.addView(spacer(4));
        transport.addView(next);
        panel.addView(transport, tLp);

        repeatView = new TextView(this);
        repeatView.setText("循環：全部循環");
        repeatView.setTextColor(ORANGE);
        repeatView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        repeatView.setTypeface(Typeface.MONOSPACE);
        repeatView.setGravity(Gravity.CENTER);
        repeatView.setPadding(dp(8), dp(8), dp(8), dp(4));
        repeatView.setOnClickListener(v -> {
            int m = Prefs.repeatMode(MainActivity.this);
            m = (m + 1) % 3;
            Prefs.setRepeatMode(MainActivity.this, m);
            send(PlayerService.ACTION_REPEAT);
            updateRepeatLabel();
        });
        panel.addView(repeatView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(panel, topMargin(dp(10)));

        // Volume
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView volLabel = new TextView(this);
        volLabel.setText("音量");
        volLabel.setTextColor(MUTED);
        volLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        volLabel.setTypeface(Typeface.MONOSPACE);
        volRow.addView(volLabel);
        volBar = new SeekBar(this);
        tint(volBar);
        volBar.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vLp.leftMargin = dp(10);
        volRow.addView(volBar, vLp);
        volPct = mono("", 10.5f, MUTED);
        volPct.setMinWidth(dp(34));
        volPct.setGravity(Gravity.END);
        volRow.addView(volPct);
        root.addView(volRow, topMargin(dp(8)));

        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                Prefs.setVolume(MainActivity.this, progress);
                updateVolLabel(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });

        // Bluetooth panel
        LinearLayout btPanel = new LinearLayout(this);
        btPanel.setOrientation(LinearLayout.VERTICAL);
        btPanel.setBackground(round(PANEL, LINE, dp(4), dp(1)));
        btPanel.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView autoLabel = new TextView(this);
        autoLabel.setText("汽車藍牙連接時自動播放");
        autoLabel.setTextColor(TEXT);
        autoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        switchRow.addView(autoLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoSwitch = new Switch(this);
        autoSwitch.setChecked(Prefs.autoStart(this));
        autoSwitch.setThumbTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        autoSwitch.setTrackTintList(android.content.res.ColorStateList.valueOf(ORANGE_SOFT));
        autoSwitch.setOnCheckedChangeListener((b, checked) -> Prefs.setAutoStart(this, checked));
        switchRow.addView(autoSwitch);
        btPanel.addView(switchRow);

        carButton = new Button(this);
        carButton.setAllCaps(false);
        carButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        carButton.setTextColor(TEXT);
        carButton.setBackground(round(0xFF262626, LINE, dp(3), dp(1)));
        carButton.setOnClickListener(v -> pickCarDevice());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(6);
        btPanel.addView(carButton, cLp);
        root.addView(btPanel, topMargin(dp(8)));

        // Error banner
        errorView = new TextView(this);
        errorView.setVisibility(View.GONE);
        errorView.setTextColor(0xFFFFB4B4);
        errorView.setBackground(round(0xFF3A1212, 0xFF7A2020, dp(4), dp(1)));
        errorView.setPadding(dp(10), dp(8), dp(10), dp(8));
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        errorView.setOnClickListener(v -> showEvents());
        root.addView(errorView, topMargin(dp(8)));

        // List header
        LinearLayout listHeader = new LinearLayout(this);
        listHeader.setOrientation(LinearLayout.HORIZONTAL);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        listTitleView = new TextView(this);
        listTitleView.setText("播放清單");
        listTitleView.setTextColor(ORANGE);
        listTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        listTitleView.setTypeface(Typeface.MONOSPACE);
        listTitleView.setLetterSpacing(0.1f);
        listTitleView.setOnClickListener(v -> showPlaylistMenu());
        listHeader.addView(listTitleView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        selectBtn = new Button(this);
        selectBtn.setText("選取");
        selectBtn.setAllCaps(false);
        selectBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        selectBtn.setTextColor(ORANGE);
        selectBtn.setBackground(round(0x00000000, 0x66FF8A00, dp(3), dp(1)));
        selectBtn.setOnClickListener(v -> {
            if (!selecting) enterSelectMode();
            else selectAllTracks();
        });
        listHeader.addView(selectBtn);

        Button folderBtn = new Button(this);
        folderBtn.setText("資料夾");
        folderBtn.setAllCaps(false);
        folderBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        folderBtn.setTextColor(ORANGE);
        folderBtn.setBackground(round(0x00000000, 0x66FF8A00, dp(3), dp(1)));
        folderBtn.setOnClickListener(v -> showFolderPicker());
        listHeader.addView(folderBtn);

        Button rescan = new Button(this);
        rescan.setText("重新掃描");
        rescan.setAllCaps(false);
        rescan.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        rescan.setTextColor(ORANGE);
        rescan.setBackground(round(0x00000000, 0x66FF8A00, dp(3), dp(1)));
        rescan.setOnClickListener(v -> scan());
        listHeader.addView(rescan);
        root.addView(listHeader, topMargin(dp(10)));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setCacheColorHint(Color.TRANSPARENT);
        listView.setBackgroundColor(0xFF171717);
        adapter = new TrackAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (selecting) { toggleSelect(position); return; }
            Intent i = new Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_PLAY_INDEX)
                    .putExtra(PlayerService.EXTRA_INDEX, position);
            startService(i);
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (selecting) { toggleSelect(position); return true; }
            if (isPlaylistMode()) {
                dragFrom = position;
                dragMoved = false;
                ClipData cd = ClipData.newPlainText("pos", String.valueOf(position));
                view.startDragAndDrop(cd, new View.DragShadowBuilder(view), position, 0);
            } else {
                showItemMenu(position);
            }
            return true;
        });
        listView.setOnDragListener((v, event) -> {
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_LOCATION:
                case DragEvent.ACTION_DRAG_ENTERED: {
                    int to = listView.pointToPosition((int) event.getX(), (int) event.getY());
                    if (to >= 0 && dragFrom >= 0 && to != dragFrom && dragFrom < tracks.size() && to < tracks.size()) {
                        Track moved = tracks.remove(dragFrom);
                        tracks.add(to, moved);
                        dragFrom = to;
                        dragMoved = true;
                        adapter.notifyDataSetChanged();
                    }
                    return true;
                }
                case DragEvent.ACTION_DRAG_ENDED:
                    if (dragFrom >= 0) {
                        if (dragMoved) {
                            PlaylistStore.save(this, Prefs.activeTpl(this), tracks);
                            toast("已更新排序");
                            send(PlayerService.ACTION_RELOAD);
                        } else {
                            showItemMenu(dragFrom);
                        }
                        dragFrom = -1;
                        dragMoved = false;
                    }
                    return true;
                default:
                    return true;
            }
        });

        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lLp.topMargin = dp(6);
        root.addView(listView, lLp);

        bulkBar = new LinearLayout(this);
        bulkBar.setOrientation(LinearLayout.HORIZONTAL);
        bulkBar.setVisibility(View.GONE);
        bulkAddBtn = new Button(this);
        bulkAddBtn.setAllCaps(false);
        bulkAddBtn.setText("加入播放清單…");
        bulkAddBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bulkAddBtn.setTextColor(0xFF0E0E0E);
        bulkAddBtn.setBackground(round(ORANGE, ORANGE, dp(3), dp(1)));
        bulkAddBtn.setOnClickListener(v -> bulkAddDialog());
        bulkBar.addView(bulkAddBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button cancelSel = new Button(this);
        cancelSel.setAllCaps(false);
        cancelSel.setText("取消");
        cancelSel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cancelSel.setTextColor(MUTED);
        cancelSel.setBackground(round(0x00000000, LINE, dp(3), dp(1)));
        cancelSel.setOnClickListener(v -> exitSelectMode());
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.leftMargin = dp(8);
        bulkBar.addView(cancelSel, csLp);
        LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bbLp.topMargin = dp(6);
        root.addView(bulkBar, bbLp);

        statusView = new TextView(this);
        statusView.setTextColor(MUTED);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        statusView.setTypeface(Typeface.MONOSPACE);
        statusView.setPadding(0, dp(6), 0, 0);
        root.addView(statusView);

        setContentView(root);
    }

    private void updateRepeatLabel() {
        if (repeatView == null) return;
        int m = Prefs.repeatMode(this);
        repeatView.setText(m == 0 ? "循環：關（播完停）" : (m == 2 ? "循環：單曲循環" : "循環：全部循環"));
    }

    private void showSettings() {
        final String[] items = {"淡入淡出（fade in / fade out）", "記住每首歌播到嘅位置"};
        final boolean[] checked = {Prefs.crossfadeEnabled(this), Prefs.resumeEnabled(this)};
        new AlertDialog.Builder(this)
                .setTitle("播放設定")
                .setMultiChoiceItems(items, checked, (d, which, isChecked) -> {
                    checked[which] = isChecked;
                    if (which == 0) Prefs.setCrossfadeEnabled(this, isChecked);
                    else Prefs.setResumeEnabled(this, isChecked);
                })
                .setPositiveButton("好", null)
                .show();
    }

    private void tint(SeekBar sb) {
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF3A3A3A));
    }

    private GradientDrawable round(int fill, int stroke, int radius, int width) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (width > 0) g.setStroke(width, stroke);
        return g;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    private LinearLayout.LayoutParams topMargin(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px;
        return lp;
    }

    private View spacer(int px) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(px, 1));
        return v;
    }

    private TextView mono(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    private Button transportButton(String glyph, boolean primary) {
        Button b = new Button(this);
        b.setText(glyph);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, primary ? 40 : 30);
        b.setTextColor(primary ? 0xFF0E0E0E : TEXT);
        b.setBackground(round(primary ? ORANGE : 0xFF2A2A2A,
                primary ? ORANGE : LINE, dp(primary ? 54 : 44), dp(1)));
        b.setPadding(0, 0, 0, 0);
        int size = dp(primary ? 108 : 88);
        b.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        b.setMinWidth(0);
        b.setMinHeight(0);
        return b;
    }

    // ------------------------------------------------------------------ actions

    private void send(String action) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    private void pickCarDevice() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            toast("要先授權「附近的裝置」");
            askPermissions();
            return;
        }
        BluetoothAdapter adapterBt = BluetoothAdapter.getDefaultAdapter();
        if (adapterBt == null) { toast("此裝置冇藍牙"); return; }
        Set<BluetoothDevice> bonded = adapterBt.getBondedDevices();
        final List<String> names = new ArrayList<>();
        final List<String> macs = new ArrayList<>();
        names.add("（清除設定）");
        macs.add("");
        for (BluetoothDevice d : bonded) {
            String name = d.getName() == null ? "(未命名)" : d.getName();
            names.add(name + "\n" + d.getAddress());
            macs.add(d.getAddress());
        }
        new AlertDialog.Builder(this)
                .setTitle("選擇汽車藍牙")
                .setItems(names.toArray(new String[0]), (dialog, which) -> {
                    Prefs.setCar(this, macs.get(which), which == 0 ? "" : names.get(which));
                    refreshCarLabel();
                })
                .show();
    }

    private void refreshCarLabel() {
        String name = Prefs.carName(this);
        if (name == null || name.isEmpty()) {
            carButton.setText("汽車藍牙：未設定（點擊選擇）");
        } else {
            String clean = name.replace("\n", " · ");
            carButton.setText("汽車藍牙：" + clean);
        }
    }

    private void applySavedVolume() {
        int saved = Prefs.volume(this);
        if (saved >= 0 && saved <= am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0);
        }
    }

    private void restoreVolumeBar() {
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        volBar.setProgress(cur);
        updateVolLabel(cur);
    }

    private void updateVolLabel(int v) {
        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volPct.setText(Math.round(v * 100f / max) + "%");
    }

    // ------------------------------------------------------------------ library

    private boolean hasAudioPermission() {
        String p = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        return ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        List<String> req = new ArrayList<>();
        if (!hasAudioPermission()) {
            req.add(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!req.isEmpty()) {
            ActivityCompat.requestPermissions(this, req.toArray(new String[0]), REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            if (hasAudioPermission()) scan();
            else toast("要准許讀取音訊先見到歌");
        }
    }

    private void scan() {
        if (!hasAudioPermission()) { askPermissions(); return; }
        statusView.setText("掃描中…");
        io.execute(() -> {
            List<Track> found = Library.scan(this);
            runOnUiThread(() -> {
                allTracks.clear();
                allTracks.addAll(found);
                applyFilter();
                if (tracks.isEmpty()) toast("搵唔到 mp3 / flac，放歌去 Music 資料夾再掃描");
            });
        });
    }

    private void applyFilter() {
        tracks.clear();
        if (isPlaylistMode()) {
            String name = Prefs.activeTpl(this);
            if (name != null && !name.isEmpty()) tracks.addAll(PlaylistStore.tracks(this, name));
        } else {
            tracks.addAll(Library.applyFilter(allTracks, selFolders));
        }
        ratings.clear();
        for (Track t : tracks) ratings.put(t.id, Prefs.rating(this, t.id));
        adapter.notifyDataSetChanged();
        updateFilterLabel();
    }

    private void updateFilterLabel() {
        if (listTitleView == null) return;
        String where;
        if (isPlaylistMode()) {
            String n = Prefs.activeTpl(this);
            where = TextUtils.isEmpty(n) ? "（空）" : n;
        } else if (selFolders.isEmpty()) {
            where = "全部";
        } else {
            where = selFolders.size() + " 個資料夾";
        }
        if (selecting) listTitleView.setText("已選 " + selectedIds.size() + " 首");
        else listTitleView.setText("播放清單 · " + where + "（" + tracks.size() + "）");
        statusView.setText(tracks.size() + " 首 · 只播 mp3 / flac");
        refreshErrorBanner();
    }

    private void refreshErrorBanner() {
        if (errorView == null) return;
        String err = Prefs.lastError(this);
        if (err == null || err.isEmpty()) {
            errorView.setVisibility(View.GONE);
        } else {
            errorView.setVisibility(View.VISIBLE);
            errorView.setText("錯誤：" + err + "\n撳呢度睇事件記錄／清除");
        }
    }

    private void showEvents() {
        String ev = Prefs.events(this);
        String text;
        try {
            org.json.JSONArray a = new org.json.JSONArray(ev);
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, a.length() - 25); i < a.length(); i++) sb.append(a.optString(i)).append("\n");
            text = sb.length() == 0 ? "（未有記錄）" : sb.toString();
        } catch (Exception e) {
            text = ev;
        }
        new AlertDialog.Builder(this)
                .setTitle("事件記錄")
                .setMessage(text)
                .setPositiveButton("清除", (d, w) -> {
                    Prefs.setLastError(this, "");
                    Prefs.clearEvents(this);
                    refreshErrorBanner();
                })
                .setNegativeButton("關閉", null)
                .show();
    }

    private void loadFoldersFromPrefs() {
        selFolders.clear();
        try {
            org.json.JSONArray a = new org.json.JSONArray(Prefs.foldersJson(this));
            for (int i = 0; i < a.length(); i++) selFolders.add(a.optString(i));
        } catch (Exception ignored) {
        }
    }

    private void saveFolders() {
        org.json.JSONArray a = new org.json.JSONArray();
        for (String f : selFolders) a.put(f);
        Prefs.setFoldersJson(this, a.toString());
    }

    private void showFolderPicker() {
        if (allTracks.isEmpty()) { toast("先掃描音樂"); return; }
        final List<String> folders = Library.foldersOf(allTracks);
        CharSequence[] labels = new CharSequence[folders.size()];
        final boolean[] checked = new boolean[folders.size()];
        for (int i = 0; i < folders.size(); i++) {
            String f = folders.get(i);
            int n = 0;
            for (Track t : allTracks) if (f.equals(t.folder)) n++;
            labels[i] = Library.folderName(f) + "　(" + n + " 首)\n" + f;
            checked[i] = selFolders.contains(f);
        }
        new AlertDialog.Builder(this)
                .setTitle("選擇資料夾（可多選，按清單順序接續播）")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("套用", (d, w) -> {
                    selFolders.clear();
                    for (int i = 0; i < folders.size(); i++) if (checked[i]) selFolders.add(folders.get(i));
                    Prefs.setQueueMode(this, "folder");
                    Prefs.setActiveTpl(this, "");
                    saveFolders();
                    applyFilter();
                    send(PlayerService.ACTION_RELOAD);
                })
                .setNeutralButton("清除篩選", (d, w) -> {
                    selFolders.clear();
                    Prefs.setQueueMode(this, "folder");
                    Prefs.setActiveTpl(this, "");
                    saveFolders();
                    applyFilter();
                    send(PlayerService.ACTION_RELOAD);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------------ playlists menu

    private void showPlaylistMenu() {
        final List<String> names = PlaylistStore.names(this);
        final List<String> labels = new ArrayList<>();
        labels.add("全部歌曲（" + allTracks.size() + "）");
        for (String n : names) {
            labels.add("▶ " + n + "（" + PlaylistStore.tracks(this, n).size() + " 首）");
        }
        labels.add("📁 資料夾篩選…");
        labels.add("＋ 新播放清單（用目前列表）…");
        labels.add("刪除播放清單…");
        final int plStart = 1;
        final int folderIdx = 1 + names.size();
        final int newIdx = folderIdx + 1;
        final int delIdx = folderIdx + 2;

        new AlertDialog.Builder(this)
                .setTitle("播放清單")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        Prefs.setQueueMode(this, "folder");
                        Prefs.setActiveTpl(this, "");
                        applyFilter();
                        send(PlayerService.ACTION_RELOAD);
                    } else if (which >= plStart && which < plStart + names.size()) {
                        openPlaylist(names.get(which - plStart));
                    } else if (which == folderIdx) {
                        showFolderPicker();
                    } else if (which == newIdx) {
                        newPlaylistDialog();
                    } else if (which == delIdx) {
                        deletePlaylistDialog();
                    }
                })
                .show();
    }

    private void openPlaylist(String name) {
        Prefs.setQueueMode(this, "playlist");
        Prefs.setActiveTpl(this, name);
        applyFilter();
        send(PlayerService.ACTION_RELOAD);
        toast("播放清單：" + name);
    }

    private void newPlaylistDialog() {
        if (tracks.isEmpty()) { toast("目前列表係空"); return; }
        EditText et = new EditText(this);
        et.setHint("例如：開車");
        et.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("新播放清單（加入目前 " + tracks.size() + " 首）")
                .setView(et)
                .setPositiveButton("建立", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) { toast("名稱唔可以空"); return; }
                    PlaylistStore.save(this, name, new ArrayList<>(tracks));
                    Prefs.setQueueMode(this, "playlist");
                    Prefs.setActiveTpl(this, name);
                    applyFilter();
                    toast("已建立：" + name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void deletePlaylistDialog() {
        final List<String> names = PlaylistStore.names(this);
        if (names.isEmpty()) { toast("冇儲存過播放清單"); return; }
        new AlertDialog.Builder(this)
                .setTitle("刪除播放清單")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    String target = names.get(which);
                    PlaylistStore.delete(this, target);
                    if (target.equals(Prefs.activeTpl(this))) {
                        Prefs.setQueueMode(this, "folder");
                        Prefs.setActiveTpl(this, "");
                    }
                    applyFilter();
                    toast("已刪除：" + target);
                })
                .show();
    }

    // ------------------------------------------------------------------ item menu

    private void showItemMenu(int position) {
        if (position < 0 || position >= tracks.size()) return;
        final Track t = tracks.get(position);
        final List<String> items = new ArrayList<>();
        if (isPlaylistMode()) {
            items.add("上移");
            items.add("下移");
            items.add("移至最頂");
            items.add("移至最底");
            items.add("從播放清單移除");
        } else {
            items.add("加入播放清單…");
        }
        items.add("評分…");
        items.add("編輯標籤…");

        new AlertDialog.Builder(this)
                .setTitle(t.title)
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    String pick = items.get(which);
                    if ("上移".equals(pick)) moveTrack(position, position - 1);
                    else if ("下移".equals(pick)) moveTrack(position, position + 1);
                    else if ("移至最頂".equals(pick)) moveTrack(position, 0);
                    else if ("移至最底".equals(pick)) moveTrack(position, tracks.size() - 1);
                    else if ("從播放清單移除".equals(pick)) {
                        tracks.remove(position);
                        PlaylistStore.save(this, Prefs.activeTpl(this), tracks);
                        adapter.notifyDataSetChanged();
                        updateFilterLabel();
                        send(PlayerService.ACTION_RELOAD);
                    } else if ("加入播放清單…".equals(pick)) addToPlaylistDialog(t);
                    else if ("評分…".equals(pick)) ratingDialog(t);
                    else if ("編輯標籤…".equals(pick)) editTagsDialog(t);
                })
                .show();
    }

    private void moveTrack(int from, int to) {
        if (to < 0 || to >= tracks.size() || from == to) return;
        Track moved = tracks.remove(from);
        tracks.add(to, moved);
        PlaylistStore.save(this, Prefs.activeTpl(this), tracks);
        adapter.notifyDataSetChanged();
        send(PlayerService.ACTION_RELOAD);
    }

    private void addToPlaylistDialog(Track t) {
        final List<String> names = PlaylistStore.names(this);
        final List<String> labels = new ArrayList<>(names);
        labels.add("＋ 新播放清單…");
        new AlertDialog.Builder(this)
                .setTitle("加入播放清單")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which < names.size()) {
                        String name = names.get(which);
                        List<Track> list = PlaylistStore.tracks(this, name);
                        list.add(t);
                        PlaylistStore.save(this, name, list);
                        toast("已加入：" + name);
                    } else {
                        EditText et = new EditText(this);
                        et.setHint("名稱");
                        et.setSingleLine(true);
                        new AlertDialog.Builder(this)
                                .setTitle("新播放清單")
                                .setView(et)
                                .setPositiveButton("建立", (d2, w2) -> {
                                    String name = et.getText().toString().trim();
                                    if (name.isEmpty()) return;
                                    List<Track> list = new ArrayList<>();
                                    list.add(t);
                                    PlaylistStore.save(this, name, list);
                                    toast("已加入：" + name);
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    private void ratingDialog(Track t) {
        final String[] opts = {"未評分", "★", "★★", "★★★", "★★★★", "★★★★★"};
        int cur = Prefs.rating(this, t.id);
        new AlertDialog.Builder(this)
                .setTitle("評分：" + t.title)
                .setSingleChoiceItems(opts, cur, (d, which) -> {
                    Prefs.setRating(this, t.id, which);
                    ratings.put(t.id, which);
                    adapter.notifyDataSetChanged();
                    d.dismiss();
                })
                .show();
    }

    private void editTagsDialog(Track t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText etTitle = new EditText(this);
        etTitle.setHint("標題");
        etTitle.setText(t.title);
        EditText etArtist = new EditText(this);
        etArtist.setHint("歌手");
        etArtist.setText(t.artist);
        EditText etAlbum = new EditText(this);
        etAlbum.setHint("專輯");
        etAlbum.setText(t.album);
        box.addView(etTitle);
        box.addView(etArtist);
        box.addView(etAlbum);
        new AlertDialog.Builder(this)
                .setTitle("編輯標籤")
                .setView(box)
                .setPositiveButton("儲存", (d, w) -> {
                    String nt = etTitle.getText().toString().trim();
                    String na = etArtist.getText().toString().trim();
                    String nal = etAlbum.getText().toString().trim();
                    applyTagUpdate(t, nt, na, nal);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyTagUpdate(Track t, String title, String artist, String album) {
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Audio.Media.TITLE, title);
        cv.put(MediaStore.Audio.Media.ARTIST, artist);
        cv.put(MediaStore.Audio.Media.ALBUM, album);
        try {
            int n = getContentResolver().update(t.uri, cv, null, null);
            if (n > 0) {
                afterTagUpdate(t, title, artist, album);
            } else {
                toast("標籤未有更新（系統拒絕）");
            }
        } catch (SecurityException se) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingTagTrack = t;
                pendingTagTitle = title;
                pendingTagArtist = artist;
                pendingTagAlbum = album;
                try {
                    android.app.PendingIntent pi = MediaStore.createWriteRequest(
                            getContentResolver(), Collections.singletonList(t.uri));
                    startIntentSenderForResult(pi.getIntentSender(), REQ_WRITE, null, 0, 0, 0);
                } catch (Exception e) {
                    toast("改標籤失敗：" + e.getMessage());
                }
            } else {
                toast("冇權限改標籤：" + se.getMessage());
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_WRITE && resultCode == RESULT_OK && pendingTagTrack != null) {
            Track t = pendingTagTrack;
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Audio.Media.TITLE, pendingTagTitle);
            cv.put(MediaStore.Audio.Media.ARTIST, pendingTagArtist);
            cv.put(MediaStore.Audio.Media.ALBUM, pendingTagAlbum);
            try {
                int n = getContentResolver().update(t.uri, cv, null, null);
                if (n > 0) afterTagUpdate(t, pendingTagTitle, pendingTagArtist, pendingTagAlbum);
            } catch (Exception e) {
                toast("改標籤失敗：" + e.getMessage());
            }
            pendingTagTrack = null;
        }
    }

    private void afterTagUpdate(Track t, String title, String artist, String album) {
        t.title = title;
        t.artist = artist;
        t.album = album;
        for (Track x : allTracks) {
            if (x.id == t.id) { x.title = title; x.artist = artist; x.album = album; }
        }
        for (String name : PlaylistStore.names(this)) {
            List<Track> ts = PlaylistStore.tracks(this, name);
            boolean changed = false;
            for (Track x : ts) {
                if (x.id == t.id) { x.title = title; x.artist = artist; x.album = album; changed = true; }
            }
            if (changed) PlaylistStore.save(this, name, ts);
        }
        adapter.notifyDataSetChanged();
        toast("標籤已更新");
    }

    // ------------------------------------------------------------------ multi-select

    private void enterSelectMode() {
        selecting = true;
        selectedIds.clear();
        adapter.notifyDataSetChanged();
        updateSelectUi();
    }

    private void exitSelectMode() {
        selecting = false;
        selectedIds.clear();
        adapter.notifyDataSetChanged();
        updateSelectUi();
    }

    private void selectAllTracks() {
        selectedIds.clear();
        for (Track t : tracks) selectedIds.add(t.id);
        adapter.notifyDataSetChanged();
        updateSelectUi();
    }

    private void toggleSelect(int position) {
        if (position < 0 || position >= tracks.size()) return;
        long id = tracks.get(position).id;
        if (selectedIds.contains(id)) selectedIds.remove(id);
        else selectedIds.add(id);
        adapter.notifyDataSetChanged();
        updateSelectUi();
    }

    private void updateSelectUi() {
        if (bulkBar == null) return;
        bulkBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        if (selectBtn != null) selectBtn.setText(selecting ? "全選" : "選取");
        if (selecting) {
            bulkAddBtn.setText("加入播放清單（" + selectedIds.size() + " 首）…");
            listTitleView.setText("已選 " + selectedIds.size() + " 首");
        } else {
            updateFilterLabel();
        }
    }

    private void bulkAddDialog() {
        if (selectedIds.isEmpty()) { toast("先揀歌"); return; }
        final List<Track> chosen = new ArrayList<>();
        for (Track t : tracks) if (selectedIds.contains(t.id)) chosen.add(t);
        final List<String> names = PlaylistStore.names(this);
        final List<String> labels = new ArrayList<>(names);
        labels.add("＋ 新播放清單…");
        new AlertDialog.Builder(this)
                .setTitle("加入 " + chosen.size() + " 首到播放清單")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which < names.size()) {
                        String name = names.get(which);
                        List<Track> list = PlaylistStore.tracks(this, name);
                        int added = 0;
                        for (Track t : chosen) {
                            boolean dup = false;
                            for (Track x : list) if (x.id == t.id) { dup = true; break; }
                            if (!dup) { list.add(t); added++; }
                        }
                        PlaylistStore.save(this, name, list);
                        toast("已加入 " + added + " 首到「" + name + "」");
                        boolean active = isPlaylistMode() && name.equals(Prefs.activeTpl(this));
                        exitSelectMode();
                        if (active) { applyFilter(); send(PlayerService.ACTION_RELOAD); }
                    } else {
                        EditText et = new EditText(this);
                        et.setHint("名稱");
                        et.setSingleLine(true);
                        new AlertDialog.Builder(this)
                                .setTitle("新播放清單")
                                .setView(et)
                                .setPositiveButton("建立", (d2, w2) -> {
                                    String name = et.getText().toString().trim();
                                    if (name.isEmpty()) return;
                                    PlaylistStore.save(this, name, chosen);
                                    toast("已建立「" + name + "」並加入 " + chosen.size() + " 首");
                                    exitSelectMode();
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    @Override
    public void onBackPressed() {
        if (selecting) { exitSelectMode(); return; }
        super.onBackPressed();
    }

    private String fmt(int ms) {
        int total = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ adapter

    private class TrackAdapter extends BaseAdapter {

        @Override public int getCount() { return tracks.size(); }
        @Override public Object getItem(int position) { return tracks.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(7), dp(10), dp(7));
            row.setBackgroundColor(position == curIndex ? 0xFF2A1B00 : 0xFF171717);

            Track tr = tracks.get(position);
            if (selecting) {
                CheckBox cb = new CheckBox(MainActivity.this);
                cb.setChecked(selectedIds.contains(tr.id));
                cb.setFocusable(false);
                cb.setClickable(false);
                cb.setButtonTintList(android.content.res.ColorStateList.valueOf(ORANGE));
                row.addView(cb);
            }
            TextView num = mono(String.format(Locale.US, "%02d", position + 1), 10,
                    position == curIndex ? ORANGE : 0xFF5E5E5E);
            num.setMinWidth(dp(26));
            row.addView(num);

            LinearLayout mid = new LinearLayout(MainActivity.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(MainActivity.this);
            t.setText(tr.title);
            t.setTextColor(position == curIndex ? ORANGE : TEXT);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            TextView a = new TextView(MainActivity.this);
            int r = ratings.containsKey(tr.id) ? ratings.get(tr.id) : Prefs.rating(MainActivity.this, tr.id);
            String stars = r > 0 ? "  " + repeatStr("★", r) : "";
            a.setText(tr.artist + stars);
            a.setTextColor(MUTED);
            a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            a.setSingleLine(true);
            a.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(t);
            mid.addView(a);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mLp.leftMargin = dp(8);
            row.addView(mid, mLp);

            TextView d = mono(fmt((int) tr.durationMs), 10, MUTED);
            d.setMinWidth(dp(44));
            d.setGravity(Gravity.END);
            row.addView(d);
            return row;
        }
    }

    private String repeatStr(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }
}
