package com.mytv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.protocol.ProtocolJson
import com.mytv.feature.live.LiveSession
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.platform.player.LivePlayer
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.live.LiveController
import com.mytv.tv.live.PlayerSettings
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.AppShell
import com.mytv.tv.ui.LiveKeys
import com.mytv.tv.vod.VodController
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvTheme
import com.mytvnode.node.NodePort
import com.mytvnode.node.NodeRuntime
import com.mytvnode.node.NodeServerService
import com.mytvnode.node.NodeStatus
import com.mytvnode.node.NodeUpdater
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private lateinit var bridge: BridgeController
    private lateinit var session: LiveSession
    private lateinit var player: ExoLivePlayer
    private lateinit var livePlayer: LivePlayer
    private lateinit var controller: LiveController
    private lateinit var vodController: VodController
    private lateinit var sourceRepository: SourceRepository
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var pausedLiveByLifecycle = false
    private var pausedVodByLifecycle = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log =
            DiagnosticsLog(
                clock = { System.currentTimeMillis() },
                sink = { event -> Log.i(EVENT_TAG, ProtocolJson.strict.encodeToString(event)) },
            )
        session = LiveSession(log = log)
        sourceRepository = SourceRepository(this)
        PluginHost.init(this, log)
        EpgHost.init(this)
        bootstrapNodeService()
        loadChannelsAsync()

        player =
            ExoLivePlayer(this) { facts ->
                if (vodController.isActive()) {
                    vodController.onFacts(facts)
                } else {
                    controller.onPlayerFacts(facts)
                }
            }
        livePlayer =
            PlayerSettings.createLivePlayer(this, player) { facts ->
                controller.onPlayerFacts(facts)
            }
        controller = LiveController(session, livePlayer)
        vodController = VodController(this, player)
        registerNetworkCallback()

        bridge = BridgeController(this, session, controller, vodController, sourceRepository)
        bridge.onNodeUpdated = { watchNodeReady() }
        bridge.start()

        // 影视播放中按返回键：先退回收视列表，而不是直接退出应用。
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (vodController.isActive()) {
                        vodController.close()
                        return
                    }
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            },
        )

        setContent {
            MyTvTheme {
                AppShell(
                    session = session,
                    controller = controller,
                    vodController = vodController,
                    player = player,
                    livePlayer = livePlayer,
                    bridge = bridge,
                    sourceRepository = sourceRepository,
                    onToggleChannelScope = ::toggleChannelScope,
                    onSourcesChanged = ::reloadSourcesAsync,
                    onProbeSources = ::probeSourcesAsync,
                    modifier = Modifier.fillMaxSize().background(MyTvColors.background),
                )
            }
        }
    }

    /**
     * 内嵌 Node 聚合服务：首次启动解包源码并由 :node 进程拉起，产出
     * `http://127.0.0.1:<port>/interface.m3u` 作为内置直播源。
     */
    private fun bootstrapNodeService() {
        runCatching { NodeRuntime.attach(this) }
            .onFailure { Log.w(EVENT_TAG, "node attach failed: ${it.message}") }
        runCatching { NodeStatus.applyPort(NodePort.resolve(this, force = false)) }
            .onFailure { Log.w(EVENT_TAG, "node port resolve failed: ${it.message}") }
        if (NodeStatus.enabled(this)) {
            NodeServerService.start(this)
            watchNodeReady()
        }
    }

    /** 服务首次要抓源/合并，就绪且接口可访问后自动用本地聚合清单刷新一次频道。 */
    private fun watchNodeReady() {
        thread(name = "node-ready-watch") {
            repeat(NODE_READY_POLLS) {
                val info = NodeRuntime.read(this)
                val ready =
                    info != null &&
                        info.state == NodeStatus.State.RUNNING.name &&
                        info.port > 0 &&
                        NodeRuntime.hasPlaylist(this) &&
                        isNodeReachable(info.port)
                if (info != null && ready) {
                    Log.i(EVENT_TAG, "node ready on port ${info.port}")
                    runOnUiThread { loadChannelsAsync() }
                    checkNodeUpdate()
                    return@thread
                }
                Thread.sleep(NODE_READY_POLL_MS)
            }
            Log.w(EVENT_TAG, "node not ready in ${NODE_READY_POLLS * NODE_READY_POLL_MS / MS_PER_SECOND}s")
        }
    }

    /** 每天最多一次：拉 market 清单，把聚合服务 JS 热更到最新 tag；升级后重新等就绪。 */
    private fun checkNodeUpdate() {
        thread(name = "node-auto-update") {
            val result = NodeUpdater.autoUpdate(this)
            Log.i(EVENT_TAG, "node update: ${result.tag} ${result.message}")
            if (result.updated) {
                watchNodeReady()
            }
        }
    }

    /** 聚合服务可能刚拉起、端口尚未 listen；用短超时探一次再决定是否重载频道。 */
    private fun isNodeReachable(port: Int): Boolean =
        runCatching {
            val connection =
                java.net.URL("http://127.0.0.1:$port/interface.m3u").openConnection()
                    as java.net.HttpURLConnection
            connection.connectTimeout = NODE_PROBE_TIMEOUT_MS
            connection.readTimeout = NODE_PROBE_TIMEOUT_MS
            try {
                connection.responseCode == HTTP_OK
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)

    /** 频道解析放到后台，避免拖慢首帧；先渲染壳，列表到位后自动刷新。 */
    private fun loadChannelsAsync() {
        thread(name = "source-initial") {
            val channels =
                runCatching {
                    sourceRepository.loadStartup()
                }.getOrElse {
                    Log.w(EVENT_TAG, "initial source failed: ${it.message}, fallback to built-in")
                    runCatching { sourceRepository.loadBuiltIn() }.getOrDefault(emptyList())
                }
            if (channels.isNotEmpty()) {
                runOnUiThread {
                    session.load(
                        channels,
                        sourceRepository.scope.isShowingAll(),
                        sourceRepository.scope.allChannelCount,
                    )
                }
                thread(name = "channel-probe") {
                    val reordered =
                        runCatching { sourceRepository.probeAndReorder(channels) }
                            .getOrDefault(channels)
                    if (reordered != channels) {
                        runOnUiThread {
                            if (session.state.selectedChannelId == null) {
                                session.load(
                                    reordered,
                                    sourceRepository.scope.isShowingAll(),
                                    sourceRepository.scope.allChannelCount,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** 设置页启停/排序频道源后重新拉取并聚合；失败保留当前频道列表。 */
    private fun reloadSourcesAsync() {
        thread(name = "source-reload") {
            val channels =
                runCatching { sourceRepository.loadConfigured() }
                    .onFailure { Log.w(EVENT_TAG, "source reload failed: ${it.message}") }
                    .getOrNull()
            if (channels.isNullOrEmpty()) {
                return@thread
            }
            runOnUiThread {
                controller.reset()
                session.load(
                    channels,
                    sourceRepository.scope.isShowingAll(),
                    sourceRepository.scope.allChannelCount,
                )
            }
        }
    }

    /** 设置页“探测全部源”：后台并行拉取并写回探活结果，UI 由 revision 自动刷新。 */
    private fun probeSourcesAsync() {
        thread(name = "source-probe") {
            runCatching { sourceRepository.probeSources() }
                .onFailure { Log.w(EVENT_TAG, "probe sources failed: ${it.message}") }
        }
    }

    /** 本地切换“全部频道 / 仅央视卫视”，不重新联网，也不打断正在播放的频道。 */
    private fun toggleChannelScope() {
        val channels = sourceRepository.scope.toggleShowAll()
        if (channels.isEmpty()) {
            return
        }
        session.updateChannelScope(
            channels = channels,
            showingAllChannels = sourceRepository.scope.isShowingAll(),
            totalChannelCount = sourceRepository.scope.allChannelCount,
        )
    }

    /** 网络恢复时立即让监督器重试当前线路，避免只能等退避（尤其单线路频道）。 */
    private fun registerNetworkCallback() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        if (::controller.isInitialized) {
                            controller.onNetworkRestored()
                        }
                    }
                }
            }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
        networkCallback = callback
    }

    /** 影视控制条隐藏时，任意遥控器按键/触控交互都会唤醒控制条。 */
    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::vodController.isInitialized) {
            vodController.notifyUserInput()
        }
    }

    /** 直播页方向键：窗口级分发，避免 Compose 根节点无焦点时丢键。 */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && ::vodController.isInitialized && !vodController.isActive()) {
            if (LiveKeys.handleKey(event.keyCode)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** 退到后台先暂停正在播的直播/影视，回前台只恢复由生命周期暂停的那一路。 */
    override fun onStop() {
        super.onStop()
        if (::controller.isInitialized) {
            pausedLiveByLifecycle = controller.isActive()
            if (pausedLiveByLifecycle) {
                controller.pause()
            }
            pausedVodByLifecycle = vodController.isActive() && vodController.state.playing
            if (pausedVodByLifecycle) {
                vodController.togglePause()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::controller.isInitialized) {
            if (pausedLiveByLifecycle) {
                controller.resume()
                pausedLiveByLifecycle = false
            }
            if (pausedVodByLifecycle) {
                vodController.togglePause()
                pausedVodByLifecycle = false
            }
        }
    }

    override fun onDestroy() {
        networkCallback?.let { callback ->
            val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { manager?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        bridge.stop()
        controller.release()
        super.onDestroy()
    }

    companion object {
        const val EVENT_TAG: String = "MYTV_EVENT"
        private const val NODE_READY_POLL_MS = 10_000L
        private const val NODE_READY_POLLS = 120
        private const val NODE_PROBE_TIMEOUT_MS = 2_000
        private const val MS_PER_SECOND = 1_000L
        private const val HTTP_OK = 200
    }
}
