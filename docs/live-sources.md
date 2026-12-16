# 内置直播源

直播源是**内置**的，不走插件；插件只负责影视点播。

## 文件

| 资产 | 来源 | 说明 |
|---|---|---|
| `assets/builtin-iptv.m3u` | 旧项目 `mytv-node/third_party/iptv-project/IPTV.m3u` | 卫视/体育/江苏/福建/青海/国际等精选项 |
| `assets/builtin-overseas.m3u` | 旧项目同名文件 | 海外频道 |
| `assets/demo.m3u` | 本项目 | 调试/换源演示，保留在最后 |

`SourceRepository.loadBuiltIn()` 依次读取三个资产，去掉各自的 `#EXTM3U` 后拼成一个清单再解析，同名频道自动合并线路。

## 加载顺序

```
用户保存的远程源（setSource/setSources）
  → assets/default-sources.json 的 main
  → main 的 backup
  → 内置三清单（builtin-iptv + builtin-overseas + demo）
```

任一远程组失败会告警并继续下一组；全部失败回退内置源。

## 旧清单清洗

原 `IPTV.m3u` 有少量行把 `#EXTINF`、频道名、URL 粘在同一行，直接解析会丢频道。
移植时用脚本清洗：在 `#EXTINF` 前断行、把 URL 拆到下一行；清洗后：
- `builtin-iptv.m3u`：23 个 `#EXTINF`
- `builtin-overseas.m3u`：42 个 `#EXTINF`
- 与 demo 合并后真机 `state.channelCount = 70`

## 实测（192.168.1.11）

- 启动后首屏出现 `湖南卫视4K`、`浙江卫视4K`、`纬来体育` 等真实频道
- `play channelId=sky-racing-1` → `STABLE`，position 递增
- 部分旧地址可能随上游失效；可在 `default-sources.json` 或 `setSource` 覆盖

## AI 断言

`GET /v1/state` 新增 `channelCount`，可直接断言内置源是否加载。
