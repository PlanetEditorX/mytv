package com.mytv.tv.bridge

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * 极简 HTTP/1.1 服务：只支持 GET/POST，够 AI Bridge 用。
 * 默认只监听局域网地址（绑定 0.0.0.0，但校验来源 IP 必须为私网）。
 */
class BridgeServer(
    private val port: Int,
    private val api: BridgeApi,
) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (running) {
            return
        }
        running = true
        thread(name = "mytv-bridge", isDaemon = true) {
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("0.0.0.0", port))
                serverSocket = socket
                Log.i(TAG, "AI Bridge listening on 0.0.0.0:$port")
                while (running) {
                    val client = socket.accept()
                    thread(name = "mytv-bridge-conn", isDaemon = true) {
                        handleClient(client)
                    }
                }
            } catch (error: SocketException) {
                if (running) {
                    Log.w(TAG, "bridge socket error: ${error.message}")
                }
            } catch (error: Exception) {
                Log.e(TAG, "bridge failed to start", error)
            }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                write(socket, BridgeResponse.error(400, "E_BAD_REQUEST", "malformed request line"))
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) {
                    break
                }
                val index = line.indexOf(':')
                if (index > 0) {
                    headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val body =
                if (contentLength > 0) {
                    val buffer = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val count = reader.read(buffer, read, contentLength - read)
                        if (count < 0) {
                            break
                        }
                        read += count
                    }
                    String(buffer, 0, read)
                } else {
                    ""
                }

            if (!isPrivateOrLoopback(socket.inetAddress?.hostAddress)) {
                write(socket, BridgeResponse.error(403, "E_UNAUTHORIZED", "LAN only"))
                return
            }

            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            val token = headers["authorization"]?.removePrefix("Bearer ")?.trim()
            val readonly = headers["x-readonly"] == "1"

            val response =
                try {
                    api.handle(method, path, query, body, token, readonly)
                } catch (error: Exception) {
                    Log.e(TAG, "handler error", error)
                    BridgeResponse.error(500, "E_INTERNAL", error.message ?: "internal error")
                }
            write(socket, response)
        }
    }

    private fun write(
        socket: Socket,
        response: BridgeResponse,
    ) {
        val payload = response.bytes ?: response.body.toByteArray(Charsets.UTF_8)
        val header =
            buildString {
                append("HTTP/1.1 ${response.status} ${statusText(response.status)}\r\n")
                append("Content-Type: ${response.contentType}\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.UTF_8))
            write(payload)
            flush()
        }
    }

    private fun statusText(status: Int): String =
        when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) {
            return emptyMap()
        }
        return raw.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) {
                null
            } else {
                pair.substring(0, index) to pair.substring(index + 1)
            }
        }.toMap()
    }

    private fun isPrivateOrLoopback(host: String?): Boolean {
        if (host == null) {
            return false
        }
        if (host == "127.0.0.1" || host == "::1") {
            return true
        }
        if (host.startsWith("10.") || host.startsWith("192.168.")) {
            return true
        }
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            return second in 16..31
        }
        return host.startsWith("fe80:") || host.startsWith("fd")
    }

    companion object {
        private const val TAG = "MYTV_BRIDGE"
    }
}
