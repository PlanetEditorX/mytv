# 演示片库（com.mytv.demo-catalog）

纯静态内容插件，用于影视页 P3 联调：不访问网络、不依赖 fixtures。

## 能力

| capability | 说明 |
|---|---|
| recommend | 返回 6 部作品（movie/series/anime） |
| search | 按标题子串匹配 |
| detail | 单部详情 |
| episodes | 按剧集数生成列表（1~24 集） |
| play | 返回 `https://example.com/vod/<id>/<ep>.m3u8` 并写入 ctx.cache |

## 打包与安装

```bash
cd sdk/plugin-cli
node bin/mytv-plugin.js test ../../plugins/demo-catalog
node bin/mytv-plugin.js pack ../../plugins/demo-catalog \
  --key ~/.mytv/plugin-signing.pem --pub ~/.mytv/plugin-signing.pub.pem
# 然后 POST /v1/actions {"action":"installPlugin","args":{"url":"<.tvp 地址>"}}
```
