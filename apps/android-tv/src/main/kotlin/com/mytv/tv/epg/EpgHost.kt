package com.mytv.tv.epg

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.epg.EpgGuide
import com.mytv.core.epg.XmltvParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * EPG 源管理：远程 XMLTV URL（AI Bridge setEpg 设置），本地缓存最近一份。
 * 解析交给 core:epg 的 XmltvParser；本类只负责下载/缓存/状态。
 */
object EpgHost {
    private var context: Context? = null
    private var cacheFile: File? = null

    var guide: EpgGuide by mutableStateOf(EpgGuide())
        private set

    var sourceLabel: String by mutableStateOf("未配置（演示数据）")
        private set

    fun init(appContext: Context) {
        if (context != null) {
            return
        }
        context = appContext.applicationContext
        cacheFile = File(appContext.filesDir, "epg.xml")
        loadCached()
    }

    fun savedUrl(): String? = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString(KEY_URL, null)

    /** 阻塞下载并解析；调用方负责放到后台线程。返回节目条数。 */
    fun refresh(url: String): Int {
        val text = download(url)
        val entries = XmltvParser.parse(text)
        check(entries.isNotEmpty()) { "epg parsed to 0 programmes" }
        cacheFile?.writeText(text)
        guide = EpgGuide(entries)
        sourceLabel = url
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_URL, url)?.apply()
        return entries.size
    }

    fun loadCached(): Int {
        val file = cacheFile
        val entries =
            if (file != null && file.isFile) XmltvParser.parse(file.readText()) else emptyList()
        if (entries.isNotEmpty()) {
            guide = EpgGuide(entries)
            sourceLabel = savedUrl() ?: "本地缓存"
        }
        return entries.size
    }

    fun clear() {
        cacheFile?.delete()
        guide = EpgGuide()
        sourceLabel = "未配置（演示数据）"
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.remove(KEY_URL)?.apply()
    }

    private fun download(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private const val PREFS = "mytv_epg"
    private const val KEY_URL = "epgUrl"
    private const val TIMEOUT_MS = 15_000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
}
