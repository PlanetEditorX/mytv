package com.mytv.core.protocol

import kotlinx.serialization.Serializable

@Serializable
data class BundleFileDto(
    val name: String,
    val bytes: Long,
    val sha256: String,
)

@Serializable
data class DiagnosticsManifestDto(
    val ts: Long,
    val app: AppInfoDto,
    val device: DeviceInfoDto,
    val files: List<BundleFileDto>,
)
