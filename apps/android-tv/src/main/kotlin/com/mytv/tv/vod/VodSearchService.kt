package com.mytv.tv.vod

import com.mytv.core.plugins.InstalledPlugin
import com.mytv.tv.plugin.PluginHost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 一条可播放来源（插件 + 插件内条目 id）。 */
data class VodSource(
    val pluginId: String,
    val pluginName: String,
    val itemId: String,
    val playable: Boolean,
)

/** 聚合后的影视条目：同一部剧的多插件来源合并到 sources。 */
data class VodItem(
    val key: String,
    val title: String,
    val year: Int?,
    val summary: String?,
    val rating: Double?,
    val sources: List<VodSource>,
)

data class VodHit(
    val pluginId: String,
    val pluginName: String,
    val itemId: String,
    val title: String,
    val year: Int?,
    val summary: String?,
    val rating: Double?,
    val playable: Boolean,
)

/** 单条线路及其剧集（1 基索引）。 */
data class VodLine(
    val index: Int,
    val name: String,
    val episodes: List<Int>,
)

data class VodEpisodeResult(
    val lines: List<VodLine>,
)

data class VodPlayResult(
    val url: String,
    val line: Int,
)

data class VodSearchResult(
    val hits: List<VodHit>,
    val hasMore: Boolean,
)

/**
 * 跨插件搜索/推荐聚合：并发调用所有已启用内容插件，统一解析成 VodHit。
 * 供影视页与 AI Bridge 共用；所有调用都是阻塞的，必须放在后台线程。
 */
object VodSearchService {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_PARALLEL = 4
    private const val CALL_TIMEOUT_SEC = 8L
    private const val SCORE_EXACT = 100
    private const val SCORE_CONTAINS = 60
    private const val SCORE_YEAR = 30
    private const val SCORE_PLAYABLE = 5

    fun contentPlugins(): List<InstalledPlugin> =
        PluginHost.list().filter { plugin ->
            plugin.enabled && (PluginHost.supports(plugin.id, "search") || PluginHost.supports(plugin.id, "recommend"))
        }

    fun playablePlugins(): List<InstalledPlugin> =
        PluginHost.list().filter { plugin -> plugin.enabled && PluginHost.supports(plugin.id, "play") }

