package com.mytv.core.playlist

/**
 * 聚合模式的预设清单与分组规则（移植自旧项目 Configs.aggregatePresetChannels / aggregateGroupOf）。
 *
 * 纯数据与纯函数，不依赖 Android/Compose：默认勾选「CCTV1-16 + 各省卫视」，
 * 组顺序固定为 央视 → 卫视 → 其他；境外/外语台与 4K/8K 试验频道不进默认清单。
 */
object AggregatePresets {
    const val GROUP_CCTV: String = "央视"
    const val GROUP_SATELLITE: String = "卫视"
    const val GROUP_OTHER: String = "其他"

    /** 调试频道（demo 探测流）沿用原分组名，不参与 央视/卫视/其他 重建 */
    const val GROUP_DEBUG: String = "调试"

    /** 固定分组顺序：央视 → 卫视 → 其他 */
    val GROUP_ORDER: List<String> = listOf(GROUP_CCTV, GROUP_SATELLITE, GROUP_OTHER)

    /** 默认勾选的基础央视频道：CCTV1-16，不含 5+/16+/4K/8K/News/CGTN */
    val CCTV_BASE: List<String> =
        listOf(
            "CCTV1", "CCTV2", "CCTV3", "CCTV4", "CCTV5",
            "CCTV6", "CCTV7", "CCTV8", "CCTV9", "CCTV10",
            "CCTV11", "CCTV12", "CCTV13", "CCTV14", "CCTV15", "CCTV16",
        )

    /** 默认勾选的卫视频道：31 个省级卫视 + 深圳 / 厦门 */
    val PROVINCIAL_SATELLITE: List<String> =
        listOf(
            "北京卫视", "天津卫视", "河北卫视", "山西卫视", "内蒙古卫视",
            "辽宁卫视", "吉林卫视", "黑龙江卫视", "东方卫视",
            "江苏卫视", "浙江卫视", "安徽卫视", "东南卫视", "江西卫视", "山东卫视",
            "河南卫视", "湖北卫视", "湖南卫视", "广东卫视", "广西卫视", "海南卫视",
            "重庆卫视", "四川卫视", "贵州卫视", "云南卫视", "西藏卫视",
            "陕西卫视", "甘肃卫视", "青海卫视", "宁夏卫视", "新疆卫视",
            "深圳卫视", "厦门卫视",
        )

    /** 预设清单里彻底剔除的频道：境外/外语台与超高清试验频道 */
    val EXCLUDED: Set<String> =
        setOf(
            "CCTVNews", "CCTV4K", "CCTV8K", "CCTV4欧洲", "CCTV4美洲",
            "CGTN", "CGTN俄语", "CGTN法语", "CGTN西语", "CGTN阿语", "CGTN纪录",
        )

    /** 推荐排列顺序：央视按台号、卫视按行政区习惯顺序 */
    val DEFAULT_ORDER: List<String> = CCTV_BASE + PROVINCIAL_SATELLITE

    fun defaultSelectedChannels(): Set<String> = DEFAULT_ORDER.toSet()

    /** 标准频道名 → 固定分组名 */
    fun groupOf(standardName: String): String =
        when {
            standardName.startsWith("CCTV", ignoreCase = true) -> GROUP_CCTV
            standardName.startsWith("CGTN", ignoreCase = true) -> GROUP_CCTV
            standardName.contains("卫视") -> GROUP_SATELLITE
            else -> GROUP_OTHER
        }
}
