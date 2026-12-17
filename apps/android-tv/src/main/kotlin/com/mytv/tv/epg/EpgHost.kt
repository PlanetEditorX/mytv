package com.mytv.tv.epg

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.epg.EpgEntry
import com.mytv.core.epg.EpgGuide
import com.mytv.core.epg.EpgMerger
import com.mytv.core.epg.XmltvParser
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId

/**
 * EPG 源管理：支持多个远程 XMLTV URL（列表顺序即优先级），逐源下载解析后由 [EpgMerger] 合并去重。
 * 每个成功源各缓存一份 XML（`filesDir/epg-cache/epg-<n>.xml`），启动时离线恢复；旧版单源缓存 `filesDir/epg.xml` 仍兼容读取。
 * 解析交给 core:epg 的 XmltvParser；本类只负责下载/缓存/合并/状态。
 */
object EpgHost {
    /** 单个源的刷新结果：成功时 count 为解析条数；失败时 error 非空。 */
    data class SourceResult(
        val url: String,
        val count: Int,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null
    }

    private class Fetched(
        val url: String,
        val text: String? = null,
        val entries: List<EpgEntry> = emptyList(),
        val error: String? = null,
    )

    private var context: Context? = null
    private var cacheDir: File? = null

    var guide: EpgGuide by mutableStateOf(EpgGuide())
        private set

    var sourceLabel: String by mutableStateOf("未配置（演示数据）")
        private set

    /** 源时区与设备时区不一致时的提示；一致或未知时为 null。 */
    var offsetWarning: String? by mutableStateOf(null)
        private set

    /** 最近一次刷新的逐源结果（顺序与配置一致），供 UI 与 settingsInfo 展示。 */
    var lastResults: List<SourceResult> by mutableStateOf(emptyList())
        private set

    /** 最近一次合并中被去重/覆盖的条目数。 */
    var droppedDuplicates: Int by mutableStateOf(0)
        private set

    fun init(appContext: Context) {
        if (context != null) {
            return
        }
        context = appContext.applicationContext
        cacheDir = File(appContext.filesDir, CACHE_DIR).apply { mkdirs() }
        loadCached()
    }

