package com.mytv.tv.vod

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

    var state: VodPlaybackState by mutableStateOf(VodPlaybackState())
        private set

    fun play(
        url: String,
        title: String,
        key: String,
    ) {
        resumeKey = key
        val saved = prefs.getLong(key, 0L)
        state =
            VodPlaybackState(
                url = url,
                title = title,
                playing = true,
                resumeFromMs = saved,
            )
        player.play(url)
        if (saved > 0) {
            player.seekTo(saved)
        }
    }

    fun isActive(): Boolean = state.url != null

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
    }
}
