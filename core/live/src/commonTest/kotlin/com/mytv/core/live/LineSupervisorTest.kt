package com.mytv.core.live

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.PlaybackFacts
import com.mytv.core.model.Resolution
import com.mytv.core.protocol.ErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineSupervisorTest {
    private val channel =
        Channel(
            id = ChannelId("cctv1"),
            name = "CCTV-1",
            lines =
                listOf(
                    line("a", Resolution(1920, 1080), priority = 9),
                    line("b", Resolution(1280, 720), priority = 5),
                    line("c", Resolution(640, 480), priority = 1),
                ),
        )

    private fun line(
        id: String,
        resolution: Resolution?,
        priority: Int,
    ): Line =
        Line(
            id = LineId(id),
            channelId = ChannelId("cctv1"),
            url = "http://example.com/$id.m3u8",
            sourcePriority = priority,
            resolution = resolution,
        )

    private fun facts(
        positionMs: Long,
        bufferedMs: Long = 10_000,
        firstFrameAtMs: Long? = 0,
        isPlaying: Boolean = true,
        lastError: String? = null,
    ): PlaybackFacts =
        PlaybackFacts(
            positionMs = positionMs,
            bufferedMs = bufferedMs,
            isPlaying = isPlaying,
            firstFrameAtMs = firstFrameAtMs,
            lastError = lastError,
        )

    private fun supervisor(): LineSupervisor =
        LineSupervisor(
            watchdogConfig = WatchdogConfig(positionStallMs = 8_000, noFirstFrameMs = 10_000),
        )

    @Test
    fun startPicksHighestScoringLine() {
        val supervisor = supervisor()
        val output = supervisor.start(channel, nowMs = 0)
        assertEquals(SupervisorPhase.PROBING, output.phase)
        val decision = assertIs<SupervisorDecision.Play>(output.decision)
        assertEquals(LineId("a"), decision.lineId)
        assertEquals(1, decision.attempt)
    }

    @Test
    fun firstFrameMovesToStable() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        val output = supervisor.onFacts(facts(positionMs = 1_500), nowMs = 2_000)
        assertEquals(SupervisorPhase.STABLE, output.phase)
        assertEquals(SupervisorDecision.None, output.decision)
        assertEquals(1, supervisor.statsOf(LineId("a")).successCount)
    }

    @Test
    fun positionStallSwitchesToNextBestLine() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 1_000)

        var now = 1_000L
        var output = supervisor.onFacts(facts(positionMs = 1_000), nowMs = now)
        while (output.reason == null && now < 12_000) {
            now += 1_000
            output = supervisor.onFacts(facts(positionMs = 1_000), nowMs = now)
        }

        assertEquals(WatchdogReason.POSITION_STALLED, output.reason)
        assertEquals(SupervisorPhase.SWITCHING, output.phase)
        val decision = assertIs<SupervisorDecision.Play>(output.decision)
        assertEquals(LineId("b"), decision.lineId)
        assertEquals(2, decision.attempt)
    }

    @Test
    fun rollbackToPreviousGoodLineWhenNewLineFailsQuickly() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 1_000)

        val stalled = supervisor.onFacts(facts(positionMs = 1_000), nowMs = 10_000)
        assertEquals(LineId("b"), assertIs<SupervisorDecision.Play>(stalled.decision).lineId)

        val onB = supervisor.onFacts(facts(positionMs = 0, lastError = "decoder failed"), nowMs = 11_000)
        assertEquals(WatchdogReason.PLAYER_ERROR, onB.reason)
        assertEquals(SupervisorPhase.RECOVERING, onB.phase)
        assertEquals(LineId("a"), assertIs<SupervisorDecision.Play>(onB.decision).lineId)
    }

    @Test
    fun repeatedlyFailingLineGetsBlacklisted() {
        val single =
            Channel(
                id = ChannelId("solo"),
                name = "Solo",
                lines = listOf(line("only", Resolution(1920, 1080), priority = 1)),
            )
        val supervisor =
            LineSupervisor(
                config = SupervisorConfig(blacklistThreshold = 2, maxConsecutiveFailures = 99),
                watchdogConfig = WatchdogConfig(),
            )
        supervisor.start(single, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 1_000)
        assertTrue(!supervisor.statsOf(LineId("only")).isBlacklisted(1_000))

        supervisor.onNetworkRestored(nowMs = 2_000)
        supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 3_000)

        assertTrue(supervisor.statsOf(LineId("only")).isBlacklisted(3_000))
        assertEquals(2, supervisor.statsOf(LineId("only")).failureCount)
    }

    @Test
    fun retryProbesBlacklistedSoloLine() {
        val single =
            Channel(
                id = ChannelId("solo"),
                name = "Solo",
                lines = listOf(line("only", Resolution(1920, 1080), priority = 1)),
            )
        val supervisor =
            LineSupervisor(
                config = SupervisorConfig(blacklistThreshold = 1, maxConsecutiveFailures = 99),
                watchdogConfig = WatchdogConfig(),
            )
        supervisor.start(single, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 500)
        assertTrue(supervisor.statsOf(LineId("only")).isBlacklisted(500))

        val output = supervisor.retry(nowMs = 10_000)
        assertTrue(output.decision is SupervisorDecision.Play)
        assertEquals(SupervisorPhase.PROBING, output.phase)
    }

    @Test
    fun showsErrorWhenAllLinesBlacklisted() {
        val single =
            Channel(
                id = ChannelId("solo"),
                name = "Solo",
                lines = listOf(line("only", Resolution(1920, 1080), priority = 1)),
            )
        val supervisor =
            LineSupervisor(
                config = SupervisorConfig(blacklistThreshold = 1, maxConsecutiveFailures = 99),
                watchdogConfig = WatchdogConfig(positionStallMs = 8_000),
            )
        supervisor.start(single, nowMs = 0)
        val output = supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 500)

        assertEquals(SupervisorPhase.RECOVERING, output.phase)
        assertEquals(SupervisorDecision.ShowError, output.decision)
        assertEquals(ErrorCodes.NO_LINE_AVAILABLE, output.errorCode)
        assertTrue((output.retryAtMs ?: 0) > 500)
    }

    @Test
    fun degradesToReloadAfterRepeatedFailures() {
        val supervisor =
            LineSupervisor(
                config = SupervisorConfig(maxConsecutiveFailures = 2),
                watchdogConfig = WatchdogConfig(),
            )
        supervisor.start(channel, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 1_000)
        supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 2_000)
        val output = supervisor.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 3_000)

        assertEquals(SupervisorPhase.DEGRADED, output.phase)
        assertEquals(SupervisorDecision.Reload, output.decision)
        assertTrue((output.retryAtMs ?: 0) > 3_000)
    }

    @Test
    fun networkLossTriggersSwitch() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 1_000)
        val output = supervisor.onFacts(facts(positionMs = 1_000), nowMs = 2_000, networkOnline = false)

        assertEquals(WatchdogReason.NETWORK_LOST, output.reason)
        assertEquals(SupervisorPhase.SWITCHING, output.phase)
    }

    @Test
    fun networkRestoreReprobesCurrentLine() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 1_000)
        supervisor.onFacts(facts(positionMs = 1_000), nowMs = 2_000, networkOnline = false)

        val restored = supervisor.onNetworkRestored(nowMs = 60_000)
        assertEquals(SupervisorPhase.PROBING, restored.phase)
        assertIs<SupervisorDecision.Play>(restored.decision)
    }

    @Test
    fun manualSwitchToRequestedLine() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        val output = supervisor.switchTo(LineId("c"), nowMs = 5_000)

        assertEquals(SupervisorPhase.SWITCHING, output.phase)
        assertEquals(LineId("c"), assertIs<SupervisorDecision.Play>(output.decision).lineId)
        assertEquals(LineId("c"), supervisor.currentLine)
    }

    @Test
    fun manualSwitchToUnknownLineIsRejected() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        val output = supervisor.switchTo(LineId("nope"), nowMs = 5_000)
        assertEquals(SupervisorDecision.None, output.decision)
        assertEquals(ErrorCodes.NO_LINE_AVAILABLE, output.errorCode)
    }

    @Test
    fun resetClearsState() {
        val supervisor = supervisor()
        supervisor.start(channel, nowMs = 0)
        supervisor.reset(nowMs = 10)
        assertEquals(SupervisorPhase.IDLE, supervisor.phase)
        assertNull(supervisor.currentLine)
    }
}
