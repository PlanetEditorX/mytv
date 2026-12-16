package com.mytv.tv.bridge

import android.os.Handler
import com.mytv.tv.ui.AiKeyboardHost
import com.mytv.tv.ui.UiRegistry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** AI 文本输入动作：aiKeyboard 唤起自绘键盘、text 一步写入字段。手动无入口。 */
class AiInputActions(private val mainHandler: Handler) {
    /** 分派 aiKeyboard / text；非本类动作返回 null 交给下一个处理器。 */
    fun handle(
        action: String,
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse? =
        when (action) {
            "aiKeyboard" -> aiKeyboard(args, startedAt)
            "text" -> text(args, startedAt)
            else -> null
        }

    /** {"nodeId":"vod.searchField"} —— 唤起 AI 自绘键盘覆盖层。 */
    fun aiKeyboard(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val nodeId = args.arg("nodeId")
        if (nodeId == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.nodeId")
        }
        val opened = onMainResult { AiKeyboardHost.open(nodeId) }
        return if (opened == true) {
            actionOk(startedAt)
        } else {
            actionError(startedAt, "E_ACTION_UNSUPPORTED", "no input field registered: $nodeId")
        }
    }

    /** {"nodeId":"...","text":"...","submit":true} —— 一步写入字段并可选提交。 */
    fun text(
        args: JsonObject?,
        startedAt: Long,
    ): BridgeResponse {
        val nodeId = args.arg("nodeId")
        val text = args.arg("text")
        if (nodeId == null || text == null) {
            return actionError(startedAt, "E_BAD_REQUEST", "missing args.nodeId or args.text")
        }
        val submit = (args?.get("submit") as? JsonPrimitive)?.content?.toBoolean() ?: false
        val written = onMainResult { AiKeyboardHost.writeText(nodeId, text, submit) }
        return if (written == true) {
            actionOk(startedAt)
        } else {
            actionError(startedAt, "E_ACTION_UNSUPPORTED", "no input field registered: $nodeId")
        }
    }

    /** Compose 状态必须主线程读写；同步等待结果返回给 Bridge 调用方。 */
    private fun <T> onMainResult(block: () -> T): T? {
        var result: T? = null
        val latch = CountDownLatch(1)
        mainHandler.post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        runCatching { latch.await(ACTION_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        return result
    }

    private fun actionOk(startedAt: Long): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        return BridgeResponse.json(
            """{"id":null,"ok":true,"tookMs":$took,"stateRevision":$revision,"error":null}""",
        )
    }

    private fun actionError(
        startedAt: Long,
        code: String,
        message: String,
    ): BridgeResponse {
        val took = System.currentTimeMillis() - startedAt
        val revision = UiRegistry.snapshot().first
        val escaped = BridgeJson.escape(message)
        val body =
            "{\"id\":null,\"ok\":false,\"tookMs\":$took,\"stateRevision\":$revision," +
                "\"error\":{\"code\":\"$code\",\"message\":\"$escaped\"}}"
        return BridgeResponse.json(body)
    }

    companion object {
        private const val ACTION_TIMEOUT_MS = 2_000L
    }
}

private fun JsonObject?.arg(key: String): String? = (this?.get(key) as? JsonPrimitive)?.content
