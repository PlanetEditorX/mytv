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

### 频道名归一与 4K 合并（2026-12-16）

- 所有源（在线内置 / 自定义）都先解析成「源 → 频道 → 线路」，再按**标准频道名**跨源聚合，不再直接拼接原始清单：
  别名表 `assets/channel_name_alias.json` + 通用画质后缀剥离（`4K/8K/UHD/HD/高清/超清/HDR/HEVC/…`，可无分隔符）
  统一成稳定键，上屏名统一为规范台名（`CCTV1` → `CCTV-1 综合`、`CCTV17` → `CCTV-17 农业农村`）。
- 画质变体并入同一频道：`湖南卫视4K`、`浙江卫视4K` 等与 `湖南卫视`/`浙江卫视` 合并；线路按画质从高到低排
  （4K/UHD 第一），播放器解不了 4K 时由监督器自动落到同频道的普通分辨率线路，无需手动换线。
- 解析阶段从频道名推断 `Line.resolution`（`ChannelQuality`），供线路评分与合并排序使用；同一 URL 去重。
- 默认「仅央视/卫视」视图额外隐藏冷门频道：**央视文化精品、第一剧场、CGTN\*（各语种）、熊猫\***；
  切到「全部频道」仍可见、可播放，只是不进默认列表。
- 调试频道（`demo.m3u`）保持「调试」分组，不参与 央视/卫视/其他 重建。


## 默认频道范围（与 mytv-node 聚合一致）

默认只加载：
- `央视频道`（15 条）
- `卫视频道`（30 条）
- `调试`（demo 测试流/换源演示）

其余 600+ 频道（地方、港澳台、影视、体育等）**默认不进入启动列表**。
真机合并后 `channelCount = 48`。

### 全部频道开关（2026-12-16）

- 直播页标题下方按钮（语义节点 `live.channelScope`）：默认显示「全部频道（共 667）」，点一下切到全部 667 个频道（按分组展示）；再次点击回到「仅看央视/卫视」。
- 选择持久化在 `mytv_source/showAllChannels`，重启保持；切换只从最近一次拉取的完整列表本地重算，不重新联网，也不打断当前播放（`LiveSession.updateChannelScope` 保留选中频道与线路）。
- AI Bridge：`POST /v1/actions {"action":"setChannelScope","args":{"all":true|false}}`；`/v1/state` 增加 `showingAllChannels`、`totalChannelCount`（`channelCount` 仍为当前可见数量）。
- 真机（192.168.1.11）：默认 `channelCount=48 / totalChannelCount=667 / showingAllChannels=false`；点按钮后 `channelCount=667`，正在播的 CCTV13 保持 `STABLE 1920x1080`、position 3670→9690 连续递增；`setChannelScope all=false` 回到 48；重启后保持上次选择。

## 电视设置页结构（2026-12-16 重做，参考 mytv-node 分类页 + 子页）

- 首页 `page.settings`：4 张统计卡（`settings.stat.sources/channels/bridge/plugins`）+ 2×2 分类瓦片：
  `settings.cat.sources`（频道与直播源）、`settings.cat.vod`（影视与节目单）、`settings.cat.bridge`（AI 与网页管理）、
  `settings.cat.about`（系统与关于）；底部显示管理网页地址 `settings.admin`。遥控器方向键选择，OK 进入子页。
