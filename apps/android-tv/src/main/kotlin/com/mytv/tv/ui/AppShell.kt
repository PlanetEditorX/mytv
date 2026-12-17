package com.mytv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mytv.feature.live.LiveSession
import com.mytv.feature.live.LiveUiState
import com.mytv.platform.player.ExoLivePlayer
import com.mytv.platform.player.LivePlayer
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.live.LiveController
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.pages.AiKeyboardOverlay
import com.mytv.tv.ui.pages.EpgPage
import com.mytv.tv.ui.pages.LivePage
import com.mytv.tv.ui.pages.PluginsPage
import com.mytv.tv.ui.pages.SettingsActions
import com.mytv.tv.ui.pages.SettingsPage
import com.mytv.tv.ui.pages.VodPage
import com.mytv.tv.vod.VodController
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvLayout

@Composable
fun AppShell(
    session: LiveSession,
    controller: LiveController,
    vodController: VodController,
    player: ExoLivePlayer,
    livePlayer: LivePlayer,
    bridge: BridgeController,
    sourceRepository: SourceRepository,
    onToggleChannelScope: () -> Unit,
    onSourcesChanged: () -> Unit,
    onProbeSources: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var section by remember { mutableStateOf(NavSection.LIVE) }
    var liveState by remember { mutableStateOf<LiveUiState>(session.state) }

    DisposableEffect(session) {
        session.setChangeListener { liveState = session.state }
        onDispose { session.setChangeListener(null) }
    }

    // 切页时保证只有一路播放器在跑：离开影视停 VOD，离开直播停直播。
    LaunchedEffect(section) {
        if (section != NavSection.VOD) {
            vodController.close()
        }
        if (section != NavSection.LIVE) {
            controller.reset()
        }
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
                NavSection.LIVE ->
                    LivePage(
                        controller = controller,
                        state = liveState,
                        player = livePlayer,
                        onToggleChannelScope = onToggleChannelScope,
                    )
                NavSection.EPG ->
                    EpgPage(
                        state = liveState,
                        onWatchChannel = { channelId ->
                            controller.selectChannel(channelId)
                            section = NavSection.LIVE
                        },
                    )
                NavSection.VOD -> VodPage(controller = vodController, player = player)
                NavSection.PLUGINS -> PluginsPage()
                NavSection.SETTINGS ->
                    SettingsPage(
                        bridge = bridge,
                        sourceRepository = sourceRepository,
                        liveState = liveState,
                        actions = SettingsActions(onToggleChannelScope, onSourcesChanged, onProbeSources),
                    )
            }
            // AI 专用自绘键盘：手动无入口，仅 Bridge aiKeyboard 动作唤起，叠在最上层。
            AiKeyboardOverlay()
        }
    }
}
