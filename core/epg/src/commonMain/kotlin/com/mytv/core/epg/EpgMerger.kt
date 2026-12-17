package com.mytv.core.epg

/** 多源合并结果：entries 为去重/对齐后的节目，dropped 为被丢弃的重复或冲突条目数。 */
data class EpgMergeResult(
    val entries: List<EpgEntry>,
    val dropped: Int,
)

/**
 * 多源 EPG 合并（时间轴对齐 + 去重）：
 * - sources 按优先级从高到低传入（先配置的源优先）；
 * - 同一频道内，低优先级源与已收录节目时间重叠（`start < stop && stop > start`）的条目直接丢弃；
 * - 完全重复（同起止 + 同标题）的条目只保留高优先级源的一条，缺失的简介可从重复条目补全；
 * - 同一源内的重复/重叠条目同样只留一条；`stop <= start` 的非法时长按 30 分钟兜底；
 * - 输出按 channelId、startMs、stopMs 排序，每个频道时间轴无重叠。
 */
object EpgMerger {
    private const val DEFAULT_DURATION_MS = 30 * 60 * 1000L
    private val WHITESPACE = Regex("\\s+")

    fun merge(sources: List<List<EpgEntry>>): EpgMergeResult {
        val accepted = LinkedHashMap<String, MutableList<EpgEntry>>()
        var dropped = 0
        for (source in sources) {
            for (raw in source) {
                val entry = normalize(raw)
                if (entry == null) {
                    dropped += 1
                    continue
                }
                val list = accepted.getOrPut(entry.channelId) { mutableListOf() }
                val conflict = list.firstOrNull { entry.startMs < it.stopMs && entry.stopMs > it.startMs }
                if (conflict == null) {
                    list.add(entry)
                    list.sortWith(compareBy({ it.startMs }, { it.stopMs }))
                } else {
                    dropped += 1
                    fillDescription(list, conflict, entry)
                }
            }
        }
        val entries = accepted.entries.sortedBy { it.key }.flatMap { it.value }
        return EpgMergeResult(entries, dropped)
    }

    fun mergeEntries(sources: List<List<EpgEntry>>): List<EpgEntry> = merge(sources).entries

    /** 重复条目（同起止 + 同标题）只补全缺失简介。 */
    private fun fillDescription(
        list: MutableList<EpgEntry>,
        conflict: EpgEntry,
        candidate: EpgEntry,
    ) {
        val sameProgramme =
            conflict.startMs == candidate.startMs &&
                conflict.stopMs == candidate.stopMs &&
                conflict.title == candidate.title
        if (!sameProgramme || conflict.description != null || candidate.description == null) {
            return
        }
        val index = list.indexOf(conflict)
        if (index >= 0) {
            list[index] = conflict.copy(description = candidate.description)
        }
    }

    private fun normalize(raw: EpgEntry): EpgEntry? {
        val channelId = raw.channelId.trim()
        val title = raw.title.replace(WHITESPACE, " ").trim()
        if (channelId.isEmpty() || title.isEmpty()) {
            return null
        }
        val stopMs = if (raw.stopMs > raw.startMs) raw.stopMs else raw.startMs + DEFAULT_DURATION_MS
        val description = raw.description?.trim()?.takeIf { it.isNotEmpty() }
        return raw.copy(channelId = channelId, title = title, stopMs = stopMs, description = description)
    }
}
