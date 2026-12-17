package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.AiKeyboardHost
import com.mytv.tv.ui.uiNode
import com.mytv.tv.vod.VodController
import com.mytv.tv.vod.VodHistoryEntry
import com.mytv.tv.vod.VodHistoryStore
import com.mytv.tv.vod.VodHit
import com.mytv.tv.vod.VodItem
import com.mytv.tv.vod.VodLine
import com.mytv.tv.vod.VodPlayMeta
import com.mytv.tv.vod.VodPlaybackState
import com.mytv.tv.vod.VodSearchService
import com.mytv.tv.vod.VodSource
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay
import kotlin.concurrent.thread

private const val MS_PER_SECOND = 1_000L
private const val SEEK_STEP_MS = 30_000L
private const val POSTER_HASH_MASK = 0x7FFFFFFF
private const val POSTER_HUE_SPAN = 360
private const val POSTER_HUE_SHIFT = 36f
private const val POSTER_SAT_TOP = 0.48f
private const val POSTER_SAT_BOTTOM = 0.62f
private const val POSTER_VAL_TOP = 0.72f
private const val POSTER_VAL_BOTTOM = 0.32f
private val PROGRESS_WIDTH_DP = 240.dp
private val SEEK_HEIGHT_DP = 40.dp

private const val OVERLAY_ALPHA = 0.88f
private val ERROR_PANEL_MAX_WIDTH_DP = 560.dp

private val PROGRESS_HEIGHT_DP = 8.dp
private const val SECONDS_PER_MINUTE = 60L
private const val GRID_WEIGHT = 1.4f
private const val GRID_COLUMNS = 3
private const val MAX_LINE_SWITCHES = 3
private const val MAX_SOURCE_SWITCHES = 2
private const val MAX_PLAYABLE_SOURCES = 8
private const val EPISODE_PAGE_SIZE = 50
private const val CONTROLS_IDLE_MS = 5_000L
private const val HISTORY_PREFS = "mytv_vod_search"
private const val HISTORY_KEY = "history"
private const val MAX_HISTORY = 8
private val HOT_WORDS = listOf("电影", "电视剧", "动漫", "综艺", "高分")

