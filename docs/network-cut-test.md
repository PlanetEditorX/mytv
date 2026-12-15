# 断网/断流恢复测试指引

目标：验证「直播卡死或断网时，10 秒内恢复或给出可操作错误页」这条质量底线。

## 为什么不能直接 `svc wifi disable`

当前测试机（192.168.1.11，Android 9 盒子）走 **有线 eth0**，`svc wifi disable` 对它无效；
adb 也走同一条网络，断网会同时断掉控制通道。

## 方法 A：物理拔网线（最真实）

1. 用 AI Bridge 起播：`POST /v1/actions {"action":"play","args":{"channelId":"demo-hls"}}`
2. 记录基线：`GET /v1/state` 应 `supervisor.state=STABLE`
3. **拔掉网线**，秒表开始
4. 观察（可在另一台机器持续轮询）：
   - ≤ 8s：`live.watchdog.trigger`（cause = `network_lost` 或 `position_stalled`）
   - ≤ 12s：状态机进入 `RECOVERING`，`state.errorCode` 可能为 `E_NO_LINE_AVAILABLE`
5. 插回网线，调用 `POST /v1/actions {"action":"switchLine","args":{}}` 或等待退避重试
6. 期望：重新 `STABLE`，事件里有 `live.line.switch.begin` → `live.firstframe`

## 方法 B：有 root 的设备直接关网卡

```bash
adb -s 192.168.1.11:5555 shell "su -c 'ifconfig eth0 down'"
sleep 10
adb -s 192.168.1.11:5555 shell "su -c 'ifconfig eth0 up'"
```

需要 root；没有 root 时只能用方法 A。

## 方法 C：路由侧断流（需要可控路由）

如果设备流量经过某台可控 Linux 路由：

```bash
# 丢包 100%（模拟断流，不断连接）
tc qdisc add dev br-lan root netem loss 100%
# 或按目标端口限速
tc qdisc add dev br-lan root netem rate 1kbit
# 恢复
tc qdisc del dev br-lan root
```

这是最接近「线路卡死」的模拟，能同时验证看门狗的 `position_stalled` 分支。

## 判定标准（不可放宽）

| 指标 | 目标 | 观察点 |
|---|---|---|
| 检测时延 | ≤ 8s | `live.watchdog.trigger` 的 ts 与断网时刻之差 |
| 端到端恢复 | ≤ 12s | 再次出现 `live.firstframe` |
| 事件速率 | ≤ 0.1 条/秒 | 不可出现重试风暴（历史 bug，见 ADR/记忆） |
| 进程存活 | 必须 | `adb shell pidof com.mytv.app` 有值 |
| 用户可见 | 有遮挡/错误页 | `overlay.*` 或 `error.root` 节点存在 |

## 自动化（已实现）

| 工具 | 用途 | 前置条件 |
|---|---|---|
| `tools/soak/stream-cut.mjs` | 只阻断「直播源 host:port」，保留 adb/Bridge 控制通道，可全程轮询；推荐 | 设备 root；低延迟源（缓冲 <10s） |
| `tools/soak/network-cut.mjs` | `ifconfig eth0 down/up` 整网断开 | 设备 root；断电期间失去 adb，靠恢复后读事件 |

```bash
# 直播源断流（12s），实测：检测 4.3s（从 stall 起算）/ 恢复 2.4s / 0.05 事件每秒
MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> \
  node tools/soak/stream-cut.mjs --serial 192.168.1.11:5555 \
  --channel 直播测试 --block-host 192.168.1.190 --block-port 18082 --cut-seconds 12
```

判定口径：
- 检测时延：低延迟源按 `watchdog.trigger.ts - (cutStart + bufferedMs)`；缓冲≈0 时按 `trigger.ts - cutStart`。
- 恢复时延：`firstframe.ts - (cutStart + cutSeconds)`（即断流解除后到出画）。
- 事件速率：窗口内 `live.error + live.line.switch.begin + live.watchdog.trigger` 条数 / max(60s, 窗口)。

2026-12-15 真机结果（低延迟 HLS，缓冲 8s，cut 12s）：检测 **4.3s**、恢复 **2.4s**、事件速率 **0.05/s**、进程存活、单线路断流后能自愈。

## 影视（VOD）对应验证

VOD 没有换源概念，期望行为是**原位重载**：

1. `playVod` 起播 → 断流
2. ≤ 8s：`VodStallDetector` 命中（日志/事件以 `vod` 模块记录，P4 接入事件）
3. 30s 冷却内最多重载 3 次，之后停止重试并保留进度
4. 恢复网络后手动 `vodSeek` 到原位置即可继续

## 自动化建议（已落地）

见上方「自动化（已实现）」。剩余：把 `stream-cut` 接入 CI（需要可 root 的测试机与可控源），以及 2h soak 定时任务。
