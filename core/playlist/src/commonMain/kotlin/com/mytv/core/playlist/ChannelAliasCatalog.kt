package com.mytv.core.playlist

import kotlinx.serialization.json.Json

/**
 * 频道别名表加载：把 `channel_name_alias.json`（键 = 标准频道名，值 = 别名列表）解析成归一化输入。
 *
 * 别名表本身是数据资产，放在 app 的 assets 里；core 只负责解析与校验，不依赖 Android 资源系统。
 */
object ChannelAliasCatalog {
    private val json: Json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    /**
     * 解析别名表；格式非法或不是对象时返回空表，避免一个坏文件把聚合整体打挂。
     * 键和值都会去掉空白项，`__suffix` 这类特殊键原样保留。
     */
    fun parse(text: String): Map<String, List<String>> {
        val raw =
            runCatching { json.decodeFromString<Map<String, List<String>>>(text) }.getOrNull()
                ?: return emptyMap()
        return raw.entries
            .filter { (key, _) -> key.isNotBlank() }
            .associate { (key, values) -> key to values.filter { it.isNotBlank() } }
    }

    /** 用别名表构造归一化器（用户表为空，内置表即整张别名表） */
    fun normalizer(alias: Map<String, List<String>>): ChannelNameNormalizer =
        ChannelNameNormalizer(builtinAlias = alias)
}
