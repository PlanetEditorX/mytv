# ADR 0005：不做 Promise 泵，改为「批量/并行宿主 API」

- 状态：接受
- 日期：2026-12-15

## 背景

原 P3 计划是给插件运行时加「真异步 ctx」：`ctx.http.get()` 返回 thenable，宿主用事件循环驱动，
让插件能写 `await Promise.all([...])` 这种并发逻辑。

## 调研结论

`app.cash.quickjs:quickjs-android:0.9.2` 的公开 API 只有：

```
create / evaluate(code[,file]) / set(name,Class,value) / get / compile / execute / close
```

**没有 `JS_ExecutePendingJob`**（QuickJS 执行 Promise 微任务队列的入口）。
这意味着：宿主没有合法手段推进 JS 的 microtask 队列，`async function` 一旦真正 await 一个
未 settle 的 Promise，`evaluate` 返回后 Promise 永远悬着。

换句话说：**真异步不是"工作量问题"，是这个绑定根本不给口子**。

## 决策

v1 **不做 Promise 泵**，改为在宿主侧提供并发能力：

1. 保持 **同步 ctx**（现状）：`ctx.http.get()` 直接返回 `{status, headers, text(), json()}`。
   插件里 `await` 同步值是合法的，插件代码不用改。
2. 新增 **批量 API**（P3 实施）：
   ```ts
   ctx.http.getAll(urls: string[]): Array<Response>   // 宿主并行拉取，按序返回
   ```
   `HttpHostBridge` 用固定大小线程池并发请求，JS 侧一次拿全部结果。
   —— 需要并发的地方（多线路探测、批量详情）用这个，不依赖 Promise 并发。
3. 插件里**禁止** `Promise.all` / `new Promise` / `setTimeout`：`downgradeEsm` 之后这些会拿到
   悬空 Promise，`JSON.stringify` 得到 `{}`，属静默错误。运行时在加载后扫一遍源码，
   命中关键字直接拒绝加载并给出明确报错（P3 实施）。

## 后果

- 插件 API 仍需 `async` 写法（跨平台友好，未来换引擎时不改插件），但语义是"同步的 async"。
- 并发能力下沉到宿主，插件拿到的是一致、可测、可观测的批量接口。
- 如果未来确实需要 JS 事件循环：换/自建绑定（暴露 `JS_ExecutePendingJob`），协议与插件代码不变。

## 实施状态（2026-12-15）

- [x] `HttpHostBridge.getAll`：4 路线程池并发、按入参顺序返回；单条失败返回 `status:0` 占位
- [x] JS 侧 `ctx.http.getAll(urls)` 返回与 `get` 同形的响应数组
- [x] plugin-cli mock 同步支持 `getAll`；`api.d.ts` 已声明
- [ ] 加载期静态检查（拒绝 `Promise`/`setTimeout`）——待做
- [x] 插件文档写明「await 同步值」与「并发请用 getAll」

> 注：`getAll` 的构建已通过，但真机验证被设备离线阻断，待设备恢复补验。
