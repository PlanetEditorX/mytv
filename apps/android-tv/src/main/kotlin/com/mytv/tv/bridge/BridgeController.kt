package com.mytv.tv.bridge

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.mytvnode.node.NodeUpdater
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Suppress("LargeClass") // AI Bridge 动作分发器：动作分支集中在本类，拆解会破坏内聚。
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

    /** 聚合服务热更完成后通知 App 重新加载频道（由 MainActivity 注入）。 */
    var onNodeUpdated: (() -> Unit)? = null
    private val sourceCommands =
        SourceCommands(
            sourceRepository = sourceRepository,
            applyChannels = { channels ->
                onMain {
                    controller.reset()
                    session.load(
                        channels,
                        showingAllChannels = sourceRepository.scope.isShowingAll(),
                        totalChannelCount = sourceRepository.scope.allChannelCount,
                    )
                }
            },
            applyScope = { channels, showingAll, total ->
                onMain { session.updateChannelScope(channels, showingAll, total) }
            },
        )
    private val diagnostics =
        BridgeDiagnostics(activity, session, ::stateJson, ::uiTreeJson, ::encode, sourceCommands::describe)
    private val marketActions = MarketActions()
    private val vodActions = VodActions(vodController) { block -> onMain(block) }
    private val aiInputActions = AiInputActions(mainHandler)
    private val adminHtml: String by lazy {
        runCatching {
            activity.assets.open(ADMIN_ASSET).bufferedReader().use { it.readText() }
        }.getOrElse { "<html><body><h1>admin.html missing</h1></body></html>" }
    }
    private var server: BridgeServer? = null

    val port: Int = AiBridgeDefaults.PORT

    var pairCode: String = prefs.getString(KEY_CODE, null) ?: newPairCode()
        private set

    /** 配对/重置后自增，驱动设置页与桥接页刷新显示（Token、配对状态）。 */
    var authRevision: Int by mutableStateOf(0)
        private set

    fun currentToken(): String = prefs.getString(KEY_TOKEN, "") ?: ""

    fun isPaired(): Boolean = currentToken().isNotEmpty()

    /** 本机局域网 IPv4，用于设置页展示管理网页地址。 */
    fun localIp(): String =
        runCatching {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "<本机 IP>"

    fun adminUrl(): String = "http://${localIp()}:$port/admin"

    /** 清除已配对 token 并换发新的 6 位配对码（设置页“重置配对”）。 */
    fun regeneratePairing() {
        prefs.edit().remove(KEY_TOKEN).apply()
        pairCode = newPairCode()
        mainHandler.post { authRevision += 1 }
        Log.i(TAG, "AI Bridge pairing reset, new pair code issued")
    }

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
        if (method == "GET" && (path == "/admin" || path == "/admin/")) {
            return BridgeResponse.html(adminHtml)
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
            return BridgeResponse.binary("application/zip", diagnostics.bundle())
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
        mainHandler.post { authRevision += 1 }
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
        if (readonly && WRITE_ACTIONS.contains(action)) {
            return actionError(startedAt, "E_READONLY", "readonly mode")
        }
        return when (action) {
            "key" -> doKey(args, startedAt)
            "play" -> doPlay(args, startedAt)
            "switchLine" -> doSwitchLine(args, startedAt)
            "tap" -> doTap(args, startedAt)
            "focus" -> doFocus(args, startedAt)
            "setSource" -> doSetSource(args, startedAt)
            "setSources" -> doSetSources(args, startedAt)
            "resetSource" -> doResetSource(startedAt)
            "installPlugin" -> doInstallPlugin(args, startedAt)
            "marketIndex" -> marketActions.index(args, startedAt)
            "marketInstall" -> marketActions.install(args, startedAt)
            "rollbackPlugin" -> marketActions.rollback(args, startedAt)
            "setEpg" -> doSetEpg(args, startedAt)
            "resetEpg" -> doResetEpg(startedAt)
            "nodeUpdate" -> doNodeUpdate(startedAt)
            "evalJs" -> doEvalJs(args)
            "runPlugin" -> doRunPlugin(args, startedAt)
            "vodSeek" -> vodActions.seek(args, startedAt)
            "playVod" -> vodActions.play(args, startedAt)
            "vodSearch" -> vodActions.search(args, startedAt)
            "vodPause" -> vodActions.pause(startedAt)
            "setPluginEnabled" -> doSetPluginEnabled(args, startedAt)
            "setPluginConfig" -> doSetPluginConfig(args, startedAt)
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
            "settingsInfo" -> doSettingsInfo(startedAt)
            "screenshot" -> actionError(startedAt, "E_ACTION_UNSUPPORTED", "screenshot disabled")
            else ->
                aiInputActions.handle(action, args, startedAt) ?: sourceCommands.handle(action, args, startedAt)
                    ?: actionError(startedAt, "E_ACTION_UNSUPPORTED", "not implemented: $action")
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
        val keyCode = keyCodeByName(name)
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
        if (session.state.channels.none { it.id == channelId }) {
            return actionError(startedAt, "E_BAD_REQUEST", "unknown channelId (current scope)")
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
        val entry = UiRegistry.snapshot().second.firstOrNull { it.id == nodeId }
        if (entry != null) {
            val center = entry.bounds.center
            return actionOk(startedAt, BridgeInput.tap(activity, center.x, center.y))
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
        return applySources(listOf(url), startedAt)
    }

    /** 多源聚合：{"urls":["http://a.m3u","http://b.m3u"]} */
    private fun doSetSources(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val urls =
            (args?.get("urls") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        if (urls.isEmpty()) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.urls")
        }
        return applySources(urls, startedAt)
    }

    private fun applySources(
        urls: List<String>,
        startedAt: Long,
    ): BridgeResponse =
        try {
            sourceCommands.apply(urls)
            actionOk(startedAt, true)
        } catch (error: Exception) {
            actionError(startedAt, "E_OFFLINE", error.message ?: "fetch failed")
        }

    private fun doResetSource(startedAt: Long): BridgeResponse =
        try {
            sourceCommands.reset()
            actionOk(startedAt, true)
        } catch (error: Exception) {
            actionError(startedAt, "E_INTERNAL", error.message ?: "reset failed")
        }

    /** {"url":"http://…/epg.xml"} 单源，或 {"urls":["a.xml","b.xml"]} 多源（按顺序优先，合并去重）。 */
    private fun doSetEpg(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val urls =
            (args?.get("urls") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        val single = args.arg("url")?.trim()?.takeIf { it.isNotEmpty() }
        val targets = urls.ifEmpty { listOfNotNull(single) }
        if (targets.isEmpty()) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.url or args.urls")
        }
        return try {
            val results = EpgHost.refreshAll(targets)
            val count = EpgHost.guide.size
            Log.i(TAG, "epg loaded: $count programmes from ${targets.size} source(s)")
            val took = System.currentTimeMillis() - startedAt
            val sourcesJson =
                results.joinToString(prefix = "[", postfix = "]", separator = ",") { source ->
                    val error = source.error?.let { BridgeJson.str(it) } ?: "null"
                    val url = BridgeJson.str(source.url)
                    val ok = BridgeJson.bool(source.ok)
                    """{"url":$url,"count":${source.count},"ok":$ok,"error":$error}"""
                }
            val payload =
                """{"ok":true,"tookMs":$took,"programmes":$count,""" +
                    """"dropped":${EpgHost.droppedDuplicates},"sources":$sourcesJson}"""
            BridgeResponse.json(payload)
        } catch (error: Exception) {
            actionError(startedAt, "E_OFFLINE", error.message ?: "epg fetch failed")
        }
    }

    private fun doResetEpg(startedAt: Long): BridgeResponse {
        EpgHost.clear()
        return actionOk(startedAt, true)
    }

    /** 强制检查并热更聚合服务项目（market/node-project.json）。 */
    private fun doNodeUpdate(startedAt: Long): BridgeResponse {
        val result = NodeUpdater.autoUpdate(activity, force = true)
        Log.i(TAG, "node update: ${result.tag} ${result.message}")
        if (result.updated) {
            onMain { onNodeUpdated?.invoke() }
        }
        return actionOk(startedAt, result.updated)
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

    /** 影视内容插件参数：{"id":"com.mytv.tvbox","config":"https://.../config.json"}；config 为空表示清除。 */
    private fun doSetPluginConfig(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val id = args.arg("id")
        if (id == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.id")
        }
        PluginHost.setPluginConfig(id, args.arg("config"))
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
                vodController.notifyUserInput()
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

    /**
     * 设置页与管理台共用的只读信息（AI settingsInfo）：桥接地址/配对码/Token、EPG、插件配置、频道范围。
     * 需要已授权 token；不回写事件，避免密钥进日志。
     */
    private fun doSettingsInfo(startedAt: Long): BridgeResponse =
        BridgeResponse.json(buildSettingsInfoJson(this, session, System.currentTimeMillis() - startedAt))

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
            append(",\"channelCount\":${session.state.channels.size}")
            append(",\"showingAllChannels\":${state.showingAllChannels}")
            append(",\"totalChannelCount\":${state.totalChannelCount}")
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
            append(",\"vod\":${vodJson()},\"plugins\":${pluginsJson()}")
            append(",\"sources\":${sourceCommands.sourcesJson()}")
            append(",\"errorCode\":${BridgeJson.str(state.errorCode)},\"errorMessage\":null}")
        }
    }

    /** 已安装插件摘要（AI 用来确认安装/回滚结果） */
    private fun pluginsJson(): String =
        PluginHost.list().joinToString(prefix = "[", postfix = "]", separator = ",") { plugin ->
            val id = BridgeJson.str(plugin.id)
            val version = BridgeJson.str(plugin.version)
            val enabled = BridgeJson.bool(plugin.enabled)
            val configured = BridgeJson.bool(PluginHost.pluginConfig(plugin.id) != null)
            """{"id":$id,"version":$version,"enabled":$enabled,"configured":$configured,"state":"READY"}"""
        }

    /** 影视播放状态：实际使用的插件、条目与线路（回归断言用）。 */
    private fun vodJson(): String {
        val vod = vodController.state
        if (vod.url == null) {
            return "null"
        }
        return buildString {
            append("{\"title\":${BridgeJson.str(vod.title)}")
            append(",\"pluginId\":${BridgeJson.str(vod.pluginId)}")
            append(",\"itemId\":${BridgeJson.str(vod.itemId)}")
            append(",\"line\":${vod.line}")
            append(",\"positionMs\":${vod.positionMs},\"durationMs\":${vod.durationMs}")
            append(",\"playing\":${BridgeJson.bool(vod.playing)}")
            append(",\"resumeFromMs\":${vod.resumeFromMs}")
            append(",\"error\":${BridgeJson.str(vod.error)}}")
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
            append(",\"channelNumber\":null,\"lineId\":${BridgeJson.str(state.lineId)}")
            append(",\"lineIndex\":${state.lineIndex},\"lineTotal\":${state.lineTotal}")
            append(",\"autoHops\":${state.autoHops}")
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

    companion object {
        private const val TAG = "MYTV_BRIDGE"
        private const val KEY_CODE = "pairCode"
        private const val KEY_TOKEN = "token"
        private const val CHANNEL_PREFIX = "channel."
        private const val ADMIN_ASSET = "admin.html"
    }
}

/** 写动作集合（只读模式下拒绝）；置于类外以控制 BridgeController 类体积。 */
private val WRITE_ACTIONS =
    setOf(
        "setConfig",
        "setPluginConfig",
        "installPlugin",
        "setSource",
        "setSources",
        "resetSource",
        "setSourceEnabled",
        "moveSource",
        "addSource",
        "updateSource",
        "removeSource",
        "setChannelScope",
        "setEpg",
        "resetEpg",
        "nodeUpdate",
        "aiKeyboard",
        "text",
    )

private fun JsonObject?.arg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content
