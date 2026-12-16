package com.mytv.tv.vod

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

data class VodHistoryEntry(
    val pluginId: String,
    val itemId: String,
    val title: String,
    val episode: Int,
    val line: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

/** 「继续观看」：最近 20 条，按插件+条目去重，位置随时间更新。 */
object VodHistoryStore {
    private const val PREFS = "mytv_vod_history"
    private const val KEY = "entries"
    private const val MAX_ENTRIES = 20
    private val json = Json { ignoreUnknownKeys = true }

    fun recent(context: Context): List<VodHistoryEntry> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element -> parseEntry(element as? JsonObject) }
    }

    fun record(
        context: Context,
        entry: VodHistoryEntry,
    ) {
        val current = recent(context)
        val merged =
            (listOf(entry) + current.filterNot { it.pluginId == entry.pluginId && it.itemId == entry.itemId })
                .take(MAX_ENTRIES)
        prefs(context).edit().putString(KEY, encode(merged)).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun encode(entries: List<VodHistoryEntry>): String =
        buildJsonArray {
            entries.forEach { entry ->
                add(
                    buildJsonObject {
                        put("pluginId", JsonPrimitive(entry.pluginId))
                        put("itemId", JsonPrimitive(entry.itemId))
                        put("title", JsonPrimitive(entry.title))
                        put("episode", JsonPrimitive(entry.episode))
                        put("line", JsonPrimitive(entry.line))
                        put("positionMs", JsonPrimitive(entry.positionMs))
                        put("durationMs", JsonPrimitive(entry.durationMs))
                        put("updatedAtMs", JsonPrimitive(entry.updatedAtMs))
                    },
                )
            }
        }.toString()

    private fun parseEntry(obj: JsonObject?): VodHistoryEntry? {
        if (obj == null) {
            return null
        }
        val pluginId = obj.string("pluginId") ?: return null
        val itemId = obj.string("itemId") ?: return null
        return VodHistoryEntry(
            pluginId = pluginId,
            itemId = itemId,
            title = obj.string("title") ?: itemId,
            episode = obj.long("episode")?.toInt() ?: 1,
            line = obj.long("line")?.toInt() ?: 1,
            positionMs = obj.long("positionMs") ?: 0L,
            durationMs = obj.long("durationMs") ?: 0L,
            updatedAtMs = obj.long("updatedAtMs") ?: 0L,
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
}
