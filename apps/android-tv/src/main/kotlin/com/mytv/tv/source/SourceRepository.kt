package com.mytv.tv.source

import android.content.Context
import com.mytv.core.model.Channel
import com.mytv.core.playlist.PlaylistParser
import java.net.HttpURLConnection
import java.net.URL

/**
 * 源管理：内置 assets 源 + 远程 URL 源（AI Bridge setSource 驱动）。
 * 远程源地址持久化在 SharedPreferences，启动时优先使用；失败回退内置源。
 */
class SourceRepository(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("mytv_source", Context.MODE_PRIVATE)

    fun savedSourceUrl(): String? = prefs.getString(KEY_URL, null)?.takeIf { it.isNotBlank() }

    fun rememberSource(url: String?) {
        prefs.edit().apply {
            if (url == null) {
                remove(KEY_URL)
            } else {
                putString(KEY_URL, url)
            }
        }.apply()
    }

    fun loadBuiltIn(): List<Channel> {
        val text = context.assets.open(BUILT_IN_ASSET).bufferedReader().use { it.readText() }
        return PlaylistParser.parse(text)
    }

    /** 阻塞下载并解析，调用方负责放到后台线程。8 秒超时。 */
    fun fetchAndParse(url: String): List<Channel> {
        val text = fetchText(url)
        val channels = PlaylistParser.parse(text)
        check(channels.isNotEmpty()) { "playlist parsed to 0 channels" }
        return channels
    }

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        return try {
            val code = connection.responseCode
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP $code")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    fun describeSource(): String = savedSourceUrl() ?: BUILT_IN_LABEL

    companion object {
        private const val BUILT_IN_ASSET = "demo.m3u"
        const val BUILT_IN_LABEL: String = "内置演示源（assets/demo.m3u）"
        private const val KEY_URL = "sourceUrl"
        private const val TIMEOUT_MS = 8_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
    }
}
