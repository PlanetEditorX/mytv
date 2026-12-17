package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.core.epg.EpgEntry
import com.mytv.core.epg.EpgGuide
import com.mytv.core.live.SupervisorPhase
import com.mytv.feature.live.LiveChannelSummary
import com.mytv.feature.live.LiveUiState
import com.mytv.platform.player.LivePlayer
import com.mytv.tv.epg.EpgDemo
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.live.LiveController
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay

private const val EPG_REFRESH_MS = 30_000L
private const val WEBVIEW_PREFIX = "webview://"
private val PANEL_WIDTH_DP = 440.dp
private const val PANEL_ALPHA = 0.9f
private const val INFO_ALPHA = 0.72f

private data class LiveActions(
    val onToggleScope: () -> Unit,
    val onSelectChannel: (String) -> Unit,
    val onTogglePanel: () -> Unit,
)

private data class ChannelInfo(
    val state: LiveUiState,
    val channel: LiveChannelSummary?,
    val current: EpgEntry?,
    val next: EpgEntry?,
)

/**
 * 直播主页：视频铺满内容区，左侧半透明频道面板 + 顶部频道/节目单信息 + 底部节目进度。
 * 换台时中央显示加载卡片（台名/线路/阶段 + 目标频道正在播出节目），就绪后自动还原。
 */
