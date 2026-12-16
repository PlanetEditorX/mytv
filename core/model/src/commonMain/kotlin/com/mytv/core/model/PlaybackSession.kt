package com.mytv.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SupervisorState { IDLE, PROBING, WARMING, STABLE, DEGRADED, SWITCHING, RECOVERING }

data class PlaybackFacts(
    val positionMs: Long,
    val bufferedMs: Long,
    val isPlaying: Boolean,
    val firstFrameAtMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val lastError: String? = null,
    /** 距最近一次视频帧回调过去的毫秒数；null 表示尚未收到帧回调（如纯音频/未起播），不参与卡死判定。 */
    val frameAgeMs: Long? = null,
)

data class PlaybackSession(
    val sessionId: String,
    val channelId: ChannelId,
    val lineId: LineId,
    val startedAtMs: Long,
    val facts: PlaybackFacts,
)
