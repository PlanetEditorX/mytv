package com.mytv.core.playlist

import com.mytv.core.model.Channel

object M3uParser {
    private val ATTR = Regex("([a-zA-Z0-9-]+)=\"([^\"]*)\"")
    private val EXTINF = "#EXTINF:"

    fun looksLikeM3u(text: String): Boolean {
        val head = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return false
        return head.startsWith("#EXTM3U")
    }

    fun parse(
        text: String,
        fallbackName: String = "频道",
    ): List<Channel> {
        val entries = mutableListOf<ChannelMerger.Entry>()
        var pending: ChannelMerger.Entry? = null
        var pendingGroup: String? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                continue
            }
            when {
                line.startsWith("#EXTM3U") -> Unit
                line.startsWith("#EXTGRP:") -> {
                    pendingGroup = line.removePrefix("#EXTGRP:").trim().ifEmpty { null }
                }
                line.startsWith(EXTINF) -> {
                    pending = parseExtinf(line, pendingGroup, fallbackName)
                }
                line.startsWith("#") -> Unit
                else -> {
                    val current = pending
                    if (current != null) {
                        entries += current.copy(url = line)
                        pending = null
                    }
                }
            }
        }
        return ChannelMerger.merge(entries)
    }

    private fun parseExtinf(
        line: String,
        pendingGroup: String?,
        fallbackName: String,
    ): ChannelMerger.Entry? {
        val payload = line.removePrefix(EXTINF)
        val commaIndex = payload.lastIndexOf(',')
        if (commaIndex < 0) {
            return null
        }
        val attrs = payload.substring(0, commaIndex)
        val displayName = payload.substring(commaIndex + 1).trim().ifEmpty { fallbackName }
        val map =
            ATTR.findAll(attrs).associate { match ->
                match.groupValues[1].lowercase() to match.groupValues[2]
            }
        val name = map["tvg-name"]?.takeIf { it.isNotBlank() } ?: displayName
        return ChannelMerger.Entry(
            name = name,
            url = "",
            group = map["group-title"]?.takeIf { it.isNotBlank() } ?: pendingGroup,
            logoUrl = map["tvg-logo"]?.takeIf { it.isNotBlank() },
            tvgId = map["tvg-id"]?.takeIf { it.isNotBlank() },
            resolution = ChannelQuality.resolutionOf(name),
        )
    }
}
