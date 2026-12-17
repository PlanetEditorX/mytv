package com.mytv.core.epg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EpgMergerTest {
    private val h = 60 * 60 * 1000L
    private val base = 1_765_710_000_000L // 2025-12-14T11:00:00Z = 19:00 +0800

    private fun entry(
        channel: String,
        title: String,
        startHourOffset: Int,
        durationHours: Int,
        description: String? = null,
    ) = EpgEntry(
        channelId = channel,
        title = title,
        startMs = base + startHourOffset * h,
        stopMs = base + (startHourOffset + durationHours) * h,
        description = description,
    )

    @Test
    fun mergesComplementarySourcesAndSorts() {
        val sourceA = listOf(entry("cctv1", "新闻联播", 0, 1), entry("cctv2", "经济半小时", 1, 1))
        val sourceB = listOf(entry("cctv1", "焦点访谈", 1, 1), entry("cctv3", "动物世界", 0, 2))

        val result = EpgMerger.merge(listOf(sourceA, sourceB))
        assertEquals(0, result.dropped)
        assertEquals(4, result.entries.size)
        assertEquals(
            listOf("cctv1" to "新闻联播", "cctv1" to "焦点访谈", "cctv2" to "经济半小时", "cctv3" to "动物世界"),
            result.entries.map { it.channelId to it.title },
        )
    }

    @Test
    fun lowerPriorityOverlapIsDropped() {
        // A 高优先级：19:00-20:00 新闻联播；B：19:00-19:30 新闻联播（重叠丢弃）+ 20:00-21:00 焦点访谈（补位保留）
        val sourceA = listOf(entry("cctv1", "新闻联播", 0, 1))
        val sourceB =
            listOf(
                entry("cctv1", "新闻联播", 0, 1).copy(stopMs = base + h / 2),
                entry("cctv1", "焦点访谈", 1, 1),
            )

        val merged = EpgMerger.merge(listOf(sourceA, sourceB))
        assertEquals(1, merged.dropped)
        assertEquals(listOf("新闻联播", "焦点访谈"), merged.entries.map { it.title })
        assertEquals(h, merged.entries.first().stopMs - merged.entries.first().startMs)
    }

    @Test
    fun exactDuplicateFillsMissingDescriptionFromLowerPrioritySource() {
        val sourceA = listOf(entry("cctv1", "新闻联播", 0, 1))
        val sourceB = listOf(entry("cctv1", "新闻联播", 0, 1, "每日 19:00 播出"), entry("cctv1", "焦点访谈", 1, 1))

        val filled = EpgMerger.merge(listOf(sourceA, sourceB))
        assertEquals(1, filled.dropped)
        assertEquals(listOf("新闻联播", "焦点访谈"), filled.entries.map { it.title })
        assertEquals("每日 19:00 播出", filled.entries.first().description)
    }

    @Test
    fun dedupesWithinSingleSourceAndNormalizesInvalidEntries() {
        val source =
            listOf(
                entry("cctv1", " 新闻联播 ", 0, 1),
                entry("cctv1", "新闻联播", 0, 1),
                EpgEntry("cctv1", "无结束时间", base + 3 * h, base + 3 * h),
                EpgEntry(" ", "频道为空", base, base + h),
                EpgEntry("cctv1", "   ", base + 5 * h, base + 6 * h),
            )

        val merged = EpgMerger.merge(listOf(source))
        assertEquals(3, merged.dropped)
        assertEquals(listOf("新闻联播", "无结束时间"), merged.entries.map { it.title })
        assertEquals("新闻联播", merged.entries.first().title)
        assertEquals(30 * 60 * 1000L, merged.entries[1].stopMs - merged.entries[1].startMs)
    }

    @Test
    fun mergedGuideAnswersCurrentAndNext() {
        val merged =
            EpgMerger.merge(
                listOf(
                    listOf(entry("cctv1", "新闻联播", 0, 1)),
                    listOf(entry("cctv1", "新闻联播", 0, 1), entry("cctv1", "焦点访谈", 1, 1)),
                ),
            )
        val guide = EpgGuide(merged.entries)
        val now = base + 30 * 60 * 1000L
        assertEquals("新闻联播", guide.currentAt("cctv1", now)?.title)
        assertEquals("焦点访谈", guide.nextAt("cctv1", now)?.title)
        assertNull(guide.currentAt("cctv9", now))
    }
}
