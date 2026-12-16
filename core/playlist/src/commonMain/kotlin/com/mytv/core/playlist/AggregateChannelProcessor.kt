package com.mytv.core.playlist

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.Resolution
import com.mytv.core.model.StreamProtocol

/**
 * 聚合模式的频道合并与分组重建（移植自旧项目 AggregateChannelProcessor，去掉 Android 依赖）。
 *
 * 与普通模式的核心差别：把多个直播源的频道**按标准频道名合并线路**，丢掉源自带分组，
 * 重建为固定的「央视 / 卫视 / 其他」三组，并用 [naturalOrderKey] 保证 CCTV10 排在 CCTV2 之后。
 *
 * 纯 Kotlin：不读文件、不碰网络、不依赖 Compose，方便单测与在 core 内复用。
 */
class AggregateChannelProcessor(
    private val normalizer: ChannelNameNormalizer = ChannelNameNormalizer(),
) {
    /** 一个参与聚合的源及其抓到的频道表 */
    data class SourceChannels(
        val name: String?,
        val channels: List<Channel>,
    )

    /**
     * 自然序键：把频道名里的第一段数字左补零到 4 位。
     *
     * 纯字符串排序是字典序，CCTV10 会排在 CCTV2 前面（遥控器上就成了 1、10、11…2），
     * 补零后字符串比较等价于数值比较：CCTV0002 < CCTV0010。
     * 「CCTV5+」补零后是 CCTV0005+，正好落在 CCTV5 之后、CCTV6 之前。
     */
    fun naturalOrderKey(name: String): String {
        val digits = DIGITS.find(name) ?: return name
        val number = digits.value.padStart(PAD_WIDTH, '0')
        return name.substring(0, digits.range.first) + number + name.substring(digits.range.last + 1)
    }

    /**
     * 合并多个源的频道表并重建成三组。
     *
     * @param sources 每个参与聚合的源及其频道
     * @param selectedChannels 用户勾选显示的标准频道名；`null` 表示不过滤（全部显示），空集合表示全部隐藏
     * @param presetOrder 推荐排列顺序；不在其中的频道按自然序排在后面
     */
    fun merge(
        sources: List<SourceChannels>,
        selectedChannels: Set<String>? = null,
        presetOrder: List<String> = AggregatePresets.DEFAULT_ORDER,
    ): List<Channel> {
        if (sources.isEmpty()) {
            return emptyList()
        }
        val entries = collect(sources)
        val selected =
            entries.values.filter { entry -> selectedChannels == null || entry.key in selectedChannels }
        return selected.sortedWith(entryComparator(presetOrder)).map { it.toChannel() }
    }

    private fun collect(sources: List<SourceChannels>): Map<String, AggregateEntry> {
        val entries = LinkedHashMap<String, AggregateEntry>()
        sources.forEachIndexed { sourceIndex, source ->
            source.channels.forEach { channel ->
                val key = normalizer.normalize(channel.name)
                if (key.isBlank()) {
                    return@forEach
                }
                val entry = entries.getOrPut(key) { AggregateEntry(key, normalizer.displayName(key)) }
                entry.add(channel, source.name, sourceIndex)
            }
        }
        return entries.filterValues { it.hasLines() }
    }

    private fun entryComparator(presetOrder: List<String>): Comparator<AggregateEntry> {
        val groupIndex = AggregatePresets.GROUP_ORDER.withIndex().associate { (i, name) -> name to i }
        val orderIndex = presetOrder.withIndex().associate { (i, name) -> name to i }
        return Comparator { a, b ->
            val ga = groupIndex[AggregatePresets.groupOf(a.key)] ?: AggregatePresets.GROUP_ORDER.size
            val gb = groupIndex[AggregatePresets.groupOf(b.key)] ?: AggregatePresets.GROUP_ORDER.size
            val ia = orderIndex[a.key] ?: Int.MAX_VALUE
            val ib = orderIndex[b.key] ?: Int.MAX_VALUE
            when {
                ga != gb -> ga.compareTo(gb)
                ia != ib -> ia.compareTo(ib)
                else -> naturalOrderKey(a.key).compareTo(naturalOrderKey(b.key))
            }
        }
    }

    /** 同一标准频道名在不同源里的线路集合，按 URL 去重，线路 id 稳定可复现 */
    private class AggregateEntry(
        val key: String,
        val name: String,
    ) {
        private data class Draft(
            val url: String,
            val sourceId: String?,
            val sourcePriority: Int,
            val protocol: StreamProtocol,
            val resolution: Resolution?,
            val bitrateKbps: Int?,
            val headers: Map<String, String>,
            val order: Int,
        )

        private val drafts = mutableListOf<Draft>()
        private val urls = mutableSetOf<String>()
        private var logoUrl: String? = null
        private var debugGroup: Boolean = false

        fun add(
            channel: Channel,
            sourceName: String?,
            sourceIndex: Int,
        ) {
            if (logoUrl == null) {
                logoUrl = channel.logoUrl
            }
            if (channel.group == AggregatePresets.GROUP_DEBUG) {
                debugGroup = true
            }
            val nameResolution = ChannelQuality.resolutionOf(channel.name)
            channel.lines.forEach { line ->
                if (line.url.isBlank() || !urls.add(line.url)) {
                    return@forEach
                }
                drafts +=
                    Draft(
                        url = line.url,
                        sourceId = line.sourceId ?: sourceName,
                        sourcePriority = line.sourcePriority.takeIf { it != 0 } ?: sourceIndex,
                        protocol = line.protocol,
                        // 4K/高清写在线路名里，解析器没带出来时按频道名补一次
                        resolution = line.resolution ?: nameResolution,
                        bitrateKbps = line.bitrateKbps,
                        headers = line.headers,
                        order = drafts.size,
                    )
            }
        }

        fun hasLines(): Boolean = drafts.isNotEmpty()

        fun toChannel(): Channel {
            val lines =
                drafts
                    // 画质优先：4K/UHD 排前，解不了时监督器自动落到普通分辨率
                    .sortedWith(compareByDescending<Draft> { ChannelQuality.rankOf(it.resolution) }.thenBy { it.order })
                    .mapIndexed { index, draft ->
                        Line(
                            id = LineId("$key#$index"),
                            channelId = ChannelId(key),
                            url = draft.url,
                            protocol = draft.protocol,
                            sourceId = draft.sourceId,
                            sourcePriority = draft.sourcePriority,
                            resolution = draft.resolution,
                            bitrateKbps = draft.bitrateKbps,
                            headers = draft.headers,
                        )
                    }
            return Channel(
                id = ChannelId(key),
                name = name,
                logoUrl = logoUrl,
                // 调试频道（demo 探测流）保持原分组，其余重建成 央视/卫视/其他
                group = if (debugGroup) AggregatePresets.GROUP_DEBUG else AggregatePresets.groupOf(key),
                lines = lines,
            )
        }
    }

    private companion object {
        private const val PAD_WIDTH = 4
        private val DIGITS = Regex("\\d+")
    }
}
