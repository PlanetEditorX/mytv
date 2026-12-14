# AI 冒烟回归

一条命令跑完「看状态 → 播台 → 造卡顿 → 自愈 → 读事件 → 拉诊断包」，只用 Node 18+（无依赖）。

## 准备 token

```bash
# 1) 设置页读配对码，或读设备 shared_prefs
adb -s 192.168.1.11:5555 shell run-as com.mytv.app \
  cat /data/data/com.mytv.app/shared_prefs/mytv_bridge.xml

# 2) 配对拿 token（配对码每次配对成功后轮换）
curl -s -X POST http://192.168.1.11:8686/v1/pair \
  -H 'content-type: application/json' -d '{"code":"123456"}'
```

## 运行

```bash
MYTV_BRIDGE_URL=http://192.168.1.11:8686 \
MYTV_BRIDGE_TOKEN=<token> \
node run.mjs            # 或 npm run smoke

# 指定频道 / 输出 JSON（便于接 CI 或 AI）
node run.mjs --channel demo-hls --json
```

退出码 `0` 全通过，`1` 有失败项，`2` 缺环境变量。

## 覆盖项

| 检查 | 说明 |
|---|---|
| `/v1/state` 可读且 schemaVersion=1 | 桥本身活着 |
| `/v1/ui/tree` 含 nav.live 与 channel.* | 语义树完整 |
| 播放进入 STABLE | 播放器 + 监督器闭环 |
| position 递增 | 真实播放而非假 STABLE |
| pause 后进入非 STABLE | 看门狗在 15s 内发现卡顿 |
| 自愈回 STABLE | 检测→换线/重载→恢复 ≤25s |
| 事件含 live.watchdog.trigger / live.firstframe | 可观测性到位 |
| 诊断包是 zip | /v1/diagnostics/bundle 可用 |

## 注意

- `pause` 是调试动作（协议里已注册），用来在不拔网线的情况下制造「position 停滞」。
- 设备走有线时无法用 `svc wifi disable` 模拟断网，冒烟用 pause 代替。
- 冒烟结束后建议 `resetSource`，避免把设备留在远程源上。