@Composable
fun VodPage(
    controller: VodController,
    player: ExoLivePlayer,
) {
    val revision = PluginHost.revision
    val enabledPlugins = remember(revision) { PluginHost.list().filter { it.enabled } }
    val contentPlugins = remember(revision) { VodSearchService.contentPlugins() }

    var keyword by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var activeSource by remember { mutableStateOf<VodSource?>(null) }
    var lines by remember { mutableStateOf<List<VodLine>>(emptyList()) }
    var activeLine by remember { mutableStateOf(0) }
    var playUrl by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("加载中…") }
    var playingEpisode by remember { mutableStateOf(0) }
    var episodePage by remember { mutableStateOf(0) }
    var episodeChipFocused by remember { mutableStateOf(false) }
    var restoreEpisodeFocus by remember { mutableStateOf(false) }
    var lineSwitchAttempts by remember { mutableStateOf(0) }
    var sourceSwitchAttempts by remember { mutableStateOf(0) }
    var searchHits by remember { mutableStateOf<List<VodHit>>(emptyList()) }
    var searchHasMore by remember { mutableStateOf(false) }
    var searchPage by remember { mutableStateOf(1) }
    val appContext = LocalContext.current.applicationContext
    val historyPrefs = remember { appContext.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE) }
    var history by remember { mutableStateOf(loadHistory(historyPrefs)) }
    val historyRevision = controller.historyRevision
    val recent = remember(historyRevision) { VodHistoryStore.recent(appContext) }

    val selected = items.firstOrNull { it.key == selectedKey }
    val episodes = lines.firstOrNull { it.index == activeLine }?.episodes ?: emptyList()
    val episodePageCount = ((episodes.size + EPISODE_PAGE_SIZE - 1) / EPISODE_PAGE_SIZE).coerceAtLeast(1)
    val pageStart = (episodePage * EPISODE_PAGE_SIZE).coerceAtMost((episodes.size - 1).coerceAtLeast(0))
    val pageEpisodes = episodes.drop(pageStart).take(EPISODE_PAGE_SIZE)

    LaunchedEffect(episodes, episodePage) {
        if (episodePage >= episodePageCount) {
            episodePage = episodePageCount - 1
        }
    }

    LaunchedEffect(selectedKey, activeLine) {
        episodePage = 0
        restoreEpisodeFocus = false
    }

    // 自动连播/续播跨页时，选集区跟随到当前播放集所在页；仅浏览翻页不触发（keys 未变）
    LaunchedEffect(playingEpisode, episodes) {
        val index = episodes.indexOf(playingEpisode)
        if (index >= 0) {
            val target = (index / EPISODE_PAGE_SIZE).coerceAtMost(episodePageCount - 1)
            if (target != episodePage) {
                episodePage = target
            }
        }
    }

    // 每页独立滚动状态：翻页后回到该页第 1 集，而不是沿用上一页的横向偏移
    val episodeListState = remember(selectedKey, activeLine, episodePage) { LazyListState() }
    val firstEpisodeFocus = remember(selectedKey, activeLine, episodePage) { FocusRequester() }

    // 翻页焦点处理：焦点原本在选集按钮上时，翻页后落到新页第 1 集；焦点在页码按钮上时保持不动
    val changeEpisodePage: (Int) -> Unit = { target ->
        val nextPage = target.coerceIn(0, episodePageCount - 1)
        if (nextPage != episodePage) {
            restoreEpisodeFocus = episodeChipFocused
            episodePage = nextPage
        }
    }
    LaunchedEffect(episodePage) {
        if (restoreEpisodeFocus) {
            restoreEpisodeFocus = false
            withFrameNanos { }
            runCatching { firstEpisodeFocus.requestFocus() }
        }
    }

    val postPlay: (String, String, String, String, String, Int, Long?) -> Unit =
        { url, title, key, pluginId, itemId, line, startAt ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                controller.play(url, title, key, VodPlayMeta(pluginId, itemId, line), startAt)
            }
        }

    val loadEpisodes: (VodItem, VodSource) -> Unit = { item, source ->
        if (source.playable) {
            thread(name = "vod-episodes") {
                val result = VodSearchService.episodes(source.pluginId, source.itemId)
                if (selectedKey == item.key && activeSource?.itemId == source.itemId) {
                    lines = result.lines
                    activeLine = result.lines.firstOrNull()?.index ?: 0
                }
            }
        }
    }

    val playEpisode: (VodItem, VodSource, Int, Int, Long?, Boolean) -> Unit =
        { item, source, episode, line, startAt, resetAttempts ->
            if (!source.playable) {
                status = "该来源仅提供元数据，无法播放"
            } else {
                playingEpisode = episode
                if (resetAttempts) {
                    lineSwitchAttempts = 0
                    sourceSwitchAttempts = 0
                }
                thread(name = "vod-play") {
                    val result = VodSearchService.play(source.pluginId, source.itemId, episode, line)
                    if (result == null) {
                        status = "播放地址解析失败"
                    } else {
                        playUrl = result.url
                        if (result.line != activeLine) {
                            activeLine = result.line
                        }
                        val key = "vod:${source.itemId}:$episode"
                        postPlay(
                            result.url,
                            item.title,
                            key,
                            source.pluginId,
                            source.itemId,
                            result.line,
                            startAt,
                        )
                    }
                }
            }
        }

    val playRecent: (VodHistoryEntry) -> Unit = { entry ->
        status = "继续播放：${entry.title} 第 ${entry.episode} 集"
        selectedKey = null
        activeSource = null
        lines = emptyList()
        playUrl = null
        thread(name = "vod-recent-play") {
            val result = VodSearchService.play(entry.pluginId, entry.itemId, entry.episode, entry.line)
            if (result == null) {
                status = "续播失败：${entry.title}"
            } else {
                playUrl = result.url
                postPlay(
                    result.url,
                    entry.title,
                    "vod:${entry.itemId}:${entry.episode}",
                    entry.pluginId,
                    entry.itemId,
                    result.line,
                    entry.positionMs,
                )
                status = "继续播放：${entry.title} 第 ${entry.episode} 集（${formatMs(entry.positionMs)}）"
            }
        }
    }

    val findPlayable: (VodItem) -> Unit = { item ->
        status = "用「${item.title}」查找可播放来源…"
        thread(name = "vod-find-playable") {
            val found = VodSearchService.searchPlayable(item.title).hits
            val hits =
                VodSearchService
                    .rankMatches(item.title, item.year, found)
                    .take(MAX_PLAYABLE_SOURCES)
            val extra =
                hits.map { VodSource(it.pluginId, it.pluginName, it.itemId, it.playable) }
                    .distinctBy { it.pluginId + "|" + it.itemId }
            val merged = (item.sources + extra).distinctBy { it.pluginId + "|" + it.itemId }
            val updated = item.copy(sources = merged)
            items = items.map { if (it.key == item.key) updated else it }
            if (selectedKey == item.key) {
                val playable = extra.firstOrNull()
                if (playable == null) {
                    status = "未找到可播放来源"
                } else {
                    activeSource = playable
                    status = "找到 ${extra.size} 个可播放来源"
                    loadEpisodes(updated, playable)
                }
            }
        }
    }

    val enrichFromDouban: (VodItem) -> Unit = { item ->
        val douban = enabledPlugins.firstOrNull { it.id.contains("douban") }
        if (douban != null && (item.summary == null || item.rating == null)) {
            thread(name = "vod-douban-meta") {
                val hits = VodSearchService.searchPlugin(douban, item.title).hits
                val hit = VodSearchService.rankMatches(item.title, item.year, hits).firstOrNull()
                if (hit != null) {
                    val detail = VodSearchService.detail(douban, hit.itemId) ?: hit
                    val updated =
                        item.copy(
                            summary = item.summary ?: detail.summary,
                            rating = item.rating ?: detail.rating,
                            year = item.year ?: detail.year,
                        )
                    items = items.map { if (it.key == item.key) updated else it }
                }
            }
        }
    }

    val selectItem: (VodItem) -> Unit = { item ->
        selectedKey = item.key
        playUrl = null
        lines = emptyList()
        activeLine = 0
        playingEpisode = 0
        lineSwitchAttempts = 0
        sourceSwitchAttempts = 0
        val primary = item.sources.firstOrNull()
        activeSource = primary
        if (primary == null) {
            status = "该条目没有来源"
        } else if (primary.playable) {
            loadEpisodes(item, primary)
            enrichFromDouban(item)
        } else {
            findPlayable(item)
        }
    }

    val recordHistory: (String) -> Unit = { query ->
        history = (listOf(query) + history.filter { it != query }).take(MAX_HISTORY)
        saveHistory(historyPrefs, history)
    }

    val runSearch: (String) -> Unit = { raw ->
        val query = raw.trim()
        if (query.isNotEmpty()) {
            status = "搜索中…"
            selectedKey = null
            activeSource = null
            lines = emptyList()
            playUrl = null
            searchPage = 1
            searchHasMore = false
            searchHits = emptyList()
            thread(name = "vod-search") {
                val result = VodSearchService.searchAll(query, 1)
                searchHits = result.hits
                searchHasMore = result.hasMore
                items = VodSearchService.merge(result.hits)
                recordHistory(query)
                status = "搜索「$query」：${items.size} 部（${result.hits.size} 条来源）"
            }
        }
    }

    val loadMore: () -> Unit = {
        val query = keyword.trim()
        if (query.isNotEmpty() && searchHasMore) {
            val next = searchPage + 1
            status = "加载第 $next 页…"
            thread(name = "vod-search-more") {
                val result = VodSearchService.searchAll(query, next)
                searchHits = searchHits + result.hits
                searchPage = next
                searchHasMore = result.hasMore
                items = VodSearchService.merge(searchHits)
                status = "搜索「$query」：${items.size} 部（已加载第 $next 页）"
            }
        }
    }

    // 自动连播：本集播完（距结尾 0.8s）切下一集；剧集列表按需重新拉取，兼容 AI 直接 playVod。
    DisposableEffect(controller) {
        controller.onEnded = { itemId, episode ->
            val item = items.firstOrNull { it.sources.any { source -> source.itemId == itemId } }
            val source = activeSource ?: item?.sources?.firstOrNull { it.playable }
            if (item != null && source != null) {
                val next = episode + 1
                if (episodes.contains(next)) {
                    playEpisode(item, source, next, activeLine, null, true)
                } else {
                    thread(name = "vod-next") {
                        val result = VodSearchService.episodes(source.pluginId, source.itemId)
                        val line = result.lines.firstOrNull { it.index == activeLine } ?: result.lines.firstOrNull()
                        if (line != null && line.episodes.contains(next)) {
                            lines = result.lines
                            playEpisode(item, source, next, line.index, null, true)
                        }
                    }
                }
            }
        }
        controller.onNeedSwitchLine = { itemId, episode, positionMs ->
            val item = items.firstOrNull { it.sources.any { source -> source.itemId == itemId } }
            val source = activeSource
            if (item != null && source != null) {
                val next = lines.firstOrNull { it.index == activeLine + 1 }
                if (next != null && lineSwitchAttempts < MAX_LINE_SWITCHES) {
                    lineSwitchAttempts += 1
                    activeLine = next.index
                    status = "线路异常，切换线路 ${next.index} 并从 ${formatMs(positionMs)} 续播"
                    playEpisode(item, source, episode, next.index, positionMs, false)
                } else {
                    val alternative =
                        item.sources.firstOrNull { candidate ->
                            candidate.playable &&
                                (candidate.pluginId != source.pluginId || candidate.itemId != source.itemId)
                        }
                    if (alternative != null && sourceSwitchAttempts < MAX_SOURCE_SWITCHES) {
                        sourceSwitchAttempts += 1
                        lineSwitchAttempts = 0
                        activeSource = alternative
                        lines = emptyList()
                        activeLine = 0
                        status = "线路已用尽，切换来源：${alternative.pluginName}（从 ${formatMs(positionMs)} 续播）"
                        thread(name = "vod-source-switch") {
                            val result = VodSearchService.episodes(alternative.pluginId, alternative.itemId)
                            val line = result.lines.firstOrNull()?.index ?: 1
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                lines = result.lines
                                activeLine = line
                                playEpisode(item, alternative, episode, line, positionMs, false)
                            }
                        }
                    } else {
                        status = "线路与备用来源均不可用：${item.title}"
                    }
                }
            }
        }
        onDispose {
            controller.onEnded = null
            controller.onNeedSwitchLine = null
        }
    }

    val recommendPluginKey = remember(contentPlugins) { contentPlugins.joinToString(",") { it.id } }
    LaunchedEffect(recommendPluginKey) {
        if (contentPlugins.isEmpty()) {
            status = "没有已启用的内容插件"
            return@LaunchedEffect
        }
        status = "加载推荐…"
        thread(name = "vod-recommend") {
            val merged = VodSearchService.recommendAll()
            items = merged
            searchHits = emptyList()
            searchHasMore = false
            searchPage = 1
            status =
                if (merged.isEmpty()) {
                    "没有内容"
                } else {
                    "共 ${merged.size} 部 · ${contentPlugins.size} 个插件混排"
                }
        }
    }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.vod" }
            .uiNode(id = "page.vod", role = "PAGE", text = { "影视" }, focusable = false)

    // 播放中：整页切成播放器（视频 + 底部控制条 + 错误重试浮层），退出后回到浏览/搜索。
    val playback = controller.state
    if (playback.url != null) {
        Column(modifier = rootModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
            Text(
                text = "影视",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
            Text(
                text = "正在播放 · $status",
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier =
                    Modifier.uiNode(
                        id = "vod.status",
                        role = "TEXT",
                        text = { status },
                        focusable = false,
                    ),
            )
            VodPlayerPanel(
                state = playback,
                player = player,
                showNextLine = lines.size > 1 && selected != null && activeSource != null,
                actions =
                    VodPlayerActions(
                        wakeRevision = controller.inputRevision,
                        onSeek = { controller.seekTo(it) },
                        onTogglePause = { controller.togglePause() },
                        onRetry = {
                            val source = activeSource
                            val current = selected
                            if (source != null && current != null && source.playable) {
                                playEpisode(
                                    current,
                                    source,
                                    playingEpisode.coerceAtLeast(1),
                                    activeLine,
                                    controller.state.positionMs,
                                    false,
                                )
                            } else {
                                controller.retry()
                            }
                        },
                        onNextLine = {
                            val current = selected
                            val source = activeSource
                            val next = lines.firstOrNull { it.index == activeLine + 1 }
                            if (current != null && source != null && next != null) {
                                activeLine = next.index
                                playEpisode(
                                    current,
                                    source,
                                    playingEpisode.coerceAtLeast(1),
                                    next.index,
                                    controller.state.positionMs,
                                    false,
                                )
                            }
                        },
                        onClose = {
                            playUrl = null
                            controller.close()
                        },
                    ),
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    Column(modifier = rootModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.lg),
        ) {
            Text(
                text = "影视",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
        }
        Text(
            text =
                if (contentPlugins.isEmpty()) {
                    "插件：无 · $status"
                } else {
                    "插件：${contentPlugins.joinToString("/") { it.name }} · $status"
                },
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier =
                Modifier.uiNode(
                    id = "vod.status",
                    role = "TEXT",
                    text = { status },
                    focusable = false,
                ),
        )
        if (recent.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                ) {
                    Text(
                        text = "继续观看",
                        style = MaterialTheme.typography.titleSmall,
                        color = MyTvColors.primary,
                    )
                    PlaybackControl(
                        id = "vod.recent.clear",
                        label = "清空",
                        onSelect = { controller.clearHistory() },
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                    items(recent.size, key = { "recent.$it" }) { index ->
                        RecentChip(
                            index = index,
                            entry = recent[index],
                            onSelect = { playRecent(recent[index]) },
                        )
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xl)) {
            Column(
                modifier = Modifier.weight(GRID_WEIGHT).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                ) {
                    SystemTextField(
                        spec =
                            SystemTextFieldSpec(
                                nodeId = "vod.searchField",
                                label = "搜索",
                                prefix = "vod.key",
                                variant = AiKeyboardHost.Variant.VOD,
                                placeholder = "点击搜索影视…",
                                hint = "按确定 / 点击后用系统输入法输入，或用 AI 搜索",
                            ),
                        value = keyword,
                        onValueChange = { keyword = it },
                        onSubmit = { runSearch(it) },
                        modifier = Modifier.width(SEARCH_WIDTH_DP),
                    )
                    PlaybackControl(id = "vod.search", label = "搜索", onSelect = { runSearch(keyword) })
                    if (searchHasMore) {
                        PlaybackControl(id = "vod.more", label = "加载更多", onSelect = loadMore)
                    }
                }
                if (history.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                        item(key = "history.label") {
                            Text(
                                text = "历史",
                                style = MaterialTheme.typography.labelSmall,
                                color = MyTvColors.onSurfaceMuted,
                                modifier = Modifier.padding(end = MyTvSpacing.xs, top = MyTvSpacing.sm),
                            )
                        }
                        items(history.size, key = { "history.$it" }) { index ->
                            val query = history[index]
                            HistoryChip(
                                index = index,
                                label = query,
                                onSelect = {
                                    keyword = query
                                    runSearch(query)
                                },
                            )
                        }
                        item(key = "history.clear") {
                            PlaybackControl(
                                id = "vod.history.clear",
                                label = "清空",
                                onSelect = {
                                    history = emptyList()
                                    saveHistory(historyPrefs, history)
                                },
                            )
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                    item(key = "hot.label") {
                        Text(
                            text = "热词",
                            style = MaterialTheme.typography.labelSmall,
                            color = MyTvColors.onSurfaceMuted,
                            modifier = Modifier.padding(end = MyTvSpacing.xs, top = MyTvSpacing.sm),
                        )
                    }
                    items(HOT_WORDS.size, key = { "hot.$it" }) { index ->
                        val word = HOT_WORDS[index]
                        HotWordChip(
                            index = index,
                            label = word,
                            onSelect = {
                                keyword = word
                                runSearch(word)
                            },
                        )
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(GRID_COLUMNS),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
                ) {
                    items(items, key = { it.key }) { item ->
                        PosterCard(
                            item = item,
                            selected = item.key == selectedKey,
                            onSelect = { selectItem(item) },
                        )
                    }
                }
            }

            val detailModifier = Modifier.weight(1f)
            Column(modifier = detailModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                val current = selected
                if (current == null) {
                    Text(
                        text = "选择左侧作品查看详情，或输入关键词跨插件搜索",
                        style = MaterialTheme.typography.titleMedium,
                        color = MyTvColors.onSurfaceMuted,
                    )
                } else {
                    Text(
                        text = current.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MyTvColors.onSurface,
                        modifier =
                            Modifier.uiNode(
                                id = "vod.detail",
                                role = "TEXT",
                                text = { current.title },
                                focusable = false,
                            ),
                    )
                    Text(
                        text = metaLine(current),
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.onSurfaceMuted,
                        modifier =
                            Modifier.uiNode(
                                id = "vod.meta",
                                role = "TEXT",
                                text = { metaLine(current) },
                                focusable = false,
                            ),
                    )
                    Text(
                        text = current.summary ?: "暂无简介",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MyTvColors.onSurfaceMuted,
                    )
                    SourceRow(
                        sources = current.sources,
                        active = activeSource,
                        onSelect = { source ->
                            activeSource = source
                            playUrl = null
                            if (source.playable) {
                                loadEpisodes(current, source)
                            } else {
                                findPlayable(current)
                            }
                        },
                    )
                    if (lines.size > 1) {
                        Text(
                            text = "线路",
                            style = MaterialTheme.typography.titleSmall,
                            color = MyTvColors.primary,
                            modifier = Modifier.padding(top = MyTvSpacing.sm),
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                            items(lines, key = { it.index }) { line ->
                                LineChip(
                                    line = line,
                                    selected = line.index == activeLine,
                                    onSelect = {
                                        activeLine = line.index
                                        val source = activeSource
                                        if (source != null && playingEpisode > 0) {
                                            playEpisode(
                                                current,
                                                source,
                                                playingEpisode,
                                                line.index,
                                                controller.state.positionMs,
                                                true,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (episodes.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                        ) {
                            Text(
                                text = "选集",
                                style = MaterialTheme.typography.titleSmall,
                                color = MyTvColors.primary,
                                modifier = Modifier.padding(top = MyTvSpacing.sm),
                            )
                            Text(
                                text = "共 ${episodes.size} 集",
                                style = MaterialTheme.typography.labelSmall,
                                color = MyTvColors.onSurfaceMuted,
                                modifier =
                                    Modifier
                                        .padding(top = MyTvSpacing.sm)
                                        .uiNode(
                                            id = "vod.episodes.count",
                                            role = "TEXT",
                                            text = { "共 ${episodes.size} 集" },
                                            focusable = false,
                                        ),
                            )
                            if (episodePageCount > 1) {
                                Text(
                                    text = "第 ${episodePage + 1}/$episodePageCount 页",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MyTvColors.onSurfaceMuted,
                                    modifier =
                                        Modifier
                                            .padding(top = MyTvSpacing.sm)
                                            .uiNode(
                                                id = "vod.episodes.page",
                                                role = "TEXT",
                                                text = { "第 ${episodePage + 1}/$episodePageCount 页" },
                                                focusable = false,
                                            ),
                                )
                                PlaybackControl(
                                    id = "vod.episodes.prev",
                                    label = "上一页",
                                    onSelect = { changeEpisodePage(episodePage - 1) },
                                )
                                PlaybackControl(
                                    id = "vod.episodes.next",
                                    label = "下一页",
                                    onSelect = { changeEpisodePage(episodePage + 1) },
                                )
                            }
                        }
                        LazyRow(
                            state = episodeListState,
                            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                        ) {
                            items(pageEpisodes) { index ->
                                EpisodeChip(
                                    index = index,
                                    playing = index == playingEpisode,
                                    focusRequester =
                                        if (index == pageEpisodes.firstOrNull()) firstEpisodeFocus else null,
                                    onFocusChanged = { episodeChipFocused = it },
                                    onClick = {
                                        val source = activeSource ?: return@EpisodeChip
                                        playEpisode(current, source, index, activeLine, null, true)
                                    },
                                )
                            }
                        }
                    }
                    if (playUrl != null) {
                        Text(
                            text = "播放地址：$playUrl",
                            style = MaterialTheme.typography.labelSmall,
                            color = MyTvColors.success,
                            modifier =
                                Modifier
                                    .padding(top = MyTvSpacing.md)
                                    .uiNode(
                                        id = "vod.playResult",
                                        role = "TEXT",
                                        text = { playUrl },
                                        focusable = false,
                                    ),
                        )
                    }
                }
            }
        }
    }
}

private data class VodPlayerActions(
    val wakeRevision: Int,
    val onSeek: (Long) -> Unit,
    val onTogglePause: () -> Unit,
    val onRetry: () -> Unit,
    val onNextLine: () -> Unit,
    val onClose: () -> Unit,
)

@Composable
private fun VodPlayerPanel(
    state: VodPlaybackState,
    player: ExoLivePlayer,
    showNextLine: Boolean,
    actions: VodPlayerActions,
    modifier: Modifier = Modifier,
) {
    var controlsVisible by remember { mutableStateOf(true) }

    LaunchedEffect(state.playing, state.error, controlsVisible) {
        if (controlsVisible && state.playing && state.error == null) {
            delay(CONTROLS_IDLE_MS)
            controlsVisible = false
        }
    }
    LaunchedEffect(actions.wakeRevision) {
        controlsVisible = true
    }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(MyTvRadius.md))
                .background(Color.Black)
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        controlsVisible = true
                    }
                    if (event.type == KeyEventType.KeyUp && event.key == Key.Back) {
                        actions.onClose()
                        true
                    } else {
                        false
                    }
                }
                .uiNode(id = "vod.player", role = "PAGE", text = { "影视播放" }, focusable = false),
    ) {
        AndroidView(
            factory = { context -> player.surfaceView(context) },
            modifier = Modifier.fillMaxSize(),
        )
        if (controlsVisible) {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(MyTvColors.surface.copy(alpha = OVERLAY_ALPHA))
                        .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                ) {
                    Text(
                        text = playbackLine(state),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.error == null) MyTvColors.success else MyTvColors.error,
                        modifier =
                            Modifier.uiNode(
                                id = "vod.playback",
                                role = "TEXT",
                                text = { playbackLine(state) },
                                focusable = false,
                            ),
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    PlaybackControl(id = "vod.ctl.close", label = "返回列表", onSelect = actions.onClose)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
                ) {
                    SeekBar(
                        positionMs = state.positionMs,
                        durationMs = state.durationMs,
                        onSeek = actions.onSeek,
                    )
                    PlaybackControl(
                        id = "vod.ctl.back",
                        label = "-30s",
                        onSelect = { actions.onSeek((state.positionMs - SEEK_STEP_MS).coerceAtLeast(0)) },
                    )
                    PlaybackControl(
                        id = "vod.ctl.pause",
                        label = if (state.playing) "暂停" else "继续",
                        onSelect = actions.onTogglePause,
                    )
                    PlaybackControl(
                        id = "vod.ctl.forward",
                        label = "+30s",
                        onSelect = { actions.onSeek(state.positionMs + SEEK_STEP_MS) },
                    )
                }
            }
        } else {
            Text(
                text = playbackLine(state),
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.success,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(MyTvSpacing.md)
                        .clip(RoundedCornerShape(MyTvRadius.sm))
                        .background(MyTvColors.surface.copy(alpha = OVERLAY_ALPHA))
                        .padding(horizontal = MyTvSpacing.sm, vertical = MyTvSpacing.xs)
                        .uiNode(
                            id = "vod.playback",
                            role = "TEXT",
                            text = { playbackLine(state) },
                            focusable = false,
                        ),
            )
        }
        if (state.error != null) {
            VodErrorPanel(
                message = state.error,
                showNextLine = showNextLine,
                actions = actions,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun VodErrorPanel(
    message: String,
    showNextLine: Boolean,
    actions: VodPlayerActions,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(MyTvRadius.md)
    Column(
        modifier =
            modifier
                .widthIn(max = ERROR_PANEL_MAX_WIDTH_DP)
                .clip(shape)
                .background(MyTvColors.surface.copy(alpha = OVERLAY_ALPHA))
                .border(MyTvFocus.ringWidth, MyTvColors.error, shape)
                .padding(MyTvSpacing.lg)
                .uiNode(id = "vod.error.root", role = "PANEL", text = { "播放失败" }, focusable = false),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
    ) {
        Text(
            text = "播放失败",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.error,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier =
                Modifier.uiNode(
                    id = "vod.error",
                    role = "TEXT",
                    text = { message },
                    focusable = false,
                ),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            PlaybackControl(id = "vod.ctl.retry", label = "重试", onSelect = actions.onRetry)
            if (showNextLine) {
                PlaybackControl(id = "vod.ctl.nextLine", label = "下一条线路", onSelect = actions.onNextLine)
            }
        }
    }
}

@Composable
private fun PosterCard(
    item: VodItem,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val palette = posterPalette(item.key)
    val modifier =
        Modifier
            .height(228.dp)
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .uiNode(
                id = "vod.item.${item.sources.firstOrNull()?.itemId ?: item.key}",
                role = "LIST_ITEM",
                text = { item.title },
                focused = focused,
            )
    Column(modifier = modifier) {
        // 渐变海报占位：mock cover 均为不可达地址，改用按 key 稳定配色 + 标题首字模拟海报，
        // 真机必可见且无新增图片依赖；插件若后续提供可达 cover 可在此替换为 AsyncImage。
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(Brush.verticalGradient(listOf(palette.first, palette.second))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.title.take(1),
                style = MaterialTheme.typography.displayMedium,
                color = Color.White,
            )
        }
        Column(modifier = Modifier.padding(MyTvSpacing.md)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MyTvColors.onSurface,
                maxLines = 1,
            )
            Text(
                text = posterMetaLine(item),
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                maxLines = 1,
            )
        }
    }
}

/** 按标题 key 生成稳定的海报渐变色（同 key 每次启动颜色一致），色相分散、饱和度柔和。 */
private fun posterPalette(key: String): Pair<Color, Color> {
    val hash = key.hashCode() and POSTER_HASH_MASK
    val hue = (hash % POSTER_HUE_SPAN).toFloat()
    val top = Color.hsv(hue, POSTER_SAT_TOP, POSTER_VAL_TOP)
    val bottom = Color.hsv((hue + POSTER_HUE_SHIFT) % POSTER_HUE_SPAN, POSTER_SAT_BOTTOM, POSTER_VAL_BOTTOM)
    return top to bottom
}

/** 海报卡副标题：年份 · 评分 · N 个来源（只展示已有数据）。 */
private fun posterMetaLine(item: VodItem): String {
    val parts = mutableListOf<String>()
    item.year?.let { parts.add("$it") }
    item.rating?.let { if (it > 0) parts.add("★ $it") }
    parts.add("${item.sources.size} 个来源")
    return parts.joinToString(" · ")
}

@Composable
private fun EpisodeChip(
    index: Int,
    onClick: () -> Unit,
    playing: Boolean = false,
    focusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else if (playing) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.primary, shape)
        } else {
            Modifier
        }
    val modifier =
        Modifier
            .width(88.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(shape)
            .background(if (playing) MyTvColors.primary.copy(alpha = 0.22f) else MyTvColors.surface)
            .then(ring)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .clickable(onClick = onClick)
            .padding(vertical = MyTvSpacing.sm)
            .uiNode(
                id = "vod.episode.$index",
                role = "BUTTON",
                text = { if (playing) "第 $index 集 · 正在播放" else "第 $index 集" },
                focused = focused,
            )
    Text(
        text = if (playing) "▶ $index" else "第 $index 集",
        style = MaterialTheme.typography.labelMedium,
        color = if (playing) MyTvColors.primary else MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun LineChip(
    line: VodLine,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val modifier =
        Modifier
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = "vod.line.${line.index}",
                role = "BUTTON",
                text = { line.name },
                focused = focused,
            )
    Text(
        text = line.name,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) MyTvColors.primary else MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun SourceRow(
    sources: List<VodSource>,
    active: VodSource?,
    onSelect: (VodSource) -> Unit,
) {
    if (sources.isEmpty()) {
        return
    }
    Text(
        text = "来源",
        style = MaterialTheme.typography.titleSmall,
        color = MyTvColors.primary,
        modifier = Modifier.padding(top = MyTvSpacing.sm),
    )
    LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
        items(sources, key = { it.pluginId + "|" + it.itemId }) { source ->
            SourceChip(
                source = source,
                selected = source.pluginId == active?.pluginId && source.itemId == active?.itemId,
                onSelect = { onSelect(source) },
            )
        }
    }
}

@Composable
private fun SourceChip(
    source: VodSource,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val suffix = if (source.playable) "" else "（仅元数据）"
    val label = source.pluginName + suffix
    val modifier =
        Modifier
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .border(
                if (focused) MyTvFocus.ringWidth else SEARCH_BORDER,
                if (focused) MyTvColors.focusRing else MyTvColors.surfaceElevated,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = "vod.source.${source.pluginId}",
                role = "BUTTON",
                text = { label },
                focused = focused,
            )
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) MyTvColors.primary else MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val label = "${formatMs(positionMs)} / ${formatMs(durationMs)}"
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val modifier =
        Modifier
            .width(PROGRESS_WIDTH_DP)
            .height(SEEK_HEIGHT_DP)
            .clip(shape)
            .background(MyTvColors.surfaceElevated)
            .then(
                if (focused) {
                    Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyUp) {
                    return@onKeyEvent false
                }
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSeek((positionMs - SEEK_STEP_MS).coerceAtLeast(0))
                        true
                    }
                    Key.DirectionRight -> {
                        val max = if (durationMs > 0) durationMs else positionMs + SEEK_STEP_MS
                        onSeek((positionMs + SEEK_STEP_MS).coerceAtMost(max))
                        true
                    }
                    else -> false
                }
            }
            .clickable(onClick = {})
            .uiNode(id = "vod.progress", role = "SLIDER", text = { label }, focused = focused)
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(fraction)
                    .height(PROGRESS_HEIGHT_DP)
                    .background(MyTvColors.primary),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurface,
            modifier = Modifier.padding(horizontal = MyTvSpacing.xs),
        )
    }
}

@Composable
private fun PlaybackControl(
    id: String,
    label: String,
    onSelect: () -> Unit,
) {
    val modifier =
        Modifier
            .clip(RoundedCornerShape(MyTvRadius.sm))
            .background(MyTvColors.surfaceElevated)
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.xs)
            .uiNode(id = id, role = "BUTTON", text = { label })
    Text(text = label, style = MaterialTheme.typography.labelMedium, color = MyTvColors.onSurface, modifier = modifier)
}

