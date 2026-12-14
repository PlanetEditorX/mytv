package com.mytv.core.live

import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.protocol.EventDto
import com.mytv.core.protocol.EventLevel

/**
 * 把监督器决策翻译成协议里约定的 live.* 事件。
 * 事件名与 core/protocol/schema/live-supervisor-events-v1.json 保持一致。
 */
object SupervisorEvents {
    fun of(
        output: SupervisorOutput,
        ts: Long,
        channelId: String?,
        lineId: String? = null,
        sessionId: String? = null,
        previousPhase: SupervisorPhase? = null,
    ): List<EventDto> {
        val events = mutableListOf<EventDto>()
        var seq = 0L

        fun add(
            name: String,
            level: EventLevel = EventLevel.INFO,
            errorCode: String? = null,
            cause: String? = null,
            attempt: Int? = null,
            data: Map<String, String> = emptyMap(),
        ) {
            seq += 1
            events +=
                EventDto(
                    seq = seq,
                    ts = ts,
                    level = level,
                    module = "live",
                    event = name,
                    sessionId = sessionId,
                    channelId = channelId,
                    lineId = lineId,
                    attempt = attempt,
                    errorCode = errorCode,
                    cause = cause,
                    data = data.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) },
                )
        }

        val reason = output.reason
        if (reason != null) {
            add(
                name = "live.watchdog.trigger",
                level = EventLevel.WARN,
                cause = reason.name.lowercase(),
            )
        }

        if (previousPhase != null && previousPhase != output.phase) {
            add(
                name = "live.supervisor.transition",
                data = mapOf("from" to previousPhase.name, "to" to output.phase.name),
            )
        }

        when (val decision = output.decision) {
            is SupervisorDecision.Play -> {
                add(
                    name = if (decision.attempt <= 1) "live.channel.select" else "live.line.switch.begin",
                    attempt = decision.attempt,
                    data = mapOf("lineId" to decision.lineId.value),
                )
            }
            SupervisorDecision.Reload -> {
                add(name = "live.line.switch.fail", level = EventLevel.WARN, data = mapOf("mode" to "reload"))
            }
            SupervisorDecision.ShowError -> {
                add(
                    name = "live.error",
                    level = EventLevel.ERROR,
                    errorCode = output.errorCode,
                )
            }
            SupervisorDecision.None -> {
                if (output.phase == SupervisorPhase.STABLE && previousPhase != SupervisorPhase.STABLE) {
                    add(name = "live.firstframe")
                }
            }
        }
        return events
    }

    fun emit(
        log: DiagnosticsLog,
        output: SupervisorOutput,
        ts: Long,
        channelId: String?,
        lineId: String? = null,
        sessionId: String? = null,
        previousPhase: SupervisorPhase? = null,
    ) {
        of(output, ts, channelId, lineId, sessionId, previousPhase).forEach { event ->
            log.emit(
                level = event.level,
                module = event.module,
                event = event.event,
                sessionId = event.sessionId,
                channelId = event.channelId,
                lineId = event.lineId,
                attempt = event.attempt,
                errorCode = event.errorCode,
                cause = event.cause,
                data = event.data.mapValues { it.value.toString().trim('"') },
            )
        }
    }
}
