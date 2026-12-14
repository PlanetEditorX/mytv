package com.mytv.core.playlist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class M3uParserTest {
    private val sample =
        """
        #EXTM3U
        #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV-1" tvg-logo="https://logo/1.png" group-title="央视频道",CCTV-1 综合
        http://example.com/cctv1.m3u8
        #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV-1" group-title="央视频道",CCTV-1 备用
        http://backup.example.com/cctv1.m3u8
        #EXTINF:-1 group-title="卫视频道",湖南卫视
        rtmp://example.com/hunan
        """.trimIndent()

    @Test
    fun detectsM3u() {
        assertTrue(M3uParser.looksLikeM3u(sample))
        assertTrue(M3uParser.looksLikeM3u("#EXTM3U\n"))
    }

    @Test
    fun parsesChannelsAndMergesSameTvgId() {
        val channels = M3uParser.parse(sample)
        assertEquals(2, channels.size)

        val cctv = channels.first { it.id.value == "cctv1" }
        assertEquals("CCTV-1", cctv.name)
        assertEquals("https://logo/1.png", cctv.logoUrl)
        assertEquals("央视频道", cctv.group)
        assertEquals(2, cctv.lines.size)
        assertEquals("cctv1#0", cctv.lines[0].id.value)
        assertEquals("http://example.com/cctv1.m3u8", cctv.lines[0].url)
        assertEquals("http://backup.example.com/cctv1.m3u8", cctv.lines[1].url)
    }

    @Test
    fun usesDisplayNameWhenTvgIdMissing() {
        val channels = M3uParser.parse(sample)
        val hunan = channels.first { it.name == "湖南卫视" }
        assertEquals("湖南卫视", hunan.id.value)
        assertEquals("卫视频道", hunan.group)
        assertEquals(1, hunan.lines.size)
    }

    @Test
    fun dedupesIdenticalUrls() {
        val text =
            """
            #EXTM3U
            #EXTINF:-1,CCTV-1
            http://a/1.m3u8
            #EXTINF:-1,CCTV-1
            http://a/1.m3u8
            """.trimIndent()
        val channels = M3uParser.parse(text)
        assertEquals(1, channels.size)
        assertEquals(1, channels.first().lines.size)
    }

    @Test
    fun supportsExtgrp() {
        val text =
            """
            #EXTM3U
            #EXTGRP:地方频道
            #EXTINF:-1,杭州一套
            http://a/hz.m3u8
            """.trimIndent()
        val channels = M3uParser.parse(text)
        assertEquals("地方频道", channels.first().group)
    }

    @Test
    fun ignoresEntriesWithoutUrl() {
        val text =
            """
            #EXTM3U
            #EXTINF:-1,没有地址的频道
            #EXTINF:-1,有地址
            http://a/x.m3u8
            """.trimIndent()
        val channels = M3uParser.parse(text)
        assertEquals(1, channels.size)
        assertEquals("有地址", channels.first().name)
    }
}
