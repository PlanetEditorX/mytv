package com.mytv.tv.source

import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 主动探测全部频道源：并行拉取清单并统计 #EXTINF 行数，结果写回 SourceRegistry。
 * 内置源走镜像/缓存链路（与启动加载一致），自定义源直接抓取。
 */
internal class SourceProbe(
    private val fetchBuiltin: (SourceEntry) -> String?,
    private val fetchCustom: (String) -> String?,
) {
    fun probeAll(registry: SourceRegistry): List<SourceEntry> {
        val entries = registry.snapshot()
        if (entries.isEmpty()) {
            return entries
        }
        val pool = Executors.newFixedThreadPool(entries.size.coerceAtMost(PROBE_PARALLEL))
        val now = System.currentTimeMillis()
        try {
            val futures =
                entries.map { entry ->
                    pool.submit<Unit> {
                        val text =
                            runCatching {
                                if (entry.builtin) fetchBuiltin(entry) else fetchCustom(entry.url)
                            }.getOrNull()
                        val count = if (text != null && text.contains("#EXTINF")) countChannels(text) else 0
                        registry.recordProbe(entry.url, count > 0, count, now)
                        Log.i(TAG, "probe ${entry.name}: ok=${count > 0} channels=$count")
                    }
                }
            futures.forEach { future -> runCatching { future.get(PROBE_WAIT_SEC, TimeUnit.SECONDS) } }
        } finally {
            pool.shutdownNow()
        }
        return registry.snapshot()
    }

    private fun countChannels(text: String): Int =
        text.lineSequence().count { it.trim().startsWith("#EXTINF", ignoreCase = true) }

    companion object {
        private const val TAG = "MYTV_SOURCE"
        private const val PROBE_PARALLEL = 4
        private const val PROBE_WAIT_SEC = 20L
    }
}
