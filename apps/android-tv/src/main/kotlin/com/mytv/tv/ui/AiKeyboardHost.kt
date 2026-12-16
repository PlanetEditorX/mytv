package com.mytv.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * AI 专用自绘键盘的宿主与字段注册表。
 *
 * 手动输入不走这里：输入框本身是 BasicTextField，点/OK 后才弹系统输入法。
 * AI 走两条路：aiKeyboard 动作唤起本覆盖层逐字符 tap；text 动作一步写入字段。
 * 手动遥控器永远无法唤起本覆盖层（没有 UI 入口）。
 */
object AiKeyboardHost {
    /** 节点命名风格：设置页旧键盘 / VOD 旧键盘。 */
    enum class Variant { SETTINGS, VOD }

    data class Field(
        val nodeId: String,
        val title: String,
        val prefix: String,
        val variant: Variant = Variant.SETTINGS,
        val get: () -> String,
        val set: (String) -> Unit,
        val submit: (String) -> Unit,
    )

    private val fields = LinkedHashMap<String, Field>()

    var visible by mutableStateOf(false)
        private set

    var draft by mutableStateOf("")
        private set

    var activeFieldId by mutableStateOf<String?>(null)
        private set

    val activeField: Field?
        get() = activeFieldId?.let { fields[it] }

    fun register(field: Field) {
        fields[field.nodeId] = field
    }

    fun unregister(nodeId: String) {
        fields.remove(nodeId)
        if (activeFieldId == nodeId) {
            dismiss()
        }
    }

    fun open(nodeId: String): Boolean {
        val field = fields[nodeId] ?: return false
        activeFieldId = nodeId
        draft = field.get()
        visible = true
        return true
    }

    fun dismiss() {
        visible = false
        activeFieldId = null
    }

    fun append(text: String) {
        draft += text
    }

    fun backspace() {
        draft = draft.dropLast(SINGLE_CHAR)
    }

    fun clear() {
        draft = ""
    }

    fun space() {
        draft += " "
    }

    fun confirm(): Boolean {
        val field = activeField ?: return false
        field.set(draft)
        field.submit(draft)
        dismiss()
        return true
    }

    fun writeText(
        nodeId: String,
        text: String,
        submit: Boolean,
    ): Boolean {
        val field = fields[nodeId] ?: return false
        field.set(text)
        if (submit) {
            field.submit(text)
        }
        return true
    }

    fun listFields(): List<String> = fields.keys.toList()

    private const val SINGLE_CHAR = 1
}
