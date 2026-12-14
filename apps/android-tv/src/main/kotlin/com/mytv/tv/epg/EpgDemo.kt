package com.mytv.tv.epg

import com.mytv.core.epg.EpgEntry
import com.mytv.core.epg.EpgGuide
import com.mytv.feature.live.LiveChannelSummary

/**
 * 演示用 EPG：真实 EPG 源在 P2 接入（XMLTV URL），这里按当前时间生成
 * 「正在播出 / 下一档」两条节目，保证 UI 有内容可展示且时间永远有效。
 */
object EpgDemo {
    private const val HALF_HOUR_MS = 30 * 60 * 1000L
    private const val TWO_HOURS_MS = 2 * 60 * 60 * 1000L

    fun build(
        channels: List<LiveChannelSummary>,
        nowMs: Long,
    ): EpgGuide {
        val entries =
            channels.flatMap { channel ->
                listOf(
                    EpgEntry(
                        channelId = channel.id,
                        title = "正在播出 · ${channel.name}",
                        startMs = nowMs - HALF_HOUR_MS,
                        stopMs = nowMs + HALF_HOUR_MS,
                    ),
                    EpgEntry(
                        channelId = channel.id,
                        title = "${channel.name} · 下一档",
                        startMs = nowMs + HALF_HOUR_MS,
                        stopMs = nowMs + TWO_HOURS_MS,
                    ),
                )
            }
        return EpgGuide(entries)
    }
}
