package com.mytv.core.plugins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MarketIndexCodecTest {
    private val json =
        """
        {
          "schemaVersion": 1,
          "generatedAt": 1797318000,
          "plugins": [
            {"id":"com.mytv.tvbox","name":"TVBox","version":"0.2.0","download":"tvbox-0.2.0.tvp","sha256":"bbb","size":100},
            {"id":"com.mytv.douban","name":"豆瓣","version":"0.1.0","download":"douban-0.1.0.tvp","sha256":"aaa","size":50},
            {"id":"com.mytv.tvbox","name":"TVBox","version":"0.1.0","download":"tvbox-0.1.0.tvp","sha256":"ccc","size":90}
          ],
          "signature": "ed25519:xx"
        }
        """.trimIndent()

    @Test
    fun parsesAndPicksHighestVersion() {
        val index = MarketIndexCodec.parse(json)
        assertNotNull(index)
        assertEquals(3, index.plugins.size)
        assertEquals("0.2.0", assertNotNull(MarketIndexCodec.best(index, "com.mytv.tvbox")).version)
        assertEquals("0.1.0", assertNotNull(MarketIndexCodec.best(index, "com.mytv.douban")).version)
        assertNull(MarketIndexCodec.best(index, "com.mytv.unknown"))
    }

    @Test
    fun signaturePayloadIsOrderIndependentAndExact() {
        val index = assertNotNull(MarketIndexCodec.parse(json))
        val reordered =
            index.copy(
                plugins =
                    listOf(
                        index.plugins[0],
                        index.plugins[2],
                        index.plugins[1],
                    ),
            )
        assertEquals(
            """
            mytv-market-v1
            1
            1797318000
            com.mytv.douban@0.1.0#aaa
            com.mytv.tvbox@0.1.0#ccc
            com.mytv.tvbox@0.2.0#bbb
            """.trimIndent(),
            MarketIndexCodec.signaturePayload(index),
        )
        assertEquals(MarketIndexCodec.signaturePayload(index), MarketIndexCodec.signaturePayload(reordered))
    }

    @Test
    fun rejectsInvalidIndexes() {
        assertNull(MarketIndexCodec.parse("not json"))
        assertNull(MarketIndexCodec.parse("""{"schemaVersion":2,"plugins":[]}"""))
        assertNull(MarketIndexCodec.parse("""{"schemaVersion":1,"plugins":[]}"""))
        assertNull(
            MarketIndexCodec.parse(
                """{"schemaVersion":1,"plugins":[{"id":"a","version":"1.0.0","download":"","sha256":"x"}]}""",
            ),
        )
    }

    @Test
    fun comparesNumericVersions() {
        assertEquals(0, MarketIndexCodec.compareVersions("0.1.0", "0.1.0"))
        assertEquals(1, MarketIndexCodec.compareVersions("0.10.0", "0.9.9"))
        assertEquals(-1, MarketIndexCodec.compareVersions("1.0", "1.0.1"))
    }
}
