package com.mytvnode.node

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * 聚合服务项目热更新：从 `market/node-project.json` 取上游打包好的 patched 源码，
 * 校验 sha256 后覆盖 `filesDir/node-project`（保留 node_modules 与 iptv-data），重启 :node。
 *
 * 依赖（package.json dependencies）变化时不热更——设备上没有 npm，只能重装 APK。
 */
object NodeUpdater {
    private const val TAG = "NodeUpdater"
    private const val MANIFEST_RAW =
        "https://raw.githubusercontent.com/PlanetEditorX/mytv/main/market/node-project.json"
    private const val MANIFEST_CDN =
        "https://cdn.jsdelivr.net/gh/PlanetEditorX/mytv@main/market/node-project.json"
    private const val AUTO_PREFS = "node_service_auto"
    private const val KEY_LAST_CHECK = "lastCheckAt"
    private const val AUTO_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val TIMEOUT_MS = 15_000
    private const val BYTES_PER_KB = 1024L

    data class UpdateInfo(
        val tag: String,
        val version: String,
        val depsHash: String,
        val sha256: String,
        val size: Long,
        val url: String,
    )

    data class Result(
        val updated: Boolean,
        val tag: String,
        val message: String,
    )

    /** 已安装项目的 package.json version；项目未解包时为 null。 */
    fun installedVersion(context: Context): String? =
        runCatching {
            File(NodeProjectInstaller.projectDir(context), "package.json")
                .takeIf { it.isFile }
                ?.readText()
                ?.let { JSONObject(it).optString("version").ifBlank { null } }
        }.getOrNull()

    /** 已安装项目的依赖签名，用于判断热更后 node_modules 是否还能复用。 */
    fun installedDepsHash(context: Context): String? =
        runCatching {
            File(NodeProjectInstaller.projectDir(context), "package.json")
                .takeIf { it.isFile }
                ?.readText()
                ?.let(::depsHash)
        }.getOrNull()

    /** 启动时自动检查：默认 24 小时一次，force=true 时忽略间隔（AI/手动触发）。 */
    fun autoUpdate(
        context: Context,
        force: Boolean = false,
    ): Result {
        val prefs = context.getSharedPreferences(AUTO_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < AUTO_INTERVAL_MS) {
            return Result(false, installedVersion(context).orEmpty(), "未到检查间隔")
        }
        val info = check(context)
        if (info == null) {
            prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
            return Result(false, installedVersion(context).orEmpty(), "获取更新清单失败")
        }
        val installed = installedVersion(context)
        if (installed == info.version) {
            prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
            return Result(false, info.version, "已是最新 v${info.version}")
        }
        val result = update(context, info)
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        return result
    }

    fun check(context: Context): UpdateInfo? {
        val text = fetch(MANIFEST_RAW) ?: fetch(MANIFEST_CDN) ?: return null
        return runCatching {
            val json = JSONObject(text)
            UpdateInfo(
                tag = json.optString("tag"),
                version = json.optString("version"),
                depsHash = json.optString("depsHash"),
                sha256 = json.optString("sha256"),
                size = json.optLong("size"),
                url = json.optString("url"),
            )
        }.getOrNull()?.takeIf { it.version.isNotBlank() && it.url.isNotBlank() }
    }

