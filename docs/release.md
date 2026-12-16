# 发版与签名（release）

## 本地构建 release APK

1. 准备 keystore（一次即可，**不要提交进仓库**）：

```bash
keytool -genkeypair -v -keystore release.jks -alias mytv \
  -keyalg RSA -keysize 2048 -validity 10000
```

2. 在仓库根目录创建 `signing.properties`（已在 `.gitignore`）：

```properties
MYTV_KEYSTORE=/absolute/path/to/release.jks
MYTV_KEYSTORE_PASSWORD=...
MYTV_KEY_ALIAS=mytv
MYTV_KEY_PASSWORD=...
```

也可改用同名环境变量（CI 用这种方式）。**注意**：`signing.properties` 必须是 UTF-8 无 BOM，
带 BOM 时首个键会变成 `\uFEFFMYTV_KEYSTORE`，表现为「构建成功但产出未签名 APK」（`android-tv-release-unsigned.apk`）。

3. 构建：

```bash
./gradlew :apps:android-tv:assembleRelease
# 产物：apps/android-tv/build/outputs/apk/release/android-tv-release.apk
```

签名信息缺失时 `assembleRelease` 仍会成功，但产出未签名 APK（CI 主流程保持可用）。

## CI（`.github/workflows/ci.yml`）

- `android` / `plugin-cli` / `plugin-tools`：每次 push/PR 跑 build + detekt + ktlint + 插件测试。
- `release-apk`：`workflow_dispatch` 或推送 `v*` tag 时触发；需要配置以下仓库 secrets：
  - `MYTV_KEYSTORE_BASE64`：`base64 -w0 release.jks`
  - `MYTV_KEYSTORE_PASSWORD`
  - `MYTV_KEY_ALIAS`
  - `MYTV_KEY_PASSWORD`
  未配置 keystore secret 时只构建未签名 release 包并上传 artifact。

## 发版流程

1. 本地全量 `./gradlew build detekt ktlintCheck`。
2. 真机装机 + AI Bridge 冒烟（`tools/ai-smoke`）。
3. 征得确认后推送 main，再打 tag（`git tag v0.x.y && git push origin v0.x.y`）。
4. CI 的 `release-apk` 产出带签名的 release APK。