- 所有子页顶部 `settings.back`（进入自动聚焦，BACK 键也可返回）；子页正文为 `LazyColumn`，视口外节点 `bounds=0`，需方向键滚动。
- 全部设置都能只用遥控器完成，也都能在网页管理台（`/admin`）或 AI Bridge 完成：
  - 直播源：`settings.scope.value` / `settings.scope.toggle`、`settings.source.section`、逐源 `.probe/.toggle/.up/.down/.edit/.delete`、
    `settings.source.add` / `.edit`（在页内展开输入框 `settings.source.editor`，手动按 OK 弹系统输入法；AI 可 `text` 写入或 `aiKeyboard` 唤起自绘键盘）、`settings.source.probe`、`settings.source.reset`、`settings.source.status`。
  - 影视与节目单：TVBox 配置卡（`settings.pluginConfig.<id>`、`settings.pluginConfigField` 按 OK 弹系统输入法、`settings.config.save/clear/status`）、
    EPG 卡（`settings.epgField` 按 OK 弹系统输入法、`settings.epg.save/clear/status`）。
  - AI 与网页管理：`settings.bridgeUrl`、`settings.admin`、`settings.pairStatus`、`settings.pairCode`、`settings.token`（已配对时明文显示 Token）、
    `settings.pair.reset`（4 秒内连按两次确认，清除 Token 并换新配对码）、`settings.bridge.status`。
  - 系统与关于：`settings.about.version/device/android/abi/channels/sources/plugins/bridge`。
- 输入方式（2026-12-16 重做）：输入框统一为系统 `BasicTextField`。手动时焦点移到输入框只高亮、不弹键盘；按 OK/点击才弹出系统输入法（设备默认搜狗 TV），按输入法完成键或页面「保存/确定」按钮提交。
  自绘键盘改为 **AI 专用**：手动遥控器无任何入口，只能由 Bridge `aiKeyboard` 动作唤起全屏覆盖层（节点沿用 `settings.kb.text`、`settings.kb.key.<字符>`、`settings.kb.space/backspace/clear/confirm/cancel` 与 VOD 的 `vod.key.*`），逐字符 tap 输入。AI 也可用 `text` 动作一步写入任意已注册字段。
- 聚合分组兼容：多源聚合后分组是「央视 / 卫视 / 其他」，`ChannelScope` 默认范围同时识别「央视频道 / 卫视频道 / 央视 / 卫视」（+ 调试），
  因此存在自定义源时默认范围依然有频道（实测 5 源聚合默认显示 43 / 共 658）；「其他」仍默认隐藏，可用 `settings.scope.toggle` 看全部。

## 设置页频道源管理（2026-12-16）

- 源注册表 `SourceRegistry` 持久化源列表（`mytv_source/sourceRegistry` + `sourceRegistryCustom`）：默认 4 个内置在线源，可启停、调序、记录探活结果；旧 `sourceUrl`/`sourceUrls` 首次读取自动迁移。
- 设置页「频道源管理（启用 N / 总数）」逐源展示：名称、已启用/已停用、脱敏 URL、探活结果（`可达 · N 频道 · HH:mm:ss` / `不可达` / `未探测`）；统计口径为清单 `#EXTINF` 行数。
- 语义节点：`settings.source.section`、`settings.source.$index`、`settings.source.$index.probe`、`settings.source.$index.toggle`、`settings.source.$index.up` / `.down`、`settings.source.$index.edit` / `.delete`、`settings.source.add`、`settings.source.probe`（探测全部源）、`settings.source.reset`（恢复默认 4 源）、`settings.source.status`。
- 启停/排序/增删改立即持久化，并在后台按新配置重新拉取聚合（`loadConfigured()` → `controller.reset()` + `session.load`）；至少保留一个启用源，仅剩一个时按钮显示「仅剩此源」且不生效；删除最后一个源会被拒绝（「至少保留一个频道源」）。
- 启动加载改为 `loadConfigured()`：按注册表启用项与顺序加载，全内置源仍走原镜像/缓存/资产兜底链路；含自定义源时走 `loadChannels` 聚合；全失败回退 `default-sources.json` 与内置在线源。`setSource`/`setSources` 仍切自定义覆盖，`resetSource` / 「恢复默认源」回到默认 4 内置源。
- 探活结果会在启动加载、`setSource` 后播放加载、`probeSources` 时自动刷新；刚 `setSource` 的自定义源首次显示「未探测」，之后自动或手动探测。

