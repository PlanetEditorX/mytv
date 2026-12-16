package com.mytv.tv.ui.pages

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
import com.mytv.tv.ui.uiNode
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvFocus
import com.mytv.ui.theme.MyTvRadius
import com.mytv.ui.theme.MyTvSpacing

/** 屏幕键盘弹窗参数。 */
internal data class TvKeyboard(
    val title: String,
    val initial: String,
    val hint: String = "",
    val nodePrefix: String = "settings.kb",
    val confirmLabel: String = "确定",
)

/**
 * 电视端输入框：只展示当前值，聚焦时不弹任何输入法；
 * 用户按 OK / 点击（onClick）后才由调用方打开屏幕键盘。
 */
@Composable
internal fun TvTextField(
    label: String,
    value: String,
    nodeId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = SETTINGS_CARD_SHAPE
    val shown = value.ifEmpty { "未设置，按确定输入" }
    val fieldModifier =
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.background)
            .border(
                if (focused) MyTvFocus.ringWidth else FIELD_BORDER,
                if (focused) MyTvColors.focusRing else MyTvColors.surface,
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.md)
            .uiNode(id = nodeId, role = "TEXT_FIELD", text = { shown }, focused = focused)
    Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        Text(
            text = shown,
            style = MaterialTheme.typography.bodyMedium,
            color = if (value.isEmpty()) MyTvColors.onSurfaceMuted else MyTvColors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = fieldModifier,
        )
        Text(
            text = "聚焦不弹键盘；按确定 / 点击输入框后弹出",
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

/**
 * 电视端全屏屏幕键盘页：仅在用户主动点击输入框后由调用方切到本页（同一窗口内替换页面内容）。
 * 方向键选键、OK 输入、返回键取消；不走系统输入法，也不依赖独立 Dialog 窗口。
 */
@Composable
internal fun TvKeyboardScreen(
    spec: TvKeyboard,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(spec.initial) { mutableStateOf(spec.initial) }
    var upper by remember { mutableStateOf(false) }
    val firstKey = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { firstKey.requestFocus() }
    }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MyTvColors.background),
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
            KeyboardHeader(title = spec.title, hint = spec.hint)
            KeyboardPreview(text = text, nodeId = "${spec.nodePrefix}.text")
            KEY_ROWS_LOWER.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
                    row.forEachIndexed { charIndex, char ->
                        val shown = displayChar(char, upper)
                        val keyModifier =
                            if (rowIndex == 0 && charIndex == 0) {
                                Modifier.focusRequester(firstKey)
                            } else {
                                Modifier
                            }
                        KeyboardKey(
                            label = shown.toString(),
                            nodeId = "${spec.nodePrefix}.key.$shown",
                            onClick = { text += shown },
                            modifier = keyModifier.width(KEY_WIDTH),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = MyTvSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(MyTvSpacing.xs),
            ) {
                KeyboardKey(
                    label = if (upper) "小写" else "大写",
                    nodeId = "${spec.nodePrefix}.shift",
                    onClick = { upper = !upper },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                KeyboardKey(
                    label = "空格",
                    nodeId = "${spec.nodePrefix}.space",
                    onClick = { text += " " },
                    modifier = Modifier.width(KEY_SPACE_WIDTH),
                )
                KeyboardKey(
                    label = "退格",
                    nodeId = "${spec.nodePrefix}.backspace",
                    onClick = { text = text.dropLast(1) },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                KeyboardKey(
                    label = "清空",
                    nodeId = "${spec.nodePrefix}.clear",
                    onClick = { text = "" },
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
                KeyboardKey(
                    label = spec.confirmLabel,
                    nodeId = "${spec.nodePrefix}.confirm",
                    onClick = { onConfirm(text) },
                    modifier = Modifier.width(KEY_CONFIRM_WIDTH),
                    accent = true,
                )
                KeyboardKey(
                    label = "取消",
                    nodeId = "${spec.nodePrefix}.cancel",
                    onClick = onDismiss,
                    modifier = Modifier.width(KEY_ACTION_WIDTH),
                )
            }
        }
    }
}

@Composable
private fun KeyboardHeader(
    title: String,
    hint: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MyTvSpacing.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MyTvColors.onSurface,
        )
        if (hint.isNotEmpty()) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MyTvColors.onSurfaceMuted,
            )
        }
    }
}

@Composable
private fun KeyboardPreview(
    text: String,
    nodeId: String,
) {
    Text(
        text = text.ifEmpty { "（空）" },
        style = MaterialTheme.typography.bodyMedium,
        color = if (text.isEmpty()) MyTvColors.onSurfaceMuted else MyTvColors.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(MyTvRadius.sm))
                .background(MyTvColors.background)
                .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.sm)
                .uiNode(id = nodeId, role = "TEXT", text = { text }, focusable = false),
    )
}

@Composable
private fun KeyboardKey(
    label: String,
    nodeId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(MyTvRadius.sm)
    val background = if (accent) MyTvColors.primary.copy(alpha = KEY_ACCENT_ALPHA) else MyTvColors.surfaceElevated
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

private fun displayChar(
    char: Char,
    upper: Boolean,
): Char = if (upper && char in 'a'..'z') char.uppercaseChar() else char

private val KEY_ROWS_LOWER =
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
private val KEY_SPACE_WIDTH = 150.dp
private val KEY_CONFIRM_WIDTH = 108.dp
private val KEY_BORDER = 1.dp
private const val KEY_ACCENT_ALPHA = 0.2f
private val FIELD_BORDER = 1.dp
