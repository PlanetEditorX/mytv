package com.mytv.core.live

import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.Resolution
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LineScorerTest {
    private val scorer = LineScorer()
    private val now = 1_000_000L

    private fun line(
        id: String,
        resolution: Resolution? = null,
        priority: Int = 0,
    ): Line =
        Line(
            id = LineId(id),
            channelId = ChannelId("cctv1"),
            url = "http://example.com/$id.m3u8",
            sourcePriority = priority,
            resolution = resolution,
        )

    @Test
    fun higherResolutionScoresHigher() {
        val uhd = scorer.score(line("a", Resolution(3840, 2160)), ReliabilityStats(), now)
        val sd = scorer.score(line("b", Resolution(640, 480)), ReliabilityStats(), now)
        assertTrue(uhd > sd, "4K 应高于 480p：$uhd vs $sd")
    }

    @Test
    fun higherPriorityScoresHigher() {
        val high = scorer.score(line("a", Resolution(1920, 1080), priority = 9), ReliabilityStats(), now)
        val low = scorer.score(line("b", Resolution(1920, 1080), priority = 1), ReliabilityStats(), now)
        assertTrue(high > low)
    }

    @Test
    fun reliableLineBeatsUnreliableOne() {
        val good = ReliabilityStats(successCount = 9, failureCount = 1)
        val bad = ReliabilityStats(successCount = 1, failureCount = 9)
        val line = line("a", Resolution(1920, 1080))
        assertTrue(scorer.score(line, good, now) > scorer.score(line, bad, now))
    }

    @Test
    fun recentFailureLosesFreshnessPoints() {
        val line = line("a", Resolution(1920, 1080))
        val fresh = ReliabilityStats(lastFailureAtMs = now - 1_000)
        val stale = ReliabilityStats(lastFailureAtMs = now - 600_000)
        assertTrue(scorer.score(line, stale, now) > scorer.score(line, fresh, now))
    }

    @Test
    fun blacklistedLineGetsNegativeScore() {
        val line = line("a", Resolution(3840, 2160), priority = 10)
        val stats = ReliabilityStats(blacklistedUntilMs = now + 60_000)
        assertTrue(scorer.score(line, stats, now) < 0)
    }

    @Test
    fun rankOrdersBestFirst() {
        val lines =
            listOf(
                line("sd", Resolution(640, 480), priority = 1),
                line("hd", Resolution(1920, 1080), priority = 5),
                line("uhd", Resolution(3840, 2160), priority = 9),
            )
        val ranked = scorer.rank(lines, { ReliabilityStats() }, now)
        assertEquals(listOf("uhd", "hd", "sd"), ranked.map { it.id.value })
    }

    @Test
    fun recordFailureStartsBlacklistWindow() {
        val stats = ReliabilityStats().recordFailure(nowMs = now, blacklistMs = 600_000)
        assertEquals(1, stats.failureCount)
        assertTrue(stats.isBlacklisted(now))
        assertTrue(!stats.isBlacklisted(now + 600_001))
    }

    @Test
    fun recordSuccessClearsBlacklist() {
        val stats = ReliabilityStats().recordFailure(nowMs = now, blacklistMs = 600_000)
        assertTrue(stats.isBlacklisted(now))
        assertTrue(!stats.recordSuccess().isBlacklisted(now))
    }
}
