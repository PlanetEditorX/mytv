package com.mytv.core.live

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.PlaybackFacts
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTime

/**
 * 监督器每 tick 的开销基线：500ms 一次，要求远低于 1ms。
 */
class SupervisorPerfTest {
    private val channel =
        Channel(
            id = ChannelId("c"),
            name = "C",
            lines =
                listOf(
                    Line(id = LineId("a"), channelId = ChannelId("c"), url = "http://a", sourcePriority = 5),
                    Line(id = LineId("b"), channelId = ChannelId("c"), url = "http://b", sourcePriority = 3),
                ),
        )

    @Test
    fun observeAndScoreAreCheap() {
        val supervisor = LineSupervisor()
        supervisor.start(channel, nowMs = 0)
        val facts = PlaybackFacts(positionMs = 0, bufferedMs = 10_000, isPlaying = true, firstFrameAtMs = 0)

        repeat(1_000) { supervisor.onFacts(facts.copy(positionMs = it.toLong()), it.toLong()) }

        val iterations = 100_000
        val elapsed =
            measureTime {
                repeat(iterations) { index ->
                    supervisor.onFacts(
                        facts.copy(positionMs = 1_000L + index),
                        nowMs = index.toLong(),
                    )
                }
            }
        val perOpMicros = elapsed.inWholeNanoseconds / iterations / 1_000.0
        println("[perf] supervisor.onFacts: ${String.format("%.3f", perOpMicros)} µs/op over $iterations ops")
        assertTrue(perOpMicros < 50.0, "单次 onFacts 超过 50µs：$perOpMicros")

        val scorer = LineScorer()
        val line = channel.lines.first()
        val scoreElapsed =
            measureTime {
                repeat(iterations) { scorer.score(line, ReliabilityStats(), it.toLong()) }
            }
        val scoreMicros = scoreElapsed.inWholeNanoseconds / iterations / 1_000.0
        println("[perf] LineScorer.score: ${String.format("%.3f", scoreMicros)} µs/op")
        assertTrue(scoreMicros < 10.0, "单次评分超过 10µs：$scoreMicros")
    }
}
