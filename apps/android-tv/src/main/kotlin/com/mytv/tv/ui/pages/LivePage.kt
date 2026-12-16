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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.core.live.SupervisorPhase
import com.mytv.feature.live.LiveChannelSummary
import com.mytv.feature.live.LiveUiState
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.tv.epg.EpgDemo
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.live.LiveController
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay

@Composable
fun LivePage(
    controller: LiveController,
    state: LiveUiState,
    player: ExoLivePlayer,
    onToggleChannelScope: () -> Unit = {},
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(EPG_REFRESH_MS)
            nowMs = System.currentTimeMillis()
        }
    }
    val realGuide = EpgHost.guide
    val demoGuide = remember(state.channels.size) { EpgDemo.build(state.channels, nowMs) }
    val guide = if (realGuide.size > 0) realGuide else demoGuide
    val currentProgram = state.selectedChannelId?.let { guide.currentAt(it, nowMs) }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.live" }
            .uiNode(id = "page.live", role = "PAGE", text = { "直播" }, focusable = false)

    Row(modifier = rootModifier, horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xl)) {
        val listModifier = Modifier.width(520.dp).fillMaxSize()
        Column(modifier = listModifier) {
            Text(
                text = "直播",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
            Text(
                text = channelSummary(state),
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier = Modifier.padding(top = MyTvSpacing.xs, bottom = MyTvSpacing.sm),
            )
            if (state.totalChannelCount > 0) {
                ScopeToggle(
                    showingAll = state.showingAllChannels,
                    shownCount = state.channels.size,
                    total = state.totalChannelCount,
                    onToggle = onToggleChannelScope,
                )
            }
            val grouped = state.channels.groupBy { it.group ?: "其他" }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                grouped.forEach { (groupName, channels) ->
                    item(key = "group.$groupName") {
                        GroupHeader(groupName = groupName, count = channels.size)
                    }
                    items(channels, key = { it.id }) { channel ->
                        ChannelItem(
                            channel = channel,
                            selected = channel.id == state.selectedChannelId,
                            onSelect = { controller.selectChannel(channel.id) },
                        )
                    }
                }
            }
        }

        val stageModifier =
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(MyTvRadius.lg))
                .background(MyTvColors.surface)
        Box(modifier = stageModifier, contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context -> player.surfaceView(context) },
                modifier = Modifier.fillMaxSize(),
            )
            val showOverlay =
                state.selectedChannelId == null ||
                    state.errorCode != null ||
                    state.overlayVisible ||
                    state.phase != SupervisorPhase.STABLE
            if (showOverlay) {
                PlayerStage(state = state, currentProgram = currentProgram?.title)
            }
        }
    }
}

@Composable
private fun ScopeToggle(
    showingAll: Boolean,
    shownCount: Int,
    total: Int,
    onToggle: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val label =
        if (showingAll) {
            "仅看央视/卫视（显示 $shownCount / 共 $total）"
        } else {
            "全部频道（共 $total）"
        }
    val modifier =
        Modifier
            .padding(bottom = MyTvSpacing.md)
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.surface)
            .border(
                if (focused) MyTvFocus.ringWidth else 1.dp,
                if (focused) MyTvColors.focusRing else MyTvColors.surfaceElevated,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onToggle)
            .uiNode(
                id = "live.channelScope",
                role = "BUTTON",
                text = { label },
                focused = focused,
            )
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun GroupHeader(
    groupName: String,
    count: Int,
) {
    val modifier =
        Modifier
            .fillMaxWidth()
            .padding(top = MyTvSpacing.md, bottom = MyTvSpacing.xs)
            .uiNode(
                id = "group.$groupName",
                role = "TEXT",
                text = { groupName },
                focusable = false,
            )
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = groupName,
            style = MaterialTheme.typography.titleSmall,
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
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val baseColor = if (selected) MyTvColors.surfaceElevated else MyTvColors.surface
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val itemModifier =
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(baseColor)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .semantics { contentDescription = "channel.${channel.id}" }
            .uiNode(id = "channel.${channel.id}", role = "LIST_ITEM", text = { channel.name }, focused = focused)
            .padding(horizontal = MyTvSpacing.lg)

    Row(modifier = itemModifier, verticalAlignment = Alignment.CenterVertically) {
        val textColor = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted
        Text(
            text = channel.name,
            style = MaterialTheme.typography.titleMedium,
            color = textColor,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${channel.lineCount} 线路",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun PlayerStage(
    state: LiveUiState,
    currentProgram: String?,
) {
    val hasChannel = state.selectedChannelId != null
    if (!hasChannel) {
        Text(
            text = "选择左侧频道开始播放",
            style = MaterialTheme.typography.titleLarge,
            color = MyTvColors.onSurfaceMuted,
        )
        return
    }
    if (state.errorCode != null) {
        ErrorPanel(state)
        return
    }
    if (state.overlayVisible) {
        SwitchOverlay(state = state, currentProgram = currentProgram)
        return
    }
    NowPlayingBadge(state = state, currentProgram = currentProgram)
}

@Composable
private fun NowPlayingBadge(
    state: LiveUiState,
    currentProgram: String?,
) {
    val badgeModifier =
        Modifier
            .clip(RoundedCornerShape(MyTvRadius.sm))
            .background(MyTvColors.scrim)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(
                id = "player.nowPlaying",
                role = "TEXT",
                text = { state.selectedChannelName },
                focusable = false,
            )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = state.selectedChannelName ?: "",
            style = MaterialTheme.typography.titleLarge,
            color = MyTvColors.onSurface,
            modifier = badgeModifier,
        )
        Text(
            text = "线路 ${state.lineIndex}/${state.lineTotal}",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier = Modifier.padding(top = MyTvSpacing.sm),
        )
        if (currentProgram != null) {
            val epgModifier =
                Modifier
                    .padding(top = MyTvSpacing.sm)
                    .uiNode(
                        id = "player.epgNow",
                        role = "TEXT",
                        text = { currentProgram },
                        focusable = false,
                    )
            Text(
                text = "正在播出：$currentProgram",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.onSurface,
                modifier = epgModifier,
            )
        }
    }
}

/**
 * 换台遮挡：台名 + 线路 x/y + 阶段提示，覆盖整个舞台区。
 * 语义节点：overlay.root / overlay.channel / overlay.line / overlay.phase（供 AI 观察）。
 */
@Composable
private fun SwitchOverlay(
    state: LiveUiState,
    currentProgram: String?,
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
                .background(MyTvColors.surface)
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
                        .padding(top = MyTvSpacing.sm)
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
            if (currentProgram != null) {
                Text(
                    text = currentProgram,
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                    modifier = Modifier.padding(top = MyTvSpacing.sm),
                )
            }
        }
    }
}

private const val EPG_REFRESH_MS = 30_000L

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

private fun channelSummary(state: com.mytv.feature.live.LiveUiState): String {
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
        SupervisorPhase.SWITCHING -> "切换中"
        SupervisorPhase.RECOVERING -> "恢复中"
    }
