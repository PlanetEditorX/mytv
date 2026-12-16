package com.mytv.tv.live

import android.os.Handler
import android.os.Looper
import com.mytv.core.live.SupervisorDecision
import com.mytv.core.live.SupervisorOutput
import com.mytv.core.model.PlaybackFacts
import com.mytv.feature.live.LiveSession
import com.mytv.platform.player.ExoLivePlayer

/**
 * 把监督器决策落到播放器上：Play/Reload → prepare；ShowError → 停播并等待退避。
 * 关键约束：必须尊重 retryAtMs，否则「失败→重载→立刻失败」会变成死循环。
 */
class LiveController(
    private val session: LiveSession,
    private val player: ExoLivePlayer,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var retryScheduled = false
    private var active = false
    private var playsInWindow = 0
    private var windowStartMs = 0L
    private var lastChannelId: String? = null
    private var pendingAutoHop = false
    private var pendingReason: String? = null

    private val retryRunnable =
        Runnable {
            retryScheduled = false
            if (lastChannelId == null) {
                return@Runnable
            }
            if (pendingAutoHop) {
                pendingAutoHop = false
                val output = session.autoAdvance(now(), pendingReason)
                if (output != null) {
                    lastChannelId = session.state.selectedChannelId
                    handle(output)
                    return@Runnable
                }
            }
            handle(session.retry(now()))
        }

    fun selectChannel(channelId: String) {
        lastChannelId = channelId
        cancelRetry()
        handle(session.selectChannel(channelId, now()))
    }

    fun switchLine(lineId: String) {
        cancelRetry()
        handle(session.switchLine(lineId, now()))
    }

    fun onPlayerFacts(facts: PlaybackFacts) {
        if (retryScheduled) {
            return
        }
        handle(session.onFacts(facts, now()))
    }

    fun onNetworkRestored() {
        cancelRetry()
        handle(session.onNetworkRestored(now()))
    }

    fun release() {
        cancelRetry()
        player.release()
    }

    fun pause() {
        player.pause()
    }

    fun resume() {
        player.resume()
    }

    /** 换源时清空当前播放与重试调度。 */
    fun reset() {
        cancelRetry()
        lastChannelId = null
        if (active) {
            player.stop()
            active = false
        }
    }

    private fun handle(output: SupervisorOutput) {
        when (output.decision) {
            is SupervisorDecision.Play -> {
                retryScheduled = false
                pendingAutoHop = false
                active = true
                playCurrentLine()
            }
            SupervisorDecision.Reload -> scheduleRetry(output)
            SupervisorDecision.ShowError -> scheduleRetry(output)
            SupervisorDecision.None -> Unit
        }
    }

    private fun playCurrentLine() {
        val url = session.currentLineUrl
        if (url == null) {
            return
        }
        if (!allowPlay()) {
            player.stop()
            return
        }
        player.play(url)
    }

    /** 熔断保险：60 秒内最多重试 MAX_PLAYS_PER_MINUTE 次，防止任何形式的重试风暴。 */
    private fun allowPlay(): Boolean {
        val now = now()
        if (now - windowStartMs > WINDOW_MS) {
            windowStartMs = now
            playsInWindow = 0
        }
        playsInWindow += 1
        return playsInWindow <= MAX_PLAYS_PER_MINUTE
    }

    /**
     * 播放级失败（ShowError / DEGRADED Reload）统一退避到 retryAtMs：
     * 预算内且有下一个候选频道就自动跳台，否则回到原频道按退避重试。
     */
    private fun scheduleRetry(output: SupervisorOutput) {
        if (retryScheduled) {
            return
        }
        retryScheduled = true
        player.stop()
        pendingAutoHop = session.canAutoAdvance() && session.nextChannelId() != null
        pendingReason = output.reason?.name?.lowercase() ?: output.errorCode ?: "playback_failed"
        val target = output.retryAtMs ?: (now() + DEFAULT_RETRY_MS)
        val delay = (target - now()).coerceAtLeast(MIN_RETRY_MS)
        handler.postDelayed(retryRunnable, delay)
    }

    private fun cancelRetry() {
        retryScheduled = false
        pendingAutoHop = false
        handler.removeCallbacks(retryRunnable)
    }

    private fun now(): Long = System.currentTimeMillis()

    companion object {
        private const val DEFAULT_RETRY_MS = 3_000L
        private const val MIN_RETRY_MS = 1_000L
        private const val WINDOW_MS = 60_000L
        private const val MAX_PLAYS_PER_MINUTE = 8
    }
}
