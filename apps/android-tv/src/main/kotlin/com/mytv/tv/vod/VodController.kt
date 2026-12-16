package com.mytv.tv.vod

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.live.VodStallDetector
import com.mytv.core.model.PlaybackFacts
import com.mytv.platform.player.ExoLivePlayer

data class VodPlaybackState(
    val url: String? = null,
    val title: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val error: String? = null,
    val resumeFromMs: Long = 0,
    val pluginId: String? = null,
    val itemId: String? = null,
    val line: Int = 0,
)

data class VodPlayMeta(
    val pluginId: String? = null,
    val itemId: String? = null,
    val line: Int = 0,
)

/**
 * 影视播放控制：复用平台播放器，负责进度、续播点持久化与退出清理。
 * 与直播共用同一个 ExoPlayer 实例，切页面时必须 stop，避免两路抢解码器。
 */
class VodController(
    context: Context,
    private val player: ExoLivePlayer,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("mytv_vod", Context.MODE_PRIVATE)
    private var resumeKey: String? = null
    private val stallDetector = VodStallDetector()
    private var reloadAttempts = 0
    private var lastReloadAtMs = 0L
    private var switchRequested = false
    private var errorSinceMs = 0L
    private var lastHistoryAtMs = 0L

    /** 历史写入计数，供 Compose 刷新「继续观看」。 */
    var historyRevision: Int by mutableStateOf(0)
        private set

    /** 用户按键计数：播放器控制条隐藏时用来唤醒（由 Activity 的 dispatchKeyEvent 递增）。 */
    var inputRevision: Int by mutableStateOf(0)
        private set

    fun notifyUserInput() {
        if (state.url != null) {
            inputRevision += 1
        }
    }

    var state: VodPlaybackState by mutableStateOf(VodPlaybackState())
        private set

    /** 播放自然结束时回调（用于自动连播）。 */
    var onEnded: ((String, Int) -> Unit)? = null
    private var endedReported = false

    /** 同一线路重载用尽或持续报错时回调：itemId、集数、当前进度，由页面切下一条线路。 */
    var onNeedSwitchLine: ((String, Int, Long) -> Unit)? = null

    fun play(
        url: String,
        title: String,
        key: String,
        meta: VodPlayMeta = VodPlayMeta(),
        startAtMs: Long? = null,
    ) {
        resumeKey = key
        endedReported = false
        reloadAttempts = 0
        switchRequested = false
        errorSinceMs = 0L
        val saved = startAtMs ?: prefs.getLong(key, 0L)
        state =
            VodPlaybackState(
                url = url,
                title = title,
                playing = true,
                resumeFromMs = saved,
                pluginId = meta.pluginId,
                itemId = meta.itemId,
                line = meta.line,
            )
        stallDetector.reset(System.currentTimeMillis())
        lastHistoryAtMs = 0L
        recordHistory(force = true)
        player.play(url)
        if (saved > 0) {
            player.seekTo(saved)
        }
    }

    fun isActive(): Boolean = state.url != null

    /** 清空「继续观看」。 */
    fun clearHistory() {
        VodHistoryStore.clear(appContext)
        historyRevision += 1
    }

    /** 播放失败后按当前进度重试。 */
    fun retry() {
        val url = state.url ?: return
        val key = resumeKey ?: return
        val at = state.positionMs
        endedReported = false
        state = state.copy(error = null, playing = true, resumeFromMs = at)
        stallDetector.reset(System.currentTimeMillis())
        player.play(url)
        if (at > 0) {
            player.seekTo(at)
        }
        if (key.isEmpty()) {
            return
        }
    }

    fun onFacts(facts: PlaybackFacts) {
        if (state.url == null) {
            return
        }
        val duration = player.durationMs()
        state =
            state.copy(
                positionMs = facts.positionMs,
                durationMs = duration,
                playing = facts.isPlaying,
                error = facts.lastError,
            )
        persistProgress()
        recordHistory(force = false)
        detectEnded(facts)
        recoverIfStalled(facts)
        recoverIfErrored(facts)
    }

    /** 持续报错超过 2.5s 视为本线路不可用，请求切到下一线路（只触发一次）。 */
    private fun recoverIfErrored(facts: PlaybackFacts) {
        val error = facts.lastError
        if (error == null) {
            errorSinceMs = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (errorSinceMs == 0L) {
            errorSinceMs = now
            return
        }
        if (now - errorSinceMs >= ERROR_SWITCH_MS) {
            requestSwitchLine(state.positionMs)
        }
    }

    private fun detectEnded(facts: PlaybackFacts) {
        val duration = state.durationMs
        if (duration <= 0 || endedReported) {
            return
        }
        if (facts.positionMs >= duration - END_MARGIN_MS) {
            endedReported = true
            val key = resumeKey
            if (key != null) {
                val parsed = parseKey(key)
                if (parsed != null) {
                    onEnded?.invoke(parsed.first, parsed.second)
                }
            }
        }
    }

    /** VOD 卡死自愈：同一 URL 回到当前进度重载，带冷却与次数上限。 */
    private fun recoverIfStalled(facts: PlaybackFacts) {
        val now = System.currentTimeMillis()
        val stalled = stallDetector.observe(facts.positionMs, facts.isPlaying, now)
        if (!stalled) {
            return
        }
        if (reloadAttempts >= MAX_RELOAD_ATTEMPTS) {
            requestSwitchLine(facts.positionMs)
            return
        }
        if (now - lastReloadAtMs < RELOAD_COOLDOWN_MS) {
            return
        }
        val url = state.url ?: return
        lastReloadAtMs = now
        reloadAttempts += 1
        val resumeAt = facts.positionMs
        player.play(url)
        player.seekTo(resumeAt)
        stallDetector.reset(now)
    }

    /** 通知页面换线路，最多一次；换源后新的 play() 会重置。 */
    private fun requestSwitchLine(positionMs: Long) {
        if (switchRequested) {
            return
        }
        val key = resumeKey ?: return
        val parsed = parseKey(key) ?: return
        switchRequested = true
        onNeedSwitchLine?.invoke(parsed.first, parsed.second, positionMs)
    }

    private fun parseKey(key: String): Pair<String, Int>? {
        val body = key.removePrefix(KEY_PREFIX)
        val sep = body.lastIndexOf(':')
        if (sep <= 0) {
            return null
        }
        val episode = body.substring(sep + 1).toIntOrNull() ?: return null
        return body.substring(0, sep) to episode
    }

    fun togglePause() {
        if (state.playing) {
            player.pause()
        } else {
            player.resume()
        }
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        state = state.copy(positionMs = positionMs)
    }

    /** 离开影视页/切到直播时调用。 */
    fun stop() {
        persistProgress()
        recordHistory(force = true)
        player.stop()
        state = state.copy(playing = false)
    }

    /** 退出播放器回到列表：保存进度并清空播放状态（保留「继续观看」记录）。 */
    fun close() {
        stop()
        state = VodPlaybackState()
    }

    fun release() {
        persistProgress()
        recordHistory(force = true)
        resumeKey = null
    }

    private fun persistProgress() {
        val key = resumeKey ?: return
        val position = state.positionMs
        val finished = state.durationMs > 0 && position >= state.durationMs - FINISH_MARGIN_MS
        prefs.edit().putLong(key, if (finished) 0L else position).apply()
    }

    /** 「继续观看」：播放中每 5s 节流写一次，起播/停止/释放时强制写。 */
    private fun recordHistory(force: Boolean) {
        val pluginId = state.pluginId ?: return
        val itemId = state.itemId ?: return
        val key = resumeKey ?: return
        val parsed = parseKey(key) ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastHistoryAtMs < HISTORY_INTERVAL_MS) {
            return
        }
        lastHistoryAtMs = now
        val position = if (state.positionMs > 0) state.positionMs else state.resumeFromMs
        val finished = state.durationMs > 0 && position >= state.durationMs - FINISH_MARGIN_MS
        VodHistoryStore.record(
            appContext,
            VodHistoryEntry(
                pluginId = pluginId,
                itemId = itemId,
                title = state.title ?: itemId,
                episode = parsed.second,
                line = state.line.coerceAtLeast(1),
                positionMs = if (finished) 0L else position,
                durationMs = state.durationMs,
                updatedAtMs = now,
            ),
        )
        historyRevision += 1
    }

    companion object {
        private const val FINISH_MARGIN_MS = 5_000L
        private const val END_MARGIN_MS = 800L
        private const val KEY_PREFIX = "vod:"
        private const val ERROR_SWITCH_MS = 2_500L
        private const val RELOAD_COOLDOWN_MS = 30_000L
        private const val MAX_RELOAD_ATTEMPTS = 3
        private const val HISTORY_INTERVAL_MS = 5_000L
    }
}
