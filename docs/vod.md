# 影视（VOD）

影视内容来自内容插件（`recommend/search/detail/episodes/play`），播放复用平台播放器。

## 页面结构

```
[海报网格 3 列]  [详情：标题/年份/简介]  [播放状态条]
                [选集 LazyRow]
```

语义节点（AI 可读可点）：

| id | 含义 |
|---|---|
| `vod.item.<itemId>` | 海报卡片 |
| `vod.detail` | 详情标题 |
| `vod.meta` | 年份/评分/来源 |
| `vod.source.<pluginId>` | 来源插件（豆瓣/TVBox） |
| `vod.line.<n>` | 线路（多线路换源） |
| `vod.episode.<n>` | 选集按钮 |
| `vod.searchField` | 跨插件搜索输入框 |
| `vod.search` | 执行搜索 |
| `vod.more` | 搜索结果加载下一页 |
| `vod.history.<n>` / `vod.history.clear` | 搜索历史 / 清空 |
| `vod.hot.<n>` | 中文热词（电影/电视剧/动漫/综艺/高分） |
| `vod.recent.<n>` | 继续观看（标题/集/进度/线路） |
| `vod.searchField` | 搜索输入框（系统输入法：聚焦不弹、OK/点击才弹；AI 可 text 写入或 aiKeyboard 唤起自绘键盘） |
| `vod.key.<大写字符>` / `vod.key.search/close/space/backspace/clear` | AI 专用自绘键盘按键（仅 Bridge aiKeyboard 唤起，手动无入口） |
| `vod.status` | 页面状态（搜索/换源提示） |
| `vod.progress` | 可聚焦进度条（左右键 ±30s） |
| `vod.ctl.back/forward/pause/retry/nextLine` | 播放控制 |
| `vod.playback` | 播放状态（`播放中：标题 03:12 / 30:00（从 01:20 续播）· 线路 2`） |
| `vod.playResult` | 本次解析出的播放地址 |

## 搜索与多插件聚合

- 顶部输入框 + 搜索按钮：向**所有已启用内容插件**并发 `search`，结果按「标题 + 年份」去重，卡片标注来源插件。
- 搜索历史：最近 8 条持久化在 `mytv_vod_search`，可一键复用/清空。
- 分页：插件返回 `hasMore` 时显示「加载更多」，累计命中后重新聚合去重。
- 来源匹配评分：标题精确 100 / 包含 60 / 同年 +30 / 可播放 +5；豆瓣→TVBox 候选与 TVBox→豆瓣元数据都按分数取最优。
- 输入方式（2026-12-16 重做）：`vod.searchField` 是系统 `BasicTextField`。
  - 手动：焦点移入**不会**弹键盘；按 OK / 点击输入框后才弹出系统输入法（设备默认搜狗 TV 输入法），按输入法的完成/搜索键提交。中文可直接用系统输入法。
  - AI：两种路径——① `text {nodeId:"vod.searchField",text:"...",submit:true}` 一步写入并搜索；② `aiKeyboard {nodeId:"vod.searchField"}` 唤起 AI 专用自绘键盘，逐字符 `tap vod.key.<字符>`，最后 `tap vod.key.search` 提交。自绘键盘对手动遥控器无入口。
  - 热词 `电影/电视剧/动漫/综艺/高分` 与历史记录仍可一键复搜。
- 继续观看：`mytv_vod_history` 保存最近 20 条（插件+条目去重），播放中每 5s 节流写、起播/停止/退出强制写；点击 `vod.recent.<n>` 用原插件/线路续播。
- 跨来源兜底：线路全部失败时尝试同片其它可播放来源（不同插件/条目），换源后重新拉剧集再切线路；来源切换最多 2 次，线路切换最多 3 次。
- TVBox 配置地址通过 `setPluginConfig` 持久化，搜索/推荐/选集/播放自动注入 `config`。
- 豆瓣条目（`movie:xxx` / `tv:xxx`）选中后，自动用标题去可播放插件（`play` capability）找候选，来源 chips 可切换。
- TVBox 条目选中后，反向用豆瓣 `search` + `detail` 补简介/评分。
- 播放时 `state.vod` 记录实际使用的 `pluginId / itemId / line`。

