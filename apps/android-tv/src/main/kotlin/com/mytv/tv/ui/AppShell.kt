package com.mytv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mytv.feature.live.LiveSession
import com.mytv.feature.live.LiveUiState
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.live.LiveController
import com.mytv.tv.ui.pages.LivePage
import com.mytv.tv.ui.pages.PluginsPage
import com.mytv.tv.ui.pages.SettingsPage
import com.mytv.tv.ui.pages.VodPage
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvLayout

@Composable
fun AppShell(
    session: LiveSession,
    controller: LiveController,
    bridge: BridgeController,
    sourceDescription: String,
    modifier: Modifier = Modifier,
) {
    var section by remember { mutableStateOf(NavSection.LIVE) }
    var liveState by remember { mutableStateOf<LiveUiState>(session.state) }

    DisposableEffect(session) {
        session.setChangeListener { liveState = session.state }
        onDispose { session.setChangeListener(null) }
    }

    val rootModifier = modifier.fillMaxSize().background(MyTvColors.background)

    Row(modifier = rootModifier) {
        NavRail(
            selected = section,
            onSelect = { section = it },
        )
        val contentModifier = Modifier.fillMaxSize().padding(MyTvLayout.safeArea)
        Box(modifier = contentModifier.semantics { contentDescription = "content.${section.id}" }) {
            when (section) {
                NavSection.LIVE -> LivePage(controller = controller, state = liveState)
                NavSection.VOD -> VodPage()
                NavSection.PLUGINS -> PluginsPage()
                NavSection.SETTINGS -> SettingsPage(bridge = bridge, sourceDescription = sourceDescription)
            }
        }
    }
}
