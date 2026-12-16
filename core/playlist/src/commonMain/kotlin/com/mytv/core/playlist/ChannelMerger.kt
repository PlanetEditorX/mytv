package com.mytv.core.playlist

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.Resolution

/**
 * 把解析出来的「频道名 + 地址」合并成 Channel 列表：
 * 同名频道合并为多条线路，重复 URL 去重，线路 id 稳定可复现。
 *
 * 线路按画质从高到低排（4K/UHD 在前，普通分辨率在后）：
 * 盒子解不了 4K 时监督器会自然落到下一条线路，不需要用户手动换线。
 */
object ChannelMerger {
    data class Entry(
        val name: String,
        val url: String,
        val group: String? = null,
        val logoUrl: String? = null,
        val tvgId: String? = null,
        val resolution: Resolution? = null,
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
            val lines =
                group
                    .filter { entry -> seenUrls.add(entry.url) }
                    .map { entry -> entry to (entry.resolution ?: ChannelQuality.resolutionOf(entry.name)) }
                    .sortedByDescending { (_, resolution) -> ChannelQuality.rankOf(resolution) }
                    .mapIndexed { index, (entry, resolution) ->
                        Line(
                            id = LineId("$key#$index"),
                            channelId = channelId,
                            url = entry.url,
                            sourceId = entry.tvgId ?: entry.group,
                            resolution = resolution,
                        )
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