@Composable
fun LivePage(
    controller: LiveController,
    state: LiveUiState,
    player: LivePlayer,
    onToggleChannelScope: () -> Unit = {},
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var panelVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(EPG_REFRESH_MS)
            nowMs = System.currentTimeMillis()
        }
    }
    // 首次进入且还没选台时，自动播放当前列表第一个频道（默认就是直播画面，而不是停在选择提示）。
    LaunchedEffect(state.channels) {
        if (state.selectedChannelId == null && state.channels.isNotEmpty()) {
            controller.selectChannel(state.channels.first().id)
        }
    }
    val guide = liveGuide(state, nowMs)
    val current = state.selectedChannelId?.let { guide.currentAt(it, nowMs) }
    val next = state.selectedChannelId?.let { guide.nextAt(it, nowMs) }
    val channel = state.channels.firstOrNull { it.id == state.selectedChannelId }
    val actions =
        LiveActions(
            onToggleScope = onToggleChannelScope,
            onSelectChannel = { controller.selectChannel(it) },
            onTogglePanel = { panelVisible = !panelVisible },
        )

    val rootModifier =
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .semantics { contentDescription = "page.live" }
            .uiNode(id = "page.live", role = "PAGE", text = { "直播" }, focusable = false)

    Box(modifier = rootModifier) {
        val webUrl = state.lineUrl
        if (webUrl != null && webUrl.startsWith(WEBVIEW_PREFIX)) {
            WebLiveStage(
                url = webUrl,
                onReady = controller::onWebReady,
                onError = controller::onWebError,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AndroidView(
                factory = { context -> player.surfaceView(context) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (panelVisible) {
            ChannelPanel(
                state = state,
                guide = guide,
                nowMs = nowMs,
                actions = actions,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        ChannelInfoBar(
            info = ChannelInfo(state = state, channel = channel, current = current, next = next),
            nowMs = nowMs,
            insetStart = if (panelVisible) PANEL_WIDTH_DP else 0.dp,
            onTogglePanel = actions.onTogglePanel,
            modifier = Modifier.align(Alignment.TopEnd),
        )
        EpgProgressBar(
            current = current,
            next = next,
            nowMs = nowMs,
            modifier = Modifier.align(Alignment.BottomCenter).padding(MyTvSpacing.xl),
        )
        PlayerStage(
            state = state,
            guide = guide,
            nowMs = nowMs,
            hasChannel = state.selectedChannelId != null,
        )
    }
}

/** EPG：真实源优先，缺失频道用演示节目兜底，保证信息条和进度条永远有内容。 */
private fun liveGuide(
    state: LiveUiState,
    nowMs: Long,
): EpgGuide {
    val real = EpgHost.guide
    val demo = EpgDemo.build(state.channels, nowMs)
    if (real.size == 0) {
        return demo
    }
    return EpgGuide(
        state.channels.flatMap { channel ->
            real.forChannel(channel.id).ifEmpty { demo.forChannel(channel.id) }
        },
    )
}

@Composable
private fun ChannelPanel(
    state: LiveUiState,
    guide: EpgGuide,
    nowMs: Long,
    actions: LiveActions,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(topEnd = MyTvRadius.lg, bottomEnd = MyTvRadius.lg)
    Column(
        modifier =
            modifier
                .width(PANEL_WIDTH_DP)
                .fillMaxHeight()
                .padding(end = MyTvSpacing.sm)
                .clip(shape)
                .background(MyTvColors.surface.copy(alpha = PANEL_ALPHA))
                .padding(MyTvSpacing.lg)
                .uiNode(id = "live.panel", role = "PANEL", text = { "频道列表" }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "频道",
                    style = MaterialTheme.typography.titleLarge,
                    color = MyTvColors.onSurface,
                )
                Text(
                    text = channelSummary(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
            }
            if (state.totalChannelCount > 0) {
                ScopeChip(
                    showingAll = state.showingAllChannels,
                    shownCount = state.channels.size,
                    total = state.totalChannelCount,
                    onToggle = actions.onToggleScope,
                )
            }
        }
        val grouped = state.channels.groupBy { it.group ?: "其他" }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
        ) {
            grouped.forEach { (groupName, channels) ->
                item(key = "group.$groupName") {
                    GroupHeader(groupName = groupName, count = channels.size)
                }
                items(channels, key = { it.id }) { channel ->
                    ChannelItem(
                        channel = channel,
                        selected = channel.id == state.selectedChannelId,
                        program = guide.currentAt(channel.id, nowMs)?.title,
                        onSelect = { actions.onSelectChannel(channel.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeChip(
    showingAll: Boolean,
    shownCount: Int,
    total: Int,
    onToggle: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.pill)
    val label = if (showingAll) "全部 $shownCount/$total" else "央视/卫视 $shownCount/$total"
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
            .clickable(onClick = onToggle)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = "live.channelScope",
                role = "BUTTON",
                text = { label },
                focused = focused,
            )
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun GroupHeader(
    groupName: String,
    count: Int,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = MyTvSpacing.sm, bottom = 2.dp)
                .uiNode(id = "group.$groupName", role = "TEXT", text = { groupName }, focusable = false),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = groupName,
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun ChannelItem(
    channel: LiveChannelSummary,
    selected: Boolean,
    program: String?,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val background =
        when {
            focused -> MyTvColors.surfaceElevated
            selected -> MyTvColors.surfaceElevated.copy(alpha = 0.9f)
            else -> Color.Transparent
        }
    val itemModifier =
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(background)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MyTvColors.primary.copy(alpha = 0.7f), shape)
                } else {
                    Modifier
                },
            )
            .then(
                if (focused) {
                    Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .semantics { contentDescription = "channel.${channel.id}" }
            .uiNode(id = "channel.${channel.id}", role = "LIST_ITEM", text = { channel.name }, focused = focused)
            .padding(horizontal = MyTvSpacing.md)
    Column(modifier = itemModifier, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${channel.lineCount} 线",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
            )
        }
        if (program != null) {
            Text(
                text = program,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MyTvColors.primary else MyTvColors.onSurfaceMuted,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ChannelInfoBar(
    info: ChannelInfo,
    nowMs: Long,
    insetStart: Dp,
    onTogglePanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gradient =
        Brush.horizontalGradient(
            listOf(Color.Transparent, MyTvColors.background.copy(alpha = INFO_ALPHA)),
        )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = insetStart)
                .background(gradient)
                .padding(
                    start = MyTvSpacing.xl,
                    end = MyTvSpacing.xl,
                    top = MyTvSpacing.lg,
                    bottom = MyTvSpacing.md,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = info.channel?.name ?: "暂无频道",
                    style = MaterialTheme.typography.titleLarge,
                    color = MyTvColors.onSurface,
                    modifier =
                        Modifier.uiNode(
                            id = "player.nowPlaying",
                            role = "TEXT",
                            text = { info.channel?.name },
                            focusable = false,
                        ),
                )
                Spacer(modifier = Modifier.width(MyTvSpacing.md))
                InfoTag(text = info.channel?.group ?: "直播", color = MyTvColors.primary)
                if (info.state.lineTotal > 0) {
                    Spacer(modifier = Modifier.width(MyTvSpacing.sm))
                    InfoTag(
                        text = "线路 ${info.state.lineIndex}/${info.state.lineTotal}",
                        color = MyTvColors.onSurfaceMuted,
                    )
                }
                info.state.videoWidth?.let { width ->
                    info.state.videoHeight?.let { height ->
                        Spacer(modifier = Modifier.width(MyTvSpacing.sm))
                        InfoTag(text = "${width}x$height", color = MyTvColors.onSurfaceMuted)
                    }
                }
            }
            EpgLine(entry = info.current, nowMs = nowMs, prefix = "正在播出")
            EpgLine(entry = info.next, nowMs = nowMs, prefix = "下一档")
        }
        PanelToggleChip(onToggle = onTogglePanel)
    }
}

@Composable
private fun PlayerStage(
    state: LiveUiState,
    guide: EpgGuide,
    nowMs: Long,
    hasChannel: Boolean,
) {
    if (!hasChannel) {
        StageCard(title = "正在准备频道…", subtitle = "内置源加载中，稍候自动开播")
        return
    }
    if (state.errorCode != null) {
        ErrorPanel(state)
        return
    }
    if (state.overlayVisible || state.phase != SupervisorPhase.STABLE) {
        val program = state.selectedChannelId?.let { guide.currentAt(it, nowMs) }
        SwitchOverlay(state = state, program = program)
    }
}

@Composable
private fun StageCard(
    title: String,
    subtitle: String,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(MyTvRadius.lg))
                    .background(MyTvColors.surface.copy(alpha = PANEL_ALPHA))
                    .padding(horizontal = MyTvSpacing.xxl, vertical = MyTvSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleLarge, color = MyTvColors.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MyTvColors.onSurfaceMuted)
        }
    }
}

/**
 * 换台遮挡：台名 + 线路 x/y + 阶段提示 + 目标频道节目。
 * 语义节点：overlay.root / overlay.channel / overlay.line / overlay.phase（供 AI 观察）。
 */
@Composable
private fun SwitchOverlay(
    state: LiveUiState,
    program: EpgEntry?,
) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .background(MyTvColors.scrim)
            .uiNode(
                id = "overlay.root",
                role = "DIALOG",
                text = { state.phase.label() },
                focusable = false,
            )
    Box(modifier = rootModifier, contentAlignment = Alignment.Center) {
        val cardModifier =
            Modifier
                .clip(RoundedCornerShape(MyTvRadius.lg))
                .background(MyTvColors.surface.copy(alpha = 0.94f))
                .border(1.dp, MyTvColors.surfaceElevated, RoundedCornerShape(MyTvRadius.lg))
                .padding(horizontal = MyTvSpacing.xxxl, vertical = MyTvSpacing.xxl)
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = cardModifier) {
            Text(
                text = state.selectedChannelName ?: "",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
                modifier =
                    Modifier.uiNode(
                        id = "overlay.channel",
                        role = "TEXT",
                        text = { state.selectedChannelName },
                        focusable = false,
                    ),
            )
            Text(
                text = "线路 ${state.lineIndex}/${state.lineTotal}",
                style = MaterialTheme.typography.titleMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier =
                    Modifier
                        .padding(top = MyTvSpacing.xs)
                        .uiNode(
                            id = "overlay.line",
                            role = "TEXT",
                            text = { "线路 ${state.lineIndex}/${state.lineTotal}" },
                            focusable = false,
                        ),
            )
            Text(
                text = "${state.phase.label()} · 第 ${state.attempt} 次尝试",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.primary,
                modifier =
                    Modifier
                        .padding(top = MyTvSpacing.md)
                        .uiNode(
                            id = "overlay.phase",
                            role = "TEXT",
                            text = { "${state.phase.label()} · 第 ${state.attempt} 次尝试" },
                            focusable = false,
                        ),
            )
            if (program != null) {
                Text(
                    text = "${liveClock(program.startMs)}  ${program.title}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MyTvColors.onSurfaceMuted,
                    modifier = Modifier.padding(top = MyTvSpacing.sm),
                )
            }
        }
    }
}

@Composable
private fun ErrorPanel(state: LiveUiState) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .background(MyTvColors.scrim)
            .uiNode(
                id = "error.root",
                role = "ERROR_PAGE",
                text = { state.errorCode },
                focusable = false,
            )
    Box(modifier = rootModifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${state.selectedChannelName ?: ""} 暂无可用线路",
                style = MaterialTheme.typography.titleLarge,
                color = MyTvColors.onSurface,
            )
            Text(
                text = "错误码 ${state.errorCode} · 正在按退避策略重试",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.error,
                modifier = Modifier.padding(top = MyTvSpacing.sm),
            )
            Text(
                text = "可用 AI：POST /v1/actions {\"action\":\"switchLine\"} 或左侧换台",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                modifier = Modifier.padding(top = MyTvSpacing.md),
            )
        }
    }
}

private fun channelSummary(state: LiveUiState): String {
    if (state.channels.isEmpty()) {
        return "正在加载频道…"
    }
    val groups = state.channels.map { it.group ?: "其他" }.distinct().size
    return "共 ${state.channels.size} 个频道 · $groups 个分组"
}

private fun SupervisorPhase.label(): String =
    when (this) {
        SupervisorPhase.IDLE -> "空闲"
        SupervisorPhase.PROBING -> "探测中"
        SupervisorPhase.WARMING -> "预热中"
        SupervisorPhase.STABLE -> "稳定"
        SupervisorPhase.DEGRADED -> "降级"
        SupervisorPhase.SWITCHING -> "切换线路"
        SupervisorPhase.RECOVERING -> "恢复中"
    }
