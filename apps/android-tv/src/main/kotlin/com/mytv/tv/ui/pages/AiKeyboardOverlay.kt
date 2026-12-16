package com.mytv.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mytv.tv.ui.AiKeyboardHost
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

/**
 * AI 专用自绘键盘覆盖层。手动遥控器无入口，只能由 Bridge 的 aiKeyboard 动作唤起。
 * 语义节点沿用旧规则：settings.kb.* / vod.key.*，AI 可逐字符 tap 输入。
 */
@Composable
internal fun AiKeyboardOverlay() {
    if (!AiKeyboardHost.visible) {
        return
    }
    val field = AiKeyboardHost.activeField ?: return
    BackHandler { AiKeyboardHost.dismiss() }
    val prefix = field.prefix
    val isVod = field.variant == AiKeyboardHost.Variant.VOD
    val firstKey = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { firstKey.requestFocus() }
    }
    Box(
        modifier = Modifier.fillMaxSize().background(MyTvColors.scrim),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .width(KEYBOARD_DIALOG_WIDTH)
                    .clip(RoundedCornerShape(MyTvRadius.lg))
                    .background(MyTvColors.surface)
                    .padding(MyTvSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MyTvSpacing.sm),
        ) {
            Text(
                text = "AI 输入 · ${field.title}",
                style = MaterialTheme.typography.titleMedium,
                color = MyTvColors.primary,
            )
            Text(
                text = AiKeyboardHost.draft.ifEmpty { "（空）" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (AiKeyboardHost.draft.isEmpty()) MyTvColors.onSurfaceMuted else MyTvColors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(MyTvRadius.sm))
                        .background(MyTvColors.background)
                        .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
                        .uiNode(id = "$prefix.text", role = "TEXT", text = { AiKeyboardHost.draft }, focusable = false),
            )
            KEY_ROWS.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                    row.forEachIndexed { charIndex, character ->
                        val modifier =
                            if (rowIndex == 0 && charIndex == 0) {
                                Modifier.focusRequester(firstKey)
                            } else {
                                Modifier
                            }
                        val shown = if (isVod) character.uppercaseChar() else character
                        AiKey(
                            label = shown.toString(),
                            nodeId = if (isVod) "vod.key.$shown" else "$prefix.key.$character",
                            onClick = { AiKeyboardHost.append(shown.toString()) },
                            modifier = modifier.width(KEY_WIDTH),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = MyTvSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                AiKey(
                    label = "空格",
                    nodeId = "$prefix.space",
                    onClick = { AiKeyboardHost.space() },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                AiKey(
                    label = "退格",
                    nodeId = "$prefix.backspace",
                    onClick = { AiKeyboardHost.backspace() },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                AiKey(
                    label = "清空",
                    nodeId = "$prefix.clear",
                    onClick = { AiKeyboardHost.clear() },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                AiKey(
                    label = if (isVod) "搜索" else "确定",
                    nodeId = if (isVod) "vod.key.search" else "$prefix.confirm",
                    onClick = { AiKeyboardHost.confirm() },
                    modifier = Modifier.width(KEY_CONFIRM_WIDTH),
                    accent = true,
                )
                AiKey(
                    label = "取消",
                    nodeId = if (isVod) "vod.key.close" else "$prefix.cancel",
                    onClick = { AiKeyboardHost.dismiss() },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
            }
        }
    }
}

@Composable
private fun AiKey(
    label: String,
    nodeId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val background =
        if (accent) MyTvColors.primary.copy(alpha = KEY_ACCENT_ALPHA) else MyTvColors.surfaceElevated
    val keyModifier =
        modifier
            .height(KEY_HEIGHT)
            .clip(shape)
            .background(background)
            .border(
                if (focused) MyTvFocus.ringWidth else KEY_BORDER,
                if (focused) MyTvColors.focusRing else MyTvColors.surface,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .uiNode(id = nodeId, role = "BUTTON", text = { label }, focused = focused)
    Box(modifier = keyModifier, contentAlignment = Alignment.Center) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (accent) MyTvColors.primary else MyTvColors.onSurface,
        )
    }
}

private val KEY_ROWS =
    listOf(
        "abcdefghij",
        "klmnopqrst",
        "uvwxyz0123",
        "456789:/.%",
        "-_?=&@#+~",
    )
private val KEYBOARD_DIALOG_WIDTH = 880.dp
private val KEY_WIDTH = 76.dp
private val KEY_HEIGHT = 46.dp
private val KEY_ACTION_WIDTH = 92.dp
private val KEY_CONFIRM_WIDTH = 108.dp
private val KEY_BORDER = 1.dp
private const val KEY_ACCENT_ALPHA = 0.2f
