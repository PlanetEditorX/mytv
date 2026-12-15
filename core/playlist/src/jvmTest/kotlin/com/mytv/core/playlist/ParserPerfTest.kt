package com.mytv.core.playlist

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

/**
 * 解析性能基线：生成 10k 频道 M3U，测整体解析耗时。
 * 阈值故意放宽（只防退化），真实数字打印在测试输出里。
 */
class ParserPerfTest {
    private fun buildM3u(count: Int): String =
        buildString {
            appendLine("#EXTM3U")
            repeat(count) { index ->
                appendLine("#EXTINF:-1 tvg-id=\"ch$index\" group-title=\"组${index % 20}\",频道 $index")
                appendLine("http://example.com/live/$index.m3u8")
            }
        }

    @Test
    fun parsesTenThousandChannels() {
        val text = buildM3u(10_000)
        // 预热，避免把类加载算进首次测量
        PlaylistParser.parse(text)

        val elapsed = measureTime { PlaylistParser.parse(text) }
        val channels = PlaylistParser.parse(text)
        println("[perf] parse 10k channels: ${elapsed.inWholeMilliseconds} ms, result=${channels.size}")
        assertTrue(channels.size == 10_000, "解析结果数量不符: ${channels.size}")
        assertTrue(elapsed.inWholeMilliseconds < 5_000, "解析 10k 频道超过 5s：$elapsed")
    }
}
