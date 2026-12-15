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
| `vod.episode.<n>` | 选集按钮 |
| `vod.playback` | 播放状态（`播放中：标题 03:12 / 30:00（从 01:20 续播）`） |
| `vod.playResult` | 本次解析出的播放地址 |

## 播放能力

- **续播**：按 `vod:<itemId>:<episode>` 持久化位置到 `shared_prefs/mytv_vod.xml`；播放到距结尾 5s 内视为看完，位置清零。
- **卡死自愈**：`VodStallDetector` 检测 position 连续 8s 不前进 → 回到当前位置重载同一 URL；30s 冷却、最多 3 次。
- **自动连播**：播放到距结尾 0.8s → 自动请求 `episodes` 并播放下一集（AI 直接 `playVod` 也生效）。
- **切页互斥**：离开影视页停 VOD，离开直播页停直播，同一时刻只有一路播放器。

## AI 接口

```json
{"action":"playVod","args":{"id":"a2","episode":12}}
{"action":"vodSeek","args":{"ms":1794000}}
{"action":"vodPause"}
```

`playVod` 默认用 `com.mytv.demodb` 插件，可用 `pluginId` 指定其他插件。

## 实测（192.168.1.11）

| 场景 | 结果 |
|---|---|
| 播放入口 | 遥控器选片 → 选集 → 真实 HLS 出画 |
| 进度 | `0:01 → 0:30` 递增，duration 30:00 |
| 续播 | 切页返回后显示「从 2:47 续播」，prefs 记录 `vod:a2:1=414864` |
| 自动连播 | 第 12 集 seek 到结尾 → 自动开第 13 集，prefs 新增 `vod:a2:13` |

## 待办

- VOD 播放器 UI（进度条、暂停/快进按钮，目前只能键控/AI 控制）
- 错误页与重试按钮（当前错误只体现在状态条颜色）
- 多插件混排（同一部剧不同插件线路）
