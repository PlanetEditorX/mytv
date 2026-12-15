package com.mytv.tv.plugin

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.plugins.InstalledPlugin
import com.mytv.core.plugins.MarketLoadResult
import com.mytv.core.plugins.PluginInstallResult
import com.mytv.core.plugins.PluginInstaller
import com.mytv.core.plugins.PluginMarket
import com.mytv.core.protocol.EventLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 插件宿主：持有安装器（受信公钥来自 assets/trusted-plugins.json），
 * 负责下载/安装/启停，以及通过 PluginRuntime 调用插件函数。
 * 供插件页、影视页与 AI Bridge 共用。
 */
object PluginHost {
    private var installer: PluginInstaller? = null
    private var market: PluginMarket? = null
    private var log: DiagnosticsLog? = null
    private var configPrefs: android.content.SharedPreferences? = null
    private val json = Json { ignoreUnknownKeys = true }

    /** 变更计数：安装/卸载/启停后自增，供 Compose 刷新。 */
    var revision: Int by mutableStateOf(0)
        private set

    fun init(
        context: Context,
        diagnostics: DiagnosticsLog? = null,
    ) {
        log = diagnostics
        configPrefs =
            context.applicationContext.getSharedPreferences(CONFIG_PREFS, Context.MODE_PRIVATE)
        if (installer != null) {
            return
        }
        val created = PluginInstaller(context.applicationContext, loadTrustedKeys(context))
        installer = created
        market = PluginMarket(context.applicationContext, created)
    }

    fun list(): List<InstalledPlugin> = installer?.list() ?: emptyList()

    fun versions(id: String): List<InstalledPlugin> = installer?.versions(id) ?: emptyList()

    fun loadMarketIndex(indexUrl: String): MarketLoadResult =
        market?.loadIndex(indexUrl) ?: MarketLoadResult.Failure("E_PLUGIN_FAILED", "market not initialized")

    /** 从签名市场索引安装/升级插件（索引与包均验签）。 */
    fun installFromMarket(
        indexUrl: String,
        id: String,
    ): PluginInstallResult {
        val result =
            market?.install(indexUrl, id)
                ?: PluginInstallResult.Failure("E_PLUGIN_FAILED", "market not initialized")
        if (result is PluginInstallResult.Success) {
            revision += 1
        }
        return result
    }

    /** 回滚到上一个版本；没有历史版本时返回 null。 */
    fun rollbackPlugin(id: String): InstalledPlugin? {
        val plugin = installer?.rollback(id) ?: return null
        revision += 1
        return plugin
    }

    fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        installer?.setEnabled(id, enabled)
        revision += 1
    }

    fun uninstall(id: String) {
        installer?.uninstall(id)
        revision += 1
    }

    fun latestDir(id: String): File? = installer?.latestDir(id)

    fun allowedDomains(id: String): List<String> = installer?.allowedDomains(id) ?: emptyList()

    private val capabilityCache = mutableMapOf<String, List<String>>()

    /** manifest.capabilities；读不到时返回空（调用方按旧插件兼容处理）。 */
    @Synchronized
    fun capabilities(id: String): List<String> {
        val dir = latestDir(id) ?: return emptyList()
        val manifest = File(dir, "manifest.json")
        val cached = capabilityCache[manifest.path]
        if (cached != null) {
            return cached
        }
        val caps =
            runCatching {
                val root = json.parseToJsonElement(manifest.readText()) as? JsonObject ?: return emptyList()
                root["capabilities"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()
            }.getOrDefault(emptyList())
        capabilityCache[manifest.path] = caps
        return caps
    }

    fun supports(
        id: String,
        capability: String,
    ): Boolean {
        val caps = capabilities(id)
        return caps.isEmpty() || caps.contains(capability)
    }

    /** 插件参数（目前只有 config：TVBox 配置地址）。 */
    fun pluginConfig(id: String): String? = configPrefs?.getString(configKey(id), null)?.takeIf { it.isNotBlank() }

    fun setPluginConfig(
        id: String,
        config: String?,
    ) {
        val prefs = configPrefs ?: return
        val editor = prefs.edit()
        if (config.isNullOrBlank()) {
            editor.remove(configKey(id))
        } else {
            editor.putString(configKey(id), config.trim())
        }
        editor.apply()
        revision += 1
    }

    fun configuredPlugins(): List<InstalledPlugin> = list().filter { plugin -> pluginConfig(plugin.id) != null }

    private fun configKey(id: String): String = "$id:config"

    /** 同步调用插件函数（阻塞，调用方必须在后台线程）。会写 plugin.invoke.* 事件。 */
    fun runPlugin(
        id: String,
        fn: String,
        argsJson: String,
    ): String {
        val startedAt = System.currentTimeMillis()
        log?.emit(
            level = EventLevel.INFO,
            module = "plugin",
            event = "plugin.invoke.start",
            data = mapOf("pluginId" to id, "fn" to fn),
        )
        return try {
            val result = invokeInternal(id, fn, argsJson)
            val took = System.currentTimeMillis() - startedAt
            log?.emit(
                level = EventLevel.INFO,
                module = "plugin",
                event = "plugin.invoke.end",
                durationMs = took,
                data = mapOf("pluginId" to id, "fn" to fn, "bytes" to result.length.toString()),
            )
            result
        } catch (error: Exception) {
            emitFailure(id, fn, startedAt, error)
            throw error
        }
    }

    private fun emitFailure(
        id: String,
        fn: String,
        startedAt: Long,
        error: Exception,
    ) {
        val cause =
            when {
                error.message?.contains("timeout") == true -> "timeout"
                error.message?.contains("domain not allowed") == true -> "network_denied"
                else -> "js_error"
            }
        log?.emit(
            level = EventLevel.ERROR,
            module = "plugin",
            event = "plugin.invoke.fail",
            durationMs = System.currentTimeMillis() - startedAt,
            errorCode = "E_PLUGIN_FAILED",
            cause = cause,
            message = error.message,
            data = mapOf("pluginId" to id, "fn" to fn),
        )
    }

    private fun invokeInternal(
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
    private const val CONFIG_PREFS = "mytv_plugin_config"
    private const val TRUSTED_KEYS_ASSET = "trusted-plugins.json"
    private const val TIMEOUT_MS = 15_000
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
}
