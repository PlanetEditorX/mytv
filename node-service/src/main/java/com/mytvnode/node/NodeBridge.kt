package com.mytvnode.node

import android.util.Log

/**
 * libnode.so（nodejs-mobile 18.20.4）的 JNI 入口。
 *
 * 加载顺序不能变：先 libnode，再 libnodejni（后者链接前者）。
 */
internal object NodeBridge {

    private const val TAG = "NodeBridge"

    @Volatile
    var available: Boolean = false
        private set

    @Volatile
    var lastLoadError: String? = null
        private set

    init {
        available = runCatching {
            System.loadLibrary("node")
            System.loadLibrary("nodejni")
            true
        }.getOrElse { e ->
            lastLoadError = e.message ?: e.toString()
            Log.e(TAG, "加载 Node 运行时失败（当前设备可能缺少匹配的 ABI）", e)
            false
        }
    }

    /**
     * 阻塞直到 node 退出，返回进程内退出码。
     *
     * @param args node 命令行，例如 ["node", "app.js"]
     * @param workDir 工作目录（聚合服务源码所在目录，process.cwd() 即此）
     * @param dataDir 数据目录，通过 mdataDir 环境变量传给服务
     * @param port 监听端口，通过 mport 环境变量传给服务（system-config.json 没写 port 时生效）
     */
    external fun nativeStart(
        args: Array<String>,
        workDir: String,
        dataDir: String,
        port: Int,
    ): Int
}
