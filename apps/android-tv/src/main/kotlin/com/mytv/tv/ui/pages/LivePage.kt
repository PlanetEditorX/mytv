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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.core.live.SupervisorPhase
import com.mytv.core.playlist.PlaylistParser
import com.mytv.feature.live.LiveChannelSummary
import com.mytv.feature.live.LiveSession
import com.mytv.feature.live.LiveUiState
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

@Composable
fun LivePage() {
    val context = LocalContext.current
    val session = remember { LiveSession() }
    var state by remember { mutableStateOf(LiveUiState()) }

    LaunchedEffect(Unit) {
        val text = context.assets.open("demo.m3u").bufferedReader().use { it.readText() }
        session.load(PlaylistParser.parse(text))
        state = session.state
    }

    val rootModifier = Modifier.fillMaxSize().semantics { contentDescription = "page.live" }

    Row(modifier = rootModifier, horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xl)) {
        val listModifier = Modifier.width(520.dp).fillMaxSize()
        Column(modifier = listModifier) {
            Text(
                text = "直播",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
            Text(
                text = "共 ${state.channels.size} 个频道",
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier = Modifier.padding(top = MyTvSpacing.xs, bottom = MyTvSpacing.lg),
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                items(state.channels, key = { it.id }) { channel ->
                    ChannelItem(
                        channel = channel,
                        selected = channel.id == state.selectedChannelId,
                        onSelect = {
                            session.selectChannel(channel.id, System.currentTimeMillis())
                            state = session.state
                        },
                    )
                }
            }
        }

        val stageModifier =
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(MyTvRadius.lg))
                .background(MyTvColors.surface)
        Box(modifier = stageModifier, contentAlignment = Alignment.Center) {
            PlayerStage(state)
        }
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
private fun PlayerStage(state: LiveUiState) {
    val hasChannel = state.selectedChannelId != null
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!hasChannel) {
            Text(
                text = "选择左侧频道开始播放",
                style = MaterialTheme.typography.titleLarge,
                color = MyTvColors.onSurfaceMuted,
            )
            return@Column
        }
        Text(
            text = state.selectedChannelName ?: "",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "线路 ${state.lineIndex}/${state.lineTotal} · ${state.phase.label()} · 第 ${state.attempt} 次尝试",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier = Modifier.padding(top = MyTvSpacing.sm),
        )
        if (state.errorCode != null) {
            Text(
                text = "错误 ${state.errorCode}：无可用线路，请重试或换源",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.error,
                modifier = Modifier.padding(top = MyTvSpacing.md),
            )
        } else if (state.overlayVisible) {
            Text(
                text = "正在连接线路…（播放器适配在 P1-b 接入）",
                style = MaterialTheme.typography.labelMedium,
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
        SupervisorPhase.SWITCHING -> "切换中"
        SupervisorPhase.RECOVERING -> "恢复中"
    }
