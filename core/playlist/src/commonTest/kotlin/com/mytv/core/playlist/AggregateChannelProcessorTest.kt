package com.mytv.core.playlist

import com.mytv.core.model.Channel
import com.mytv.core.model.ChannelId
import com.mytv.core.model.Line
import com.mytv.core.model.LineId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AggregateChannelProcessorTest {
    private val processor = AggregateChannelProcessor()

    private fun channel(
        name: String,
        url: String = "http://example.com/$name.m3u8",
        group: String? = null,
        logo: String? = null,
    ): Channel =
        Channel(
            id = ChannelId(name),
            name = name,
            logoUrl = logo,
            group = group,
            lines = listOf(Line(id = LineId("$name#0"), channelId = ChannelId(name), url = url)),
        )

    private fun source(
        name: String,
        vararg channels: Channel,
    ): AggregateChannelProcessor.SourceChannels = AggregateChannelProcessor.SourceChannels(name, channels.toList())

    @Test
    fun naturalOrderKeySortsNumbersNumerically() {
        val names = listOf("CCTV10", "CCTV2", "CCTV5+", "CCTV6", "CCTV16")
        assertEquals(
            listOf("CCTV2", "CCTV5+", "CCTV6", "CCTV10", "CCTV16"),
            names.sortedBy { processor.naturalOrderKey(it) },
        )
        assertEquals("CCTV0005+", processor.naturalOrderKey("CCTV5+"))
        assertEquals("浙江卫视", processor.naturalOrderKey("浙江卫视"))
    }

    @Test
    fun mergesSameChannelAcrossSourcesAndDedupesUrls() {
        val merged =
            processor.merge(
                listOf(
                    source("A", channel("CCTV-1", url = "http://a/1.m3u8", logo = "logo1")),
                    source(
                        "B",
                        channel("CCTV1 高清", url = "http://a/1.m3u8"),
                        channel("CCTV1", url = "http://b/1.m3u8"),
                    ),
                ),
            )

        assertEquals(1, merged.size)
        val cctv1 = merged.single()
        assertEquals("CCTV1", cctv1.id.value)
        assertEquals("CCTV-1 综合", cctv1.name)
        assertEquals("logo1", cctv1.logoUrl)
        assertEquals(AggregatePresets.GROUP_CCTV, cctv1.group)
        assertEquals(listOf("http://a/1.m3u8", "http://b/1.m3u8"), cctv1.lines.map { it.url })
        assertEquals(listOf("A", "B"), cctv1.lines.map { it.sourceId })
        assertEquals(listOf(0, 1), cctv1.lines.map { it.sourcePriority })
        assertTrue(cctv1.lines.all { it.channelId == cctv1.id })
    }

    @Test
    fun selectedChannelsFilteringSupportsNullAndEmpty() {
        val sources =
            listOf(
                source("A", channel("CCTV1"), channel("CCTV2"), channel("湖南卫视")),
            )

        assertEquals(3, processor.merge(sources, selectedChannels = null).size)
        assertEquals(0, processor.merge(sources, selectedChannels = emptySet()).size)
        assertEquals(
            listOf("CCTV2"),
            processor.merge(sources, selectedChannels = setOf("CCTV2")).map { it.id.value },
        )
        // 未收录的键不会被选中
        assertEquals(0, processor.merge(sources, selectedChannels = setOf("CCTV99")).size)
    }

    @Test
    fun rebuildsFixedGroupsInOrder() {
        val merged =
            processor.merge(
                listOf(
                    source(
                        "A",
                        channel("CHC电影"),
                        channel("湖南卫视"),
                        channel("CCTV1"),
                        channel("CCTV17"),
                    ),
                ),
            )

        assertEquals(
            listOf(AggregatePresets.GROUP_CCTV, AggregatePresets.GROUP_SATELLITE, AggregatePresets.GROUP_OTHER),
            merged.map { it.group }.distinct(),
        )
        assertEquals(
            listOf("CCTV1", "CCTV17"),
            merged.filter { it.group == AggregatePresets.GROUP_CCTV }.map { it.id.value },
        )
        assertEquals("CHC电影", merged.last().id.value)
    }

    @Test
    fun presetOrderWinsWithinGroupThenNaturalOrder() {
        val merged =
            processor.merge(
                listOf(source("A", channel("湖南卫视"), channel("浙江卫视"), channel("澳门卫视"))),
                presetOrder = listOf("浙江卫视", "湖南卫视"),
            )

        assertEquals(
            listOf("浙江卫视", "湖南卫视", "澳门卫视"),
            merged.map { it.id.value },
        )
    }

    @Test
    fun dropsBlankNamesAndChannelsWithoutLines() {
        val withoutLines = Channel(id = ChannelId("empty"), name = "空频道")
        val merged =
            processor.merge(
                listOf(
                    source(
                        "A",
                        channel("  "),
                        channel("CCTV1"),
                        withoutLines,
                    ),
                ),
            )

        assertEquals(listOf("CCTV1"), merged.map { it.id.value })
    }

    @Test
    fun merges4kVariantIntoBaseChannelWithBestQualityFirst() {
        val merged =
            processor.merge(
                listOf(
                    source("A", channel("湖南卫视", url = "http://a/sd.m3u8")),
                    source("B", channel("湖南卫视4K", url = "http://b/4k.m3u8")),
                ),
            )

        val hunan = merged.single()
        assertEquals("湖南卫视", hunan.id.value)
        assertEquals("湖南卫视", hunan.name)
        assertEquals(listOf("http://b/4k.m3u8", "http://a/sd.m3u8"), hunan.lines.map { it.url })
        assertEquals(3840, hunan.lines.first().resolution?.width)
        assertEquals(null, hunan.lines.last().resolution)
    }

    @Test
    fun displayNamesAreUnifiedForKnownChannels() {
        val merged =
            processor.merge(
                listOf(
                    source("A", channel("CCTV 1"), channel("CCTV13")),
                ),
            )

        assertEquals(
            listOf("CCTV-1 综合", "CCTV-13 新闻"),
            merged.map { it.name },
        )
    }

    @Test
    fun keepsDebugGroupWhenMerging() {
        val merged =
            processor.merge(
                listOf(
                    source("A", channel("CCTV1")),
                    source("demo", channel("测试台", group = "调试")),
                ),
            )

        assertEquals("调试", merged.first { it.id.value == "测试台" }.group)
    }

    @Test
    fun aliasCatalogParsesAndFallsBackOnBadJson() {
        val parsed =
            ChannelAliasCatalog.parse(
                """
                {"__suffix": ["-高清", "-HD"], "CCTV1": ["CCTV-1", "一套"]}
                """.trimIndent(),
            )
        assertEquals(listOf("-高清", "-HD"), parsed["__suffix"])
        assertEquals("CCTV1", ChannelAliasCatalog.normalizer(parsed).normalize("一套"))
        assertTrue(ChannelAliasCatalog.parse("not json").isEmpty())
        assertTrue(ChannelAliasCatalog.parse("[]").isEmpty())
    }
}
