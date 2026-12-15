package com.mytv.core.live

import com.mytv.core.model.Line
import com.mytv.core.model.Resolution

data class ReliabilityStats(
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastFailureAtMs: Long = 0,
    val blacklistedUntilMs: Long = 0,
) {
    val attempts: Int get() = successCount + failureCount

    /** 无历史时给 0.5，避免新线路被系统性压低。 */
    val successRate: Double
        get() = if (attempts == 0) 0.5 else successCount.toDouble() / attempts

    fun isBlacklisted(nowMs: Long): Boolean = blacklistedUntilMs > nowMs

    fun recordSuccess(): ReliabilityStats =
        copy(
            successCount = successCount + 1,
            blacklistedUntilMs = 0,
        )

    fun recordFailure(
        nowMs: Long,
        blacklistMs: Long,
    ): ReliabilityStats =
        copy(
            failureCount = failureCount + 1,
            lastFailureAtMs = nowMs,
            blacklistedUntilMs = if (blacklistMs > 0) nowMs + blacklistMs else blacklistedUntilMs,
        )
}

data class ScoringConfig(
    val resolutionWeight: Int = 40,
    val priorityWeight: Int = 20,
    val reliabilityWeight: Int = 30,
    val freshnessWeight: Int = 10,
    val blacklistPenalty: Int = 1000,
    val recentFailureMs: Long = 60_000,
    val staleFailureMs: Long = 300_000,
)

/**
 * 线路候选评分：分辨率 + 源优先级 + 历史成功率 + 失败新鲜度，熔断线路给负分。
 * 纯函数，便于用假时钟单测。
 */
class LineScorer(
    private val config: ScoringConfig = ScoringConfig(),
) {
    fun score(
        line: Line,
        stats: ReliabilityStats,
        nowMs: Long,
    ): Int {
        if (stats.isBlacklisted(nowMs)) {
            return -config.blacklistPenalty
        }
        return resolutionScore(line.resolution) +
            priorityScore(line.sourcePriority) +
            (stats.successRate * config.reliabilityWeight).toInt() +
            freshnessScore(stats, nowMs)
    }

    fun rank(
        lines: List<Line>,
        statsOf: (Line) -> ReliabilityStats,
        nowMs: Long,
    ): List<Line> = lines.sortedByDescending { score(it, statsOf(it), nowMs) }

    private fun resolutionScore(resolution: Resolution?): Int {
        val shortSide = resolution?.shortSide ?: return config.resolutionWeight / 3
        return when {
            shortSide >= 2160 -> config.resolutionWeight
            shortSide >= 1080 -> config.resolutionWeight * 4 / 5
            shortSide >= 720 -> config.resolutionWeight / 2
            shortSide >= 480 -> config.resolutionWeight / 4
            else -> config.resolutionWeight / 10
        }
    }

    private fun priorityScore(priority: Int): Int = priority.coerceIn(0, 10) * config.priorityWeight / 10

    private fun freshnessScore(
        stats: ReliabilityStats,
        nowMs: Long,
    ): Int {
        if (stats.lastFailureAtMs == 0L) {
            return config.freshnessWeight
        }
        val elapsed = nowMs - stats.lastFailureAtMs
        return when {
            elapsed < config.recentFailureMs -> 0
            elapsed < config.staleFailureMs -> config.freshnessWeight / 2
            else -> config.freshnessWeight
        }
    }
}
