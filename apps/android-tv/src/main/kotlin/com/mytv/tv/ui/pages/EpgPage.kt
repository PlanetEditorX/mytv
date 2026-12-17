package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import com.mytv.core.epg.EpgEntry
import com.mytv.core.epg.EpgGuide
import com.mytv.feature.live.LiveChannelSummary
import com.mytv.feature.live.LiveUiState
import com.mytv.tv.epg.EpgDemo
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

private const val CLOCK_TICK_MS = 30_000L
private const val AUTO_REFRESH_MS = 30 * 60 * 1_000L
private const val DAY_MS = 24 * 60 * 60 * 1_000L
private const val LEFT_WEIGHT = 0.9f
private const val RIGHT_WEIGHT = 1.3f
private const val MAX_DAY_OFFSET = 1

/**
 * 节目单页：左侧频道，右侧当天节目时间轴。
 *
 * 数据源：`EpgHost.guide`（setEpg 配置的真实 XMLTV）优先，未配置时用 [EpgDemo] 按频道合成占位节目。
 * 点击频道/节目切到该频道并跳回直播页；每 30 分钟自动刷新一次远程 EPG，另有手动「刷新」。
 */
@Composable
fun EpgPage(
    state: LiveUiState,
    onWatchChannel: (String) -> Unit,
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var status by remember { mutableStateOf("") }
    var selectedChannelId by remember { mutableStateOf<String?>(null) }
    var dayOffset by remember { mutableStateOf(0) }
    val guide = EpgHost.guide
    val demoGuide = remember(state.channels.size, nowMs / CLOCK_TICK_MS) { EpgDemo.build(state.channels, nowMs) }
    // 真实 EPG 只覆盖部分频道时，其余频道用演示节目兜底，避免整页空白。
    val effectiveGuide =
        remember(guide, demoGuide) {
            if (guide.size == 0) {
                demoGuide
            } else {
                EpgGuide(
                    state.channels.flatMap { channel ->
                        guide.forChannel(channel.id).ifEmpty { demoGuide.forChannel(channel.id) }
                    },
                )
            }
        }
    val activeChannelId =
        selectedChannelId?.takeIf { id -> state.channels.any { it.id == id } }
            ?: state.selectedChannelId
            ?: state.channels.firstOrNull()?.id
    val day = EpgDay(dayOffset, dayStartMs(nowMs, dayOffset), nowMs)

    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_TICK_MS)
            nowMs = System.currentTimeMillis()
        }
    }

    // 配置了远程 EPG 时每 30 分钟自动刷新一次（启动时 EpgHost 已读本地缓存）。
    LaunchedEffect(Unit) {
        while (true) {
            delay(AUTO_REFRESH_MS)
            val urls = EpgHost.savedUrls()
            if (urls.isEmpty()) {
                continue
            }
            status = "自动刷新节目单…"
            thread(name = "epg-auto-refresh") {
                val summary =
                    runCatching {
                        val results = EpgHost.refreshAll(urls)
                        EpgHost.formatSummary(results, EpgHost.guide.size, EpgHost.droppedDuplicates)
                    }.getOrNull()
                status = if (summary == null) "自动刷新失败，继续使用上次数据" else "已自动刷新：$summary"
            }
        }
    }

    val refresh: () -> Unit = {
        val urls = EpgHost.savedUrls()
        if (urls.isEmpty()) {
            status = "未配置 EPG 地址，可在「设置 → 影视与节目单」配置"
        } else {
            status = "刷新节目单…"
            thread(name = "epg-refresh") {
                val summary =
                    runCatching {
                        val results = EpgHost.refreshAll(urls)
                        EpgHost.formatSummary(results, EpgHost.guide.size, EpgHost.droppedDuplicates)
                    }.getOrNull()
                status = if (summary == null) "刷新失败，继续使用上次数据" else "已刷新：$summary"
            }
        }
    }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.epg" }
            .uiNode(id = "page.epg", role = "PAGE", text = { "节目单" }, focusable = false)

    Column(modifier = rootModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        ) {
            Text(
                text = "节目单",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
            Text(
                text = "来源：${EpgHost.sourceLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier =
                    Modifier.uiNode(
                        id = "epg.source",
                        role = "TEXT",
                        text = { EpgHost.sourceLabel },
                        focusable = false,
                    ),
            )
            ActionChip(id = "epg.refresh", label = "刷新", onSelect = refresh)
            ActionChip(
                id = "epg.day.prev",
                label = "前一天",
                onSelect = { dayOffset = (dayOffset - 1).coerceAtLeast(-MAX_DAY_OFFSET) },
            )
            ActionChip(id = "epg.day.today", label = "今天", onSelect = { dayOffset = 0 })
            ActionChip(
                id = "epg.day.next",
                label = "后一天",
                onSelect = { dayOffset = (dayOffset + 1).coerceAtMost(MAX_DAY_OFFSET) },
            )
            Text(
                text = dayLabel(nowMs, dayOffset),
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurface,
                modifier =
                    Modifier.uiNode(
                        id = "epg.day.label",
                        role = "TEXT",
                        text = { dayLabel(nowMs, dayOffset) },
                        focusable = false,
                    ),
            )
            if (status.isNotEmpty()) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                    modifier =
                        Modifier.uiNode(
                            id = "epg.status",
                            role = "TEXT",
                            text = { status },
                            focusable = false,
                        ),
                )
            }
        }
        EpgHost.offsetWarning?.let { warning ->
            Text(
                text = warning,
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.warning,
                modifier =
                    Modifier.uiNode(
                        id = "epg.warning",
                        role = "TEXT",
                        text = { warning },
                        focusable = false,
                    ),
            )
        }
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.lg),
        ) {
            Column(
                modifier = Modifier.weight(LEFT_WEIGHT).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                Text(
                    text = "频道（${state.channels.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MyTvColors.primary,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
                    contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
                ) {
                    items(items = state.channels, key = { it.id }) { channel ->
                        ChannelRow(
                            channel = channel,
                            guide = effectiveGuide,
                            day = day,
                            selected = channel.id == activeChannelId,
                            onClick = {
                                selectedChannelId = channel.id
                                onWatchChannel(channel.id)
                            },
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.weight(RIGHT_WEIGHT).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                val channel = state.channels.firstOrNull { it.id == activeChannelId }
                Text(
                    text = channel?.let { "${dayLabel(nowMs, dayOffset)} · ${it.name}" } ?: dayLabel(nowMs, dayOffset),
                    style = MaterialTheme.typography.titleSmall,
                    color = MyTvColors.primary,
                )
                val programmes =
                    remember(activeChannelId, effectiveGuide, day.startMs) {
                        activeChannelId?.let { dayProgrammes(effectiveGuide, it, day.startMs) }.orEmpty()
                    }
                if (programmes.isEmpty()) {
                    Text(
                        text = "暂无节目单（可在「设置 → 影视与节目单」配置 EPG 地址）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MyTvColors.onSurfaceMuted,
                        modifier = Modifier.padding(top = MyTvSpacing.md),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
                        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
                    ) {
                        items(items = programmes, key = { it.startMs }) { entry ->
                            ProgrammeRow(
                                channelId = activeChannelId.orEmpty(),
                                entry = entry,
                                nowMs = nowMs,
                                onClick = { activeChannelId?.let(onWatchChannel) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class EpgDay(
    val offset: Int,
    val startMs: Long,
    val nowMs: Long,
) {
    val showingToday: Boolean
        get() = offset == 0
}

@Composable
private fun ChannelRow(
    channel: LiveChannelSummary,
    guide: EpgGuide,
    day: EpgDay,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val showingToday = day.showingToday
    val current = if (showingToday) guide.currentAt(channel.id, day.nowMs) else null
    val next = if (showingToday) guide.nextAt(channel.id, day.nowMs) else null
    val dayEntries =
        remember(channel.id, guide, day.startMs) {
            guide.forChannel(channel.id).filter { it.startMs < day.startMs + DAY_MS && it.stopMs > day.startMs }
        }
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(
                if (focused) {
                    Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = "epg.channel.${channel.id}",
                role = "LIST_ITEM",
                text = { channel.name },
                focused = focused,
            )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = channel.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MyTvColors.primary else MyTvColors.onSurface,
        )
        Text(
            text =
                if (showingToday) {
                    current?.let { "正在播出：${it.title}" } ?: "正在播出：--"
                } else {
                    dayEntries.firstOrNull()?.let { "首档：${it.title}" } ?: "当日无节目"
                },
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
            maxLines = 1,
        )
        Text(
            text =
                if (showingToday) {
                    next?.let { "下一档：${it.title}" } ?: "下一档：--"
                } else {
                    "当日共 ${dayEntries.size} 档"
                },
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun ProgrammeRow(
    channelId: String,
    entry: EpgEntry,
    nowMs: Long,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val live = nowMs >= entry.startMs && nowMs < entry.stopMs
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (live) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(
                if (focused) {
                    Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = "epg.programme.$channelId.${entry.startMs}",
                role = "LIST_ITEM",
                text = { entry.title },
                focused = focused,
            )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            Text(
                text = "${formatClock(entry.startMs)} - ${formatClock(entry.stopMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = if (live) MyTvColors.success else MyTvColors.onSurfaceMuted,
            )
            if (live) {
                Text(
                    text = "正在播出",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.success,
                )
            }
        }
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (live) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
            maxLines = 2,
        )
        entry.description?.let { description ->
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun ActionChip(
    id: String,
    label: String,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val modifier =
        Modifier
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.surface)
            .border(
                if (focused) MyTvFocus.ringWidth else 1.dp,
                if (focused) MyTvColors.focusRing else MyTvColors.surfaceElevated,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(id = id, role = "BUTTON", text = { label }, focused = focused)
    Text(text = label, style = MaterialTheme.typography.labelMedium, color = MyTvColors.onSurface, modifier = modifier)
}

/** 所选日期（含跨日节目）：与 [dayStart] 起一天内有交集的条目，按开始时间排序。 */
private fun dayProgrammes(
    guide: EpgGuide,
    channelId: String,
    dayStart: Long,
): List<EpgEntry> {
    val dayEnd = dayStart + DAY_MS
    return guide
        .forChannel(channelId)
        .filter { it.startMs < dayEnd && it.stopMs > dayStart }
        .sortedBy { it.startMs }
}

private fun dayStartMs(
    nowMs: Long,
    dayOffset: Int,
): Long {
    val zone = ZoneId.systemDefault()
    return Instant
        .ofEpochMilli(nowMs)
        .atZone(zone)
        .toLocalDate()
        .plusDays(dayOffset.toLong())
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()
}

private fun dayLabel(
    nowMs: Long,
    dayOffset: Int,
): String {
    val name =
        when (dayOffset) {
            -1 -> "昨天"
            0 -> "今天"
            1 -> "明天"
            else -> null
        }
    val date = Instant.ofEpochMilli(dayStartMs(nowMs, dayOffset)).atZone(ZoneId.systemDefault()).format(DAY_FORMAT)
    return if (name == null) date else "$name · $date"
}

private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd E")

private fun formatClock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(CLOCK_FORMAT)
