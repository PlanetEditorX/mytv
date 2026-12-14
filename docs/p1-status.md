# P1 状态：直播核心可用

> 日期：2026-12-14 · 设备：192.168.1.11（Android 9 / armeabi-v7a / eth0）· 构建机：192.168.1.190

## 一、能力矩阵

| 能力 | 状态 | 证据 |
|---|---|---|
| M3U / TXT 解析（分组、同名合并、URL 去重） | ✅ | 11 个单测；真机 5 频道 3 分组 |
| 线路评分 / 看门狗 / 回退 / 熔断 / 退避 | ✅ | 26 个单测；真机 8s 检测、12s 恢复 |
| Media3 播放（真实 position / 首帧 / 错误） | ✅ | position 631→2597 递增 |
| 多线路自动换源 | ✅ | 首线路不可达 → 2s 切 line 2/2 → 4s STABLE |
| 换台遮挡 / 错误页 | ✅ | overlay.root/channel/line/phase 生命周期正确 |
| 频道分组 / EPG「正在播出」 | ✅ | group.*、player.epgNow 节点 |
| 远程源导入（AI 驱动） | ✅ | setSource 后频道整体替换并可播 |
| 结构化事件 + 环形缓冲 | ✅ | live.* 事件 + logcat `MYTV_EVENT` |
| 诊断包（zip + sha256 + 脱敏） | ✅ | 3.5KB / 7 文件 |
| AI Bridge（HTTP + MCP） | ✅ | 8 端点 + 6 个 MCP 工具 |
| 断网恢复 | 未做真机验证 | 设备走 eth0，`svc wifi disable` 无效 |

## 二、SLO 实测（真机）

| 指标 | 目标 | 实测 |
|---|---|---|
| 卡死检测（position 停滞） | ≤ 8s | ≈ 8s（pause 造停滞，8s 阈值） |
| 检测到恢复稳定 | ≤ 12s | ≈ 10~12s |
| 单线路不可用换源 | ≤ 10s | 2s 内切到备用线，4s 出画 |
| 无可用线路事件速率 | ≤ 0.1 条/秒 | 20 秒 +2 条（0.1 条/秒） |

## 三、AI 冒烟回归

`tools/ai-smoke`（Node 18+，零依赖）：

```bash
MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> node tools/ai-smoke/run.mjs
```

最近一次结果：**10/10 通过**（state / ui-tree / 播放 STABLE / position 递增 / 看门狗检测 / 自愈 / 事件 / 诊断包）。

## 四、AI Bridge 端点

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/v1/pair` | 配对换 token（配对码在设置页；成功后轮换） |
| GET | `/v1/state` | 全局状态（supervisor / live / route / focused） |
| GET | `/v1/ui/tree` | 语义 UI 树（nav.* / group.* / channel.* / overlay.* / player.* / error.*） |
| GET | `/v1/events?sinceSeq=&limit=` | 结构化事件 |
| GET | `/v1/diagnostics/bundle` | 诊断包 zip |
| POST | `/v1/actions` | key / tap / focus / play / switchLine / pause / resume / setSource / resetSource |

未实现：`/v1/recipes/run`、`/v1/stream`（WS）、`screenshot`、`setConfig`、`installPlugin`。

## 五、已知限制

1. **EPG 是演示数据**（`EpgDemo` 按时钟合成），真实 XMLTV 源在 P2 接入。
2. **内置频道多为占位地址**（CCTV-1 / 湖南卫视指向 example.com），只用于演示错误页与熔断；可播的是「调试」分组下的测试流。
3. **断网恢复未真机验证**：设备有线，需要拔网线或路由侧操作；看门狗网络分支仅有单测覆盖。
4. **无 EPG/源管理 UI**：换源目前只走 AI Bridge 或改 assets。
5. **未接 release 签名**：仅 debug 包可装。

## 六、下一步（P2）

1. QuickJS 运行时 spike（armeabi-v7a 可用性）——插件体系硬门槛。
2. 影视页/插件页骨架 + 插件列表读取（本地 `.tvp`）。
3. EPG 真实源（XMLTV URL）+ 节目单 UI。
4. `/v1/recipes/run` 配方回放，让 AI 能跑完整回归脚本。
