package com.mytv.platform.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.mytv.core.model.PlaybackFacts

/**
 * Media3 播放器适配：只上报事实（position / buffered / 首帧 / 分辨率 / 错误），不参与选线。
 * 每 500ms 采样一次并回调，供 LineSupervisor 消费。
 */
class ExoLivePlayer(
    private val context: Context,
    private val onFacts: (PlaybackFacts) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var firstFrameAtMs: Long? = null
    private var lastError: String? = null
    private var videoWidth: Int? = null
    private var videoHeight: Int? = null

    private val ticker =
        object : Runnable {
            override fun run() {
                emitFacts()
                if (player != null) {
                    mainHandler.postDelayed(this, TICK_MS)
                }
            }
        }

    fun play(url: String) {
        release()
        firstFrameAtMs = null
        lastError = null
        videoWidth = null
        videoHeight = null

        val instance =
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(context))
                .build()
        val item = MediaItem.fromUri(url)
        instance.setMediaItem(item)
        instance.addListener(
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    firstFrameAtMs = System.currentTimeMillis()
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    videoWidth = videoSize.width.takeIf { it > 0 }
                    videoHeight = videoSize.height.takeIf { it > 0 }
                }

                override fun onPlayerError(error: PlaybackException) {
                    lastError = "${error.errorCodeName}: ${error.message ?: "unknown"}"
                }
            },
        )
        instance.prepare()
        instance.playWhenReady = true
        player = instance
        mainHandler.post(ticker)
    }

    fun pause() {
        player?.pause()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
    }

    fun durationMs(): Long = player?.duration?.takeIf { it > 0 } ?: 0L

    fun currentPositionMs(): Long = player?.currentPosition ?: 0L

    fun resume() {
        player?.play()
    }

    fun stop() {
        release()
    }

    fun release() {
        mainHandler.removeCallbacks(ticker)
        player?.release()
        player = null
    }

    private fun emitFacts() {
        val instance = player ?: return
        val facts =
            PlaybackFacts(
                positionMs = instance.currentPosition.coerceAtLeast(0),
                bufferedMs = instance.bufferedPosition.coerceAtLeast(0),
                isPlaying = instance.isPlaying,
                firstFrameAtMs = firstFrameAtMs,
                width = videoWidth,
                height = videoHeight,
                lastError = lastError,
            )
        onFacts(facts)
    }

    companion object {
        private const val TICK_MS = 500L
    }
}
