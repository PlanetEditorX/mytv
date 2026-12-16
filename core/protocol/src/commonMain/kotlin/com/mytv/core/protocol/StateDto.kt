package com.mytv.core.protocol

import com.mytv.core.model.SupervisorState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppInfoDto(
    val version: String,
    val buildType: String,
    val buildId: String,
)

@Serializable
data class ScreenDto(
    val w: Int,
    val h: Int,
    val densityDpi: Int,
)

@Serializable
data class DeviceInfoDto(
    val model: String,
    val sdkInt: Int,
    val abi: String,
    val screen: ScreenDto,
    val locale: String,
)

@Serializable
data class RouteDto(
    val page: String,
    val stack: List<String>,
    val focusedNodeId: String? = null,
)

@Serializable
data class NetworkDto(
    val online: Boolean,
    val type: String,
    val rttMs: Int? = null,
)

@Serializable
data class WatchdogDto(
    val armed: Boolean,
    val lastTickMs: Long? = null,
    val stallMs: Long,
)

@Serializable
data class BlacklistEntryDto(
    val lineId: String,
    val untilMs: Long,
    val reason: String,
)

@Serializable
data class SupervisorDto(
    val state: SupervisorState,
    val lastSwitchAtMs: Long? = null,
    val switchCount: Int,
    val consecutiveFailures: Int,
    val blacklisted: List<BlacklistEntryDto> = emptyList(),
    val watchdog: WatchdogDto? = null,
)

@Serializable
data class SizeDto(
    val w: Int,
    val h: Int,
)

@Serializable
enum class PlaybackState {
    @SerialName("IDLE")
    IDLE,

    @SerialName("PROBING")
    PROBING,

    @SerialName("WARMING")
    WARMING,

    @SerialName("PLAYING")
    PLAYING,

    @SerialName("BUFFERING")
    BUFFERING,

    @SerialName("SWITCHING")
    SWITCHING,

    @SerialName("ERROR")
    ERROR,
}

@Serializable
data class LiveStateDto(
    val channelId: String,
    val channelName: String,
    val channelNumber: Int? = null,
    val lineId: String? = null,
    val lineIndex: Int,
    val lineTotal: Int,
    val autoHops: Int = 0,
    val playback: PlaybackState,
    val positionMs: Long,
    val bufferedMs: Long,
    val resolution: SizeDto? = null,
    val bitrateKbps: Int? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

@Serializable
data class VodStateDto(
    val itemId: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long? = null,
    val episodeIndex: Int? = null,
)

@Serializable
enum class PluginRuntimeState {
    @SerialName("NOT_INSTALLED")
    NOT_INSTALLED,

    @SerialName("INSTALLING")
    INSTALLING,

    @SerialName("READY")
    READY,

    @SerialName("DISABLED")
    DISABLED,

    @SerialName("FAILED")
    FAILED,
}

@Serializable
data class PluginSummaryDto(
    val id: String,
    val version: String,
    val enabled: Boolean,
    val state: PluginRuntimeState,
)

@Serializable
data class AppStateDto(
    val schemaVersion: Int = ProtocolVersion.CURRENT,
    val ts: Long,
    val revision: Long,
    val app: AppInfoDto,
    val device: DeviceInfoDto,
    val route: RouteDto,
    val network: NetworkDto,
    val supervisor: SupervisorDto,
    val live: LiveStateDto? = null,
    val vod: VodStateDto? = null,
    val plugins: List<PluginSummaryDto> = emptyList(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)
