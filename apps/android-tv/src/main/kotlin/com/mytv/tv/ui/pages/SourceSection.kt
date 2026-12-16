package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.source.SourceEntry
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.source.ToggleResult
import com.mytv.tv.source.redactSourceUrl
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 设置页“频道源管理”：名称/URL/探活结果 + 启停、上移/下移、探测全部源。 */
@Composable
internal fun SourceSection(
    repository: SourceRepository,
    onSourcesChanged: () -> Unit,
    onProbeSources: () -> Unit,
) {
    val revision = repository.revision
    val entries = remember(revision) { repository.registry.snapshot() }
    val enabledCount = entries.count { it.enabled }
    Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
        Text(
            text = "频道源管理（启用 $enabledCount / ${entries.size}）",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
            modifier =
                Modifier
                    .padding(top = MyTvSpacing.md)
                    .uiNode(
                        id = "settings.source.section",
                        role = "TEXT",
                        text = { "频道源管理（启用 $enabledCount / ${entries.size}）" },
                        focusable = false,
                    ),
        )
        entries.indices.forEach { index ->
            SourceRow(
                entries = entries,
                index = index,
                onToggle = {
                    if (repository.registry.setEnabled(index, !entries[index].enabled) == ToggleResult.OK) {
                        onSourcesChanged()
                    }
                },
                onMove = { up ->
                    if (repository.registry.move(index, up)) {
                        onSourcesChanged()
                    }
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            PluginChip(label = "探测全部源", nodeId = "settings.source.probe", onClick = onProbeSources)
        }
        Text(
            text = "启停/排序后自动重新拉取并聚合频道；探测只更新可达性与频道数，不改变频道列表。",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun SourceRow(
    entries: List<SourceEntry>,
    index: Int,
    onToggle: () -> Unit,
    onMove: (Boolean) -> Unit,
) {
    val entry = entries[index]
    val total = entries.size
    val shape = RoundedCornerShape(MyTvRadius.md)
    val onlyEnabled = entry.enabled && entries.count { it.enabled } <= 1
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MyTvColors.surface)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(
                id = "settings.source.$index",
                role = "LIST_ITEM",
                text = { entry.name },
                focusable = false,
            )
    Column(modifier = rowModifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${index + 1}. ${entry.name}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MyTvColors.onSurface,
                )
                Text(
                    text = if (entry.enabled) "已启用" else "已停用",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.enabled) MyTvColors.success else MyTvColors.onSurfaceMuted,
                )
                Text(
                    text = redactSourceUrl(entry.url),
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
                Text(
                    text = probeText(entry),
                    style = MaterialTheme.typography.labelSmall,
                    color = probeColor(entry),
                    modifier =
                        Modifier.uiNode(
                            id = "settings.source.$index.probe",
                            role = "TEXT",
                            text = { probeText(entry) },
                            focusable = false,
                        ),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            PluginChip(
                label = toggleLabel(entry.enabled, onlyEnabled),
                nodeId = "settings.source.$index.toggle",
                onClick = onToggle,
            )
            if (index > 0) {
                PluginChip(
                    label = "上移",
                    nodeId = "settings.source.$index.up",
                    onClick = { onMove(true) },
                )
            }
            if (index < total - 1) {
                PluginChip(
                    label = "下移",
                    nodeId = "settings.source.$index.down",
                    onClick = { onMove(false) },
                )
            }
        }
    }
}

private fun toggleLabel(
    enabled: Boolean,
    onlyEnabled: Boolean,
): String =
    when {
        onlyEnabled -> "仅剩此源"
        enabled -> "停用"
        else -> "启用"
    }

private fun probeColor(entry: SourceEntry) =
    when (entry.probeOk) {
        true -> MyTvColors.success
        false -> MyTvColors.error
        null -> MyTvColors.onSurfaceMuted
    }

private fun probeText(entry: SourceEntry): String {
    val ok = entry.probeOk ?: return "探活：未探测"
    val time = if (entry.probeAtMs > 0) clock(entry.probeAtMs) else "--"
    return if (ok) "探活：可达 · ${entry.probeChannels ?: 0} 频道 · $time" else "探活：不可达 · $time"
}

private fun clock(atMs: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(atMs))
