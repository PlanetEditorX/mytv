# 网页源直播（webview://）

参考 `mytv-node` 的 WebView 播放实现：央视网/央视频等官方页面不解析成 m3u8，直接在
App 内全屏 WebView 播放；直播状态机仍走原有监督器。

## 线路格式

```
webview://https://tv.cctv.com/live/cctv1/
```

`SourceRepository.loadStartup()` 在聚合完成后调用 `withWebSources()`，把
`assets/web-sources.m3u` 里的网页线路按 `tvg-id` 追加到同名频道（CCTV1–16）。
线路 id 为 `<频道>#web`，在频道详情里排在普通 m3u8 线路之后。

## 播放链路

1. `LiveSession` 把当前线路 URL 写进 `LiveUiState.lineUrl`。
2. `LiveController.playCurrentLine()` 识别 `webview://`：
   - 不给 ExoPlayer，`player.stop()` 后由 `LivePage` 渲染 `WebLiveStage`；
   - 每 1s 合成 `PlaybackFacts`（position 递增、firstFrame 已到）喂给监督器，
     让状态进入 STABLE，避免 HTTP 探活把网页线路判死；
   - 切台/换线/退出时 `stopWeb()` 停掉合成与 WebView。
3. `LiveWebView.kt`：系统 WebView 全屏加载页面：
   - 桌面 UA、JS/DOM、`mediaPlaybackRequiresUserGesture=false`；
   - `onPageFinished` 注入 CSS/JS：隐藏页头页脚与控件，`video` 固定满屏，自动 `play()`（失败静音重试，2s 轮询）；
   - 语义节点 `player.web`（PAGE，text=网页直播）。
4. 顶部信息条/EPG 进度/换台遮挡与普通线路一致。

## 已知限制

- WebView 内的真实画面/失败目前没有回传（v1 只合成成功事实）；页面打不开时不会自动换线。
- 央视页面分辨率参数（`resolution`）与 X5 内核切换未接入，使用系统 WebView。
- 网页源只覆盖 CCTV1–16；地方台网页源可继续往 `web-sources.m3u` 里加。
