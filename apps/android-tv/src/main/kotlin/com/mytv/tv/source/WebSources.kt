package com.mytv.tv.source

import android.content.Context
import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId

private const val WEB_SOURCES_ASSET = "web-sources.m3u"
private const val WEBVIEW_PREFIX = "webview://"
private val TVG_ID = Regex("tvg-id=\"([^\"]+)\"")

/**
 * 给已有频道补上官方网页线路（webview://）：央视网/央视频等网页直播，
 * 由 LivePage 的 WebView 全屏渲染，不走 ExoPlayer。
 * 直接按 tvg-id 对齐标准频道名，避免再经过名称归一化导致 id 不一致。
 */
internal fun withWebSources(
    context: Context,
    channels: List<Channel>,
): List<Channel> {
    val web = loadWebLines(context)
    if (web.isEmpty() || channels.isEmpty()) {
        return channels
    }
    return channels.map { channel ->
        val extra = web[channel.id.value].orEmpty()
        if (extra.isEmpty()) channel else channel.copy(lines = channel.lines + extra)
    }
}

private fun loadWebLines(context: Context): Map<String, List<Line>> =
    runCatching {
        val text =
            context.assets
                .open(WEB_SOURCES_ASSET)
                .bufferedReader()
                .use { it.readText() }
        val result = mutableMapOf<String, MutableList<Line>>()
        var pendingId: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF") -> {
                    pendingId = TVG_ID.find(line)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                }
                line.startsWith("#") || line.isEmpty() -> Unit
                else -> {
                    val id = pendingId
                    if (id != null && line.startsWith(WEBVIEW_PREFIX)) {
                        val channelId = ChannelId(id)
                        result.getOrPut(id) { mutableListOf() }.add(
                            Line(
                                id = LineId("$id#web"),
                                channelId = channelId,
                                url = line,
                                sourceId = "网页源",
                            ),
                        )
                    }
                    pendingId = null
                }
            }
        }
        result.mapValues { (_, lines) -> lines.toList() }
    }.getOrDefault(emptyMap())