    fun searchAll(
        keyword: String,
        page: Int = 1,
    ): VodSearchResult {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            return VodSearchResult(emptyList(), false)
        }
        val results = parallel(contentPlugins()) { plugin -> searchPlugin(plugin, trimmed, page) }
        return combine(results)
    }

    fun searchPlayable(
        keyword: String,
        page: Int = 1,
    ): VodSearchResult {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            return VodSearchResult(emptyList(), false)
        }
        val results = parallel(playablePlugins()) { plugin -> searchPlugin(plugin, trimmed, page) }
        return combine(results)
    }

    fun searchPlugin(
        plugin: InstalledPlugin,
        keyword: String,
        page: Int = 1,
    ): VodSearchResult {
        if (!PluginHost.supports(plugin.id, "search")) {
            return VodSearchResult(emptyList(), false)
        }
        val args = """{"keyword":${JsonPrimitive(keyword)},"page":$page}"""
        val raw =
            runCatching {
                PluginHost.runPlugin(plugin.id, "search", withConfig(plugin.id, args))
            }.getOrNull() ?: return VodSearchResult(emptyList(), false)
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val hasMore = obj?.get("hasMore")?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false
        return VodSearchResult(parseHits(raw, plugin), hasMore)
    }

    fun recommend(plugin: InstalledPlugin): List<VodHit> {
        val raw =
            runCatching {
                PluginHost.runPlugin(
                    plugin.id,
                    "recommend",
                    withConfig(plugin.id, """{"type":"all","page":1}"""),
                )
            }.getOrNull() ?: return emptyList()
        return parseHits(raw, plugin)
    }

    /** 跨插件推荐：并行取所有内容插件的推荐，按「标题+年份」合并，同一部剧保留多个来源（线路）。 */
    fun recommendAll(): List<VodItem> {
        val plugins = contentPlugins()
        if (plugins.isEmpty()) {
            return emptyList()
        }
        val results = parallel(plugins) { plugin -> recommend(plugin) }
        return merge(results.flatten())
    }

    private fun combine(results: List<VodSearchResult>): VodSearchResult =
        VodSearchResult(
            hits = results.flatMap { it.hits },
            hasMore = results.any { it.hasMore },
        )

    /** 单条详情（目前用于 TVBox 条目补豆瓣简介/评分）。 */
    fun detail(
        plugin: InstalledPlugin,
        itemId: String,
    ): VodHit? {
        val raw =
            runCatching {
                PluginHost.runPlugin(
                    plugin.id,
                    "detail",
                    withConfig(plugin.id, """{"id":${JsonPrimitive(itemId)}}"""),
                )
            }.getOrNull() ?: return null
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return VodHit(
            pluginId = plugin.id,
            pluginName = plugin.name,
            itemId = obj["id"]?.jsonPrimitive?.contentOrNull ?: itemId,
            title = title,
            year = obj["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
            summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            rating = obj["rating"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
            playable = PluginHost.supports(plugin.id, "play"),
        )
    }

    fun episodes(
        pluginId: String,
        itemId: String,
    ): VodEpisodeResult {
        val raw =
            runCatching {
                PluginHost.runPlugin(
                    pluginId,
                    "episodes",
                    withConfig(pluginId, """{"id":${JsonPrimitive(itemId)}}"""),
                )
            }.getOrNull() ?: return VodEpisodeResult(emptyList())
        return parseEpisodes(raw)
    }

    fun play(
        pluginId: String,
        itemId: String,
        episode: Int,
        line: Int,
    ): VodPlayResult? {
        val args =
            """{"id":${JsonPrimitive(itemId)},"episode":$episode,"line":$line}"""
        val raw =
            runCatching { PluginHost.runPlugin(pluginId, "play", withConfig(pluginId, args)) }
                .getOrNull() ?: return null
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return null
        val actualLine = obj["line"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: line
        return VodPlayResult(url, actualLine)
    }

    fun parseHits(
        raw: String,
        plugin: InstalledPlugin,
    ): List<VodHit> {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val array = obj["items"] as? JsonArray ?: return emptyList()
        val playable = PluginHost.supports(plugin.id, "play")
        return array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val itemId = item["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = item["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: itemId
            VodHit(
                pluginId = plugin.id,
                pluginName = plugin.name,
                itemId = itemId,
                title = title,
                year = item["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
                summary = item["summary"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                rating = item["rating"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
                playable = playable,
            )
        }
    }

    fun parseEpisodes(raw: String): VodEpisodeResult {
        val obj =
            runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                ?: return VodEpisodeResult(emptyList())
        val lines = obj["lines"] as? JsonArray
        if (lines != null && lines.isNotEmpty()) {
            val parsed =
                lines.mapIndexedNotNull { position, element ->
                    val line = element as? JsonObject ?: return@mapIndexedNotNull null
                    val index = line["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: (position + 1)
                    val name = line["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "线路 $index"
                    val episodes = parseEpisodeIndexes(line["episodes"] as? JsonArray)
                    if (episodes.isEmpty()) null else VodLine(index, name, episodes)
                }
            if (parsed.isNotEmpty()) {
                return VodEpisodeResult(parsed)
            }
        }
        val episodes = parseEpisodeIndexes(obj["episodes"] as? JsonArray)
        return if (episodes.isEmpty()) {
            VodEpisodeResult(emptyList())
        } else {
            VodEpisodeResult(listOf(VodLine(1, "默认线路", episodes)))
        }
    }

    /** 跨插件结果按「标题 + 年份」去重合并，来源插件保留在 sources。 */
    fun merge(hits: List<VodHit>): List<VodItem> {
        val order = mutableListOf<String>()
        val grouped = mutableMapOf<String, MutableList<VodHit>>()
        for (hit in hits) {
            val key = mergeKey(hit.title, hit.year)
            grouped.getOrPut(key) { mutableListOf() }.add(hit)
            if (!order.contains(key)) {
                order.add(key)
            }
        }
        return order.mapNotNull { key ->
            val group = grouped[key] ?: return@mapNotNull null
            if (group.isEmpty()) {
                return@mapNotNull null
            }
            val primary = group.first()
            val sources =
                group
                    .map { VodSource(it.pluginId, it.pluginName, it.itemId, it.playable) }
                    .distinctBy { it.pluginId + "|" + it.itemId }
            VodItem(
                key = key,
                title = primary.title,
                year = group.firstNotNullOfOrNull { it.year },
                summary = group.firstNotNullOfOrNull { it.summary },
                rating = group.mapNotNull { it.rating }.maxOrNull(),
                sources = sources,
            )
        }
    }

    /** 标题/年份匹配评分：精确 > 包含 > 同年前缀，0 表示不匹配。 */
    fun matchScore(
        expectedTitle: String,
        expectedYear: Int?,
        hit: VodHit,
    ): Int {
        val a = normalizeTitle(expectedTitle)
        val b = normalizeTitle(hit.title)
        if (a.isEmpty() || b.isEmpty()) {
            return 0
        }
        val base =
            when {
                a == b -> SCORE_EXACT
                a.contains(b) || b.contains(a) -> SCORE_CONTAINS
                else -> 0
            }
        if (base == 0) {
            return 0
        }
        val yearBonus = if (expectedYear != null && hit.year == expectedYear) SCORE_YEAR else 0
        val playableBonus = if (hit.playable) SCORE_PLAYABLE else 0
        return base + yearBonus + playableBonus
    }

    fun rankMatches(
        expectedTitle: String,
        expectedYear: Int?,
        hits: List<VodHit>,
    ): List<VodHit> =
        hits
            .map { hit -> hit to matchScore(expectedTitle, expectedYear, hit) }
            .filter { (_, score) -> score > 0 }
            .sortedByDescending { (_, score) -> score }
            .map { (hit, _) -> hit }

    private fun normalizeTitle(raw: String): String = raw.trim().lowercase().replace(WHITESPACE, "")

    private fun mergeKey(
        title: String,
        year: Int?,
    ): String {
        val normalized = title.trim().lowercase().replace(WHITESPACE, "")
        return normalized + "|" + (year?.toString() ?: "")
    }

    /** 已保存的插件 config（TVBox 配置地址）注入到调用参数。 */
    private fun withConfig(
        pluginId: String,
        argsJson: String,
    ): String {
        val config = PluginHost.pluginConfig(pluginId) ?: return argsJson
        val obj = runCatching { json.parseToJsonElement(argsJson).jsonObject }.getOrNull() ?: return argsJson
        val fields = obj.toMutableMap()
        fields["config"] = JsonPrimitive(config)
        return JsonObject(fields).toString()
    }

    private fun parseEpisodeIndexes(array: JsonArray?): List<Int> {
        if (array == null) {
            return emptyList()
        }
        return array.mapNotNull { element ->
            when (element) {
                is JsonObject -> element["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                is JsonPrimitive -> element.contentOrNull?.toIntOrNull()
                else -> null
            }
        }
    }

    private fun <T> parallel(
        plugins: List<InstalledPlugin>,
        block: (InstalledPlugin) -> T,
    ): List<T> {
        if (plugins.isEmpty()) {
            return emptyList()
        }
        val pool = Executors.newFixedThreadPool(minOf(plugins.size, MAX_PARALLEL))
        return try {
            val futures = plugins.map { plugin -> pool.submit<T> { block(plugin) } }
            futures.mapNotNull { future ->
                runCatching { future.get(CALL_TIMEOUT_SEC, TimeUnit.SECONDS) }.getOrNull()
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private val WHITESPACE = Regex("\\s+")
}
