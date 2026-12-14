package com.mytv.tv.plugin

import app.cash.quickjs.QuickJs

/**
 * QuickJS spike：验证 armeabi-v7a 上能否加载并执行脚本。
 * 仅用于 P2 技术验证，通过 AI Bridge 的 evalJs 动作调用；不做插件沙箱（那是 P3 的事）。
 */
object JsSpike {
    fun evaluate(script: String): String {
        val quickJs = QuickJs.create()
        return try {
            val result = quickJs.evaluate(script)
            result?.toString() ?: "null"
        } finally {
            quickJs.close()
        }
    }

    fun version(): String = evaluate("1 + 1").let { "quickjs-ready=$it" }
}
