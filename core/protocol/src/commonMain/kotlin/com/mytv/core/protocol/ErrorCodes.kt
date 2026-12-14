package com.mytv.core.protocol

object ErrorCodes {
    const val TIMEOUT: String = "E_TIMEOUT"
    const val NO_LINE_AVAILABLE: String = "E_NO_LINE_AVAILABLE"
    const val PLAYER_ERROR: String = "E_PLAYER_ERROR"
    const val OFFLINE: String = "E_OFFLINE"
    const val PLUGIN_FAILED: String = "E_PLUGIN_FAILED"
    const val PLUGIN_INVALID_SIG: String = "E_PLUGIN_INVALID_SIG"
    const val ACTION_UNSUPPORTED: String = "E_ACTION_UNSUPPORTED"
    const val BUSY: String = "E_BUSY"
    const val UNAUTHORIZED: String = "E_UNAUTHORIZED"
    const val READONLY: String = "E_READONLY"

    val ALL: List<String> =
        listOf(
            TIMEOUT,
            NO_LINE_AVAILABLE,
            PLAYER_ERROR,
            OFFLINE,
            PLUGIN_FAILED,
            PLUGIN_INVALID_SIG,
            ACTION_UNSUPPORTED,
            BUSY,
            UNAUTHORIZED,
            READONLY,
        )
}
