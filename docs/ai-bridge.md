# AI Bridge

核心内置的远程控制与排障接口。默认只监听局域网，需要配对码；支持只读模式；所有动作留审计。

## 端点（v1）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/v1/pair` | 配对换取 token（scope: readonly / control） |
| GET | `/v1/state` | 全局状态快照 |
| GET | `/v1/ui/tree?depth=visible\|full` | 语义 UI 树 |
| POST | `/v1/actions` | 执行动作（key/tap/navigate/scroll/text/aiKeyboard/play/switchLine/setConfig/setPluginConfig/installPlugin/vodSearch/playVod/runRecipe/waitFor） |
| GET | `/v1/events?sinceSeq=&limit=` | 结构化事件轮询 |
| GET | `/v1/diagnostics/bundle` | 诊断包 zip（manifest/state/ui-tree/events/timeline/config/network） |
| POST | `/v1/recipes/run` | 回放测试配方 |
| GET | `/v1/stream` | WebSocket 实时流（日志/状态/事件） |
| GET | `/admin` | 管理网页 v1（单文件 HTML；页面本身无鉴权，数据接口仍需 Bearer） |

契约定义：

- `core/protocol/openapi.yaml`（HTTP 语义）
- `core/protocol/schema/*.json`（消息体）
- `core/diagnostics/.../AiBridgeContract.kt`（Kotlin 侧路由常量与配对类型）

## 管理网页 v2（`GET /admin`）

设备内单文件页面（`assets/admin.html`，无构建步骤、无外部依赖），电视「设置 → AI 与网页管理」直接显示
实际地址 `http://<本机 IP>:8686/admin`、6 位配对码与 AI Token 原文；网页上也可看到当前配对码与 Token。

- 登录：粘贴 token（localStorage）或用 6 位配对码换 token；
- 概览：supervisor / live / 频道数量 / 插件数量、频道范围切换（`setChannelScope`）、http 控制（play/pause/resume）、快速播放频道；
- 直播源：表格展示 `listSources`（内置标记、启停、探活结果、脱敏 URL），支持上移/下移/停用/启用/改名/改地址（`updateSource`）/删除（`removeSource`），添加源表单（`addSource`）、探测全部源（`probeSources`）、恢复默认源（`resetSource`）；
- 影视与节目单：TVBox 配置地址（`setPluginConfig`，可清空）、EPG 地址（`setEpg` / `resetEpg`）；
- 插件：启停（`setPluginEnabled`）、回滚（`rollbackPlugin`）、卸载（`uninstallPlugin`）、市场索引/安装（`marketIndex` / `marketInstall`）；
- 桥接与密钥：显示配对码与 Token（复制按钮），附 AI 调用示例；
- 诊断：下载 `/v1/diagnostics/bundle`、查看最近事件。

安全：页面不内嵌 token，`/v1/*` 仍返回 401 除非带 Bearer；服务无 CORS 头，跨站请求无法携带
Authorization。网页与电视设置页对源/配置的写操作走同一套 AI Bridge 动作（均记审计事件）。
密钥显示说明：Token 与配对码仅在局域网内、且需要先登录管理网页或打开电视设置页才能看到；
「重置配对」会清除已配对 Token 并立即换发新 6 位配对码，所有旧客户端随即 401。

## 安全默认值

- 仅局域网绑定；公网默认关闭。
- 首次需配对码（设备端展示 6 位码），换取 token 后所有请求带 `Authorization: Bearer <token>`。
- `X-Readonly: 1` 或 token scope=readonly 时，`setConfig` / `installPlugin` 返回 `E_READONLY`。
- 所有动作写审计事件（`audit.action`），不记录 token 与配对码。

## 语义与可观测性

- UI 树节点 id 是稳定语义 id（`nav.live`、`page.live`、`channel.12`），AI 靠它定位，不靠坐标。
- 节目单页：`nav.epg` → `page.epg`、`epg.source`、`epg.refresh`、`epg.status`、
  `epg.channel.<channelId>`、`epg.programme.<channelId>.<startMs>`（点击切台回直播）。
- 插件页：`page.plugins`、`plugin.<id>(.toggle/.uninstall/.rollback)`、`plugins.market`、
  `plugins.market.url/.load/.status`、`plugins.market.item.<id>`、`plugins.market.install.<id>`。
- 事件为单一信封，`data` 只允许 string/number/boolean；10 分钟 / 5000 条环形缓冲（`EventRingBuffer`）。
- 诊断包脱敏：URL 仅保留 scheme+host+path；MAC/IMEI/序列号脱敏；Wi-Fi SSID 哈希。

## MCP 封装

