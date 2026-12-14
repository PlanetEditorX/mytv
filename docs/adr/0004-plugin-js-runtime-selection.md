# ADR 0004：插件 JS 运行时与 CLI 技术选型

- 状态：**接受**（QuickJS 已真机验证）
- 日期：2026-12-14（spike 结论同日补充）

## 背景

内容插件（search/detail/episodes/play/recommend）需要在 Android TV、桌面、未来的 iOS/HarmonyOS 上复用同一份逻辑。候选运行时：QuickJS、J2V8、LuaJ、自研受限 DSL。

同时需要一个作者工具，负责脚手架、本地验证与打包签名。

## 决策

1. **插件语言固定为 JavaScript（ES2020 子集，ESM 入口 `main.js`）**，协议见 `sdk/plugin-spec/api.d.ts`。
2. **运行时为 QuickJS**（`app.cash.quickjs:quickjs-android:0.9.2`，可嵌入、体积小、无 JIT）。
3. **CLI 用 Node 原生 ESM JavaScript，零构建步骤**，唯一运行依赖 `ajv`（schema 校验）。
   - 原因：构建机 190 为 Node 18.19，不支持原生 TS type-stripping；引入 tsc/esbuild 会让作者多一步构建，收益不足。
   - 代价：CLI 源码无静态类型；用 `api.d.ts` 保障**插件作者**的类型体验，CLI 自身正确性由 `test` 命令的端到端用例兜住。
4. **打包签名用 Ed25519**：`contentHash = sha256(排序后的 文件路径+内容摘要)`（不含 `manifest.json`），签名载荷为 `id@version#contentHash`，签名写入 `manifest.signature`（`ed25519:<base64>`）。
5. **`plugin-cli test` 的模块加载**：插件入口是 `.js` 且插件目录无 `package.json`，Node 会按 CJS 解析；CLI 将其复制为临时 `.mjs` 再动态导入。因此 P0 约定插件为**单文件入口**，不支持相对 import；若后续需要多文件，改为「CLI 内置打包（esbuild）后再测」。

## 后果

- 作者可在没有 JDK/Android SDK 的机器上开发与自测插件。
- 核心侧只需实现：解包 `.tvp` → 校验 `contentHash` → 验签 → 加载 `main.js`。
- 沙箱能力边界已收敛为 `ctx.http / ctx.cache / ctx.log / ctx.i18n / ctx.now`。

## Spike 结果（2026-12-14，真机 192.168.1.11 / Android 9 / armeabi-v7a）

| 检查 | 结果 |
|---|---|
| 依赖可获取 | 通过：`app.cash.quickjs:quickjs-android:0.9.2`（Maven Central，AAR） |
| armeabi-v7a 原生库 | 通过：APK 内含 `lib/armeabi-v7a/libquickjs.so`（538 KB） |
| 其他 ABI | arm64-v8a 854 KB / x86 878 KB / x86_64 928 KB |
| 基础求值 | 通过：`sum(1..1000)` → `500500`，11 ms |
| 中等负载 | 通过：100k 次 `Math.sqrt` 累加 → 77 ms，进程存活 |
| 落地方式 | 应用内 `evalJs` 调试动作（AI Bridge 调用），未做沙箱 |

结论：**QuickJS 在目标实机可用**，P3 按原方案继续，不需要回退 J2V8 / LuaJ / 自研 DSL。

## 尚未验证（P3 必须做）

1. **异步桥接**：插件 API 是 `async/await` + `ctx.http`，QuickJS 没有宿主事件循环；需要实现 Promise 微任务泵 + 宿主 HTTP 回调（这是 P3 的主要工作量）。
2. **中断/超时**：当前 `evaluate` 是同步的，死循环会卡住调用线程；需要 interrupt handler 或放到独立线程 + 超时终止。
3. **内存上限与调用次数限制**。
4. **多插件隔离**：每个插件一个 `QuickJs` 实例，注意 native 内存回收。

以上四项完成后，本 ADR 的「状态」维持「接受」，并在 `docs/plugin-runtime.md` 记录实现细节。
