# AGENTS.md — mytv（电视直播）

本文件给 AI/协作者用：构建、验证、已知坑。**先读它，别重新试探。**

## 1. 基本事实

- 项目：Android TV 电视直播 + 插件化影视；Kotlin Multiplatform core + 原生 Compose(TV) UI。
- 本仓库：`D:\mytv`；远端 `git@github.com:PlanetEditorX/mytv.git`（SSH 免密，可直接 push）。
- 构建机：`root@192.168.1.190`，源码目录 `/root/work/mytv`（**不是共享目录，改完必须同步**）。
- 实机：`192.168.1.11:5555`（Android 9 / armeabi-v7a / **有线 eth0**）。
- 插件市场（无服务器，纯静态）：仓库 `main` 分支 `market/`（`index.json` + `packages/*.tvp`），
  索引地址 `https://raw.githubusercontent.com/PlanetEditorX/mytv/main/market/index.json`（备选 jsDelivr `https://cdn.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/index.json`）。
  构建：190 上 `bash tools/market/publish.sh`（打包+校验+签名索引，私钥 `/root/.mytv/plugin-signing.pem`），
  再把 `market/` 拉回本地 commit+push main；工具与流程见 `tools/market/README.md`。
- 旧项目参考（只抄算法，不抄架构）：`D:\merge_iptv\mytv-node`。

## 2. 标准循环（改完代码必走）

```powershell
# 1) 同步到构建机
tar -czf "$env:TEMP\mytv.tar.gz" -C D:\mytv --exclude=build --exclude=.git --exclude=node_modules --exclude=dist .
scp "$env:TEMP\mytv.tar.gz" root@192.168.1.190:/root/work/mytv.tar.gz

# 2) 构建 + 静态检查（必须全绿）
ssh root@192.168.1.190 'tar -xzf /root/work/mytv.tar.gz -C /root/work/mytv; chmod +x /root/work/mytv/gradlew; cd /root/work/mytv && env JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./gradlew build detekt ktlintCheck --no-daemon'

# 3) 装到实机
ssh root@192.168.1.190 'cd /root/work/mytv && adb -s 192.168.1.11:5555 install -r apps/android-tv/build/outputs/apk/debug/android-tv-debug.apk && adb -s 192.168.1.11:5555 shell am force-stop com.mytv.app && adb -s 192.168.1.11:5555 shell am start -n com.mytv.app/com.mytv.tv.MainActivity'
```

## 3. 用 AI Bridge 验证（推荐，别看屏幕）

设备内 HTTP 服务 `0.0.0.0:8686`，token 在 `shared_prefs/mytv_bridge.xml`：

```bash
adb -s 192.168.1.11:5555 exec-out run-as com.mytv.app cat /data/data/com.mytv.app/shared_prefs/mytv_bridge.xml
```

- 读状态：`GET /v1/state`；语义树：`GET /v1/ui/tree`；事件：`GET /v1/events`；诊断包：`GET /v1/diagnostics/bundle`
- 控制：`POST /v1/actions`，支持 `key/tap/focus/play/switchLine/pause/resume/setSource/installPlugin/runPlugin/playVod/vodSeek/vodPause/setEpg`
- 语义 id：`nav.*` `group.*` `channel.*` `overlay.*` `player.*` `vod.item.*` `vod.episode.*` `vod.playback` `vod.progress` `error.root` `plugin.*`
- MCP 已注册（`mytv`），可直接用 `tv_state / tv_ui_tree / tv_key / tv_tap / tv_logs`，无需手搓 curl
- 冒烟回归：`tools/ai-smoke`（10 项，`node run.mjs`）

## 4. 已知坑（每条都踩过）

1. **别用 PowerShell 的 `Set-Content`/字符串替换改 Kotlin/JS 文件**：会吃掉 `${...}`、加 BOM、把中文写乱码。用编辑工具；确需脚本时必须 `ReadAllText`+`WriteAllText(UTF8Encoding($false))` 并校验。
2. **BOM 会让 detekt 认不出 `@Composable`**（报一堆 FunctionNaming）。
3. ktlint 1.4：`multiline-expression-wrapping` 很吵但**不能在 editorconfig 关掉**（会让 `string-template-indent` 依赖报错、ktlint 直接崩）。按它的要求换行即可。
4. detekt：Composable 函数名要 `ignoreAnnotated: ['Composable']`；UI 文件 `TooManyFunctions.thresholdInFiles=20`；`**/bridge/**`、`**/plugin/**`、`**/ui/pages/**`、`**/vod/**` 有针对性豁免（已配好，别乱加）。
5. **Android 9 没有 JCA Ed25519**（API 33 才有）→ 用 `net.i2p.crypto:eddsa`。
6. **QuickJS（cash 0.9.2）三个硬约束**：`set()` 只支持 String/Int/Boolean；实例有线程亲和（跨线程 evaluate 报 "stack overflow"）；同步 ctx 必须同时去掉 `async`/`await`。
7. 直播/影视**共用同一个 ExoPlayer**：`LiveController.reset()` 只在 `active` 时停播，否则会把影视播放杀掉。
8. 直播重试**必须**尊重 `retryAtMs`、`stop()` 不得回调 facts、重试走 `LineSupervisor.retry()`（保留失败计数），并有「60s 最多 8 次 play」保险——否则会重试风暴把进程打死。
9. 有线设备 `svc wifi disable` 无效；断网测试见 `docs/network-cut-test.md`。
10. 插件 id 不允许连字符（schema 正则）；插件里所有 `ctx.*` 调用必须写 `await`（CLI 的 mock 是 async）。

## 5. 质量与发布

- 任何改动：`build detekt ktlintCheck` 全绿 + 真机 AI Bridge 验证。
- 关键不变量有单测：解析器、评分、看门狗、监督器、VOD 停滞、协议 golden。
- **未经用户确认不得推 tag**；发版：本地全量 → 确认 → push main → tag → CI。

## 6. 文档索引

`docs/` 下：`protocol-v0-checklist.md`、`live-supervisor.md`、`live-sources.md`、`ai-bridge.md`、`plugins.md`、`plugin-runtime.md`、`epg.md`、`vod.md`、`performance-baseline.md`、`network-cut-test.md`、`p1-status.md`、`adr/`。
