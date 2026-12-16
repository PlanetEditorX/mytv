package com.mytv.tv.source

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** 单个频道源：内置在线源或用户自定义源，带启停、顺序与最近一次探活结果。 */
data class SourceEntry(
    val url: String,
    val name: String,
    val builtin: Boolean,
    val fallbackAsset: String? = null,
    val enabled: Boolean = true,
    val probeOk: Boolean? = null,
    val probeChannels: Int? = null,
    val probeAtMs: Long = 0L,
)

enum class ToggleResult { OK, NOT_FOUND, LAST_ENABLED }

/** 源增删改结果：UI / AI Bridge 据此给出可读提示。 */
enum class SourceMutationResult { OK, NOT_FOUND, LAST_SOURCE, DUPLICATE, INVALID_URL }

/** 频道源地址只接受 http(s) 绝对地址，避免把本地路径或空串写进注册表。 */
internal fun isValidSourceUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

/** 内置在线源默认清单：顺序即默认聚合顺序。 */
internal object BuiltinSources {
    val all =
        listOf(
            SourceEntry(
                url = "https://raw.githubusercontent.com/zilong7728/Collect-IPTV/refs/heads/main/best_sorted.m3u8",
                name = "合集精选",
                builtin = true,
            ),
            SourceEntry(
                url = "https://raw.githubusercontent.com/akiralereal/iptv/refs/heads/main/IPTV.m3u",
                name = "精选",
                builtin = true,
                fallbackAsset = "builtin-iptv.m3u",
            ),
            SourceEntry(
                url = "https://raw.githubusercontent.com/akiralereal/iptv/refs/heads/main/IPTV-overseas.m3u",
                name = "海外",
                builtin = true,
                fallbackAsset = "builtin-overseas.m3u",
            ),
            SourceEntry(
                url = "https://raw.githubusercontent.com/akiralereal/iptv/main/from-the-web/from-the-web.m3u",
                name = "网络分享",
                builtin = true,
            ),
        )
}

/** 脱敏展示 URL：去掉 userinfo / query / fragment，避免在 UI 与日志里暴露 token。 */
internal fun redactSourceUrl(raw: String): String {
    val noFragment = raw.substringBefore('#')
    val noQuery = noFragment.substringBefore('?')
    val schemeEnd = noQuery.indexOf("://")
    if (schemeEnd < 0) {
        return noQuery
    }
    val schemeLength = schemeEnd + SCHEME_DELIMITER_LEN
    val rest = noQuery.substring(schemeLength)
    val at = rest.lastIndexOf('@')
    val hostPart = if (at >= 0) rest.substring(at + 1) else rest
    return noQuery.substring(0, schemeLength) + hostPart
}

private const val SCHEME_DELIMITER_LEN = 3

/**
 * 频道源注册表：持久化源列表（名称/URL/内建标记/启停/顺序/探活结果）。
 * 默认是 4 个内置在线源；用户 setSource/setSources 后切到自定义覆盖；reset 回到默认。
 * 旧版本只存 `sourceUrl` / `sourceUrls` 字符串，首次读取时自动迁移。
 */