    /** 已配置的 EPG 源列表（按优先级）；兼容旧版单源 `epgUrl` 键。 */
    fun savedUrls(): List<String> {
        val prefs = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs?.getString(KEY_URLS, null) ?: prefs?.getString(KEY_URL, null).orEmpty()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** 首个源地址（兼容旧调用）；多源时优先用 [savedUrls]。 */
    fun savedUrl(): String? = savedUrls().firstOrNull()

    /** 单源刷新（AI Bridge setEpg url）：替换为单个源。返回合并后的节目条数。 */
    fun refresh(url: String): Int {
        refreshAll(listOf(url))
        return guide.size
    }

    /**
     * 多源刷新：各源并行下载解析、互不影响；全部失败才抛异常。
     * 成功源按配置顺序缓存并合并去重；失败源不进入本次合并（保留配置，下次刷新重试）。
     * 调用方负责放到后台线程。
     */
    fun refreshAll(urls: List<String>): List<SourceResult> {
        val cleaned = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        check(cleaned.isNotEmpty()) { "EPG 地址为空" }
        val fetched = fetchAll(cleaned)
        val ok = fetched.filter { it.error == null && it.entries.isNotEmpty() }
        if (ok.isEmpty()) {
            error(
                "全部 EPG 源加载失败：" +
                    fetched.joinToString("；") { "${hostOf(it.url)}（${it.error ?: "无节目"}）" },
            )
        }
        persistCache(ok)
        val merged = EpgMerger.merge(ok.map { it.entries })
        val results = fetched.map { SourceResult(it.url, it.entries.size, it.error) }
        guide = EpgGuide(merged.entries)
        droppedDuplicates = merged.dropped
        lastResults = results
        sourceLabel = buildLabel(ok.map { it.url }, results.count { !it.ok })
        updateOffsetWarning(ok.mapNotNull { it.text })
        saveUrls(cleaned)
        return results
    }

    fun loadCached(): Int {
        val sources = readCachedSources()
        if (sources.isEmpty()) {
            return 0
        }
        val merged = EpgMerger.merge(sources.map { it.second })
        guide = EpgGuide(merged.entries)
        droppedDuplicates = merged.dropped
        val urls = savedUrls()
        sourceLabel =
            if (urls.size > 1) {
                buildLabel(sources.map { it.first }, (urls.size - sources.size).coerceAtLeast(0))
            } else {
                urls.firstOrNull() ?: "本地缓存"
            }
        lastResults = emptyList()
        updateOffsetWarning(readCachedTexts())
        return guide.size
    }

    fun clear() {
        cacheDir?.listFiles()?.filter { it.name.startsWith(CACHE_PREFIX) }?.forEach { it.delete() }
        context?.let { File(it.filesDir, LEGACY_CACHE).delete() }
        guide = EpgGuide()
        sourceLabel = "未配置（演示数据）"
        lastResults = emptyList()
        droppedDuplicates = 0
        offsetWarning = null
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()?.remove(KEY_URLS)?.remove(KEY_URL)?.apply()
    }

    /** 源时区与设备当前时区不一致时给出提示（按分钟比较，多源时列出所有不一致的偏移）。 */
    private fun updateOffsetWarning(texts: List<String>) {
        val offsets = texts.mapNotNull { XmltvParser.detectOffsetMinutes(it) }.distinct()
        if (offsets.isEmpty()) {
            offsetWarning = null
            return
        }
        val deviceOffset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds / SECONDS_PER_MINUTE
        val mismatched = offsets.filter { it != deviceOffset }
        offsetWarning =
            if (mismatched.isEmpty()) {
                null
            } else {
                "EPG 源时区 ${mismatched.joinToString("/") { formatOffset(it) }} 与设备 " +
                    "${formatOffset(deviceOffset)} 不一致，节目时间可能偏移"
            }
    }

    private fun formatOffset(minutes: Int): String {
        val sign = if (minutes < 0) "-" else "+"
        val abs = kotlin.math.abs(minutes)
        return "%s%02d:%02d".format(sign, abs / MINUTES_PER_HOUR, abs % MINUTES_PER_HOUR)
    }

    /** UI 状态文案：合并条数 + 成功源数 + 去重数 + 失败源明细。 */
    fun formatSummary(
        results: List<SourceResult>,
        mergedCount: Int,
        dropped: Int,
    ): String {
        val okCount = results.count { it.ok }
        val builder = StringBuilder("已加载 $mergedCount 条节目（$okCount 个源")
        if (dropped > 0) {
            builder.append("，合并去重 -$dropped")
        }
        builder.append("）")
        val failed = results.filter { !it.ok }
        if (failed.isNotEmpty()) {
            builder.append("；失败 ${failed.size} 个：")
            builder.append(failed.joinToString("、") { "${hostOf(it.url)} ${it.error ?: "失败"}" })
        }
        return builder.toString()
    }

    private fun fetchAll(urls: List<String>): List<Fetched> {
        val slots = arrayOfNulls<Fetched>(urls.size)
        val workers =
            urls.mapIndexed { index, url ->
                Thread({ slots[index] = fetch(url) }, "epg-fetch-$index").apply { start() }
            }
        workers.forEach { it.join() }
        return slots.mapIndexed { index, value -> value ?: Fetched(urls[index], error = "下载线程异常") }
    }

    private fun fetch(url: String): Fetched =
        try {
            val text = download(url)
            val entries = XmltvParser.parse(text)
            if (entries.isEmpty()) {
                Fetched(url, error = "解析到 0 条节目")
            } else {
                Fetched(url, text = text, entries = entries)
            }
        } catch (error: IOException) {
            Fetched(url, error = error.message ?: "下载失败")
        } catch (error: IllegalStateException) {
            Fetched(url, error = error.message ?: "解析失败")
        }

    private fun persistCache(ok: List<Fetched>) {
        val dir = cacheDir ?: return
        dir.listFiles()?.filter { it.name.startsWith(CACHE_PREFIX) }?.forEach { it.delete() }
        ok.forEachIndexed { index, source ->
            val text = source.text ?: return@forEachIndexed
            File(dir, "$CACHE_PREFIX$index.xml").writeText(text)
        }
        context?.let { File(it.filesDir, LEGACY_CACHE).delete() }
    }

    /** 读取缓存源（按优先级）：`epg-<n>.xml`，兼容旧版 `epg.xml`。返回 (url, entries)。 */
    private fun readCachedSources(): List<Pair<String, List<EpgEntry>>> {
        val urls = savedUrls()
        val indexed =
            cacheDir?.listFiles()
                ?.filter { it.name.startsWith(CACHE_PREFIX) && it.name.endsWith(".xml") }
                ?.sortedBy { it.name.removePrefix(CACHE_PREFIX).removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE }
                ?.map { file -> XmltvParser.parse(file.readText()) }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        val sources = if (indexed.isNotEmpty()) indexed else readLegacyCache()
        return sources.mapIndexed { index, entries -> (urls.getOrNull(index) ?: "本地缓存") to entries }
    }

    private fun readLegacyCache(): List<List<EpgEntry>> {
        val legacy = context?.let { File(it.filesDir, LEGACY_CACHE) }?.takeIf { it.isFile } ?: return emptyList()
        val entries = XmltvParser.parse(legacy.readText())
        return if (entries.isEmpty()) emptyList() else listOf(entries)
    }

    /** 缓存源原始文本（按优先级），用于时区检测；解析失败的缓存跳过。 */
    private fun readCachedTexts(): List<String> {
        val indexed =
            cacheDir?.listFiles()
                ?.filter { it.name.startsWith(CACHE_PREFIX) && it.name.endsWith(".xml") }
                ?.sortedBy { it.name.removePrefix(CACHE_PREFIX).removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE }
                ?.map { it.readText() }
                ?.filter { XmltvParser.parse(it).isNotEmpty() }
                .orEmpty()
        if (indexed.isNotEmpty()) {
            return indexed
        }
        return legacyCachedTexts()
    }

    private fun legacyCachedTexts(): List<String> {
        val legacy = context?.let { File(it.filesDir, LEGACY_CACHE) }?.takeIf { it.isFile } ?: return emptyList()
        val text = legacy.readText()
        return if (XmltvParser.parse(text).isEmpty()) emptyList() else listOf(text)
    }

    private fun saveUrls(urls: List<String>) {
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_URLS, urls.joinToString("\n"))
            ?.remove(KEY_URL)
            ?.apply()
    }

