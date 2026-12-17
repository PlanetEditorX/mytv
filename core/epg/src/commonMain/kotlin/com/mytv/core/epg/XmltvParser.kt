package com.mytv.core.epg

data class EpgEntry(
    val channelId: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
    val description: String? = null,
)

/**
 * XMLTV 解析：只取 programme 的 channel/start/stop 与 title/desc。
 * 多源合并、去重与时间轴对齐见 [EpgMerger]；时区校正（按源时区偏移重算）仍待 P2。
 */
object XmltvParser {
    private val PROGRAMME = Regex("<programme\\b([^>]*)>(.*?)</programme>", RegexOption.DOT_MATCHES_ALL)
    private val ATTR = Regex("([a-zA-Z-]+)=\"([^\"]*)\"")
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val DESC = Regex("<desc[^>]*>(.*?)</desc>", RegexOption.DOT_MATCHES_ALL)
    private val START_WITH_OFFSET = Regex("start=\"[0-9]{14}\\s+([+-][0-9]{4})\"")

    fun parse(text: String): List<EpgEntry> =
        PROGRAMME.findAll(text).mapNotNull { match ->
            val attrs =
                ATTR.findAll(match.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
            val channelId = attrs["channel"] ?: return@mapNotNull null
            val start = attrs["start"]?.let { parseXmltvTime(it) } ?: return@mapNotNull null
            val rawStop = attrs["stop"]?.let { parseXmltvTime(it) }
            val stop = if (rawStop != null && rawStop > start) rawStop else start + DEFAULT_DURATION_MS
            val body = match.groupValues[2]
            val titleRaw = TITLE.find(body)?.groupValues?.get(1)?.trim()
            val title = titleRaw?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val description = DESC.find(body)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            EpgEntry(channelId, title, start, stop, description)
        }.toList()

    /** 源文件声明的时区偏移（分钟），取第一个带时区的 start；没有则返回 null。 */
    fun detectOffsetMinutes(text: String): Int? {
        val raw = START_WITH_OFFSET.find(text)?.groupValues?.get(1) ?: return null
        val ms = parseOffsetMs(raw) ?: return null
        return (ms / 60_000L).toInt()
    }

    /** "20251214200000 +0800" -> epoch ms；缺省时区按 UTC 处理。 */
    fun parseXmltvTime(raw: String): Long? {
        val parts = raw.trim().split(Regex("\\s+"))
        val stamp = parts.getOrNull(0) ?: return null
        if (stamp.length < 14 || stamp.any { !it.isDigit() }) {
            return null
        }
        val year = stamp.substring(0, 4).toInt()
        val month = stamp.substring(4, 6).toInt()
        val day = stamp.substring(6, 8).toInt()
        val hour = stamp.substring(8, 10).toInt()
        val minute = stamp.substring(10, 12).toInt()
        val second = stamp.substring(12, 14).toInt()
        val offsetMs = parts.getOrNull(1)?.let { parseOffsetMs(it) } ?: 0L
        val utcSeconds = daysFromCivil(year, month, day) * 86_400L + hour * 3_600L + minute * 60L + second
        return utcSeconds * 1_000L - offsetMs
    }

    private fun parseOffsetMs(raw: String): Long? {
        if (raw.length != 5) {
            return null
        }
        val sign = if (raw.startsWith("-")) -1 else 1
        val hours = raw.substring(1, 3).toIntOrNull() ?: return null
        val minutes = raw.substring(3, 5).toIntOrNull() ?: return null
        return sign * (hours * 3_600L + minutes * 60L) * 1_000L
    }

    /** Howard Hinnant 的 days_from_civil 算法（避免引入日期库）。 */
    private fun daysFromCivil(
        year: Int,
        month: Int,
        day: Int,
    ): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = if (month > 2) month - 3 else month + 9
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }

    private const val DEFAULT_DURATION_MS = 30 * 60 * 1000L
}
