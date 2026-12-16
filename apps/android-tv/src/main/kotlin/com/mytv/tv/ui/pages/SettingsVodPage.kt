package com.mytv.tv.ui.pages

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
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

private data class VodEditorSpec(
    val spec: TvKeyboard,
    val onConfirm: (String) -> Unit,
)

/** 设置子页「影视与节目单」：TVBox 配置地址编辑 + EPG（XMLTV）源管理。 */
@Composable
internal fun SettingsVodPage(onBack: () -> Unit) {
    val pluginRevision = PluginHost.revision
    val config = remember(pluginRevision) { PluginHost.pluginConfig(TVBOX_PLUGIN_ID) ?: "" }
    val configured = remember(pluginRevision) { PluginHost.configuredPlugins() }
    val epgLabel = EpgHost.sourceLabel
    val epgCount = EpgHost.guide.size
    var configStatus by remember { mutableStateOf("") }
    var epgUrl by remember { mutableStateOf(EpgHost.savedUrl() ?: "") }
    var epgStatus by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<VodEditorSpec?>(null) }
    val backFocus = remember { FocusRequester() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val activeEditor = editor
    if (activeEditor != null) {
        BackHandler { editor = null }
        TvKeyboardScreen(
            spec = activeEditor.spec,
            onDismiss = { editor = null },
            onConfirm = { value ->
                editor = null
                activeEditor.onConfirm(value)
            },
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        item(key = "vod.header") {
            SettingsPageHeader(
                title = "影视与节目单",
                subtitle = "按确定打开屏幕键盘；输入框聚焦时不会自动弹出键盘",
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
                TvTextField(
                    label = "TVBox 配置地址（config.json）",
                    value = config,
                    nodeId = "settings.pluginConfigField",
                    onClick = {
                        editor =
                            VodEditorSpec(
                                spec =
                                    TvKeyboard(
                                        title = "TVBox 配置地址",
                                        initial = config,
                                        hint = "输入 config.json 地址；清空后保存等于移除配置",
                                    ),
                                onConfirm = { value ->
                                    val trimmed = value.trim()
                                    PluginHost.setPluginConfig(TVBOX_PLUGIN_ID, trimmed.ifEmpty { null })
                                    configStatus = if (trimmed.isEmpty()) "已清空配置" else "已保存配置"
                                },
                            )
                    },
                )
                SettingsButtonRow {
                    SettingsButton(
                        label = "清空配置",
                        nodeId = "settings.config.clear",
                        onClick = {
                            PluginHost.setPluginConfig(TVBOX_PLUGIN_ID, null)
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
                TvTextField(
                    label = "EPG 地址（XMLTV）",
                    value = epgUrl,
                    nodeId = "settings.epgField",
                    onClick = {
                        editor =
                            VodEditorSpec(
                                spec =
                                    TvKeyboard(
                                        title = "EPG 地址（XMLTV）",
                                        initial = epgUrl,
                                        hint = "输入 XMLTV 地址，确定后立即下载并解析节目单",
                                    ),
                                onConfirm = { value ->
                                    val url = value.trim()
                                    if (url.isEmpty()) {
                                        epgStatus = "请输入 EPG（XMLTV）地址"
                                    } else {
                                        epgUrl = url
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
                    },
                )
                SettingsButtonRow {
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
