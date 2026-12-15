package com.mytv.tv.plugin

import app.cash.quickjs.QuickJs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 插件宿主桥：跨 QuickJS 边界只允许 String/Int/Boolean（真机实测 long 与自定义对象都不支持），
 * 复杂结构一律用 JSON 字符串传递。
 */
interface PluginHostBridge {
    fun httpGet(
        url: String,
        headersJson: String,
    ): String

    /** 批量拉取（宿主并发），返回 JSON 数组，顺序与入参一致。 */
    fun httpGetAll(urlsJson: String): String

    fun log(
        level: String,
        message: String,
    ): Boolean

    fun cacheGet(key: String): String

    fun cacheSet(
        key: String,
        value: String,
    ): Boolean

    fun nowMs(): String

    fun domainAllowed(url: String): Boolean
}

class HttpHostBridge(
    private val allowedDomains: List<String>,
    private val onLog: (String, String) -> Unit = { _, _ -> },
) : PluginHostBridge {
    private val cache = mutableMapOf<String, String>()

    override fun httpGet(
        url: String,
        headersJson: String,
    ): String {
        if (!domainAllowed(url)) {
            error("domain not allowed: $url")
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        val headers = parseHeaders(headersJson)
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            connection.setRequestProperty("User-Agent", USER_AGENT)
        }
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        return try {
            val status = connection.responseCode
            val stream = if (status in HTTP_OK_MIN..HTTP_OK_MAX) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val escaped = escapeJson(body)
            """{"status":$status,"headers":{},"body":"$escaped"}"""
        } finally {
            connection.disconnect()
        }
    }

    override fun httpGetAll(urlsJson: String): String {
        val urls = parseUrls(urlsJson)
        if (urls.isEmpty()) {
            return "[]"
        }
        val pool = Executors.newFixedThreadPool(minOf(urls.size, MAX_PARALLEL))
        return try {
            val futures = urls.map { url -> pool.submit<String> { httpGet(url, "{}") } }
            val parts = futures.map { future -> runCatching { future.get() }.getOrElse { errorResponse(it.message) } }
            parts.joinToString(prefix = "[", postfix = "]", separator = ",")
        } finally {
            pool.shutdownNow()
        }
    }

    private fun parseUrls(urlsJson: String): List<String> {
        val element = runCatching { Json.parseToJsonElement(urlsJson) }.getOrNull() as? JsonArray ?: return emptyList()
        return element.mapNotNull { it.jsonPrimitive.contentOrNull }
    }

    /** 插件传入的请求头（仅字符串值）；兼容部分插件传整套 init（带 headers 字段）。 */
    private fun parseHeaders(headersJson: String): Map<String, String> {
        val root = runCatching { Json.parseToJsonElement(headersJson) as? JsonObject }.getOrNull() ?: return emptyMap()
        val obj = (root["headers"] as? JsonObject) ?: root
        return obj.entries
            .mapNotNull { (name, value) ->
                val text = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                if (name.isBlank() || hasLineBreak(name) || hasLineBreak(text)) {
                    return@mapNotNull null
                }
                name to text
            }.toMap()
    }

    private fun hasLineBreak(text: String): Boolean = text.any { it == '\r' || it == '\n' }

    /** 转义控制字符（≤0x1F），否则二进制/文本体会产生非法 JSON。 */
    private fun escapeJson(raw: String): String {
        val out = StringBuilder(raw.length + BUFFER_SLACK)
        for (ch in raw) {
            when {
                ch == '\\' -> out.append("\\\\")
                ch == '"' -> out.append("\\\"")
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch < ' ' -> out.append("\\u").append(ch.code.toString(HEX_RADIX).padStart(UNICODE_ESCAPE_LEN, '0'))
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun errorResponse(message: String?): String {
        val escaped = escapeJson(message ?: "request failed")
        return """{"status":0,"headers":{},"body":"$escaped"}"""
    }

    override fun log(
        level: String,
        message: String,
    ): Boolean {
        onLog(level, message)
        return true
    }

    override fun cacheGet(key: String): String = cache[key] ?: ""

    override fun cacheSet(
        key: String,
        value: String,
    ): Boolean {
        cache[key] = value
        return true
    }

    override fun nowMs(): String = System.currentTimeMillis().toString()

    override fun domainAllowed(url: String): Boolean {
        if (allowedDomains.contains("*")) {
            return true
        }
        val host = runCatching { URL(url).host ?: "" }.getOrDefault("")
        if (host.isEmpty()) {
            return false
        }
        val matched = allowedDomains.any { pattern -> matchesDomain(pattern, host) }
        return matched
    }

    private fun matchesDomain(
        pattern: String,
        host: String,
    ): Boolean {
        if (pattern == host) {
            return true
        }
        if (!pattern.startsWith("*.")) {
            return false
        }
        return host.endsWith(pattern.removePrefix("*"))
    }

    companion object {
        private const val TIMEOUT_MS = 8_000
        private const val MAX_PARALLEL = 4
        private const val BUFFER_SLACK = 16
        private const val HEX_RADIX = 16
        private const val UNICODE_ESCAPE_LEN = 4
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
        private const val USER_AGENT = "mytv-plugin/0.1"
    }
}

/**
 * QuickJS 插件运行时（P2 简化版）：
 * - 注入同步 `ctx`（http/cache/log/i18n/now），插件里的 `await` 对同步值等价；
 * - 把 ESM 的 `export [async] function` 降级成 `globalThis.x = function`；
 * - 每次调用在独立单线程 executor 上执行，超时 3s 则丢弃实例。
 */
class PluginRuntime(
    private val host: PluginHostBridge,
    private val timeoutMs: Long = 3_000,
) {
    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "mytv-plugin-js").apply { isDaemon = true }
        }
    private var quickJs: QuickJs? = null
    private var loaded = false

    fun load(mainJs: String) {
        rejectUnsupported(mainJs)
        val transformed = downgradeEsm(mainJs)
        runWithTimeout { js ->
            js.set(HOST, PluginHostBridge::class.java, host)
            js.evaluate(BOOTSTRAP, "mytv-bootstrap.js")
            js.evaluate(transformed, "plugin-main.js")
            loaded = true
            Unit
        }
    }

    /** 返回插件函数的 JSON 结果字符串；失败抛异常。 */
    fun call(
        fn: String,
        argsJson: String,
    ): String {
        check(loaded) { "plugin not loaded" }
        val script = "JSON.stringify(globalThis.$fn(ctx, $argsJson))"
        return runWithTimeout { js -> js.evaluate(script, "plugin-call.js")?.toString() ?: "null" }
    }

    fun close() {
        runCatching { quickJs?.close() }
        quickJs = null
        loaded = false
        executor.shutdownNow()
    }

    private fun <T> runWithTimeout(block: (QuickJs) -> T): T {
        val future =
            executor.submit<T> {
                val js = ensureInstance()
                block(js)
            }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            future.cancel(true)
            runCatching { quickJs?.close() }
            quickJs = null
            loaded = false
            throw IllegalStateException("plugin call timeout after ${timeoutMs}ms", error)
        }
    }

    private fun ensureInstance(): QuickJs {
        val existing = quickJs
        if (existing != null) {
            return existing
        }
        val created = QuickJs.create()
        quickJs = created
        return created
    }

    /** P2 同步 ctx 不支持 Promise/定时器：加载期直接拒绝，避免静默拿到空结果。 */
    private fun rejectUnsupported(source: String) {
        val hit = FORBIDDEN_TOKENS.firstOrNull { token -> source.contains(token) } ?: return
        error("plugin uses unsupported JS feature: $hit (P2 sync ctx; use ctx.http.getAll for concurrency)")
    }

    fun downgradeEsm(source: String): String {
        var out = source
        out = out.replace(EXPORT_ASYNC_FN, "globalThis.$1 = function $1(")
        out = out.replace(EXPORT_FN, "globalThis.$1 = function $1(")
        out = out.replace(EXPORT_CONST, "globalThis.$1 = ")
        // P2 的 ctx 是同步的：去掉 async 后 body 里不能留 await，直接消除关键字。
        out = out.replace(AWAIT_KEYWORD, "")
        return out
    }

    companion object {
        private const val HOST = "__host"
        private val EXPORT_ASYNC_FN = Regex("export\\s+async\\s+function\\s+(\\w+)\\s*\\(")
        private val EXPORT_FN = Regex("export\\s+function\\s+(\\w+)\\s*\\(")
        private val EXPORT_CONST = Regex("export\\s+const\\s+(\\w+)\\s*=")
        private val AWAIT_KEYWORD = Regex("\\bawait\\s+")
        private val FORBIDDEN_TOKENS = listOf("Promise", "setTimeout", "setInterval", "queueMicrotask")

        private val BOOTSTRAP =
            """
            var ctx = {
              http: {
                get: function (url, init) {
                  var raw = __host.httpGet(String(url), JSON.stringify((init && init.headers) || {}));
                  var res = JSON.parse(raw);
                  return {
                    status: res.status,
                    headers: res.headers || {},
                    text: function () { return res.body; },
                    json: function () { return JSON.parse(res.body); }
                  };
                },
                post: function (url, body, init) {
                  return ctx.http.get(String(url), init);
                },
                getAll: function (urls) {
                  var raw = __host.httpGetAll(JSON.stringify(urls));
                  return JSON.parse(raw).map(function (res) {
                    return {
                      status: res.status,
                      headers: res.headers || {},
                      text: function () { return res.body; },
                      json: function () { return JSON.parse(res.body); }
                    };
                  });
                }
              },
              cache: {
                get: function (key) { var v = __host.cacheGet(String(key)); return v === '' ? null : v; },
                set: function (key, value) { return __host.cacheSet(String(key), String(value)); }
              },
              log: {
                debug: function (m) { return __host.log('debug', String(m)); },
                info: function (m) { return __host.log('info', String(m)); },
                warn: function (m) { return __host.log('warn', String(m)); },
                error: function (m) { return __host.log('error', String(m)); }
              },
              i18n: { t: function (key, fallback) { return fallback || key; } },
              now: function () { return Number(__host.nowMs()); }
            };
            """.trimIndent()
    }
}
