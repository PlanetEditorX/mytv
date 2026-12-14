package com.mytv.core.protocol

import kotlinx.serialization.Serializable

@Serializable
data class PluginListDto(
    val schemaVersion: Int = ProtocolVersion.CURRENT,
    val plugins: List<PluginSummaryDto> = emptyList(),
)
