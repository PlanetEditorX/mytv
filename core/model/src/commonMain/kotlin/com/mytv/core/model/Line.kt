package com.mytv.core.model

enum class StreamProtocol { UNKNOWN, HLS, DASH, HTTP_FLV, RTMP, RTSP, MJPEG }

data class Resolution(
    val width: Int,
    val height: Int,
) {
    val shortSide: Int get() = if (width < height) width else height
}

data class Line(
    val id: LineId,
    val channelId: ChannelId,
    val url: String,
    val protocol: StreamProtocol = StreamProtocol.UNKNOWN,
    val sourceId: String? = null,
    val sourcePriority: Int = 0,
    val resolution: Resolution? = null,
    val bitrateKbps: Int? = null,
    val headers: Map<String, String> = emptyMap(),
)
