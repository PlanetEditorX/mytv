package com.mytv.feature.live

import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.live.LineSupervisor
import com.mytv.core.live.SupervisorConfig
import com.mytv.core.live.SupervisorDecision
import com.mytv.core.live.SupervisorPhase
import com.mytv.core.live.WatchdogConfig
import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import com.mytv.core.model.PlaybackFacts
import com.mytv.core.model.Resolution
import com.mytv.core.protocol.ErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSessionTest {
    private val channels =
        listOf(
            channel("cctv1", "CCTV-1", listOf("hd", "sd")),
            channel("cctv2", "CCTV-2", listOf("only")),
        )

    private fun channel(
        id: String,
        name: String,
        lineIds: List<String>,
    ): Channel =
        Channel(
            id = ChannelId(id),
            name = name,
            group = "央视频道",
            lines =
                lineIds.mapIndexed { index, lineId ->
                    Line(
                        id = LineId(lineId),
                        channelId = ChannelId(id),
                        url = "http://example.com/$id/$lineId.m3u8",
                        sourcePriority = lineIds.size - index,
                        resolution = if (index == 0) Resolution(1920, 1080) else Resolution(640, 480),
                    )
                },
        )

    private fun facts(
        positionMs: Long,
        bufferedMs: Long = 10_000,
        firstFrameAtMs: Long? = 0,
        lastError: String? = null,
    ): PlaybackFacts =
        PlaybackFacts(
            positionMs = positionMs,
            bufferedMs = bufferedMs,
            isPlaying = true,
            firstFrameAtMs = firstFrameAtMs,
            lastError = lastError,
        )

    private fun session(): LiveSession =
        LiveSession(LineSupervisor(watchdogConfig = WatchdogConfig(positionStallMs = 8_000)))

    @Test
    fun loadPopulatesChannelSummaries() {
        val session = session()
        session.load(channels)
        assertEquals(2, session.state.channels.size)
        assertEquals("CCTV-1", session.state.channels.first().name)
        assertEquals(2, session.state.channels.first().lineCount)
        assertEquals(SupervisorPhase.IDLE, session.state.phase)
    }

    @Test
    fun selectChannelStartsPlaybackAndShowsOverlay() {
        val session = session()
        session.load(channels)
        val output = session.selectChannel("cctv1", nowMs = 1_000)

        val decision = assertIs<SupervisorDecision.Play>(output.decision)
        assertEquals("hd", decision.lineId.value)
        assertEquals(SupervisorPhase.PROBING, output.phase)
        assertEquals("cctv1", session.state.selectedChannelId)
        assertEquals("CCTV-1", session.state.selectedChannelName)
        assertEquals(1, session.state.lineIndex)
        assertEquals(2, session.state.lineTotal)
        assertTrue(session.state.overlayVisible)
        assertEquals("http://example.com/cctv1/hd.m3u8", session.currentLineUrl)
    }

    @Test
    fun firstFrameHidesOverlayAndMarksStable() {
        val session = session()
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 0)
        val output = session.onFacts(facts(positionMs = 1_200), nowMs = 1_500)

        assertEquals(SupervisorPhase.STABLE, output.phase)
        assertFalse(session.state.overlayVisible)
        assertEquals(SupervisorPhase.STABLE, session.state.phase)
    }

    @Test
    fun stallSwitchesLineAndUpdatesLineIndex() {
        val session = session()
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 0)
        session.onFacts(facts(positionMs = 1_000), nowMs = 1_000)
        val output = session.onFacts(facts(positionMs = 1_000), nowMs = 10_000)

        val decision = assertIs<SupervisorDecision.Play>(output.decision)
        assertEquals("sd", decision.lineId.value)
        assertEquals(2, session.state.lineIndex)
        assertEquals(SupervisorPhase.SWITCHING, session.state.phase)
        assertTrue(session.state.overlayVisible)
    }

    @Test
    fun unknownChannelIsIgnored() {
        val session = session()
        session.load(channels)
        val output = session.selectChannel("missing", nowMs = 0)
        assertEquals(SupervisorDecision.None, output.decision)
        assertNull(session.state.selectedChannelId)
    }

    @Test
    fun allLinesFailingSurfacesErrorCode() {
        val session =
            LiveSession(
                LineSupervisor(
                    config = com.mytv.core.live.SupervisorConfig(blacklistThreshold = 1),
                    watchdogConfig = WatchdogConfig(),
                ),
            )
        session.load(listOf(channel("solo", "Solo", listOf("only"))))
        session.selectChannel("solo", nowMs = 0)
        val output = session.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 1_000)

        assertEquals(ErrorCodes.NO_LINE_AVAILABLE, output.errorCode)
        assertEquals(ErrorCodes.NO_LINE_AVAILABLE, session.state.errorCode)
        assertTrue(session.state.overlayVisible)
    }

    @Test
    fun switchLineToKnownLine() {
        val session = session()
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 0)
        val output = session.switchLine("sd", nowMs = 2_000)
        assertEquals("sd", assertIs<SupervisorDecision.Play>(output.decision).lineId.value)
        assertEquals(2, session.state.lineIndex)
    }

    @Test
    fun selectChannelEmitsChannelSelectEvent() {
        val log = DiagnosticsLog(clock = { 1_000 })
        val session = LiveSession(LineSupervisor(), log)
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 1_000)

        val events = session.events(0, 50).map { it.event }
        assertTrue(events.contains("live.channel.select"), "events=$events")
        assertTrue(events.contains("live.supervisor.transition"))
    }

    @Test
    fun firstFrameEmitsFirstframeEvent() {
        val log = DiagnosticsLog(clock = { 500 })
        val session = LiveSession(LineSupervisor(), log)
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 0)
        session.onFacts(facts(positionMs = 900), nowMs = 500)

        val events = session.events(0, 50).map { it.event }
        assertTrue(events.contains("live.firstframe"), "events=$events")
    }

    @Test
    fun stallEmitsWatchdogAndSwitchEvents() {
        val log = DiagnosticsLog(clock = { 10_000 })
        val session = LiveSession(LineSupervisor(watchdogConfig = WatchdogConfig(positionStallMs = 8_000)), log)
        session.load(channels)
        session.selectChannel("cctv1", nowMs = 0)
        session.onFacts(facts(positionMs = 1_000), nowMs = 1_000)
        session.onFacts(facts(positionMs = 1_000), nowMs = 10_000)

        val events = session.events(0, 50).map { it.event }
        assertTrue(events.contains("live.watchdog.trigger"), "events=$events")
        assertTrue(events.contains("live.line.switch.begin"), "events=$events")
        val watchdog = session.events(0, 50).first { it.event == "live.watchdog.trigger" }
        assertEquals("position_stalled", watchdog.cause)
    }

    @Test
    fun errorEmitsLiveErrorWithCode() {
        val log = DiagnosticsLog(clock = { 2_000 })
        val session =
            LiveSession(
                LineSupervisor(
                    config = SupervisorConfig(blacklistThreshold = 1),
                    watchdogConfig = WatchdogConfig(),
                ),
                log,
            )
        session.load(listOf(channel("solo", "Solo", listOf("only"))))
        session.selectChannel("solo", nowMs = 0)
        session.onFacts(facts(positionMs = 0, lastError = "boom"), nowMs = 2_000)

        val error = session.events(0, 50).firstOrNull { it.event == "live.error" }
        assertTrue(error != null)
        assertEquals(ErrorCodes.NO_LINE_AVAILABLE, error.errorCode)
    }
}
