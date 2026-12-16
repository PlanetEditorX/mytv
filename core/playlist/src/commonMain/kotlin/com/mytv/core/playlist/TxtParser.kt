package com.mytv.core.playlist

import com.mytv.core.model.Channel

/**
 * 常见中文 IPTV TXT 源：
 *  央视频道,#genre#
 *  CCTV-1,http://example.com/cctv1.m3u8
 */
object TxtParser {
    private const val GENRE_MARK = "#genre#"

    fun looksLikeTxt(text: String): Boolean {
        val hasUrl = text.lineSequence().any { looksLikeUrl(it.substringAfter(',', "")) }
        val hasM3u = M3uParser.looksLikeM3u(text)
        return hasUrl && !hasM3u
    }

    fun parse(text: String): List<Channel> {
        val entries = mutableListOf<ChannelMerger.Entry>()
        var group: String? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                continue
            }
            if (line.endsWith(GENRE_MARK)) {
                group = line.removeSuffix(GENRE_MARK).substringBefore(',').trim().ifEmpty { null }
                continue
            }
            val commaIndex = line.indexOf(',')
            if (commaIndex <= 0) {
                continue
            }
            val name = line.substring(0, commaIndex).trim()
            val url = line.substring(commaIndex + 1).trim()
            if (name.isEmpty() || !looksLikeUrl(url)) {
                continue
            }
            entries +=
                ChannelMerger.Entry(
                    name = name,
                    url = url,
                    group = group,
                    resolution = ChannelQuality.resolutionOf(name),
                )
        }
        return ChannelMerger.merge(entries)
    }

    private fun looksLikeUrl(raw: String): Boolean {
        val url = raw.trim()
        if (url.isEmpty()) {
            return false
        }
        val scheme = url.substringBefore("://", missingDelimiterValue = "")
        if (scheme.isEmpty()) {
            return false
        }
        return scheme.lowercase() in setOf("http", "https", "rtmp", "rtsp", "rtp", "udp", "file")
    }
}
