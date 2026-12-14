# 协议 v0 定稿单（P0-2）

> 用途：mytv 核心 ↔ 客户端 ↔ AI 的唯一契约来源。定稿日期 2026-12-14。
> 状态：已评审通过，可直接落成 schema / DTO。后续变更必须升 `schemaVersion`。

## 1. 总原则（5 条，不可破）

1. 所有 DTO 带 `schemaVersion: 1`；JSON Schema 一律 `additionalProperties: false`。
2. 时间用 epoch 毫秒 `Long`（`ts`、`sinceMs`、`untilMs`），时长用 `durationMs`。
3. UI 树为**扁平数组 + `parentId`/`index`**，不使用嵌套 `children`；单次上限 1500 节点，超限置 `truncated: true`。
4. 事件为**单一信封 + 命名空间式事件名**（`live.line.switch.fail`）；新增事件不得改信封。
5. Client ↔ Core 与 AI Bridge **共用同一批 DTO**；in-process 直调，远程走 JSON-RPC 2.0 / REST。

## 2. 拍板结论

| # | 议题 | 结论 |
|---|---|---|
| 1 | UI 树结构 | 扁平数组（见原则 3） |
| 2 | `state.live.bitrateKbps` | 保留为可空 `int?`；拿不到填 `null`，禁止造假值 |
| 3 | 错误页表达 | `role: "ERROR_PAGE"` + `state.errorCode` / `state.errorMessage` |
| 4 | 事件环形缓冲 | 10 分钟 / 5000 条，先到者生效；`data` 值仅 `string\|number\|boolean` |
| 5 | 截图能力 | P0 不提供 `screenshot`，调用返回 `E_ACTION_UNSUPPORTED`；P1 再开并定义脱敏 |
| 6 | plugin-cli 语言 | **Node + TypeScript**（`sdk/plugin-cli`，npm 包 `@mytv/plugin-cli`） |

## 3. Schema 文件清单（`core/protocol/schema/`）

| 文件 | 必填字段 | 枚举 / 约束 |
|---|---|---|
| `state.schema.json` | `schemaVersion, ts, revision, app, device, route, network, supervisor` | `live/vod/errorCode/errorMessage` 可空 |
| `ui-tree.schema.json` | `schemaVersion, ts, revision, rootId, nodes[]` | 节点必填 `id,parentId,index,role,bounds,focusable,focused,enabled` |
| `actions.schema.json` | 请求 `id?,action,args?,timeoutMs?`；响应 `id,ok,tookMs,stateRevision,error?` | 13 个 action，`args` 用 `oneOf` 分支 |
| `events.schema.json` | 信封 12 字段 | `event` 匹配 `^[a-z]+\.[a-z0-9.]+$`；`cause` 5 值 |
| `diagnostics.schema.json` | `manifest{ts,app,device,buildId,files[]}` | 包内固定 7 类文件 |
| `plugins.schema.json` | `$ref` 到 `sdk/plugin-spec/manifest.schema.json` | **禁止复制定义** |
| `live-supervisor-events.schema.json` | supervisor 状态 + `live.*` 事件 | 状态机 7 态 |
| `../openapi.yaml` | 7 端点 | Bearer + `X-Readonly` + 错误模型 |

要求：每份 schema 必须有 `$id`、`title`、`description`；枚举大小写敏感，与 Kotlin `@SerialName` 逐字一致。

### 3.1 `role` 枚举（18）

`PAGE, NAV_RAIL, NAV_ITEM, LIST, LIST_ITEM, BUTTON, TEXT, IMAGE, PLAYER, SEARCH_FIELD, TOGGLE, PROGRESS, DIALOG, SHEET, ERROR_PAGE, TOAST, KEYBOARD, UNKNOWN`

### 3.2 `action` 枚举（13）

`navigate, key, tap, focus, scroll, text, play, switchLine, setConfig, installPlugin, runRecipe, waitFor, screenshot(仅返回 unsupported)`

### 3.3 supervisor 状态（7）

`IDLE, PROBING, WARMING, STABLE, DEGRADED, SWITCHING, RECOVERING`（线路级熔断见 `blacklisted[]`）

### 3.4 事件命名空间

