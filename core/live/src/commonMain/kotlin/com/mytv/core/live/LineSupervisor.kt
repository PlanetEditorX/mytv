package com.mytv.core.live

import com.mytv.core.model.Channel
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.PlaybackFacts
import com.mytv.core.protocol.ErrorCodes

enum class SupervisorPhase { IDLE, PROBING, WARMING, STABLE, DEGRADED, SWITCHING, RECOVERING }

sealed interface SupervisorDecision {
    data object None : SupervisorDecision

    data class Play(
        val lineId: LineId,
        val attempt: Int,
    ) : SupervisorDecision

    data object Reload : SupervisorDecision

    data object ShowError : SupervisorDecision
}

data class SupervisorOutput(
    val phase: SupervisorPhase,
    val decision: SupervisorDecision,
    val reason: WatchdogReason? = null,
    val retryAtMs: Long? = null,
    val errorCode: String? = null,
)

data class SupervisorConfig(
    val blacklistMs: Long = 600_000,
    val blacklistThreshold: Int = 2,
    val rollbackWindowMs: Long = 90_000,
    val maxConsecutiveFailures: Int = 3,
    val backoffStepsMs: List<Long> = listOf(1_200, 3_000, 6_000, 12_000),
)

/**
 * 线路监督器：选线 → 首帧确认 → 看门狗 → 切源 / 回退 / 熔断 / 退避 / 自愈。
 *
 * 纯状态机：所有时间由调用方传入（假时钟可测），决策以 SupervisorOutput 返回，
 * 由平台层执行（换台遮挡、播放器重新 prepare、错误页）。
 */
