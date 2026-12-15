package com.mytv.tv

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.protocol.ProtocolJson
import com.mytv.feature.live.LiveSession
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.epg.EpgHost
import com.mytv.tv.live.LiveController
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.AppShell
import com.mytv.tv.vod.VodController
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvTheme
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private lateinit var bridge: BridgeController
    private lateinit var session: LiveSession
    private lateinit var player: ExoLivePlayer
    private lateinit var controller: LiveController
    private lateinit var vodController: VodController
    private lateinit var sourceRepository: SourceRepository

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
        loadChannelsAsync()

        player =
            ExoLivePlayer(this) { facts ->
                if (vodController.isActive()) {
                    vodController.onFacts(facts)
                } else {
                    controller.onPlayerFacts(facts)
                }
            }
        controller = LiveController(session, player)
        vodController = VodController(this, player)

        bridge = BridgeController(this, session, controller, vodController, sourceRepository)
        bridge.start()

        setContent {
            MyTvTheme {
                AppShell(
                    session = session,
                    controller = controller,
                    vodController = vodController,
                    bridge = bridge,
                    sourceDescription = sourceRepository.describeSource(),
                    modifier = Modifier.fillMaxSize().background(MyTvColors.background),
                )
            }
        }
    }

    /** 频道解析放到后台，避免拖慢首帧；先渲染壳，列表到位后自动刷新。 */
    private fun loadChannelsAsync() {
        thread(name = "source-initial") {
            val saved = sourceRepository.savedSourceUrl()
            val channels =
                runCatching {
                    if (saved != null) {
                        sourceRepository.fetchAndParse(saved)
                    } else {
                        sourceRepository.loadBuiltIn()
                    }
                }.getOrElse {
                    Log.w(EVENT_TAG, "initial source failed: ${it.message}, fallback to built-in")
                    runCatching { sourceRepository.loadBuiltIn() }.getOrDefault(emptyList())
                }
            if (channels.isNotEmpty()) {
                runOnUiThread { session.load(channels) }
            }
        }
    }

    override fun onDestroy() {
        bridge.stop()
        controller.release()
        super.onDestroy()
    }

    companion object {
        const val EVENT_TAG: String = "MYTV_EVENT"
    }
}
