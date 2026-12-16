package com.mytv.tv.source

import com.mytv.core.model.Channel
import com.mytv.core.playlist.AggregateChannelProcessor
import com.mytv.core.playlist.AggregatePresets
import com.mytv.core.playlist.ChannelAliasCatalog
import com.mytv.core.playlist.PlaylistParser

/**
 * 直播源清单 → 聚合频道列表。
 *
 * 每个源单独解析（保留源名用于线路来源标注），再按标准频道名跨源合并：
 * 同名频道（含 `湖南卫视4K` 这类画质变体）合成一个频道，上屏名统一成标准台名，
 * 4K/UHD 线路排在同频道最前，盒子解不了时由监督器自动落回普通分辨率。
 */
internal class SourceAggregator(
    alias: Map<String, List<String>>,
) {
    private val processor = AggregateChannelProcessor(ChannelAliasCatalog.normalizer(alias))

    /** 跨源聚合；没有任何可用源时返回空表，由调用方兜底。 */
    fun aggregate(sources: List<AggregateChannelProcessor.SourceChannels>): List<Channel> {
        val usable = sources.filter { it.channels.isNotEmpty() }
        if (usable.isEmpty()) {
            return emptyList()
        }
        return processor.merge(usable, selectedChannels = null)
    }

    /** 单源解析 + 过期线路清理；解析不出频道返回 null。 */
    fun parseSource(
        label: String,
        body: String,
        isExpired: (String) -> Boolean,
    ): AggregateChannelProcessor.SourceChannels? {
        val live =
            parsePlaylist(body).mapNotNull { channel ->
                val lines = channel.lines.filterNot { line -> isExpired(line.url) }
                if (lines.isEmpty()) null else channel.copy(lines = lines)
            }
        return live
            .takeIf { it.isNotEmpty() }
            ?.let { channels -> AggregateChannelProcessor.SourceChannels(label, channels) }
    }

    /** demo 探测流只取「调试」分组，避免污染正常频道。 */
    fun demoChannels(text: String): List<Channel> =
        parsePlaylist(text).filter { it.group == AggregatePresets.GROUP_DEBUG }

    private fun parsePlaylist(body: String): List<Channel> =
        PlaylistParser.parse(if (body.contains("#EXTINF")) "#EXTM3U\n$body" else body)
}
