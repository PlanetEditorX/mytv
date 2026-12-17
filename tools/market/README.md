# mytv 静态插件市场（market/）

插件市场不依赖任何服务器：签名索引与 `.tvp` 包就是仓库 `main` 分支 `market/` 目录下的静态文件，
客户端从 GitHub 拉取（raw / jsDelivr / Pages 都行）：

```
market/
  index.json                       # 签名索引（generatedAt + plugins[] + signature）
  packages/
    com.mytv.tvbox-0.2.1.tvp
    com.mytv.douban-0.2.0.tvp
    ...
```

索引里的 `download` 是相对索引地址的 `packages/<id>-<version>.tvp`，所以同一个 `index.json` 换任意镜像地址都能用：

| 索引地址 | 说明 |
|---|---|
| `https://raw.githubusercontent.com/PlanetEditorX/mytv/main/market/index.json` | 主地址，push 后即生效 |
| `https://cdn.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/index.json` | 备用镜像（国内更易达；`@main` 有 CDN 缓存，更新可能延迟，可 POST `https://purge.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/` 刷新） |
| `https://planeteditorx.github.io/mytv/market/index.json` | 若在仓库 Pages 设置里启用 main 分支 `/market` 目录 |

TV 上：插件页「索引地址」输入后点「加载索引」（或 AI Bridge
`text {"nodeId":"plugins.market.url","text":"<url>","submit":true}` 一步写入并加载）。
客户端会先用 `trusted-plugins.json` 验 `index.json` 签名，再按 `size + sha256` 下载包，
最后用包内 `manifest.json` 的 `contentHash + Ed25519` 二次验签后安装——任何一步被改都会拒绝。

## 构建工具（`tools/market`，零依赖 Node 18+）

`build.mjs` 对一批已打包的 `.tvp` 做完整服务端校验，然后生成 `index.json` + `packages/`：

- zip 结构（STORE/DEFLATE，拒绝路径穿越、CRC 错误、过大条目）；
- `manifest.json` 规则（`sdk/plugin-spec/manifest.schema.json`：id/版本/apiVersion/capabilities/entry/permissions 等）；
- `contentHash`（除 `manifest.json` 外全部文件按路径排序累加 `name\0sha256\n`）；
- 包内 Ed25519 签名（载荷 `id@version#contentHash`）必须由签名私钥对应公钥签出；
- **签名私钥对应公钥必须在 App 信任根 `apps/android-tv/src/main/assets/trusted-plugins.json` 内**，
  否则拒绝构建（`E_KEY_UNTRUSTED`），避免产出客户端不认的索引；
- 同一 id 只把最高版本写进索引与 `packages/`（与客户端 `MarketIndexCodec.best` 一致）；
- 同 id 同版本且 `contentHash` 未变时沿用已有包字节与索引（重打包只改了 `signedAt`，不会抖动 `sha256`/无意义 diff）；
  内容真变了才会重签并替换；已有索引签名被改坏会重新签；
- 输出目录先写临时目录再原子替换，构建失败不会破坏已有 `market/`。

```bash
# 在仓库根目录，对已打包的 .tvp 目录刷新 market/
node tools/market/build.mjs --key ~/.mytv/plugin-signing.pem --from /path/to/dist --out market

# 测试（6 个用例：签名/最高版本/幂等/信任根/非法包/CLI）
cd tools/market && npm test
```

参数：`--key` 签名私钥 PEM（必填）、`--from` 含 `.tvp` 的目录（必填）、`--out` 输出目录（默认 `market`）、
`--trusted` 信任根文件（默认 App 的 `trusted-plugins.json`）、`--now` 覆盖 `generatedAt`（调试用）。

## 发布流程

构建机 190 上有签名私钥（`/root/.mytv/plugin-signing.pem`）和 `plugin-cli` 依赖，打包 + 出索引在 190 完成：

```bash
# 1) 本地同步代码到 190（AGENTS.md 标准循环第 1 步）

# 2) 190 上：重打包全部插件 + 校验 + 生成签名索引（默认刷新 /root/work/mytv/market）
ssh root@192.168.1.190 'cd /root/work/mytv && bash tools/market/publish.sh'

# 3) 本地拉回 market/ 并提交推送（raw/jsDelivr 立即可用）
ssh root@192.168.1.190 'tar -czf - -C /root/work/mytv market' | tar -xzf - -C D:/mytv
git add market && git commit -m "chore(market): 刷新插件市场索引" && git push origin main
```

- 发新版：先改插件目录 `manifest.json` 的 `version`（同版本重复上传/打包没有意义），再走上面流程；
- 下架/回滚：从 `market/` 移除对应插件（或回退其 `version`）后重新 `build.mjs`，旧版本不在索引里客户端就不会再装到；
- 已安装旧版的设备仍可用「回滚到上一版」（`rollbackPlugin`）切回本机历史版本。
- `publish.sh` 需要 `sdk/plugin-cli/node_modules`（`cd sdk/plugin-cli && npm ci`，190 已装好）。
