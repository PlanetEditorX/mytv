package com.mytv.core.playlist

/**
 * 频道名归一（移植自旧项目 ChannelAlias，去掉 Android 依赖）。
 *
 * 目标：跨源聚合时把「CCTV-1 (720p)」「CCTV1 高清」「cctv_1」归一到同一个键 `CCTV1`，
 * 同时保证 `CCTV-4K` 不会被误归一到 `CCTV`。
 *
 * 两层输出：
 * - [normalize] 产出**归一化键**（合并、清单匹配、EPG 索引都用它，必须稳定）
 * - [displayName] 产出**上屏名**（`CCTV-1 综合`），改显示不影响键
 */
class ChannelNameNormalizer(
    userAlias: Map<String, List<String>> = emptyMap(),
    builtinAlias: Map<String, List<String>> = emptyMap(),
    private val cacheSize: Int = 128,
) {
    private val userAlias: Map<String, List<String>> = userAlias
    private val builtinAlias: Map<String, List<String>> = builtinAlias

    private val cache =
        object : LinkedHashMap<String, String>(cacheSize, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > cacheSize
        }

    private val suffixes: List<String> =
        (userAlias[SUFFIX_KEY] ?: emptyList()) + (builtinAlias[SUFFIX_KEY] ?: emptyList())

    fun normalize(raw: String): String {
        synchronized(cache) {
            cache[raw]?.let { return it }
        }
        val result = compute(raw)
        synchronized(cache) { cache[raw] = result }
        return result
    }

    private fun compute(raw: String): String {
        val cleaned = sanitize(raw).ifEmpty { raw.trim() }
        val candidates =
            buildList {
                add(cleaned)
                suffixes.forEach { suffix ->
                    val stripped = cleaned.removeSuffix(suffix).trim()
                    if (isUsableCandidate(stripped)) {
                        add(stripped)
                    }
                }
                // 别名表覆盖不到的频道（湖南卫视4K、咪咕HD…）按通用画质后缀逐层剥离
                addAll(genericStrips(cleaned))
            }.distinct()

        // 原样优先：CCTV-4K 剥后缀只剩 CCTV，直接查剥离结果会把超高清台误归一
        candidates.firstNotNullOfOrNull { findAlias(it) }?.let { return it }
        candidates.firstNotNullOfOrNull { candidate ->
            val normalized = normalizeCctvSeparator(candidate)
            if (normalized != candidate) findAlias(normalized) else null
        }?.let { return it }
        // 未收录的频道也要产出稳定键（CCTV 12 -> CCTV12）
        return normalizeCctvSeparator(candidates.last())
    }

    private fun isUsableCandidate(name: String): Boolean =
        name.length >= MIN_NAME_LENGTH && name.uppercase() !in BARE_NETWORK_NAMES

    /**
     * 通用画质后缀剥离：`湖南卫视4K` → `湖南卫视`，`CCTV1高清` → `CCTV1`。
     *
     * 与别名表的 `__suffix` 不同，这里不要求后缀带分隔符——上游源经常直接拼
     * `湖南卫视4K`、`咪咕HD`；逐层剥离以便 `CCTV4K高清` 先落 `CCTV4K`（命中别名表）再继续。
     * 剥到只剩裸台标（`CCTV`）时停止，避免超高清台被误归一到主频道。
     */
    private fun genericStrips(cleaned: String): List<String> {
        val out = mutableListOf<String>()
        var text = cleaned
        while (true) {
            val token =
                GENERIC_QUALITY_TOKENS.firstOrNull { token ->
                    text.length > token.length && text.endsWith(token, ignoreCase = true)
                } ?: break
            text = text.dropLast(token.length).trimEnd(*TRAILING_SEPARATORS)
            if (!isUsableCandidate(text)) {
                break
            }
            out += text
        }
        return out
    }

    /** 归一化键 → 标准上屏名；未收录的原样返回 */
    fun displayName(standardName: String): String = STANDARD_DISPLAY_NAMES[standardName] ?: standardName

    private fun findAlias(name: String): String? {
        userAlias.entries.firstOrNull { (key, values) ->
            key != SUFFIX_KEY && (key.equals(name, true) || values.any { it.equals(name, true) })
        }?.key?.let { return it }
        builtinAlias.entries.firstOrNull { (key, values) ->
            key != SUFFIX_KEY && (key.equals(name, true) || values.any { it.equals(name, true) })
        }?.key?.let { return it }
        return null
    }

    /** 去括号段（(720p)/(1080p)/[Geo-blocked]/【高清】）+ 去空格分隔的尾部画质标记 */
    fun sanitize(raw: String): String = stripSpacedTail(stripBrackets(raw)).trim()

    private fun stripBrackets(raw: String): String {
        var text = raw
        BRACKET_PAIRS.forEach { (open, close) ->
            while (true) {
                val start = text.indexOf(open)
                if (start < 0) {
                    return@forEach
                }
                val end = text.indexOf(close, start + 1)
                if (end < 0) {
                    return@forEach
                }
                text = text.removeRange(start, end + 1).trim()
            }
        }
        return text
    }

    private fun stripSpacedTail(raw: String): String {
        var text = raw
        while (true) {
            val token =
                SPACED_TAIL_TOKENS.firstOrNull { token ->
                    text.length > token.length && text.endsWith(" $token", ignoreCase = true)
                } ?: return text
            text = text.dropLast(token.length + 1).trim()
        }
    }

    private fun normalizeCctvSeparator(name: String): String = name.replace(CCTV_SEPARATOR, "CCTV")

    companion object {
        const val SUFFIX_KEY: String = "__suffix"
        private const val MIN_NAME_LENGTH = 2

        private val BARE_NETWORK_NAMES = setOf("CCTV", "CGTN")

        private val BRACKET_PAIRS =
            listOf(
                '(' to ')',
                '（' to '）',
                '[' to ']',
                '【' to '】',
            )

        private val CCTV_SEPARATOR = Regex("^cctv[\\s\\-_]+(?=\\d)", RegexOption.IGNORE_CASE)

        private val SPACED_TAIL_TOKENS =
            listOf("UHD", "HDR", "SDR", "HD", "高清", "超清", "标清", "4K", "8K")

        /** 通用画质后缀，按长度倒序匹配，避免 `UHD` 先被 `HD` 截断 */
        private val GENERIC_QUALITY_TOKENS: List<String> =
            listOf(
                "2160P", "1080P", "720P", "50FPS", "60FPS", "25FPS", "30FPS",
                "HEVC", "H.265", "H265", "高码", "超清", "高清", "标清",
                "IPV4", "IPV6", "HDR", "SDR", "UHD", "FHD", "8K", "4K", "HD",
            ).sortedByDescending { it.length }

        private val TRAILING_SEPARATORS = charArrayOf('-', '_', ' ', '·', '－', '/', '「', '」')

        private val STANDARD_DISPLAY_NAMES: Map<String, String> =
            mapOf(
                "CCTV1" to "CCTV-1 综合",
                "CCTV2" to "CCTV-2 财经",
                "CCTV3" to "CCTV-3 综艺",
                "CCTV4" to "CCTV-4 中文国际",
                "CCTV5" to "CCTV-5 体育",
                "CCTV5+" to "CCTV-5+ 体育赛事",
                "CCTV6" to "CCTV-6 电影",
                "CCTV7" to "CCTV-7 国防军事",
                "CCTV8" to "CCTV-8 电视剧",
                "CCTV9" to "CCTV-9 纪录",
                "CCTV10" to "CCTV-10 科教",
                "CCTV11" to "CCTV-11 戏曲",
                "CCTV12" to "CCTV-12 社会与法",
                "CCTV13" to "CCTV-13 新闻",
                "CCTV14" to "CCTV-14 少儿",
                "CCTV15" to "CCTV-15 音乐",
                "CCTV16" to "CCTV-16 奥林匹克",
                "CCTV17" to "CCTV-17 农业农村",
                "CCTV4欧洲" to "CCTV-4 欧洲",
                "CCTV4美洲" to "CCTV-4 美洲",
                "CCTV4K" to "CCTV-4K 超高清",
                "CCTV8K" to "CCTV-8K 超高清",
                "CCTVNews" to "CCTV News",
                "CGTN" to "CGTN 英语",
                "CGTN纪录" to "CGTN 纪录",
                "CGTN西语" to "CGTN 西语",
                "CGTN法语" to "CGTN 法语",
                "CGTN俄语" to "CGTN 俄语",
                "CGTN阿语" to "CGTN 阿语",
            )
    }
}
