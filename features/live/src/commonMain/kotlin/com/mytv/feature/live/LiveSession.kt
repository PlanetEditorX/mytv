package com.mytv.feature.live

import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.live.LineSupervisor
import com.mytv.core.live.SupervisorDecision
import com.mytv.core.live.SupervisorEvents
import com.mytv.core.live.SupervisorOutput
import com.mytv.core.live.SupervisorPhase
import com.mytv.core.model.Channel
import com.mytv.core.model.PlaybackFacts

data class LiveChannelSummary(
    val id: String,
    val name: String,
    val group: String?,
    val lineCount: Int,
)

data class LiveUiState(
    val channels: List<LiveChannelSummary> = emptyList(),
    val selectedChannelId: String? = null,
    val selectedChannelName: String? = null,
    val lineIndex: Int = 0,
    val lineTotal: Int = 0,
    val phase: SupervisorPhase = SupervisorPhase.IDLE,
    val overlayVisible: Boolean = false,
    val errorCode: String? = null,
    val attempt: Int = 0,
    val positionMs: Long = 0,
    val bufferedMs: Long = 0,
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
)

/**
 * 直播会话：把频道列表、线路监督器与 UI 状态粘在一起。
 * 不做 IO、不依赖 Android，平台层只负责按 SupervisorDecision 操作播放器。
 */
class LiveSession(
    private val supervisor: LineSupervisor = LineSupervisor(),
    private val log: DiagnosticsLog = DiagnosticsLog(),
) {
    private var channels: List<Channel> = emptyList()
    private var currentChannel: Channel? = null
    private var uiState: LiveUiState = LiveUiState()
    private var changeListener: (() -> Unit)? = null

    fun setChangeListener(listener: (() -> Unit)?) {
        changeListener = listener
    }

    private fun notifyChanged() {
        changeListener?.invoke()
    }

    val state: LiveUiState
        get() = uiState

    val events: (sinceSeq: Long, limit: Int) -> List<com.mytv.core.protocol.EventDto> =
        { sinceSeq, limit -> log.recent(sinceSeq, limit) }

    val currentLineUrl: String?
        get() {
            val channel = currentChannel ?: return null
            val lineId = supervisor.currentLine ?: return null
            return channel.lines.firstOrNull { it.id == lineId }?.url
        }

    fun load(channels: List<Channel>) {
        this.channels = channels
        currentChannel = null
        uiState =
            LiveUiState(
                channels = channels.map { LiveChannelSummary(it.id.value, it.name, it.group, it.lines.size) },
            )
        notifyChanged()
    }

    fun selectChannel(
        channelId: String,
        nowMs: Long,
    ): SupervisorOutput {
        val channel = channels.firstOrNull { it.id.value == channelId }
        if (channel == null) {
            return SupervisorOutput(SupervisorPhase.IDLE, SupervisorDecision.None)
        }
        currentChannel = channel
        val output = supervisor.start(channel, nowMs)
        apply(channel, output, nowMs)
        return output
    }

    fun switchLine(
        lineId: String,
        nowMs: Long,
    ): SupervisorOutput {
        val channel = currentChannel ?: return SupervisorOutput(SupervisorPhase.IDLE, SupervisorDecision.None)
        val target = channel.lines.firstOrNull { it.id.value == lineId }
        if (target == null) {
            return SupervisorOutput(supervisor.phase, SupervisorDecision.None)
        }
        val output = supervisor.switchTo(target.id, nowMs)
        apply(channel, output, nowMs)
        return output
    }

    fun onFacts(
        facts: PlaybackFacts,
        nowMs: Long,
        online: Boolean = true,
    ): SupervisorOutput {
        uiState =
            uiState.copy(
                positionMs = facts.positionMs,
                bufferedMs = facts.bufferedMs,
                videoWidth = facts.width,
                videoHeight = facts.height,
            )
        val output = supervisor.onFacts(facts, nowMs, online)
        currentChannel?.let { apply(it, output, nowMs) }
        return output
    }

    fun onNetworkRestored(nowMs: Long): SupervisorOutput {
        val output = supervisor.onNetworkRestored(nowMs)
        currentChannel?.let { apply(it, output, nowMs) }
        return output
    }

    fun retry(nowMs: Long): SupervisorOutput {
        val output = supervisor.retry(nowMs)
        currentChannel?.let { apply(it, output, nowMs) }
        return output
    }

    private fun apply(
        channel: Channel,
        output: SupervisorOutput,
        nowMs: Long,
    ) {
        val previousPhase = uiState.phase
        val lineId = supervisor.currentLine
        val index = channel.lines.indexOfFirst { it.id == lineId }
        val attempt =
            when (val decision = output.decision) {
                is SupervisorDecision.Play -> decision.attempt
                else -> uiState.attempt
            }
        uiState =
            uiState.copy(
                selectedChannelId = channel.id.value,
                selectedChannelName = channel.name,
                lineIndex = if (index < 0) 0 else index + 1,
                lineTotal = channel.lines.size,
                phase = output.phase,
                overlayVisible = output.phase != SupervisorPhase.STABLE,
                errorCode = output.errorCode,
                attempt = attempt,
            )
        SupervisorEvents.emit(
            log = log,
            output = output,
            ts = nowMs,
            channelId = channel.id.value,
            lineId = lineId?.value,
            previousPhase = previousPhase,
        )
        notifyChanged()
    }
}
