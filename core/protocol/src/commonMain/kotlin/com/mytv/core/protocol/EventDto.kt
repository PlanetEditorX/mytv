package com.mytv.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
enum class EventLevel {
    @SerialName("debug")
    DEBUG,

    @SerialName("info")
    INFO,

    @SerialName("warn")
    WARN,

    @SerialName("error")
    ERROR,
}

@Serializable
enum class WatchdogCause {
    @SerialName("position_stalled")
    POSITION_STALLED,

    @SerialName("no_first_frame")
    NO_FIRST_FRAME,

    @SerialName("player_error")
    PLAYER_ERROR,

    @SerialName("network_lost")
    NETWORK_LOST,

    @SerialName("buffer_empty")
    BUFFER_EMPTY,
}

@Serializable
data class EventDto(
    val seq: Long,
    val ts: Long,
    val level: EventLevel,
    val module: String,
    val event: String,
    val sessionId: String? = null,
    val channelId: String? = null,
    val lineId: String? = null,
    val attempt: Int? = null,
    val durationMs: Long? = null,
    val errorCode: String? = null,
    val cause: String? = null,
    val message: String? = null,
    val data: Map<String, JsonPrimitive> = emptyMap(),
)
