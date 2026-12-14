package com.mytv.core.model

data class EpgProgram(
    val channelId: ChannelId,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val description: String? = null,
)
