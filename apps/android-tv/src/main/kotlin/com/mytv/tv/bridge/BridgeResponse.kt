package com.mytv.tv.bridge

data class BridgeResponse(
    val status: Int,
    val contentType: String,
    val body: String,
    val bytes: ByteArray? = null,
) {
    companion object {
        fun json(body: String): BridgeResponse = BridgeResponse(200, "application/json; charset=utf-8", body)

        fun html(body: String): BridgeResponse = BridgeResponse(200, "text/html; charset=utf-8", body)

        fun binary(
            contentType: String,
            bytes: ByteArray,
        ): BridgeResponse = BridgeResponse(200, contentType, "", bytes)

        fun error(
            status: Int,
            code: String,
            message: String,
        ): BridgeResponse {
            val body = """{"code":"$code","message":"${BridgeJson.escape(message)}"}"""
            return BridgeResponse(status, "application/json; charset=utf-8", body)
        }
    }
}

interface BridgeApi {
    fun handle(
        method: String,
        path: String,
        query: Map<String, String>,
        body: String,
        token: String?,
        readonly: Boolean,
    ): BridgeResponse
}

object BridgeJson {
    fun escape(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

    fun str(value: String?): String = if (value == null) "null" else "\"${escape(value)}\""

    fun bool(value: Boolean): String = if (value) "true" else "false"
}
