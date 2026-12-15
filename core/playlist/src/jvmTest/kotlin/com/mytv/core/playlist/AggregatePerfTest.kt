package com.mytv.core.playlist

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

/**
 * 聚合性能基线：2 个源 × 10k 频道，测跨源合并 + 分组重建耗时。
 * 阈值故意放宽（只防退化），真实数字打印在测试输出里。
 */
class AggregatePerfTest {
    private fun channels(
        sourceTag: String,
        count: Int,
    ): List<Channel> =
        List(count) { index ->
            val key = "频道 $index"
            Channel(
                id = ChannelId(key),
                name = key,
                lines =
                    listOf(
                        Line(
                            id = LineId("$sourceTag#$index"),
                            channelId = ChannelId(key),
                            url = "http://$sourceTag.example.com/$index.m3u8",
                        ),
                    ),
            )
        }

    @Test
    fun mergesTenThousandChannelsAcrossTwoSources() {
        val sources =
            listOf(
                AggregateChannelProcessor.SourceChannels("A", channels("a", 10_000)),
                AggregateChannelProcessor.SourceChannels("B", channels("b", 10_000)),
            )
        val processor = AggregateChannelProcessor()
        // 预热，避免把类加载算进首次测量
        processor.merge(sources)

        val elapsed = measureTime { processor.merge(sources) }
        val merged = processor.merge(sources)
        println("[perf] aggregate 10k x2 channels: ${elapsed.inWholeMilliseconds} ms, result=${merged.size}")
        assertTrue(merged.size == 10_000, "聚合结果数量不符: ${merged.size}")
        assertTrue(merged.all { it.lines.size == 2 }, "同名频道应合并出 2 条线路")
        assertTrue(elapsed.inWholeMilliseconds < 5_000, "聚合 10k×2 频道超过 5s：$elapsed")
    }
}
