package com.mytv.tv.live

import android.os.Handler
import android.os.Looper
import com.mytv.core.live.SupervisorDecision
import com.mytv.core.live.SupervisorOutput
import com.mytv.core.model.PlaybackFacts
import com.mytv.feature.live.LiveSession
import com.mytv.platform.player.LivePlayer

/**
 * 把监督器决策落到播放器上：Play/Reload → prepare；ShowError → 停播并等待退避。
 * 关键约束：必须尊重 retryAtMs，否则「失败→重载→立刻失败」会变成死循环。
 */
class LiveController(
    private val session: LiveSession,
    private val player: LivePlayer,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var retryScheduled = false
    private var active = false
    private var playsInWindow = 0
    private var windowStartMs = 0L
    private var lastChannelId: String? = null
    private var pendingAutoHop = false
    private var pendingReason: String? = null
    private var webUrl: String? = null
    private var webStartedAtMs = 0L
    private var webPlaying = false
    private var webReady = false
    private var webWidth: Int? = null
    private var webHeight: Int? = null
    private var webError: String? = null

    /** WebView 内视频真正起播：拿到首帧与分辨率后状态机才进入 STABLE。 */
    fun onWebReady(
        width: Int,
        height: Int,
    ) {
        handler.post {
            webReady = true
            webError = null
            webWidth = width.takeIf { it > 0 }
            webHeight = height.takeIf { it > 0 }
        }
    }

    /** WebView 播放失败（页面 404/无 video/解码错误）：把错误交给监督器换线。 */
    fun onWebError(message: String) {
        handler.post { handleWebError(message) }
    }

    private fun handleWebError(message: String) {
        if (webUrl == null || webError == message) {
            return
        }
        webError = message
        webReady = false
        handle(
            session.onFacts(
                PlaybackFacts(
                    positionMs = 0L,
                    bufferedMs = 0L,
                    isPlaying = false,
                    lastError = message,
                ),
                now(),
            ),
        )
        handler.removeCallbacks(webTicker)
        webUrl = null
    }

    /** webview:// 线路由 WebView 渲染，这里合成推进中的播放事实，让监督器进入 STABLE。 */
    private val webTicker =
        object : Runnable {
            override fun run() {
                if (webUrl == null) {
                    return
                }
                val ready = webReady && webError == null
                val elapsed = if (ready) (now() - webStartedAtMs).coerceAtLeast(0L) else 0L
                handle(
                    session.onFacts(
                        PlaybackFacts(
                            positionMs = elapsed,
                            bufferedMs = elapsed,
                            isPlaying = webPlaying && ready,
                            firstFrameAtMs = if (ready) webStartedAtMs else null,
                            width = webWidth,
                            height = webHeight,
                            lastError = webError,
                            frameAgeMs = if (ready) 0L else null,
                        ),
                        now(),
                    ),
                )
                if (webUrl != null) {
                    handler.postDelayed(this, WEB_TICK_MS)
                }
            }
        }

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
        stopWeb()
        lastChannelId = channelId
        cancelRetry()
        handle(session.selectChannel(channelId, now()))
    }

    fun switchLine(lineId: String) {
        stopWeb()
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
        stopWeb()
        cancelRetry()
        player.release()
    }

    fun pause() {
        if (webUrl != null) {
            webPlaying = false
            return
        }
        player.pause()
    }

    fun resume() {
        if (webUrl != null) {
            webPlaying = true
            return
        }
        player.resume()
    }

    /** 当前是否有直播播放会话（离屏暂停/回前台恢复用）。 */
    fun isActive(): Boolean = active

    /** 换源时清空当前播放与重试调度。 */
    fun reset() {
        stopWeb()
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
        val url = session.currentLineUrl ?: return
        if (!allowPlay()) {
            deferForRateLimit()
            return
        }
        if (!playWebLine(url)) {
            player.play(url)
        }
    }

    /** webview:// 线路交给 WebView，返回 true 表示已接管；否则走 ExoPlayer。 */
    private fun playWebLine(url: String): Boolean {
        if (!url.startsWith(WEBVIEW_PREFIX)) {
            stopWeb()
            return false
        }
        player.stop()
        active = true
        webUrl = url
        webStartedAtMs = now()
        webPlaying = true
        webReady = false
        webWidth = null
        webHeight = null
        webError = null
        handler.removeCallbacks(webTicker)
        handler.post(webTicker)
        return true
    }

    private fun stopWeb() {
        webUrl = null
        webPlaying = false
        webReady = false
        webError = null
        handler.removeCallbacks(webTicker)
    }

    /**
     * 播放次数达到上限时不能静默 stop 之后不管：
     * 停掉画面并延迟到窗口结束后再走 supervisor.retry，否则会永远卡在探测态。
     */
    private fun deferForRateLimit() {
        if (retryScheduled) {
            return
        }
        retryScheduled = true
        player.stop()
        pendingAutoHop = false
        pendingReason = "rate_limited"
        val remaining = (windowStartMs + WINDOW_MS - now()).coerceIn(MIN_RETRY_MS, WINDOW_MS)
        session.notePlayRateLimited(playsInWindow, MAX_PLAYS_PER_MINUTE, now() + remaining)
        handler.postDelayed(retryRunnable, remaining)
    }

    /** 熔断保险：60 秒内最多播放 MAX_PLAYS_PER_MINUTE 次，防止任何形式的重试风暴。 */
    private fun allowPlay(): Boolean {
        val now = now()
        if (playsInWindow == 0 || now - windowStartMs >= WINDOW_MS) {
            windowStartMs = now
            playsInWindow = 0
        }
        if (playsInWindow >= MAX_PLAYS_PER_MINUTE) {
            return false
        }
        playsInWindow += 1
        return true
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
        private const val WEB_TICK_MS = 1_000L
        private const val WEBVIEW_PREFIX = "webview://"
    }
}
