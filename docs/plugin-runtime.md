# 插件运行时（P2-4 设计稿）

目标：把已安装插件的 `main.js` 跑起来，让 `search/detail/episodes/play/recommend` 可被核心调用，
并且**单个插件崩/卡不影响主功能**。

## 已确认的事实（来自 AAR 反编译）

`app.cash.quickjs:quickjs-android:0.9.2` 的公开 API 只有 6 个方法：

```java
static QuickJs create();
Object evaluate(String code);              // 源码直接执行
Object evaluate(String code, String file); // 带文件名（便于报错行号）
<T> void set(String name, Class<T> type, T value);  // 把宿主对象注入 JS 全局
<T> T get(String name, Class<T> type);
byte[] compile(String code, String file);  // 预编译字节码
Object execute(byte[] bytecode);
void close();
```

含义：
- **没有显式的 JSFunction/回调类型**，宿主能力注入只能走 `set(name, Class, instance)`（按接口反射桥接）。
- **没有事件循环**，`evaluate` 是同步阻塞的 → Promise 不会自己跑完。
- **没有中断钩子** → 死循环会卡住调用线程。

## 设计决策

### 1. ctx 桥接：同步 API + JS 侧 await 兼容

插件 `api.d.ts` 写的是 `await ctx.http.get(url)`。QuickJS 里 `await` 一个**非 thenable 值**是合法的
（立即 resolve），所以 P2 先实现**同步阻塞版 ctx**：

```js
// 宿主注入：ctxHttpGet(urlJson) -> responseJson（同步）
const res = await ctx.http.get(url);   // await 同步值，行为等价
const data = await res.json();
```

- 优点：不需要 Promise 泵，P2 能最快跑通真实插件。
- 代价：一次插件调用期间阻塞一个后台线程；必须放在专用线程池，不能在主线程。
- 后续（P3）：改成真异步（Promise 泵 + 宿主回调队列），插件代码不用改。

### 2. 隔离与超时

- **每个插件一个 `QuickJs` 实例**，一个专用单线程 executor。
- 调用超时：`Future.get(timeout)`；超时后 `close()` 该实例并标记插件 `FAILED`（QuickJS 无法中断，只能弃实例）。
- 连续失败 N 次 → 自动停用（写 meta `enabled=false`）。
- 结果统一走 JSON 字符串跨边界（`JSON.stringify` / `JSON.parse`）。

### 3. 加载流程

```
install 目录 main.js
  → executor 内：QuickJs.create()
  → set("__host", HostBridge::class.java, bridge)     // http/log/cache/now
  → evaluate(bootstrapJs)                              // 把 __host 包装成 ctx 对象
  → evaluate(mainJs)                                   // 插件模块（ESM 需降级：见下）
  → 调用 window 上挂的函数：search/detail/...
```

**ESM 问题**：QuickJS 无模块加载器。方案：加载前用简单文本处理把
`export async function name(` → `globalThis.name = async function name(`，
`export function` 同理；P3 再换成真正的打包（plugin-cli 用 esbuild 打成单文件 IIFE）。

### 4. 失败语义

| 情况 | 行为 | 事件 |
|---|---|---|
| JS 抛错 | 本次调用失败，返回 `E_PLUGIN_FAILED` | `plugin.invoke.fail` |
| 超时 | 弃实例，重载插件 | `plugin.invoke.fail` (cause=timeout) |
| 连续 3 次失败 | 自动停用插件 | `plugin.circuit.open` |
| 网络域名不在白名单 | 拒绝请求 | `plugin.invoke.fail` (cause=network_denied) |

### 5. 与 AI Bridge 的关系

新增动作（P2-4 实现）：

```json
{"action":"runPlugin","args":{"id":"com.mytv.sample","fn":"search","args":{"keyword":"测试","page":1}}}
```

返回插件 JSON 结果，便于 AI 直接验证插件行为。

## 实施顺序（下一轮）

1. `HostBridge`（同步 http/log/cache/now）+ 域名白名单校验。
2. `QuickJsPluginRuntime`（加载/降级 ESM/调用/超时/close）。
3. `runPlugin` 动作 + 真机跑通 `plugins/sample-content`（fixtures mock 掉 http）。
4. 事件接入 `plugin.invoke.*`。
5. 通过后再考虑 Promise 泵与多文件打包。

## 风险

- `set(name, Class, instance)` 的反射桥接细节未实测（AAR 无文档），第一步就要验证：
  在 JS 里调用注入对象的返回类型（String/Long/Map）是否自动转换。
- QuickJS `evaluate` 的字符串承载大 JSON（如 1MB 列表）时注意内存与拷贝开销。
