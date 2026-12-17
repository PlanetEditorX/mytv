package com.mytvnode.node

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 内嵌聚合服务的运行状态。UI 侧只读这里，不直接碰 Service。
 */
object NodeStatus {

    /** 默认端口，和 akiralereal/iptv 保持一致 */
    const val DEFAULT_PORT = NodePort.DEFAULT

    /**
     * 聚合服务实际监听端口。
     *
     * 不是常量：同机已有服务（例如 Docker 版 akiralereal/iptv）占着 1905 时会自动让位，
     * 由 [NodePort.resolve] 在启动时决定，UI 进程与服务进程读到的是同一个值。
     */
    @Volatile
    var port: Int = DEFAULT_PORT
        private set

    /**
     * 订阅兼容模式追加到 M3U 地址上的查询串。
     *
     * 由 UI 进程按用户设置写入（`""` / `?relay=1` / `?relay=2`）。上游用这个参数决定
     * 频道地址是裸标识、还是带 `.m3u8` 后缀的清单直出/全代理形式——导出给第三方播放器时才需要。
     */
    @Volatile
    var m3uQuery: String = ""

    /** 直播源（M3U） */
    val M3U_URL: String get() = "http://127.0.0.1:$port/interface.m3u$m3uQuery"

    /** 聚合节目单（XMLTV） */
    val EPG_URL: String get() = "http://127.0.0.1:$port/playback.xml"

    /** 管理后台 */
    val ADMIN_URL: String get() = "http://127.0.0.1:$port/admin"

    /** 由 [NodePort.resolve] 调用，UI 侧不要直接改 */
    fun applyPort(value: Int) {
        port = value
    }

    const val SOURCE_NAME = "内置聚合源"
    const val EPG_NAME = "内置节目单"

    private const val PREF = "node_service"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_READY = "ready"

    enum class State { STOPPED, STARTING, RUNNING, FAILED }

    @Volatile
    var state: State = State.STOPPED
        private set(value) {
            field = value
            onStateChanged?.invoke(value)
        }

    @Volatile
    var message: String = "未启动"

    @Volatile
    var restartCount: Int = 0

    var onStateChanged: ((State) -> Unit)? = null

    fun isReady(): Boolean = state == State.RUNNING

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) NodeServerService.start(context) else NodeServerService.stop(context)
    }

    fun markReady(context: Context, ready: Boolean) {
        prefs(context).edit().putBoolean(KEY_READY, ready).apply()
    }

    fun lastReady(context: Context): Boolean =
        prefs(context).getBoolean(KEY_READY, false)

    internal fun update(s: State, msg: String) {
        message = msg
        state = s
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 当前进程是否主进程（:node 进程里不要重复启动服务） */
    val isMainProcess: Boolean
        get() {
            val name = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Class.forName("android.app.ActivityThread")
                        .getMethod("currentProcessName")
                        .invoke(null) as? String
                } else null
            }.getOrNull() ?: runCatching {
                java.io.File("/proc/self/cmdline").readText().trim().trimEnd('\u0000')
            }.getOrDefault("")

            return !name.endsWith(":node")
        }
}
