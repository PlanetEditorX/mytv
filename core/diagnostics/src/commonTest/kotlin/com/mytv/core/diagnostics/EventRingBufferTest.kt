package com.mytv.core.diagnostics

import com.mytv.core.protocol.EventDto
import com.mytv.core.protocol.EventLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventRingBufferTest {
    private fun event(
        ts: Long,
        name: String = "live.line.probe.result",
        seq: Long = 0,
    ): EventDto =
        EventDto(
            seq = seq,
            ts = ts,
            level = EventLevel.INFO,
            module = "live",
            event = name,
        )

    @Test
    fun assignsIncreasingSequenceNumbers() {
        var now = 1_000L
        val buffer = EventRingBuffer(clock = { now })
        val first = buffer.append(event(now))
        val second = buffer.append(event(now))
        assertEquals(1L, first.seq)
        assertEquals(2L, second.seq)
    }

    @Test
    fun keepsOnlyEventsInsideWindow() {
        var now = 0L
        val buffer = EventRingBuffer(windowMs = 10_000, clock = { now })
        buffer.append(event(now))
        now = 5_000
        buffer.append(event(now))
        now = 12_000
        buffer.append(event(now))
        val visible = buffer.snapshot()
        assertEquals(2, visible.size)
        assertEquals(5_000L, visible.first().ts)
    }

    @Test
    fun dropsOldestWhenCapacityExceeded() {
        var now = 0L
        val buffer = EventRingBuffer(windowMs = 1_000_000, capacity = 3, clock = { now })
        repeat(5) {
            now += 1
            buffer.append(event(now))
        }
        val visible = buffer.snapshot()
        assertEquals(3, visible.size)
        assertEquals(3L, visible.first().seq)
        assertEquals(5L, visible.last().seq)
    }

    @Test
    fun sinceReturnsOnlyNewerSequence() {
        var now = 0L
        val buffer = EventRingBuffer(clock = { now })
        repeat(5) {
            now += 10
            buffer.append(event(now))
        }
        val tail = buffer.since(sinceSeq = 3)
        assertEquals(2, tail.size)
        assertTrue(tail.all { it.seq > 3 })
    }

    @Test
    fun sinceRespectsLimit() {
        var now = 0L
        val buffer = EventRingBuffer(clock = { now })
        repeat(10) {
            now += 10
            buffer.append(event(now))
        }
        assertEquals(4, buffer.since(sinceSeq = 0, limit = 4).size)
    }
}
