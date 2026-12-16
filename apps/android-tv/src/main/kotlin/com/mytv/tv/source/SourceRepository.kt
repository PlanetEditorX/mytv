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
        return loadBuiltIn()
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
            BUILT_IN_ASSETS.mapNotNull { asset ->
                runCatching {
                    context.assets.open(asset).bufferedReader().use { it.readText() }
                }.getOrNull()?.lineSequence()
                    ?.filterNot { it.trim().equals("#EXTM3U", ignoreCase = true) }
                    ?.joinToString("\n")
            }
        return PlaylistParser.parse("#EXTM3U\n" + bodies.joinToString("\n"))
    }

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

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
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
        private val BUILT_IN_ASSETS = listOf("builtin-iptv.m3u", "builtin-overseas.m3u", "demo.m3u")
        private const val ALIAS_ASSET = "channel_name_alias.json"
        private const val DEFAULTS_ASSET = "default-sources.json"
        const val BUILT_IN_LABEL: String = "内置直播源（IPTV + 海外 + 演示）"
        private const val KEY_URL = "sourceUrl"
        private const val KEY_URLS = "sourceUrls"
        private const val TIMEOUT_MS = 8_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
    }
}
