package com.mytv.tv.source

import android.content.SharedPreferences
import com.mytv.core.model.Channel

/**
 * 频道展示范围：默认只显示央视/卫视（+ 调试），可切换为全部频道。
 * 记住最近一次拉取的完整频道集合，切换时本地重算，不重新联网。
 */
class ChannelScope(
    private val prefs: SharedPreferences,
) {
    private var lastAll: List<Channel> = emptyList()

    /** 是否展示全部频道（默认 false：仅央视/卫视 + 调试）。持久化。 */
    fun isShowingAll(): Boolean = prefs.getBoolean(KEY_SHOW_ALL, false)

    fun setShowingAll(value: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_ALL, value).apply()
    }

    /** 最近一次完整拉取中的频道总数（含默认不展示的分组）。 */
    val allChannelCount: Int
        get() = lastAll.size

    /** 记住完整集合，并按当前范围返回可见列表。 */
    fun remember(all: List<Channel>): List<Channel> {
        lastAll = all
        return scoped()
    }

    /** 按当前范围重算可见频道列表。 */
    fun scopedChannels(): List<Channel> = scoped()

    /** 切换“全部频道 / 仅央视卫视”，返回新的可见列表。 */
    fun toggleShowAll(): List<Channel> {
        setShowingAll(!isShowingAll())
        return scoped()
    }

    /** 显式设置范围（AI 指令），返回重算后的可见列表。 */
    fun applyShowingAll(value: Boolean): List<Channel> {
        setShowingAll(value)
        return scoped()
    }

    private fun scoped(): List<Channel> {
        val selected =
            if (isShowingAll()) {
                lastAll
            } else {
                lastAll.filter { it.group in DEFAULT_GROUPS } + lastAll.filter { it.group == DEBUG_GROUP }
            }
        return selected.filterNot { isUltraHd(it.name) } + selected.filter { isUltraHd(it.name) }
    }

    /** 4K/2160 频道排到最后：部分 TV 盒子解码不了 HEVC 4K，避免默认第一个就报错。 */
    private fun isUltraHd(name: String): Boolean = name.contains("4K", ignoreCase = true) || name.contains("2160")

    companion object {
        private const val KEY_SHOW_ALL = "showAllChannels"

        // 内置快照分组为「央视频道/卫视频道」，多源聚合后重建成「央视/卫视」，两套命名都要认。
        private val DEFAULT_GROUPS = setOf("央视频道", "卫视频道", "央视", "卫视")
        private const val DEBUG_GROUP = "调试"
    }
}
