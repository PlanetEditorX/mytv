package com.mytv.core.live

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VodStallDetectorTest {
    @Test
    fun advancedPositionIsNotStall() {
        val detector = VodStallDetector(stallMs = 8_000)
        var now = 0L
        detector.reset(now)
        repeat(6) {
            now += 3_000
            assertFalse(detector.observe(positionMs = now, isPlaying = true, nowMs = now))
        }
    }

    @Test
    fun frozenPositionTriggersStallAfterThreshold() {
        val detector = VodStallDetector(stallMs = 8_000)
        var now = 0L
        detector.reset(now)
        detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now)

        now = 5_000
        assertFalse(detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now))

        now = 8_500
        assertTrue(detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now))
    }

    @Test
    fun pausedPlaybackNeverStalls() {
        val detector = VodStallDetector(stallMs = 1_000)
        var now = 0L
        detector.reset(now)
        repeat(5) {
            now += 5_000
            assertFalse(detector.observe(positionMs = 500, isPlaying = false, nowMs = now))
        }
    }

    @Test
    fun resumingAfterPauseRestartsWindow() {
        val detector = VodStallDetector(stallMs = 8_000)
        var now = 0L
        detector.reset(now)
        detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now)

        now = 6_000
        assertFalse(detector.observe(positionMs = 1_000, isPlaying = false, nowMs = now))

        now = 7_000
        assertFalse(detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now))

        now = 14_000
        assertFalse(detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now))

        now = 15_500
        assertTrue(detector.observe(positionMs = 1_000, isPlaying = true, nowMs = now))
    }
}
