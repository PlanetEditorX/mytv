package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.core.plugins.InstalledPlugin
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay

@Composable
fun PageScaffold(
    pageId: String,
    title: String,
    description: String,
) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = pageId }
            .uiNode(id = pageId, role = "PAGE", text = { title }, focusable = false)

    Column(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.lg),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = "占位页面 · P0 骨架",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier = badgeModifier(),
        )
    }
}

@Composable
private fun badgeModifier(): Modifier =
    Modifier
        .clip(RoundedCornerShape(MyTvRadius.sm))
        .background(MyTvColors.surface)
        .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)

@Composable
fun PluginsPage() {
    val revision = PluginHost.revision
    val plugins = remember(revision) { PluginHost.list() }
    val versionCounts = remember(revision) { plugins.associate { it.id to PluginHost.versions(it.id).size } }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.plugins" }
            .uiNode(id = "page.plugins", role = "PAGE", text = { "插件" }, focusable = false)

    LazyColumn(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        item(key = "plugins.title") {
            Text(
                text = "插件",
                style = MaterialTheme.typography.displaySmall,
                color = MyTvColors.onSurface,
            )
        }
        item(key = "plugins.subtitle") {
            Text(
                text = "已安装 ${plugins.size} 个 · 仅接受 Ed25519 验签通过的 .tvp",
                style = MaterialTheme.typography.labelMedium,
                color = MyTvColors.onSurfaceMuted,
            )
        }
        if (plugins.isEmpty()) {
            item(key = "plugins.empty") {
                Text(
                    text =
                        "暂无插件。AI 可执行：POST /v1/actions " +
                            "{\"action\":\"installPlugin\",\"args\":{\"url\":\"<.tvp 地址>\"}}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MyTvColors.onSurfaceMuted,
                    modifier = Modifier.padding(top = MyTvSpacing.lg),
                )
            }
        }
        items(items = plugins, key = { it.id }) { plugin ->
            PluginRow(
                plugin = plugin,
                canRollback = (versionCounts[plugin.id] ?: 1) > 1,
                onToggle = { PluginHost.setEnabled(plugin.id, !plugin.enabled) },
                onRollback = { PluginHost.rollbackPlugin(plugin.id) },
                onUninstall = { PluginHost.uninstall(plugin.id) },
            )
        }
        if (plugins.isNotEmpty()) {
            item(key = "plugins.hint") {
                Text(
                    text = "方向键在操作间移动，确定执行；卸载需再次确认。管理网页见设置页。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                    modifier = Modifier.padding(top = MyTvSpacing.md),
                )
            }
        }
    }
}

@Composable
private fun PluginRow(
    plugin: InstalledPlugin,
    canRollback: Boolean,
    onToggle: () -> Unit,
    onRollback: () -> Unit,
    onUninstall: () -> Unit,
) {
    var confirmUninstall by remember(plugin.id) { mutableStateOf(false) }
    LaunchedEffect(confirmUninstall) {
        if (confirmUninstall) {
            delay(UNINSTALL_CONFIRM_MS)
            confirmUninstall = false
        }
    }
    val shape = RoundedCornerShape(MyTvRadius.md)
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MyTvColors.surface)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(
                id = "plugin.${plugin.id}",
                role = "LIST_ITEM",
                text = { plugin.name },
                focusable = false,
            )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = plugin.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MyTvColors.onSurface,
                )
                Text(
                    text = "${plugin.id} · v${plugin.version}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
            }
            Text(
                text = if (plugin.enabled) "已启用" else "已停用",
                style = MaterialTheme.typography.labelSmall,
                color = if (plugin.enabled) MyTvColors.success else MyTvColors.onSurfaceMuted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
            PluginChip(
                label = if (plugin.enabled) "停用" else "启用",
                nodeId = "plugin.${plugin.id}.toggle",
                onClick = onToggle,
            )
            if (canRollback) {
                PluginChip(
                    label = "回滚到上一版",
                    nodeId = "plugin.${plugin.id}.rollback",
                    onClick = onRollback,
                )
            }
            PluginChip(
                label = if (confirmUninstall) "再按一次卸载" else "卸载",
                nodeId = "plugin.${plugin.id}.uninstall",
                danger = true,
                onClick = {
                    if (confirmUninstall) {
                        onUninstall()
                    } else {
                        confirmUninstall = true
                    }
                },
            )
        }
    }
}

