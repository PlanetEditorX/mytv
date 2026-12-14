package com.mytv.core.diagnostics

import com.mytv.core.protocol.EventDto
import com.mytv.core.protocol.EventLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiagnosticsLogTest {
    @Test
    fun emitsIntoBufferAndSink() {
        var now = 1_000L
        val seen = mutableListOf<EventDto>()
        val log =
            DiagnosticsLog(
                clock = { now },
                sink = { seen += it },
            )
        val event =
            log.emit(
                level = EventLevel.INFO,
                module = "live",
                event = "live.channel.select",
                channelId = "cctv1",
                data = mapOf("attempt" to "1"),
            )

        assertEquals(1L, event.seq)
        assertEquals(1_000L, event.ts)
        assertEquals("cctv1", event.channelId)
        assertEquals("\"1\"", event.data.getValue("attempt").toString())
        assertEquals(1, log.size())
        assertEquals(1, seen.size)
        assertEquals("live.channel.select", seen.first().event)
    }

    @Test
    fun recentReturnsOnlyNewerEvents() {
        var now = 0L
        val log = DiagnosticsLog(clock = { now })
        repeat(3) {
            now += 10
            log.emit(level = EventLevel.INFO, module = "live", event = "live.line.probe.start")
        }
        val tail = log.recent(sinceSeq = 2)
        assertEquals(1, tail.size)
        assertEquals(3L, tail.first().seq)
    }

    @Test
    fun supportsAllEventLevelsAndErrorCodes() {
        val log = DiagnosticsLog()
        log.emit(level = EventLevel.ERROR, module = "live", event = "live.error", errorCode = "E_NO_LINE_AVAILABLE")
        log.emit(level = EventLevel.WARN, module = "live", event = "live.watchdog.trigger", cause = "position_stalled")
        val snapshot = log.snapshot()
        assertEquals(EventLevel.ERROR, snapshot[0].level)
        assertEquals("E_NO_LINE_AVAILABLE", snapshot[0].errorCode)
        assertEquals("position_stalled", snapshot[1].cause)
        assertTrue(snapshot.all { it.seq > 0 })
    }
}
