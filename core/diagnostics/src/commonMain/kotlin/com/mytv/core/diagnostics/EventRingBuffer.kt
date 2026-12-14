package com.mytv.core.diagnostics

import com.mytv.core.protocol.EventDto

/**
 * 事件环形缓冲：按时间窗（默认 10 分钟）与容量（默认 5000 条）双重裁剪，先到者生效。
 * 线程安全（同步块），供 AI Bridge /v1/events 与诊断包读取。
 */
class EventRingBuffer(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val events = ArrayDeque<EventDto>()
    private var lastSeq: Long = 0

    @Synchronized
    fun append(event: EventDto): EventDto {
        val withSeq =
            if (event.seq > 0) {
                event
            } else {
                lastSeq += 1
                event.copy(seq = lastSeq)
            }
        lastSeq = maxOf(lastSeq, withSeq.seq)
        events.addLast(withSeq)
        trim(withSeq.ts)
        return withSeq
    }

    @Synchronized
    fun since(
        sinceSeq: Long,
        limit: Int = MAX_LIMIT,
    ): List<EventDto> {
        val now = clock()
        trim(now)
        return events.asSequence()
            .filter { it.seq > sinceSeq }
            .take(limit.coerceIn(1, MAX_LIMIT))
            .toList()
    }

    @Synchronized
    fun snapshot(): List<EventDto> = events.toList()

    @Synchronized
    fun size(): Int = events.size

    @Synchronized
    fun clear() {
        events.clear()
        lastSeq = 0
    }

    private fun trim(now: Long) {
        val oldestAllowed = now - windowMs
        while (events.isNotEmpty() && events.first().ts < oldestAllowed) {
            events.removeFirst()
        }
        while (events.size > capacity) {
            events.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 10 * 60 * 1000L
        const val DEFAULT_CAPACITY: Int = 5000
        const val MAX_LIMIT: Int = 1000
    }
}
