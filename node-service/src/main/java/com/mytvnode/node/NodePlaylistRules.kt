package com.mytvnode.node

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 播放列表里「会让频道变少」的那几类配置的条数统计。
 *
 * 为什么单独做这个：聚合源首轮抓完动辄四五百条，隐藏规则一挂上去界面就只剩两百多个台，
 * 用户第一反应是「坏了」。实际情况是配置在按预期生效——但这个事实只写在管理台里，
 * 电视上没有任何地方能看出来。这里把条数摊开，让「少了的台去哪了」有据可查。
 *
 * 只读不算：本对象不写任何文件，也不改上游配置。
 *
 * 数据来源是上游的 `my-playlist-config.json`（默认配置档）。多配置档
 * （`my-playlist-config.<档名>.json`）只影响管理台里切档的用法，电视端始终用默认档。
 */
object NodePlaylistRules {

    private const val TAG = "NodePlaylistRules"
    private const val FILE = "my-playlist-config.json"

    /**
     * @param deletedGroups 整组删除的规则条数（`以*结尾` 的是前缀匹配，一条能盖住一组）
     * @param hiddenChannels 单频道隐藏的条数（`原始分组::频道ID`，换播放地址就失效）
     * @param hiddenRules 按名字长期屏蔽的条数（不绑 ID，换址/每日重建的赛事也盖得住）
     * @param keepRules 只保留规则的条数（配合 [keepRuleSources] 才生效）
     * @param keepRuleSources 只保留规则作用的来源数
     * @param disabledSources 本档禁用的源数（禁用的源整批频道都不出现）
     * @param hiddenCustomGroups 整组隐藏的自定义分组数
     */
    data class Counts(
        val deletedGroups: Int = 0,
        val hiddenChannels: Int = 0,
        val hiddenRules: Int = 0,
        val keepRules: Int = 0,
        val keepRuleSources: Int = 0,
        val disabledSources: Int = 0,
        val hiddenCustomGroups: Int = 0,
    ) {
        /** 真正会减少频道数的规则条数。只保留规则没勾来源时上游不生效，这里也不算 */
        val effectiveTotal: Int
            get() = deletedGroups + hiddenChannels + hiddenRules +
                    (if (keepRuleSources > 0) keepRules else 0) + disabledSources

        val isEmpty: Boolean get() = effectiveTotal == 0

        /** 用于「同一条提示只弹一次」的签名：条数变了才重新提示 */
        val signature: String
            get() = "$deletedGroups/$hiddenChannels/$hiddenRules/${if (keepRuleSources > 0) keepRules else 0}/$disabledSources"

        /** 一行说明，塞进 Snackbar */
        fun describe(): String = buildList {
            if (deletedGroups > 0) add("删除 ${deletedGroups} 个分组")
            if (hiddenChannels > 0) add("隐藏 ${hiddenChannels} 个频道")
            if (hiddenRules > 0) add("名字屏蔽 ${hiddenRules} 条")
            if (keepRuleSources > 0 && keepRules > 0) add("只保留 ${keepRules} 条（${keepRuleSources} 个来源）")
            if (disabledSources > 0) add("禁用 ${disabledSources} 个源")
            if (hiddenCustomGroups > 0) add("隐藏 ${hiddenCustomGroups} 个分组")
        }.joinToString("、")
    }

    private fun configFile(context: Context) =
        File(NodeProjectInstaller.dataDir(context), FILE)

    private fun configFile(dir: File) = File(dir, FILE)

    /** 读条数。没有配置文件（全新安装、还没配过任何东西）时返回空统计而不是 null */
    fun readCounts(context: Context): Counts = readCountsFrom(configFile(context))

    /** 无 Context 版本（ViewModel 里用） */
    fun readCounts(): Counts =
        readCountsFrom(NodeRuntime.attachedDataDir()?.let { configFile(it) })

    private fun readCountsFrom(f: File?): Counts = runCatching {
        if (f == null || !f.isFile) return Counts()

        val json = JSONObject(f.readText())

        Counts(
            deletedGroups = json.optJSONArray("deletedGroups")?.length() ?: 0,
            hiddenChannels = json.optJSONArray("hiddenChannels")?.length() ?: 0,
            hiddenRules = json.optJSONArray("hiddenRules")?.length() ?: 0,
            keepRules = json.optJSONArray("keepRules")?.length() ?: 0,
            keepRuleSources = json.optJSONArray("keepRuleSources")?.length() ?: 0,
            disabledSources = json.optJSONArray("disabledSources")?.length() ?: 0,
            hiddenCustomGroups = runCatching {
                val groups = json.optJSONArray("customGroups") ?: return@runCatching 0
                var hidden = 0
                for (i in 0 until groups.length()) {
                    if (groups.optJSONObject(i)?.optBoolean("hidden", false) == true) hidden++
                }
                hidden
            }.getOrDefault(0),
        )
    }.getOrElse {
        Log.w(TAG, "读取播放列表配置失败（规则统计按空处理）", it)
        Counts()
    }

    /** 配置文件最后修改时间，用于判断「规则是不是刚改过」 */
    fun configModifiedAt(context: Context): Long = runCatching {
        configFile(context).lastModified()
    }.getOrDefault(0L)

    // ------------------------------------------------------------ 提示去重

    private const val PREF = "node_playlist_rules"
    private const val KEY_HINTED = "hinted_signature"

    /**
     * 上一次弹过提示的规则签名。
     *
     * 同一条规则不该每次开机都念一遍——只有条数变了（用户确实动过规则）才值得再说一次。
     * 这份偏好设置放在 :node 与主进程共用的默认 SP 里，跨进程一致。
     */
    fun lastHintedSignature(context: Context): String =
        prefs(context).getString(KEY_HINTED, "").orEmpty()

    fun markHinted(context: Context, signature: String) {
        prefs(context).edit().putString(KEY_HINTED, signature).apply()
    }

    /** 无 Context 版本；上下文还没注入时按「没提示过」处理 */
    fun lastHintedSignature(): String =
        NodeRuntime.attachedContext()?.let { lastHintedSignature(it) }.orEmpty()

    fun markHinted(signature: String) {
        NodeRuntime.attachedContext()?.let { markHinted(it, signature) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