## 多线路

- `episodes` 可能返回 `lines: [{index,name,episodes}]`；无 `lines` 时按单线路（`默认线路`）处理，旧插件不受影响。
- 线路 chips 切换、播放出错（持续 2.5s）或同线路重载 3 次仍卡死 → 自动切下一条线路，沿用同一续播 key 与当前位置；每轮最多 3 次，避免风暴。

## 播放能力

- **续播**：按 `vod:<itemId>:<episode>` 持久化位置到 `shared_prefs/mytv_vod.xml`；播放到距结尾 5s 内视为看完，位置清零。
- **卡死自愈**：`VodStallDetector` 检测 position 连续 8s 不前进 → 回到当前位置重载同一 URL；30s 冷却、最多 3 次。
- **自动连播**：播放到距结尾 0.8s → 自动请求 `episodes` 并播放下一集（AI 直接 `playVod` 也生效）。
- **切页互斥**：离开影视页停 VOD，离开直播页停直播，同一时刻只有一路播放器。

## AI 接口

```json
{"action":"playVod","args":{"id":"a2","episode":12,"pluginId":"com.mytv.tvbox","line":2}}
{"action":"vodSearch","args":{"keyword":"matrix"}}
{"action":"vodSeek","args":{"ms":1794000}}
{"action":"vodPause"}
```

`playVod` 默认用 `com.mytv.demodb` 插件，可用 `pluginId`/`line` 指定插件与线路。
`vodSearch` 并发调用所有已启用内容插件，返回去重后的条目与来源（含 `pluginId/itemId/playable`）。

## 实测（192.168.1.11）

| 场景 | 结果 |
|---|---|
| 播放入口 | 遥控器选片 → 选集 → 真实 HLS 出画 |
| 进度 | `0:01 → 0:30` 递增，duration 30:00 |
| 续播 | 切页返回后显示「从 2:47 续播」，prefs 记录 `vod:a2:1=414864` |
| 自动连播 | 第 12 集 seek 到结尾 → 自动开第 13 集，prefs 新增 `vod:a2:13` |
| 跨插件搜索 | `vodSearch matrix`：4 条来源（TVBox mock + 豆瓣 3 条），去重后 4 部，746ms |
| 断线换线路 | 线路 A（404）播放 2.5s 后自动切线路 B，`resumeFromMs=140850`，继续播放 |
| 线路解析 | `episodes` 返回 2 条线路；`play line=1/2` 分别命中 404/正常源，78ms/38ms |
| 文本输入 | 手动：焦点移到 `vod.searchField` 不弹键盘，OK/点击弹系统输入法（搜狗 TV）；AI：`text` 一步写入或用 `aiKeyboard` 唤起自绘键盘逐字符 tap。`vod.key.*` 节点仅在 AI 唤起后出现 |
| 豆瓣→可播放 | 搜索结果选「黑客帝国」→ 自动补 TVBox 来源 + 线路A/B + 选集 |
| TVBox→豆瓣元数据 | 选 TVBox「MATRIX」→ `vod.meta=2026 年 · 评分 9.1 · 来源 TVBox 内容源` |
| 进度条 | 聚焦 `vod.progress` 按右 → position 58.8s → 89.4s（+30s） |
| 搜索历史 | 搜索 MATRIX 后重启 App，`vod.history.0=MATRIX` 仍在，点击可复搜 |
| 分页 | `vodSearch page=1` 965ms/4 条/hasMore=true；page=2 476ms/hasMore=false；UI「加载更多」后按钮消失 |
| 匹配评分 | 纯 TVBox「黑客帝国」→ 豆瓣评分 9.1；纯豆瓣条目 → TVBox 线路A/B |
| 继续观看 | 播放后 prefs 记录 `黑客帝国 / 第1集 / line=2 / position=230088`；UI `vod.recent.0` 点击从 0:48 续播 |
| 跨来源兜底 | 坏源（单线路 404）→ `线路已用尽，切换来源：TVBox 内容源` → 自动切到线路B 播放 |
| 中文搜索 | 热词「电影」→ `搜索「电影」：2 部（3 条来源）` |
| 设置页配置 | 设置 → 影视与节目单：`settings.pluginConfigField` 显示当前 URL，焦点移入不弹键盘，按 OK 弹系统输入法；`settings.config.save` 保存、`settings.config.clear` 清空，`settings.config.status` 提示结果，`configured=true`。AI 可 `text {nodeId:"settings.pluginConfigField",text:"...",submit:true}` 一步设置 |

