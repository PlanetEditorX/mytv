package com.mytv.core.live

import com.mytv.core.model.PlaybackFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchdogTest {
    private fun facts(
        positionMs: Long,
        bufferedMs: Long = 10_000,
        isPlaying: Boolean = true,
        firstFrameAtMs: Long? = 0,
        lastError: String? = null,
    ): PlaybackFacts =
        PlaybackFacts(
            positionMs = positionMs,
            bufferedMs = bufferedMs,
            isPlaying = isPlaying,
            firstFrameAtMs = firstFrameAtMs,
            lastError = lastError,
        )

    @Test
    fun detectsPositionStallAfterThreshold() {
        val watchdog = Watchdog(WatchdogConfig(positionStallMs = 8_000))
        var now = 0L
        watchdog.reset(now)
        assertNull(watchdog.observe(facts(1_000, firstFrameAtMs = 0), now))
        now = 4_000
        assertNull(watchdog.observe(facts(1_000, firstFrameAtMs = 0), now))
        now = 8_000
        assertNull(watchdog.observe(facts(1_000, firstFrameAtMs = 0), now))
        now = 8_100
        assertEquals(WatchdogReason.POSITION_STALLED, watchdog.observe(facts(1_000, firstFrameAtMs = 0), now))
    }

    @Test
    fun movingPositionNeverTriggersStall() {
        val watchdog = Watchdog(WatchdogConfig(positionStallMs = 8_000))
        var now = 0L
        watchdog.reset(now)
        repeat(10) {
            now += 5_000
            assertNull(watchdog.observe(facts(now, firstFrameAtMs = 0), now))
        }
    }

    @Test
    fun detectsNoFirstFrame() {
        val watchdog = Watchdog(WatchdogConfig(noFirstFrameMs = 10_000, positionStallMs = 60_000))
        var now = 0L
        watchdog.reset(now)
        assertNull(watchdog.observe(facts(0, firstFrameAtMs = null), now))
        now = 9_000
        assertNull(watchdog.observe(facts(0, firstFrameAtMs = null), now))
        now = 10_500
        assertEquals(WatchdogReason.NO_FIRST_FRAME, watchdog.observe(facts(0, firstFrameAtMs = null), now))
    }

    @Test
    fun playerErrorIsReportedImmediately() {
        val watchdog = Watchdog()
        watchdog.reset(0)
        assertEquals(
            WatchdogReason.PLAYER_ERROR,
            watchdog.observe(facts(100, lastError = "decoder init failed"), 100),
        )
    }

    @Test
    fun networkLossIsReportedImmediately() {
        val watchdog = Watchdog()
        watchdog.reset(0)
        assertEquals(
            WatchdogReason.NETWORK_LOST,
            watchdog.observe(facts(1_000, firstFrameAtMs = 0), 1_000, networkOnline = false),
        )
    }

    @Test
    fun detectsEmptyBufferWhilePlaying() {
        val watchdog = Watchdog(WatchdogConfig(bufferEmptyMs = 3_000, positionStallMs = 60_000))
        var now = 0L
        watchdog.reset(now)
        assertNull(watchdog.observe(facts(0, bufferedMs = 0, firstFrameAtMs = 0), now))
        now = 2_000
        assertNull(watchdog.observe(facts(2_000, bufferedMs = 0, firstFrameAtMs = 0), now))
        now = 3_500
        assertEquals(
            WatchdogReason.BUFFER_EMPTY,
            watchdog.observe(facts(3_500, bufferedMs = 0, firstFrameAtMs = 0), now),
        )
    }

    @Test
    fun pausedPlaybackDoesNotTriggerEmptyBuffer() {
        val watchdog = Watchdog(WatchdogConfig(bufferEmptyMs = 1_000, positionStallMs = 60_000))
        var now = 0L
        watchdog.reset(now)
        repeat(5) {
            now += 2_000
            assertNull(
                watchdog.observe(facts(now, bufferedMs = 0, isPlaying = false, firstFrameAtMs = 0), now),
            )
        }
    }
}
