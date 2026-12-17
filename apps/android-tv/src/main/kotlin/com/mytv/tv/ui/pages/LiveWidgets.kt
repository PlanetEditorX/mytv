package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.core.epg.EpgEntry
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PROGRESS_WIDTH_DP = 620.dp
private val PROGRESS_HEIGHT_DP = 6.dp
private const val PERCENT_MAX = 100
private const val TAG_ALPHA = 0.08f
private const val NODE_ALPHA = 0.7f
private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun InfoTag(
    text: String,
    color: Color,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier =
            Modifier
                .clip(RoundedCornerShape(MyTvRadius.pill))
                .background(Color.White.copy(alpha = TAG_ALPHA))
                .padding(horizontal = MyTvSpacing.sm, vertical = 2.dp),
    )
}

@Composable
internal fun EpgLine(
    entry: EpgEntry?,
    nowMs: Long,
    prefix: String,
) {
    if (entry == null) {
        return
    }
    val time = "${liveClock(entry.startMs)} - ${liveClock(entry.stopMs)}"
    val suffix = if (prefix == "正在播出") " · ${progressPercent(entry, nowMs)}%" else ""
    Text(
        text = "$prefix $time  ${entry.title}$suffix",
        style = MaterialTheme.typography.bodyMedium,
        color = MyTvColors.onSurfaceMuted,
        maxLines = 1,
        modifier =
            Modifier.uiNode(
                id = if (prefix == "正在播出") "player.epgNow" else "player.epgNext",
                role = "TEXT",
                text = { entry.title },
                focusable = false,
            ),
    )
}

@Composable
internal fun PanelToggleChip(onToggle: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.pill)
    val modifier =
        Modifier
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.surface.copy(alpha = NODE_ALPHA))
            .border(1.dp, if (focused) MyTvColors.focusRing else MyTvColors.surfaceElevated, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onToggle)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(id = "live.panel.toggle", role = "BUTTON", text = { "频道列表" }, focused = focused)
    Text(
        text = "频道列表",
        style = MaterialTheme.typography.labelSmall,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

@Composable
internal fun EpgProgressBar(
    current: EpgEntry?,
    next: EpgEntry?,
    nowMs: Long,
    modifier: Modifier = Modifier,
) {
    if (current == null) {
        return
    }
    val fraction = progressFraction(current, nowMs)
    val percent = progressPercent(current, nowMs)
    val timeRange = "${liveClock(current.startMs)}-${liveClock(current.stopMs)}"
    val label = "${current.title}  $percent%  $timeRange"
    Column(
        modifier =
            modifier
                .width(PROGRESS_WIDTH_DP)
                .clip(RoundedCornerShape(MyTvRadius.md))
                .background(MyTvColors.scrim)
                .padding(MyTvSpacing.md)
                .uiNode(id = "player.epgProgress", role = "TEXT", text = { label }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurface,
            maxLines = 1,
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(PROGRESS_HEIGHT_DP)
                    .clip(RoundedCornerShape(MyTvRadius.pill))
                    .background(MyTvColors.surfaceElevated),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(MyTvColors.primary),
            )
        }
        if (next != null) {
            Text(
                text = "下一档 ${liveClock(next.startMs)} ${next.title}",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
                maxLines = 1,
            )
        }
    }
}

private fun progressFraction(
    entry: EpgEntry,
    nowMs: Long,
): Float {
    val total = (entry.stopMs - entry.startMs).coerceAtLeast(1L)
    return ((nowMs - entry.startMs).toFloat() / total).coerceIn(0f, 1f)
}

private fun progressPercent(
    entry: EpgEntry,
    nowMs: Long,
): Int = (progressFraction(entry, nowMs) * PERCENT_MAX).toInt()

internal fun liveClock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(CLOCK_FORMAT)
