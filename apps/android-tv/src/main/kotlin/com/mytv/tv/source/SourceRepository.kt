package com.mytv.tv.source

import android.content.Context
import android.util.Log
import com.mytv.core.model.Channel
import com.mytv.core.playlist.AggregateChannelProcessor
import com.mytv.core.playlist.ChannelAliasCatalog
import com.mytv.core.playlist.PlaylistParser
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
class SourceRepository(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("mytv_source", Context.MODE_PRIVATE)

    private val alias: Map<String, List<String>> by lazy { loadAlias() }

    fun savedSourceUrl(): String? = prefs.getString(KEY_URL, null)?.takeIf { it.isNotBlank() }

    /** 已保存的远程源列表；旧版本只有单个 `sourceUrl` 时自动升级成单元素列表 */
    fun savedSourceUrls(): List<String> {
        val stored = prefs.getString(KEY_URLS, null)
        if (stored != null) {
            return stored.split('\n').map { it.trim() }.filter { it.isNotBlank() }
        }
        return savedSourceUrl()?.let { listOf(it) } ?: emptyList()
    }

    fun rememberSource(url: String?) {
        rememberSources(url?.let { listOf(it) } ?: emptyList())
    }

    fun rememberSources(urls: List<String>) {
        prefs.edit().apply {
            putString(KEY_URLS, urls.joinToString("\n"))
            if (urls.size == 1) {
                putString(KEY_URL, urls.first())
            } else {
                remove(KEY_URL)
            }
        }.apply()
    }

    /**
     * 启动加载顺序：用户保存的源 → 默认主源 → 默认备用源 → 内置应急源。
     * 每一组失败只告警并继续下一组，保证冷启动总有一路可用。
     */
    fun loadStartup(): List<Channel> {
        val groups = defaultGroups()
        val candidates =
            listOf(savedSourceUrls(), groups.main, groups.backup)
                .filter { it.isNotEmpty() }
        for (urls in candidates) {
            val channels =
                runCatching { loadChannels(urls) }
                    .onFailure { Log.w(TAG, "source group failed (${urls.size}): ${it.message}") }
                    .getOrNull()
            if (!channels.isNullOrEmpty()) {
                return channels
            }
        }
        return loadRemoteBuiltIn()
    }

    /** 当前实际生效的源列表（用于状态/管理页展示）；空表示内置应急源。 */
    fun displaySources(): List<String> {
        val saved = savedSourceUrls()
        if (saved.isNotEmpty()) {
            return saved
        }
        val groups = defaultGroups()
        return groups.main + groups.backup
    }

    fun loadBuiltIn(): List<Channel> {
        val bodies =
            SNAPSHOT_ASSETS.mapNotNull { asset ->
                runCatching {
                    context.assets.open(asset).bufferedReader().use { it.readText() }
                }.getOrNull()?.lineSequence()
                    ?.filterNot { it.trim().equals("#EXTM3U", ignoreCase = true) }
                    ?.joinToString("\n")
            }
        val remote = PlaylistParser.parse("#EXTM3U\n" + bodies.joinToString("\n"))
        val demo =
            runCatching { context.assets.open("demo.m3u").bufferedReader().use { it.readText() } }
                .getOrNull()
                ?.let { PlaylistParser.parse(it) }
                .orEmpty()
                .filter { it.group == DEBUG_GROUP }
        return defaultSubset(remote) + demo
    }

    /**
     * 在线内置源：启动时拉取 akiralereal/iptv 的 IPTV.m3u / 海外 / 网络分享，
     * 逐源走 GitHub 镜像回退，成功写缓存；全部失败用上次缓存，再失败用 assets 快照。
     */
    fun loadRemoteBuiltIn(): List<Channel> {
        val pool = Executors.newFixedThreadPool(REMOTE_SOURCES.size)
        val bodies =
            try {
                val futures =
                    REMOTE_SOURCES.map { source ->
                        pool.submit<String?> { fetchRemotePlaylist(source) }
                    }
                futures.mapNotNull { future ->
                    runCatching { future.get(REMOTE_TOTAL_TIMEOUT_SEC, TimeUnit.SECONDS) }.getOrNull()
                }
            } finally {
                pool.shutdownNow()
            }
        val demo =
            runCatching { context.assets.open("demo.m3u").bufferedReader().use { it.readText() } }.getOrNull()
        val parsed =
            if (bodies.isEmpty()) {
                emptyList()
            } else {
                PlaylistParser.parse(
                    "#EXTM3U\n" +
                        bodies.joinToString("\n") { body ->
                            body.lineSequence()
                                .filterNot { it.trim().equals("#EXTM3U", ignoreCase = true) }
                                .joinToString("\n")
                        },
                )
            }
        val demoChannels = demo?.let { PlaylistParser.parse(it) }.orEmpty()
        val channels =
            (defaultSubset(parsed) + demoChannels.filter { it.group == DEBUG_GROUP })
                .mapNotNull { channel ->
                    val lines = channel.lines.filterNot { line -> isExpired(line.url) }
                    if (lines.isEmpty()) null else channel.copy(lines = lines)
                }
        val base = channels.ifEmpty { defaultSubset(loadBuiltIn()) }
        return base.filterNot { isUltraHd(it.name) } + base.filter { isUltraHd(it.name) }
    }

    /** 默认只保留央视/卫视；其它 600+ 频道不进入启动列表（与 mytv-node 聚合策略一致）。 */
    private fun defaultSubset(channels: List<Channel>): List<Channel> =
        channels.filter { channel -> channel.group in DEFAULT_GROUPS }

    private val probe = ChannelProbe(prefs) { url, timeout -> fetchText(url, timeout) }

    fun probeAndReorder(channels: List<Channel>): List<Channel> = probe.probeAndReorder(channels)

    /** 丢弃带 expire=<秒级时间戳> 且已过期的线路；频道没有任何可用线路时整条移除。 */
    private fun isExpired(url: String): Boolean {
        val raw = EXPIRE_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return raw * MILLIS_PER_SECOND < System.currentTimeMillis()
    }

    /** 4K/2160 频道排到最后：部分 TV 盒子解码不了 HEVC 4K，避免默认第一个就报错。 */
    private fun isUltraHd(name: String): Boolean = name.contains("4K", ignoreCase = true) || name.contains("2160")

    private fun fetchRemotePlaylist(source: RemoteSource): String? {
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
        val processor = AggregateChannelProcessor(ChannelAliasCatalog.normalizer(alias))
        val sources = urls.mapIndexedNotNull { index, url -> fetchSource(url, index) }
        check(sources.isNotEmpty()) { "all ${urls.size} sources failed" }
        return processor.merge(sources, selectedChannels = null)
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
            savedSourceUrls().isEmpty() -> "默认源（${urls.size} 个）"
            urls.size == 1 -> urls.first()
            else -> "${urls.size} 个源聚合"
        }
    }

    private data class DefaultGroups(
        val main: List<String>,
        val backup: List<String>,
    )

    private data class RemoteSource(
        val name: String,
        val url: String,
        val fallbackAsset: String?,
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
    ): AggregateChannelProcessor.SourceChannels? =
        runCatching { fetchAndParse(url) }
            .onFailure { Log.w(TAG, "source #${index + 1} failed: ${it.message}") }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?.let { AggregateChannelProcessor.SourceChannels(sourceLabel(url, index), it) }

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
        private val REMOTE_SOURCES =
            listOf(
                RemoteSource(
                    name = "合集精选",
                    url = "https://raw.githubusercontent.com/zilong7728/Collect-IPTV/refs/heads/main/best_sorted.m3u8",
                    fallbackAsset = null,
                ),
                RemoteSource(
                    name = "精选",
                    url = "https://raw.githubusercontent.com/akiralereal/iptv/refs/heads/main/IPTV.m3u",
                    fallbackAsset = "builtin-iptv.m3u",
                ),
                RemoteSource(
                    name = "海外",
                    url = "https://raw.githubusercontent.com/akiralereal/iptv/refs/heads/main/IPTV-overseas.m3u",
                    fallbackAsset = "builtin-overseas.m3u",
                ),
                RemoteSource(
                    name = "网络分享",
                    url = "https://raw.githubusercontent.com/akiralereal/iptv/main/from-the-web/from-the-web.m3u",
                    fallbackAsset = null,
                ),
            )
        private const val ALIAS_ASSET = "channel_name_alias.json"
        private const val DEFAULTS_ASSET = "default-sources.json"
        private const val REMOTE_TIMEOUT_MS = 4_000
        private const val REMOTE_TOTAL_TIMEOUT_SEC = 12L
        private val DEFAULT_GROUPS = setOf("央视频道", "卫视频道")
        private const val DEBUG_GROUP = "调试"
        private const val GH_RAW = "https://raw.githubusercontent.com/"
        private const val GHFAST = "https://ghfast.top/"
        private const val GH_PROXY = "https://gh-proxy.com/"
        private const val JSDELIVR_GH = "https://gcore.jsdelivr.net/gh/"
        private val EXPIRE_PARAM = Regex("[?&]expire=(\\d+)")
        private const val MILLIS_PER_SECOND = 1_000L
        const val BUILT_IN_LABEL: String = "内置直播源（央视/卫视 + 调试）"
        private const val KEY_URL = "sourceUrl"
        private const val KEY_URLS = "sourceUrls"
        private const val TIMEOUT_MS = 8_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
    }
}
