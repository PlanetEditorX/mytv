package com.mytv.core.plugins

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 插件市场索引 v1：由 `plugin-cli index` 生成并签名，客户端配合 trusted-plugins 公钥验签。 */
@Serializable
data class MarketIndex(
    val schemaVersion: Int = 1,
    val generatedAt: Long = 0,
    val plugins: List<MarketPlugin> = emptyList(),
    val signature: String? = null,
)

/** 索引中的单个插件条目；[download] 可为相对索引地址的路径。 */
@Serializable
data class MarketPlugin(
    val id: String,
    val name: String = "",
    val version: String,
    val description: String = "",
    val download: String,
    val sha256: String,
    val size: Long = 0,
    val contentHash: String = "",
)

object MarketIndexCodec {
    const val SCHEMA_VERSION: Int = 1
    private const val PAYLOAD_PREFIX = "mytv-market-v1"

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    /** 解析并做最小校验；格式或必填字段不合法时返回 null。 */
    fun parse(text: String): MarketIndex? {
        val index = runCatching { json.decodeFromString<MarketIndex>(text) }.getOrNull() ?: return null
        if (index.schemaVersion != SCHEMA_VERSION || index.plugins.isEmpty()) {
            return null
        }
        val invalid =
            index.plugins.any { plugin ->
                plugin.id.isBlank() || plugin.version.isBlank() || plugin.download.isBlank() || plugin.sha256.isBlank()
            }
        if (invalid) {
            return null
        }
        return index.copy(plugins = index.plugins.sortedWith(compareBy({ it.id }, { it.version })))
    }

    /**
     * 签名载荷（必须与 plugin-cli 完全一致）：
     * `mytv-market-v1\n<schemaVersion>\n<generatedAt>\n<id>@<version>#<sha256>\n...`（按 id 排序）。
     */
    fun signaturePayload(index: MarketIndex): String {
        val lines = mutableListOf(PAYLOAD_PREFIX, index.schemaVersion.toString(), index.generatedAt.toString())
        index.plugins
            .sortedWith(compareBy({ it.id }, { it.version }))
            .forEach { plugin ->
                lines += "${plugin.id}@${plugin.version}#${plugin.sha256}"
            }
        return lines.joinToString("\n")
    }

    /** 同一 id 取版本号最大的条目（数字逐段比较）。 */
    fun best(
        index: MarketIndex,
        id: String,
    ): MarketPlugin? =
        index.plugins
            .filter { it.id == id }
            .sortedWith { a, b -> compareVersions(a.version, b.version) }
            .lastOrNull()

    fun compareVersions(
        a: String,
        b: String,
    ): Int {
        val left = a.split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (diff != 0) {
                return diff
            }
        }
        return 0
    }
}
