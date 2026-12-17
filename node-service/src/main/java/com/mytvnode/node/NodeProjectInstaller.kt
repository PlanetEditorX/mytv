package com.mytvnode.node

import android.content.Context
import android.util.Log
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 把 APK 里 assets/nodejs-project.zip 解包到 filesDir/node-project。
 *
 * 只在「首次安装」或「APK 版本变了」时解包一次；数据目录（iptv-data）独立，
 * 重新解包不会丢用户配置和频道缓存。
 */
internal object NodeProjectInstaller {

    private const val TAG = "NodeProjectInstaller"
    private const val ASSET_ZIP = "nodejs-project.zip"
    private const val MARKER = ".installed-version"

    fun projectDir(context: Context): File = File(context.filesDir, "node-project")

    fun dataDir(context: Context): File = File(context.filesDir, "iptv-data")

    /**
     * 确保源码已解包，返回源码目录。
     * @throws IllegalStateException 解包失败
     */
    fun ensure(context: Context): File {
        val dir = projectDir(context)
        val dataDir = dataDir(context)
        dataDir.mkdirs()

        // 指纹必须能区分「同一个 versionName 的两次构建」。只取 versionName 的话，
        // 每次编译它都是 1.0.0，覆盖安装后会被判定为「已是最新」而跳过解包，
        // 结果设备上永远跑着首次安装时那版聚合服务代码。
        // 用 lastUpdateTime 兜住：每次安装 APK 都会变，重启不变。
        val versionTag = runCatching {
            @Suppress("DEPRECATION")
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            "${pi.versionName}@${pi.lastUpdateTime}"
        }.getOrNull() ?: "unknown"

        val marker = File(dir, MARKER)
        val installed = marker.takeIf { it.isFile }?.readText()?.trim()
        val entry = File(dir, "app.js")

        if (installed == versionTag && entry.isFile) {
            Log.i(TAG, "源码已是最新（$versionTag），跳过解包")
            return dir
        }

        Log.i(TAG, "解包聚合服务源码 -> ${dir.absolutePath}")

        // 版本变了：整体重解，避免旧文件残留（数据目录不受影响）
        if (dir.exists()) dir.deleteRecursively()
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IllegalStateException("无法创建源码目录: ${dir.absolutePath}")
        }

        val canonicalRoot = dir.canonicalFile
        context.assets.open(ASSET_ZIP).use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                var count = 0
                while (true) {
                    val e = zip.nextEntry ?: break
                    val outFile = File(dir, e.name)
                    // 防 zip-slip
                    if (!outFile.canonicalPath.startsWith(canonicalRoot.path + File.separator) &&
                        outFile.canonicalPath != canonicalRoot.path
                    ) {
                        throw IllegalStateException("非法压缩包条目: ${e.name}")
                    }
                    if (e.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { zip.copyTo(it, 64 * 1024) }
                        count++
                    }
                    zip.closeEntry()
                }
                Log.i(TAG, "解包完成，共 $count 个文件")
            }
        }

        // node 会用到 tmp 目录
        File(dir, "tmp").mkdirs()
        marker.writeText(versionTag)

        if (!entry.isFile) throw IllegalStateException("源码包缺少 app.js")
        return dir
    }

    /** 清除已解包的源码（下次启动会重新解包），数据目录保留。 */
    fun reset(context: Context) {
        projectDir(context).deleteRecursively()
    }

    fun installedVersion(context: Context): String? =
        File(projectDir(context), MARKER).takeIf { it.isFile }?.readText()?.trim()
}