class LineSupervisor(
    private val config: SupervisorConfig = SupervisorConfig(),
    private val scorer: LineScorer = LineScorer(),
    private val watchdogConfig: WatchdogConfig = WatchdogConfig(),
    initialStats: Map<LineId, ReliabilityStats> = emptyMap(),
) {
    private val stats: MutableMap<LineId, ReliabilityStats> = initialStats.toMutableMap()
    private val lineFailureStreak: MutableMap<LineId, Int> = mutableMapOf()
    private var watchdog: Watchdog = Watchdog(watchdogConfig)
    private var channel: Channel? = null
    private var currentLineId: LineId? = null
    private var previousGoodLineId: LineId? = null
    private var lastSwitchAtMs: Long = 0
    private var attempt: Int = 0
    private var consecutiveFailures: Int = 0

    var phase: SupervisorPhase = SupervisorPhase.IDLE
        private set

    val currentLine: LineId?
        get() = currentLineId

    fun statsOf(lineId: LineId): ReliabilityStats = stats[lineId] ?: ReliabilityStats()

    fun start(
        channel: Channel,
        nowMs: Long,
    ): SupervisorOutput {
        this.channel = channel
        currentLineId = null
        previousGoodLineId = null
        attempt = 0
        consecutiveFailures = 0
        val best = bestCandidate(nowMs, exclude = emptySet())
        return if (best == null) noLineAvailable(nowMs, reason = null) else play(best, nowMs, SupervisorPhase.PROBING)
    }

    /** 用户手动换线（AI Bridge switchLine 或遥控器「切换线路」）。 */
    fun switchTo(
        lineId: LineId,
        nowMs: Long,
    ): SupervisorOutput {
        val lines = channel?.lines ?: emptyList()
        val target = lines.firstOrNull { it.id == lineId }
        if (target == null) {
            return SupervisorOutput(phase, SupervisorDecision.None, errorCode = ErrorCodes.NO_LINE_AVAILABLE)
        }
        return play(target, nowMs, SupervisorPhase.SWITCHING)
    }

    fun onFacts(
        facts: PlaybackFacts,
        nowMs: Long,
        networkOnline: Boolean = true,
    ): SupervisorOutput {
        val line = currentLineId ?: return SupervisorOutput(SupervisorPhase.IDLE, SupervisorDecision.None)
        val reason = watchdog.observe(facts, nowMs, networkOnline)
        if (reason != null) {
            return onFailure(line, reason, nowMs)
        }
        if (isWarming()) {
            val gotFrame = facts.firstFrameAtMs != null || facts.positionMs > 0
            if (gotFrame) {
                phase = SupervisorPhase.STABLE
                stats[line] = statsOf(line).recordSuccess()
                lineFailureStreak[line] = 0
                previousGoodLineId = line
                consecutiveFailures = 0
            }
        }
        return SupervisorOutput(phase, SupervisorDecision.None)
    }

    private fun isWarming(): Boolean =
        phase == SupervisorPhase.PROBING ||
            phase == SupervisorPhase.SWITCHING ||
            phase == SupervisorPhase.RECOVERING

    fun onNetworkRestored(nowMs: Long): SupervisorOutput {
        consecutiveFailures = 0
        val lines = channel?.lines ?: emptyList()
        val line = lines.firstOrNull { it.id == currentLineId }
        if (line != null) {
            return play(line, nowMs, SupervisorPhase.PROBING)
        }
        val current = channel ?: return SupervisorOutput(SupervisorPhase.IDLE, SupervisorDecision.None)
        return start(current, nowMs)
    }

    /**
     * 退避到点后的重试：保留失败计数（让退避继续升级），但不清空熔断。
     * 与 start() 的区别是不重置 consecutiveFailures，避免「重试即满血」造成死循环。
     */
    fun retry(nowMs: Long): SupervisorOutput {
        val lines = channel?.lines ?: return SupervisorOutput(SupervisorPhase.IDLE, SupervisorDecision.None)
        val current = lines.firstOrNull { it.id == currentLineId && !statsOf(it.id).isBlacklisted(nowMs) }
        val target =
            current
                ?: bestCandidate(nowMs, exclude = emptySet())
                ?: probeCandidate()
        if (target == null) {
            return noLineAvailable(nowMs, reason = null)
        }
        return play(target, nowMs, SupervisorPhase.PROBING)
    }

    /**
     * 所有线路都在熔断期时的「探活」：选最早解禁的一条重试。
     * 单线路频道如果一直跳过熔断线路，会连续 10 分钟无法恢复；探活把代价限制在退避间隔。
     */
    private fun probeCandidate(): Line? {
        val lines = channel?.lines ?: return null
        return lines.minByOrNull { statsOf(it.id).blacklistedUntilMs }
    }

    fun reset(nowMs: Long) {
        phase = SupervisorPhase.IDLE
        channel = null
        currentLineId = null
        previousGoodLineId = null
        attempt = 0
        consecutiveFailures = 0
        lastSwitchAtMs = nowMs
        watchdog = Watchdog(watchdogConfig)
    }

    private fun onFailure(
        line: LineId,
        reason: WatchdogReason,
        nowMs: Long,
    ): SupervisorOutput {
        val streak = (lineFailureStreak[line] ?: 0) + 1
        lineFailureStreak[line] = streak
        val blacklistMs = if (streak >= config.blacklistThreshold) config.blacklistMs else 0L
        stats[line] = statsOf(line).recordFailure(nowMs, blacklistMs)
        consecutiveFailures += 1

        if (consecutiveFailures >= config.maxConsecutiveFailures) {
            phase = SupervisorPhase.DEGRADED
            return SupervisorOutput(
                phase = phase,
                decision = SupervisorDecision.Reload,
                reason = reason,
                retryAtMs = nowMs + backoffDelay(),
            )
        }

        val rollback = previousGoodLineId
        if (rollback != null && rollback != line && isRollbackAllowed(rollback, nowMs)) {
            val rollbackLine = channel?.lines?.firstOrNull { it.id == rollback }
            if (rollbackLine != null) {
                return play(rollbackLine, nowMs, SupervisorPhase.RECOVERING).copy(reason = reason)
            }
        }

        val next = bestCandidate(nowMs, exclude = setOf(line))
        if (next != null) {
            return play(next, nowMs, SupervisorPhase.SWITCHING).copy(
                reason = reason,
                retryAtMs = nowMs + backoffDelay(),
            )
        }
        return noLineAvailable(nowMs, reason)
    }

    private fun isRollbackAllowed(
        rollback: LineId,
        nowMs: Long,
    ): Boolean {
        if (statsOf(rollback).isBlacklisted(nowMs)) {
            return false
        }
        return nowMs - lastSwitchAtMs <= config.rollbackWindowMs
    }

    private fun play(
        line: Line,
        nowMs: Long,
        nextPhase: SupervisorPhase,
    ): SupervisorOutput {
        currentLineId = line.id
        lastSwitchAtMs = nowMs
        attempt += 1
        phase = nextPhase
        watchdog = Watchdog(watchdogConfig)
        watchdog.reset(nowMs)
        return SupervisorOutput(phase, SupervisorDecision.Play(line.id, attempt))
    }

    private fun noLineAvailable(
        nowMs: Long,
        reason: WatchdogReason?,
    ): SupervisorOutput {
        phase = SupervisorPhase.RECOVERING
        return SupervisorOutput(
            phase = phase,
            decision = SupervisorDecision.ShowError,
            reason = reason,
            retryAtMs = nowMs + backoffDelay(),
            errorCode = ErrorCodes.NO_LINE_AVAILABLE,
        )
    }

    private fun bestCandidate(
        nowMs: Long,
        exclude: Set<LineId>,
    ): Line? {
        val lines = channel?.lines ?: return null
        val eligible = lines.filter { it.id !in exclude && !statsOf(it.id).isBlacklisted(nowMs) }
        if (eligible.isEmpty()) {
            return null
        }
        return eligible.maxByOrNull { scorer.score(it, statsOf(it.id), nowMs) }
    }

    private fun backoffDelay(): Long {
        val index = (consecutiveFailures - 1).coerceIn(0, config.backoffStepsMs.lastIndex)
        return config.backoffStepsMs[index]
    }
}
