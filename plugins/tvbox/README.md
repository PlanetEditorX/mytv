# TVBox 内容源（com.mytv.tvbox）

把一份 TVBox 配置展开成可搜索 / 可播放的 CMS 内容源。实现照旧项目 `TvBoxExtractor` 的规则：

- 单仓：`sites[]` 里只收 `type` 为 `0` / `1` 且 `api` 是 http(s) 的采集站；
- 多仓：顶层 `urls[]`（或顶层数组）指向子配置，递归展开，**最多 3 层**；
- 跳过 `type=3/4`（spider）与 `clan://`、`js:` 等非 http 接口，单条失败不影响其他线路；
- 同一 URL 只拉一次，配置原文缓存在 `ctx.cache`（进程序内，重启失效）。

## 配置地址

`main.js` 顶部 `DEFAULT_CONFIG` 是占位地址，使用前改成自己的 TVBox 配置：

```js
const DEFAULT_CONFIG = "https://your-host/tvbox.json";
```

也可以在调用参数里临时覆盖（AI Bridge 调试用）：

```json
{"action":"runPlugin","args":{"id":"com.mytv.tvbox","fn":"search",
  "args":{"keyword":"测试","page":1,"config":"http://192.168.1.190:18080/tvbox-config.json"}}}
```

## 能力

| capability | 行为 |
|---|---|
| recommend | 取前 3 个 CMS 站 `ac=videolist&pg=page`，合并结果 |
| search | 取前 6 个可搜索站 `ac=videolist&wd=keyword&pg=page`，并发抓取后合并 |
| detail | `ac=detail&ids=`，失败回退 `ac=videolist&ids=` |
| episodes | 解析 `vod_play_url`：取第一组（`$$$` 前），`#` 分集，`名称$地址` |
| play | 按集号返回直链，结果写 `ctx.cache` |

条目 id 编码为 `encodeURIComponent(api) + "@" + vod_id`，详情/选集/播放都靠它定位回原站点。

## 打包

```bash
cd sdk/plugin-cli
node bin/mytv-plugin.js test ../../plugins/tvbox
node bin/mytv-plugin.js pack ../../plugins/tvbox \
  --key ~/.mytv/plugin-signing.pem --pub ~/.mytv/plugin-signing.pub.pem
```

## 边界

- 运行时是**同步**的（3s 超时）：配置层数越多、站点越多，首次调用越慢；已用 `ctx.cache` 缓解。
- `permissions.network` 为 `["*"]`：TVBox 配置站点不可枚举，安装前请确认来源可信。
- 只支持 CMS（苹果 CMS）接口；spider 站点需要专用运行时，v1 不支持。