| 场景 | 实测结果（192.168.1.11） |
|---|---|
| 重启后默认源 | `channelCount=48 / totalChannelCount=667`，4 个内置源全部 `enabled=true`、`probeOk=true`（552 / 23 / 41 / 76 频道） |
| 设置页 UI | 节点存在且可见：`频道源管理（启用 4 / 4）`、`探活：可达 · 552 频道 · 14:00:02`、`停用`/`上移`/`下移`、`探测全部源` |
| UI 停用第 1 源（点击） | `启用 3 / 4`、按钮变「启用」；`state.channelCount` 48→3、`totalChannelCount` 142，`sources` 变为剩余 3 个脱敏 URL；恢复启用后回到 48 与内置标签 |
| 桥接 `moveSource` | `index=3 up` → `合集精选/精选/网络分享/海外`（269ms）；`index=2 down` 还原（252ms）；`index=0 up` / 非法方向 / 越界 index 返回 `E_BAD_REQUEST` |
| 桥接 `setSourceEnabled` | 逐个停用 1/2/3 成功；对仅剩的源再停用返回 `E_BAD_REQUEST "keep at least one source enabled"`；全部恢复后 `channelCount=48`、`sources` 回到内置标签 |
| `probeSources` | 4 源全部 `probeOk=true`、552/23/41/76；桥接调用耗时 169ms；UI 遥控焦点到 `探测全部源` 按确定 → logcat `MYTV_SOURCE: probe 合集精选: ok=true channels=552` 等，列表探活时间刷新 |
| 遥控焦点 | 设置页内 `DPAD_RIGHT` → `settings.source.0.toggle`，向下依次 `settings.source.1/2/3.toggle`、`settings.source.probe`（自动滚动），按确定触发 |
| 持久化 | 停用第 4 源后强杀重启：仍 `enabled=false`，`totalChannelCount=610`，`sources` 为 3 个启用 URL；恢复后回到默认 |
| 自定义源与回归 | `setSource` 临时 mock 源（2 频道）→ `listSources` 显示自定义条目「未探测」；`probeSources` 后 `probeOk=true, channels=2`；`resetSource` 604ms 回到 48 频道默认源；直播页 CCTV13 `STABLE 1920x1080`；AI 冒烟 10/10 |

### 2026-12-16 聚合归一 / 4K 合并实测（192.168.1.11）

| 场景 | 实测结果 |
|---|---|
| 默认范围 | `channelCount=39 / totalChannelCount=582`（启用 2 源）与 `39 / 676`（4 源全开）；默认列表从央视直达卫视再到调试 |
| 上屏名统一 | UI 节点为 `channel.CCTV13 = CCTV-13 新闻`、`channel.CCTV17 = CCTV-17 农业农村`，不再是 `cctv13` 之类 |
| 4K 合并 | `channel.浙江卫视`：`lineTotal=2`、首线 `浙江卫视#0` 出画 `3840x2160` 持续递增；`channel.东方卫视` 同为 2 线路（4K 源当前实际输出 1080p） |
| 默认隐藏 | `play {channelId:"央视文化精品"/"第一剧场"/"CGTN"/"熊猫直播"}` 在默认范围均返回 `E_BAD_REQUEST unknown channelId (current scope)` |
| 全部频道 | `setChannelScope all=true` 后同样四个 id 均可播放（`channelId` 变为对应频道），说明只是默认不展示 |
| 回退 | 临时启用的「海外 / 网络分享」已恢复停用，重启后回到 `39 / 582`、`live=null` 干净状态 |


注意：设置页为竖向滚动列表，滚动视口外的源节点 `bounds` 为 0（`tap` 无效），需先用遥控方向键滚动到可见再操作。

### 2026-12-16 设置页重做实测（192.168.1.11，APK 重装后）

