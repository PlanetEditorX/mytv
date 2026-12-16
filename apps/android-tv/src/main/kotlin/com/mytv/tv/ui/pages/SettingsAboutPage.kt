package com.mytv.tv.ui.pages

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.mytv.tv.plugin.PluginHost
import com.mytv.ui.theme.MyTvSpacing

/** 设置子页「系统与关于」：版本、设备、运行状态只读概览。 */
@Composable
internal fun SettingsAboutPage(
    context: SettingsContext,
    onBack: () -> Unit,
) {
    val bridge = context.bridge
    val sourceRepository = context.sourceRepository
    val liveState = context.liveState
    val appContext = LocalContext.current
    val version =
        remember {
            runCatching {
                appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
            }.getOrNull() ?: "?"
        }
    val revision = sourceRepository.revision
    val entries = remember(revision) { sourceRepository.registry.snapshot() }
    val pluginRevision = PluginHost.revision
    val plugins = remember(pluginRevision) { PluginHost.list() }
    val authRevision = bridge.authRevision
    val paired = remember(authRevision) { bridge.isPaired() }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    val scopeText =
        "${if (liveState.showingAllChannels) "全部频道" else "仅央视/卫视"} · " +
            "显示 ${liveState.channels.size} / 共 ${liveState.totalChannelCount} 个频道"
    val sourceNames = entries.filter { it.enabled }.joinToString("、") { it.name }.ifEmpty { "—" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        item(key = "about.header") {
            SettingsPageHeader(
                title = "系统与关于",
                subtitle = "应用、设备与当前运行状态（只读）",
                onBack = onBack,
                backFocusRequester = backFocus,
            )
        }
        item(key = "about.app") {
            SettingsCard {
                SettingsCardTitle("应用与设备")
                SettingsInfoRow(label = "应用", value = "电视直播 v$version", nodeId = "settings.about.version")
                SettingsInfoRow(
                    label = "设备",
                    value = "${Build.MANUFACTURER} ${Build.MODEL}",
                    nodeId = "settings.about.device",
                )
                SettingsInfoRow(
                    label = "系统",
                    value = "Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
                    nodeId = "settings.about.android",
                )
                SettingsInfoRow(
                    label = "CPU 架构",
                    value = Build.SUPPORTED_ABIS.joinToString(", "),
                    nodeId = "settings.about.abi",
                )
            }
        }
        item(key = "about.runtime") {
            SettingsCard {
                SettingsCardTitle("当前运行状态")
                SettingsInfoRow(label = "频道范围", value = scopeText, nodeId = "settings.about.channels")
                SettingsInfoRow(
                    label = "频道源",
                    value = "启用 ${entries.count { it.enabled }} / ${entries.size} 个：$sourceNames",
                    nodeId = "settings.about.sources",
                )
                SettingsInfoRow(
                    label = "插件",
                    value = "${plugins.size} 个 · 启用 ${plugins.count { it.enabled }} 个",
                    nodeId = "settings.about.plugins",
                )
                SettingsInfoRow(
                    label = "AI 桥接",
                    value = "端口 ${bridge.port} · ${if (paired) "已配对" else "未配对"}",
                    nodeId = "settings.about.bridge",
                )
            }
        }
    }
}
