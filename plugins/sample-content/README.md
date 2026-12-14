# 示例内容源（com.mytv.sample）

mytv 示例插件，用于验证插件协议与 `plugin-cli`，全部数据来自 `fixtures/mock.json`，不访问真实网络。

## 本地验证

```bash
cd sdk/plugin-cli && npm install
node bin/mytv-plugin.js test ../../plugins/sample-content
```

## 打包

```bash
node bin/mytv-plugin.js pack ../../plugins/sample-content --key ~/.mytv/plugin-signing.pem --pub ~/.mytv/plugin-signing.pub.pem
```

## 能力

| capability | 说明 |
|---|---|
| search | 关键词搜索，返回 items + hasMore |
| detail | 详情 |
| episodes | 剧集列表 |
| play | 直链（带 ctx.cache 缓存） |
| recommend | 分类推荐 |
