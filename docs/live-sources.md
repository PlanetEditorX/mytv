# 内置直播源

直播源是**内置**的，不走插件；插件只负责影视点播。

## 在线拉取（首选）

启动时并行拉取 4 个在线清单，任一份成功即用；失败按 GitHub 镜像回退，再失败用上次缓存，最后用 assets 快照：

| 顺序 | 来源 | URL |
|---|---|---|
| 1 | 合集精选（552 频道，每日生成） | `zilong7728/Collect-IPTV/main/best_sorted.m3u8` |
| 2 | 精选 | `akiralereal/iptv/refs/heads/main/IPTV.m3u` |
| 3 | 海外 | `akiralereal/iptv/refs/heads/main/IPTV-overseas.m3u` |
| 4 | 网络分享 | `akiralereal/iptv/main/from-the-web/from-the-web.m3u` |

镜像顺序：`raw.githubusercontent.com` → `ghfast.top` → `gh-proxy.com` → `gcore.jsdelivr.net`。
缓存写入 `mytv_source` 的 `builtin:<url>`；离线启动仍可用上次清单。

## 离线快照

| 资产 | 说明 |
|---|---|
| `assets/builtin-iptv.m3u` | 旧项目 `IPTV.m3u` 清洗版，23 频道 |
| `assets/builtin-overseas.m3u` | 旧项目海外清单，42 频道 |
| `assets/demo.m3u` | 调试/换源演示，始终追加在最后 |

同名频道自动合并线路；带 `expire=` 且已过期的地址会被丢弃；没有可用线路的频道移除。
`4K/2160` 频道排到最后，避免默认第一个就是设备解不了的 HEVC 4K。

## 播放渲染（关键修复）

之前 ExoPlayer 只跑状态机、没有挂 Surface，电视上只有文字、画面全黑。
现在 `ExoLivePlayer.surfaceView()` 提供 media3 `PlayerView`，直播页/VOD 页用 `AndroidView` 挂载；
`/v1/state` 的 `live.resolution` 非空即可证明真实出画。

## 实测（192.168.1.11）

- 启动拉取：合集精选 97KB、海外 8.8KB、精选 4.2KB、网络分享 19KB
- 合并后 `state.channelCount = 669`，首屏为 CCTV3/CCTV13/CCTV15…
- `CCTV13` → `STABLE`、`resolution=1920x1080`、position 递增
- `CCTV3` 首条地址不稳定（会短暂出画后报错），属上游地址问题
- 4K 频道（湖南/浙江 4K）在当前盒子上解码失败，已排到列表尾部

## 覆盖源

设置页 / AI `setSource`、`setSources` 仍可覆盖内置源；`resetSource` 回到在线内置清单。
