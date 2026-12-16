# 线路监督器（Line Supervisor）

目标：**任何单条线路卡死都不能让应用一直卡住**。检测不依赖 `onError`，也不依赖 `duration`。

## 状态机

```
IDLE ──start()──► PROBING ──首帧──► STABLE
                     │                 │
                     │ 看门狗          │ 看门狗
                     ▼                 ▼
              SWITCHING / RECOVERING / DEGRADED
                     │
                     └── 无可用线路 ──► ShowError(E_NO_LINE_AVAILABLE)
```

- `PROBING`：已下发 Play，等首帧。
- `STABLE`：拿到首帧/position 前进，记录为「上一好线路」。
- `SWITCHING`：切到下一候选。
- `RECOVERING`：回退到上一好线路，或全部不可用时等待重试。
- `DEGRADED`：连续失败达阈值，降级为「只重载当前线路」。

## 决策输出（纯状态机）

`LineSupervisor` 不直接操作播放器，返回 `SupervisorOutput`：

| decision | 平台层动作 |
|---|---|
| `Play(lineId, attempt)` | 重新 prepare 该线路，显示换台遮挡（台号/台名/线路 x/y） |
| `Reload` | 原地重载当前线路（不换源） |
| `ShowError` | 显示可操作错误页（换源/重试/诊断），带 `errorCode` |
| `None` | 无动作 |

配 `retryAtMs`（退避时间点）与 `reason`（看门狗原因）。

## 关键策略

| 机制 | 规则 |
|---|---|
| 候选评分 | 分辨率 40 + 优先级 20 + 历史成功率 30 + 失败新鲜度 10；熔断线路 −1000 |
| 看门狗优先级 | 断网 > 播放器报错 > 无首帧 > position 停滞(8s) > 帧心跳停滞(8s) > 空缓冲(3s)；帧心跳来自 Media3 `onVideoFrameProcessingOffset`，防「position 按墙钟走但画面定住」 |
| 回退 | 新线路在 90s 窗口内失败 → 回退到上一好线路 |
| 熔断 | 同一线路连续失败 2 次 → 熔断 10 分钟（成功则清零） |
| 退避 | 1.2s → 3s → 6s → 12s |
| 降级 | 连续失败 3 次 → 只重载当前线路，不再跨源 |
| 自愈 | 网络恢复 / 频道切换 / 回前台 → 重新评估并重探 |

## 频道级容错（平台层，2026-12-16）

监督器本身只负责「当前频道内选线/换线」。频道级兜底在 `LiveSession.autoAdvance` + `LiveController.scheduleRetry`：

- 触发：`ShowError`（无可用线路）或 `DEGRADED` 的 `Reload` 决策；先按 `retryAtMs`（最小 1s）退避，到点再动作。
- 动作：预算内且有下一个未失败频道 → 跳到下一个频道（`live.channel.auto_next` 事件，`data.from/hops/limit`）；否则回退 `session.retry()` 在原频道退避重试。
- 上限：单轮 3 次（`MAX_AUTO_CHANNEL_HOPS`）；用户选台/手动换线，或稳定播放 ≥10s（`STABLE_RESET_MS`）重置。
- 防风暴：仍走 `LiveController.allowPlay()` 的 60s/8 次保险与 `retryAtMs`；次数触顶不再静默 `stop`，而是停播并延迟到 60s 窗口结束后再走 `session.retry()`，同时发 `live.rate_limit` 事件（`cause=play_rate_limit`，`data={plays,limit,retryAtMs}`）。
- 当前线路/跳台次数：`/v1/state.live.lineId` 为监督器当前线路 id，`/v1/state.live.autoHops` 为当前预算消耗（与本轮 `live.channel.auto_next` 次数一致）。

## 事件（P1 接入时发）

`live.line.probe.result`、`live.firstframe`、`live.watchdog.trigger`（带 `cause`）、
`live.line.switch.begin/success/fail`、`live.circuit.open/close`、`live.supervisor.transition`、`live.error`、`live.channel.auto_next`、`live.rate_limit`；
`live.watchdog.trigger` 的 `cause` 新增 `frame_stalled`（帧心跳超时，events schema 已同步）。

## 测试

`core:live` 全部假时钟，无真实等待：

- `LineScorerTest`：分辨率/优先级/成功率/新鲜度/熔断/排序（7）
- `WatchdogTest`：position 停滞、无首帧、播放器错误、断网、空缓冲、暂停不误判、帧心跳停滞（position 仍前进）、帧新鲜不误判、无帧回调/暂停恢复不误判（10）
- `LineSupervisorTest`：选线、首帧转 STABLE、停滞换线、快速失败回退、连续失败熔断、全部熔断报错、降级重载、断网换线、网络恢复重探、手动换线、未知线路拒绝、reset（12）
- `LiveSessionTest`：会话状态/换线/事件（10）+ 自动跳台（6：下一频道+事件、3 次上限、稳定 10s 重置、用户选台重置、跳过本轮已失败频道、单频道返回 null）+ 当前线路 id / 限流事件（1）