`tools/ai-bridge-mcp` 暴露 6 个工具：`tv_state`、`tv_ui_tree`、`tv_key`、`tv_tap`、`tv_logs`、`tv_run_recipe`。
零依赖、stdio JSON-RPC；设置 `MYTV_BRIDGE_URL` 后即可连通设备（P1 起可用）。

## 实现进度

| 能力 | 状态 |
|---|---|
| 契约（OpenAPI + schema + 路由常量） | ✅ P0 |
| 事件环形缓冲 | ✅ P0 |
| MCP 工具壳 | ✅ P0 |
| **设备内 HTTP 服务（pair/state/ui-tree/events/actions）** | ✅ P1 已完成 |
| 诊断包打包与脱敏 | 待做（P1） |
| 配方引擎 | 待做（P2） |

## 已跑通的 AI 闭环（实机 192.168.1.11:8686）

```bash
# 1) 配对：配对码在「设置」页显示，也可读 shared_prefs
curl -s -X POST http://192.168.1.11:8686/v1/pair \
  -H 'content-type: application/json' -d '{"code":"763390"}'
# => {"token":"<32 位>","scope":"control"}

# 2) 读状态
curl -s http://192.168.1.11:8686/v1/state -H "Authorization: Bearer <token>"
# => {"route":{"page":"live"},"supervisor":{"state":"PROBING"},
#     "live":{"channelName":"CCTV-1","lineIndex":1,"lineTotal":2}}

# 3) 读语义 UI 树（含 focused）
curl -s http://192.168.1.11:8686/v1/ui/tree -H "Authorization: Bearer <token>"
# => nodes: nav.live/nav.vod/.../channel.cctv1/...，focused 字段可用

# 4) 控制：按键 / 按节点 id 点 / 播台
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"key","args":{"key":"DPAD_DOWN"}}'
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"tap","args":{"nodeId":"channel.hunan"}}'
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"play","args":{"channelId":"cctv1"}}'
# channelId 用标准频道键（如 CCTV1 / 湖南卫视）；不在当前范围（默认隐藏或未加载）返回
# E_BAD_REQUEST "unknown channelId (current scope)"，可用 setChannelScope all=true 先切全部频道。

# 4.1) 多源聚合：跨源按标准台名合并线路，重建成 央视/卫视/其他 三组
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"setSources","args":{"urls":["http://192.168.1.190:18080/a.m3u","http://192.168.1.190:18080/b.m3u"]}}'
# 单个源仍可用 setSource；清空用 resetSource
# 之后 /v1/state 会多出 "sources":["http://192.168.1.190:18080/a.m3u", ...]（已脱敏）

# 4.1.1) 频道范围：默认仅央视/卫视；all=true 显示全部频道（本地重算，不重连、不断播）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"setChannelScope","args":{"all":true}}'
# 返回 showingAllChannels / channelCount（可见）/ totalChannelCount（完整列表，真机 667）
# /v1/state 同步暴露 showingAllChannels、totalChannelCount；直播页按钮节点 live.channelScope 等效

# 4.1.2) 频道源管理：列表 / 启停 / 调序 / 探活（设置页同一套注册表）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"listSources"}'
# => entries:[{index,name,url(脱敏),builtin,enabled,probeOk,probeChannels,probeAtMs}]
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"setSourceEnabled","args":{"index":3,"enabled":false}}'
# 成功即按新配置重新加载，返回 channelCount + entries；仅剩一个启用源时返回 E_BAD_REQUEST
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"moveSource","args":{"index":0,"direction":"down"}}'
# direction=up|down；越界或非法方向返回 E_BAD_REQUEST
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"probeSources"}'
# 并行探测全部源（内置走镜像/缓存，自定义直连），返回带 probeOk/probeChannels/probeAtMs 的 entries

# 4.1.3) 源增删改（电视设置页「频道与直播源」同一套注册表）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"addSource","args":{"name":"我的源","url":"http://host/a.m3u"}}'
# 成功即重新拉取聚合；重复 URL → E_BAD_REQUEST "source already exists"；非 http(s) → "url must start with http:// or https://"
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"updateSource","args":{"index":4,"name":"改名","url":"http://host/b.m3u"}}'
# 只传 url 或 name 之一即可；改 url 会清空该源旧探活结果
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"removeSource","args":{"index":4}}'
# 至少保留一个源，删到仅剩一个时返回 E_BAD_REQUEST "keep at least one source"

# 4.1.4) 设置页信息汇总（一次性读取配对码/Token/EPG/插件配置/频道范围）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"settingsInfo"}'
# => {"ok":true,"bridge":{ip,port,baseUrl,adminUrl,paired,pairCode,token,scope},
#     "epg":{url,label,programmes},"pluginConfigs":{id:url|null},
#     "showingAllChannels":false,"channelCount":50,"totalChannelCount":667}
# 电视设置页「AI 与网页管理」与 admin.html 都基于它展示密钥；重置配对只在电视设置页做（需二次确认 4s 内）

# 4.1.5) 文本输入（系统键盘 / AI 自绘键盘二选一）
# 手动：遥控器聚焦输入框后按 OK/点击，弹出系统输入法（搜狗 TV）；聚焦本身不弹。
# AI：两条路——
#   (a) text 一步写入字段，submit=true 时同时触发提交（搜索/保存）。字段 nodeId 必须当前已注册。
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"text","args":{"nodeId":"vod.searchField","text":"matrix","submit":true}}'
#   (b) aiKeyboard 唤起 AI 专用自绘键盘覆盖层（手动无入口），再逐字符 tap 按键节点：
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"aiKeyboard","args":{"nodeId":"vod.searchField"}}'
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"tap","args":{"nodeId":"vod.key.M"}}'
# ... tap vod.key.A / vod.key.T ... 最后 tap vod.key.search（或 settings.kb.confirm）提交。
# 可输入字段 nodeId：vod.searchField、settings.source.editor、settings.pluginConfigField、settings.epgField
# 自绘键盘节点：vod.key.<大写字符>/space/backspace/clear/search/close；settings.kb.key.<小写>/space/backspace/clear/confirm/cancel
# 未注册的 nodeId 返回 E_ACTION_UNSUPPORTED "no input field registered"。

# 4.2) 影视：跨插件搜索 / 指定插件与线路播放（state.vod 可见 pluginId/itemId/line）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"vodSearch","args":{"keyword":"matrix","page":1}}'
# 返回 items / hits / hasMore；page 递增可翻页
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"playVod","args":{"id":"<itemId>","episode":1,"pluginId":"com.mytv.tvbox","line":2}}'

# 4.3) 内容插件参数（TVBox 配置地址；清空传空串）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"setPluginConfig","args":{"id":"com.mytv.tvbox","config":"http://host/config.json"}}'

# 4.4) 插件市场：验签索引 / 安装 / 回滚（/v1/state.plugins 可见版本）
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"marketIndex","args":{"url":"http://host/index.json"}}'
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' \
  -d '{"action":"marketInstall","args":{"indexUrl":"http://host/index.json","id":"com.mytv.tvbox"}}'
curl -s -X POST http://192.168.1.11:8686/v1/actions -H "Authorization: Bearer <token>" \
  -H 'content-type: application/json' -d '{"action":"rollbackPlugin","args":{"id":"com.mytv.tvbox"}}'

# 5) 读事件（结构化）
curl -s "http://192.168.1.11:8686/v1/events?sinceSeq=0&limit=20" \
  -H "Authorization: Bearer <token>"
# => [{"seq":1,"event":"live.supervisor.transition",...},
#     {"seq":2,"event":"live.channel.select",...}]
```

