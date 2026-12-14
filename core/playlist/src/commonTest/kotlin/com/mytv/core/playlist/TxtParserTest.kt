package com.mytv.core.playlist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TxtParserTest {
    private val sample =
        """
        央视频道,#genre#
        CCTV-1,http://example.com/cctv1.m3u8
        CCTV-1,http://backup.example.com/cctv1.m3u8
        CCTV-2,http://example.com/cctv2.m3u8

        卫视频道,#genre#
        湖南卫视,rtmp://example.com/hunan
        无效行没有逗号
        坏地址,not-a-url
        """.trimIndent()

    @Test
    fun detectsTxt() {
        assertTrue(TxtParser.looksLikeTxt(sample))
    }

    @Test
    fun parsesGroupsAndMergesLines() {
        val channels = TxtParser.parse(sample)
        assertEquals(3, channels.size)

        val cctv1 = channels.first { it.name == "CCTV-1" }
        assertEquals("央视频道", cctv1.group)
        assertEquals(2, cctv1.lines.size)

        val hunan = channels.first { it.name == "湖南卫视" }
        assertEquals("卫视频道", hunan.group)
        assertEquals(1, hunan.lines.size)
    }

    @Test
    fun dropsMalformedRows() {
        val channels = TxtParser.parse(sample)
        assertTrue(channels.none { it.name == "坏地址" })
        assertTrue(channels.none { it.name == "无效行没有逗号" })
    }

    @Test
    fun playlistParserPicksTxtForNonM3u() {
        val channels = PlaylistParser.parse(sample)
        assertEquals(3, channels.size)
    }

    @Test
    fun playlistParserPicksM3uWhenExtm3u() {
        val text =
            """
            #EXTM3U
            #EXTINF:-1,频道A
            http://a/1.m3u8
            """.trimIndent()
        val channels = PlaylistParser.parse(text)
        assertEquals(1, channels.size)
        assertEquals("频道A", channels.first().name)
    }
}