private fun playbackLine(state: com.mytv.tv.vod.VodPlaybackState): String {
    val position = formatMs(state.positionMs)
    val duration = formatMs(state.durationMs)
    val resume = if (state.resumeFromMs > 0) "（从 " + formatMs(state.resumeFromMs) + " 续播）" else ""
    val line = if (state.line > 0) " · 线路 ${state.line}" else ""
    return "播放中：${state.title}  $position / $duration$resume$line"
}

private fun metaLine(item: VodItem): String {
    val parts = mutableListOf<String>()
    item.year?.let { parts.add("$it 年") }
    item.rating?.let { if (it > 0) parts.add("评分 $it") }
    item.sources.firstOrNull()?.let { parts.add("来源 ${it.pluginName}") }
    return parts.joinToString(" · ")
}

internal fun formatMs(ms: Long): String {
    if (ms <= 0) {
        return "--:--"
    }
    val totalSeconds = ms / MS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return "$minutes:" + seconds.toString().padStart(2, '0')
}

private fun loadHistory(prefs: android.content.SharedPreferences): List<String> =
    prefs
        .getString(HISTORY_KEY, "")
        ?.split("\n")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()

private fun saveHistory(
    prefs: android.content.SharedPreferences,
    history: List<String>,
) {
    prefs.edit().putString(HISTORY_KEY, history.joinToString("\n")).apply()
}

private val SEARCH_WIDTH_DP = 360.dp
private val SEARCH_BORDER = 1.dp