实现细节：

- 监听 `0.0.0.0:8686`，仅接受私网来源（10/172.16-31/192.168/loopback），否则 403。
- 配对成功后**轮换配对码**；token 持久化在 `shared_prefs/mytv_bridge.xml`（debug 下可用 `run-as` 读取）。
- `key` 动作走 `decorView.dispatchKeyEvent`，2 秒超时；`tap` 命中 `channel.*` 时直接切台，其余按语义节点 `bounds` 注入触摸（任意 Compose 可点击节点，含 AI 自绘键盘按键）。
- 文本输入：手动走系统输入法（`BasicTextField`，聚焦不弹、OK/点击才弹）；AI 走 `text` 一步写入或 `aiKeyboard` 唤起自绘键盘逐字符 tap。自绘键盘对手动遥控器无入口，只能由 Bridge 唤起。
- 所有事件同时写 logcat：`adb logcat -s MYTV_EVENT`（JSON 单行，可直接喂给 AI）。
- 未实现动作返回 `E_ACTION_UNSUPPORTED`（如 `screenshot`、`setConfig`、`installPlugin`）。

## 已知限制（当前）

- 播放器已接 Media3：`state.live.positionMs/bufferedMs/resolution` 来自真实 `ExoLivePlayer` 采样（`resolution` 非空可证明出画）；`playback` 仍由 `SupervisorPhase` 映射，不等于硬解一定出画。
- `state.live.lineId` 为监督器当前线路 id（`<频道id>#<线路序号>`，如 `cctv13#0`），无线路时为 `null`；`state.live.autoHops` 为本轮自动跳台已用次数（上限 3，稳定 10s 或手动选台重置）。
- `live.rate_limit` 事件表示 60s/8 次播放保险触顶，平台层已排程到窗口结束后重试。
- `/v1/stream`（WS）未实现。