### 2026-12-16 AI Bridge VOD 回归（本轮修改后，无需进入搜索 UI）

- 路径：`tap nav.vod` → `page.vod`；`playVod {pluginId:"com.mytv.tvbox", id:"...@1001", line:2}` → Apple bipbop `master.m3u8`
- 状态：`state.vod.positionMs` 0 → 192778（3m12s）、`durationMs=600000`、`playing=true`、`error=null`；切回直播页后 `playing=false`（单播放器互斥正常）
- 解码：logcat `OMX.amlogic.avc.decoder.awesome` 1920x1080 `STATE_SET Idle=>Executing`；`dumpsys media.audio_flinger` 1 条活动音轨 48000Hz
- 失败线路：同一条目 `line:1`（`broken.m3u8`，404）→ `state.vod.error=ERROR_CODE_IO_BAD_HTTP_STATUS: Source error`，未崩溃
- 说明：`screencap` 在本机卡住被终止，未取得画面截图；VOD 出画证据为 VOD 页 `AndroidView(player.surfaceView)` + 解码器 1920x1080 起播 + position/duration 持续推进 + 活动音轨。

## 播放器 UI（2026-12-16）

播放中整页切到播放器：视频铺满内容区，底部叠半透明控制条，出错时视频中央浮层显示错误与重试。

- 语义节点：`vod.player`（播放器容器）、`vod.playback`（标题/进度/线路）、`vod.progress`（进度条，左右键 ±30s）、
  `vod.ctl.back` / `vod.ctl.pause` / `vod.ctl.forward`、`vod.ctl.close`（返回列表）、
  `vod.error.root` / `vod.error`、`vod.ctl.retry`、`vod.ctl.nextLine`（多线路时）。
- 返回：遥控器 BACK 或 `vod.ctl.close` 保存进度并回到浏览/搜索列表（不会退出应用）；离开影视页切到其他页也会关闭播放器。
- 重试：页面有当前条目/来源时重新走插件解析播放地址（可修复过期 URL）并从当前进度续播；AI 直接播放等无页面上下文时按当前 URL 重试。
- 实测（192.168.1.11）：`playVod` 后节点齐全；暂停 → `playing=false`、按钮变「继续」；`+30s` → position 235356→265356；
  坏线路 3s 内出现 `vod.error.root` + `vod.ctl.retry`，重试后错误清空并重新请求；BACK/返回列表后 `vod.player` 消失、`vod.item.*` 恢复。
- 控制条自动隐藏（2026-12-17）：播放中空闲 5 秒收起底部控制条，只保留底部居中的 `vod.playback` 简报；
  任意按键（含方向键）重新弹出控制条，也可用 `tap vod.player`/`key` 动作唤醒。暂停或出错时始终常显，
  错误浮层与 `vod.error.*` 节点不受影响。AI 若在隐藏状态按 `vod.ctl.*` 找不到节点，先 `key` 一次再读树。
- 选集分页：每页 50 集，多页时显示 `vod.episodes.page`（第 x/y 页）、`vod.episodes.prev`、`vod.episodes.next`；
  切换作品/线路自动回到第 1 页，`vod.episode.<n>` 编号保持绝对集数；每页独立 `LazyListState`，翻页后横向滚动从该页第 1 集开始；
  自动连播/续播跨页（如第 50 集 → 第 51 集）时选集区自动跟到当前播放集所在页；≤50 集不显示分页控件。

