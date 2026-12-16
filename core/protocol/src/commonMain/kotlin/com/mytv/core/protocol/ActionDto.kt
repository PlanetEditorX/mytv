package com.mytv.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class ActionName {
    @SerialName("navigate")
    NAVIGATE,

    @SerialName("key")
    KEY,

    @SerialName("tap")
    TAP,

    @SerialName("focus")
    FOCUS,

    @SerialName("scroll")
    SCROLL,

    @SerialName("text")
    TEXT,

    @SerialName("aiKeyboard")
    AI_KEYBOARD,

    @SerialName("play")
    PLAY,

    @SerialName("switchLine")
    SWITCH_LINE,

    @SerialName("setConfig")
    SET_CONFIG,

    @SerialName("installPlugin")
    INSTALL_PLUGIN,

    @SerialName("runRecipe")
    RUN_RECIPE,

    @SerialName("waitFor")
    WAIT_FOR,

    @SerialName("pause")
    PAUSE,

    @SerialName("resume")
    RESUME,

    @SerialName("setSource")
    SET_SOURCE,

    @SerialName("resetSource")
    RESET_SOURCE,

    @SerialName("screenshot")
    SCREENSHOT,
}

@Serializable
enum class KeyName {
    @SerialName("DPAD_UP")
    DPAD_UP,

    @SerialName("DPAD_DOWN")
    DPAD_DOWN,

    @SerialName("DPAD_LEFT")
    DPAD_LEFT,

    @SerialName("DPAD_RIGHT")
    DPAD_RIGHT,

    @SerialName("DPAD_CENTER")
    DPAD_CENTER,

    @SerialName("BACK")
    BACK,

    @SerialName("HOME")
    HOME,

    @SerialName("MENU")
    MENU,

    @SerialName("MEDIA_PLAY_PAUSE")
    MEDIA_PLAY_PAUSE,
}

@Serializable
enum class ScrollDirection {
    @SerialName("UP")
    UP,

    @SerialName("DOWN")
    DOWN,

    @SerialName("LEFT")
    LEFT,

    @SerialName("RIGHT")
    RIGHT,
}

@Serializable
enum class ConfigScope {
    @SerialName("app")
    APP,

    @SerialName("live")
    LIVE,

    @SerialName("plugin")
    PLUGIN,
}

@Serializable
data class ActionRequestDto(
    val id: String? = null,
    val action: ActionName,
    val args: JsonObject? = null,
    val timeoutMs: Int? = null,
)

@Serializable
data class ActionErrorDto(
    val code: String,
    val message: String,
    val details: String? = null,
)

@Serializable
data class ActionResponseDto(
    val id: String? = null,
    val ok: Boolean,
    val tookMs: Long,
    val stateRevision: Long,
    val error: ActionErrorDto? = null,
)
