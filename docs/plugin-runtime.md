# 插件运行时（P2-4）

目标：把已安装插件的 `main.js` 跑起来，让 `search/detail/episodes/play/recommend` 可被核心调用，
并且**单个插件崩/卡不影响主功能**。

## QuickJS 公开 API（反编译 AAR 确认）

`app.cash.quickjs:quickjs-android:0.9.2` 只有 6 个方法：

```java
static QuickJs create();
Object evaluate(String code);
Object evaluate(String code, String file);
<T> void set(String name, Class<T> type, T value);
<T> T get(String name, Class<T> type);
byte[] compile(String code, String file);
Object execute(byte[]);
void close();
```

没有 JSFunction 类型、没有事件循环、没有中断钩子。

## 三条硬约束（真机踩出来的）

1. **`set()` 只支持 String / Int / Boolean**
   - 返回 `Long` → `Unsupported Java type long`
   - 返回自定义对象 → `Unsupported Java type com.mytv...`
   - ⇒ 宿主接口一律 String 进 / String 出，复杂结构用 JSON 字符串。

2. **`QuickJs` 实例有线程亲和性**
   - A 线程 `create()`、B 线程 `evaluate()` → `QuickJsException: stack overflow`（报错极具误导性）
   - ⇒ create / load / call / close 全部放在同一个单线程 executor。

3. **同步 ctx 必须同时去掉 `async` 与 `await`**
   - 只删 `async` → `await outside async`（报 `expecting ';'`）
   - 只删 `await` 保留 `async` → 拿到 Promise，无法序列化
   - ⇒ 降级时两者一并处理；插件的 `Promise.all` 需要 P3 的真异步方案。

## 实现

`PluginRuntime`（app 模块）：

```
QuickJs.create()  ── set("__host", PluginHostBridge::class.java, bridge)
                  ── evaluate(BOOTSTRAP)          # 用 __host 组装出同步 ctx
                  ── evaluate(downgradeEsm(main.js))
call(fn, argsJson) ── JSON.stringify(globalThis.fn(ctx, args))
```

- `PluginHostBridge`：`httpGet(url, headersJson) -> JSON`、`log(level,msg)`、`cacheGet/cacheSet`、`nowMs`、`domainAllowed`
- 域名白名单来自 manifest 的 `permissions.network`；未命中直接抛错
- 调用超时 3s：`Future.get` 超时后 `close()` 并标记实例失效
- `ESM 降级`：`export async function search(` → `globalThis.search = function search(`，并消除 `await `

## 实测结果（2026-12-14，真机 192.168.1.11）

| 场景 | 结果 |
|---|---|
| `runPlugin play` | ok，46ms，返回 `{"url":"https://example.com/play/1/2.m3u8"}` |
| `runPlugin search` | ok，1277ms，返回 `{"items":[],"hasMore":false}`（站点非 200，插件按约定返回空） |
| `runPlugin episodes/recommend` | FAIL：`unexpected token '<'`（站点 404 返回 HTML，插件直接 `res.json()`） |

最后一条不是桥的问题：JS 里确实发起了 HTTP、拿到 HTML、自己解析失败。

## 接口

```json
POST /v1/actions
{"action":"runPlugin","args":{"id":"com.mytv.sample","fn":"search","args":{"keyword":"测试","page":1}}}
→ {"ok":true,"tookMs":1277,"result":{"items":[],"hasMore":false}}
```

调试用 `dumpPluginJs {"id":"..."}` 可返回 ESM 降级后的 JS 片段，定位语法错误。

## 当前边界

- 调用是**同步**的：一次调用占一个后台线程，超时 3s 弃实例。
- 无 Promise 泵、无 `setTimeout`、无事件循环。
- `ctx.cache` 是进程内 Map，未落盘。
- 未发插件事件（`plugin.invoke.*`），日志只到 logcat `MYTV_BRIDGE`。
- 多文件插件不支持（P3 用 esbuild 打包成单文件）。

## 影视页调试台（P2-6）

「影视」页现阶段是插件调试台，用于验证插件在真实 UI 上可用：

- 左列：已启用插件（`vod.plugin.<id>`）
- 中列：四个固定动作 `vod.action.recommend/search/detail/play`
- 右列：结果面板 `vod.result`（截断 200 字供 AI 读取，完整结果在 logcat `MYTV_PLUGIN`）

实测（真机遥控器路径）：进入影视页 → 选中插件 → 选「播放 id=1 第1集」→ 结果面板显示
`{"url":"https://example.com/play/1/1.m3u8"}`。

正式影视 UI（封面墙、详情页、选集、续播）属 P3。

## 下一步

1. `plugin.invoke.*` 事件接入监控面板与诊断包
2. Promise 泵 + 真异步 ctx（`ctx.http` 返回 thenable，宿主推任务）
3. 插件结果接入影视页（search → 列表 → detail → play）
4. 超时/内存指标进 state，供 AI 判断哪个插件在拖慢
