# 性能基线（2026-12-15）

目的：给「要不要把核心换成 Rust」提供数据，同时建立回归基线。

## 一、核心逻辑（JVM，构建机 190 上跑单测采集）

| 指标 | 实测 | 采集方式 |
|---|---|---|
| M3U 解析 10,000 频道 | **90 ms**（约 9 µs/频道） | `:core:playlist:jvmTest --tests "*PerfTest"` |
| 聚合合并 2 源 × 10,000 频道（含分组重建） | **63 ms** | `:core:playlist:jvmTest --tests "*AggregatePerfTest"` |
| `LineSupervisor.onFacts`（每 500ms 一次） | **0.115 µs/op** | `:core:live:jvmTest --tests "*PerfTest"` |
| `LineScorer.score` | **0.030 µs/op** | 同上 |

对照：监督器每 tick 预算 500 ms，实测占用 **0.000023%**。
解析 10k 频道 90ms，属「用户感知不到」的量级。

复跑：

```bash
./gradlew :core:playlist:jvmTest :core:live:jvmTest --tests "*PerfTest" --rerun-tasks -q
```

## 二、插件调用（真机 192.168.1.11）

| 场景 | 耗时 |
|---|---|
| `play`（纯计算 + cache） | 32 ~ 90 ms |
| `search`（一次 HTTP，目标站点 404） | 1,277 ms |
| `getAll`（3 条 URL 并发，含 182KB 二进制） | 1,703 ms |

结论：耗时主导项是**网络**，不是 JS/Kotlin 边界。

## 三、冷启动（真机，3 次）

| 指标 | 结果 |
|---|---|
| `am start -W` TotalTime | 3,809 / 3,791 / 3,815 ms |
| 到 AI Bridge 可响应 | 4,375 / 4,291 / 4,359 ms |

设备是 2018 年级 Android 9 盒子，主要耗时在 Compose 首帧与 Media3/插件初始化。
这部分**与核心语言无关**。

## 四、对「换 Rust」的结论

| 维度 | 数据 | 判断 |
|---|---|---|
| 核心逻辑占 tick 时间 | 0.00002% | Rust 无收益 |
| 解析 10k 频道 | 90ms | 即便提速 3 倍也只省 60ms，且一年跑不了几次 |
| 插件调用 | 网络主导 | Rust 无收益 |
| 冷启动 3.8s | UI/原生初始化主导 | Rust 无收益 |
| 真正瓶颈 | 首帧、网络、UI 渲染 | 优化方向明确，与语言无关 |

**结论：替换核心语言不会带来用户可感知的提升。** 若将来要 Rust，触发条件见 ADR（HarmonyOS 无 JVM 场景 / 插件沙箱硬隔离 / 真机 profile 显示核心占比 >10%），届时按模块替换而非整体重写。

## 五、后续可优化项（比换语言更有效）

1. 冷启动：插件/EPG 初始化改为懒加载，目标 <2.5s 到首帧。
2. 播放：预缓冲下一条候选线路（首包更快）。
3. 插件：`getAll` 并发度按网络自适应（当前固定 4）。
