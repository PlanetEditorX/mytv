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

## 待办

- 插件启停/卸载 UI（`PluginHost.setEnabled/uninstall` 已具备，页面未接）
- 插件调用（把 `main.js` 跑在 QuickJS 上，需要 Promise 泵 + 宿主 HTTP 回调）
- 插件市场/索引（签名 `index.json` + 回滚位）
