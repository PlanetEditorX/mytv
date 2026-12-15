# 豆瓣推荐（com.mytv.douban）

照旧项目 `DoubanRepository` 的接口与字段实现，供影视页做推荐 / 搜索 / 详情元数据。

- 接口：`https://m.douban.com/rexxar/api/v2`
- 请求头：移动端 UA + `Referer: https://m.douban.com/` + `Accept: application/json`
- 字段：`id / title / pic.normal|large / cover_url / year / rating.value / card_subtitle / intro`

## 能力

| capability | 说明 |
|---|---|
| recommend | `/{movie|tv}/recommend?start=&count=30&sort=recommend`；`type=anime` 追加 `tags=动画` |
| search | `/search/movie?q=...`，取 `items[].target` |
| detail | id 形如 `movie:1292052` / `tv:123`，返回条目元数据 |

## 已知边界

- **只提供元数据，不提供 `episodes` / `play`**：豆瓣没有播放地址。影视页选到豆瓣条目后不会自动播放，后续应由多源聚合把「豆瓣元数据 + TVBox 播放」组合起来。
- 接口非官方，字段缺失时按空处理；若豆瓣风控要求登录 Cookie，请求会返回非 200，插件只告警并返回空结果。

## 打包

```bash
cd sdk/plugin-cli
node bin/mytv-plugin.js test ../../plugins/douban
node bin/mytv-plugin.js pack ../../plugins/douban \
  --key ~/.mytv/plugin-signing.pem --pub ~/.mytv/plugin-signing.pub.pem
```
