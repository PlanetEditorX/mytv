package com.mytv.platform.player

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mytv.core.model.PlaybackFacts

/**
 * Media3 播放器适配：只上报事实（position / buffered / 首帧 / 分辨率 / 错误），不参与选线。
 * 每 500ms 采样一次并回调，供 LineSupervisor 消费。
 */
class ExoLivePlayer(
    private val context: Context,
    private val onFacts: (PlaybackFacts) -> Unit,
) : LivePlayer {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var firstFrameAtMs: Long? = null
    private var lastError: String? = null
    private var videoWidth: Int? = null
    private var videoHeight: Int? = null
    private var surface: PlayerView? = null
    private var lastFrameAtElapsedMs: Long = 0L
    private var currentUrl: String? = null
    private var triedHlsFallback: Boolean = false

    /** 每解出一帧回调一次，用来识别「position 在走但画面定住」的假播放。 */
    @OptIn(UnstableApi::class)
    private val frameListener =
        object : AnalyticsListener {
            override fun onVideoFrameProcessingOffset(
                eventTime: AnalyticsListener.EventTime,
                totalProcessingOffsetUs: Long,
                frameCount: Int,
            ) {
                lastFrameAtElapsedMs = SystemClock.elapsedRealtime()
            }
        }

    /**
     * 给 Compose 用的视频 Surface。同一时刻只有一个 PlayerView，
     * 切页时从旧 parent 摘下再挂到新页面，避免两个 Surface 抢解码器。
     */
    @OptIn(UnstableApi::class)
    override fun surfaceView(context: Context): View {
        val view =
            surface ?: PlayerView(context).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(Color.BLACK)
            }
        (view.parent as? ViewGroup)?.removeView(view)
        view.player = player
        surface = view
        return view
    }

    private val ticker =
        object : Runnable {
            override fun run() {
                emitFacts()
                if (player != null) {
                    mainHandler.postDelayed(this, TICK_MS)
                }
            }
        }

    @OptIn(UnstableApi::class)
    override fun play(url: String) {
        release()
        firstFrameAtMs = null
        lastError = null
        videoWidth = null
        videoHeight = null
        lastFrameAtElapsedMs = 0L
        currentUrl = url
        triedHlsFallback = false

        val renderersFactory =
            DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
        val instance =
            ExoPlayer.Builder(context)
                .setRenderersFactory(renderersFactory)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory()))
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
                    handlePlayerError(instance, error)
                }
            },
        )
        instance.addAnalyticsListener(frameListener)
        instance.prepare()
        instance.playWhenReady = true
        player = instance
        surface?.player = instance
        mainHandler.post(ticker)
    }

    override fun pause() {
        player?.pause()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
    }

    fun durationMs(): Long = player?.duration?.takeIf { it > 0 } ?: 0L

    fun currentPositionMs(): Long = player?.currentPosition ?: 0L

    override fun resume() {
        player?.play()
    }

    override fun stop() {
        release()
    }

    override fun release() {
        mainHandler.removeCallbacks(ticker)
        surface?.player = null
        player?.release()
        player = null
    }

    /**
     * 错误分类处置（对齐旧 Media3VideoPlayer 的必要行为）：
     * - BEHIND_LIVE_WINDOW：直播窗口落后，原地 seek 到默认位置重试，不当作致命错误；
     * - PARSING_CONTAINER_UNSUPPORTED：地址无后缀/302 后才是清单时会被误判成渐进流，
     *   用 HLS 显式类型重试一次，仍失败才上报错误给监督器换线。
     */
    private fun handlePlayerError(
        instance: ExoPlayer,
        error: PlaybackException,
    ) {
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                lastError = null
                instance.seekToDefaultPosition()
                instance.prepare()
            }
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> {
                val url = currentUrl
                if (url != null && !triedHlsFallback) {
                    triedHlsFallback = true
                    lastError = null
                    firstFrameAtMs = null
                    videoWidth = null
                    videoHeight = null
                    Log.w(TAG, "container unsupported, retry as HLS (${error.errorCodeName})")
                    instance.setMediaItem(
                        MediaItem.Builder()
                            .setUri(url)
                            .setMimeType(MimeTypes.APPLICATION_M3U8)
                            .build(),
                    )
                    instance.prepare()
                    instance.playWhenReady = true
                } else {
                    lastError = describeError(error)
                }
            }
            else -> lastError = describeError(error)
        }
    }

    private fun describeError(error: PlaybackException): String =
        "${error.errorCodeName}: ${error.message ?: "unknown"}"

    /** 与旧版 Media3VideoPlayer 对齐：固定 UA、连接/读取超时、允许跨协议 302 重定向。 */
    @OptIn(UnstableApi::class)
    private fun dataSourceFactory(): DefaultDataSource.Factory =
        DefaultDataSource.Factory(
            context,
            DefaultHttpDataSource.Factory()
                .setUserAgent(USER_AGENT)
                .setConnectTimeoutMs(LOAD_TIMEOUT_MS)
                .setReadTimeoutMs(LOAD_TIMEOUT_MS)
                .setKeepPostFor302Redirects(true)
                .setAllowCrossProtocolRedirects(true),
        )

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
                frameAgeMs =
                    if (lastFrameAtElapsedMs > 0) {
                        (SystemClock.elapsedRealtime() - lastFrameAtElapsedMs).coerceAtLeast(0)
                    } else {
                        null
                    },
            )
        onFacts(facts)
    }

    companion object {
        private const val TAG = "MYTV_PLAYER"
        private const val TICK_MS = 500L
        private const val USER_AGENT = "okhttp"
        private const val LOAD_TIMEOUT_MS = 15_000
    }
}
