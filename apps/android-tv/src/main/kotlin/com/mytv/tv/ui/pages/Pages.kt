package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.mytv.core.plugins.InstalledPlugin
import com.mytv.core.plugins.MarketIndexCodec
import com.mytv.core.plugins.MarketLoadResult
import com.mytv.core.plugins.MarketPlugin
import com.mytv.core.plugins.PluginInstallResult
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay
import kotlin.concurrent.thread

@Composable
fun PluginsPage() {
    val revision = PluginHost.revision
    val plugins = remember(revision) { PluginHost.list() }
    val versionCounts = remember(revision) { plugins.associate { it.id to PluginHost.versions(it.id).size } }
    val installedVersions = remember(revision) { plugins.associate { it.id to it.version } }

    val appContext = LocalContext.current.applicationContext
    val marketPrefs = remember { appContext.getSharedPreferences(MARKET_PREFS, android.content.Context.MODE_PRIVATE) }
    var marketUrl by remember { mutableStateOf(marketPrefs.getString(MARKET_URL_KEY, "").orEmpty()) }
    var marketPlugins by remember { mutableStateOf<List<MarketPlugin>>(emptyList()) }
    var marketStatus by remember { mutableStateOf("") }
    var marketLoadedUrl by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }

    val loadIndex: (String) -> Unit = { raw ->
        val url = raw.trim()
        if (url.isEmpty()) {
            marketStatus = "请输入市场索引地址"
        } else {
            marketStatus = "加载索引…"
            thread(name = "plugin-market-index") {
                when (val result = PluginHost.loadMarketIndex(url)) {
                    is MarketLoadResult.Success -> {
                        marketPlugins = result.index.plugins
                        marketLoadedUrl = url
                        marketPrefs.edit().putString(MARKET_URL_KEY, url).apply()
                        marketStatus = "已加载 ${result.index.plugins.size} 个插件条目（验签通过）"
                    }
                    is MarketLoadResult.Failure -> {
                        marketPlugins = emptyList()
                        marketLoadedUrl = null
                        marketStatus = "加载失败：${result.code} ${result.message}"
                    }
                }
            }
        }
    }

    val installFromMarket: (MarketPlugin) -> Unit = { entry ->
        val url = marketLoadedUrl ?: marketUrl.trim()
        if (url.isEmpty()) {
            marketStatus = "请先加载市场索引"
        } else {
            installingId = entry.id
            marketStatus = "安装 ${entry.name.ifBlank { entry.id }} v${entry.version}…"
            thread(name = "plugin-market-install") {
                val result = PluginHost.installFromMarket(url, entry.id)
                installingId = null
                marketStatus =
                    when (result) {
                        is PluginInstallResult.Success -> "已安装 ${result.plugin.id} v${result.plugin.version}"
                        is PluginInstallResult.Failure -> "安装失败：${result.code} ${result.message}"
                    }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (marketUrl.isNotBlank()) {
            loadIndex(marketUrl)
        }
    }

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
        item(key = "plugins.market") {
            MarketCard(
                state =
                    MarketUiState(
                        url = marketUrl,
                        entries = marketPlugins,
                        installedVersions = installedVersions,
                        installingId = installingId,
                        status = marketStatus,
                    ),
                onUrlChange = { marketUrl = it },
                onLoad = { loadIndex(marketUrl) },
                onInstall = installFromMarket,
            )
        }
        if (plugins.isEmpty()) {
            item(key = "plugins.empty") {
                Text(
                    text =
                        "暂无插件。可在「设置 → 影视与节目单」配置 TVBox，或由 AI / 管理网页安装" +
                            "（POST /v1/actions {\"action\":\"installPlugin\",\"args\":{\"url\":\"<.tvp 地址>\"}}）",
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
                    text = "方向键在操作间移动，确定执行；卸载需再次确认。管理网页见设置页「AI 与网页管理」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                    modifier = Modifier.padding(top = MyTvSpacing.md),
                )
            }
        }
    }
}

private data class MarketUiState(
    val url: String,
    val entries: List<MarketPlugin>,
    val installedVersions: Map<String, String>,
    val installingId: String?,
    val status: String,
)

@Composable
private fun MarketCard(
    state: MarketUiState,
    onUrlChange: (String) -> Unit,
    onLoad: () -> Unit,
    onInstall: (MarketPlugin) -> Unit,
) {
    val shape = RoundedCornerShape(MyTvRadius.md)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MyTvColors.surface)
                .padding(MyTvSpacing.lg)
                .uiNode(id = "plugins.market", role = "PANEL", text = { "插件市场" }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
    ) {
        Text(
            text = "插件市场（签名索引）",
            style = MaterialTheme.typography.titleSmall,
            color = MyTvColors.primary,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        ) {
            SystemTextField(
                spec =
                    SystemTextFieldSpec(
                        nodeId = "plugins.market.url",
                        label = "索引地址",
                        prefix = "settings.kb",
                        placeholder = "http://host/index.json",
                    ),
                value = state.url,
                onValueChange = onUrlChange,
                onSubmit = { onLoad() },
                modifier = Modifier.width(MARKET_URL_WIDTH_DP),
            )
            PluginChip(label = "加载索引", nodeId = "plugins.market.load", onClick = onLoad)
        }
        Text(
            text = state.status.ifEmpty { "索引与插件包均需 Ed25519 验签；安装后可在此启停/回滚/卸载。" },
            style = MaterialTheme.typography.labelSmall,
            color =
                if (state.status.startsWith("安装失败") || state.status.startsWith("加载失败")) {
                    MyTvColors.error
                } else {
                    MyTvColors.onSurfaceMuted
                },
            modifier =
                Modifier.uiNode(
                    id = "plugins.market.status",
                    role = "TEXT",
                    text = { state.status },
                    focusable = false,
                ),
        )
        state.entries.forEach { entry ->
            val installed = state.installedVersions[entry.id]
            val label =
                when {
                    installed == null -> "安装"
                    installed == entry.version -> "重装"
                    MarketIndexCodec.compareVersions(installed, entry.version) < 0 -> "升级到 ${entry.version}"
                    else -> "切换为 ${entry.version}"
                }
            val sizeSuffix = if (entry.size > 0) " · ${entry.size / BYTES_PER_KB} KB" else ""
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .uiNode(
                            id = "plugins.market.item.${entry.id}",
                            role = "LIST_ITEM",
                            text = { entry.name.ifBlank { entry.id } },
                            focusable = false,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name.ifBlank { entry.id },
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.onSurface,
                    )
                    Text(
                        text =
                            "${entry.id} · 索引 v${entry.version}" +
                                (installed?.let { " · 已装 v$it" } ?: "") +
                                sizeSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        color = MyTvColors.onSurfaceMuted,
                    )
                }
                if (state.installingId == entry.id) {
                    Text(
                        text = "安装中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MyTvColors.warning,
                    )
                } else {
                    PluginChip(
                        label = label,
                        nodeId = "plugins.market.install.${entry.id}",
                        onClick = { onInstall(entry) },
                    )
                }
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
private val MARKET_URL_WIDTH_DP = 520.dp
private const val UNINSTALL_CONFIRM_MS = 4_000L
private const val MARKET_PREFS = "mytv_plugin_market"
private const val MARKET_URL_KEY = "indexUrl"
private const val BYTES_PER_KB = 1024L
