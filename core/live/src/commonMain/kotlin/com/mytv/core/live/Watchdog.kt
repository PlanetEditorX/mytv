package com.mytv.core.live

import com.mytv.core.model.PlaybackFacts

enum class WatchdogReason { POSITION_STALLED, NO_FIRST_FRAME, PLAYER_ERROR, NETWORK_LOST, BUFFER_EMPTY, FRAME_STALLED }

data class WatchdogConfig(
    val positionStallMs: Long = 8_000,
    val noFirstFrameMs: Long = 10_000,
    val bufferEmptyMs: Long = 3_000,
    val frameStallMs: Long = 8_000,
)

/**
 * 看门狗：不依赖播放器 onError，也不依赖 duration。
 * 用「position 是否前进 + 是否首帧 + 缓冲 + 网络」多信号组合判断卡死。
 * 全部逻辑基于传入的 nowMs，便于假时钟单测。
 */
class Watchdog(
    private val config: WatchdogConfig = WatchdogConfig(),
) {
    private var startedAtMs: Long = NOT_STARTED
    private var lastPositionMs: Long = -1
    private var lastPositionChangeAtMs: Long = 0
    private var firstFrameSeen: Boolean = false
    private var emptyBufferSinceMs: Long = NOT_STARTED
    private var playingSinceMs: Long = NOT_STARTED

    fun reset(nowMs: Long) {
        startedAtMs = nowMs
        lastPositionMs = -1
        lastPositionChangeAtMs = nowMs
        firstFrameSeen = false
        emptyBufferSinceMs = NOT_STARTED
        playingSinceMs = NOT_STARTED
    }

    fun observe(
        facts: PlaybackFacts,
        nowMs: Long,
        networkOnline: Boolean = true,
    ): WatchdogReason? {
        if (startedAtMs == NOT_STARTED) {
            reset(nowMs)
        }

        if (!networkOnline) {
            return WatchdogReason.NETWORK_LOST
        }
        if (facts.lastError != null) {
            return WatchdogReason.PLAYER_ERROR
        }
        if (!firstFrameSeen) {
            if (facts.firstFrameAtMs != null || facts.positionMs > 0) {
                firstFrameSeen = true
            } else if (nowMs - startedAtMs > config.noFirstFrameMs) {
                return WatchdogReason.NO_FIRST_FRAME
            }
        }

        if (facts.positionMs != lastPositionMs) {
            lastPositionMs = facts.positionMs
            lastPositionChangeAtMs = nowMs
        } else if (nowMs - lastPositionChangeAtMs > config.positionStallMs) {
            return WatchdogReason.POSITION_STALLED
        }

        // 直播流 position 可能按墙钟前进而画面定住；用真实帧回调心跳补充检测。
        // 仅在持续播放满一个窗口后才判，避免暂停恢复后拿旧帧时间戳误杀。
        if (!facts.isPlaying) {
            playingSinceMs = NOT_STARTED
        } else {
            if (playingSinceMs == NOT_STARTED) {
                playingSinceMs = nowMs
            }
            val frameAge = facts.frameAgeMs
            if (frameAge != null &&
                nowMs - playingSinceMs >= config.frameStallMs &&
                frameAge > config.frameStallMs
            ) {
                return WatchdogReason.FRAME_STALLED
            }
        }

        if (facts.isPlaying && facts.bufferedMs <= 0) {
            if (emptyBufferSinceMs == NOT_STARTED) {
                emptyBufferSinceMs = nowMs
            } else if (nowMs - emptyBufferSinceMs > config.bufferEmptyMs) {
                return WatchdogReason.BUFFER_EMPTY
            }
        } else {
            emptyBufferSinceMs = NOT_STARTED
        }

        return null
    }

    companion object {
        private const val NOT_STARTED: Long = -1L
    }
}
