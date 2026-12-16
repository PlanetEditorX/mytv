# 插件安装与验签

内容插件包 `.tvp`（zip）安装流程，已真机跑通。

## 安装链路

```
POST /v1/actions {"action":"installPlugin","args":{"url":"http://<host>/x.tvp"}}
  → 下载到 cacheDir
  → 解包到 cacheDir/plugin-install-*
  → 读 manifest.json
  → contentHash 校验（除 manifest.json 外全部文件，按路径排序累加 "name\0sha256\n" 再 sha256）
  → Ed25519 验签（载荷 "id@version#contentHash"，公钥来自 assets/trusted-plugins.json）
  → 落盘 filesDir/plugins/<id>/<version>/ + 写 mytv-meta.json
```

失败返回：`E_PLUGIN_INVALID_SIG`（hash 不符 / 验签失败）、`E_PLUGIN_FAILED`（缺 manifest/entry）、`E_OFFLINE`（下载失败）。

## 信任根

`apps/android-tv/src/main/assets/trusted-plugins.json`：

```json
{ "keys": ["<Ed25519 公钥原始 32 字节的 base64>"] }
```

- 与 `plugin-cli keygen` 生成的 `plugin-signing.pub.pem` 对应：取 SPKI DER 的**最后 32 字节**再 base64。
- 支持多把公钥（密钥轮换时先加新、后删旧）。

## 实测（192.168.1.11）

| 场景 | 结果 |
|---|---|
| 正常包 com.mytv.sample-0.1.0.tvp | 安装成功，插件页出现 `plugin.com.mytv.sample=示例内容源` |
| 篡改 main.js 后重打包（保留旧签名） | 拒绝：`contentHash mismatch`，declared/actual 都打进错误信息 |
| 篡改 zip 头部字节（内容未变） | 允许安装（符合预期：校验的是内容而不是字节流） |

## 一个平台坑（重要）

**Android 9（API 28）没有 `KeyFactory.getInstance("Ed25519")`**（JCA 的 Ed25519 从 API 33 才有）。
最初用 JCA 验签在真机上恒定失败（表现为 `signature verification failed`），Node 侧验证同一包却通过。

已改用 `net.i2p.crypto:eddsa:0.3.0`（纯 Java，约 100KB）：

```kotlin
val key = EdDSAPublicKey(EdDSAPublicKeySpec(raw32Bytes, EdDSANamedCurveTable.getByName("Ed25519")))
EdDSAEngine(MessageDigest.getInstance("SHA-512")).run {
    initVerify(key); update(payload.toByteArray()); verify(signature)
}
```

## 内置插件源码

| 目录 | 说明 |
|---|---|
| `plugins/tvbox` | 展开 TVBox 配置（单仓/多仓 ≤3 层，跳过 spider/clan://），聚合 CMS 站点的推荐/搜索/详情/选集/播放。配置地址用 `setPluginConfig` 持久化（无需改源码）；0.2.0 起 `episodes.lines` 返回全部 `vod_play_from` 分组，`play` 支持 `line`；0.2.1 起按 CMS `pagecount` 返回 `hasMore` |
| `plugins/douban` | 豆瓣移动端推荐/搜索/详情（`m.douban.com/rexxar/api/v2`）；仅元数据，不提供播放。0.2.0 起搜索走 `/search` 的 `subjects.items`（返回剧/影混合），旧 `/search/movie` 作为兜底 |
| `plugins/demo-catalog` / `sample-content` / `netcheck` | 联调样例与网络探测 |

真机实测（2026-12-15）：tvbox 的 search 118ms、detail 53ms、episodes 39ms、play 38ms（本地 CMS mock）；
douban recommend 749ms / search 704ms / detail 399ms（真实豆瓣，返回 30 条）。

