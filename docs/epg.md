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

## 演示回退

未配置 EPG 时使用 `EpgDemo` 按时钟合成的两条节目（「正在播出 · <频道名>」/「下一档」），
**仅用于占位展示，不是真实节目单**。

## 实测（192.168.1.11）

```
setEpg http://192.168.1.24:18899/epg.xml → ok=true, programmes=3
play demo-hls → ui/tree: player.epgNow = 远程 EPG · 测试流 A 正在播
```

## 待办

- 节目单列表页（当天节目时间轴、点击切换）
- 多源合并/去重、时间轴对齐
- 服务器时区与设备时区不一致时的告警
- 定时自动刷新（当前只有启动 + 手动）