    fun update(
        context: Context,
        info: UpdateInfo,
    ): Result {
        val projectDir = NodeProjectInstaller.projectDir(context)
        val currentDeps = installedDepsHash(context)
        if (currentDeps != null && info.depsHash.isNotBlank() && currentDeps != info.depsHash) {
            return Result(false, info.version, "依赖已变化，需重装 APK（${info.tag}）")
        }
        val staging = File(context.filesDir, "node-project-staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) {
            return Result(false, info.version, "无法创建热更临时目录")
        }
        val zipFile = File(context.filesDir, "node-project-update.zip")
        return try {
            download(info.url, zipFile, info.sha256, info.size)
            unzip(zipFile, staging)
            val newDeps = File(staging, "package.json").takeIf { it.isFile }?.readText()?.let(::depsHash)
            if (currentDeps != null && newDeps != null && currentDeps != newDeps) {
                return Result(false, info.version, "新版本依赖不一致，需重装 APK")
            }
            if (!File(staging, "app.js").isFile || !File(staging, "bootstrap.mjs").isFile) {
                return Result(false, info.version, "更新包缺少 app.js/bootstrap.mjs")
            }
            replaceProject(projectDir, staging)
            staging.deleteRecursively()
            NodeServerService.stop(context)
            Thread.sleep(RESTART_DELAY_MS)
            if (NodeStatus.enabled(context)) {
                NodeServerService.start(context)
            }
            Log.i(TAG, "聚合服务已热更到 ${info.tag}")
            Result(true, info.version, "已更新到 ${info.tag}，服务重启中")
        } catch (error: Exception) {
            Log.w(TAG, "hot update failed: ${error.message}")
            Result(false, info.version, "更新失败：${error.message ?: error.javaClass.simpleName}")
        } finally {
            zipFile.delete()
        }
    }

    // ------------------------------------------------------------------ IO

    private fun fetch(url: String): String? =
        runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            try {
                if (connection.responseCode != HTTP_OK) {
                    return null
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()

    private fun download(
        url: String,
        target: File,
        expectedSha: String,
        expectedSize: Long,
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode != HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) {
                            break
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        total += read
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha.isNotBlank() && !actual.equals(expectedSha, ignoreCase = true)) {
                throw IOException("sha256 不匹配")
            }
            if (expectedSize > 0 && total != expectedSize) {
                throw IOException("大小不匹配（${total / BYTES_PER_KB}KB）")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun unzip(
        zipFile: File,
        dest: File,
    ) {
        val root = dest.canonicalFile
        zipFile.inputStream().buffered().use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val out = File(dest, entry.name)
                    if (!out.canonicalPath.startsWith(root.path + File.separator) &&
                        out.canonicalPath != root.path
                    ) {
                        throw IOException("非法压缩包条目：${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it, ZIP_BUFFER_BYTES) }
                    }
                    zip.closeEntry()
                }
            }
        }
    }

    /** 用 staging 覆盖项目目录，保留 node_modules 与 tmp。 */
    private fun replaceProject(
        projectDir: File,
        staging: File,
    ) {
        projectDir.mkdirs()
        projectDir.listFiles()?.forEach { file ->
            if (file.name != "node_modules" && file.name != "tmp") {
                file.deleteRecursively()
            }
        }
        staging.listFiles()?.forEach { file ->
            if (file.name == "node_modules" || file.name == "tmp") {
                return@forEach
            }
            val target = File(projectDir, file.name)
            if (file.isDirectory) {
                file.copyRecursively(target, overwrite = true)
            } else {
                file.copyTo(target, overwrite = true)
            }
        }
    }

    // ------------------------------------------------------------------ deps

    /** 依赖签名：dependencies/optionalDependencies 按 key 排序后拼接再 sha256。 */
    fun depsHash(packageJson: String): String? =
        runCatching {
            val json = JSONObject(packageJson)
            val deps = json.optJSONObject("dependencies")
            val optional = json.optJSONObject("optionalDependencies")
            val keys = sortedSetOf<String>()
            deps?.keys()?.forEach { keys.add(it) }
            optional?.keys()?.forEach { keys.add(it) }
            val canonical =
                keys.joinToString(";") { key ->
                    val value = deps?.optString(key).orEmpty().ifEmpty { optional?.optString(key).orEmpty() }
                    "$key=$value"
                }
            MessageDigest
                .getInstance("SHA-256")
                .digest(canonical.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.getOrNull()

    private const val HTTP_OK = 200
    private const val RESTART_DELAY_MS = 1_000L
    private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
    private const val ZIP_BUFFER_BYTES = 64 * 1024
}
