package com.mytv.core.playlist

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId

/**
 * 把解析出来的「频道名 + 地址」合并成 Channel 列表：
 * 同名频道合并为多条线路，重复 URL 去重，线路 id 稳定可复现。
 */
object ChannelMerger {
    data class Entry(
        val name: String,
        val url: String,
        val group: String? = null,
        val logoUrl: String? = null,
        val tvgId: String? = null,
    )

    fun merge(entries: List<Entry>): List<Channel> {
        val byKey = LinkedHashMap<String, MutableList<Entry>>()
        for (entry in entries) {
            val key = normalizeKey(entry)
            byKey.getOrPut(key) { mutableListOf() }.add(entry)
        }
        return byKey.map { (key, group) ->
            val first = group.first()
            val channelId = ChannelId(key)
            val seenUrls = LinkedHashSet<String>()
            val lines = mutableListOf<Line>()
            group.forEach { entry ->
                if (seenUrls.add(entry.url)) {
                    lines +=
                        Line(
                            id = LineId("$key#${lines.size}"),
                            channelId = channelId,
                            url = entry.url,
                            sourceId = entry.tvgId ?: entry.group,
                        )
                }
            }
            Channel(
                id = channelId,
                name = first.name,
                logoUrl = first.logoUrl,
                group = first.group,
                lines = lines,
            )
        }
    }

    fun normalizeKey(entry: Entry): String {
        val raw = entry.tvgId?.takeIf { it.isNotBlank() } ?: entry.name
        return raw.trim().lowercase().replace(Regex("\\s+"), "-")
    }
}
