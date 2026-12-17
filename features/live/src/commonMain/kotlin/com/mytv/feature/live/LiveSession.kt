package com.mytv.feature.live

import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.live.LineSupervisor
import com.mytv.core.live.SupervisorDecision
import com.mytv.core.live.SupervisorEvents
import com.mytv.core.live.SupervisorOutput
import com.mytv.core.live.SupervisorPhase
import com.mytv.core.model.Channel
import com.mytv.core.model.PlaybackFacts
import com.mytv.core.protocol.EventLevel

data class LiveChannelSummary(
    val id: String,
    val name: String,
    val group: String?,
    val lineCount: Int,
)

data class LiveUiState(
    val channels: List<LiveChannelSummary> = emptyList(),
    val showingAllChannels: Boolean = false,
    val totalChannelCount: Int = 0,
    val selectedChannelId: String? = null,
    val selectedChannelName: String? = null,
    val lineId: String? = null,
    val lineIndex: Int = 0,
    val lineTotal: Int = 0,
    val lineUrl: String? = null,
    val lineIds: List<String> = emptyList(),
    val phase: SupervisorPhase = SupervisorPhase.IDLE,
    val overlayVisible: Boolean = false,
    val errorCode: String? = null,
    val attempt: Int = 0,
    val autoHops: Int = 0,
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
    private var autoHops: Int = 0
    private val failedCycle: MutableSet<String> = mutableSetOf()
    private var stableSinceMs: Long? = null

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

    val currentLineId: String?
        get() = supervisor.currentLine?.value

    /** 平台层播放次数触顶时的可观测事件；不改变监督器状态。 */
    fun notePlayRateLimited(
        plays: Int,
        limit: Int,
        retryAtMs: Long,
    ) {
        log.emit(
            level = EventLevel.WARN,
            module = "live",
            event = "live.rate_limit",
            channelId = currentChannel?.id?.value,
            cause = "play_rate_limit",
            data =
                mapOf(
                    "plays" to plays.toString(),
                    "limit" to limit.toString(),
                    "retryAtMs" to retryAtMs.toString(),
                ),
        )
    }

    fun load(
        channels: List<Channel>,
        showingAllChannels: Boolean = uiState.showingAllChannels,
        totalChannelCount: Int = channels.size,
    ) {
        this.channels = channels
        currentChannel = null
        resetFailover()
        uiState =
            LiveUiState(
                channels = channels.map { LiveChannelSummary(it.id.value, it.name, it.group, it.lines.size) },
                showingAllChannels = showingAllChannels,
                totalChannelCount = totalChannelCount,
            )
        notifyChanged()
    }

    /**
     * 只更新频道范围（全部频道 ↔ 默认央视/卫视），保留当前播放/选中状态。
     * 用于本地切换范围，不重新联网也不打断正在播放的频道。
     */
    fun updateChannelScope(
        channels: List<Channel>,
        showingAllChannels: Boolean,
        totalChannelCount: Int,
    ) {
        this.channels = channels
        uiState =
            uiState.copy(
                channels = channels.map { LiveChannelSummary(it.id.value, it.name, it.group, it.lines.size) },
                showingAllChannels = showingAllChannels,
                totalChannelCount = totalChannelCount,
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
        resetFailover()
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
        resetFailover()
        val output = supervisor.switchTo(target.id, nowMs)
        apply(channel, output, nowMs)
        return output
    }

    /** 当前频道是否还能自动跳到下一个频道（次数上限内）。 */
    fun canAutoAdvance(): Boolean = autoHops < MAX_AUTO_CHANNEL_HOPS

    /**
     * 下一个候选频道：按频道列表顺序循环查找，跳过本轮已经失败过的频道。
     * 单频道列表或本轮全部试过时返回 null。
     */
    fun nextChannelId(): String? {
        val current = currentChannel
        val start = channels.indexOfFirst { it.id == current?.id }
        if (current == null || start < 0 || channels.size <= 1) {
            return null
        }
        return (1 until channels.size)
            .map { channels[(start + it) % channels.size] }
            .firstOrNull { it.id.value !in failedCycle }
            ?.id
            ?.value
    }

    /**
     * 播放级失败后的自动跳台：当前频道无可用线路 / 连续失败降级时，跳到下一个频道。
     * 达到次数上限或没有候选频道返回 null，由调用方回退到原频道退避重试。
     */
    fun autoAdvance(
        nowMs: Long,
        reason: String?,
    ): SupervisorOutput? {
        val current = currentChannel
        val next = nextChannelId()?.let { id -> channels.firstOrNull { it.id.value == id } }
        if (!canAutoAdvance() || current == null || next == null) {
            return null
        }
        failedCycle += current.id.value
        autoHops += 1
        stableSinceMs = null
        currentChannel = next
        log.emit(
            level = EventLevel.WARN,
            module = "live",
            event = "live.channel.auto_next",
            channelId = next.id.value,
            cause = reason,
            data =
                mapOf(
                    "from" to current.id.value,
                    "hops" to autoHops.toString(),
                    "limit" to MAX_AUTO_CHANNEL_HOPS.toString(),
                ),
        )
        val output = supervisor.start(next, nowMs)
        apply(next, output, nowMs)
        return output
    }

    private fun resetFailover() {
        autoHops = 0
        failedCycle.clear()
        stableSinceMs = null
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
        if (output.phase == SupervisorPhase.STABLE) {
            val since = stableSinceMs
            if (since != null && nowMs - since >= STABLE_RESET_MS) {
                autoHops = 0
                failedCycle.clear()
                uiState = uiState.copy(autoHops = autoHops)
            }
        }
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
        if (output.phase == SupervisorPhase.STABLE) {
            if (previousPhase != SupervisorPhase.STABLE) {
                stableSinceMs = nowMs
            }
        } else {
            stableSinceMs = null
        }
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
                lineId = lineId?.value,
                lineIndex = if (index < 0) 0 else index + 1,
                lineTotal = channel.lines.size,
                lineUrl = channel.lines.firstOrNull { it.id == lineId }?.url,
                lineIds = channel.lines.map { it.id.value },
                phase = output.phase,
                overlayVisible = output.phase != SupervisorPhase.STABLE,
                errorCode = output.errorCode,
                attempt = attempt,
                autoHops = autoHops,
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

    companion object {
        /** 单轮自动跳台上限：未稳定播放时最多连续跳这么多个频道，防止重试风暴。 */
        const val MAX_AUTO_CHANNEL_HOPS: Int = 3

        /** 稳定播放达到该时长才重置跳台预算（短暂出画后报错不算恢复）。 */
        const val STABLE_RESET_MS: Long = 10_000L
    }
}