| 场景 | 实测结果 |
|---|---|
| 首页与导航 | `settings.stat.sources=启用 5/5`（含测试源时）、`settings.cat.*` 四瓦片；`DPAD_RIGHT` 进内容聚焦 `settings.cat.sources`，OK 进子页聚焦 `settings.back` |
| 范围切换 | 遥控 OK `settings.scope.toggle`：`仅央视/卫视 显示 43/658` ↔ `全部频道 658/658`，`/v1/state` 同步 `showingAllChannels` 与 `channelCount` |
| 自定义源聚合 | 5 源聚合（4 内置 + mock）默认范围 `channelCount=43 / total=658`（修复前为 0：聚合分组「央视/卫视」未被默认范围识别） |
| 添加源 | 滚到 `settings.source.add` → OK 在页内展开 `settings.source.editor`；手动按 OK 弹系统输入法，或 AI `text {nodeId:"settings.source.editor",text:"http://…",submit:true}` 一步写入；`settings.source.editor.confirm` → `启用 6/6`，`listSources` 新增条目 |
| 恢复默认源 | 方向键到 `settings.source.reset` → OK：`settings.source.status=已恢复默认 4 个内置源`，`listSources` 回到 4 内置，`channelCount=50 / total=667` |
| 桥接页密钥 | `settings.pairCode=649505`、`settings.token=93c5…6ce` 明文显示；`settings.pairStatus=已配对` |
| 重置配对 | 4 秒内连按两次 `settings.pair.reset` → logcat `AI Bridge pairing reset, new pair code issued`；旧 Token 立即 401，`shared_prefs` 只剩新 `pairCode`（无 token）；用新配对码 `/v1/pair` 换取新 Token 后设置页显示新配对码 + 新 Token + 状态「已清除配对，并生成新的配对码」（实测后已恢复原 Token/配对码） |
| 源增删改（桥接） | `addSource` mock → 5 源；`updateSource {index:4,name:"改名临时源"}` → 列表名称更新；`removeSource {index:4}` → 回到 4 源 `channelCount=50`；`moveSource index=4 up` → 测试源从 4 移到 3 |
| 文本输入 | 手动：焦点移到 `vod.searchField` 不弹键盘，OK/点击弹系统输入法；AI：`text` 一步写入搜索，或 `aiKeyboard` 唤起自绘键盘逐字符 tap（`vod.key.*` 仅在唤起后出现），`tap vod.key.search` 提交 |
| AI 冒烟 | `node tools/ai-smoke/run.mjs` 10/10 通过 |

## 启动预检

启动加载后后台探测前 24 个频道（每频道最多 2 条线路，2.5s 超时，6 并发）：
- 能拉到 HLS 清单的排前面，失效的排最后；只调顺序、不删频道
- 结果按 URL 缓存 6 小时，避免每次启动重扫
- 若用户已经选台/播放，则跳过重排，不打断当前频道

日志：`MYTV_SOURCE: channel probe: working=X dead=Y rest=Z`。

## 播放级失败自动跳台（2026-12-16）

预检只能看清单可达，真正的分片/解码失败在播放期才暴露。平台层在监督器之上加了一层频道级容错：

- 触发时机：`SupervisorDecision.ShowError`（当前频道无可用线路）或 `SupervisorDecision.Reload`（`DEGRADED` 连续失败降级），都会先按 `retryAtMs` 退避（最小 1s），到点后若还有预算就 `LiveSession.autoAdvance` 跳到**频道列表中下一个**未在本轮失败过的频道；否则回到原频道按原退避重试。
- 同频道内的「换下一条线路」仍由 `LineSupervisor.onFailure → bestCandidate(exclude=当前线路)` 完成；多线路频道连续失败 3 次进 `DEGRADED` 后才走频道级跳台。
- 次数上限：单轮最多自动跳 **3** 次（`LiveSession.MAX_AUTO_CHANNEL_HOPS`）。用户手动选台 / 手动换线、或某频道**连续稳定播放 ≥10s**（`STABLE_RESET_MS`）才重置预算；短暂出画后报错不重置。
- 没有下一个候选（单频道 / 本轮全部试过）时返回 `null`，不跳台，回退到原频道退避重试。
- 可观测性：每次跳台写 `live.channel.auto_next` 事件（`channelId=新频道`，`cause=player_error/position_stalled/...`，`data={from,hops,limit}`），`/v1/events` 与 `MYTV_EVENT` logcat 均可见；`state.live.channelId` 随之变化。
- 跳台期间 UI 仍走原有 `SwitchOverlay`（台名 / 线路 x/y / 阶段）；`live.positionMs`、`READY`、`STABLE` 单独都不作为出画证据，出画看 `state.live.resolution` 非空 + 解码器日志。

