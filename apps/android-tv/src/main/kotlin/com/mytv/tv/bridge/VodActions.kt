package com.mytv.tv.bridge

import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.UiRegistry
import com.mytv.tv.vod.VodController
import com.mytv.tv.vod.VodPlayMeta
import com.mytv.tv.vod.VodSearchService
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 影视相关 AI Bridge 动作：播放/搜索/进度/暂停。 */
class VodActions(
    private val vodController: VodController,
    private val onMain: (() -> Unit) -> Unit,
) {
    /** {"id":"a2","episode":1,"pluginId":"...","line":1} */
    fun play(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val itemId = args.arg("id")
        if (itemId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        val episode = args.arg("episode")?.toIntOrNull() ?: 1
        val line = args.arg("line")?.toIntOrNull() ?: 1
        val pluginId = args.arg("pluginId") ?: DEFAULT_PLUGIN
        return try {
            val play = VodSearchService.play(pluginId, itemId, episode, line)
            if (play == null) {
                return actionError(startedAt, "E_PLUGIN_FAILED", "plugin returned no url")
            }
            onMain {
                val plugin = PluginHost.list().firstOrNull { it.id == pluginId }
                val title = plugin?.let { VodSearchService.detail(it, itemId)?.title } ?: itemId
                vodController.play(
                    play.url,
                    title,
                    "vod:$itemId:$episode",
                    VodPlayMeta(pluginId, itemId, play.line),
                )
            }
            val took = System.currentTimeMillis() - startedAt
            BridgeResponse.json(
                """{"ok":true,"tookMs":$took,"url":"${BridgeJson.escape(play.url)}","line":${play.line}}""",
            )
        } catch (error: Exception) {
            actionError(startedAt, "E_PLUGIN_FAILED", error.message ?: "play failed")
        }
    }

    /** 跨插件搜索：{"keyword":"庆余年"}，返回聚合去重后的条目与来源。 */
    fun search(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val keyword = args.arg("keyword")?.trim()
        if (keyword.isNullOrEmpty()) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.keyword")
        }
        return try {
            val page = args.arg("page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val result = VodSearchService.searchAll(keyword, page)
            val items = VodSearchService.merge(result.hits)
            val took = System.currentTimeMillis() - startedAt
            val payload =
                items.joinToString(prefix = "[", postfix = "]", separator = ",") { item ->
                    val sources =
                        item.sources.joinToString(prefix = "[", postfix = "]", separator = ",") { source ->
                            val plugin = BridgeJson.str(source.pluginId)
                            val item = BridgeJson.str(source.itemId)
                            val playable = BridgeJson.bool(source.playable)
                            """{"pluginId":$plugin,"itemId":$item,"playable":$playable}"""
                        }
                    """{"title":${BridgeJson.str(item.title)},"year":${item.year ?: 0}"""
                        .plus(",\"rating\":${item.rating ?: 0},\"sources\":$sources}")
                }
            val hasMore = BridgeJson.bool(result.hasMore)
            BridgeResponse.json(
                """{"ok":true,"tookMs":$took,"hits":${result.hits.size},"hasMore":$hasMore,"items":$payload}""",
            )
        } catch (error: Exception) {
            actionError(startedAt, "E_PLUGIN_FAILED", error.message ?: "search failed")
        }
    }

    fun seek(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val ms = args.arg("ms")?.toLongOrNull()
        if (ms == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.ms")
        }
        onMain { vodController.seekTo(ms) }
        return actionOk(startedAt)
    }

    fun pause(startedAt: Long): BridgeResponse {
        onMain { vodController.togglePause() }
        return actionOk(startedAt)
    }

    private fun actionOk(startedAt: Long): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        return BridgeResponse.json(
            """{"id":null,"ok":true,"tookMs":$took,"stateRevision":$revision,"error":null}""",
        )
    }

    private fun actionError(
        startedAt: Long,
        code: String,
        message: String,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        val escaped = BridgeJson.escape(message)
        val body =
            "{\"id\":null,\"ok\":false,\"tookMs\":$took,\"stateRevision\":$revision," +
                "\"error\":{\"code\":\"$code\",\"message\":\"$escaped\"}}"
        return BridgeResponse.json(body)
    }

    companion object {
        private const val DEFAULT_PLUGIN = "com.mytv.demodb"
    }
}

private fun JsonObject?.arg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content
