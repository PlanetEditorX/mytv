package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.plugin.PluginHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

@Composable
fun PageScaffold(
    pageId: String,
    title: String,
    description: String,
) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = pageId }
            .uiNode(id = pageId, role = "PAGE", text = { title }, focusable = false)

    Column(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.lg),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = "占位页面 · P0 骨架",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier = badgeModifier(),
        )
    }
}

@Composable
private fun badgeModifier(): Modifier =
    Modifier
        .clip(RoundedCornerShape(MyTvRadius.sm))
        .background(MyTvColors.surface)
        .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)

@Composable
fun VodPage() {
    PageScaffold(
        pageId = "page.vod",
        title = "影视",
        description = "内容以插件接入，P3 起可用",
    )
}

@Composable
fun PluginsPage() {
    val revision = PluginHost.revision
    val plugins = remember(revision) { PluginHost.list() }

    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.plugins" }
            .uiNode(id = "page.plugins", role = "PAGE", text = { "插件" }, focusable = false)

    Column(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
    ) {
        Text(
            text = "插件",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "已安装 ${plugins.size} 个 · 仅接受 Ed25519 验签通过的 .tvp",
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        if (plugins.isEmpty()) {
            Text(
                text = "暂无插件。AI 可执行：POST /v1/actions {\"action\":\"installPlugin\",\"args\":{\"url\":\"<.tvp 地址>\"}}",
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.onSurfaceMuted,
                modifier = Modifier.padding(top = MyTvSpacing.lg),
            )
        } else {
            plugins.forEach { plugin ->
                PluginRow(plugin)
            }
        }
    }
}

@Composable
private fun PluginRow(plugin: com.mytv.core.plugins.InstalledPlugin) {
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MyTvRadius.md))
            .background(MyTvColors.surface)
            .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
            .uiNode(
                id = "plugin.${plugin.id}",
                role = "LIST_ITEM",
                text = { plugin.name },
                focusable = false,
            )
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = plugin.name,
                style = MaterialTheme.typography.titleMedium,
                color = MyTvColors.onSurface,
            )
            Text(
                text = "${plugin.id} · v${plugin.version}",
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
            )
        }
        Text(
            text = if (plugin.signatureValid) "已验签" else "未验签",
            style = MaterialTheme.typography.labelSmall,
            color = if (plugin.signatureValid) MyTvColors.success else MyTvColors.warning,
        )
    }
}

@Composable
fun SettingsPage(
    bridge: BridgeController,
    sourceDescription: String,
) {
    val rootModifier =
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = "page.settings" }
            .uiNode(id = "page.settings", role = "PAGE", text = { "设置" }, focusable = false)

    Column(
        modifier = rootModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.md),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        Text(
            text = "AI 调试（局域网）",
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
            modifier = Modifier.padding(top = MyTvSpacing.lg),
        )
        Text(
            text = "地址：http://<本机 IP>:${bridge.port}",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = "当前源：$sourceDescription",
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
            modifier =
                Modifier.uiNode(
                    id = "settings.source",
                    role = "TEXT",
                    text = { sourceDescription },
                    focusable = false,
                ),
        )
        Text(
            text = "AI 换源：POST /v1/actions {\"action\":\"setSource\",\"args\":{\"url\":\"<M3U/TXT 地址>\"}}",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = if (bridge.isPaired()) "配对状态：已配对" else "配对码：${bridge.pairCode}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (bridge.isPaired()) MyTvColors.success else MyTvColors.warning,
            modifier =
                Modifier.uiNode(
                    id = "settings.pairCode",
                    role = "TEXT",
                    text = { if (bridge.isPaired()) "已配对" else bridge.pairCode },
                    focusable = false,
                ),
        )
        Text(
            text = "POST /v1/pair {\"code\":\"<配对码>\"} 换取 token；token 见于 logcat MYTV_BRIDGE",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}