实测（2026-12-17，192.168.1.11，`com.mytv.demodb@0.2.0` 长剧 `s3` 130 集）：
- 3 页 50/50/30：`第 1/3 页` 可见 `vod.episode.1..4`，`下一页` → `第 2/3 页`（51..54），再 → `第 3/3 页`（101..104）；
  末页再点下一页、首页再点上一页均钳制不变。
- 长列表滚动：第 3 页 D-pad 一路右键 `vod.episode.101 → … → 130` 逐集可达；第 130 集按 OK 播放，prefs 写入 `vod:s3:130`。
- 翻页滚动归零（修复）：第 3 页滑到末尾（126..130）再「上一页」→ 第 2 页从 51 开始，不再残留 77..100 的偏移；第 2 页滑到 97..100 再上一页 → 第 1 页从 1 开始。
- 跨页自动连播（修复）：第 1 页点第 50 集 → seek 到 1:59.5 播完自动开第 51 集（`vod:s3:50=0`、`vod:s3:51` 进度递增）→ BACK 返回列表落在 `第 2/3 页`。
- 翻页焦点保持（修复）：焦点停在选集按钮上翻页时，焦点自动落到新页第 1 集（第 1 页 `episode.3` →「下一页」→ 第 2 页 `episode.51`；第 2 页 `episode.52` →「上一页」→ 第 1 页 `episode.1`）；焦点在页码按钮上翻页时不抢焦点。
- 回归：12 集短剧 `s1` 不出现 `vod.episodes.*` 分页控件，仍从第 1 集列起。

实测（2026-12-17，192.168.1.11）：播放 5s 后 `vod.ctl.*` 全部消失、只留 `vod.playback`；
AI Bridge `key DPAD_UP` 与 adb 遥控键均在 400ms 内恢复 4 个控制节点（触发路径：Activity `onUserInteraction` +
BridgeController 的 key 动作）；BACK 后 `vod.player` 消失、`vod.item.*` 恢复。

## 已知限制

- `adb shell input text` 无法可靠注入 Compose BasicTextField（系统输入法行为因设备而异）；AI 用 `text` 动作一步写入，或用 `aiKeyboard` 唤起自绘键盘逐字符 `tap`。
- 手动输入依赖设备系统输入法（本机为搜狗 TV 输入法）；中文可直接用系统输入法，也可用热词/历史复搜。
- AI 自绘键盘仅 ASCII（沿用旧按键布局），对手动遥控器不可见、不可触发。
- 首页推荐已跨插件混排（并行调用所有内容插件，按标题+年份合并来源）；搜索结果同样跨插件聚合。
  仅元数据来源（如豆瓣）选中后会走 `findPlayable` 找可播放来源。

## 海报与剧集体验（2026-12-17）

- 海报卡：无新增图片依赖。mock 插件的 `cover` 均为 `example.com` 不可达地址，改用**按 `item.key` 稳定配色的渐变海报占位 + 标题首字**；同一部剧每次启动颜色一致。卡片副标题显示 `年份 · ★评分 · N 个来源`（只展示已有数据）。插件后续提供可达 cover 时可替换为 AsyncImage。
- 在播集高亮：当前播放集 `EpisodeChip` 用主色描边 + 22% 主色底，视觉文本 `▶ N`，语义节点文本 `第 N 集 · 正在播放`（`vod.episode.<n>` id 不变，AI 定位不受影响）。
- 选集区新增 `vod.episodes.count`（`共 N 集`，focusable=false），翻页前有 `共 130 集 · 第 1/3 页` 完整信息。
- 真机（192.168.1.11）已确认：渐变海报卡可见、副标题元信息正确、播第 1 集后 `vod.episode.1` 显示「正在播放」、长剧显示「共 130 集」。

## 待办

- 多插件混排（同一部剧不同插件线路）→ 2026-12-17 已做首页推荐跨插件并行聚合（`recommendAll`），搜索结果此前已合并
