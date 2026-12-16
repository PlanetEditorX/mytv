package com.mytv.tv.bridge

import android.view.KeyEvent

/** AI Bridge 动作参数里的按键名到 Android KeyEvent 的映射。 */
internal fun keyCodeByName(name: String): Int? =
    when (name) {
        "DPAD_UP" -> KeyEvent.KEYCODE_DPAD_UP
        "DPAD_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
        "DPAD_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
        "DPAD_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
        "DPAD_CENTER" -> KeyEvent.KEYCODE_DPAD_CENTER
        "BACK" -> KeyEvent.KEYCODE_BACK
        "HOME" -> KeyEvent.KEYCODE_HOME
        "MENU" -> KeyEvent.KEYCODE_MENU
        "MEDIA_PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        else -> null
    }
