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

## 插件市场：GitHub 静态托管（market/）

不依赖独立服务器：仓库 `main` 分支的 `market/` 就是市场本体（`index.json` + `packages/<id>-<version>.tvp`），
客户端直接从 GitHub 拉取。`index.json` 的 `download` 是相对索引地址的 `packages/...`，换镜像无需改索引。

| 索引地址 | 实测（2026-12-17，TV 192.168.1.11） |
|---|---|
| `https://raw.githubusercontent.com/PlanetEditorX/mytv/main/market/index.json` | 插件页加载 → `已加载 5 个插件条目（验签通过）`；主地址，push 后即生效 |
| `https://cdn.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/index.json` | 同一索引加载成功（`marketIndex` 778ms）；备用镜像，`@main` 有 CDN 缓存（刚 push 的文件可能短暂 404/旧版，可用 GET `https://purge.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/...` 刷新，或用 commit 固定 `@<sha>`） |
| `https://planeteditorx.github.io/mytv/market/index.json` | 未启用 Pages（404）；需要时在仓库 Pages 设置启用 main 分支 `/market` 目录 |

构建/发布工具 `tools/market`（零依赖 Node 18+，详见 `tools/market/README.md`）：

- 190 上 `bash tools/market/publish.sh`：`plugin-cli pack` 重打包全部 `plugins/*`（签名私钥 `/root/.mytv/plugin-signing.pem`）→
  `tools/market/build.mjs` 逐包校验 zip / manifest（schema 规则）/ contentHash / Ed25519 签名，并确认签名公钥在 App 信任根
  `apps/android-tv/src/main/assets/trusted-plugins.json` 内（不在则 `E_KEY_UNTRUSTED` 拒绝构建）→ 每个 id 只收录最高版本 →
  生成签名 `index.json` + `packages/`（先写临时目录再原子替换）；
- 同 id 同版本且 `contentHash` 未变时沿用已有包字节与索引（重复 publish 不抖动 `sha256`/`generatedAt`，实测两次 publish 第二次「复用已有索引」）；
- 本地把 `market/` 拉回 `git add market && git commit && git push origin main` 即完成发布；
  下架/回滚 = 移除对应插件（或回退版本号来源）后重建，旧版本不在索引里客户端就不会再装到；
- `.gitignore` 已用 `!market/packages/*.tvp` 放行市场包（其余 `*.tvp` 仍忽略）；
- 测试：`cd tools/market && npm test`（6 个用例：签名索引/最高版本/幂等复用/信任根拒绝/非法包/CLI），CI `plugin-tools` job 已接入。

真机实测（2026-12-17）：
| 场景 | 结果 |
|---|---|
| 插件页输入 raw 索引地址并加载 | `已加载 5 个插件条目（验签通过）`（demodb 0.1.0 / douban 0.2.0 / netcheck 0.1.0 / sample 0.1.0 / tvbox 0.2.1），已装同版本显示「重装」 |
| 卸载 `com.mytv.netcheck` 后市场按钮变「安装」，点击从 raw 下载并安装 | `已安装 com.mytv.netcheck v0.1.0`，`state.plugins` 恢复 `READY / enabled` |
| jsDelivr 镜像索引（UI 与 `marketIndex` 桥接动作） | 5 条，验签通过 |
| 索引地址持久化 | `mytv_plugin_market/indexUrl` 写入 raw 地址，重开页面自动加载 |

## 待办

- 市场 UI 展示/选择历史版本（当前每 id 只收最高版本，降级需靠整包发布或本机 `rollbackPlugin`）
- 发版流程接入市场刷新（如 tag 时由 CI 带签名 secrets 自动更新 `market/`；目前需在 190 手动执行 `publish.sh` 后提交）
