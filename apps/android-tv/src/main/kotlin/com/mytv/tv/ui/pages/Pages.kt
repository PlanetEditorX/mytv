package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

@Composable
fun PageScaffold(
    pageId: String,
    title: String,
    description: String,
) {
    val rootModifier = Modifier.fillMaxSize().semantics { contentDescription = pageId }
    val badgeModifier =
        Modifier
            .clip(RoundedCornerShape(MyTvRadius.sm))
            .background(MyTvColors.surface)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)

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
            modifier = badgeModifier,
        )
    }
}

@Composable
fun LivePage() {
    PageScaffold(
        pageId = "page.live",
        title = "直播",
        description = "频道列表与播放将在 P1 接入线路监督器",
    )
}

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
    PageScaffold(
        pageId = "page.plugins",
        title = "插件",
        description = "插件安装、启停与签名校验",
    )
}

@Composable
fun SettingsPage() {
    PageScaffold(
        pageId = "page.settings",
        title = "设置",
        description = "源管理、播放偏好、诊断与关于",
    )
}
