package com.mytv.tv.plugin

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.plugins.InstalledPlugin
import com.mytv.core.plugins.PluginInstallResult
import com.mytv.core.plugins.PluginInstaller
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 插件宿主：持有安装器（受信公钥来自 assets/trusted-plugins.json），
 * 负责下载 .tvp 并安装；供插件页与 AI Bridge 共用。
 */
object PluginHost {
    private var installer: PluginInstaller? = null

    /** 变更计数：安装/卸载后自增，供 Compose 触发刷新。 */
    var revision: Int by mutableStateOf(0)
        private set

    fun init(context: Context) {
        if (installer != null) {
            return
        }
        installer = PluginInstaller(context.applicationContext, loadTrustedKeys(context))
    }

    fun list(): List<InstalledPlugin> = installer?.list() ?: emptyList()

    fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        installer?.setEnabled(id, enabled)
        revision += 1
    }

    fun latestDir(id: String): java.io.File? = installer?.latestDir(id)

    fun allowedDomains(id: String): List<String> = installer?.allowedDomains(id) ?: emptyList()

    /** 同步调用插件函数（阻塞，调用方必须在后台线程）。 */
    fun runPlugin(
        id: String,
        fn: String,
        argsJson: String,
    ): String {
        val dir = latestDir(id) ?: error("plugin not installed: $id")
        val mainJs = File(dir, "main.js")
        check(mainJs.isFile) { "main.js missing" }
        val runtime =
            PluginRuntime(
                HttpHostBridge(
                    allowedDomains = allowedDomains(id),
                    onLog = { level, message -> Log.i(TAG, "[$id][$level] $message") },
                ),
            )
        return try {
            runtime.load(mainJs.readText())
            runtime.call(fn, argsJson)
        } finally {
            runtime.close()
        }
    }

    fun uninstall(id: String) {
        installer?.uninstall(id)
        revision += 1
    }

    fun installFromUrl(
        context: Context,
        url: String,
    ): PluginInstallResult {
        val target = installer ?: return PluginInstallResult.Failure("E_PLUGIN_FAILED", "host not initialized")
        val file = File(context.cacheDir, "plugin-${System.currentTimeMillis()}.tvp")
        return try {
            download(url, file)
            target.install(file).also { revision += 1 }
        } catch (error: Exception) {
            PluginInstallResult.Failure("E_OFFLINE", error.message ?: "download failed")
        } finally {
            file.delete()
        }
    }

    private fun download(
        url: String,
        target: File,
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun loadTrustedKeys(context: Context): List<String> {
        val text = context.assets.open(TRUSTED_KEYS_ASSET).bufferedReader().use { it.readText() }
        val root = Json { ignoreUnknownKeys = true }.parseToJsonElement(text) as? JsonObject
        if (root == null) {
            return emptyList()
        }
        return root["keys"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
    }

    private const val TAG = "MYTV_PLUGIN"
    private const val TRUSTED_KEYS_ASSET = "trusted-plugins.json"
    private const val TIMEOUT_MS = 15_000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
}
