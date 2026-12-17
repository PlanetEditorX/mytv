package com.mytvnode.node

import android.content.Context
import java.io.File

/**
 * 聚合服务的运行信息快照。
 *
 * 服务跑在 `:node` 独立进程里，UI 进程读不到它的内存状态（[NodeStatus] 是进程内的），
 * 所以这里把关键信息落到数据目录的一个小文件里，UI 侧读文件即可知道
 * 端口、启动时间、重启次数——用来在「聚合服务状态」页展示。
 *
 * 只写几行 key=value，不值得为此引入 JSON 依赖。
 */
object NodeRuntime {

    private const val FILE_NAME = "node-runtime.txt"

    /**
     * UI 层（ViewModel 之类）拿不到 Context，但一样要读这些落盘信息。
     * 由 [top.yogiczy.mytv.tv.NodeIntegration] 在启动时注入一次。
     */
    @Volatile
    private var appContext: Context? = null

    /** 由 [top.yogiczy.mytv.tv.NodeIntegration] 在主进程启动时注入一次 */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }
    /** 注入过就返回数据目录，否则 null（调用方自行降级） */
    internal fun attachedDataDir(): File? =
        appContext?.let { NodeProjectInstaller.dataDir(it) }

    /** 同模块内其它对象（规则统计的提示去重）需要 Context 时用 */
    internal fun attachedContext(): Context? = appContext

    private fun dirOf(context: Context?): File? =
        context?.let { NodeProjectInstaller.dataDir(it) } ?: attachedDataDir()

    data class Info(
        /** 服务自报的状态名，取值同 [NodeStatus.State] */
        val state: String = "",
        val port: Int = NodeStatus.DEFAULT_PORT,
        val pid: Int = 0,
        /** 本进程内的启动时间戳（毫秒），0 表示未知 */
        val startedAt: Long = 0L,
        /** 累计重启次数 */
        val restarts: Int = 0,
        /** 最后一次写入时间 */
        val updatedAt: Long = 0L,
    ) {
        fun uptimeMs(now: Long = System.currentTimeMillis()): Long =
            if (startedAt <= 0L || state != NodeStatus.State.RUNNING.name) 0L
            else (now - startedAt).coerceAtLeast(0L)
    }

    private fun file(context: Context) =
        File(NodeProjectInstaller.dataDir(context), FILE_NAME)

    /** 服务进程调用：把当前运行信息落盘（写失败不影响服务本身） */
    fun write(
        context: Context,
        state: NodeStatus.State,
        port: Int,
        restarts: Int,
        startedAt: Long,
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            file(context).writeText(
                buildString {
                    appendLine("state=${state.name}")
                    appendLine("port=$port")
                    appendLine("pid=${android.os.Process.myPid()}")
                    appendLine("startedAt=$startedAt")
                    appendLine("restarts=$restarts")
                    appendLine("updatedAt=$now")
                }
            )
        }
    }

    /** UI 进程调用：读取最近一次快照，文件不存在或损坏时返回 null */
    fun read(context: Context): Info? = runCatching {
        val f = file(context)
        if (!f.exists()) return null

        val map = f.readLines()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }
            .toMap()

        Info(
            state = map["state"].orEmpty(),
            port = map["port"]?.toIntOrNull() ?: NodeStatus.DEFAULT_PORT,
            pid = map["pid"]?.toIntOrNull() ?: 0,
            startedAt = map["startedAt"]?.toLongOrNull() ?: 0L,
            restarts = map["restarts"]?.toIntOrNull() ?: 0,
            updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L,
        )
    }.getOrNull()

    /**
     * 从服务落盘的频道清单里数频道数。
     *
     * 走文件而不是请求 `/interface.m3u`：32 位进程堆上限只有 256MB，
     * 之前用 HTTP 拉取再解析直接把进程撑爆过。这里逐行计数，内存占用恒定。
     *
     * 数的是 `interface.txt`——**隐藏规则生效前**的原始清单，用来和界面上的最终数量对照。
     */
    fun countChannels(context: Context): Int = countChannelsFrom(dirOf(context))

    /** 无 Context 版本（ViewModel 里用），未注入过上下文时返回 -1 */
    fun countChannels(): Int = countChannelsFrom(attachedDataDir())

    private fun countChannelsFrom(dir: File?): Int = runCatching {
        val f = File(dir ?: return -1, "interface.txt")
        if (!f.exists()) return -1

        var count = 0
        f.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val trimmed = line.trim()
                // TXT 格式里 `分组,#genre#` 是分组声明，不算频道
                if (trimmed.isEmpty() || trimmed.contains("#genre#")) return@forEach
                if (trimmed.contains(',')) count++
            }
        }
        count
    }.getOrDefault(-1)

    // ---------------------------------------------------------------- 抓源进度

    private const val PROGRESS_FILE = "node-progress.txt"

    /**
     * 抓源进度快照。
     *
     * 由 `bootstrap.mjs` 在 :node 进程里按上游日志行翻译后落盘，UI 进程读取。
     * 字段都是字符串/数字，解析失败一律降级为默认值，绝不抛。
     */
    data class Progress(
        /** boot / fetch / build / ready / fail */
        val stage: String = "boot",
        /** 人话说明，例如「抓取 咪咕视频」「生成分组 12：卫视」 */
        val detail: String = "",
        /** 本轮已生成的分组数（只有 build 阶段有意义） */
        val groups: Int = 0,
        /** 最近一个分组名 */
        val groupName: String = "",
        /** 最近一次汇总的频道数，0 表示日志里还没出现 */
        val channels: Int = 0,
        /** 最近一轮完整更新的耗时（秒），0 表示还没跑完过 */
        val durationSec: Int = 0,
        /** node 进程启动时间 */
        val bootAt: Long = 0L,
        /** 本轮抓源开始时间 */
        val roundAt: Long = 0L,
        /** 进入当前阶段的时间 */
        val stageAt: Long = 0L,
        val updatedAt: Long = 0L,
    ) {
        /** 本阶段已持续多久（毫秒）；时间戳异常时返回 0 */
        fun stageElapsedMs(now: Long = System.currentTimeMillis()): Long =
            if (stageAt <= 0L || now < stageAt) 0L else now - stageAt

        /** 本轮抓源已持续多久（毫秒） */
        fun roundElapsedMs(now: Long = System.currentTimeMillis()): Long =
            if (roundAt <= 0L || now < roundAt) 0L else now - roundAt

        val isReady: Boolean get() = stage == "ready"
        val isFailed: Boolean get() = stage == "fail"
    }

    private fun progressFile(dir: File) = File(dir, PROGRESS_FILE)

    /** 服务进程拉起前清掉上一轮的进度，避免 UI 读到「已就绪」的陈旧快照 */
    fun clearProgress(context: Context) {
        val dir = NodeProjectInstaller.dataDir(context)
        runCatching { progressFile(dir).delete() }
        runCatching { File(dir, "$PROGRESS_FILE.tmp").delete() }
    }

    /** UI 进程调用：读取抓源进度，文件不存在（还没开始写）或损坏时返回 null */
    fun readProgress(context: Context): Progress? = readProgressFrom(dirOf(context))

    /** 无 Context 版本（ViewModel / 加载文案里用） */
    fun readProgress(): Progress? = readProgressFrom(attachedDataDir())

    private fun readProgressFrom(dir: File?): Progress? = runCatching {
        val f = progressFile(dir ?: return null)
        if (!f.isFile) return null

        val map = f.readLines()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }
            .toMap()

        Progress(
            stage = map["stage"].orEmpty().ifEmpty { "boot" },
            detail = map["detail"].orEmpty(),
            groups = map["group"]?.toIntOrNull() ?: 0,
            groupName = map["groupName"].orEmpty(),
            channels = map["channels"]?.toIntOrNull() ?: 0,
            durationSec = map["durationSec"]?.toIntOrNull() ?: 0,
            bootAt = map["bootAt"]?.toLongOrNull() ?: 0L,
            roundAt = map["roundAt"]?.toLongOrNull() ?: 0L,
            stageAt = map["stageAt"]?.toLongOrNull() ?: 0L,
            updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L,
        )
    }.getOrNull()

    /**
     * 是否真的抓到过一份可用的播放列表。
     *
     * `interface.txt` 是上游先写 `.bak` 再 rename 的，所以「文件存在且不算太小」就说明
     * 上一轮确实跑完了——冷启动期间它要么不存在、要么是上一轮的旧内容，不能当成本轮结论。
     */
    fun hasPlaylist(context: Context): Boolean = runCatching {
        val dir = NodeProjectInstaller.dataDir(context)
        val f = File(dir, "interface.txt")
        f.isFile && f.length() > 1024
    }.getOrDefault(false)
}
