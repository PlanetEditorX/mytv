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
)

/**
 * 影视播放控制：复用平台播放器，负责进度、续播点持久化与退出清理。
 * 与直播共用同一个 ExoPlayer 实例，切页面时必须 stop，避免两路抢解码器。
 */
class VodController(
    context: Context,
    private val player: ExoLivePlayer,
) {
    private val prefs = context.applicationContext.getSharedPreferences("mytv_vod", Context.MODE_PRIVATE)
    private var resumeKey: String? = null
    private val stallDetector = VodStallDetector()
    private var reloadAttempts = 0
    private var lastReloadAtMs = 0L

    var state: VodPlaybackState by mutableStateOf(VodPlaybackState())
        private set

    /** 播放自然结束时回调（用于自动连播）。 */
    var onEnded: ((String, Int) -> Unit)? = null
    private var endedReported = false

    fun play(
        url: String,
        title: String,
        key: String,
    ) {
        resumeKey = key
        endedReported = false
        val saved = prefs.getLong(key, 0L)
        state =
            VodPlaybackState(
                url = url,
                title = title,
                playing = true,
                resumeFromMs = saved,
            )
        stallDetector.reset(System.currentTimeMillis())
        player.play(url)
        if (saved > 0) {
            player.seekTo(saved)
        }
    }

    fun isActive(): Boolean = state.url != null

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
        detectEnded(facts)
        recoverIfStalled(facts)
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
                val parts = key.split(':')
                if (parts.size == VOD_KEY_PARTS) {
                    onEnded?.invoke(parts[1], parts[2].toIntOrNull() ?: 1)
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
        if (now - lastReloadAtMs < RELOAD_COOLDOWN_MS || reloadAttempts >= MAX_RELOAD_ATTEMPTS) {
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
        player.stop()
        state = state.copy(playing = false)
    }

    fun release() {
        persistProgress()
        resumeKey = null
    }

    private fun persistProgress() {
        val key = resumeKey ?: return
        val position = state.positionMs
        val finished = state.durationMs > 0 && position >= state.durationMs - FINISH_MARGIN_MS
        prefs.edit().putLong(key, if (finished) 0L else position).apply()
    }

    companion object {
        private const val FINISH_MARGIN_MS = 5_000L
        private const val END_MARGIN_MS = 800L
        private const val VOD_KEY_PARTS = 3
        private const val RELOAD_COOLDOWN_MS = 30_000L
        private const val MAX_RELOAD_ATTEMPTS = 3
    }
}
