package com.mytv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 保证 design/tokens.json 与 Kotlin 侧的 Tokens 不漂移。
 * tokens.json 是唯一事实源；改设计值必须两边一起改，否则本测试失败。
 */
class TokensParityTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    @Serializable
    private data class TextStyleJson(
        val size: Int,
        val lineHeight: Int,
        val weight: Int,
    )

    @Serializable
    private data class TokenFile(
        val color: Map<String, String>,
        val spacing: Map<String, Int>,
        val radius: Map<String, Int>,
        val typography: Map<String, TextStyleJson>,
        val focus: Map<String, Int>,
        val motion: Map<String, Int>,
        val layout: Map<String, Int>,
    )

    private fun load(): TokenFile {
        val file = File("../../design/tokens.json")
        assertTrue(file.isFile, "design/tokens.json not found at ${file.absolutePath}")
        return json.decodeFromString(TokenFile.serializer(), file.readText())
    }

    private fun Color.toHex(): String {
        val argb = (value shr 32).toLong() and 0xFFFFFFFFL
        return String.format(Locale.ROOT, "%08X", argb)
    }

    private fun normalize(hex: String): String {
        val value = hex.removePrefix("#").uppercase(Locale.ROOT)
        return if (value.length == 6) "FF$value" else value
    }

    private fun dpValue(dp: Dp): Int = dp.value.toInt()

    @Test
    fun colorsMatch() {
        val expected = load().color
        assertEquals(expected.keys, MyTvColors.all.keys, "color token 键集合不一致")
        expected.forEach { (key, hex) ->
            assertEquals(normalize(hex), MyTvColors.all.getValue(key).toHex(), "color.$key 不一致")
        }
    }

    @Test
    fun spacingAndRadiusMatch() {
        val tokens = load()
        assertEquals(tokens.spacing.keys, MyTvSpacing.all.keys)
        tokens.spacing.forEach { (key, value) ->
            assertEquals(value, dpValue(MyTvSpacing.all.getValue(key)), "spacing.$key 不一致")
        }
        assertEquals(tokens.radius.keys, MyTvRadius.all.keys)
        tokens.radius.forEach { (key, value) ->
            assertEquals(value, dpValue(MyTvRadius.all.getValue(key)), "radius.$key 不一致")
        }
    }

    @Test
    fun typographyMatches() {
        val expected = load().typography
        assertEquals(expected.keys, MyTvType.all.keys)
        expected.forEach { (key, style) ->
            val actual = MyTvType.all.getValue(key)
            assertEquals(style.size, actual.size, "typography.$key.size")
            assertEquals(style.lineHeight, actual.lineHeight, "typography.$key.lineHeight")
            assertEquals(style.weight, actual.weight, "typography.$key.weight")
        }
    }

    @Test
    fun focusMotionLayoutMatch() {
        val tokens = load()
        tokens.focus.forEach { (key, value) ->
            assertEquals(value, dpValue(MyTvFocus.all.getValue(key)), "focus.$key 不一致")
        }
        tokens.motion.forEach { (key, value) ->
            assertEquals(value, MyTvMotion.all.getValue(key), "motion.$key 不一致")
        }
        tokens.layout.forEach { (key, value) ->
            assertEquals(value, dpValue(MyTvLayout.all.getValue(key)), "layout.$key 不一致")
        }
    }
}
