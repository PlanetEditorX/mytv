# P1 状态：直播核心可用

> 日期：2026-12-15 · 设备：192.168.1.11（Android 9 / armeabi-v7a / eth0）· 构建机：192.168.1.190

## 一、能力矩阵

| 能力 | 状态 | 证据 |
|---|---|---|
| M3U / TXT 解析（分组、同名合并、URL 去重） | ✅ | 11 个单测；真机 5 频道 3 分组 |
| 线路评分 / 看门狗 / 回退 / 熔断 / 退避 | ✅ | 27 个单测；真机 4.3s 停滞检测、2.4s 恢复 |
| Media3 播放（真实 position / 首帧 / 错误） | ✅ | position 631→2597 递增 |
| 多线路自动换源 | ✅ | 首线路不可达 → 2s 切 line 2/2 → 4s STABLE |
| 换台遮挡 / 错误页 | ✅ | overlay.root/channel/line/phase 生命周期正确 |
| 频道分组 / EPG「正在播出」 | ✅ | group.*、player.epgNow 节点 |
| 节目单页（nav.epg） | ✅ | 频道列表 + 当天/前后一天节目、点击切台、手动/30min 自动刷新、真实 EPG 缺失频道演示兜底 |
| 远程源导入（AI 驱动） | ✅ | setSource 后频道整体替换并可播 |
| 在线内置源（4 个清单 + 镜像/缓存/快照回退） | ✅ | `docs/live-sources.md`；跨源频道名归一、4K 线路合并 |
| 结构化事件 + 环形缓冲 | ✅ | live.* 事件 + logcat `MYTV_EVENT` |
| 诊断包（zip + sha256 + 脱敏） | ✅ | 3.5KB / 7 文件 |
| AI Bridge（HTTP + MCP + 管理网页） | ✅ | 9 端点 + 管理页 `/admin` |
| 断流恢复（保留控制通道） | ✅ | stream-cut：4.3s 检测 / 2.4s 恢复 / 0.05 事件/秒 |
| 长时间 soak（2h） | ✅ | 2026-12-17：717/717 采样 STABLE、stableRatio 1.0、0 fetch 失败、0 position 回退、12 事件、1 次 watchdog |

## 二、SLO 实测（真机）

| 指标 | 目标 | 实测 |
|---|---|---|
| 卡死检测（position 停滞） | ≤ 8s | 4.3s（8s 低延迟源，缓冲 8s） |
| 检测到恢复稳定 | ≤ 12s | 2.4s（断流解除后） |
| 单线路不可用换源 | ≤ 10s | 2s 内切到备用线，4s 出画 |
| 无可用线路事件速率 | ≤ 0.1 条/秒 | 0.05 条/秒（3 条 / 60s 窗口） |
| 单线路断流后熔断恢复 | 不应 10 分钟不可用 | 已修：熔断期 `retry()` 会探活；成功后清除熔断 |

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

1. **EPG 依赖外部源**：远程 XMLTV（`setEpg`）优先，缓存离线可用；未覆盖的频道仍用 `EpgDemo` 占位兜底。
2. **内置频道可用性取决于在线清单**：启动时拉取 4 个公开 IPTV 清单，源失效会自动回退镜像/缓存/快照，但不能保证每个台都有可用线路。
3. **节目单只支持昨天/今天/明天**，更远日期需要后续扩展。
4. **2h soak 已通过（2026-12-17）**：`tools/soak/run.mjs --minutes 120 --channel CCTV13` → 717/717 STABLE，
   中途真实源自动 hop 一次（CCTV13→CGTN，1 次 watchdog），全程 Bridge 可达、无 position 回退。
5. **release 签名已接入但未配置正式 keystore**：`signing.properties` / CI secrets 就绪后即可产出签名包（见 `docs/release.md`）。

## 六、工具

```bash
# 稳定性 soak（默认 120 分钟）
node tools/soak/run.mjs --minutes 120 --interval 10 --channel demo-hls

# 直播源断流 SLO（保留控制通道，需在能执行 adb 的机器上）
node tools/soak/stream-cut.mjs --serial 192.168.1.11:5555 \
  --channel 直播测试 --block-host 192.168.1.190 --block-port 18082 --cut-seconds 12

# 整网断网（ifconfig eth0 down/up，需 root，会同时失去 adb）
node tools/soak/network-cut.mjs --serial 192.168.1.11:5555 --cut-seconds 8
```

## 七、下一步（P2）

1. QuickJS 运行时 spike（armeabi-v7a 可用性）——插件体系硬门槛。
2. 影视页/插件页骨架 + 插件列表读取（本地 `.tvp`）。
3. EPG 真实源（XMLTV URL）+ 节目单 UI。
4. `/v1/recipes/run` 配方回放，让 AI 能跑完整回归脚本。
