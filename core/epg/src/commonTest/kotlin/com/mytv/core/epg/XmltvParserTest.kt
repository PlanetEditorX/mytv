package com.mytv.core.epg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class XmltvParserTest {
    private val sample =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <programme start="20251214190000 +0800" stop="20251214200000 +0800" channel="demo-hls">
            <title lang="zh">新闻联播</title>
            <desc>每天 19:00 播出</desc>
          </programme>
          <programme start="20251214200000 +0800" stop="20251214213000 +0800" channel="demo-hls">
            <title lang="zh">焦点访谈</title>
          </programme>
          <programme start="20251214200000 +0800" stop="20251214210000 +0800" channel="demo-hls-2">
            <title>测试流节目</title>
          </programme>
        </tv>
        """.trimIndent()

    @Test
    fun parsesProgrammes() {
        val entries = XmltvParser.parse(sample)
        assertEquals(3, entries.size)
        val first = entries.first()
        assertEquals("demo-hls", first.channelId)
        assertEquals("新闻联播", first.title)
        assertEquals("每天 19:00 播出", first.description)
        assertEquals(60 * 60 * 1000L, first.stopMs - first.startMs)
    }

    @Test
    fun parsesTimeWithTimezoneOffset() {
        val epoch = XmltvParser.parseXmltvTime("20251214190000 +0800")
        assertNotNull(epoch)
        // 2025-12-14T11:00:00Z
        assertEquals(1_765_710_000_000L, epoch)
    }

    @Test
    fun rejectsMalformedTime() {
        assertNull(XmltvParser.parseXmltvTime("2025-12-14 19:00"))
        assertNull(XmltvParser.parseXmltvTime(""))
    }

    @Test
    fun detectsSourceTimezoneOffset() {
        assertEquals(480, XmltvParser.detectOffsetMinutes(sample))
        val negative =
            """
            <tv>
              <programme start="20251214190000 -0500" channel="x"><title>t</title></programme>
            </tv>
            """.trimIndent()
        assertEquals(-300, XmltvParser.detectOffsetMinutes(negative))
        assertNull(XmltvParser.detectOffsetMinutes("<tv></tv>"))
        assertNull(XmltvParser.detectOffsetMinutes(""))
    }

    @Test
    fun guideFindsCurrentAndNext() {
        val entries = XmltvParser.parse(sample)
        val guide = EpgGuide(entries)
        val now = 1_765_710_000_000L + 30 * 60 * 1000L // 19:30 +0800

        val current = guide.currentAt("demo-hls", now)
        assertEquals("新闻联播", current?.title)

        val next = guide.nextAt("demo-hls", now)
        assertEquals("焦点访谈", next?.title)

        assertNull(guide.currentAt("missing", now))
    }

    @Test
    fun programmeWithoutStopGetsDefaultDuration() {
        val text =
            """
            <tv>
              <programme start="20251214190000 +0800" channel="x"><title>无结束时间</title></programme>
            </tv>
            """.trimIndent()
        val entry = XmltvParser.parse(text).single()
        assertEquals(30 * 60 * 1000L, entry.stopMs - entry.startMs)
    }
}
