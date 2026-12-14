package com.mytv.tv

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.mytv.core.diagnostics.DiagnosticsLog
import com.mytv.core.playlist.PlaylistParser
import com.mytv.core.protocol.ProtocolJson
import com.mytv.feature.live.LiveSession
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.live.LiveController
import com.mytv.tv.ui.AppShell
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvTheme

class MainActivity : ComponentActivity() {
    private lateinit var bridge: BridgeController
    private lateinit var session: LiveSession
    private lateinit var player: ExoLivePlayer
    private lateinit var controller: LiveController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log =
            DiagnosticsLog(
                clock = { System.currentTimeMillis() },
                sink = { event -> Log.i(EVENT_TAG, ProtocolJson.strict.encodeToString(event)) },
            )
        session = LiveSession(log = log)
        val playlist = assets.open("demo.m3u").bufferedReader().use { it.readText() }
        session.load(PlaylistParser.parse(playlist))

        player = ExoLivePlayer(this) { facts -> controller.onPlayerFacts(facts) }
        controller = LiveController(session, player)

        bridge = BridgeController(this, session, controller)
        bridge.start()

        setContent {
            MyTvTheme {
                AppShell(
                    session = session,
                    controller = controller,
                    bridge = bridge,
                    modifier = Modifier.fillMaxSize().background(MyTvColors.background),
                )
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
