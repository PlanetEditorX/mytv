package com.mytv.core.diagnostics

import kotlinx.serialization.Serializable

/**
 * AI Bridge 路由契约（v1）。
 * 与 `core/protocol/openapi.yaml` 一一对应；这里是 Kotlin 侧的常量与外壳类型，
 * 具体 HTTP 服务实现放到 P1，客户端/MCP 只依赖这些常量。
 */
object AiBridgeRoutes {
    const val BASE_PATH: String = "/v1"

    const val PAIR: String = "$BASE_PATH/pair"
    const val STATE: String = "$BASE_PATH/state"
    const val UI_TREE: String = "$BASE_PATH/ui/tree"
    const val ACTIONS: String = "$BASE_PATH/actions"
    const val EVENTS: String = "$BASE_PATH/events"
    const val DIAGNOSTICS_BUNDLE: String = "$BASE_PATH/diagnostics/bundle"
    const val RECIPES_RUN: String = "$BASE_PATH/recipes/run"
    const val STREAM: String = "$BASE_PATH/stream"

    val ALL: List<String> =
        listOf(PAIR, STATE, UI_TREE, ACTIONS, EVENTS, DIAGNOSTICS_BUNDLE, RECIPES_RUN, STREAM)
}

@Serializable
enum class BridgeScope {
    READONLY,
    CONTROL,
}

@Serializable
data class PairRequest(
    val code: String,
)

@Serializable
data class PairResponse(
    val token: String,
    val scope: BridgeScope,
)

@Serializable
data class BridgeError(
    val code: String,
    val message: String,
    val details: String? = null,
)

object AiBridgeHeaders {
    const val AUTHORIZATION: String = "Authorization"
    const val READONLY: String = "X-Readonly"
    const val READONLY_TRUE: String = "1"
}

object AiBridgeDefaults {
    const val PORT: Int = 8686
    const val EVENT_RING_MINUTES: Int = 10
    const val EVENT_RING_CAPACITY: Int = 5000
    const val UI_TREE_NODE_LIMIT: Int = 1500
}