## 播放渲染（关键修复）

之前 ExoPlayer 只跑状态机、没有挂 Surface，电视上只有文字、画面全黑。
现在 `ExoLivePlayer.surfaceView()` 提供 media3 `PlayerView`，直播页/VOD 页用 `AndroidView` 挂载；
`/v1/state` 的 `live.resolution` 非空即可证明真实出画。

## 实测（192.168.1.11）

- 启动拉取：合集精选 97KB、海外 8.8KB、精选 4.2KB、网络分享 19KB
- 默认聚合后 `state.channelCount = 48`（央视 + 卫视 + 调试），首屏为 CCTV3/CCTV13/CCTV15…
- `CCTV13` → `STABLE`、`resolution=1920x1080`、position 递增
- `CCTV3` 首条地址不稳定（会短暂出画后报错），属上游地址问题
- 4K 频道（湖南/浙江 4K）在当前盒子上解码失败，已排到列表尾部
- 启动预检：`channel probe: working=24 dead=0 rest=24`（清单可达不等于分片不可用）

### 2026-12-16 实测（本次改动后，192.168.1.11 / DBB3 Pro / Android 9 / armeabi-v7a）

| 场景 | 实测结果 |
|---|---|
| 干净重启后 `state.channelCount` | 48，sources=`内置直播源（央视/卫视 + 调试）` |
| CCTV13 首帧耗时 | 1368ms（`live.channel.select` 1797396424249 → `live.firstframe` 1797396425617） |
| CCTV13 出画与解码器 | `STABLE`、`resolution=1920x1080`、`live.firstframe`、logcat `OMX.amlogic.avc.decoder.awesome ... setting surface generation`（Media3 1.4.1） |
| CCTV13 播放时长 | 连续 16s position 递增 800→17260（本轮干净重启后的 12s 轮询同样 STABLE，0→12581） |
| 声音通路 | `dumpsys media.audio_flinger`：输出线程 `Standby: no`、1 条活动音轨（client=com.mytv.app，44100Hz 立体声 PCM、underruns 0）；实际听感未远程确认 |
| CCTV3 换台跳台 | 短播 4.2s 后 `position_stalled` → `live.error E_NO_LINE_AVAILABLE` → 约 1.5s 后 `live.channel.auto_next cctv13`（`data.from=cctv3, hops=1, limit=3`）→ `STABLE 1920x1080` |
| 死源 5 频道（`测试台1..5`，127.0.0.1:9） | 依次自动跳 `测试台1→2→3→4`，`hops=1,2,3`；第 3 次后 `canAutoAdvance=false`，停留在 `测试台4` 走原频道退避重试（`PROBING↔RECOVERING`），未出现第 4 次 `auto_next` |
| 遥控焦点 / 遮挡 | `tap channel.cctv13` 起播；探测期 UI 树有 `overlay.root/channel/line/phase`，`STABLE` 后清空；`DPAD_RIGHT` 后 focused=`channel.cctv3` |
| AI 冒烟 | `node tools/ai-smoke/run.mjs --channel cctv13` 10/10 通过（含 pause→看门狗停滞→自愈 STABLE） |

### 2026-12-16 第二轮（HTTP 数据源 / 限流调度 / 在线源恢复 / state 补字段）

