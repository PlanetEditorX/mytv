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
        session.load(sourceRepository.loadBuiltIn())
        PluginHost.init(this, log)
        EpgHost.init(this)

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

        restoreSavedSource()
    }

    /** 有保存的远程源时，后台拉取；失败保留内置源。 */
    private fun restoreSavedSource() {
        val saved = sourceRepository.savedSourceUrl() ?: return
        thread(name = "source-restore") {
            runCatching { sourceRepository.fetchAndParse(saved) }
                .onSuccess { channels ->
                    runOnUiThread {
                        controller.reset()
                        session.load(channels)
                    }
                }
                .onFailure { error ->
                    Log.w(EVENT_TAG, "restore saved source failed: ${error.message}")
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
