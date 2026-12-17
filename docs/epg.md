# EPG（节目单）

## 支持范围

- 格式：XMLTV（`<programme start/stop/channel>` + `<title>`/`<desc>`，时区 `+0800` 形式）
- 来源：一个或多个远程 XMLTV URL，按配置顺序即合并优先级；AI Bridge `setEpg` 设置；
  每个源独立缓存一份（`filesDir/epg-cache/`，兼容旧单文件 `filesDir/epg.xml`）
- 多源合并去重：见下节「多源合并」
- 展示：直播页「正在播出：xxx」（语义节点 `player.epgNow`），每 30 秒刷新一次

## AI 接口

```bash
# 设置单个 EPG 源（旧接口，仍兼容）
POST /v1/actions {"action":"setEpg","args":{"url":"http://host/epg.xml"}}
# → {"ok":true,"programmes":1234}

# 设置多个 EPG 源（顺序即优先级，高优先级的时段/标题胜出）
POST /v1/actions {"action":"setEpg","args":{"urls":["http://host/a.xml","http://host/b.xml"]}}
# → {"ok":true,"programmes":6,"dropped":3,
#    "sources":[{"url":".../a.xml","count":4,"ok":true,"error":null}, ...]}

# 查询已配置源与最近一次各源加载结果
POST /v1/actions {"action":"settingsInfo","args":{}}
# → body.epg = {label, programmes, dropped, urls, sources}

# 清除（回到演示数据）
POST /v1/actions {"action":"resetEpg"}
```

- 部分源失败：其余成功源照常合并，失败源在 `sources[].error` 与 `epg.status` 标注（如 `HTTP 404`）。
- 全部源失败：返回 `E_OFFLINE`，保留上次成功的缓存数据继续展示，不清空节目单。
- 启动时优先读缓存（离线也有节目单），随后可用 `setEpg` 刷新。

## 多源合并

`core:epg` 的 `EpgMerger.merge(sources)` 按源顺序（下标小者优先级高）逐频道合并：
- 按 `channelId` 分组，同频道的节目按开始时间排序；
- 时段重叠时高优先级源胜出，被丢弃的条目若来自低优先级源、且**起止时间与胜出者完全一致但简介更完整**，
  其 `description` 会补到胜出条目上（补全信息、不覆盖标题）；
- 不重叠的时段保留（低优先级源可补位高优先级源没有的档期）；
- 返回 `MergeResult(entries, dropped)`，`dropped` 为丢弃的重复/重叠条目数。
- `XmltvParser` 在 `<programme>` 缺少 `stop` 时按 `start + 默认时长` 兜底，避免合并时零长度区间。

单测：`core/epg/src/commonTest/.../EpgMergerTest.kt`（同起止去重、简介补全、重叠丢弃、低优先级补位、空输入）。

## 节目单页（nav.epg）

- 左侧频道列表（`epg.channel.<channelId>`，显示正在播出/下一档），右侧当天节目时间轴
  （`epg.programme.<channelId>.<startMs>`，`HH:mm` 起止、正在播出高亮）。
- 点击频道或节目光块：切到该频道并跳回直播页（`controller.selectChannel` + `section = LIVE`）。
- 顶部：`epg.source`（来源）、`epg.refresh`（手动刷新，远程地址未配置时提示去设置页）、
  `epg.status`（刷新结果/失败原因）。
- 每 30 秒刷新时钟；配置了远程 EPG 时每 30 分钟自动刷新一次。
- 真实 EPG 只覆盖部分频道时，其余频道用 `EpgDemo` 逐频道兜底，避免整页空白
  （`EpgGuide.entries` + `forChannel` 合并）。
- 多天翻看：`epg.day.prev`（前一天）/`epg.day.today`（今天）/`epg.day.next`（后一天）+
  `epg.day.label`（如「明天 · 12-18 周五」），范围限制在昨天/今天/明天；
  非今天的频道行显示「首档」和「当日共 N 档」，不再显示「正在播出」。
- 时区告警：`epg.warning`（仅不一致时出现）。`XmltvParser.detectOffsetMinutes` 读取源第一个带时区的
  `start`，与设备当前时区（`ZoneId.systemDefault`）比较；多源时列出所有不一致的偏移，例如
  「EPG 源时区 +09:00 与设备 +08:00 不一致，节目时间可能偏移」。刷新与启动读缓存时都会重新判定。
  单测：`XmltvParserTest.detectsSourceTimezoneOffset`。

## 演示回退

未配置 EPG 时使用 `EpgDemo` 按时钟合成的两条节目（「正在播出 · <频道名>」/「下一档」），
**仅用于占位展示，不是真实节目单**。

## 实测（192.168.1.11）

```
setEpg http://192.168.1.24:18899/epg.xml → ok=true, programmes=3
play demo-hls → ui/tree: player.epgNow = 远程 EPG · 测试流 A 正在播

（2026-12-17）tap nav.epg → page.epg / epg.source / epg.refresh / epg.channel.* /
epg.programme.*（真实 3 条 + 其余频道演示兜底）
tap epg.refresh → epg.status = 已刷新 3 条节目
tap epg.channel.CCTV5 → state.live.channelId = CCTV5，route = live
tap epg.programme.CCTV5.<startMs> → 同上
tap epg.day.next → epg.day.label = 明天 · MM-dd 周x，节目节点切换为所选日期
```

## 多源实测（2026-12-17，192.168.1.11）

两个 XMLTV 源 A/B 同机 `http://192.168.1.190:18086/`（A 4 条、B 5 条，含 3 条重叠/重复）：

| 场景 | 结果 |
|---|---|
| A+B | `programmes=6, dropped=3`；A 的时段胜出，B 同起止条目的简介补全到 A；B 独有档期（13:00 重播、CCTV8 剧场）补位 |
| A+B+缺失源 | `ok=true`，前两源照常合并，缺失源 `sources[].error=HTTP 404` |
| 全部 404 | `ok=false, E_OFFLINE`；`epg.status` 标「1 个失败」，节目单仍显示上次的 6 条 |
| 恢复 A+B | 重新 `programmes=6, dropped=3` |

App 重启后 `mytv_epg.xml` 的 `epgUrls` 持久化生效（离线直接读 `epg-cache/` 两文件）。

## 待办

- （已完成）服务器时区与设备时区不一致时的告警 → `epg.warning`
