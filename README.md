# mytv / 电视直播

以 Android TV 为第一平台的电视直播应用，影视内容以插件接入。

- 应用显示名：**电视直播**
- `applicationId`：`com.mytv.app`
- 构建：`root@192.168.1.190`（Ubuntu 24.04 / JDK 17 / Android SDK）

## 模块分层

```
apps/android-tv ──► features/* ──► core/*
core:model  core:protocol  core:net  core:playlist  core:live
core:epg    core:plugins   core:diagnostics  core:config
platform/player-android   ui/theme
```

依赖方向：`app → feature → core`；`core:protocol` 不依赖 Android；禁止循环依赖。

## 构建

```bash
./gradlew build detekt ktlintCheck
./gradlew :apps:android-tv:assembleDebug
```

## AI 调试（局域网）

应用启动即在设备上监听 `:8686`，只接受私网来源：

```bash
# 设置页可看到配对码（配对成功后轮换）
curl -s -X POST http://<设备IP>:8686/v1/pair \
  -H 'content-type: application/json' -d '{"code":"<配对码>"}'
curl -s http://<设备IP>:8686/v1/state   -H "Authorization: Bearer <token>"
curl -s http://<设备IP>:8686/v1/ui/tree -H "Authorization: Bearer <token>"
```

- 语义 id：`nav.*` / `group.*` / `channel.*` / `overlay.*` / `player.*` / `error.*`
- 结构化事件同时写 logcat：`adb logcat -s MYTV_EVENT`
- 端到端冒烟：`tools/ai-smoke`（`node run.mjs`，10 项检查）
- MCP 封装：`tools/ai-bridge-mcp`（`tv_state` / `tv_tap` / `tv_logs` / `tv_run_recipe` 等）

详见 `docs/ai-bridge.md`、`docs/p1-status.md`。

## 发版

本地全量验证 → 人工确认 → push main → tag → CI → 核对 Release。
未经确认不得推 tag。
