package com.mytv.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DiagLevel { DEBUG, INFO, WARN, ERROR }

@Serializable
data class DiagEvent(
    val ts: Long,
    val level: DiagLevel,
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
)
