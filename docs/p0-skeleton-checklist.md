# P0 骨架与构建环境说明

> 仓库：`D:\mytv`（本地）/ `root@192.168.1.190:/root/work/mytv`（构建机）
> 远端：https://github.com/PlanetEditorX/mytv.git

## 1. 构建机环境（192.168.1.190，Ubuntu 24.04）

| 组件 | 路径 / 版本 |
|---|---|
| JDK | `/usr/lib/jvm/java-17-openjdk-amd64`（另装 21，构建固定用 17） |
| Android SDK | `/opt/android-sdk`（platforms: android-35 / android-36；build-tools 35.0.0、36.0.0） |
| Gradle | 8.13（wrapper 已入库） |
| Node | 系统自带的 `/usr/bin/node` |
| 源码目录 | `/root/work/mytv` |
| 签名密钥 | `/root/.mytv/mytv-release.jks` + `signing.properties`（600，**不入库**） |

构建命令（190 上）：

```bash
cd /root/work/mytv
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
./gradlew build detekt ktlintCheck
```

首次构建需联网下载依赖；`local.properties` 中 `sdk.dir=/opt/android-sdk`。

## 2. 模块骨架（17 个）

```
core:model core:protocol core:net core:playlist core:live core:epg
core:plugins core:diagnostics core:config
features:live features:vod features:settings features:plugins
platform:player-android  ui:theme  apps:android-tv
```

- `core:model` 为 KMP（`androidTarget` + `jvm`）+ kotlinx.serialization，只有纯数据。
- 依赖方向：`app → feature → core`；`core:protocol` 无 Android 依赖（已验证 `jvmCompileClasspath` 无 android 条目）。
- 各模块显式声明插件与 `namespace`；P0 暂未引入 build-logic convention 插件（待 P0 后再收敛，避免早期脚本耦合）。

## 3. 应用标识

| 项 | 值 |
|---|---|
| 显示名 | 电视直播（`app_name`） |
| `applicationId` | `com.mytv.app` |
| `namespace` | `com.mytv.tv` |
| minSdk / targetSdk / compileSdk | 26 / 35 / 35 |
| 启动入口 | `LAUNCHER` + `LEANBACK_LAUNCHER` |
| 图标 / banner | `res/drawable/ic_launcher.xml`、`res/drawable/tv_banner.xml` |

## 4. 质量基线

- detekt：`config/detekt/detekt.yml`（`buildUponDefaultConfig`，maxLineLength 120，LongMethod 60，CyclomaticComplexMethod 15）。
  - 注意：detekt 配置里**不能出现 `formatting:` 段**，除非显式挂 detekt-formatting 插件。
- ktlint：`org.jlleitschuh.gradle.ktlint`（`.editorconfig` 控制）。
- lint：`./gradlew build` 含 `lintDebug`；TV 应用必须有 `android:banner`，否则 `MissingTvBanner` 报错。
- CI：`.github/workflows/ci.yml`（JDK 17 + `./gradlew build detekt ktlintCheck`）。

## 5. 产物

```
apps/android-tv/build/outputs/apk/debug/android-tv-debug.apk
apps/android-tv/build/outputs/apk/release/android-tv-release-unsigned.apk
```

release 目前未接签名配置；`/root/.mytv/signing.properties` 已就绪，接签名时在 `apps/android-tv/build.gradle.kts` 读取即可（该文件已被 `.gitignore` 排除）。

## 6. 实机

- 目标机：`192.168.1.11:5555`（Android 9，armeabi-v7a）。
- `apps/android-tv` 未设置 abiFilters，允许全 ABI；如需缩小包体再加 `ndk { abiFilters += "armeabi-v7a" }`（注意这样将无法装在高版本 arm64-only 设备上）。
- 190 曾 `adb connect 192.168.1.11:5555` 失败（No route to host），本机 Windows 亦在设备重启后无法连接 5555 —— 需要在电视上重新开启 ADB 调试。

## 7. 待办（P0 剩余）

1. 协议 v0 schema + DTO（见 `docs/protocol-v0-checklist.md`）。
2. plugin spec v0 + Node CLI + sample-content 插件。
3. 设计 token（`design/tokens.json` → `ui:theme`）。
4. Android TV 4 页空壳（直播/影视/插件/设置）+ 焦点环。
5. AI Bridge 契约骨架（`core:diagnostics` + `tools/ai-bridge-mcp`）。
