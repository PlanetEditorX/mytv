# 内置 Node 聚合服务（内置直播源）

mytv 内置 [akiralereal/iptv](https://github.com/akiralereal/iptv) 聚合服务：App 启动即拉起
`:node` 进程，把多路公开直播源抓取/归一/合并后，由本机
`http://127.0.0.1:<port>/interface.m3u` 输出；`SourceRepository` 优先读取该地址，失败再回退
原有 4 个在线内置源。

## 组成

| 目录 | 说明 |
|---|---|
| `node-service/` | Android library：JNI 启动 Node、前台服务、端口仲裁、源码解包、状态落盘 |
| `third_party/nodejs-mobile/` | 预编译 Node 18.20.4 运行时（MIT），按 ABI 放置 `libnode.so` |
| `third_party/iptv-project/` | akiralereal/iptv v5.14.0 源码与 node_modules（**GPL-3.0**） |
| `scripts/fetch-deps.sh`、`scripts/sync-upstream.sh` | 下载/同步上述依赖并打 Android 兼容补丁 |
| `patches/bootstrap.mjs` | Node 入口：Intl/TextDecoder 垫片、抓源进度落盘 |

`third_party/` 已加入 `.gitignore`（约 190MB），首次构建前在仓库根执行：

```bash
bash scripts/fetch-deps.sh --tag v5.14.0
```

## 运行时链路

1. `MainActivity.bootstrapNodeService()`：`NodeRuntime.attach` → `NodePort.resolve`（默认 1905，
   占用时向 1935 扫描）→ 启动 `NodeServerService`（`:node` 进程，前台服务）。
2. 首次启动把 `assets/nodejs-project.zip` 解包到 `filesDir/node-project`；数据在 `filesDir/iptv-data`。
3. 服务就绪后写 `iptv-data/node-runtime.txt` 与 `node-progress.txt`；主进程轮询：
   `state=RUNNING` + `interface.txt` 存在 + `/interface.m3u` 返回 200 → 重载频道。
4. `SourceRepository.loadStartup()` 先试 `http://127.0.0.1:<port>/interface.m3u`，成功即用
   （真机实测 68 个默认频道 / 837 全部频道），失败回退在线内置源。

## 状态与排障

- 端口：`files/iptv-data/node-port.txt`；运行快照：`files/iptv-data/node-runtime.txt`；
  抓源阶段：`files/iptv-data/node-progress.txt`（build → ready，首轮约 2–3 分钟）。
- 日志 tag：`Node*`、`IPTV-Node`；Node 崩溃会指数退避重启（最长 60s）。- `interface.m3u` 未生成时接口返回「获取失败」，属正常构建中状态。
- 首轮构建完成后 `interface.txt` 出现即视为可订阅；`hasPlaylist` 以它为准。

## 热更新（不重装 APK）

- 打包：构建机上 `bash tools/node-project/publish.sh` → `market/node-project-<tag>.zip`（排除 node_modules）
  + `market/node-project.json`（tag/version/depsHash/sha256/size/url），提交到 main。
- App：启动且服务就绪后 `NodeUpdater.autoUpdate()` 每天检查一次；`autoUpdate(force=true)` 可手动触发
  （AI Bridge 动作 `nodeUpdate`）。
- 流程：下载 zip → 校验 sha256/size → 解包到 staging → 依赖签名（`dependencies`+`optionalDependencies`）
  必须与已装一致 → 覆盖 `filesDir/node-project`（保留 node_modules/tmp）→ 重启 `:node` → 重新等就绪并重载频道。
- 依赖变化（`depsHash` 不同）时拒绝热更，提示需重装 APK（设备没有 npm）。
- 更新包里的 JS 已带 Android 兼容补丁（`\p{...}` 改写、`bootstrap.mjs`），无需设备端再打补丁。

## 安装包与许可证

- APK 增加约 90MB（armeabi-v7a `libnode.so` 58MB + 聚合项目 32MB）；`jniLibs.useLegacyPackaging = true`。
- **iptv-project 为 GPL-3.0**：随 APK 分发后，mytv 整体分发需遵循 GPLv3；升级/替换聚合项目时保留其 LICENSE。
- nodejs-mobile 为 MIT。
