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

## 影视（VOD）对应验证

VOD 没有换源概念，期望行为是**原位重载**：

1. `playVod` 起播 → 断流
2. ≤ 8s：`VodStallDetector` 命中（日志/事件以 `vod` 模块记录，P4 接入事件）
3. 30s 冷却内最多重载 3 次，之后停止重试并保留进度
4. 恢复网络后手动 `vodSeek` 到原位置即可继续

## 自动化建议（P4）

把上述步骤写成 `tools/ai-smoke/network-cut.mjs`：起播 → 触发断流（调用可编程交换机/路由 API）→ 轮询 state 断言 SLO → 恢复 → 输出报告。
