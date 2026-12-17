package com.mytv.tv.ui

import android.view.KeyEvent

/**
 * 直播页的窗口级按键入口：Compose 根节点在无焦点时收不到方向键，
 * 由 MainActivity.dispatchKeyEvent 先问这里，再交给系统。
 */
object LiveKeys {
    @Volatile
    private var handler: ((Int) -> Boolean)? = null

    fun install(handler: (Int) -> Boolean) {
        this.handler = handler
    }

    fun uninstall() {
        handler = null
    }

    fun handleKey(keyCode: Int): Boolean = handler?.invoke(keyCode) ?: false

    const val KEY_BACK = KeyEvent.KEYCODE_BACK
    const val KEY_UP = KeyEvent.KEYCODE_DPAD_UP
    const val KEY_DOWN = KeyEvent.KEYCODE_DPAD_DOWN
    const val KEY_LEFT = KeyEvent.KEYCODE_DPAD_LEFT
    const val KEY_RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT
    const val KEY_CENTER = KeyEvent.KEYCODE_DPAD_CENTER
    const val KEY_MENU = KeyEvent.KEYCODE_MENU
}