@Composable
internal fun PluginChip(
    label: String,
    nodeId: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val borderColor = if (focused) MyTvColors.focusRing else MyTvColors.surfaceElevated
    val textColor = if (danger) MyTvColors.error else MyTvColors.onSurface
    val modifier =
        Modifier
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.surface)
            .border(if (focused) MyTvFocus.ringWidth else CHIP_BORDER, borderColor, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(
                id = nodeId,
                role = "BUTTON",
                text = { label },
                focused = focused,
            )
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = textColor,
        modifier = modifier,
    )
}

private val CHIP_BORDER = 1.dp
private const val UNINSTALL_CONFIRM_MS = 4_000L

@Composable
fun SettingsPage(
    bridge: BridgeController,
    sourceRepository: SourceRepository,
    onSourcesChanged: () -> Unit,
    onProbeSources: () -> Unit,
) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.settings" }
            .uiNode(id = "page.settings", role = "PAGE", text = { "设置" }, focusable = false)

    var configText by remember { mutableStateOf(PluginHost.pluginConfig(TVBOX_ID) ?: "") }
    var showUrlKeyboard by remember { mutableStateOf(false) }
    var configStatus by remember { mutableStateOf("") }
    val sourceRevision = sourceRepository.revision
    val sourceDescription = remember(sourceRevision) { sourceRepository.describeSource() }

    Column(
        modifier = rootModifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "AI 调试（局域网）",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
            modifier = Modifier.padding(top = MyTvSpacing.lg),
        )
        Text(
            text = "地址：http://<本机 IP>:${bridge.port}",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = "管理网页：${bridge.adminUrl()}（源 / 插件 / 诊断）",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.primary,
            modifier =
                Modifier.uiNode(
                    id = "settings.admin",
                    role = "TEXT",
                    text = { bridge.adminUrl() },
                    focusable = false,
                ),
        )
        Text(
            text = "当前源：$sourceDescription",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier =
                Modifier.uiNode(
                    id = "settings.source",
                    role = "TEXT",
                    text = { sourceDescription },
                    focusable = false,
                ),
        )
        Text(
            text = "AI 换源：POST /v1/actions {\"action\":\"setSource\",\"args\":{\"url\":\"<M3U/TXT 地址>\"}}",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        SourceSection(
            repository = sourceRepository,
            onSourcesChanged = onSourcesChanged,
            onProbeSources = onProbeSources,
        )
        val revision = PluginHost.revision
        val configured = remember(revision) { PluginHost.configuredPlugins() }
        Text(
            text = "影视插件参数",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
            modifier = Modifier.padding(top = MyTvSpacing.md),
        )
        if (configured.isEmpty()) {
            Text(
                text =
                    "未配置内容源。AI：POST /v1/actions " +
                        "{\"action\":\"setPluginConfig\",\"args\":" +
                        "{\"id\":\"com.mytv.tvbox\",\"config\":\"<TVBox 配置 URL>\"}}",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
            )
        } else {
            configured.forEach { plugin ->
                val config = PluginHost.pluginConfig(plugin.id) ?: ""
                Text(
                    text = "${plugin.name}：$config",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                    modifier =
                        Modifier.uiNode(
                            id = "settings.pluginConfig.${plugin.id}",
                            role = "TEXT",
                            text = { config },
                            focusable = false,
                        ),
                )
            }
        }
        Text(
            text = "修改：POST /v1/actions {\"action\":\"setPluginConfig\",\"args\":{\"id\":\"...\",\"config\":\"...\"}}",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = "编辑 TVBox 配置",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
            modifier = Modifier.padding(top = MyTvSpacing.md),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        ) {
            val shape = RoundedCornerShape(MyTvRadius.sm)
            BasicTextField(
                value = configText,
                onValueChange = { configText = it },
                modifier =
                    Modifier
                        .width(CONFIG_FIELD_WIDTH_DP)
                        .height(CONFIG_FIELD_HEIGHT_DP)
                        .clip(shape)
                        .background(MyTvColors.surface)
                        .padding(horizontal = MyTvSpacing.md)
                        .uiNode(
                            id = "settings.pluginConfigField",
                            role = "TEXT_FIELD",
                            text = { configText },
                            focusable = true,
                        ),
                singleLine = true,
                textStyle = TextStyle(color = MyTvColors.onSurface, fontSize = CONFIG_FONT_SIZE),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { showUrlKeyboard = false }),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (configText.isEmpty()) {
                            Text(
                                text = "http://…/config.json",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MyTvColors.onSurfaceMuted,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            PluginChip(
                label = if (showUrlKeyboard) "收起键盘" else "屏幕键盘",
                nodeId = "settings.config.keyboard",
                onClick = { showUrlKeyboard = !showUrlKeyboard },
            )
            PluginChip(
                label = "保存",
                nodeId = "settings.config.save",
                onClick = {
                    PluginHost.setPluginConfig(TVBOX_ID, configText)
                    configStatus = if (configText.isBlank()) "已清空配置" else "已保存配置"
                },
            )
            PluginChip(
                label = "清空",
                nodeId = "settings.config.clear",
                onClick = {
                    configText = ""
                    PluginHost.setPluginConfig(TVBOX_ID, null)
                    configStatus = "已清空配置"
                },
            )
        }
        if (configStatus.isNotEmpty()) {
            Text(
                text = configStatus,
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.success,
                modifier =
                    Modifier.uiNode(
                        id = "settings.config.status",
                        role = "TEXT",
                        text = { configStatus },
                        focusable = false,
                    ),
            )
        }
        if (showUrlKeyboard) {
            UrlKeyboard(
                onAppend = { configText += it },
                onBackspace = { configText = configText.dropLast(1) },
                onSave = {
                    PluginHost.setPluginConfig(TVBOX_ID, configText)
                    configStatus = "已保存配置"
                    showUrlKeyboard = false
                },
                onClose = { showUrlKeyboard = false },
            )
        }
        Text(
            text = if (bridge.isPaired()) "配对状态：已配对" else "配对码：${bridge.pairCode}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (bridge.isPaired()) MyTvColors.success else MyTvColors.warning,
            modifier =
                Modifier.uiNode(
                    id = "settings.pairCode",
                    role = "TEXT",
                    text = { if (bridge.isPaired()) "已配对" else bridge.pairCode },
                    focusable = false,
                ),
        )
        Text(
            text = "POST /v1/pair {\"code\":\"<配对码>\"} 换取 token；token 见于 logcat MYTV_BRIDGE",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

@Composable
private fun UrlKeyboard(
    onAppend: (String) -> Unit,
    onBackspace: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .clip(RoundedCornerShape(MyTvRadius.md))
                .background(MyTvColors.surface)
                .padding(MyTvSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
    ) {
        Text(
            text = "URL 键盘：方向键选择，OK 输入",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        URL_KEY_ROWS.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                row.forEach { char ->
                    PluginChip(
                        label = char.toString(),
                        nodeId = "settings.config.key.$char",
                        onClick = { onAppend(char.toString()) },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
            PluginChip(label = "退格", nodeId = "settings.config.backspace", onClick = onBackspace)
            PluginChip(label = "保存", nodeId = "settings.config.keysave", onClick = onSave)
            PluginChip(label = "关闭", nodeId = "settings.config.close", onClick = onClose)
        }
    }
}

private const val TVBOX_ID = "com.mytv.tvbox"
private val CONFIG_FIELD_WIDTH_DP = 720.dp
private val CONFIG_FIELD_HEIGHT_DP = 48.dp
private val CONFIG_FONT_SIZE = 14.sp
private val URL_KEY_ROWS =
    listOf(
        "abcdefghij",
        "klmnopqrst",
        "uvwxyz0123",
        "456789:/.-",
        "_?=&%#@[]",
    )
