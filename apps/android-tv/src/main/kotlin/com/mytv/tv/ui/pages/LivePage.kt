package com.mytv.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.mytv.tv.ui.LiveKeys
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val EPG_REFRESH_MS = 30_000L
private const val WEBVIEW_PREFIX = "webview://"
private const val NO_INDEX = -1
private val PANEL_WIDTH_DP = 720.dp
private val GROUP_WIDTH_DP = 160.dp
private val CARD_WIDTH_DP = 560.dp
private const val PANEL_ALPHA = 0.86f

private data class LiveActions(
    val onToggleScope: () -> Unit,
    val onSelectChannel: (String) -> Unit,
    val onTogglePanel: () -> Unit,
    val onSwitchChannel: (Int) -> Unit,
    val onSwitchLine: (Int) -> Unit,
    val activeGroup: String?,
    val onGroupChange: (String) -> Unit,
)

private data class ChannelInfo(
    val state: LiveUiState,
    val channel: LiveChannelSummary?,
    val current: EpgEntry?,
    val next: EpgEntry?,
)

/**
 * 直播主页（对齐 mytv-node 的操作逻辑）：
 * 全屏视频 + 右上时钟 + 右下节目卡；按 OK 打开左侧频道面板（分组栏 + 频道列表），
 * 面板关闭时上下换台、左右换线路、BACK 退出。
 */