配置可在电视「设置 → 影视与节目单 → TVBox 配置」直接改（`settings.pluginConfigField` 焦点移入不弹键盘，按 OK 弹出系统输入法输入 URL，`settings.config.save` 保存、`settings.config.clear` 清空，`settings.config.status` 提示结果），
也可在网页管理台（影视与节目单）、AI Bridge 用 `setPluginConfig`，或 `text {nodeId:"settings.pluginConfigField",text:"...",submit:true}` 一步写入。

2026-12-16 多线路实测：tvbox 0.2.0 `episodes` 返回 2 条线路；`play line=1` 78ms、`line=2` 38ms。
douban 0.2.0 `/search?q=matrix` 返回 3 条（仅 ASCII 关键词经 AI Bridge 验证；中文经 curl 直连正常）。

## 插件市场 v1（签名索引 + 回滚）

- 生成：`pack` 额外产出 `<id>-<version>.entry.json`（含包 sha256/size/contentHash）；
  `mytv-plugin index <集合目录> --key <私钥> --base <下载前缀> --out <目录>` 汇总所有 `*.entry.json`，
  每个 id 取最高版本，签名后写 `index.json`。
- 索引格式：`{schemaVersion, generatedAt, plugins[], signature}`；签名载荷：
  `mytv-market-v1\n1\n<generatedAt>\n<id>@<version>#<sha256>...`（按 id 排序）。
- 客户端链路：`marketIndex` 验签查看 → `marketInstall` 下载并校验 `size + sha256` → `PluginInstaller`
  再校验包内 `contentHash + Ed25519` → 落盘；旧版本保留在 `<id>/<version>/`。
- 回滚：`rollbackPlugin` 把当前版本时间戳压到上一版本之前，`latestDir/list` 自动选回旧版本。

真机实测（2026-12-15）：
| 场景 | 结果 |
|---|---|
| `marketIndex`（2 条索引） | ok，846 ms |
| 篡改 `generatedAt` 后 `marketIndex` | 拒绝：`E_MARKET_SIG` |
| `marketInstall` tvbox 0.2.0 | ok，230 ms，`state.plugins` 版本变为 0.2.0 |
| `rollbackPlugin` | ok，8 ms，版本回到 0.1.0，插件 search 仍正常（96 ms） |
| 合法签名但 sha256 错误 | 拒绝：`E_MARKET_INTEGRITY` |

## 同版本重装的坑

同版本重复安装会保留多个 `<id>/<version>/` 目录；`list/versions` 按目录 mtime 选最新，mtime 相同可能选中旧目录（表现为「升到 0.2.0 但仍跑 0.1.0」）。
升级插件时先 `uninstallPlugin` 再 `installPlugin`，或提升版本号。

## 插件页 UI（nav.plugins）

- 已装插件卡片：`plugin.<id>`、`plugin.<id>.toggle`（启用/停用）、`plugin.<id>.uninstall`
  （二次确认 4 秒内再点一次）、有历史版本时显示回滚。
- 插件市场面板 `plugins.market`：
  - `plugins.market.url`（系统输入法输入索引地址，持久化到 `mytv_plugin_market/indexUrl`，
    打开页面自动加载）、`plugins.market.load`（手动加载）、`plugins.market.status`（结果/失败原因）；
  - 条目 `plugins.market.item.<id>` + `plugins.market.install.<id>`：按钮文案按版本比较为
    「安装 / 重装 / 升级到 x / 切换为 x」（用 `MarketIndexCodec.compareVersions`，避免把降级写成升级）。

真机实测（2026-12-17）：市场索引 2 条 → `已加载 2 个插件条目（验签通过）`；
索引下载地址 404 时显示 `安装失败：E_OFFLINE HTTP 404`；修正后安装 douban 0.1.0 →
`已安装 com.mytv.douban v0.1.0`，`state.plugins` 版本同步变化。

## 待办

- 插件市场服务端（静态 index.json 已可用；缺审核/签名索引托管）
- 市场 UI 支持回滚入口（当前回滚仍走 `rollbackPlugin` 动作）
