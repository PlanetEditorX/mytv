package com.mytv.tv.ui.pages

import androidx.compose.ui.focus.FocusRequester
import com.mytv.tv.ui.AiKeyboardHost

/** 手动输入框的配置（独立文件，避免 SystemTextField.kt 出现两个顶层声明）。 */
internal data class SystemTextFieldSpec(
    val nodeId: String,
    val label: String,
    val prefix: String,
    val variant: AiKeyboardHost.Variant = AiKeyboardHost.Variant.SETTINGS,
    val placeholder: String = "未设置，按确定输入",
    val hint: String = "聚焦不弹键盘；按确定 / 点击后使用系统输入法输入",
    val focusRequester: FocusRequester? = null,
)
