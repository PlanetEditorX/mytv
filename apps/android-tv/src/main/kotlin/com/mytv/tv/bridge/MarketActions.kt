package com.mytv.tv.bridge

import com.mytv.core.plugins.MarketLoadResult
import com.mytv.core.plugins.PluginInstallResult
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.UiRegistry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 插件市场动作：索引验签查询、按索引安装/升级、版本回滚。
 * 控制器只做分发，这里负责参数校验与回包，避免 BridgeController 继续膨胀。
 */
class MarketActions {
    fun index(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val url = args.arg("url")
        if (url == null) {
            return error(startedAt, "E_BAD_REQUEST", "missing args.url")
        }
        return when (val result = PluginHost.loadMarketIndex(url)) {
            is MarketLoadResult.Success -> {
                val plugins =
                    result.index.plugins.joinToString(prefix = "[", postfix = "]", separator = ",") { plugin ->
                        val id = BridgeJson.str(plugin.id)
                        val name = BridgeJson.str(plugin.name)
                        val version = BridgeJson.str(plugin.version)
                        val size = plugin.size
                        """{"id":$id,"name":$name,"version":$version,"size":$size}"""
                    }
                val took = System.currentTimeMillis() - startedAt
                BridgeResponse.json("""{"ok":true,"tookMs":$took,"plugins":$plugins}""")
            }
            is MarketLoadResult.Failure -> error(startedAt, result.code, result.message)
        }
    }

    fun install(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val indexUrl = args.arg("indexUrl")
        val id = args.arg("id")
        if (indexUrl == null || id == null) {
            return error(startedAt, "E_BAD_REQUEST", "missing args.indexUrl or args.id")
        }
        return when (val result = PluginHost.installFromMarket(indexUrl, id)) {
            is PluginInstallResult.Success -> {
                val took = System.currentTimeMillis() - startedAt
                pluginOk(took, result.plugin.id, result.plugin.version)
            }
            is PluginInstallResult.Failure -> error(startedAt, result.code, result.message)
        }
    }

    fun rollback(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val id = args.arg("id")
        if (id == null) {
            return error(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        val plugin =
            PluginHost.rollbackPlugin(id)
                ?: return error(startedAt, "E_PLUGIN_FAILED", "no previous version: $id")
        return pluginOk(System.currentTimeMillis() - startedAt, plugin.id, plugin.version)
    }

    private fun pluginOk(
        took: Long,
        id: String,
        version: String,
    ): BridgeResponse {
        val pluginId = BridgeJson.str(id)
        val pluginVersion = BridgeJson.str(version)
        val revision = UiRegistry.snapshot().first
        return BridgeResponse.json(
            """{"ok":true,"tookMs":$took,"stateRevision":$revision,""" +
                """"plugin":{"id":$pluginId,"version":$pluginVersion}}""",
        )
    }

    private fun error(
        startedAt: Long,
        code: String,
        message: String,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        val escaped = BridgeJson.escape(message)
        return BridgeResponse.json(
            """{"ok":false,"tookMs":$took,"stateRevision":$revision,""" +
                """"error":{"code":"$code","message":"$escaped"}}""",
        )
    }

    private fun JsonObject?.arg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content
}
