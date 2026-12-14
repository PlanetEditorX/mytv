package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import com.mytv.core.plugins.InstalledPlugin
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlin.concurrent.thread

private const val RESULT_PREVIEW_CHARS = 200

private data class PluginAction(
    val fn: String,
    val label: String,
    val argsJson: String,
)

private val DEMO_ACTIONS =
    listOf(
        PluginAction("recommend", "推荐", """{"type":"movie","page":1}"""),
        PluginAction("search", "搜索「测试」", """{"keyword":"测试","page":1}"""),
        PluginAction("detail", "详情 id=1", """{"id":"1"}"""),
        PluginAction("play", "播放 id=1 第1集", """{"id":"1","episode":1}"""),
    )

@Composable
fun VodPage() {
    val revision = PluginHost.revision
    val plugins = remember(revision) { PluginHost.list().filter { it.enabled } }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var resultText by remember { mutableStateOf("选择插件后执行左侧动作，结果会显示在这里") }
    var running by remember { mutableStateOf(false) }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.vod" }
            .uiNode(id = "page.vod", role = "PAGE", text = { "影视" }, focusable = false)

    Column(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
    ) {
        Text(
            text = "影视（插件）",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "已启用 ${plugins.size} 个内容插件 · 当前为插件调试台，正式影视 UI 在 P3",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
        )

        if (plugins.isEmpty()) {
            Text(
                text = "没有已启用的插件，请到「插件」页启用或安装",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.warning,
                modifier = Modifier.padding(top = MyTvSpacing.lg),
            )
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xl)) {
            Column(
                modifier = Modifier.width(360.dp),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
            ) {
                plugins.forEach { plugin ->
                    PluginChoice(
                        plugin = plugin,
                        selected = plugin.id == selectedId,
                        onSelect = { selectedId = plugin.id },
                    )
                }
            }

            Column(
                modifier = Modifier.width(360.dp),
                verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
            ) {
                DEMO_ACTIONS.forEach { action ->
                    ActionButton(
                        action = action,
                        enabled = selectedId != null && !running,
                        onClick = {
                            val id = selectedId ?: return@ActionButton
                            running = true
                            resultText = "调用 ${action.fn} …"
                            thread(name = "plugin-call") {
                                val text =
                                    runCatching { PluginHost.runPlugin(id, action.fn, action.argsJson) }
                                        .fold(
                                            onSuccess = { it },
                                            onFailure = { "ERROR: ${it.message}" },
                                        )
                                resultText = text
                                running = false
                            }
                        },
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "结果",
                    style = MaterialTheme.typography.titleSmall,
                    color = MyTvColors.primary,
                )
                Text(
                    text = resultText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MyTvColors.onSurfaceMuted,
                    modifier =
                        Modifier
                            .padding(top = MyTvSpacing.sm)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(MyTvRadius.md))
                            .background(MyTvColors.surface)
                            .padding(MyTvSpacing.md)
                            .verticalScroll(rememberScrollState())
                            .uiNode(
                                id = "vod.result",
                                role = "TEXT",
                                text = { resultText.take(RESULT_PREVIEW_CHARS) },
                                focusable = false,
                            ),
                )
            }
        }
    }
}

@Composable
private fun PluginChoice(
    plugin: InstalledPlugin,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) MyTvColors.surfaceElevated else MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onSelect)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(id = "vod.plugin.${plugin.id}", role = "LIST_ITEM", text = { plugin.name }, focused = focused)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = plugin.name,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected || focused) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun ActionButton(
    action: PluginAction,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val ring =
        if (focused) {
            Modifier.border(MyTvFocus.ringWidth, MyTvColors.focusRing, shape)
        } else {
            Modifier
        }
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MyTvColors.surface)
            .then(ring)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(
                id = "vod.action.${action.fn}",
                role = "BUTTON",
                text = { action.label },
                focused = focused,
            )
    Text(
        text = action.label,
        style = MaterialTheme.typography.titleMedium,
        color = if (enabled) MyTvColors.onSurface else MyTvColors.onSurfaceMuted,
        modifier = modifier,
    )
}