`app.*`、`nav.*`、`focus.change`、`live.*`、`plugin.*`、`config.change`、`net.*`

`live.*` 必做：`live.channel.select`、`live.line.probe.start`、`live.line.probe.result`、`live.firstframe`、`live.buffer.stall`、`live.watchdog.trigger`、`live.line.switch.begin`、`live.line.switch.success`、`live.line.switch.fail`、`live.circuit.open`、`live.circuit.close`、`live.supervisor.transition`、`live.error`

### 3.5 看门狗 `cause` 枚举（5）

`position_stalled`、`no_first_frame`、`player_error`、`network_lost`、`buffer_empty`

## 4. 错误码（`ErrorCodes`）

| 码 | 含义 |
|---|---|
| `E_TIMEOUT` | 操作超时 |
| `E_NO_LINE_AVAILABLE` | 无可用线路（必须给可操作错误页） |
| `E_PLAYER_ERROR` | 播放器报错 |
| `E_OFFLINE` | 无网络 |
| `E_PLUGIN_FAILED` | 插件执行失败 |
| `E_PLUGIN_INVALID_SIG` | 插件验签失败 |
| `E_ACTION_UNSUPPORTED` | 节点/能力不支持 |
| `E_BUSY` | 状态机忙 |
| `E_UNAUTHORIZED` | 未配对 / token 无效 |
| `E_READONLY` | 只读模式下禁止写操作 |

## 5. Kotlin DTO 清单（`core/protocol/src/commonMain/kotlin/com/mytv/core/protocol/`）

```
JsonRpc.kt            RpcRequest / RpcResponse / RpcError(code,message,data?)
ProtocolVersion.kt    object ProtocolVersion { const val CURRENT = 1 }
StateDto.kt           AppStateDto AppInfoDto DeviceInfoDto ScreenDto RouteDto NetworkDto
                      LiveStateDto VodStateDto SupervisorDto WatchdogDto BlacklistEntryDto
UiTreeDto.kt          UiTreeDto UiNodeDto BoundsDto ScrollDto UiRole
ActionDto.kt          ActionRequestDto ActionResponseDto ActionName + 各 args 数据类
EventDto.kt           EventDto EventLevel WatchdogCause
DiagnosticsDto.kt     DiagnosticsManifestDto BundleFileDto
PluginDto.kt          PluginSummaryDto（manifest 复用 core:model.PluginManifest）
ErrorCode.kt          object ErrorCodes
```

序列化统一配置：`encodeDefaults = true`、`ignoreUnknownKeys = false`、枚举全部 `@SerialName` 显式声明字符串值。

## 6. 测试（`core/protocol/src/commonTest/`）

1. `SchemaRoundTripTest` — 每个 DTO 序列化/反序列化相等。
2. `GoldenJsonTest` — `resources/golden/<name>.json` 与序列化输出比对（不比较字段顺序）。
3. `SchemaExampleValidationTest` — golden JSON 对 schema 校验，可抓出字段漂移。
4. `ErrorCodeTest` — `ErrorCodes` 与 `actions.schema.json` 枚举一致。

## 7. 执行顺序

1. 写 `state.schema.json`、`ui-tree.schema.json`。
2. 写其余 5 份 schema + `openapi.yaml`。
3. 写 DTO 与 `ErrorCodes` → `./gradlew :core:protocol:build`。
4. 写 golden + 4 个测试 → `./gradlew :core:protocol:allTests`。
5. CI 增 schema 校验步骤（ajv-cli 或 Kotlin 内置校验器）。

## 8. 验收（DoD）

- 8 份文件齐全，`$id`/`title`/`description` 完整。
- `:core:protocol:build` 与 `allTests` 全绿。
- `:core:protocol` 依赖图**不含 Android 依赖**。
- 每个 action / 每个事件 / 每个错误码都有对应约束，无「空 args」或「任意对象」。

## 9. 遗留待观察（不阻塞 P0）

- 1500 节点上限、10 分钟/5000 条缓冲：首批实机数据后校准。
- `bitrateKbps` 若播放器长期拿不到，改由 HLS 主列表 `BANDWIDTH` 推算。
- `screenshot`（P1）：需同时定义脱敏策略（不截封面与用户内容）。
