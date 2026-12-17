# 播放内核（Media3 / IJK）

直播支持两套播放内核，设置页「影视与节目单 → 直播播放内核」切换，**重启应用生效**：

| 内核 | 说明 |
|---|---|
| Media3（默认） | 现有 ExoPlayer，硬解优先、解码器回退 |
| IJK（兼容/软解） | Bilibili ijkplayer（FFmpeg），用于 Media3 解不了/需要软解的源 |

## 实现

- `platform/player-android/LivePlayer.kt`：最小接口 `surfaceView/play/stop/pause/resume/release`；
  `ExoLivePlayer` 与 `IjkLivePlayer` 各自实现，`LiveController` 只依赖接口。
- `IjkLivePlayer`：`SurfaceView` + `IjkMediaPlayer`，开启 `mediacodec`/`mediacodec-hevc`、`reconnect`、
  `start-on-prepared`；每 500ms 上报 `PlaybackFacts`（position/isPlaying/首帧/分辨率/错误）。
- `PlayerSettings`：SharedPreferences `mytv_player/liveCore`，`createLivePlayer()` 按设置返回实现；
  Media3 实例仍由 VOD / 默认直播共用，IJK 只用于直播。
- 设置项语义节点：`settings.playerCore.section/status/media3/ijk`。
- 模块：`ijkplayer-java/`（源码 + `jniLibs` armeabi-v7a/arm64-v8a），约 +14MB（v7a）。

## 注意

- ijkplayer/FFmpeg 为 LGPL/GPL 许可，分发时需保留其 LICENSE；与内置 iptv 项目的 GPLv3 义务一并考虑。
- 切换内核后需手动重启 App（播放器在 `MainActivity` 启动时创建）；后续可做成热重建。
- WebView 网页源（`webview://`）不经过播放内核，仍由 `WebLiveStage` 渲染。
