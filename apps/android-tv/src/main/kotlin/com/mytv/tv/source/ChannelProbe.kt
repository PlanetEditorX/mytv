package com.mytv.tv.source

import android.content.SharedPreferences
import android.util.Log
import com.mytv.core.model.Channel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 启动频道预检：只探测前 N 个频道，能拉到 HLS 清单的排前面，失效的排最后。
 * 只调整顺序、不删频道；同一 URL 的结果缓存 6 小时。
 */
internal class ChannelProbe(
    private val prefs: SharedPreferences,
    private val fetch: (String, Int) -> String,
) {
    fun probeAndReorder(
        channels: List<Channel>,
        limit: Int = PROBE_LIMIT,
    ): List<Channel> {
        if (channels.size <= 1) {
            return channels
        }
        val subset = channels.take(limit)
        val rest = channels.drop(limit)
        val working = mutableListOf<Channel>()
        val dead = mutableListOf<Channel>()
        val pool = Executors.newFixedThreadPool(PROBE_PARALLEL)
        try {
            val futures = subset.map { channel -> pool.submit<Boolean> { isReachable(channel) } }
            subset.forEachIndexed { index, channel ->
                val ok = runCatching { futures[index].get(PROBE_WAIT_SEC, TimeUnit.SECONDS) }.getOrDefault(true)
                if (ok) working += channel else dead += channel
            }
        } finally {
            pool.shutdownNow()
        }
        Log.i(TAG, "channel probe: working=${working.size} dead=${dead.size} rest=${rest.size}")
        return working + rest + dead
    }

    private fun isReachable(channel: Channel): Boolean {
        val urls = channel.lines.map { it.url }.filter { it.startsWith("http", true) }.take(LINES_PER_CHANNEL)
        var reachable = urls.none { it.contains(".m3u8", true) }
        for (url in urls) {
            if (reachable) {
                break
            }
            reachable = cached(url) ?: probe(url)
        }
        return reachable
    }

    private fun probe(url: String): Boolean {
        val ok =
            runCatching {
                val text = fetch(url, TIMEOUT_MS)
                text.contains("#EXTM3U") || text.contains("#EXTINF")
            }.getOrDefault(false)
        prefs.edit().putString(key(url), "${if (ok) 1 else 0}|${System.currentTimeMillis()}").apply()
        return ok
    }

    private fun cached(url: String): Boolean? {
        val raw = prefs.getString(key(url), null) ?: return null
        val parts = raw.split('|')
        val ok = parts.getOrNull(0)?.toIntOrNull()
        val at = parts.getOrNull(1)?.toLongOrNull()
        val fresh = ok != null && at != null && System.currentTimeMillis() - at <= CACHE_TTL_MS
        return if (fresh) ok == 1 else null
    }

    private fun key(url: String): String = "probe:${url.hashCode()}"

    companion object {
        private const val TAG = "MYTV_SOURCE"
        private const val PROBE_LIMIT = 24
        private const val PROBE_PARALLEL = 6
        private const val LINES_PER_CHANNEL = 2
        private const val TIMEOUT_MS = 2_500
        private const val PROBE_WAIT_SEC = 5L
        private const val CACHE_TTL_MS = 6 * 60 * 60 * 1_000L
    }
}
