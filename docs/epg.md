# EPG（节目单）

## 支持范围

- 格式：XMLTV（`<programme start/stop/channel>` + `<title>`/`<desc>`，时区 `+0800` 形式）
- 来源：远程 XMLTV URL，AI Bridge `setEpg` 设置；本地缓存一份（`filesDir/epg.xml`）
- 展示：直播页「正在播出：xxx」（语义节点 `player.epgNow`），每 30 秒刷新一次

## AI 接口

```bash
# 设置 EPG 源
POST /v1/actions {"action":"setEpg","args":{"url":"http://host/epg.xml"}}
# → {"ok":true,"programmes":1234}

# 清除（回到演示数据）
POST /v1/actions {"action":"resetEpg"}
```

启动时优先读缓存（离线也有节目单），随后可用 `setEpg` 刷新。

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

## 待办

- 多源合并/去重、时间轴对齐
- 服务器时区与设备时区不一致时的告警
