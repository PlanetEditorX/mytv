package com.mytv.core.diagnostics

import com.mytv.core.protocol.EventDto
import com.mytv.core.protocol.EventLevel
import kotlinx.serialization.json.JsonPrimitive

/**
 * 结构化日志门面：写入环形缓冲（供 /v1/events 与诊断包读取），并可选落盘/打印。
 * 时间与 sink 均可注入，便于用假时钟测试；业务模块只通过 emit 记录，不写自由文本日志。
 */
class DiagnosticsLog(
    private val clock: () -> Long = { 0L },
    private val sink: (EventDto) -> Unit = {},
    buffer: EventRingBuffer = EventRingBuffer(clock = clock),
) {
    private val ring: EventRingBuffer = buffer

    fun emit(
        level: EventLevel,
        module: String,
        event: String,
        sessionId: String? = null,
        channelId: String? = null,
        lineId: String? = null,
        attempt: Int? = null,
        durationMs: Long? = null,
        errorCode: String? = null,
        cause: String? = null,
        message: String? = null,
        data: Map<String, String> = emptyMap(),
    ): EventDto {
        val dto =
            EventDto(
                seq = 0,
                ts = clock(),
                level = level,
                module = module,
                event = event,
                sessionId = sessionId,
                channelId = channelId,
                lineId = lineId,
                attempt = attempt,
                durationMs = durationMs,
                errorCode = errorCode,
                cause = cause,
                message = message,
                data = data.mapValues { JsonPrimitive(it.value) },
            )
        val stored = ring.append(dto)
        sink(stored)
        return stored
    }

    fun recent(
        sinceSeq: Long = 0,
        limit: Int = 200,
    ): List<EventDto> = ring.since(sinceSeq, limit)

    fun snapshot(): List<EventDto> = ring.snapshot()

    fun size(): Int = ring.size()
}