@Composable
fun LivePage(
    controller: LiveController,
    state: LiveUiState,
    player: LivePlayer,
    onToggleChannelScope: () -> Unit = {},
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var panelVisible by remember { mutableStateOf(false) }
    var activeGroup by remember { mutableStateOf<String?>(null) }
    val stageFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { stageFocus.requestFocus() }
    }
    BackHandler(enabled = panelVisible) {
        panelVisible = false
        runCatching { stageFocus.requestFocus() }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(EPG_REFRESH_MS)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(state.channels) {
        if (state.selectedChannelId == null && state.channels.isNotEmpty()) {
            controller.selectChannel(state.channels.first().id)
        }
    }
    LaunchedEffect(state.selectedChannelId, panelVisible) {
        if (panelVisible && activeGroup == null) {
            activeGroup =
                state.channels
                    .firstOrNull { it.id == state.selectedChannelId }
                    ?.group
                    ?: state.channels.firstOrNull()?.group
        }
    }

    val guide = liveGuide(state, nowMs)
    val current = state.selectedChannelId?.let { guide.currentAt(it, nowMs) }
    val next = state.selectedChannelId?.let { guide.nextAt(it, nowMs) }
    val channel = state.channels.firstOrNull { it.id == state.selectedChannelId }
    val actions =
        LiveActions(
            onToggleScope = onToggleChannelScope,
            onSelectChannel = {
                controller.selectChannel(it)
                panelVisible = false
                runCatching { stageFocus.requestFocus() }
            },
            onTogglePanel = {
                panelVisible = !panelVisible
                if (!panelVisible) {
                    runCatching { stageFocus.requestFocus() }
                }
            },
            onSwitchChannel = { delta -> switchChannel(state, controller, delta) },
            onSwitchLine = { delta -> switchLine(state, controller, delta) },
            activeGroup = activeGroup,
            onGroupChange = { activeGroup = it },
        )

    DisposableEffect(actions, panelVisible) {
        LiveKeys.install { keyCode ->
            when {
                panelVisible ->
                    if (keyCode == LiveKeys.KEY_BACK) {
                        panelVisible = false
                        runCatching { stageFocus.requestFocus() }
                        true
                    } else {
                        false
                    }
                keyCode == LiveKeys.KEY_UP -> {
                    actions.onSwitchChannel(-1)
                    true
                }
                keyCode == LiveKeys.KEY_DOWN -> {
                    actions.onSwitchChannel(1)
                    true
                }
                keyCode == LiveKeys.KEY_LEFT -> {
                    actions.onSwitchLine(-1)
                    true
                }
                keyCode == LiveKeys.KEY_RIGHT -> {
                    actions.onSwitchLine(1)
                    true
                }
                keyCode == LiveKeys.KEY_CENTER || keyCode == LiveKeys.KEY_MENU -> {
                    panelVisible = true
                    true
                }
                else -> false
            }
        }
        onDispose { LiveKeys.uninstall() }
    }

    val keyHandler: (KeyEvent) -> Boolean = { event ->
        when {
            event.type != KeyEventType.KeyUp -> false
            panelVisible && event.key == Key.Back -> {
                panelVisible = false
                runCatching { stageFocus.requestFocus() }
                true
            }
            panelVisible -> false
            event.key == Key.DirectionUp -> {
                actions.onSwitchChannel(-1)
                true
            }
            event.key == Key.DirectionDown -> {
                actions.onSwitchChannel(1)
                true
            }
            event.key == Key.DirectionLeft -> {
                actions.onSwitchLine(-1)
                true
            }
            event.key == Key.DirectionRight -> {
                actions.onSwitchLine(1)
                true
            }
            event.key == Key.DirectionCenter || event.key == Key.Menu -> {
                panelVisible = true
                true
            }
            else -> false
        }
    }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(stageFocus)
            .focusable()
            .onPreviewKeyEvent(keyHandler)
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
        PlayerStage(
            state = state,
            guide = guide,
            nowMs = nowMs,
            hasChannel = state.selectedChannelId != null,
            panelVisible = panelVisible,
        )
        if (panelVisible) {
            ChannelPanel(
                state = state,
                guide = guide,
                nowMs = nowMs,
                actions = actions,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        Clock(nowMs = nowMs, modifier = Modifier.align(Alignment.TopEnd).padding(MyTvSpacing.xl))
        if (!panelVisible) {
            InfoCard(
                info = ChannelInfo(state = state, channel = channel, current = current, next = next),
                nowMs = nowMs,
                modifier = Modifier.align(Alignment.BottomEnd).padding(MyTvSpacing.xl),
            )
        }
        if (!panelVisible) {
            PanelToggleChip(
                onToggle = actions.onTogglePanel,
                modifier = Modifier.align(Alignment.TopStart).padding(MyTvSpacing.xl),
            )
        }
    }
}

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

private fun switchChannel(
    state: LiveUiState,
    controller: LiveController,
    delta: Int,
) {
    if (state.channels.isEmpty()) {
        return
    }
    val index = state.channels.indexOfFirst { it.id == state.selectedChannelId }
    val target = (index + delta).coerceIn(0, state.channels.lastIndex)
    if (target != index) {
        controller.selectChannel(state.channels[target].id)
    }
}

private fun switchLine(
    state: LiveUiState,
    controller: LiveController,
    delta: Int,
) {
    val index = state.lineIds.indexOf(state.lineId)
    val target = index + delta
    if (index == NO_INDEX || target !in state.lineIds.indices) {
        return
    }
    controller.switchLine(state.lineIds[target])
}

@Composable
private fun ChannelPanel(
    state: LiveUiState,
    guide: EpgGuide,
    nowMs: Long,
    actions: LiveActions,
    modifier: Modifier = Modifier,
) {
    val groups = remember(state.channels) { state.channels.map { it.group ?: "其他" }.distinct() }
    val clickedGroup = actions.activeGroup ?: groups.firstOrNull().orEmpty()
    val channels = state.channels.filter { (it.group ?: "其他") == clickedGroup }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(clickedGroup) {
        runCatching { firstFocus.requestFocus() }
    }
    Column(
        modifier =
            modifier
                .width(PANEL_WIDTH_DP)
                .fillMaxHeight()
                .background(MyTvColors.background.copy(alpha = PANEL_ALPHA))
                .padding(MyTvSpacing.lg)
                .uiNode(id = "live.panel", role = "PANEL", text = { "频道列表" }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "频道",
                style = MaterialTheme.typography.titleLarge,
                color = MyTvColors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (state.totalChannelCount > 0) {
                ScopeChip(
                    showingAll = state.showingAllChannels,
                    shownCount = state.channels.size,
                    total = state.totalChannelCount,
                    onToggle = actions.onToggleScope,
                )
            }
        }
        Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            Column(
                modifier = Modifier.width(GROUP_WIDTH_DP).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                groups.forEach { group ->
                    GroupTab(
                        name = group,
                        selected = group == clickedGroup,
                        onClick = { actions.onGroupChange(group) },
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = MyTvSpacing.xxl),
            ) {
                itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
                    ChannelRow(
                        channel = channel,
                        selected = channel.id == state.selectedChannelId,
                        program = guide.currentAt(channel.id, nowMs)?.title,
                        focusRequester = if (index == 0) firstFocus else null,
                        onSelect = { actions.onSelectChannel(channel.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupTab(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    focused -> MyTvColors.surfaceElevated
                    selected -> MyTvColors.surfaceElevated.copy(alpha = 0.9f)
                    else -> Color.Transparent
                },
            )
            .then(if (focused) Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(id = "group.$name", role = "BUTTON", text = { name }, focused = focused)
    Text(
        text = name,
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
        modifier = modifier,
    )
}

@Composable
private fun ChannelRow(
    channel: LiveChannelSummary,
    selected: Boolean,
    program: String?,
    focusRequester: FocusRequester?,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val background =
        when {
            focused -> MyTvColors.surfaceElevated
            selected -> MyTvColors.surfaceElevated.copy(alpha = 0.9f)
            else -> MyTvColors.surface.copy(alpha = 0.55f)
        }
    val modifier =
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(background)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MyTvColors.primary.copy(alpha = 0.8f), shape)
                } else {
                    Modifier
                },
            )
            .then(if (focused) Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onSelect)
            .semantics { contentDescription = "channel.${channel.id}" }
            .uiNode(id = "channel.${channel.id}", role = "LIST_ITEM", text = { channel.name }, focused = focused)
            .padding(horizontal = MyTvSpacing.md)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(MyTvRadius.sm))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = MyTvSpacing.sm, vertical = MyTvSpacing.xs),
        ) {
            Text(
                text = channel.name.take(2),
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
            )
        }
        Spacer(modifier = Modifier.width(MyTvSpacing.md))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
                maxLines = 1,
            )
            Text(
                text = program ?: "暂无节目单",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                maxLines = 1,
            )
        }
        Text(
            text = "${channel.lineCount} 线",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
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
            .uiNode(id = "live.channelScope", role = "BUTTON", text = { label }, focused = focused)
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
private fun Clock(
    nowMs: Long,
    modifier: Modifier = Modifier,
) {
    val time =
        Instant
            .ofEpochMilli(nowMs)
            .atZone(ZoneId.systemDefault())
            .format(CLOCK_FORMAT)
    val date =
        Instant
            .ofEpochMilli(nowMs)
            .atZone(ZoneId.systemDefault())
            .format(DATE_FORMAT)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(text = time, style = MaterialTheme.typography.displaySmall, color = MyTvColors.onSurface)
        Spacer(modifier = Modifier.width(MyTvSpacing.md))
        Text(
            text = date,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun InfoCard(
    info: ChannelInfo,
    nowMs: Long,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .width(CARD_WIDTH_DP)
                .clip(RoundedCornerShape(MyTvRadius.lg))
                .background(MyTvColors.surface.copy(alpha = PANEL_ALPHA))
                .padding(MyTvSpacing.lg)
                .uiNode(id = "live.infoCard", role = "PANEL", text = { info.channel?.name }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
    ) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            InfoTag(text = info.channel?.group ?: "直播", color = MyTvColors.primary)
            info.state.videoWidth?.let { w ->
                info.state.videoHeight?.let { h ->
                    InfoTag(text = "${h}P", color = MyTvColors.onSurfaceMuted)
                    InfoTag(text = "${w}x$h", color = MyTvColors.onSurfaceMuted)
                }
            }
            if (info.state.lineTotal > 0) {
                InfoTag(text = "线路 ${info.state.lineIndex}/${info.state.lineTotal}", color = MyTvColors.onSurfaceMuted)
            }
        }
        EpgLine(entry = info.current, nowMs = nowMs, prefix = "正在播出")
        EpgLine(entry = info.next, nowMs = nowMs, prefix = "下一档")
        EpgProgressBar(current = info.current, next = info.next, nowMs = nowMs)
    }
}

@Composable
private fun PlayerStage(
    state: LiveUiState,
    guide: EpgGuide,
    nowMs: Long,
    hasChannel: Boolean,
    panelVisible: Boolean,
) {
    if (!hasChannel) {
        StageCard(title = "正在准备频道…", subtitle = "内置源加载中，稍候自动开播")
        return
    }
    if (state.errorCode != null) {
        ErrorPanel(state)
        return
    }
    if (panelVisible) {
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
                text = "可用 AI：POST /v1/actions {\"action\":\"switchLine\"} 或按 OK 换台",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                modifier = Modifier.padding(top = MyTvSpacing.md),
            )
        }
    }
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

private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd E")
