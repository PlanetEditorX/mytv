package com.mytv.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvSpacing
import kotlin.concurrent.thread

/** 设置子页「影视与节目单」：TVBox 配置地址编辑 + EPG（XMLTV）源管理。 */
@Composable
internal fun SettingsVodPage(onBack: () -> Unit) {
    val pluginRevision = PluginHost.revision
    var config by remember(pluginRevision) { mutableStateOf(PluginHost.pluginConfig(TVBOX_PLUGIN_ID) ?: "") }
    val configured = remember(pluginRevision) { PluginHost.configuredPlugins() }
    val epgLabel = EpgHost.sourceLabel
    val epgCount = EpgHost.guide.size
    var configStatus by remember { mutableStateOf("") }
    var epgUrl by remember { mutableStateOf(EpgHost.savedUrl() ?: "") }
    var epgStatus by remember { mutableStateOf("") }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        item(key = "vod.header") {
            SettingsPageHeader(
                title = "影视与节目单",
                subtitle = "按确定后用系统输入法输入 TVBox / EPG 地址；AI 也可直接设置",
                onBack = onBack,
                backFocusRequester = backFocus,
            )
        }
        item(key = "vod.tvbox") {
            SettingsCard {
                SettingsCardTitle(
                    text = "影视内容插件（TVBox）",
                    nodeId = "settings.pluginConfig.section",
                )
                Text(
                    text = if (config.isEmpty()) "状态：未配置内容源" else "状态：已配置内容源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (config.isEmpty()) MyTvColors.onSurfaceMuted else MyTvColors.success,
                )
                SystemTextField(
                    spec =
                        SystemTextFieldSpec(
                            nodeId = "settings.pluginConfigField",
                            label = "TVBox 配置地址（config.json）",
                            prefix = "settings.kb",
                            placeholder = "http://…/config.json（留空保存即移除配置）",
                        ),
                    value = config,
                    onValueChange = { config = it },
                    onSubmit = { value ->
                        val trimmed = value.trim()
                        PluginHost.setPluginConfig(TVBOX_PLUGIN_ID, trimmed.ifEmpty { null })
                        config = trimmed
                        configStatus = if (trimmed.isEmpty()) "已清空配置" else "已保存配置"
                    },
                )
                SettingsButtonRow {
                    SettingsButton(
                        label = "保存配置",
                        nodeId = "settings.config.save",
                        onClick = {
                            val trimmed = config.trim()
                            PluginHost.setPluginConfig(TVBOX_PLUGIN_ID, trimmed.ifEmpty { null })
                            configStatus = if (trimmed.isEmpty()) "已清空配置" else "已保存配置"
                        },
                        tone = SettingsTone.ACCENT,
                    )
                    SettingsButton(
                        label = "清空配置",
                        nodeId = "settings.config.clear",
                        onClick = {
                            PluginHost.setPluginConfig(TVBOX_PLUGIN_ID, null)
                            config = ""
                            configStatus = "已清空配置"
                        },
                        tone = SettingsTone.DANGER,
                    )
                }
                if (configStatus.isNotEmpty()) {
                    Text(
                        text = configStatus,
                        style = MaterialTheme.typography.labelMedium,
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
            }
        }
        items(count = configured.size, key = { index -> "vod.configured.${configured[index].id}" }) { index ->
            val plugin = configured[index]
            val pluginConfig = remember(pluginRevision, plugin.id) { PluginHost.pluginConfig(plugin.id) ?: "" }
            SettingsInfoRow(
                label = "已配置插件 · ${plugin.name}",
                value = pluginConfig,
                nodeId = "settings.pluginConfig.${plugin.id}",
            )
        }
        item(key = "vod.epg") {
            SettingsCard {
                SettingsCardTitle(
                    text = "节目单（EPG / XMLTV）",
                    nodeId = "settings.epg.section",
                )
                Text(
                    text = "当前节目单：$epgLabel · $epgCount 条节目",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MyTvColors.onSurfaceMuted,
                    modifier =
                        Modifier.uiNode(
                            id = "settings.epg.current",
                            role = "TEXT",
                            text = { "当前节目单：$epgLabel · $epgCount 条节目" },
                            focusable = false,
                        ),
                )
                SystemTextField(
                    spec =
                        SystemTextFieldSpec(
                            nodeId = "settings.epgField",
                            label = "EPG 地址（XMLTV）",
                            prefix = "settings.kb",
                            placeholder = "http://…/epg.xml",
                        ),
                    value = epgUrl,
                    onValueChange = { epgUrl = it },
                    onSubmit = { value ->
                        val url = value.trim()
                        if (url.isEmpty()) {
                            epgStatus = "请输入 EPG（XMLTV）地址"
                        } else {
                            epgStatus = "正在加载节目单…"
                            thread(name = "settings-epg") {
                                val result = runCatching { EpgHost.refresh(url) }
                                mainHandler.post {
                                    epgStatus =
                                        result.fold(
                                            { count -> "已加载 $count 条节目" },
                                            { error -> "加载失败：${error.message ?: "未知错误"}" },
                                        )
                                }
                            }
                        }
                    },
                )
                SettingsButtonRow {
                    SettingsButton(
                        label = "保存并加载",
                        nodeId = "settings.epg.save",
                        onClick = {
                            val url = epgUrl.trim()
                            if (url.isEmpty()) {
                                epgStatus = "请输入 EPG（XMLTV）地址"
                            } else {
                                epgStatus = "正在加载节目单…"
                                thread(name = "settings-epg") {
                                    val result = runCatching { EpgHost.refresh(url) }
                                    mainHandler.post {
                                        epgStatus =
                                            result.fold(
                                                { count -> "已加载 $count 条节目" },
                                                { error -> "加载失败：${error.message ?: "未知错误"}" },
                                            )
                                    }
                                }
                            }
                        },
                        tone = SettingsTone.ACCENT,
                    )
                    SettingsButton(
                        label = "清除节目单",
                        nodeId = "settings.epg.clear",
                        onClick = {
                            EpgHost.clear()
                            epgUrl = ""
                            epgStatus = "已清除节目单源"
                        },
                        tone = SettingsTone.DANGER,
                    )
                }
                if (epgStatus.isNotEmpty()) {
                    Text(
                        text = epgStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.primary,
                        modifier =
                            Modifier.uiNode(
                                id = "settings.epg.status",
                                role = "TEXT",
                                text = { epgStatus },
                                focusable = false,
                            ),
                    )
                }
            }
        }
    }
}
