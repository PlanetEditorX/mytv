package com.mytv.tv.live

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import com.mytv.core.model.PlaybackFacts
import com.mytv.platform.player.LivePlayer
import tv.danmaku.ijk.media.player.IjkMediaPlayer

/**
 * IJK 直播内核（Bilibili/FFmpeg）：用于 Media3 解不了的源/软解兜底。
 * 只实现直播最小接口；每 500ms 上报一次 PlaybackFacts，交给监督器判断卡顿与换线。
 */
class IjkLivePlayer(
    private val context: Context,
    private val onFacts: (PlaybackFacts) -> Unit,
) : LivePlayer {
    private val handler = Handler(Looper.getMainLooper())
    private var player: IjkMediaPlayer? = null
    private var surface: SurfaceView? = null
    private var firstFrameAtMs: Long? = null
    private var width: Int? = null
    private var height: Int? = null
    private var lastError: String? = null

    private val ticker =
        object : Runnable {
            override fun run() {
                emitFacts()
                if (player != null) {
                    handler.postDelayed(this, TICK_MS)
                }
            }
        }

    override fun surfaceView(context: Context): View {
        val view =
            surface ?: SurfaceView(context).apply {
                setBackgroundColor(Color.BLACK)
                holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            runCatching { player?.setDisplay(holder) }
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int,
                        ) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            runCatching { player?.setDisplay(null) }
                        }
                    },
                )
            }
        surface = view
        return view
    }

    override fun play(url: String) {
        release()
        firstFrameAtMs = null
        width = null
        height = null
        lastError = null
        val media =
            IjkMediaPlayer().apply {
                setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_clear", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_timeout", 0L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "timeout", TIMEOUT_US)
                setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "fastseek")
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-all-videos", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-hevc", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", FRAMEDROP)
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 1L)
                setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles", 0L)
                setOnVideoSizeChangedListener { _, w, h, _, _ ->
                    width = w.takeIf { it > 0 }
                    height = h.takeIf { it > 0 }
                }
                setOnInfoListener { _, what, _ ->
                    if (what == IjkMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        firstFrameAtMs = System.currentTimeMillis()
                    }
                    false
                }
                setOnErrorListener { _, what, extra ->
                    lastError = "IJK $what/$extra"
                    true
                }
            }
        player = media
        surface?.holder?.let { runCatching { media.setDisplay(it) } }
        runCatching {
            media.setDataSource(url)
            media.prepareAsync()
        }.onFailure {
            lastError = it.message ?: "prepare failed"
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun stop() {
        runCatching { player?.stop() }
        release()
    }

    override fun pause() {
        runCatching { player?.pause() }
    }

    override fun resume() {
        runCatching { player?.start() }
    }

    override fun release() {
        handler.removeCallbacks(ticker)
        val media = player
        player = null
        runCatching {
            media?.setDisplay(null)
            media?.stop()
            media?.release()
        }
    }

    private fun emitFacts() {
        val media = player ?: return
        onFacts(
            PlaybackFacts(
                positionMs = runCatching { media.currentPosition }.getOrDefault(0L).coerceAtLeast(0L),
                bufferedMs = 0L,
                isPlaying = runCatching { media.isPlaying }.getOrDefault(false),
                firstFrameAtMs = firstFrameAtMs,
                width = width,
                height = height,
                lastError = lastError,
                frameAgeMs = 0L,
            ),
        )
    }

    private companion object {
        private const val TICK_MS = 500L
        private const val TIMEOUT_US = 15_000_000L
        private const val FRAMEDROP = 5L
    }
}
