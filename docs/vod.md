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
| `vod.source.<pluginId>` | 来源插件（豆瓣/TVBox） |
| `vod.line.<n>` | 线路（多线路换源） |
| `vod.episode.<n>` | 选集按钮 |
| `vod.searchField` | 跨插件搜索输入框 |
| `vod.search` | 执行搜索 |
| `vod.playback` | 播放状态（`播放中：标题 03:12 / 30:00（从 01:20 续播）· 线路 2`） |
| `vod.playResult` | 本次解析出的播放地址 |

## 搜索与多插件聚合

- 顶部输入框 + 搜索按钮：向**所有已启用内容插件**并发 `search`，结果按「标题 + 年份」去重，卡片标注来源插件。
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

## 已知限制

- 遥控器 IME 在部分 TV 固件上不弹软键盘；`adb input text` 也无法注入 BasicTextField（真机实测），搜索可用 AI Bridge `vodSearch` 或外接键盘验证。
- 默认推荐只取一个插件（优先 demodb→tvbox→首个可播放插件），跨插件聚合出现在搜索与来源切换。

## 待办

- VOD 播放器 UI（进度条、暂停/快进按钮，目前只能键控/AI 控制）
- 错误页与重试按钮（当前错误只体现在状态条颜色）
- 多插件混排（同一部剧不同插件线路）
