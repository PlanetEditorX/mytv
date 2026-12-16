package com.mytv.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvSpacing
import kotlinx.coroutines.delay

/** 设置子页「AI 与网页管理」：地址、配对码、AI Token 原文明文显示 + 重置配对。 */
@Composable
internal fun SettingsBridgePage(
    bridge: BridgeController,
    onBack: () -> Unit,
) {
    val authRevision = bridge.authRevision
    val token = remember(authRevision) { bridge.currentToken() }
    val pairCode = remember(authRevision) { bridge.pairCode }
    val paired = token.isNotEmpty()
    val baseUrl = remember(authRevision) { "http://${bridge.localIp()}:${bridge.port}" }
    val adminUrl = remember(authRevision) { bridge.adminUrl() }
    var status by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    LaunchedEffect(confirmReset) {
        if (confirmReset) {
            delay(RESET_CONFIRM_MS)
            confirmReset = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
        contentPadding = PaddingValues(bottom = MyTvSpacing.xxl),
    ) {
        item(key = "bridge.header") {
            SettingsPageHeader(
                title = "AI 与网页管理",
                subtitle = "配对码与 AI Token 直接显示在电视上；同样的操作也可在管理网页或 AI 接口完成",
                onBack = onBack,
                backFocusRequester = backFocus,
            )
        }
        item(key = "bridge.addr") {
            SettingsCard {
                SettingsCardTitle("局域网地址")
                SettingsInfoRow(label = "AI Bridge 地址", value = baseUrl, nodeId = "settings.bridgeUrl")
                SettingsInfoRow(label = "管理网页（浏览器打开）", value = adminUrl, nodeId = "settings.admin")
                Text(
                    text = "仅局域网设备可访问；管理网页需粘贴下方 AI Token，或输入配对码换取 Token。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MyTvColors.onSurfaceMuted,
                )
            }
        }
        item(key = "bridge.keys") {
            SettingsCard {
                SettingsCardTitle("配对与密钥")
                SettingsInfoRow(
                    label = "配对状态",
                    value = if (paired) "已配对" else "未配对",
                    nodeId = "settings.pairStatus",
                    valueColor = if (paired) MyTvColors.success else MyTvColors.warning,
                )
                SettingsInfoRow(
                    label = "配对码（6 位）",
                    value = pairCode,
                    nodeId = "settings.pairCode",
                    valueColor = MyTvColors.warning,
                )
                SettingsInfoRow(
                    label = "AI Token（Authorization: Bearer <Token>）",
                    value = if (paired) token else "尚未配对：用上方配对码配对后生成 Token",
                    nodeId = "settings.token",
                    valueColor = if (paired) MyTvColors.success else MyTvColors.onSurfaceMuted,
                )
                SettingsButton(
                    label = if (confirmReset) "再按一次确认重置" else "重置配对（清除 Token 并换新配对码）",
                    nodeId = "settings.pair.reset",
                    onClick = {
                        if (confirmReset) {
                            bridge.regeneratePairing()
                            status = "已清除配对，并生成新的配对码"
                            confirmReset = false
                        } else {
                            confirmReset = true
                            status = "再按一次确认：将清除已配对的 Token"
                        }
                    },
                    tone = SettingsTone.DANGER,
                )
                if (status.isNotEmpty()) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelMedium,
                        color = MyTvColors.primary,
                        modifier =
                            Modifier.uiNode(
                                id = "settings.bridge.status",
                                role = "TEXT",
                                text = { status },
                                focusable = false,
                            ),
                    )
                }
            }
        }
        item(key = "bridge.usage") {
            SettingsCard {
                SettingsCardTitle("在网页 / AI 里怎么用")
                Text(
                    text =
                        "· 网页管理：在浏览器打开管理网页，粘贴 AI Token 或输入 6 位配对码；" +
                            "可管理直播源增删改/启停/排序/探活、频道范围、TVBox 配置、EPG、插件与桥接密钥。\n" +
                            "· AI 读取状态：GET $baseUrl/v1/state（请求头 Authorization: Bearer <Token>）。\n" +
                            "· AI 执行动作：POST $baseUrl/v1/actions，例如 " +
                            "{\"action\":\"listSources\"}、{\"action\":\"addSource\",\"args\":{\"url\":\"…\"}}、" +
                            "{\"action\":\"settingsInfo\"}。\n" +
                            "· 源管理动作：setSource / setSources / addSource / updateSource / removeSource / " +
                            "resetSource / setSourceEnabled / moveSource / probeSources / setChannelScope。\n" +
                            "· 内容与节目单：setPluginConfig、setEpg、resetEpg。",
                    style = MaterialTheme.typography.labelMedium,
                    color = MyTvColors.onSurfaceMuted,
                )
            }
        }
    }
}

private const val RESET_CONFIRM_MS = 4_000L
