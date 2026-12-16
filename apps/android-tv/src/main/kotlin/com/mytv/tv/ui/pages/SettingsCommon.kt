package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.feature.live.LiveUiState
import com.mytv.tv.bridge.BridgeController
import com.mytv.tv.source.SourceRepository
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

/** 设置页对外的三个副作用回调：频道范围切换、源配置变更后重载、探测全部源。 */
internal class SettingsActions(
    val onToggleChannelScope: () -> Unit,
    val onSourcesChanged: () -> Unit,
    val onProbeSources: () -> Unit,
)

/** 设置页共享上下文：避免每个子页与内部组件堆叠长参数列表。 */
internal class SettingsContext(
    val bridge: BridgeController,
    val sourceRepository: SourceRepository,
    val liveState: LiveUiState,
    val actions: SettingsActions,
)

/** 设置页分类：首页瓦片与子页一一对应。 */
internal enum class SettingsCategory(
    val id: String,
    val title: String,
    val description: String,
) {
    SOURCES("sources", "频道与直播源", "频道范围 · 源启停/排序/探活 · 增删改"),
    VOD("vod", "影视与节目单", "TVBox 配置 · EPG 节目单源"),
    BRIDGE("bridge", "AI 与网页管理", "配对码 · AI Token · 管理网页"),
    ABOUT("about", "系统与关于", "版本 · 设备 · 当前状态"),
}

/** 设置子页统一页头：可选“返回”按钮 + 标题 + 一句说明；可传 FocusRequester 让进入子页时焦点落在返回键。 */
@Composable
internal fun SettingsPageHeader(
    title: String,
    subtitle: String,
    onBack: (() -> Unit)? = null,
    backFocusRequester: FocusRequester? = null,
) {
    if (onBack != null && backFocusRequester != null) {
        LaunchedEffect(Unit) { runCatching { backFocusRequester.requestFocus() } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
        if (onBack != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.sm)) {
                SettingsButton(
                    label = "返回",
                    nodeId = "settings.back",
                    onClick = onBack,
                    modifier =
                        if (backFocusRequester == null) {
                            Modifier
                        } else {
                            Modifier.focusRequester(backFocusRequester)
                        },
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            color = MyTvColors.onSurface,
        )
        if (subtitle.isNotEmpty()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MyTvColors.onSurfaceMuted,
            )
        }
    }
}

/** 设置页通用卡片容器。 */
@Composable
internal fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(SETTINGS_CARD_SHAPE)
                .background(MyTvColors.surface)
                .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        content = content,
    )
}

/** 按钮视觉语义：普通 / 强调 / 危险操作。 */
internal enum class SettingsTone { NORMAL, ACCENT, DANGER }

/** 设置页可聚焦按钮：遥控焦点环 + OK 触发 + 语义节点。 */
@Composable
internal fun SettingsButton(
    label: String,
    nodeId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: SettingsTone = SettingsTone.NORMAL,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val background =
        when {
            focused -> MyTvColors.surfaceElevated
            tone == SettingsTone.ACCENT -> MyTvColors.primary.copy(alpha = ACCENT_BG_ALPHA)
            else -> MyTvColors.surfaceElevated
        }
    val borderColor = if (focused) MyTvColors.focusRing else MyTvColors.surface
    val textColor =
        when (tone) {
            SettingsTone.DANGER -> MyTvColors.error
            SettingsTone.ACCENT -> MyTvColors.primary
            SettingsTone.NORMAL -> MyTvColors.onSurface
        }
    val buttonModifier =
        modifier
            .clip(shape)
            .background(background)
            .border(if (focused) MyTvFocus.ringWidth else BUTTON_BORDER, borderColor, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
            .uiNode(id = nodeId, role = "BUTTON", text = { label }, focused = focused)
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = textColor,
        modifier = buttonModifier,
    )
}

/** 卡片内的小标题（可带语义节点，供 AI 校验）。 */
@Composable
internal fun SettingsCardTitle(
    text: String,
    nodeId: String? = null,
) {
    val modifier =
        if (nodeId == null) {
            Modifier
        } else {
            Modifier.uiNode(id = nodeId, role = "TEXT", text = { text }, focusable = false)
        }
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MyTvColors.onSurface,
        modifier = modifier,
    )
}

/** 键值信息行：标签 + 值，值可绑定语义节点。 */
@Composable
internal fun SettingsInfoRow(
    label: String,
    value: String,
    nodeId: String? = null,
    valueColor: Color = MyTvColors.onSurface,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        val valueModifier =
            if (nodeId == null) {
                Modifier
            } else {
                Modifier.uiNode(id = nodeId, role = "TEXT", text = { value }, focusable = false)
            }
        Text(
            text = value.ifEmpty { "—" },
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            modifier = valueModifier,
        )
    }
}

/** 首页统计小卡：标题 + 数值。 */
@Composable
internal fun SettingsStatCard(
    title: String,
    value: String,
    nodeId: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MyTvColors.onSurface,
) {
    Column(
        modifier =
            modifier
                .clip(SETTINGS_CARD_SHAPE)
                .background(MyTvColors.surface)
                .padding(horizontal = MyTvSpacing.lg, vertical = MyTvSpacing.md)
                .uiNode(id = nodeId, role = "TEXT", text = { "$title $value" }, focusable = false),
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = valueColor,
        )
    }
}

internal val SETTINGS_CARD_SHAPE = RoundedCornerShape(MyTvRadius.md)
internal val SETTINGS_BUTTON_ROW_SPACING = MyTvSpacing.sm
private val BUTTON_BORDER = 1.dp
private const val ACCENT_BG_ALPHA = 0.18f
private val HUB_TILE_MIN_HEIGHT = 156.dp
private val HUB_TILE_TITLE_SIZE = 26.sp

/** 设置首页分类瓦片：整块可聚焦，显示分类名 + 说明 + 当前摘要。 */
@Composable
internal fun SettingsCategoryTile(
    category: SettingsCategory,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = SETTINGS_CARD_SHAPE
    val tileModifier =
        modifier
            .heightIn(min = HUB_TILE_MIN_HEIGHT)
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.surface)
            .border(
                if (focused) MyTvFocus.ringWidth else BUTTON_BORDER,
                if (focused) MyTvColors.focusRing else MyTvColors.surface,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.xl, vertical = MyTvSpacing.lg)
            .uiNode(
                id = "settings.cat.${category.id}",
                role = "BUTTON",
                text = { category.title },
                focused = focused,
            )
    Column(
        modifier = tileModifier,
        verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
    ) {
        Text(
            text = category.title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = HUB_TILE_TITLE_SIZE),
            color = if (focused) MyTvColors.primary else MyTvColors.onSurface,
        )
        Text(
            text = category.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = summary,
            style = MaterialTheme.typography.labelMedium,
            color = MyTvColors.primary,
        )
    }
}

/** 横向按钮组：统一间距与垂直对齐。 */
@Composable
internal fun SettingsButtonRow(content: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SETTINGS_BUTTON_ROW_SPACING),
        content = { content() },
    )
}