class SourceRegistry(
    private val prefs: SharedPreferences,
    private val onChanged: () -> Unit = {},
) {
    private var entries: List<SourceEntry> = emptyList()

    init {
        val stored = prefs.getString(KEY_ENTRIES, null)
        val parsed = stored?.let { runCatching { parse(it) }.getOrNull() }
        if (!parsed.isNullOrEmpty()) {
            entries = parsed
        } else {
            val legacy = legacyUrls()
            entries = if (legacy.isNotEmpty()) legacy.map { customEntry(it) } else BuiltinSources.all
            persist()
        }
    }

    @Synchronized
    fun snapshot(): List<SourceEntry> = entries.toList()

    /** 是否包含用户自定义源（setSource/setSources 或 UI 添加/编辑产生）。 */
    @Synchronized
    fun isCustom(): Boolean = entries.any { !it.builtin }

    /** 默认内置源（4 个、默认顺序、全部启用）且未自定义。 */
    @Synchronized
    fun isDefaultBuiltIn(): Boolean =
        !isCustom() &&
            entries.size == BuiltinSources.all.size &&
            entries.zip(BuiltinSources.all).all { (current, builtin) -> current.url == builtin.url && current.enabled }

    @Synchronized
    fun enabledUrls(): List<String> = entries.filter { it.enabled }.map { it.url }

    /** 启停某个源；至少保留一个启用的源。 */
    @Synchronized
    fun setEnabled(
        index: Int,
        enabled: Boolean,
    ): ToggleResult {
        val entry = entries.getOrNull(index)
        val onlyEnabled = entry?.enabled == true && entries.count { it.enabled } <= 1
        return when {
            entry == null -> ToggleResult.NOT_FOUND
            !enabled && onlyEnabled -> ToggleResult.LAST_ENABLED
            else -> {
                if (entry.enabled != enabled) {
                    entries = entries.toMutableList().also { it[index] = entry.copy(enabled = enabled) }
                    persist()
                    onChanged()
                }
                ToggleResult.OK
            }
        }
    }

    /** 上移/下移一个源；越界返回 false。 */
    @Synchronized
    fun move(
        index: Int,
        up: Boolean,
    ): Boolean {
        val target = if (up) index - 1 else index + 1
        if (index !in entries.indices || target !in entries.indices) {
            return false
        }
        val list = entries.toMutableList()
        val swap = list[index]
        list[index] = list[target]
        list[target] = swap
        entries = list
        persist()
        onChanged()
        return true
    }

    /** 记录一次探活结果（可达性 + 清单内频道数 + 时间）。 */
    @Synchronized
    fun recordProbe(
        url: String,
        ok: Boolean,
        channels: Int,
        atMs: Long,
    ) {
        val index = entries.indexOfFirst { it.url == url }
        if (index < 0) {
            return
        }
        val old = entries[index]
        entries =
            entries.toMutableList().also {
                it[index] = old.copy(probeOk = ok, probeChannels = channels, probeAtMs = atMs)
            }
        persist()
        onChanged()
    }

    /** 用户通过 setSource/setSources 指定自定义源列表：按给定顺序重建，保留同 URL 的探活结果。 */
    @Synchronized
    fun replaceWithCustom(urls: List<String>) {
        val old = entries.associateBy { it.url }
        entries = urls.map { url -> old[url] ?: customEntry(url) }
        persist()
        onChanged()
    }

    /** 追加一个源（设置页 / 网页管理 / AI addSource）；返回结果供调用方提示。 */
    @Synchronized
    fun add(
        url: String,
        name: String? = null,
    ): SourceMutationResult {
        val trimmed = url.trim()
        val existing = entries.firstOrNull { it.url == trimmed }
        return when {
            !isValidSourceUrl(trimmed) -> SourceMutationResult.INVALID_URL
            existing != null -> SourceMutationResult.DUPLICATE
            else -> {
                entries = entries + customEntry(trimmed, name)
                persist()
                onChanged()
                SourceMutationResult.OK
            }
        }
    }

    /** 修改某个源的 URL 或名称；改 URL 后旧的探活结果失效。 */
    @Synchronized
    fun update(
        index: Int,
        url: String? = null,
        name: String? = null,
    ): SourceMutationResult {
        val old = entries.getOrNull(index)
        val newUrl = url?.trim()?.takeIf { it.isNotEmpty() } ?: old?.url.orEmpty()
        val newName = name?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            old == null -> SourceMutationResult.NOT_FOUND
            !isValidSourceUrl(newUrl) -> SourceMutationResult.INVALID_URL
            entries.anyIndexed { i, entry -> i != index && entry.url == newUrl } -> SourceMutationResult.DUPLICATE
            else -> {
                entries =
                    entries.toMutableList().also {
                        it[index] = updatedEntry(old, newUrl, newName)
                    }
                persist()
                onChanged()
                SourceMutationResult.OK
            }
        }
    }

    /** 删除某个源；至少保留一个源，避免注册表为空后无法加载。 */
    @Synchronized
    fun remove(index: Int): SourceMutationResult {
        if (index !in entries.indices) {
            return SourceMutationResult.NOT_FOUND
        }
        return if (entries.size <= 1) {
            SourceMutationResult.LAST_SOURCE
        } else {
            entries = entries.toMutableList().also { it.removeAt(index) }
            persist()
            onChanged()
            SourceMutationResult.OK
        }
    }

    private fun updatedEntry(
        old: SourceEntry,
        newUrl: String,
        newName: String?,
    ): SourceEntry {
        val builtin = BuiltinSources.all.firstOrNull { it.url == newUrl }
        val urlChanged = newUrl != old.url
        return old.copy(
            url = newUrl,
            name = newName ?: builtin?.name ?: if (old.builtin) fallbackName(newUrl) else old.name,
            builtin = builtin != null,
            fallbackAsset = builtin?.fallbackAsset,
            probeOk = if (urlChanged) null else old.probeOk,
            probeChannels = if (urlChanged) null else old.probeChannels,
            probeAtMs = if (urlChanged) 0L else old.probeAtMs,
        )
    }

    private inline fun <T> List<T>.anyIndexed(predicate: (Int, T) -> Boolean): Boolean =
        indices.any { index -> predicate(index, this[index]) }

    /** 回到默认内置 4 源（默认顺序、全部启用）。 */
    @Synchronized
    fun resetToBuiltIn() {
        entries = BuiltinSources.all
        persist()
        onChanged()
    }

    private fun persist() {
        val array = JSONArray()
        entries.forEach { entry ->
            val obj = JSONObject()
            obj.put("url", entry.url)
            obj.put("name", entry.name)
            obj.put("builtin", entry.builtin)
            obj.put("fallbackAsset", entry.fallbackAsset ?: JSONObject.NULL)
            obj.put("enabled", entry.enabled)
            obj.put("probeOk", entry.probeOk ?: JSONObject.NULL)
            obj.put("probeChannels", entry.probeChannels ?: JSONObject.NULL)
            obj.put("probeAtMs", entry.probeAtMs)
            array.put(obj)
        }
        prefs.edit()
            .putString(KEY_ENTRIES, array.toString())
            .putBoolean(KEY_CUSTOM, entries.any { !it.builtin })
            .apply()
    }

    private fun legacyUrls(): List<String> {
        val multi = prefs.getString(KEY_LEGACY_URLS, null)
        if (multi != null) {
            return multi.split('\n').map { it.trim() }.filter { it.isNotBlank() }
        }
        val single = prefs.getString(KEY_LEGACY_URL, null)
        return if (single.isNullOrBlank()) emptyList() else listOf(single)
    }

    private fun parse(raw: String): List<SourceEntry> {
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index)
            val url = obj?.optString("url")?.trim().orEmpty()
            if (obj == null || url.isEmpty()) null else parseEntry(obj, url)
        }
    }

    private fun parseEntry(
        obj: JSONObject,
        url: String,
    ): SourceEntry =
        SourceEntry(
            url = url,
            name = obj.optString("name").ifBlank { url },
            builtin = obj.optBoolean("builtin", false),
            fallbackAsset = if (obj.isNull("fallbackAsset")) null else obj.optString("fallbackAsset"),
            enabled = obj.optBoolean("enabled", true),
            probeOk = if (obj.isNull("probeOk")) null else obj.optBoolean("probeOk"),
            probeChannels = if (obj.isNull("probeChannels")) null else obj.optInt("probeChannels"),
            probeAtMs = obj.optLong("probeAtMs", 0L),
        )

    private fun customEntry(
        url: String,
        name: String? = null,
    ): SourceEntry {
        val builtin = BuiltinSources.all.firstOrNull { it.url == url }
        val given = name?.trim()?.takeIf { it.isNotEmpty() }
        if (builtin != null) {
            return if (given == null) builtin else builtin.copy(name = given)
        }
        return SourceEntry(
            url = url,
            name = given ?: fallbackName(url),
            builtin = false,
            fallbackAsset = null,
        )
    }

    private fun fallbackName(url: String): String =
        runCatching { java.net.URL(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "自定义源"

    companion object {
        private const val KEY_ENTRIES = "sourceRegistry"
        private const val KEY_CUSTOM = "sourceRegistryCustom"
        private const val KEY_LEGACY_URL = "sourceUrl"
        private const val KEY_LEGACY_URLS = "sourceUrls"
    }
}
