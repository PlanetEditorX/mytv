package com.mytv.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.source.SourceEntry
import com.mytv.tv.source.SourceMutationResult
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.source.ToggleResult
import com.mytv.tv.source.redactSourceUrl
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvSpacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class SourceRowActions(
    val onToggle: () -> Unit,
    val onMove: (Boolean) -> Unit,
    val onEdit: () -> Unit,
    val onDelete: () -> Unit,
)

private data class SourceRowUi(
    val index: Int,
    val total: Int,
    val entry: SourceEntry,
    val onlyEnabled: Boolean,
    val actions: SourceRowActions,
)

private data class SourceEditor(
    val title: String,
    val onConfirm: (String) -> Unit,
)

private class SourceRowContext(
    val repository: SourceRepository,
    val onSourcesChanged: () -> Unit,
    val onMessage: (String) -> Unit,
)

/** 设置子页「频道与直播源」：频道范围、源启停/排序/探活/增删改/恢复默认。 */
@Composable
internal fun SettingsSourcesPage(
    context: SettingsContext,
    onBack: () -> Unit,
) {
    val repository = context.sourceRepository
    val liveState = context.liveState
    val onToggleChannelScope = context.actions.onToggleChannelScope
    val onSourcesChanged = context.actions.onSourcesChanged
    val onProbeSources = context.actions.onProbeSources
    val revision = repository.revision
    val entries = remember(revision) { repository.registry.snapshot() }
    val enabledCount = entries.count { it.enabled }
    var message by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<SourceEditor?>(null) }
    var draft by remember { mutableStateOf("") }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    val editorFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(editor) {
        if (editor != null) {
            listState.animateScrollToItem(0)
            runCatching { editorFocus.requestFocus() }
        }
    }
    val showingAll = liveState.showingAllChannels
    val scopeText =
        "当前：${if (showingAll) "全部频道" else "仅央视/卫视"} · " +
            "显示 ${liveState.channels.size} / 共 ${liveState.totalChannelCount} 个频道"
    val rowContext =
        SourceRowContext(
            repository = repository,
            onSourcesChanged = onSourcesChanged,
            onMessage = { message = it },
        )

    fun openEditor(
        title: String,
        initial: String,
        onConfirm: (String) -> Unit,
    ) {
        draft = initial
        editor = SourceEditor(title = title, onConfirm = onConfirm)
    }

    if (editor != null) {
        BackHandler { editor = null }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        if (editor != null) {
            item(key = "sources.editor") {
                SettingsCard {
                    SettingsCardTitle(text = editor!!.title)
                    SystemTextField(
                        spec =
                            SystemTextFieldSpec(
                                nodeId = "settings.source.editor",
                                label = "源地址（M3U / TXT）",
                                prefix = "settings.kb",
                                placeholder = "http:// 或 https:// 开头",
                                focusRequester = editorFocus,
                            ),
                        value = draft,
                        onValueChange = { draft = it },
                        onSubmit = { value ->
                            editor?.let { current ->
                                current.onConfirm(value.trim())
                                editor = null
                            }
                        },
                    )
                    SettingsButtonRow {
                        SettingsButton(
                            label = "确定",
                            nodeId = "settings.source.editor.confirm",
                            onClick = {
                                editor?.let { current ->
                                    current.onConfirm(draft.trim())
                                    editor = null
                                }
                            },
                            tone = SettingsTone.ACCENT,
                        )
                        SettingsButton(
                            label = "取消",
                            nodeId = "settings.source.editor.cancel",
                            onClick = { editor = null },
                        )
                    }
                }
            }
        }
        item(key = "sources.header") {
            SettingsPageHeader(
                title = "频道与直播源",
                subtitle = "启停/排序/增删改后自动重新拉取并聚合频道；遥控器方向键移动，按确定执行",
                onBack = onBack,
                backFocusRequester = backFocus,
            )
        }
        item(key = "sources.scope") {
            SettingsCard {
                SettingsCardTitle(text = "频道范围")
                Text(
                    text = scopeText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MyTvColors.onSurfaceMuted,
                    modifier =
                        Modifier.uiNode(
                            id = "settings.scope.value",
                            role = "TEXT",
                            text = { scopeText },
                            focusable = false,
                        ),
                )
                SettingsButton(
                    label = if (showingAll) "仅看央视/卫视（默认）" else "显示全部频道（${liveState.totalChannelCount} 个）",
                    nodeId = "settings.scope.toggle",
                    onClick = onToggleChannelScope,
                    tone = SettingsTone.ACCENT,
                )
                Text(
                    text = "切换只重算本地频道列表，不重新联网，也不打断正在播放的频道。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
            }
        }
        item(key = "sources.section") {
            SettingsCardTitle(
                text = "频道源管理（启用 $enabledCount / ${entries.size}）",
                nodeId = "settings.source.section",
            )
        }
        itemsIndexed(
            items = entries,
            key = { _, entry -> entry.url },
        ) { index, entry ->
            val onlyEnabled = entry.enabled && enabledCount <= 1
            SourceCard(
                SourceRowUi(
                    index = index,
                    total = entries.size,
                    entry = entry,
                    onlyEnabled = onlyEnabled,
                    actions =
                        sourceRowActions(
                            context = rowContext,
                            index = index,
                            entry = entry,
                            onEdit = { value ->
                                openEditor(
                                    title = "编辑源地址 · ${entry.name}",
                                    initial = value,
                                    onConfirm = { url ->
                                        val result = repository.registry.update(index, url = url)
                                        message = mutationMessage(result, "已保存 ${entry.name} 的地址")
                                        if (result == SourceMutationResult.OK) {
                                            onSourcesChanged()
                                        }
                                    },
                                )
                            },
                        ),
                ),
            )
        }
        item(key = "sources.actions") {
            SettingsCard {
                SettingsButtonRow {
                    SettingsButton(
                        label = "添加频道源",
                        nodeId = "settings.source.add",
                        onClick = {
                            openEditor(
                                title = "添加频道源",
                                initial = "",
                                onConfirm = { url ->
                                    val result = repository.registry.add(url)
                                    message = mutationMessage(result, "已添加频道源")
                                    if (result == SourceMutationResult.OK) {
                                        onSourcesChanged()
                                    }
                                },
                            )
                        },
                        tone = SettingsTone.ACCENT,
                    )
                    SettingsButton(
                        label = "探测全部源",
                        nodeId = "settings.source.probe",
                        onClick = {
                            message = "已开始探测全部源，探活结果稍后刷新"
                            onProbeSources()
                        },
                    )
                    SettingsButton(
                        label = "恢复默认源",
                        nodeId = "settings.source.reset",
                        onClick = {
                            repository.registry.resetToBuiltIn()
                            message = "已恢复默认 4 个内置源"
                            onSourcesChanged()
                        },
                        tone = SettingsTone.DANGER,
                    )
                }
                Text(
                    text = "启停/排序/增删改后自动重新拉取并聚合频道；探测只更新可达性与频道数，不改变频道列表。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
                if (message.isNotEmpty()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.primary,
                        modifier =
                            Modifier.uiNode(
                                id = "settings.source.status",
                                role = "TEXT",
                                text = { message },
                                focusable = false,
                            ),
                    )
                }
            }
        }
    }
}

