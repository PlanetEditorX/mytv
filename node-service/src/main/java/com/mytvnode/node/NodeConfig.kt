package com.mytvnode.node

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 内嵌聚合服务的配置文件读写。
 *
 * 服务把配置放在 `filesDir/iptv-data/system-config.json`，字段与上游 `config.js` 一一对应。
 * 这里只碰两个键：
 *  - `proxy`：出站代理（http/https/socks5h）。上游「设置 → 网络代理」写的就是它，
 *    供声明了 `outbound: 'proxy'` 的模块（YouTube、澳门、海外频道）与勾了「经网络代理转发」的自定义源使用。
 *  - 其余键原样保留，绝不整份重写。
 *
 * 注意：**改完要重启聚合服务才生效**——服务只在启动时读一次配置。
 */
object NodeConfig {

    private const val TAG = "NodeConfig"
    private const val FILE = "system-config.json"

    private fun configFile(context: Context): File =
        File(NodeProjectInstaller.dataDir(context), FILE)

    /** 服务端当前生效的代理（没配过返回空串） */
    fun readProxy(context: Context): String = runCatching {
        val f = configFile(context)
        if (!f.isFile) return@runCatching ""
        val v = JSONObject(f.readText()).optString("proxy", "").trim()
        v
    }.getOrElse {
        Log.w(TAG, "读取代理配置失败", it)
        ""
    }

    /**
     * 把代理写进 system-config.json（只动 `proxy` 一个键）。
     *
     * @param proxy 空串表示「清掉服务端代理配置」，非空则原样写入（形如 `http://host:port`、
     *              `socks5h://user:pass@host:1080`）。
     * @return true = 文件确实发生变化，需要重启服务才生效
     */
    fun writeProxy(context: Context, proxy: String): Boolean {
        val value = proxy.trim()
        val f = configFile(context)
        return runCatching {
            val json = if (f.isFile) {
                runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() }
            } else {
                if (value.isEmpty()) return@runCatching false
                f.parentFile?.mkdirs()
                JSONObject()
            }

            val old = json.optString("proxy", "")
            if (old == value) return@runCatching false

            if (value.isEmpty()) json.remove("proxy") else json.put("proxy", value)
            f.writeText(json.toString(2))
            Log.i(TAG, "已更新 system-config.json 的 proxy（重启服务后生效）")
            true
        }.getOrElse {
            Log.w(TAG, "写入代理配置失败", it)
            false
        }
    }
}
