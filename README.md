# PULSE — Android 音樂播放器

一個主打**車上使用**嘅離線音樂播放器：背景播放、藍牙車機自動開播、只播 mp3 / flac、
app 內音量、資料夾篩選同播放清單。AIMP 風深灰＋橙色 UI。

> package `com.larry.musicplayer` ・ minSdk 26 ・ targetSdk 35 ・ v2.2

## 功能

- **背景播放**：foreground service + MediaSession；播放／暫停都唔易被系統殺。
  通知有 上一首／播放暫停／下一首，鎖機畫面同藍牙車機都控制到。
- **上車自動播**：喺 app 揀好你部車嘅藍牙裝置之後，每次車機連上（A2DP／ACL）就自動開始播
  現時選定嘅資料夾／播放清單，並由上次停低嗰首繼續。
- **只播 mp3 / flac**：MediaStore MIME + 副檔名雙重過濾。
- **app 內音量**：slider 控制媒體音量，記住上次音量。
- **資料夾篩選**：可多選（兩個或以上）資料夾，按資料夾次序接續播放。
- **播放清單**：儲存／載入／刪除；「全部歌曲」清除篩選。
- **播放引擎**：androidx.media3 **ExoPlayer 1.4.1**（FLAC/MP3 解碼、無縫換曲）。
- **錯誤列**：有播放錯誤時清單上方出現紅字 `錯誤：<code> :: <歌名>`，撳一下睇事件記錄（PLAY / READY / ENDED / ERR）。

## 權限

- `READ_MEDIA_AUDIO`（Android 13+）／`READ_EXTERNAL_STORAGE`（≤12）
- `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`、`WAKE_LOCK`、`MODIFY_AUDIO_SETTINGS`
- `BLUETOOTH_CONNECT`（Android 12+）／`BLUETOOTH`（≤11）

無網絡權限、無廣告、無分析 SDK；所有資料留在手機。

## 使用貼士

- Samsung 等系統建議：設定 → 應用程式 → PULSE → 電池 → **不受限制**，避免藍牙觸發被延遲。
- 藍牙自動播放要 app 至少開過一次並揀好車機；force stop 之後要再開一次。
- 車機只行電話通話 profile（唔行媒體 A2DP）就唔會觸發。

## 建置

要求：JDK 17、Android SDK（compileSdk 35）、Gradle 8.7+。

```bash
gradle assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
```

Release 簽名設定唔包含喺 repo，請自行加 `signingConfigs` 或用 `apksigner`。

## 專案結構

```
app/src/main/
  AndroidManifest.xml
  java/com/larry/musicplayer/
    MainActivity.java    — UI（清單、資料夾、播放清單、音量）
    PlayerService.java   — foreground service、ExoPlayer、MediaSession、通知
    BtReceiver.java      — 藍牙 A2DP 連接廣播 → 自動播放
    Library.java         — MediaStore 掃描（mp3 / flac）
    PlaylistStore.java   — 歌單儲存
    Prefs.java           — 設定
    Track.java           — 曲目資料
  res/                   — 字串、圖示
```

## 已知限制

- 冇 gapless、EQ、歌詞、Android Auto 專用介面。
- 壞檔會跳過，連續出錯會停低。

## 授權

MIT（見 `LICENSE`）。
