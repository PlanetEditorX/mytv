package com.mytv.tv.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * AI Bridge 使用的语义节点注册表。
 * 可交互组件通过 Modifier.uiNode(...) 上报 id/role/文本/边界/焦点，
 * 服务端按注册顺序组装扁平 UI 树（字段与 core/protocol/schema/ui-tree 对齐）。
 */
object UiRegistry {
    data class Entry(
        val id: String,
        val parentId: String?,
        val role: String,
        val text: String?,
        val label: String?,
        val bounds: Rect,
        val focusable: Boolean,
        var focused: Boolean,
    )

    private val entries = LinkedHashMap<String, Entry>()
    private var revision: Long = 0

    @Synchronized
    fun upsert(
        id: String,
        parentId: String?,
        role: String,
        text: String?,
        label: String?,
        bounds: Rect,
        focusable: Boolean,
    ) {
        val existing = entries[id]
        if (existing == null) {
            entries[id] = Entry(id, parentId, role, text, label, bounds, focusable, false)
        } else {
            entries[id] =
                existing.copy(text = text, label = label, bounds = bounds, focusable = focusable)
        }
        revision += 1
    }

    @Synchronized
    fun setFocused(
        id: String,
        focused: Boolean,
    ) {
        val existing = entries[id] ?: return
        if (existing.focused == focused) {
            return
        }
        entries[id] = existing.copy(focused = focused)
        revision += 1
    }

    @Synchronized
    fun remove(id: String) {
        if (entries.remove(id) != null) {
            revision += 1
        }
    }

    @Synchronized
    fun snapshot(): Pair<Long, List<Entry>> = revision to entries.values.toList()
}

fun Modifier.uiNode(
    id: String,
    role: String,
    text: () -> String?,
    focused: Boolean = false,
    parentId: String? = null,
    focusable: Boolean = true,
): Modifier =
    composed {
        LaunchedEffect(focused) {
            UiRegistry.setFocused(id, focused)
        }
        DisposableEffect(id) {
            onDispose { UiRegistry.remove(id) }
        }
        this.onGloballyPositioned { coordinates ->
            UiRegistry.upsert(
                id = id,
                parentId = parentId,
                role = role,
                text = text(),
                label = text(),
                bounds = coordinates.boundsInWindow(),
                focusable = focusable,
            )
        }
    }