- `ExoLivePlayer` 的 `DefaultMediaSourceFactory` 改为挂 `DefaultDataSource.Factory(DefaultHttpDataSource.Factory)`：UA `okhttp`、连接/读取超时 15s、`setAllowCrossProtocolRedirects(true)`、`setKeepPostFor302Redirects(true)`（对齐旧 `Media3VideoPlayer.getDataSourceFactory`）。
- 播放错误分类（部分移植旧版）：`ERROR_CODE_BEHIND_LIVE_WINDOW` 原地 `seekToDefaultPosition()+prepare()` 自愈不报错；`ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED` 按 HLS（`MimeTypes.APPLICATION_M3U8`）显式重试一次，专门处理无后缀/302 到清单的地址；仍失败才把错误字符串上报监督器换线。渲染器开启 `setEnableDecoderFallback(true)`（硬件解码器初始化失败时回退备选解码器）。
- 生命周期：`MainActivity.onStop` 暂停正在播的直播/影视，`onStart` 只恢复由生命周期暂停的那一路（`LiveController.isActive()` / `vodController.state.playing`）。
- 帧心跳：`ExoLivePlayer` 用 `AnalyticsListener.onVideoFrameProcessingOffset` 记录最近解码帧时间，`PlaybackFacts.frameAgeMs` 交给看门狗，8s 无新帧 → `WatchdogReason.FRAME_STALLED`（事件 cause `frame_stalled`）。
- `LiveController.allowPlay()` 触顶后不再静默停播：停画面并延迟到窗口结束再 `session.retry()`，发 `live.rate_limit`。
- `resetSource` 改为 `SourceRepository.loadRemoteBuiltIn()`：回到在线内置源（失败自动缓存/assets），不再只加载 3 频道离线快照。
- `/v1/state.live` 新增 `lineId`（真实当前线路，如 `cctv13#0`）与 `autoHops`（本轮自动跳台次数）；schema 同步放宽 `lineId` 可空、新增可选 `autoHops`。

| 场景 | 实测结果 |
|---|---|
| 重启后 `state.live.lineId` / `autoHops` | CCTV13：`lineId=cctv13#0`、`autoHops=0`、`lineIndex=1/1` |
| 新版数据源下 CCTV13 | `STABLE`、`1920x1080`、position 1330→11758 连续递增、无错误 |
| 帧心跳看门狗（CCTV13 连续 13.5s） | 无 `live.watchdog.trigger`、无 `frame_stalled` 误报，position 667→17590 |
| 离屏暂停 / 回前台 | **未验证**：实机按 HOME 时盒子固件 `sgq` 直接 `Force stopping com.mytv.app`（logcat：`kill process***com.mytv.app`），无法观察 `onStop/onStart`；重新启动后前台 CCTV13 播放正常 |
| 错误分类 / HLS 容器回退 | **未构造实机场景**（需无后缀或 302 到 m3u8 的上游地址）；代码路径随 `build detekt ktlintCheck` 通过，CCTV13 正常路径无误触发 |
| `setSource` 自定义源 → `resetSource` | 自定义源 `channelCount=5` → `resetSource` 297ms 后 `channelCount=48`、sources 回到内置标签（无需重启） |
| 播放失败自动跳台状态 | `cctv17` 无可用线路后自动跳到 `cctv文化精品`，`state.live.autoHops=1` |
| 注意 | 上游源本身仍不稳定：cctv15/cctv16 可短暂 `STABLE 1920x1080` 后 position 归零并报 `E_NO_LINE_AVAILABLE`；cctv17 约 8s 无首帧被看门狗判定失败，随后自动跳到 `cctv文化精品` |

## 覆盖源

设置页 / AI `setSource`、`setSources` 仍可覆盖内置源；`resetSource` 立刻回到默认 4 个内置在线源（`loadRemoteBuiltIn` 镜像/缓存/资产兜底），实测无需重启即可恢复 48 频道。设置页还可对 4 个内置源单独启停、调序与探活（见「设置页频道源管理」）。
