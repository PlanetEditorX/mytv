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

## 发版

本地全量验证 → 人工确认 → push main → tag → CI → 核对 Release。
未经确认不得推 tag。
