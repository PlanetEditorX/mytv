# ADR 0004：插件 JS 运行时与 CLI 技术选型

- 状态：接受（运行时部分待 spike 验证）
- 日期：2026-12-14

## 背景

内容插件（search/detail/episodes/play/recommend）需要在 Android TV、桌面、未来的 iOS/HarmonyOS 上复用同一份逻辑。候选运行时：QuickJS、J2V8、LuaJ、自研受限 DSL。

同时需要一个作者工具，负责脚手架、本地验证与打包签名。

## 决策

1. **插件语言固定为 JavaScript（ES2020 子集，ESM 入口 `main.js`）**，协议见 `sdk/plugin-spec/api.d.ts`。
2. **目标运行时为 QuickJS**（可嵌入、体积小、无 JIT）。P0 只定协议与工具链，不接 Android 运行时。
3. **CLI 用 Node 原生 ESM JavaScript，零构建步骤**，唯一运行依赖 `ajv`（schema 校验）。
   - 原因：构建机 190 为 Node 18.19，不支持原生 TS type-stripping；引入 tsc/esbuild 会让作者多一步构建，收益不足。
   - 代价：CLI 源码无静态类型；用 `api.d.ts` 保障**插件作者**的类型体验，CLI 自身的正确性由 `test` 命令的端到端用例兜住。
4. **打包签名用 Ed25519**：`contentHash = sha256(排序后的 文件路径+内容摘要)`（不含 `manifest.json`），签名载荷为 `id@version#contentHash`，签名写入 `manifest.signature`（`ed25519:<base64>`）。
5. **`plugin-cli test` 的模块加载**：插件入口是 `.js` 且插件目录无 `package.json`，Node 会按 CJS 解析；CLI 将其复制为临时 `.mjs` 再动态导入。因此 P0 约定插件为**单文件入口**，不支持相对 import；若后续需要多文件，改为「CLI 内置打包（esbuild）后再测」。

## 后果

- 作者可在没有 JDK/Android SDK 的机器上开发与自测插件。
- 核心侧只需实现：解包 `.tvp` → 校验 `contentHash` → 验签 → 加载 `main.js`。
- 沙箱能力边界已收敛为 `ctx.http / ctx.cache / ctx.log / ctx.i18n / ctx.now`。

## 待办 spike（P3 前必须完成，否则更换方案）

验证 QuickJS 在目标实机（Android 9 / armeabi-v7a）可用：

1. 候选库可获取性：`app.cash.quickjs:quickjs-android`（JVM/Android 绑定）或自带 NDK 编译。
2. 最小验证：加载 `plugins/sample-content/main.js`，用 mock ctx 跑通 5 个 capability。
3. 验证通过标准：armeabi-v7a 有可用 so、单次调用 < 50ms、内存峰值可接受、能限制执行时间（中断死循环）。
4. 失败回退顺序：J2V8（体积大但成熟）→ LuaJ（需改写插件语言）→ 自研受限 JSON 声明式 DSL（放弃脚本能力）。

spike 结论必须更新本 ADR 并把「接受」改为最终选型。
