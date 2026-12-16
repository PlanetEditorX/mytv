package com.mytv.core.playlist

import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelNameNormalizerTest {
    private val builtin =
        mapOf(
            "__suffix" to listOf("-高码", "-4K", "-HD", "-高清", "-IPV4"),
            "CCTV1" to listOf("CCTV1HD", "CCTV-1", "CCTV1综合", "CCTV1 综合"),
            "CCTV5+" to listOf("CCTV5+", "CCTV-5+"),
            "湖南卫视" to listOf("湖南卫视HD"),
        )

    private val normalizer = ChannelNameNormalizer(builtinAlias = builtin)

    @Test
    fun stripsBracketsAndSpacedQualityTokens() {
        assertEquals("CCTV-1", normalizer.sanitize("CCTV-1 (720p)"))
        assertEquals("CCTV-1", normalizer.sanitize("CCTV-1 HD"))
        assertEquals("湖南卫视", normalizer.sanitize("湖南卫视 [Geo-blocked]"))
        assertEquals("湖南卫视", normalizer.sanitize("湖南卫视 高清"))
        assertEquals("CCTV1", normalizer.sanitize("CCTV1【高清】"))
    }

    @Test
    fun normalizesAcrossCommonVariants() {
        listOf("CCTV-1", "CCTV1", "CCTV-1 (720p)", "cctv_1", "CCTV1 高清", "CCTV1综合", "CCTV-1 HD")
            .forEach { raw ->
                assertEquals("CCTV1", normalizer.normalize(raw), "输入：$raw")
            }
    }

    @Test
    fun keepsUltraHdFromCollapsingIntoBareNetwork() {
        // CCTV-4K 剥掉 -4K 只剩 CCTV（裸台标），必须保留原样而不是归一到 CCTV1
        assertEquals("CCTV4K", normalizer.normalize("CCTV-4K"))
    }

    @Test
    fun normalizesCctvSeparatorForUnlistedChannels() {
        // 不在别名表里的 CCTV 序号也要归一
        assertEquals("CCTV12", normalizer.normalize("CCTV 12"))
        assertEquals("CCTV12", normalizer.normalize("cctv-12"))
    }

    @Test
    fun keepsUnknownNamesUntouched() {
        assertEquals("浙江卫视", normalizer.normalize("浙江卫视"))
        assertEquals("我的自定义台", normalizer.normalize("我的自定义台"))
    }

    @Test
    fun userAliasBeatsBuiltin() {
        val custom =
            ChannelNameNormalizer(
                userAlias = mapOf("CCTV1" to listOf("一套")),
                builtinAlias = builtin,
            )
        assertEquals("CCTV1", custom.normalize("一套"))
        // 用户表里没有的仍然走内置表
        assertEquals("CCTV1", custom.normalize("CCTV-1"))
    }

    @Test
    fun stripsQualitySuffixesWithoutSeparator() {
        val withHunan =
            ChannelNameNormalizer(
                builtinAlias = mapOf("CCTV1" to listOf("CCTV-1"), "湖南卫视" to listOf("湖南卫视HD")),
            )
        assertEquals("湖南卫视", withHunan.normalize("湖南卫视4K"))
        assertEquals("湖南卫视", withHunan.normalize("湖南卫视 4K"))
        assertEquals("湖南卫视", withHunan.normalize("湖南卫视-高清"))
        assertEquals("CCTV1", withHunan.normalize("CCTV1高清"))
        assertEquals("CCTV1", withHunan.normalize("CCTV-1 高清"))
    }

    @Test
    fun displayNameOnlyAffectsPresentation() {
        assertEquals("CCTV-1 综合", normalizer.displayName("CCTV1"))
        assertEquals("CCTV-5+ 体育赛事", normalizer.displayName("CCTV5+"))
        assertEquals("浙江卫视", normalizer.displayName("浙江卫视"))
        // 键不受显示名影响
        assertEquals("CCTV1", normalizer.normalize("CCTV-1 综合"))
    }
}
