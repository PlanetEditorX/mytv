package com.mytv.tv.bridge

import com.mytv.core.model.Channel
import com.mytv.tv.source.SourceEntry
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.source.ToggleResult
import com.mytv.tv.source.redactSourceUrl
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 源切换与状态摘要：把多源聚合的加载、持久化、源管理与 URL 脱敏从 BridgeController 里拆出来，
 * 控制器只负责动作分发与回包。
 */
class SourceCommands(
    private val sourceRepository: SourceRepository,
    private val applyChannels: (List<Channel>) -> Unit,
    private val applyScope: (List<Channel>, Boolean, Int) -> Unit = { _, _, _ -> },
) {
    /** 分发源管理类动作；不是源动作返回 null，由 BridgeController 继续走其他分支。 */
    fun handle(
        action: String,
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse? =
        when (action) {
            "setChannelScope" -> setScope(args.strArg("all"), startedAt)
            "listSources" -> listSources(startedAt)
            "probeSources" -> probeSources(startedAt)
            "setSourceEnabled" -> setSourceEnabled(args, startedAt)
            "moveSource" -> moveSource(args, startedAt)
            else -> null
        }

    /** 切换频道范围：rawAll=true 显示全部频道，false 仅央视/卫视（默认）；不重新联网。 */
    fun setScope(
        rawAll: String?,
        startedAt: Long,
    ): BridgeResponse {
        if (rawAll == null) {
            return fail(startedAt, "E_BAD_REQUEST", "missing args.all")
        }
        val all =
            rawAll.toBooleanStrictOrNull()
                ?: return fail(startedAt, "E_BAD_REQUEST", "args.all must be true/false")
        val channels = sourceRepository.scope.applyShowingAll(all)
        if (channels.isEmpty()) {
            return fail(startedAt, "E_NO_LINE_AVAILABLE", "channel list not loaded")
        }
        val total = sourceRepository.scope.allChannelCount
        applyScope(channels, all, total)
        val took = System.currentTimeMillis() - startedAt
        return BridgeResponse.json(
            """{"ok":true,"tookMs":$took,"showingAllChannels":$all,""" +
                """"channelCount":${channels.size},"totalChannelCount":$total}""",
        )
    }

    /** 列出频道源（名称/脱敏 URL/启停/探活结果）。 */
    fun listSources(startedAt: Long): BridgeResponse = okWithEntries(startedAt, sourceRepository.registry.snapshot())

    /** 主动探测全部频道源，返回探测后的条目列表。 */
    fun probeSources(startedAt: Long): BridgeResponse =
        try {
            okWithEntries(startedAt, sourceRepository.probeSources())
        } catch (error: Exception) {
            fail(startedAt, "E_INTERNAL", error.message ?: "probe failed")
        }

    /** 启停某个源：{"index":0,"enabled":false}；成功后按新配置重新加载频道。 */
    fun setSourceEnabled(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val index = args.intArg("index")
        val enabled = args.boolArg("enabled")
        if (index == null || enabled == null) {
            return fail(startedAt, "E_BAD_REQUEST", "need int args.index and bool args.enabled")
        }
        return when (sourceRepository.registry.setEnabled(index, enabled)) {
            ToggleResult.NOT_FOUND -> fail(startedAt, "E_BAD_REQUEST", "source index out of range: $index")
            ToggleResult.LAST_ENABLED -> fail(startedAt, "E_BAD_REQUEST", "keep at least one source enabled")
            ToggleResult.OK -> reloadAfterChange(startedAt)
        }
    }

    /** 调整源顺序：{"index":0,"direction":"up"|"down"}；成功后按新顺序重新加载频道。 */
    fun moveSource(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val index = args.intArg("index")
        val direction = args.strArg("direction")
        val up =
            when (direction) {
                "up" -> true
                "down" -> false
                else -> null
            }
        if (index == null || up == null) {
            return fail(startedAt, "E_BAD_REQUEST", "need int args.index and args.direction=up|down")
        }
        if (!sourceRepository.registry.move(index, up)) {
            return fail(startedAt, "E_BAD_REQUEST", "cannot move source $index $direction")
        }
        return reloadAfterChange(startedAt)
    }

    /** 抓取并聚合多个源；成功后持久化并回调上屏。单个源失败由 repository 兜底。 */
    fun apply(urls: List<String>) {
        val channels = sourceRepository.loadChannels(urls)
        applyChannels(channels)
        sourceRepository.rememberSources(urls)
    }

    /** 回到默认内置源（镜像/缓存/assets 快照兜底），并重置注册表为 4 个内置源。 */
    fun reset() {
        sourceRepository.rememberSources(emptyList())
        val channels = sourceRepository.loadConfigured()
        applyChannels(channels)
    }

    /** 当前源列表（脱敏：去掉 userinfo/query/fragment），内置源显示为 assets 路径 */
    fun sourcesJson(): String {
        val urls = sourceRepository.displaySources()
        if (urls.isEmpty()) {
            return "[${BridgeJson.str(SourceRepository.BUILT_IN_LABEL)}]"
        }
        return urls.joinToString(prefix = "[", postfix = "]", separator = ",") { BridgeJson.str(redactSourceUrl(it)) }
    }

    fun describe(): String =
        sourceRepository.displaySources()
            .joinToString(",") { redactSourceUrl(it) }
            .ifEmpty { SourceRepository.BUILT_IN_LABEL }

    private fun reloadAfterChange(startedAt: Long): BridgeResponse =
        try {
            val channels = sourceRepository.loadConfigured()
            applyChannels(channels)
            val took = System.currentTimeMillis() - startedAt
            val entries = entriesJson(sourceRepository.registry.snapshot())
            BridgeResponse.json("""{"ok":true,"tookMs":$took,"channelCount":${channels.size},"entries":$entries}""")
        } catch (error: Exception) {
            fail(startedAt, "E_OFFLINE", error.message ?: "reload failed")
        }

    private fun okWithEntries(
        startedAt: Long,
        entries: List<SourceEntry>,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        return BridgeResponse.json("""{"ok":true,"tookMs":$took,"entries":${entriesJson(entries)}}""")
    }

    private fun entriesJson(entries: List<SourceEntry>): String =
        entries.mapIndexed { index, entry -> entryJson(index, entry) }.joinToString(",", "[", "]")

    private fun entryJson(
        index: Int,
        entry: SourceEntry,
    ): String {
        val probeOk = entry.probeOk?.let { BridgeJson.bool(it) } ?: "null"
        val channels = entry.probeChannels?.toString() ?: "null"
        val at = if (entry.probeAtMs > 0) entry.probeAtMs.toString() else "null"
        return """{"index":$index,"name":${BridgeJson.str(entry.name)},""" +
            """"url":${BridgeJson.str(redactSourceUrl(entry.url))},""" +
            """"builtin":${BridgeJson.bool(entry.builtin)},"enabled":${BridgeJson.bool(entry.enabled)},""" +
            """"probeOk":$probeOk,"probeChannels":$channels,"probeAtMs":$at}"""
    }

    private fun fail(
        startedAt: Long,
        code: String,
        message: String,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = com.mytv.tv.ui.UiRegistry.snapshot().first
        val error = """{"code":"$code","message":"${BridgeJson.escape(message)}"}"""
        return BridgeResponse.json(
            """{"id":null,"ok":false,"tookMs":$took,"stateRevision":$revision,"error":$error}""",
        )
    }
}

private fun JsonObject?.strArg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content

private fun JsonObject?.intArg(key: String): Int? = strArg(key)?.toIntOrNull()

private fun JsonObject?.boolArg(key: String): Boolean? = strArg(key)?.toBooleanStrictOrNull()
