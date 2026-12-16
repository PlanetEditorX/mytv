package com.mytv.tv.bridge

import com.mytv.core.model.Channel
import com.mytv.tv.source.SourceRepository

/**
 * 源切换与状态摘要：把多源聚合的加载、持久化与 URL 脱敏从 BridgeController 里拆出来，
 * 控制器只负责动作分发与回包。
 */
class SourceCommands(
    private val sourceRepository: SourceRepository,
    private val applyChannels: (List<Channel>) -> Unit,
) {
    /** 抓取并聚合多个源；成功后持久化并回调上屏。单个源失败由 repository 兜底。 */
    fun apply(urls: List<String>) {
        val channels = sourceRepository.loadChannels(urls)
        applyChannels(channels)
        sourceRepository.rememberSources(urls)
    }

    /** 回到在线内置源（拉取失败自动走缓存 / assets 快照，不再只加载离线快照） */
    fun reset() {
        val channels = sourceRepository.loadRemoteBuiltIn()
        applyChannels(channels)
        sourceRepository.rememberSources(emptyList())
    }

    /** 当前源列表（脱敏：去掉 userinfo/query/fragment），内置源显示为 assets 路径 */
    fun sourcesJson(): String {
        val urls = sourceRepository.displaySources()
        if (urls.isEmpty()) {
            return "[${BridgeJson.str(SourceRepository.BUILT_IN_LABEL)}]"
        }
        return urls.joinToString(prefix = "[", postfix = "]", separator = ",") { BridgeJson.str(redactUrl(it)) }
    }

    fun describe(): String =
        sourceRepository.displaySources()
            .joinToString(",") { redactUrl(it) }
            .ifEmpty { SourceRepository.BUILT_IN_LABEL }

    private fun redactUrl(url: String): String {
        val noFragment = url.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')
        val schemeEnd = noQuery.indexOf("://")
        if (schemeEnd < 0) {
            return noQuery
        }
        val rest = noQuery.substring(schemeEnd + 3)
        val at = rest.indexOf('@')
        val hostPart = if (at >= 0) rest.substring(at + 1) else rest
        return noQuery.substring(0, schemeEnd + 3) + hostPart
    }
}
