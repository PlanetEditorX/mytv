package com.mytv.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BoundsDto(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

@Serializable
data class ScrollDto(
    val vertical: Boolean,
    val offsetPx: Int,
    val maxPx: Int,
)

@Serializable
enum class UiRole {
    @SerialName("PAGE")
    PAGE,

    @SerialName("NAV_RAIL")
    NAV_RAIL,

    @SerialName("NAV_ITEM")
    NAV_ITEM,

    @SerialName("LIST")
    LIST,

    @SerialName("LIST_ITEM")
    LIST_ITEM,

    @SerialName("BUTTON")
    BUTTON,

    @SerialName("TEXT")
    TEXT,

    @SerialName("IMAGE")
    IMAGE,

    @SerialName("PLAYER")
    PLAYER,

    @SerialName("SEARCH_FIELD")
    SEARCH_FIELD,

    @SerialName("TOGGLE")
    TOGGLE,

    @SerialName("PROGRESS")
    PROGRESS,

    @SerialName("DIALOG")
    DIALOG,

    @SerialName("SHEET")
    SHEET,

    @SerialName("ERROR_PAGE")
    ERROR_PAGE,

    @SerialName("TOAST")
    TOAST,

    @SerialName("KEYBOARD")
    KEYBOARD,

    @SerialName("UNKNOWN")
    UNKNOWN,
}

@Serializable
data class UiNodeDto(
    val id: String,
    val parentId: String? = null,
    val index: Int,
    val role: UiRole,
    val text: String? = null,
    val label: String? = null,
    val value: String? = null,
    val bounds: BoundsDto,
    val focusable: Boolean,
    val focused: Boolean,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val scroll: ScrollDto? = null,
    val actions: List<String> = emptyList(),
)

@Serializable
data class UiTreeDto(
    val schemaVersion: Int = ProtocolVersion.CURRENT,
    val ts: Long,
    val revision: Long,
    val rootId: String,
    val nodes: List<UiNodeDto>,
    val truncated: Boolean = false,
)