    private fun buildLabel(
        okUrls: List<String>,
        failedCount: Int,
    ): String {
        val base =
            if (okUrls.size == 1) {
                okUrls[0]
            } else {
                "${okUrls.size} 个源：" + okUrls.joinToString(" + ") { labelOf(it) }
            }
        return if (failedCount > 0) "$base（$failedCount 个失败）" else base
    }

    private fun hostOf(url: String): String = labelOf(url, withPath = false)

    /** 源标签：host[:port][/path]，多源同一主机时也能区分文件。 */
    private fun labelOf(
        url: String,
        withPath: Boolean = true,
    ): String =
        runCatching {
            val parsed = URL(url)
            val port = if (parsed.port > 0) ":${parsed.port}" else ""
            val path =
                if (withPath) {
                    parsed.path.trim('/').takeIf { it.isNotEmpty() }?.let { "/$it" }.orEmpty()
                } else {
                    ""
                }
            parsed.host + port + path
        }.getOrNull() ?: url

    private fun download(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode !in HTTP_OK_MIN..HTTP_OK_MAX) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private const val PREFS = "mytv_epg"
    private const val KEY_URL = "epgUrl"
    private const val KEY_URLS = "epgUrls"
    private const val CACHE_DIR = "epg-cache"
    private const val CACHE_PREFIX = "epg-"
    private const val LEGACY_CACHE = "epg.xml"
    private const val TIMEOUT_MS = 15_000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60
}
