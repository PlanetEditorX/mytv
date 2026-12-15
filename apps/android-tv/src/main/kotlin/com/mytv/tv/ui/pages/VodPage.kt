package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.uiNode
import com.mytv.tv.vod.VodController
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.thread

private data class VodItem(
    val id: String,
    val title: String,
    val year: Int?,
    val summary: String?,
)

private val json = Json { ignoreUnknownKeys = true }

private const val MS_PER_SECOND = 1_000L
private const val SEEK_STEP_MS = 30_000L
private val PROGRESS_WIDTH_DP = 240.dp
private const val PERCENT = 100

private val PROGRESS_HEIGHT_DP = 8.dp
private const val SECONDS_PER_MINUTE = 60L
private const val GRID_WEIGHT = 1.4f
private const val GRID_COLUMNS = 3

private fun progressText(f: Float): String = "${(f * PERCENT).toInt()}%"

@Composable
fun VodPage(controller: VodController) {
    val revision = PluginHost.revision
    val enabledPlugins = remember(revision) { PluginHost.list().filter { it.enabled } }
    val plugin = enabledPlugins.firstOrNull { it.id.contains("demodb") } ?: enabledPlugins.firstOrNull()

    var items by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var selected by remember { mutableStateOf<VodItem?>(null) }
    var episodes by remember { mutableStateOf<List<Int>>(emptyList()) }
    var playUrl by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("加载中…") }
    var playingEpisode by remember { mutableStateOf(0) }

    val playEpisode: (VodItem, Int) -> Unit = { item, index ->
        val pluginId = plugin?.id
        if (pluginId != null) {
            playingEpisode = index
            thread(name = "vod-play") {
                val raw =
                    runCatching {
                        PluginHost.runPlugin(pluginId, "play", """{"id":"${item.id}","episode":$index}""")
                    }.getOrNull()
                val url = raw?.let { parsePlayUrl(it) }
                if (url != null) {
                    playUrl = url
                    val key = "vod:${item.id}:$index"
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        controller.play(url, item.title, key)
                    }
                }
            }
        }
    }

    // 自动连播：本集播完（距结尾 0.8s）切下一集；剧集列表按需重新拉取，兼容 AI 直接 playVod。
    DisposableEffect(controller) {
        controller.onEnded = { itemId, episode ->
            val item = items.firstOrNull { it.id == itemId } ?: VodItem(itemId, itemId, null, null)
            val next = episode + 1
            if (episodes.contains(next)) {
                playEpisode(item, next)
            } else {
                val pluginId = plugin?.id
                if (pluginId != null) {
                    thread(name = "vod-next") {
                        val raw =
                            runCatching {
                                PluginHost.runPlugin(pluginId, "episodes", """{"id":"$itemId"}""")
                            }.getOrNull()
                        val list = parseEpisodes(raw)
                        if (list.contains(next)) {
                            episodes = list
                            playEpisode(item, next)
                        }
                    }
                }
            }
        }
        onDispose { controller.onEnded = null }
    }

    LaunchedEffect(plugin?.id) {
        val id = plugin?.id
        if (id == null) {
            status = "没有已启用的内容插件"
            return@LaunchedEffect
        }
        status = "加载推荐…"
        thread(name = "vod-recommend") {
            val text =
                runCatching { PluginHost.runPlugin(id, "recommend", """{"type":"all","page":1}""") }
                    .getOrElse {
                        status = "推荐失败：${it.message}"
                        return@thread
                    }
            items = parseItems(text)
            status = if (items.isEmpty()) "没有内容" else "共 ${items.size} 部"
        }
    }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.vod" }
            .uiNode(id = "page.vod", role = "PAGE", text = { "影视" }, focusable = false)

    Column(modifier = rootModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
        Text(
            text = "影视",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "插件：${plugin?.name ?: "无"} · $status",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        val playback = controller.state
        if (playback.url != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = playbackLine(playback),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (playback.error == null) MyTvColors.success else MyTvColors.error,
                    modifier =
                        Modifier.uiNode(
                            id = "vod.playback",
                            role = "TEXT",
                            text = { playbackLine(playback) },
                            focusable = false,
                        ),
                )
                PlaybackControl(
                    id = "vod.ctl.pause",
                    label = if (playback.playing) "暂停" else "继续",
                    onSelect = { controller.togglePause() },
                )
                PlaybackControl(
                    id = "vod.ctl.forward",
                    label = "+30s",
                    onSelect = { controller.seekTo(playback.positionMs + SEEK_STEP_MS) },
                )
                if (playback.error != null) {
                    Text(
                        text = "播放失败：${playback.error}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MyTvColors.error,
                        modifier =
                            Modifier.uiNode(
                                id = "vod.error",
                                role = "TEXT",
                                text = { playback.error },
                                focusable = false,
                            ),
                    )
                    PlaybackControl(
                        id = "vod.ctl.retry",
                        label = "重试",
                        onSelect = { controller.retry() },
                    )
                }
                ProgressBar(
                    fraction =
                        if (playback.durationMs > 0) {
                            playback.positionMs.toFloat() / playback.durationMs
                        } else {
                            0f
                        },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xl)) {
            val gridModifier = Modifier.weight(GRID_WEIGHT).fillMaxSize()
            LazyVerticalGrid(
                columns = GridCells.Fixed(GRID_COLUMNS),
                modifier = gridModifier,
                horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
            ) {
                items(items, key = { it.id }) { item ->
                    PosterCard(
                        item = item,
                        selected = item.id == selected?.id,
                        onSelect = {
                            selected = item
                            playUrl = null
                            episodes = emptyList()
                            val pluginId = plugin?.id ?: return@PosterCard
                            thread(name = "vod-episodes") {
                                val text =
                                    runCatching {
                                        PluginHost.runPlugin(pluginId, "episodes", """{"id":"${item.id}"}""")
                                    }.getOrNull()
                                episodes = parseEpisodes(text)
                            }
                        },
                    )
                }
            }

            val detailModifier = Modifier.weight(1f)
            Column(modifier = detailModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                val current = selected
                if (current == null) {
                    Text(
                        text = "选择左侧作品查看详情",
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
                        text = listOfNotNull(current.year?.let { "$it 年" }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.onSurfaceMuted,
                    )
                    Text(
                        text = current.summary ?: "暂无简介",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MyTvColors.onSurfaceMuted,
                    )
                    if (episodes.isNotEmpty()) {
                        Text(
                            text = "选集",
                            style = MaterialTheme.typography.titleSmall,
                            color = MyTvColors.primary,
                            modifier = Modifier.padding(top = MyTvSpacing.sm),
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                            items(episodes) { index ->
                                EpisodeChip(
                                    index = index,
                                    onClick = { playEpisode(current, index) },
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
    val modifier =
        Modifier
            .height(180.dp)
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(MyTvSpacing.md)
            .uiNode(id = "vod.item.${item.id}", role = "LIST_ITEM", text = { item.title }, focused = focused)
    Box(modifier = modifier, contentAlignment = Alignment.BottomStart) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
        )
    }
}

@Composable
private fun EpisodeChip(
    index: Int,
    onClick: () -> Unit,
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
            .width(88.dp)
            .clip(shape)
            .background(MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(vertical = MyTvSpacing.sm)
            .uiNode(id = "vod.episode.$index", role = "BUTTON", text = { "第 $index 集" }, focused = focused)
    Text(
        text = "第 $index 集",
        style = MaterialTheme.typography.labelMedium,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun ProgressBar(fraction: Float) {
    val f = fraction.coerceIn(0f, 1f)
    val trackModifier =
        Modifier
            .width(PROGRESS_WIDTH_DP)
            .height(PROGRESS_HEIGHT_DP)
            .clip(RoundedCornerShape(MyTvRadius.sm))
            .background(MyTvColors.surfaceElevated)
            .uiNode(id = "vod.progress", role = "PROGRESS", text = { progressText(f) }, focusable = false)
    val filledModifier =
        Modifier
            .fillMaxWidth(f)
            .height(PROGRESS_HEIGHT_DP)
            .background(MyTvColors.primary)
    Box(modifier = trackModifier) {
        Box(modifier = filledModifier)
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
    return "播放中：${state.title}  $position / $duration$resume"
}

private fun formatMs(ms: Long): String {
    if (ms <= 0) {
        return "--:--"
    }
    val totalSeconds = ms / MS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return "$minutes:" + seconds.toString().padStart(2, '0')
}

private fun parseItems(raw: String): List<VodItem> {
    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
    val array = obj["items"] as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        VodItem(
            id = id,
            title = item["title"]?.jsonPrimitive?.contentOrNull ?: id,
            year = item["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
            summary = item["summary"]?.jsonPrimitive?.contentOrNull,
        )
    }
}

private fun parseEpisodes(raw: String?): List<Int> {
    if (raw == null) {
        return emptyList()
    }
    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
    val array = obj["episodes"] as? JsonArray ?: return emptyList()
    return array.mapNotNull { (it as? JsonObject)?.get("index")?.jsonPrimitive?.contentOrNull?.toIntOrNull() }
}

private fun parsePlayUrl(raw: String): String? {
    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    return obj["url"]?.jsonPrimitive?.contentOrNull
}
