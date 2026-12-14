package com.mytv.core.live

/**
 * VOD 卡死检测：只看「播放中 position 是否前进」。
 * 与直播看门狗的区别：VOD 有明确时长，没有「换源」概念，检测到停滞只需原位置重载。
 */
class VodStallDetector(
    private val stallMs: Long = 8_000,
) {
    private var lastPositionMs: Long = -1
    private var lastChangeAtMs: Long = 0
    private var startedAtMs: Long = -1

    fun reset(nowMs: Long) {
        startedAtMs = nowMs
        lastChangeAtMs = nowMs
        lastPositionMs = -1
    }

    /** 返回 true 表示判定为卡死（position 连续 stallMs 未前进且仍在播放）。 */
    fun observe(
        positionMs: Long,
        isPlaying: Boolean,
        nowMs: Long,
    ): Boolean {
        if (startedAtMs < 0) {
            reset(nowMs)
        }
        if (!isPlaying) {
            lastPositionMs = positionMs
            lastChangeAtMs = nowMs
            return false
        }
        if (positionMs != lastPositionMs) {
            lastPositionMs = positionMs
            lastChangeAtMs = nowMs
            return false
        }
        return nowMs - lastChangeAtMs > stallMs
    }
}
