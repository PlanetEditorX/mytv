package com.mytv.tv.bridge

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 诊断包：manifest.json + 固定 7 类文件，manifest 记录大小与 sha256。
 * 脱敏由调用方完成（URL 只保留 scheme+host+path，token/配对码不写入）。
 */
object DiagnosticsBundle {
    fun zip(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun fileEntry(
        name: String,
        content: ByteArray,
    ): String {
        val sha = sha256(content)
        return """{"name":"$name","bytes":${content.size},"sha256":"$sha"}"""
    }

    fun redactUrl(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) {
            return "<redacted>"
        }
        val scheme = url.substring(0, schemeEnd)
        val rest = url.substring(schemeEnd + 3)
        val host = rest.substringBefore('/').substringBefore('?')
        val path = rest.removePrefix(host).substringBefore('?')
        return if (path.isEmpty() || path == "/") "$scheme://$host" else "$scheme://$host$path"
    }

    private fun sha256(content: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
