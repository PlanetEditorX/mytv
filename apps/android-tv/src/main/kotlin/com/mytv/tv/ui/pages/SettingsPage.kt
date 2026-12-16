package com.mytv.tv.ui.pages

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.feature.live.LiveUiState
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvSpacing

/**
 * 设置页（电视端）：
 * 首页按「频道与直播源 / 影视与节目单 / AI 与网页管理 / 系统与关于」四类卡片组织，
 * 按确定进入子页；返回键回到上一层。所有设置都能只用遥控器完成。
 */
@Composable
internal fun SettingsPage(
    bridge: BridgeController,
    sourceRepository: SourceRepository,
    liveState: LiveUiState,
    actions: SettingsActions,
) {
    var category by remember { mutableStateOf<SettingsCategory?>(null) }
    BackHandler(enabled = category != null) { category = null }
    val context = SettingsContext(bridge, sourceRepository, liveState, actions)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "page.settings" }
                .uiNode(id = "page.settings", role = "PAGE", text = { "设置" }, focusable = false),
    ) {
        val current = category
        if (current == null) {
            SettingsHub(
                context = context,
                onOpen = { category = it },
            )
        } else {
            SettingsCategoryContent(
                context = context,
                category = current,
                onBack = { category = null },
            )
        }
    }
}

@Composable
private fun SettingsCategoryContent(
    context: SettingsContext,
    category: SettingsCategory,
    onBack: () -> Unit,
) {
    when (category) {
        SettingsCategory.SOURCES ->
            SettingsSourcesPage(context = context, onBack = onBack)
        SettingsCategory.VOD -> SettingsVodPage(onBack = onBack)
        SettingsCategory.BRIDGE -> SettingsBridgePage(bridge = context.bridge, onBack = onBack)
        SettingsCategory.ABOUT -> SettingsAboutPage(context = context, onBack = onBack)
    }
}

@Composable
private fun SettingsHub(
    context: SettingsContext,
    onOpen: (SettingsCategory) -> Unit,
) {
    val bridge = context.bridge
    val sourceRepository = context.sourceRepository
    val liveState = context.liveState
    val revision = sourceRepository.revision
    val entries = remember(revision) { sourceRepository.registry.snapshot() }
    val enabledCount = entries.count { it.enabled }
    val bridgeRevision = bridge.authRevision
    val paired = remember(bridgeRevision) { bridge.isPaired() }
    val pairCode = remember(bridgeRevision) { bridge.pairCode }
    val pluginRevision = PluginHost.revision
    val plugins = remember(pluginRevision) { PluginHost.list() }
    val tvboxConfigured = remember(pluginRevision) { PluginHost.pluginConfig(TVBOX_PLUGIN_ID) != null }
    val epgCount = EpgHost.guide.size
    val version = rememberAppVersion()
    val channelSourceSummary =
        "启用 $enabledCount / ${entries.size} 个源 · " +
            "频道 ${liveState.channels.size} / ${liveState.totalChannelCount}"
    val summaries =
        mapOf(
            SettingsCategory.SOURCES to channelSourceSummary,
            SettingsCategory.VOD to
                "TVBox ${if (tvboxConfigured) "已配置" else "未配置"} · 节目单 $epgCount 条",
            SettingsCategory.BRIDGE to
                if (paired) "已配对 · Token 已生成 · $pairCode" else "未配对 · 配对码 $pairCode",
            SettingsCategory.ABOUT to "v$version · Android ${Build.VERSION.RELEASE}",
        )
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.lg),
    ) {
        SettingsPageHeader(
            title = "设置",
            subtitle = "方向键选择分类，按确定进入；电视遥控器可完成全部设置，也可用网页与 AI 管理",
        )
        SettingsStatRow(
            entries = enabledCount to entries.size,
            channels = Triple(liveState.channels.size, liveState.totalChannelCount, liveState.showingAllChannels),
            paired = paired,
            plugins = plugins.count { it.enabled } to plugins.size,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
            SettingsCategoryTile(
                category = SettingsCategory.SOURCES,
                summary = summaries.getValue(SettingsCategory.SOURCES),
                onClick = { onOpen(SettingsCategory.SOURCES) },
                modifier = Modifier.weight(1f),
            )
            SettingsCategoryTile(
                category = SettingsCategory.VOD,
                summary = summaries.getValue(SettingsCategory.VOD),
                onClick = { onOpen(SettingsCategory.VOD) },
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
            SettingsCategoryTile(
                category = SettingsCategory.BRIDGE,
                summary = summaries.getValue(SettingsCategory.BRIDGE),
                onClick = { onOpen(SettingsCategory.BRIDGE) },
                modifier = Modifier.weight(1f),
            )
            SettingsCategoryTile(
                category = SettingsCategory.ABOUT,
                summary = summaries.getValue(SettingsCategory.ABOUT),
                onClick = { onOpen(SettingsCategory.ABOUT) },
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text =
                "网页管理台：${bridge.adminUrl()}（浏览器打开后粘贴 AI Token 或输入配对码）\n" +
                    "AI 管理：POST ${httpEndpoint("v1/actions")}，请求头 Authorization: Bearer <AI Token>",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
            modifier =
                Modifier
                    .padding(top = MyTvSpacing.sm)
                    .uiNode(
                        id = "settings.admin",
                        role = "TEXT",
                        text = { bridge.adminUrl() },
                        focusable = false,
                    ),
        )
    }
}

@Composable
private fun SettingsStatRow(
    entries: Pair<Int, Int>,
    channels: Triple<Int, Int, Boolean>,
    paired: Boolean,
    plugins: Pair<Int, Int>,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.md)) {
        SettingsStatCard(
            title = "频道源",
            value = "启用 ${entries.first} / ${entries.second}",
            nodeId = "settings.stat.sources",
            modifier = Modifier.weight(1f),
        )
        SettingsStatCard(
            title = if (channels.third) "频道（全部）" else "频道（央视/卫视）",
            value = "${channels.first} / ${channels.second}",
            nodeId = "settings.stat.channels",
            modifier = Modifier.weight(1f),
        )
        SettingsStatCard(
            title = "AI 桥接",
            value = if (paired) "已配对" else "未配对",
            nodeId = "settings.stat.bridge",
            modifier = Modifier.weight(1f),
            valueColor = if (paired) MyTvColors.success else MyTvColors.warning,
        )
        SettingsStatCard(
            title = "插件",
            value = "启用 ${plugins.first} / ${plugins.second}",
            nodeId = "settings.stat.plugins",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun rememberAppVersion(): String {
    val context = LocalContext.current
    return remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
}

internal const val TVBOX_PLUGIN_ID = "com.mytv.tvbox"

private fun httpEndpoint(path: String): String = "http://<本机IP>:$BRIDGE_PORT/$path"

private const val BRIDGE_PORT = 8686
