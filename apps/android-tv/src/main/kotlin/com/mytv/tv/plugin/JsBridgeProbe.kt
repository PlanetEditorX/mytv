package com.mytv.tv.plugin

import app.cash.quickjs.QuickJs

/**
 * QuickJS 桥接探针：确认宿主方法可用的参数/返回类型。
 * 已知限制（真机实测）：返回自定义对象 → Unsupported Java type；返回 long → Unsupported Java type。
 * 目标：确认 String / Int / Boolean 是否可用，异常是否可捕获。
 */
object JsBridgeProbe {
    interface Probe {
        fun echo(text: String): String

        fun add(
            a: Int,
            b: Int,
        ): Int

        fun bigStr(): String

        fun flag(): Boolean

        fun failing(): String
    }

    class ProbeImpl : Probe {
        override fun echo(text: String): String = "echo:$text"

        override fun add(
            a: Int,
            b: Int,
        ): Int = a + b

        override fun bigStr(): String = "1700000000000"

        override fun flag(): Boolean = true

        override fun failing(): String = error("probe failure")
    }

    private const val SCRIPT =
        """
        var out = {};
        try { out.echo = probe.echo('x'); out.echoType = typeof probe.echo('x'); } catch (e) { out.echoError = String(e); }
        try { out.add = probe.add(2, 3); out.addType = typeof probe.add(2, 3); } catch (e) { out.addError = String(e); }
        try { out.bigStr = probe.bigStr(); } catch (e) { out.bigStrError = String(e); }
        try { out.flag = String(probe.flag()); out.flagType = typeof probe.flag(); } catch (e) { out.flagError = String(e); }
        try { probe.failing(); out.failing = 'no-error'; } catch (e) { out.failingError = String(e); }
        JSON.stringify(out);
        """

    fun run(): String {
        val quickJs = QuickJs.create()
        return try {
            quickJs.set("probe", Probe::class.java, ProbeImpl())
            quickJs.evaluate(SCRIPT)?.toString() ?: "null"
        } finally {
            quickJs.close()
        }
    }
}
