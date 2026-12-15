package com.mytv.core.plugins

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipFile

data class InstalledPlugin(
    val id: String,
    val name: String,
    val version: String,
    val signatureValid: Boolean,
    val enabled: Boolean,
    val path: String,
)

sealed interface PluginInstallResult {
    data class Success(val plugin: InstalledPlugin) : PluginInstallResult

    data class Failure(
        val code: String,
        val message: String,
    ) : PluginInstallResult
}

/**
 * .tvp 安装：解包 → 校验 contentHash → Ed25519 验签 → 原子落盘。
 * contentHash 口径与 plugin-cli pack 一致：除 manifest.json 外全部文件，
 * 按包内路径排序后累加 "name\0sha256\n"，再取 sha256。
 */
class PluginInstaller(
    private val context: Context,
    private val trustedKeysPem: List<String>,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    private val root: File = File(context.filesDir, "plugins")

    fun list(): List<InstalledPlugin> {
        val pluginDirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return pluginDirs
            .mapNotNull { pluginDir ->
                val versions = pluginDir.listFiles()?.filter { it.isDirectory } ?: return@mapNotNull null
                val latest = versions.maxByOrNull { it.lastModified() } ?: return@mapNotNull null
                readMeta(latest)
            }
            .sortedBy { it.name }
    }

    fun install(zipFile: File): PluginInstallResult {
        val tempDir = File(context.cacheDir, "plugin-install-${System.currentTimeMillis()}")
        return try {
            tempDir.mkdirs()
            val entries = unzip(zipFile, tempDir)
            validateAndInstall(entries, tempDir)
        } catch (error: Exception) {
            PluginInstallResult.Failure("E_PLUGIN_FAILED", error.message ?: "install failed")
        } finally {
            if (tempDir.exists()) {
                tempDir.deleteRecursively()
            }
        }
    }

    private fun validateAndInstall(
        entries: Map<String, ByteArray>,
        tempDir: File,
    ): PluginInstallResult {
        val manifestBytes = entries[MANIFEST]
        if (manifestBytes == null) {
            return PluginInstallResult.Failure("E_PLUGIN_FAILED", "missing manifest.json")
        }
        val manifest = json.parseToJsonElement(manifestBytes.decodeToString()) as? JsonObject
        if (manifest == null) {
            return PluginInstallResult.Failure("E_PLUGIN_FAILED", "manifest is not an object")
        }

        val id = manifest.stringOrNull("id")
        val version = manifest.stringOrNull("version")
        if (id == null || version == null) {
            return PluginInstallResult.Failure("E_PLUGIN_FAILED", "manifest missing id/version")
        }
        val name = manifest.stringOrNull("name") ?: id
        val entryName = manifest.stringOrNull("entry") ?: "main.js"
        if (!entries.containsKey(entryName)) {
            return PluginInstallResult.Failure("E_PLUGIN_FAILED", "missing entry $entryName")
        }

        val declaredHash = manifest.stringOrNull("contentHash")
        if (declaredHash == null) {
            return PluginInstallResult.Failure("E_PLUGIN_INVALID_SIG", "missing contentHash")
        }
        val actualHash = contentHash(entries.filterKeys { it != MANIFEST })
        if (declaredHash != actualHash) {
            val message = "contentHash mismatch: declared=$declaredHash actual=$actualHash"
            return PluginInstallResult.Failure("E_PLUGIN_INVALID_SIG", message)
        }

        val signature = manifest.stringOrNull("signature")
        if (signature == null) {
            return PluginInstallResult.Failure("E_PLUGIN_INVALID_SIG", "missing signature")
        }
        if (!verify("$id@$version#$actualHash", signature)) {
            return PluginInstallResult.Failure("E_PLUGIN_INVALID_SIG", "signature verification failed")
        }

        return moveIntoPlace(tempDir, id, name, version)
    }

    private fun moveIntoPlace(
        tempDir: File,
        id: String,
        name: String,
        version: String,
    ): PluginInstallResult {
        val target = File(File(root, id), version)
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!tempDir.renameTo(target)) {
            tempDir.copyRecursively(target, overwrite = true)
            tempDir.deleteRecursively()
        }
        writeMeta(target, InstalledPlugin(id, name, version, signatureValid = true, enabled = true, path = target.path))
        val installed = readMeta(target)
        if (installed == null) {
            return PluginInstallResult.Failure("E_PLUGIN_FAILED", "meta write failed")
        }
        return PluginInstallResult.Success(installed)
    }

    fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        val pluginDir = File(root, id)
        val versions = pluginDir.listFiles()?.filter { it.isDirectory } ?: return
        versions.forEach { versionDir ->
            val existing = readMeta(versionDir)
            if (existing != null) {
                writeMeta(versionDir, existing.copy(enabled = enabled))
            }
            val flag = File(versionDir, ".disabled")
            if (enabled) {
                flag.delete()
            } else {
                flag.createNewFile()
            }
        }
    }

    /** 最新版本目录（含 main.js 与 manifest.json）。 */
    fun latestDir(id: String): File? {
        val versions = File(root, id).listFiles()?.filter { it.isDirectory } ?: return null
        return versions.maxByOrNull { it.lastModified() }
    }

    /** 已安装版本（按修改时间倒序，第一个即 latestDir）。 */
    fun versions(id: String): List<InstalledPlugin> {
        val dirs = File(root, id).listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.sortedByDescending { it.lastModified() }.mapNotNull { readMeta(it) }
    }

    /**
     * 回滚到上一个版本：把当前版本的修改时间压到上一个版本之前，
     * 再把上一个版本更新时间戳，[latestDir] / [list] 就会选回旧版本。
     */
    fun rollback(id: String): InstalledPlugin? {
        val dirs = File(root, id).listFiles()?.filter { it.isDirectory } ?: return null
        if (dirs.size < 2) {
            return null
        }
        val sorted = dirs.sortedByDescending { it.lastModified() }
        val previous = sorted[1]
        val previousPlugin = readMeta(previous) ?: return null
        sorted[0].setLastModified(previous.lastModified() - ROLLBACK_SHIFT_MS)
        previous.setLastModified(System.currentTimeMillis())
        return previousPlugin
    }

    /** 供市场索引验签复用（载荷与签名格式同 manifest 验签）。 */
    fun verifyPayload(
        payload: String,
        signature: String,
    ): Boolean = verify(payload, signature)

    /** manifest 里声明的网络白名单。 */
    fun allowedDomains(id: String): List<String> {
        val dir = latestDir(id) ?: return emptyList()
        val manifest = File(dir, MANIFEST)
        if (!manifest.isFile) {
            return emptyList()
        }
        val obj = runCatching { json.parseToJsonElement(manifest.readText()) as JsonObject }.getOrNull()
        if (obj == null) {
            return emptyList()
        }
        val permissions = obj["permissions"] as? JsonObject ?: return emptyList()
        val network = permissions["network"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return network.mapNotNull { it.jsonPrimitive.content }
    }

    fun uninstall(id: String) {
        File(root, id).deleteRecursively()
    }

    private fun unzip(
        zipFile: File,
        targetDir: File,
    ): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipFile(zipFile).use { zip ->
            val zipEntries = zip.entries()
            while (zipEntries.hasMoreElements()) {
                val entry = zipEntries.nextElement()
                if (entry.isDirectory) {
                    continue
                }
                val name = entry.name.removePrefix("./")
                if (name.contains("..")) {
                    continue
                }
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val out = File(targetDir, name)
                out.parentFile?.mkdirs()
                out.writeBytes(bytes)
                result[name] = bytes
            }
        }
        return result
    }

    private fun contentHash(files: Map<String, ByteArray>): String {
        val lines =
            files.keys.sorted().joinToString("") { name ->
                "$name\u0000${sha256(files.getValue(name))}\n"
            }
        return sha256(lines.toByteArray(Charsets.UTF_8))
    }

    private fun verify(
        payload: String,
        signature: String,
    ): Boolean {
        if (!signature.startsWith("ed25519:")) {
            return false
        }
        val raw = Base64.getDecoder().decode(signature.removePrefix("ed25519:"))
        return trustedKeysPem.any { pem -> verifyWithKey(pem, payload, raw) }
    }

    private fun verifyWithKey(
        rawKeyBase64: String,
        payload: String,
        signature: ByteArray,
    ): Boolean =
        runCatching {
            val rawKey = Base64.getDecoder().decode(rawKeyBase64)
            val keySpec =
                EdDSAPublicKeySpec(rawKey, EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519))
            val publicKey = EdDSAPublicKey(keySpec)
            val engine = EdDSAEngine(MessageDigest.getInstance("SHA-512"))
            engine.initVerify(publicKey)
            engine.update(payload.toByteArray(Charsets.UTF_8))
            engine.verify(signature)
        }.getOrDefault(false)

    private fun writeMeta(
        dir: File,
        plugin: InstalledPlugin,
    ) {
        val meta =
            """{"id":"${plugin.id}","name":"${plugin.name}","version":"${plugin.version}",""" +
                """"signatureValid":${plugin.signatureValid},"enabled":${plugin.enabled},""" +
                """"path":"${plugin.path}"}"""
        File(dir, META).writeText(meta)
    }

    private fun readMeta(dir: File): InstalledPlugin? {
        val meta = File(dir, META)
        if (!meta.isFile) {
            return null
        }
        val obj = runCatching { json.parseToJsonElement(meta.readText()) as JsonObject }.getOrNull()
        if (obj == null) {
            return null
        }
        val id = obj.stringOrNull("id") ?: return null
        return InstalledPlugin(
            id = id,
            name = obj.stringOrNull("name") ?: "",
            version = obj.stringOrNull("version") ?: "",
            signatureValid = obj.stringOrNull("signatureValid")?.toBoolean() ?: false,
            enabled = obj.stringOrNull("enabled")?.toBoolean() ?: true,
            path = dir.path,
        )
    }

    private fun JsonObject.stringOrNull(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MANIFEST = "manifest.json"
        private const val META = "mytv-meta.json"
        private const val ROLLBACK_SHIFT_MS = 1_000L
    }
}
