package com.mytv.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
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
 * 系统输入法输入框。
 * 手动：聚焦只高亮、不弹键盘；按 OK / 点击后用系统输入法（搜狗 TV）输入。
 * AI：注册到 [AiKeyboardHost]，可被 aiKeyboard 唤起自绘键盘，或被 text 动作一步写入。
 */
@Composable
internal fun SystemTextField(
    spec: SystemTextFieldSpec,
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val internalFocusRequester = remember { FocusRequester() }
    val effectiveFocusRequester = spec.focusRequester ?: internalFocusRequester
    var focused by remember { mutableStateOf(false) }
    val currentValue by rememberUpdatedState(value)
    val currentChange by rememberUpdatedState(onValueChange)
    val currentSubmit by rememberUpdatedState(onSubmit)

    DisposableEffect(spec.nodeId) {
        AiKeyboardHost.register(
            AiKeyboardHost.Field(
                nodeId = spec.nodeId,
                title = spec.label,
                prefix = spec.prefix,
                variant = spec.variant,
                get = { currentValue },
                set = { currentChange(it) },
                submit = { currentSubmit(it) },
            ),
        )
        onDispose { AiKeyboardHost.unregister(spec.nodeId) }
    }

    val shape = RoundedCornerShape(MyTvRadius.sm)
    val fieldModifier =
        modifier
            .fillMaxWidth()
            .focusRequester(effectiveFocusRequester)
            .clip(shape)
            .background(if (focused) MyTvColors.surfaceElevated else MyTvColors.background)
            .border(
                if (focused) MyTvFocus.ringWidth else FIELD_BORDER,
                if (focused) MyTvColors.focusRing else MyTvColors.surface,
                shape,
            )
            .clickable {
                effectiveFocusRequester.requestFocus()
                keyboard?.show()
            }
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = MyTvSpacing.md, vertical = MyTvSpacing.md)
            .uiNode(id = spec.nodeId, role = "TEXT_FIELD", text = { value }, focused = focused)

    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(MyTvSpacing.xs)) {
        Text(
            text = spec.label,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = fieldModifier,
            singleLine = true,
            textStyle = TextStyle(color = MyTvColors.onSurface),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions =
                KeyboardActions(
                    onDone = {
                        currentSubmit(currentValue)
                        keyboard?.hide()
                    },
                    onSearch = {
                        currentSubmit(currentValue)
                        keyboard?.hide()
                    },
                ),
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = spec.placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MyTvColors.onSurfaceMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        Text(
            text = spec.hint,
            style = MaterialTheme.typography.labelSmall,
            color = MyTvColors.onSurfaceMuted,
        )
    }
}

private val FIELD_BORDER = 1.dp
