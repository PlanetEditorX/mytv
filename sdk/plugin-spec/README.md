# mytv 插件规范 v1

内容插件 = 一个 zip 包（后缀 `.tvp`），内含 `manifest.json`、`main.js`、可选 `assets/`。

## 目录结构

```
com.mytv.sample-0.1.0.tvp
├─ manifest.json
├─ main.js          # ESM，固定入口名
└─ assets/          # 可选：图标、示例数据
```

## manifest.json

见 `manifest.schema.json`（字段定义）与 `permissions.schema.json`（权限）。

```json
{
  "id": "com.mytv.sample",
  "name": "示例内容源",
  "version": "0.1.0",
  "apiVersion": "1",
  "type": "content",
  "capabilities": ["search", "detail", "episodes", "play"],
  "entry": "main.js",
  "permissions": { "network": ["example.com"], "cache": true }
}
```

约束：

- `id` 必须全局唯一，反向域名式，小写。
- `version` 语义化 `x.y.z`。
- `apiVersion` 当前只能是 `"1"`。
- `capabilities` 决定核心会调用哪些函数，未声明的函数不会被调用。
- `permissions.network` 之外的域名请求一律被核心拒绝并记 `plugin.invoke.fail` 事件。
- `signature` / `contentHash` / `signedAt` 由 `plugin-cli pack` 写入，作者不要手填。

## main.js

按 `capabilities` 导出函数，签名见 `api.d.ts`：

```js
export async function search(ctx, { keyword, page }) {
  const res = await ctx.http.get(`https://example.com/search?q=${encodeURIComponent(keyword)}&p=${page}`);
  const data = await res.json();
  return { items: data.list.map((x) => ({ id: String(x.id), title: x.name })), hasMore: data.hasMore };
}

export async function play(ctx, { id, episode }) {
  return { url: `https://example.com/play/${id}.m3u8` };
}
```

禁止事项：`fs`/`process`/`require`/`eval`、动态 `import()`、`child_process`、任何原生桥。沙箱不提供这些能力，调用即失败。

## 版本与回滚

- 包升级：核心校验 `contentHash` 与 `signature` → 原子落盘 → 下次启动加载；保留上一版本。
- 单个插件失败只标记该插件 `FAILED`，不影响主功能。

## CLI

```bash
mytv-plugin new com.mytv.demo --dir ./plugins/demo
mytv-plugin test ./plugins/demo
mytv-plugin pack ./plugins/demo --key ~/.mytv/plugin-signing.pem
```

- `new`：脚手架（manifest + main.js + 类型声明 + fixtures）
- `test`：schema 校验 + 在 mock core 上跑全部 capability
- `pack`：校验 → 计算 contentHash → Ed25519 签名 → 产出 `.tvp`

签名密钥生成：

```bash
node -e "const {generateKeyPairSync}=require('node:crypto');const fs=require('node:fs');const {privateKey,publicKey}=generateKeyPairSync('ed25519');fs.writeFileSync(process.env.HOME+'/.mytv/plugin-signing.pem',privateKey.export({type:'pkcs8',format:'pem'}));fs.writeFileSync(process.env.HOME+'/.mytv/plugin-signing.pub.pem',publicKey.export({type:'spki',format:'pem'}));"
```

## 兼容性

| 项目 | 要求 |
|---|---|
| apiVersion | 1 |
| 宿主应用 | ≥ `minAppVersion` |
| JS 运行时 | QuickJS（P3 落地），ES2020 语法子集 |
