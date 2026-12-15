package com.mytv.tv.bridge

import android.os.Build
import androidx.activity.ComponentActivity
import com.mytv.core.protocol.EventDto
import com.mytv.feature.live.LiveSession
import java.util.Locale

/**
 * 诊断包（zip）组装：state/ui-tree/events/timeline/config/network + manifest。
 *
 * 从 BridgeController 拆出，避免控制器继续膨胀；JSON 快照由调用方以 lambda 提供，
 * 保证 state/ui-tree 与在线接口完全同源。
 */
class BridgeDiagnostics(
    private val activity: ComponentActivity,
    private val session: LiveSession,
    private val stateJson: () -> String,
    private val uiTreeJson: () -> String,
    private val encodeEvent: (EventDto) -> String,
    private val sourceDescription: () -> String,
) {
    fun bundle(): ByteArray {
        val events = session.events(0, MAX_BUNDLE_EVENTS)
        val files = linkedMapOf<String, ByteArray>()
        files["state.json"] = stateJson().toByteArray(Charsets.UTF_8)
        files["ui-tree.json"] = uiTreeJson().toByteArray(Charsets.UTF_8)
        files["events.jsonl"] = events.joinToString("\n") { encodeEvent(it) }.toByteArray(Charsets.UTF_8)
        files["timeline.json"] = timelineJson(events).toByteArray(Charsets.UTF_8)
        files["config.redacted.json"] = configJson().toByteArray(Charsets.UTF_8)
        files["network.json"] = NETWORK_JSON.toByteArray(Charsets.UTF_8)

        val entries = files.entries.joinToString(",") { DiagnosticsBundle.fileEntry(it.key, it.value) }
        val manifest = manifestJson(entries)
        val all = LinkedHashMap<String, ByteArray>()
        all["manifest.json"] = manifest.toByteArray(Charsets.UTF_8)
        all.putAll(files)
        return DiagnosticsBundle.zip(all)
    }

    private fun manifestJson(entries: String): String {
        val packageInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val metrics = activity.resources.displayMetrics
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val version = BridgeJson.str(packageInfo.versionName)
        return buildString {
            append("{\"ts\":${System.currentTimeMillis()}")
            append(",\"app\":{\"version\":$version,\"buildType\":\"debug\",\"buildId\":\"dev\"}")
            append(",\"device\":{\"model\":${BridgeJson.str(Build.MODEL)}")
            append(",\"sdkInt\":${Build.VERSION.SDK_INT},\"abi\":${BridgeJson.str(abi)}")
            append(",\"screen\":{\"w\":${metrics.widthPixels},\"h\":${metrics.heightPixels}")
            append(",\"densityDpi\":${metrics.densityDpi}}")
            append(",\"locale\":${BridgeJson.str(Locale.getDefault().toString())}}")
            append(",\"files\":[$entries]}")
        }
    }

    private fun timelineJson(events: List<EventDto>): String {
        val lines =
            events.filter { it.event.startsWith("live.") }.map { event ->
                buildString {
                    append("{\"ts\":${event.ts},\"event\":${BridgeJson.str(event.event)}")
                    append(",\"channelId\":${BridgeJson.str(event.channelId)}")
                    append(",\"lineId\":${BridgeJson.str(event.lineId)}")
                    append(",\"cause\":${BridgeJson.str(event.cause)}")
                    append(",\"errorCode\":${BridgeJson.str(event.errorCode)}}")
                }
            }
        return lines.joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    private fun configJson(): String {
        val channels = session.state.channels
        val samples =
            channels.take(MAX_CONFIG_SAMPLES).joinToString(",") { channel ->
                val id = BridgeJson.str(channel.id)
                val name = BridgeJson.str(channel.name)
                """{"id":$id,"name":$name,"lines":${channel.lineCount}}"""
            }
        return buildString {
            append("{\"playlist\":{\"source\":${BridgeJson.str(sourceDescription())}")
            append(",\"channels\":${channels.size}}")
            append(",\"channels\":[$samples]")
            append(",\"redaction\":\"url 仅保留 scheme+host+path；不含 token/配对码\"}")
        }
    }

    private companion object {
        private const val MAX_BUNDLE_EVENTS = 500
        private const val MAX_CONFIG_SAMPLES = 20
        private const val NETWORK_JSON = "{\"online\":true,\"type\":\"unknown\",\"probes\":[]}"
    }
}
