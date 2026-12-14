package com.mytv.core.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class RpcError(
    val code: Int,
    val message: String,
    val data: String? = null,
)

@Serializable
data class RpcRequest(
    val id: String? = null,
    val method: String,
    val params: JsonElement? = null,
)

@Serializable
data class RpcResponse(
    val id: String? = null,
    val result: JsonElement? = null,
    val error: RpcError? = null,
)
