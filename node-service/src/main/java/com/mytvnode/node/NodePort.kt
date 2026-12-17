package com.mytvnode.node

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * 端口仲裁。
 *
 * 内嵌聚合服务默认监听 1905，但同机很可能已经有一份占着这个端口——典型场景就是
 * 盒子上跑着 akiralereal/iptv 的 Docker 容器。端口撞了 node 会直接 EADDRINUSE 退出，
 * 然后无限重启，用户在界面上只看到「一直转圈」。
 *
 * 策略：
 *   1. system-config.json 里配过的端口最优先（尊重管理台的设置）
 *   2. 上次用过的端口次优先（App 重启时保持订阅地址不变，不要每次跳）
 *   3. 1905 起向上扫到 1935，取第一个能 bind 的
 *
 * 结论会同时写进 `filesDir/node-port.txt` 和 `system-config.json` 的 port 字段，
 * 保证 Kotlin 侧拼出来的订阅地址和 Node 实际监听的是同一个端口。
 */
object NodePort {

    private const val TAG = "NodePort"

    const val DEFAULT = 1905
    private const val SCAN_END = 1935
    private const val PORT_FILE = "node-port.txt"
    private const val CONFIG_FILE = "system-config.json"

    fun resolve(context: Context, force: Boolean): Int =
        resolveIn(
            filesDir = context.filesDir,
            dataDir = NodeProjectInstaller.dataDir(context).apply { mkdirs() },
            force = force,
        )

    /**
     * @param force true = 无论缓存如何都重新验证端口是否真的能 bind（服务启动前用）；
     *              false = 有历史结论就直接沿用（UI 进程用，避免把「正在运行的自己」误判成冲突）
     */
    fun resolveIn(filesDir: File, dataDir: File, force: Boolean): Int {
        val configFile = File(dataDir, CONFIG_FILE)
        val cached = readPortFile(filesDir)
        val configured = readConfigPort(configFile)

        // UI 进程：有结论就照用，保证和正在跑的服务一致
        if (!force && cached != null) return cached

        // 首次启动没有历史结论，也要先验一次，不能盲选 1905
        val candidates = buildList {
            configured?.let { add(it) }
            cached?.let { if (it != configured) add(it) }
            if (DEFAULT != configured && DEFAULT != cached) add(DEFAULT)
            for (p in DEFAULT..SCAN_END) {
                if (p != configured && p != cached) add(p)
            }
        }

        val chosen = candidates.firstOrNull { isFree(it) }
        if (chosen == null) {
            Log.e(TAG, "$DEFAULT-$SCAN_END 全部被占用，回退 ${cached ?: configured ?: DEFAULT}")
            return cached ?: configured ?: DEFAULT
        }

        if (chosen != cached) writePortFile(filesDir, chosen)
        if (chosen != configured) writeConfigPort(configFile, chosen)
        Log.i(TAG, "选定端口 $chosen（配置=$configured 上次=$cached）")
        return chosen
    }

    fun cachedPort(context: Context): Int? = readPortFile(context.filesDir)

    fun cachedPortIn(filesDir: File): Int? = readPortFile(filesDir)

    // ------------------------------------------------------------------ 探测

    private fun isFree(port: Int): Boolean = runCatching {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", port), 1)
        }
        true
    }.getOrDefault(false)

    // ------------------------------------------------------------------ port.txt

    private fun readPortFile(filesDir: File): Int? {
        val f = File(filesDir, PORT_FILE)
        if (!f.isFile) return null
        return runCatching { f.readText().trim().toInt() }
            .getOrNull()
            ?.takeIf { it in 1..65535 }
    }

    private fun writePortFile(filesDir: File, port: Int) {
        runCatching { File(filesDir, PORT_FILE).writeText(port.toString()) }
            .onFailure { Log.w(TAG, "写入端口文件失败", it) }
    }

    // ------------------------------------------------------------------ system-config.json

    private fun readConfigPort(file: File): Int? {
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText())
            if (!json.has("port")) null
            else json.optInt("port", 0).takeIf { it in 1..65535 }
        }.getOrNull()
    }

    /**
     * 只改 port 一个键，其余字段原样保留。
     * 文件不存在时不动它——聚合服务会自己建，环境变量 mport 已经足够。
     */
    private fun writeConfigPort(file: File, port: Int) {
        if (!file.isFile) return
        runCatching {
            val json = JSONObject(file.readText())
            if (json.has("port") && json.optInt("port", 0) == port) return
            json.put("port", port)
            file.writeText(json.toString(2))
            Log.i(TAG, "已把 system-config.json 的 port 更正为 $port")
        }.onFailure { Log.w(TAG, "更正 system-config.json 端口失败", it) }
    }
}
