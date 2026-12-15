package com.mytv.tv.bridge

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** AI Bridge 的输入注入：按坐标点一次（Compose 可点击节点也能响应）。 */
internal object BridgeInput {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun tap(
        activity: ComponentActivity,
        x: Float,
        y: Float,
    ): Boolean {
        val latch = CountDownLatch(1)
        var handled = false
        mainHandler.post {
            try {
                val decor = activity.window?.decorView
                if (decor != null) {
                    val now = SystemClock.uptimeMillis()
                    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                    val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, x, y, 0)
                    handled = decor.dispatchTouchEvent(down) or decor.dispatchTouchEvent(up)
                    down.recycle()
                    up.recycle()
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        return handled
    }
}
