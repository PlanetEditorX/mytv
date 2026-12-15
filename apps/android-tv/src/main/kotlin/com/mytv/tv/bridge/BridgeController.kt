package com.mytv.tv.bridge

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import com.mytv.core.diagnostics.AiBridgeDefaults
import com.mytv.core.live.SupervisorPhase
import com.mytv.core.plugins.PluginInstallResult
import com.mytv.core.protocol.EventDto
import com.mytv.core.protocol.ProtocolJson
import com.mytv.feature.live.LiveSession
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.live.LiveController
import com.mytv.tv.plugin.HttpHostBridge
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.plugin.PluginRuntime
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.UiRegistry
import com.mytv.tv.vod.VodController
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BridgeController(
    private val activity: ComponentActivity,
    private val session: LiveSession,
    private val controller: LiveController,
    private val vodController: VodController,
    private val sourceRepository: SourceRepository,
) : BridgeApi {
    private val prefs = activity.getSharedPreferences("mytv_bridge", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val json = Json { ignoreUnknownKeys = true }
    private var server: BridgeServer? = null

    val port: Int = AiBridgeDefaults.PORT

    var pairCode: String = prefs.getString(KEY_CODE, null) ?: newPairCode()
        private set

    fun currentToken(): String = prefs.getString(KEY_TOKEN, "") ?: ""

    fun isPaired(): Boolean = currentToken().isNotEmpty()

    fun start() {
        if (server != null) {
            return
        }
        val instance = BridgeServer(port, this)
        instance.start()
        server = instance
    }

    fun stop() {
        server?.stop()
        server = null
    }

    private fun newPairCode(): String {
        val code = (100_000..999_999).random().toString()
        prefs.edit().putString(KEY_CODE, code).apply()
        return code
    }

    override fun handle(
        method: String,
        path: String,
        query: Map<String, String>,
        body: String,
        token: String?,
        readonly: Boolean,
    ): BridgeResponse {
        if (method == "POST" && path == "/v1/pair") {
            return handlePair(body)
        }
        if (!isAuthorized(token)) {
            return BridgeResponse.error(401, "E_UNAUTHORIZED", "pair first via POST /v1/pair")
        }
        if (method == "GET" && path == "/v1/state") {
            return BridgeResponse.json(stateJson())
        }
        if (method == "GET" && path == "/v1/ui/tree") {
            return BridgeResponse.json(uiTreeJson())
        }
        if (method == "GET" && path == "/v1/events") {
            val since = query["sinceSeq"]?.toLongOrNull() ?: 0L
            val limit = query["limit"]?.toIntOrNull() ?: 200
            return BridgeResponse.json(eventsJson(since, limit))
        }
        if (method == "GET" && path == "/v1/diagnostics/bundle") {
            return BridgeResponse.binary("application/zip", diagnosticsBundle())
        }
        if (method == "POST" && path == "/v1/actions") {
            return handleAction(body, readonly)
        }
        return BridgeResponse.error(404, "E_NOT_FOUND", "no route: $method $path")
    }

    private fun isAuthorized(token: String?): Boolean {
        val expected = currentToken()
        return expected.isNotEmpty() && token == expected
    }

    private fun handlePair(body: String): BridgeResponse {
        val parsed = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val code = parsed.arg("code")
        if (code == null || code != pairCode) {
            return BridgeResponse.error(401, "E_UNAUTHORIZED", "pair code mismatch")
        }
        val token = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_TOKEN, token).apply()
        pairCode = newPairCode()
        Log.i(TAG, "AI Bridge paired, token issued")
        return BridgeResponse.json("""{"token":"$token","scope":"control"}""")
    }

    private fun handleAction(
        body: String,
        readonly: Boolean,
    ): BridgeResponse {
        val startedAt = System.currentTimeMillis()
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        if (obj == null) {
            return BridgeResponse.error(400, "E_BAD_REQUEST", "body must be a JSON object")
        }
        val action = obj.arg("action")
        if (action == null) {
            return BridgeResponse.error(400, "E_BAD_REQUEST", "missing action")
        }
        val args = obj["args"] as? JsonObject
        if (readonly && (action == "setConfig" || action == "installPlugin")) {
            return actionError(startedAt, "E_READONLY", "readonly mode")
        }
        return when (action) {
            "key" -> doKey(args, startedAt)
            "play" -> doPlay(args, startedAt)
            "switchLine" -> doSwitchLine(args, startedAt)
            "tap" -> doTap(args, startedAt)
            "focus" -> doFocus(args, startedAt)
            "setSource" -> doSetSource(args, startedAt)
            "resetSource" -> doResetSource(startedAt)
            "installPlugin" -> doInstallPlugin(args, startedAt)
            "setEpg" -> doSetEpg(args, startedAt)
            "resetEpg" -> doResetEpg(startedAt)
            "evalJs" -> doEvalJs(args)
            "runPlugin" -> doRunPlugin(args, startedAt)
            "vodSeek" -> doVodSeek(args, startedAt)
            "playVod" -> doPlayVod(args, startedAt)
            "vodPause" -> doVodPause(startedAt)
            "setPluginEnabled" -> doSetPluginEnabled(args, startedAt)
            "uninstallPlugin" -> doUninstallPlugin(args, startedAt)
            "dumpPluginJs" -> doDumpPluginJs(args)
            "evalJsProbe" -> {
                val result = com.mytv.tv.plugin.JsBridgeProbe.run()
                val escaped = BridgeJson.escape(result)
                BridgeResponse.json("""{"ok":true,"result":"$escaped"}""")
            }
            "pause" -> {
                onMain { controller.pause() }
                actionOk(startedAt, true)
            }
            "resume" -> {
                onMain { controller.resume() }
                actionOk(startedAt, true)
            }
            "screenshot" -> actionError(startedAt, "E_ACTION_UNSUPPORTED", "screenshot disabled")
            else -> actionError(startedAt, "E_ACTION_UNSUPPORTED", "not implemented: $action")
        }
    }

    private fun doKey(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val name = args.arg("key")
        if (name == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.key")
        }
        val keyCode = keyCodeOf(name)
        if (keyCode == null) {
            return actionError(startedAt, "E_ACTION_UNSUPPORTED", "unknown key $name")
        }
        return actionOk(startedAt, dispatchKey(keyCode))
    }

    private fun doPlay(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val channelId = args.arg("channelId") ?: session.state.channels.firstOrNull()?.id
        if (channelId == null) {
            return actionError(startedAt, "E_NO_LINE_AVAILABLE", "no channel to play")
        }
        onMain { controller.selectChannel(channelId) }
        return actionOk(startedAt, true)
    }

    private fun doSwitchLine(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val lineId = args.arg("lineId")
        if (lineId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.lineId")
        }
        onMain { controller.switchLine(lineId) }
        return actionOk(startedAt, true)
    }

    private fun doTap(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val nodeId = args.arg("nodeId")
        if (nodeId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.nodeId")
        }
        if (nodeId.startsWith(CHANNEL_PREFIX)) {
            val channelId = nodeId.removePrefix(CHANNEL_PREFIX)
            onMain { controller.selectChannel(channelId) }
            return actionOk(startedAt, true)
        }
        return actionOk(startedAt, dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    private fun doSetSource(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val url = args.arg("url")
        if (url == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.url")
        }
        return try {
            val channels = sourceRepository.fetchAndParse(url)
            onMain {
                controller.reset()
                session.load(channels)
            }
            sourceRepository.rememberSource(url)
            actionOk(startedAt, true)
        } catch (error: Exception) {
            actionError(startedAt, "E_OFFLINE", error.message ?: "fetch failed")
        }
    }

    private fun doResetSource(startedAt: Long): BridgeResponse =
        try {
            val channels = sourceRepository.loadBuiltIn()
            onMain {
                controller.reset()
                session.load(channels)
            }
            sourceRepository.rememberSource(null)
            actionOk(startedAt, true)
        } catch (error: Exception) {
            actionError(startedAt, "E_INTERNAL", error.message ?: "reset failed")
        }

    private fun doSetEpg(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val url = args.arg("url")
        if (url == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.url")
        }
        return try {
            val count = EpgHost.refresh(url)
            Log.i(TAG, "epg loaded: $count programmes from $url")
            val took = System.currentTimeMillis() - startedAt
            BridgeResponse.json("""{"ok":true,"tookMs":$took,"programmes":$count}""")
        } catch (error: Exception) {
            actionError(startedAt, "E_OFFLINE", error.message ?: "epg fetch failed")
        }
    }

    private fun doResetEpg(startedAt: Long): BridgeResponse {
        EpgHost.clear()
        return actionOk(startedAt, true)
    }

    private fun doInstallPlugin(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val url = args.arg("url")
        if (url == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.url")
        }
        return when (val result = PluginHost.installFromUrl(activity, url)) {
            is PluginInstallResult.Success -> {
                Log.i(TAG, "plugin installed: ${result.plugin.id}@${result.plugin.version}")
                val id = BridgeJson.str(result.plugin.id)
                val version = BridgeJson.str(result.plugin.version)
                val took = System.currentTimeMillis() - startedAt
                BridgeResponse.json(
                    """{"ok":true,"tookMs":$took,"plugin":{"id":$id,"version":$version}}""",
                )
            }
            is PluginInstallResult.Failure -> actionError(startedAt, result.code, result.message)
        }
    }

    /** 调试：返回 ESM 降级后的 JS 片段，用于定位解析错误。 */
    private fun doDumpPluginJs(args: JsonObject?): BridgeResponse {
        val id = args.arg("id") ?: return BridgeResponse.error(400, "E_BAD_REQUEST", "missing args.id")
        val dir = PluginHost.latestDir(id)
        if (dir == null) {
            return BridgeResponse.error(404, "E_PLUGIN_FAILED", "plugin not installed: $id")
        }
        val mainJs = File(dir, "main.js")
        if (!mainJs.isFile) {
            return BridgeResponse.error(404, "E_PLUGIN_FAILED", "main.js missing")
        }
        val transformed = PluginRuntime(HttpHostBridge(emptyList())).downgradeEsm(mainJs.readText())
        val head = transformed.take(400)
        return BridgeResponse.json("""{"ok":true,"head":"${BridgeJson.escape(head)}"}""")
    }

    /** 调用已安装插件函数：{"id":"...","fn":"search","args":{...}} → 插件 JSON 结果。 */
    private fun doSetPluginEnabled(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val id = args.arg("id")
        if (id == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        val enabled = args.arg("enabled")?.toBoolean() ?: true
        PluginHost.setEnabled(id, enabled)
        return actionOk(startedAt, true)
    }

    private fun doUninstallPlugin(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val id = args.arg("id")
        if (id == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        PluginHost.uninstall(id)
        return actionOk(startedAt, true)
    }

    /** 直接播放影视条目：{"id":"a2","episode":1}（走内容插件 play，再交给 VOD 播放器）。 */
    private fun doPlayVod(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val itemId = args.arg("id")
        if (itemId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        val episode = args.arg("episode")?.toIntOrNull() ?: 1
        val pluginId = args.arg("pluginId") ?: "com.mytv.demodb"
        return try {
            val raw = PluginHost.runPlugin(pluginId, "play", """{"id":"$itemId","episode":$episode}""")
            val match = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"").find(raw)
            val url = match?.groupValues?.get(1)
            if (url == null) {
                return actionError(startedAt, "E_PLUGIN_FAILED", "plugin returned no url")
            }
            onMain { vodController.play(url, itemId, "vod:$itemId:$episode") }
            val took = System.currentTimeMillis() - startedAt
            BridgeResponse.json("""{"ok":true,"tookMs":$took,"url":"${BridgeJson.escape(url)}"}""")
        } catch (error: Exception) {
            actionError(startedAt, "E_PLUGIN_FAILED", error.message ?: "play failed")
        }
    }

    private fun doVodSeek(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val ms = args.arg("ms")?.toLongOrNull()
        if (ms == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.ms")
        }
        onMain { vodController.seekTo(ms) }
        return actionOk(startedAt, true)
    }

    private fun doVodPause(startedAt: Long): BridgeResponse {
        onMain { vodController.togglePause() }
        return actionOk(startedAt, true)
    }

    private fun doRunPlugin(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val id = args.arg("id")
        val fn = args.arg("fn")
        if (id == null || fn == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id or args.fn")
        }
        val argsJson = args?.get("args")?.toString() ?: "{}"
        return try {
            val result = PluginHost.runPlugin(id, fn, argsJson)
            val took = System.currentTimeMillis() - startedAt
            BridgeResponse.json("""{"ok":true,"tookMs":$took,"result":$result}""")
        } catch (error: Exception) {
            actionError(startedAt, "E_PLUGIN_FAILED", error.message ?: "plugin call failed")
        }
    }

    /** P2 QuickJS spike 专用：执行一段 JS，返回结果（仅调试用，不做沙箱）。 */
    private fun doEvalJs(args: JsonObject?): BridgeResponse {
        val script = args.arg("script")
        if (script == null) {
            return BridgeResponse.error(400, "E_BAD_REQUEST", "missing args.script")
        }
        val startedAt = System.currentTimeMillis()
        return try {
            val result = com.mytv.tv.plugin.JsSpike.evaluate(script)
            val took = System.currentTimeMillis() - startedAt
            val escaped = BridgeJson.escape(result)
            BridgeResponse.json("""{"ok":true,"tookMs":$took,"result":"$escaped"}""")
        } catch (error: Throwable) {
            BridgeResponse.error(500, "E_INTERNAL", error.message ?: "js error")
        }
    }

    private fun doFocus(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val nodeId = args.arg("nodeId")
        if (nodeId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.nodeId")
        }
        val found = UiRegistry.snapshot().second.any { it.id == nodeId }
        return if (found) {
            actionOk(startedAt, true)
        } else {
            actionError(startedAt, "E_ACTION_UNSUPPORTED", "node not found: $nodeId")
        }
    }

    private fun actionOk(
        startedAt: Long,
        handled: Boolean,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        val ok = BridgeJson.bool(handled)
        return BridgeResponse.json(
            """{"id":null,"ok":$ok,"tookMs":$took,"stateRevision":$revision,"error":null}""",
        )
    }

    private fun actionError(
        startedAt: Long,
        code: String,
        message: String,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        val escaped = BridgeJson.escape(message)
        val error = """{"code":"$code","message":"$escaped"}"""
        return BridgeResponse.json(
            """{"id":null,"ok":false,"tookMs":$took,"stateRevision":$revision,"error":$error}""",
        )
    }

    private fun dispatchKey(keyCode: Int): Boolean {
        val latch = CountDownLatch(1)
        var handled = false
        mainHandler.post {
            try {
                val decor = activity.window?.decorView
                if (decor != null) {
                    val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
                    val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
                    handled = decor.dispatchKeyEvent(down) or decor.dispatchKeyEvent(up)
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        return handled
    }

    private fun onMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    private fun keyCodeOf(name: String): Int? =
        when (name) {
            "DPAD_UP" -> KeyEvent.KEYCODE_DPAD_UP
            "DPAD_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
            "DPAD_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
            "DPAD_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "DPAD_CENTER" -> KeyEvent.KEYCODE_DPAD_CENTER
            "BACK" -> KeyEvent.KEYCODE_BACK
            "HOME" -> KeyEvent.KEYCODE_HOME
            "MENU" -> KeyEvent.KEYCODE_MENU
            "MEDIA_PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            else -> null
        }

    private fun stateJson(): String {
        val state = session.state
        val (revision, nodes) = UiRegistry.snapshot()
        val focused = nodes.firstOrNull { it.focused }?.id
        val packageInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val metrics = activity.resources.displayMetrics
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val locale = Locale.getDefault().toString()
        val version = BridgeJson.str(packageInfo.versionName)
        return buildString {
            append("{\"schemaVersion\":1,\"ts\":${System.currentTimeMillis()}")
            append(",\"revision\":$revision")
            append(",\"app\":{\"version\":$version,\"buildType\":\"debug\",\"buildId\":\"dev\"}")
            append(",\"device\":{\"model\":${BridgeJson.str(Build.MODEL)}")
            append(",\"sdkInt\":${Build.VERSION.SDK_INT},\"abi\":${BridgeJson.str(abi)}")
            append(",\"screen\":{\"w\":${metrics.widthPixels},\"h\":${metrics.heightPixels}")
            append(",\"densityDpi\":${metrics.densityDpi}},\"locale\":${BridgeJson.str(locale)}}")
            append(",\"route\":{\"page\":\"live\",\"stack\":[\"live\"]")
            append(",\"focusedNodeId\":${BridgeJson.str(focused)}}")
            append(",\"network\":{\"online\":true,\"type\":\"unknown\",\"rttMs\":null}")
            append(",\"supervisor\":{\"state\":\"${state.phase.name}\",\"lastSwitchAtMs\":null")
            val switches = if (state.attempt > 1) state.attempt - 1 else 0
            append(",\"switchCount\":$switches,\"consecutiveFailures\":0")
            append(",\"blacklisted\":[],\"watchdog\":{\"armed\":true")
            append(",\"lastTickMs\":null,\"stallMs\":0}}")
            append(",\"live\":${liveJson(state.selectedChannelId != null)}")
            append(",\"vod\":null,\"plugins\":[]")
            append(",\"errorCode\":${BridgeJson.str(state.errorCode)},\"errorMessage\":null}")
        }
    }

    private fun liveJson(selected: Boolean): String {
        if (!selected) {
            return "null"
        }
        val state = session.state
        return buildString {
            append("{\"channelId\":${BridgeJson.str(state.selectedChannelId)}")
            append(",\"channelName\":${BridgeJson.str(state.selectedChannelName)}")
            append(",\"channelNumber\":null,\"lineId\":null")
            append(",\"lineIndex\":${state.lineIndex},\"lineTotal\":${state.lineTotal}")
            append(",\"playback\":\"${playbackOf(state.phase)}\"")
            append(",\"positionMs\":${state.positionMs},\"bufferedMs\":${state.bufferedMs}")
            val width = state.videoWidth
            val height = state.videoHeight
            val resolution = if (width != null && height != null) "{\"w\":$width,\"h\":$height}" else "null"
            append(",\"resolution\":$resolution,\"bitrateKbps\":null")
            append(",\"errorCode\":${BridgeJson.str(state.errorCode)},\"errorMessage\":null}")
        }
    }

    private fun playbackOf(phase: SupervisorPhase): String =
        when (phase) {
            SupervisorPhase.IDLE -> "IDLE"
            SupervisorPhase.PROBING -> "PROBING"
            SupervisorPhase.WARMING -> "WARMING"
            SupervisorPhase.STABLE -> "PLAYING"
            SupervisorPhase.SWITCHING -> "SWITCHING"
            SupervisorPhase.RECOVERING -> "BUFFERING"
            SupervisorPhase.DEGRADED -> "ERROR"
        }

    private fun uiTreeJson(): String {
        val (revision, entries) = UiRegistry.snapshot()
        val nodes = entries.mapIndexed { index, entry -> nodeJson(index, entry) }
        return buildString {
            append("{\"schemaVersion\":1,\"ts\":${System.currentTimeMillis()}")
            append(",\"revision\":$revision,\"rootId\":\"root\",\"truncated\":false")
            append(",\"nodes\":[${nodes.joinToString(",")}]}")
        }
    }

    private fun nodeJson(
        index: Int,
        entry: UiRegistry.Entry,
    ): String {
        val b = entry.bounds
        return buildString {
            append("{\"id\":${BridgeJson.str(entry.id)}")
            append(",\"parentId\":${BridgeJson.str(entry.parentId)}")
            append(",\"index\":$index,\"role\":\"${entry.role}\"")
            append(",\"text\":${BridgeJson.str(entry.text)}")
            append(",\"label\":${BridgeJson.str(entry.label)},\"value\":null")
            append(",\"bounds\":{\"x\":${b.left.toInt()},\"y\":${b.top.toInt()}")
            append(",\"w\":${b.width.toInt()},\"h\":${b.height.toInt()}}")
            append(",\"focusable\":${BridgeJson.bool(entry.focusable)}")
            append(",\"focused\":${BridgeJson.bool(entry.focused)}")
            append(",\"selected\":false,\"enabled\":true,\"scroll\":null")
            append(",\"actions\":[\"focus\",\"tap\"]}")
        }
    }

    private fun eventsJson(
        sinceSeq: Long,
        limit: Int,
    ): String {
        val events = session.events(sinceSeq, limit)
        return events.joinToString(prefix = "[", postfix = "]", separator = ",") { encode(it) }
    }

    private fun encode(event: EventDto): String = ProtocolJson.strict.encodeToString(EventDto.serializer(), event)

    private fun diagnosticsBundle(): ByteArray {
        val events = session.events(0, MAX_BUNDLE_EVENTS)
        val files = linkedMapOf<String, ByteArray>()
        files["state.json"] = stateJson().toByteArray(Charsets.UTF_8)
        files["ui-tree.json"] = uiTreeJson().toByteArray(Charsets.UTF_8)
        files["events.jsonl"] = events.joinToString("\n") { encode(it) }.toByteArray(Charsets.UTF_8)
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
            append("{\"playlist\":{\"source\":\"assets/demo.m3u\",\"channels\":${channels.size}}")
            append(",\"channels\":[$samples]")
            append(",\"redaction\":\"url 仅保留 scheme+host+path；不含 token/配对码\"}")
        }
    }

    companion object {
        private const val TAG = "MYTV_BRIDGE"
        private const val KEY_CODE = "pairCode"
        private const val KEY_TOKEN = "token"
        private const val CHANNEL_PREFIX = "channel."
        private const val MAX_BUNDLE_EVENTS = 500
        private const val MAX_CONFIG_SAMPLES = 20
        private const val NETWORK_JSON = "{\"online\":true,\"type\":\"unknown\",\"probes\":[]}"
    }
}

private fun JsonObject?.arg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content
