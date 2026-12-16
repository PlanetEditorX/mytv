package com.mytv.core.epg

/** EPG 查询：当前节目与下一个节目。条目按频道+时间排列，查询用二分以外的简单过滤（P1 数据量小）。 */
class EpgGuide(
    val entries: List<EpgEntry> = emptyList(),
) {
    private val byChannel: Map<String, List<EpgEntry>> =
        entries.groupBy { it.channelId }.mapValues { (_, list) -> list.sortedBy { it.startMs } }

    val size: Int
        get() = byChannel.values.sumOf { it.size }

    fun currentAt(
        channelId: String,
        nowMs: Long,
    ): EpgEntry? = byChannel[channelId]?.firstOrNull { nowMs >= it.startMs && nowMs < it.stopMs }

    fun nextAt(
        channelId: String,
        nowMs: Long,
    ): EpgEntry? = byChannel[channelId]?.firstOrNull { it.startMs > nowMs }

    fun forChannel(channelId: String): List<EpgEntry> = byChannel[channelId].orEmpty()
}
