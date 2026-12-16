package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.ui.uiNode
import com.mytv.tv.vod.VodHistoryEntry
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

@Composable
internal fun HotWordChip(
    index: Int,
    label: String,
    onSelect: () -> Unit,
) {
    ChipSurface(nodeId = "vod.hot.$index", label = label, accent = true, onSelect = onSelect)
}

@Composable
internal fun HistoryChip(
    index: Int,
    label: String,
    onSelect: () -> Unit,
) {
    ChipSurface(nodeId = "vod.history.$index", label = label, accent = false, onSelect = onSelect)
}

@Composable
internal fun RecentChip(
    index: Int,
    entry: VodHistoryEntry,
    onSelect: () -> Unit,
) {
    val line = if (entry.line > 1) " · 线路${entry.line}" else ""
    val label = "${entry.title} · 第${entry.episode}集 · ${formatMs(entry.positionMs)}$line"
    ChipSurface(nodeId = "vod.recent.$index", label = label, accent = false, onSelect = onSelect)
}

@Composable
private fun ChipSurface(
    nodeId: String,
    label: String,
    accent: Boolean,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val modifier =
        Modifier
            .clip(shape)
            .background(MyTvColors.surface)
            .then(
                if (focused) {
                    Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
                } else {
                    Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.xs)
            .uiNode(id = nodeId, role = "BUTTON", text = { label }, focused = focused)
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = if (accent) MyTvColors.primary else MyTvColors.onSurface,
        modifier = modifier,
    )
}
