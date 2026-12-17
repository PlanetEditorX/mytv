package com.mytvnode.node

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.math.min
import kotlin.math.pow

/**
 * 内嵌 Node 聚合服务。
 *
 * 生命周期：
 *   onStartCommand → 后台线程解包源码 → 阻塞跑 node app.js
 *   退出后按 1/2/4/8/…/60s 指数退避重启（对齐 akiralereal/iptv 的容器重启习惯）
 *
 * 运行在独立进程 `:node`，崩溃不影响 UI 进程。
 */
class NodeServerService : Service() {

    companion object {
        private const val TAG = "NodeServerService"
        private const val CHANNEL_ID = "iptv_node_service"
        private const val NOTIFICATION_ID = 1905
        private const val ACTION_STOP = "com.mytvnode.node.STOP"

        fun start(context: Context) {
            val intent = Intent(context, NodeServerService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { Log.e(TAG, "启动聚合服务失败", it) }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, NodeServerService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopping = false

    /** 本轮 node 启动的时间戳，用于状态页显示运行时长 */
    @Volatile
    private var runStartedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundSafe("正在启动聚合服务…")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopping = true
            NodeStatus.update(NodeStatus.State.STOPPED, "已停止")
            NodeStatus.markReady(this, false)
            NodeStatus.onStateChanged?.invoke(NodeStatus.State.STOPPED)
            NodeRuntime.write(this, NodeStatus.State.STOPPED, NodeStatus.port, NodeStatus.restartCount, 0L)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!NodeStatus.enabled(this)) {
            NodeStatus.update(NodeStatus.State.STOPPED, "已关闭")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (worker?.isAlive != true) {
            worker = Thread({ runLoop() }, "iptv-node").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopping = true
        NodeStatus.markReady(this, false)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 主循环

    private fun runLoop() {
        if (!NodeBridge.available) {
            val err = NodeBridge.lastLoadError ?: "未知原因"
            NodeStatus.update(NodeStatus.State.FAILED, "运行时加载失败：$err")
            NodeRuntime.write(this, NodeStatus.State.FAILED, NodeStatus.port, 0, 0L)
            notify("聚合服务不可用：$err")
            return
        }

        var attempt = 0
        while (!stopping && NodeStatus.enabled(this)) {
            try {
                val projectDir = NodeProjectInstaller.ensure(this)
                val dataDir = NodeProjectInstaller.dataDir(this).apply { mkdirs() }

                // 每次拉起前重新仲裁端口：上一轮如果是因为 EADDRINUSE 退出的，
                // 这一步会自动让到下一个空闲端口，而不是死磕同一个
                val port = NodePort.resolve(this, force = true)
                NodeStatus.applyPort(port)

                if (attempt == 0) {
                    NodeStatus.update(NodeStatus.State.STARTING, "正在启动聚合服务…")
                    notify("正在启动聚合服务…")
                }

                runStartedAt = System.currentTimeMillis()
                NodeRuntime.write(
                    this, NodeStatus.State.STARTING, port, NodeStatus.restartCount, runStartedAt
                )
                // 上一轮留下的进度文件必须先清掉：里面有 stage=ready，
                // UI 一读就会以为「这轮已经抓完了」，其实新进程才刚要开始。
                NodeRuntime.clearProgress(this)

                // 就绪探测与 node 主循环并行
                val watcher = Thread({ watchReadiness() }, "iptv-node-watch").also { it.start() }

                // 入口走 bootstrap.mjs 而不是 app.js：libnode 没有编译 ICU，Intl 与
                // TextDecoder 的 fatal/GBK 行为都和线上 Node 不一样，上游有几个模块依赖这两处。
                // bootstrap.mjs 补完垫片后 await import('./app.js')，载荷不变。
                // 以前这里写的是 app.js，垫片一直没接上——缺 Intl 的模块只能各自失败降级。
                val entry = if (File(projectDir, "bootstrap.mjs").isFile) "bootstrap.mjs" else "app.js"
                val code = NodeBridge.nativeStart(
                    arrayOf("node", entry),
                    projectDir.absolutePath,
                    dataDir.absolutePath,
                    port,
                )
                watcher.interrupt()

                NodeStatus.markReady(this, false)
                if (stopping) break

                attempt++
                NodeStatus.restartCount = attempt
                val delayMs = backoffMs(attempt)
                NodeStatus.update(
                    NodeStatus.State.STARTING,
                    "服务退出（code=$code），${delayMs / 1000}s 后重启"
                )
                NodeRuntime.write(this, NodeStatus.State.STARTING, NodeStatus.port, attempt, 0L)
                notify("聚合服务已退出，${delayMs / 1000}s 后重启")
                Log.w(TAG, "node 退出 code=$code，第 $attempt 次重启，等待 ${delayMs}ms")
                Thread.sleep(delayMs)
            } catch (t: InterruptedException) {
                break
            } catch (t: Throwable) {
                if (stopping) break
                attempt++
                val delayMs = backoffMs(attempt)
                Log.e(TAG, "聚合服务异常，第 $attempt 次重试", t)
                NodeStatus.update(
                    NodeStatus.State.FAILED,
                    "启动失败：${t.message}（${delayMs / 1000}s 后重试）"
                )
                notify("聚合服务启动失败：${t.message}")
                runCatching { Thread.sleep(delayMs) }
            }
        }

        NodeStatus.markReady(this, false)
        if (!stopping) {
            NodeStatus.update(NodeStatus.State.STOPPED, "已停止")
            NodeRuntime.write(this, NodeStatus.State.STOPPED, NodeStatus.port, NodeStatus.restartCount, 0L)
            notify("聚合服务已停止")
        }
    }

    private fun backoffMs(attempt: Int): Long {
        val base = 1000L * 2.0.pow(min(attempt - 1, 6)).toLong()
        return min(base, 60_000L)
    }

    // ------------------------------------------------------------------ 就绪探测

    private fun watchReadiness() {
        val deadline = System.currentTimeMillis() + 5 * 60 * 1000
        while (!Thread.currentThread().isInterrupted && System.currentTimeMillis() < deadline) {
            if (portOpen()) {
                NodeStatus.update(NodeStatus.State.RUNNING, "聚合服务运行中")
                NodeStatus.markReady(this, true)
                NodeStatus.restartCount = 0
                NodeRuntime.write(
                    this, NodeStatus.State.RUNNING, NodeStatus.port, 0, runStartedAt
                )
                notify("聚合服务运行中 · 端口 ${NodeStatus.port}")
                Log.i(TAG, "聚合服务已就绪 :${NodeStatus.port}")
                return
            }
            runCatching { Thread.sleep(1500) }
        }
        Log.w(TAG, "就绪探测超时")
        NodeStatus.update(NodeStatus.State.STARTING, "等待服务就绪…")
        notify("聚合服务启动较慢，仍在等待…")
    }

    private fun portOpen(): Boolean = runCatching {
        Socket().use {
            it.connect(InetSocketAddress("127.0.0.1", NodeStatus.port), 1200)
        }
        true
    }.getOrDefault(false)

    // ------------------------------------------------------------------ 通知

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "聚合服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "本机运行直播源聚合服务"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(text: String): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("电视直播 · 内置聚合")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply { launch?.let { setContentIntent(it) } }
            .build()
    }

    private fun startForegroundSafe(text: String) = runCatching {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(text),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else 0,
        )
    }.onFailure { Log.e(TAG, "startForeground 失败", it) }

    private fun notify(text: String) = runCatching {
        val nm = getSystemService(NotificationManager::class.java) ?: return@runCatching
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }.getOrElse { }
}
