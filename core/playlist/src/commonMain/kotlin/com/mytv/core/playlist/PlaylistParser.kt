package com.mytv.core.playlist

import com.mytv.core.model.Channel

/** 根据内容自动选择 M3U 或 TXT 解析器。 */
object PlaylistParser {
    fun parse(
        text: String,
        fallbackName: String = "频道",
    ): List<Channel> =
        when {
            M3uParser.looksLikeM3u(text) -> M3uParser.parse(text, fallbackName)
            else -> TxtParser.parse(text)
        }
}
