package com.mytv.core.playlist

import com.mytv.core.model.Resolution

/**
 * 从频道名推断画质，供线路排序与评分使用。
 *
 * 上游清单普遍把画质写进频道名（`湖南卫视4K`、`CCTV1 高清`、`CCTV-1 (720p)`），
 * 但 M3U/TXT 没有独立的分辨率字段，所以统一在解析阶段推断一次，写进 [com.mytv.core.model.Line.resolution]。
 * 4K/UHD 线程排在普通线程之前，播放器解码不了时由监督器自动落到下一条线路。
 */
object ChannelQuality {
    private val HD_SUFFIX = Regex("(?<![A-Z])HD(?![A-Z])", RegexOption.IGNORE_CASE)

    fun resolutionOf(name: String): Resolution? {
        val upper = name.uppercase()
        return when {
            upper.contains("8K") || upper.contains("4320") -> Resolution(7680, 4320)
            upper.contains("4K") || upper.contains("2160") || upper.contains("UHD") -> Resolution(3840, 2160)
            upper.contains("1080") || upper.contains("FHD") || upper.contains("超清") -> Resolution(1920, 1080)
            upper.contains("720") || upper.contains("高清") || HD_SUFFIX.containsMatchIn(upper) -> Resolution(1920, 1080)
            else -> null
        }
    }

    /** 画质档位：数值越大越优先（8K > 4K > 1080 > 720 > 未标注）。 */
    fun rankOf(resolution: Resolution?): Int =
        when {
            resolution == null -> 0
            resolution.shortSide >= 2160 -> 4
            resolution.shortSide >= 1080 -> 3
            resolution.shortSide >= 720 -> 2
            else -> 1
        }

    fun rankOfName(name: String): Int = rankOf(resolutionOf(name))
}
