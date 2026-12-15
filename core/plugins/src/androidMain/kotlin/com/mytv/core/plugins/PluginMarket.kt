package com.mytv.core.plugins

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

sealed interface MarketLoadResult {
    data class Success(val index: MarketIndex) : MarketLoadResult

    data class Failure(
        val code: String,
        val message: String,
    ) : MarketLoadResult
}

/**
 * 插件市场 v1：拉取签名 `index.json` → 验签 → 下载 `.tvp` → 校验大小/sha256 → 交给 [PluginInstaller] 安装。
 * 索引签名载荷由 [MarketIndexCodec.signaturePayload] 定义，与 `plugin-cli index` 一致。
 */
class PluginMarket(
    private val context: Context,
    private val installer: PluginInstaller,
    private val verifier: (String, String) -> Boolean = { payload, signature ->
        installer.verifyPayload(payload, signature)
    },
) {
    fun loadIndex(indexUrl: String): MarketLoadResult =
        try {
            MarketLoadResult.Success(verifiedIndex(indexUrl))
        } catch (error: MarketException) {
            MarketLoadResult.Failure(error.code, error.message ?: "market error")
        } catch (error: Exception) {
            MarketLoadResult.Failure("E_OFFLINE", error.message ?: "index fetch failed")
        }

    /** 安装（或升级到）索引里该 id 的最高版本；包内签名仍由 [PluginInstaller] 二次校验。 */
    fun install(
        indexUrl: String,
        id: String,
    ): PluginInstallResult =
        when (val loaded = loadIndex(indexUrl)) {
            is MarketLoadResult.Success -> installEntry(loaded.index, indexUrl, id)
            is MarketLoadResult.Failure -> PluginInstallResult.Failure(loaded.code, loaded.message)
        }

    private fun installEntry(
        index: MarketIndex,
        indexUrl: String,
        id: String,
    ): PluginInstallResult {
        val entry =
            MarketIndexCodec.best(index, id)
                ?: return PluginInstallResult.Failure("E_PLUGIN_NOT_FOUND", "market has no plugin: $id")
        val file = File(context.cacheDir, "market-${System.currentTimeMillis()}.tvp")
        return try {
            download(URI(indexUrl).resolve(entry.download).toString(), file)
            verifyAndInstall(entry, file)
        } catch (error: Exception) {
            PluginInstallResult.Failure("E_OFFLINE", error.message ?: "download failed")
        } finally {
            file.delete()
        }
    }

    private fun verifyAndInstall(
        entry: MarketPlugin,
        file: File,
    ): PluginInstallResult {
        val bytes = file.readBytes()
        val checksum = sha256(bytes)
        return when {
            entry.size > 0 && bytes.size.toLong() != entry.size ->
                PluginInstallResult.Failure("E_MARKET_INTEGRITY", "size mismatch: ${bytes.size} != ${entry.size}")
            checksum != entry.sha256 ->
                PluginInstallResult.Failure("E_MARKET_INTEGRITY", "sha256 mismatch: $checksum")
            else -> installer.install(file)
        }
    }

    private fun verifiedIndex(indexUrl: String): MarketIndex {
        val index =
            MarketIndexCodec.parse(httpGet(indexUrl))
                ?: throw MarketException("E_MARKET_INVALID", "index parse failed")
        val signature =
            index.signature
                ?: throw MarketException("E_MARKET_SIG", "index missing signature")
        if (!verifier(MarketIndexCodec.signaturePayload(index), signature)) {
            throw MarketException("E_MARKET_SIG", "index signature verification failed")
        }
        return index
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        return try {
            if (connection.responseCode !in HTTP_OK_MIN..HTTP_OK_MAX) {
                error("HTTP ${connection.responseCode}")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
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

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class MarketException(
        val code: String,
        message: String,
    ) : Exception(message)

    private companion object {
        private const val TIMEOUT_MS = 15_000
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
    }
}
