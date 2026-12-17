package com.mytv.tv.source

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.model.Channel
import com.mytv.core.playlist.AggregateChannelProcessor
import com.mytv.core.playlist.ChannelAliasCatalog
import com.mytv.core.playlist.PlaylistParser
import com.mytvnode.node.NodeRuntime
import com.mytvnode.node.NodeStatus
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 源管理：内置 assets 源 + 远程 URL 源（AI Bridge setSource / setSources 驱动）。
 * 远程源地址持久化在 SharedPreferences，启动时优先使用；失败回退内置源。
 *
 * 多个远程源按标准频道名聚合线路并重建成「央视 / 卫视 / 其他」三组。
 */
@Suppress("TooManyFunctions")
class SourceRepository(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("mytv_source", Context.MODE_PRIVATE)

    private val alias: Map<String, List<String>> by lazy { loadAlias() }

    private val aggregator: SourceAggregator by lazy { SourceAggregator(alias) }

    /** 变更计数：源启停/排序/探活后自增，供设置页刷新。 */
    var revision: Int by mutableStateOf(0)
        private set

    /** 频道展示范围（默认仅央视/卫视，可切换全部频道）。 */
    val scope = ChannelScope(prefs)

    /** 频道源注册表：内置 4 源 + 自定义源，启停/顺序/探活结果持久化。 */
    val registry = SourceRegistry(prefs) { revision += 1 }

    /** 用户自定义源列表（未自定义或默认内置源时为空）。 */
    fun savedSourceUrls(): List<String> = if (registry.isCustom()) registry.enabledUrls() else emptyList()

    fun rememberSources(urls: List<String>) {
        if (urls.isEmpty()) {
            registry.resetToBuiltIn()
        } else {
            registry.replaceWithCustom(urls)
        }
    }

    /**
     * 启动加载顺序：注册表启用的源 → 默认主源 → 默认备用源 → 内置应急源。
     * 每一组失败只告警并继续下一组，保证冷启动总有一路可用。
     */
    fun loadStartup(): List<Channel> = withWebSources(context, loadStartupBase())

    private fun loadStartupBase(): List<Channel> {
        val local = loadNodeSource(context) { url -> loadChannels(listOf(url)) }
        if (!local.isNullOrEmpty()) {
            Log.i(TAG, "node aggregated source used: ${local.size} channels")
            return local
        }
        val configured =
            runCatching { loadConfigured() }
                .onFailure { Log.w(TAG, "configured sources failed: ${it.message}") }
                .getOrNull()
        return configured?.takeIf { it.isNotEmpty() } ?: loadFallback()
    }

    /** 注册表全部失败时的兜底：assets/default-sources.json 的 main/backup，最后内置在线源。 */
    private fun loadFallback(): List<Channel> {
        val groups = defaultGroups()
        val fallback =
            listOf(groups.main, groups.backup)
                .filter { it.isNotEmpty() }
                .firstNotNullOfOrNull { urls ->
                    runCatching { loadChannels(urls) }
                        .onFailure { Log.w(TAG, "source group failed (${urls.size}): ${it.message}") }
                        .getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                }
        return fallback ?: loadRemoteBuiltIn()
    }

    /** 当前实际生效的源列表（用于状态/管理页展示）；空表示内置应急源。 */
    fun displaySources(): List<String> {
        val saved = savedSourceUrls()
        return when {
            saved.isNotEmpty() -> saved
            !registry.isDefaultBuiltIn() -> registry.enabledUrls()
            else -> defaultGroups().let { it.main + it.backup }
        }
    }

    /** 按注册表当前启用项与顺序加载频道；全是内置源时走镜像/缓存链路。 */
    fun loadConfigured(): List<Channel> {
        val enabled = registry.snapshot().filter { it.enabled }
        check(enabled.isNotEmpty()) { "no enabled source" }
        if (enabled.any { !it.builtin }) {
            return loadChannels(enabled.map { it.url })
        }
        return loadRemoteBuiltIn(enabled)
    }

    /** 主动探测全部源并写回探活结果（设置页“探测全部源”与 AI probeSources）。 */
    fun probeSources(): List<SourceEntry> = sourceProbe.probeAll(registry)

    fun loadBuiltIn(): List<Channel> {
        val snapshotSources =
            SNAPSHOT_ASSETS.mapNotNull { asset ->
                val body =
                    runCatching {
                        context.assets.open(asset).bufferedReader().use { it.readText() }
                    }.getOrNull() ?: return@mapNotNull null
                aggregator.parseSource(asset, body, ::isExpired)
            }
        val demo =
            runCatching { context.assets.open("demo.m3u").bufferedReader().use { it.readText() } }
                .getOrNull()
                ?.let { aggregator.demoChannels(it) }
                .orEmpty()
        val sources =
            if (demo.isNotEmpty()) {
                snapshotSources + AggregateChannelProcessor.SourceChannels(DEBUG_GROUP, demo)
            } else {
                snapshotSources
            }
        return scope.remember(aggregator.aggregate(sources))
    }

    /**
     * 按给定内置源（默认全部 4 个）并行拉取：逐源走 GitHub 镜像回退，成功写缓存；
     * 全部失败用上次缓存，再失败用 assets 快照。探活结果写回注册表。
     *
     * 每个源单独解析后跨源聚合：同名频道合并线路、统一成标准台名，4K 线路排在同频道最前。
     */
    fun loadRemoteBuiltIn(entries: List<SourceEntry> = BuiltinSources.all): List<Channel> {
        val sources =
            fetchEntries(entries).mapNotNull { (entry, body) ->
                aggregator.parseSource(entry.name, body, ::isExpired)
            }
        val demo =
            runCatching { context.assets.open("demo.m3u").bufferedReader().use { it.readText() } }
                .getOrNull()
                ?.let { aggregator.demoChannels(it) }
                .orEmpty()
        val merged =
            aggregator.aggregate(
                if (demo.isNotEmpty()) {
                    sources + AggregateChannelProcessor.SourceChannels(DEBUG_GROUP, demo)
                } else {
                    sources
                },
            )
        if (merged.isEmpty()) {
            return loadBuiltIn()
        }
        return scope.remember(merged)
    }

    /** 并行拉取内置源（带镜像/缓存）并记录每个源的探活结果，返回成功拿到的清单正文。 */
    private fun fetchEntries(entries: List<SourceEntry>): List<Pair<SourceEntry, String>> {
        if (entries.isEmpty()) {
            return emptyList()
        }
        val pool = Executors.newFixedThreadPool(entries.size)
        return try {
            val futures =
                entries.map { entry ->
                    pool.submit<Pair<SourceEntry, String?>> { entry to fetchRemotePlaylist(entry) }
                }
            val fetched =
                futures.mapNotNull { future ->
                    runCatching { future.get(REMOTE_TOTAL_TIMEOUT_SEC, TimeUnit.SECONDS) }.getOrNull()
                }
            val now = System.currentTimeMillis()
            fetched.forEach { (entry, body) ->
                val text = body.orEmpty()
                val ok = text.contains("#EXTINF")
                val count =
                    if (ok) {
                        text.lineSequence().count { it.trim().startsWith("#EXTINF", ignoreCase = true) }
                    } else {
                        0
                    }
                registry.recordProbe(entry.url, ok, count, now)
            }
            fetched.mapNotNull { (entry, body) -> body?.takeIf { it.isNotBlank() }?.let { entry to it } }
        } finally {
            pool.shutdownNow()
        }
    }

    private val probe = ChannelProbe(prefs) { url, timeout -> fetchText(url, timeout) }

    private val sourceProbe =
        SourceProbe(
            fetchBuiltin = { entry -> fetchRemotePlaylist(entry) },
            fetchCustom = { url -> runCatching { fetchText(url) }.getOrNull() },
        )

    fun probeAndReorder(channels: List<Channel>): List<Channel> = probe.probeAndReorder(channels)

    /** 丢弃带 expire=<秒级时间戳> 且已过期的线路；频道没有任何可用线路时整条移除。 */
    private fun isExpired(url: String): Boolean {
        val raw = EXPIRE_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return raw * MILLIS_PER_SECOND < System.currentTimeMillis()
    }

    private fun fetchRemotePlaylist(source: SourceEntry): String? {
        var fetched: String? = null
        for (candidate in mirrorCandidates(source.url)) {
            if (fetched != null) {
                break
            }
            val text =
                runCatching { fetchText(candidate, REMOTE_TIMEOUT_MS) }
                    .onFailure { Log.w(TAG, "builtin fetch failed: ${source.name} $candidate ${it.message}") }
                    .getOrNull()
            if (!text.isNullOrBlank() && text.contains("#EXTINF")) {
                prefs.edit().putString(cacheKey(source.url), text).apply()
                Log.i(TAG, "builtin fetched: ${source.name} ${text.length} bytes")
                fetched = text
            }
        }
        val cached = prefs.getString(cacheKey(source.url), null)?.takeIf { it.contains("#EXTINF") }
        if (fetched == null && cached != null) {
            Log.i(TAG, "builtin cache used: ${source.name}")
        }
        val fallback =
            source.fallbackAsset?.let { asset ->
                runCatching { context.assets.open(asset).bufferedReader().use { it.readText() } }.getOrNull()
            }
        if (fetched == null && cached == null) {
            Log.i(TAG, "builtin snapshot used: ${source.name}")
        }
        return fetched ?: cached ?: fallback
    }

    private fun mirrorCandidates(raw: String): List<String> =
        buildList {
            add(raw)
            if (raw.contains("raw.githubusercontent.com")) {
                add(raw.replace(GH_RAW, GHFAST + GH_RAW))
                add(raw.replace(GH_RAW, GH_PROXY + GH_RAW))
                add(raw.replace(GH_RAW, JSDELIVR_GH).replace("/refs/heads/", "@"))
            }
        }

    private fun cacheKey(url: String): String = "builtin:$url"

    /**
     * 加载远程源：逐个抓取后跨源聚合；单个源失败不影响其他源，全部失败才抛错。
     * 调用方负责放到后台线程。
     */
    fun loadChannels(urls: List<String>): List<Channel> {
        if (urls.isEmpty()) {
            return loadBuiltIn()
        }
        val sources = urls.mapIndexedNotNull { index, url -> fetchSource(url, index) }
        check(sources.isNotEmpty()) { "all ${urls.size} sources failed" }
        return scope.remember(aggregator.aggregate(sources))
    }

    /** 阻塞下载并解析，调用方负责放到后台线程。8 秒超时。 */
    fun fetchAndParse(url: String): List<Channel> {
        val text = fetchText(url)
        val channels = PlaylistParser.parse(text)
        check(channels.isNotEmpty()) { "playlist parsed to 0 channels" }
        return channels
    }

    fun describeSource(): String {
        val urls = displaySources()
        return when {
            urls.isEmpty() -> BUILT_IN_LABEL
            savedSourceUrls().isNotEmpty() && urls.size == 1 -> urls.first()
            savedSourceUrls().isNotEmpty() -> "${urls.size} 个源聚合"
            registry.isDefaultBuiltIn() -> "默认源（${urls.size} 个）"
            else -> "内置直播源（启用 ${urls.size}/${registry.snapshot().size}）"
        }
    }

    private data class DefaultGroups(
        val main: List<String>,
        val backup: List<String>,
    )

    /** 读取 assets/default-sources.json 的主/备源；缺文件或格式错误时视为空。 */
    private fun defaultGroups(): DefaultGroups {
        val text =
            runCatching {
                context.assets.open(DEFAULTS_ASSET).bufferedReader().use { it.readText() }
            }.getOrNull()
        val root = text?.let { runCatching { JSONObject(it) }.getOrNull() }
        return DefaultGroups(
            main = root?.let { readUrlList(it, "main") } ?: emptyList(),
            backup = root?.let { readUrlList(it, "backup") } ?: emptyList(),
        )
    }

    private fun readUrlList(
        root: JSONObject,
        key: String,
    ): List<String> {
        val array = root.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optString(index).trim().takeIf { url ->
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }
        }
    }

    private fun fetchSource(
        url: String,
        index: Int,
    ): AggregateChannelProcessor.SourceChannels? {
        val parsed =
            runCatching { fetchAndParse(url) }
                .onFailure { Log.w(TAG, "source #${index + 1} failed: ${it.message}") }
                .getOrNull()
        registry.recordProbe(url, !parsed.isNullOrEmpty(), parsed?.size ?: 0, System.currentTimeMillis())
        return parsed
            ?.takeIf { it.isNotEmpty() }
            ?.let { channels -> AggregateChannelProcessor.SourceChannels(sourceLabel(url, index), channels) }
    }

    private fun sourceLabel(
        url: String,
        index: Int,
    ): String = runCatching { URL(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "源${index + 1}"

    private fun loadAlias(): Map<String, List<String>> =
        runCatching {
            context.assets.open(ALIAS_ASSET).bufferedReader().use { ChannelAliasCatalog.parse(it.readText()) }
        }.onFailure { Log.w(TAG, "alias load failed: ${it.message}") }
            .getOrDefault(emptyMap())

    private fun fetchText(
        url: String,
        timeoutMs: Int = TIMEOUT_MS,
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "mytv/0.1")
        return try {
            val code = connection.responseCode
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP $code")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val TAG = "MYTV_SOURCE"
        private val SNAPSHOT_ASSETS = listOf("builtin-iptv.m3u", "builtin-overseas.m3u")
        private const val ALIAS_ASSET = "channel_name_alias.json"
        private const val DEFAULTS_ASSET = "default-sources.json"
        private const val REMOTE_TIMEOUT_MS = 4_000
        private const val REMOTE_TOTAL_TIMEOUT_SEC = 12L
        private const val DEBUG_GROUP = "调试"
        private const val GH_RAW = "https://raw.githubusercontent.com/"
        private const val GHFAST = "https://ghfast.top/"
        private const val GH_PROXY = "https://gh-proxy.com/"
        private const val JSDELIVR_GH = "https://gcore.jsdelivr.net/gh/"
        private val EXPIRE_PARAM = Regex("[?&]expire=(\\d+)")
        private const val MILLIS_PER_SECOND = 1_000L
        const val BUILT_IN_LABEL: String = "内置直播源（央视/卫视 + 调试）"
        private const val TIMEOUT_MS = 8_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
    }
}

/**
 * 内嵌聚合服务就绪且已产出清单时优先读取它的 M3U；否则返回 null 交回原有回退链。
 * 由 [SourceRepository.loadStartup] 调用，把 HTTP 抓取动作注入进来避免循环依赖。
 */
private fun loadNodeSource(
    context: Context,
    load: (String) -> List<Channel>,
): List<Channel>? {
    return NodeRuntime
        .read(context)
        ?.takeIf {
            it.state == NodeStatus.State.RUNNING.name &&
                it.port > 0 &&
                NodeRuntime.hasPlaylist(context)
        }?.let { info ->
            runCatching { load("http://127.0.0.1:${info.port}/interface.m3u") }
                .onFailure { Log.w("MYTV_SOURCE", "node source failed: ${it.message}") }
                .getOrNull()
        }
}
