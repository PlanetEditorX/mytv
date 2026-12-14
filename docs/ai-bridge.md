# AI Bridge

核心内置的远程控制与排障接口。默认只监听局域网，需要配对码；支持只读模式；所有动作留审计。

## 端点（v1）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/v1/pair` | 配对换取 token（scope: readonly / control） |
| GET | `/v1/state` | 全局状态快照 |
| GET | `/v1/ui/tree?depth=visible\|full` | 语义 UI 树 |
| POST | `/v1/actions` | 执行动作（key/tap/navigate/scroll/text/play/switchLine/setConfig/installPlugin/runRecipe/waitFor） |
| GET | `/v1/events?sinceSeq=&limit=` | 结构化事件轮询 |
| GET | `/v1/diagnostics/bundle` | 诊断包 zip（manifest/state/ui-tree/events/timeline/config/network） |
| POST | `/v1/recipes/run` | 回放测试配方 |
| GET | `/v1/stream` | WebSocket 实时流（日志/状态/事件） |

契约定义：

- `core/protocol/openapi.yaml`（HTTP 语义）
- `core/protocol/schema/*.json`（消息体）
- `core/diagnostics/.../AiBridgeContract.kt`（Kotlin 侧路由常量与配对类型）

## 安全默认值

- 仅局域网绑定；公网默认关闭。
- 首次需配对码（设备端展示 6 位码），换取 token 后所有请求带 `Authorization: Bearer <token>`。
- `X-Readonly: 1` 或 token scope=readonly 时，`setConfig` / `installPlugin` 返回 `E_READONLY`。
- 所有动作写审计事件（`audit.action`），不记录 token 与配对码。

## 语义与可观测性

- UI 树节点 id 是稳定语义 id（`nav.live`、`page.live`、`channel.12`），AI 靠它定位，不靠坐标。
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
| MCP 工具壳 | ✅ P0（未配置时返回 not_implemented） |
| HTTP 服务本体、配对、鉴权、审计 | P1 |
| 诊断包打包与脱敏 | P1 |
| 配方引擎 | P2 |
