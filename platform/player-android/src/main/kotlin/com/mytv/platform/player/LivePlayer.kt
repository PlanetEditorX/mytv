package com.mytv.platform.player

import android.content.Context
import android.view.View

/** 直播播放器抽象：Media3 / IJK 等内核实现同一套最小接口。 */
interface LivePlayer {
    fun surfaceView(context: Context): View

    fun play(url: String)

    fun stop()

    fun pause()

    fun resume()

    fun release()
}
