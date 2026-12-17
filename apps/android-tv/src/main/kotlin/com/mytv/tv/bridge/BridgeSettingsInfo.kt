package com.mytv.tv.bridge

import com.mytv.feature.live.LiveSession
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.plugin.PluginHost

/**
 * 设置页与管理台共用的只读设置信息 JSON（AI settingsInfo 动作）。
 * 包含 AI 桥接地址/配对码/Token、EPG 源（多源列表/逐源结果）、插件配置与频道范围；需要已授权 token 才能调用。
 */
internal fun buildSettingsInfoJson(
    bridge: BridgeController,
    session: LiveSession,
    tookMs: Long,
): String {
    val epgUrls = EpgHost.savedUrls()
    val epgUrl = epgUrls.firstOrNull()
    val epgUrlJson = if (epgUrl == null) "null" else BridgeJson.str(epgUrl)
    val epgUrlsJson = epgUrls.joinToString(prefix = "[", postfix = "]", separator = ",") { BridgeJson.str(it) }
    val epgSourcesJson =
        EpgHost.lastResults.joinToString(prefix = "[", postfix = "]", separator = ",") { source ->
            val error = source.error?.let { BridgeJson.str(it) } ?: "null"
            val url = BridgeJson.str(source.url)
            val ok = BridgeJson.bool(source.ok)
            """{"url":$url,"count":${source.count},"ok":$ok,"error":$error}"""
        }
    val pluginConfigs =
        PluginHost.list().joinToString(prefix = "{", postfix = "}", separator = ",") { plugin ->
            val config = PluginHost.pluginConfig(plugin.id)
            val value = if (config == null) "null" else BridgeJson.str(config)
            "${BridgeJson.str(plugin.id)}:$value"
        }
    val state = session.state
    return """{"ok":true,"tookMs":$tookMs,"bridge":{"ip":${BridgeJson.str(bridge.localIp())},""" +
        """"port":${bridge.port},"baseUrl":${BridgeJson.str("http://${bridge.localIp()}:${bridge.port}")},""" +
        """"adminUrl":${BridgeJson.str(bridge.adminUrl())},""" +
        """"paired":${BridgeJson.bool(bridge.isPaired())},""" +
        """"pairCode":${BridgeJson.str(bridge.pairCode)},""" +
        """"token":${BridgeJson.str(bridge.currentToken())},"scope":"control"},""" +
        """"epg":{"url":$epgUrlJson,"urls":$epgUrlsJson,"label":${BridgeJson.str(EpgHost.sourceLabel)},""" +
        """"programmes":${EpgHost.guide.size},"dropped":${EpgHost.droppedDuplicates},""" +
        """"sources":$epgSourcesJson},""" +
        """"pluginConfigs":$pluginConfigs,""" +
        """"showingAllChannels":${BridgeJson.bool(state.showingAllChannels)},""" +
        """"totalChannelCount":${state.totalChannelCount},""" +
        """"channelCount":${state.channels.size}}"""
}