private fun sourceRowActions(
    context: SourceRowContext,
    index: Int,
    entry: SourceEntry,
    onEdit: (String) -> Unit,
): SourceRowActions =
    SourceRowActions(
        onToggle = {
            val result = context.repository.registry.setEnabled(index, !entry.enabled)
            context.onMessage(toggleMessage(result) ?: "已${if (entry.enabled) "停用" else "启用"} ${entry.name}")
            if (result == ToggleResult.OK) {
                context.onSourcesChanged()
            }
        },
        onMove = { up ->
            val moved = context.repository.registry.move(index, up)
            context.onMessage(if (moved) "已${if (up) "上移" else "下移"} ${entry.name}" else "无法移动 ${entry.name}")
            if (moved) {
                context.onSourcesChanged()
            }
        },
        onEdit = { onEdit(entry.url) },
        onDelete = {
            val result = context.repository.registry.remove(index)
            context.onMessage(mutationMessage(result, "已删除 ${entry.name}"))
            if (result == SourceMutationResult.OK) {
                context.onSourcesChanged()
            }
        },
    )

private fun mutationMessage(
    result: SourceMutationResult,
    okText: String,
): String =
    when (result) {
        SourceMutationResult.OK -> okText
        SourceMutationResult.NOT_FOUND -> "源不存在，列表可能已刷新"
        SourceMutationResult.LAST_SOURCE -> "至少保留一个频道源"
        SourceMutationResult.DUPLICATE -> "该地址已在源列表中"
        SourceMutationResult.INVALID_URL -> "地址需以 http:// 或 https:// 开头"
    }

private fun toggleMessage(result: ToggleResult): String? =
    when (result) {
        ToggleResult.OK -> null
        ToggleResult.LAST_ENABLED -> "至少保留一个启用的频道源"
        ToggleResult.NOT_FOUND -> "源不存在，列表可能已刷新"
    }

@Composable
private fun SourceCard(row: SourceRowUi) {
    val entry = row.entry
    val index = row.index
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .clip(SETTINGS_CARD_SHAPE)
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
        SettingsButtonRow {
            SettingsButton(
                label = toggleLabel(entry.enabled, row.onlyEnabled),
                nodeId = "settings.source.$index.toggle",
                onClick = row.actions.onToggle,
            )
            if (index > 0) {
                SettingsButton(
                    label = "上移",
                    nodeId = "settings.source.$index.up",
                    onClick = { row.actions.onMove(true) },
                )
            }
            if (index < row.total - 1) {
                SettingsButton(
                    label = "下移",
                    nodeId = "settings.source.$index.down",
                    onClick = { row.actions.onMove(false) },
                )
            }
            SettingsButton(
                label = "编辑",
                nodeId = "settings.source.$index.edit",
                onClick = row.actions.onEdit,
            )
            if (row.total > 1) {
                SettingsButton(
                    label = "删除",
                    nodeId = "settings.source.$index.delete",
                    onClick = row.actions.onDelete,
                    tone = SettingsTone.DANGER,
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
