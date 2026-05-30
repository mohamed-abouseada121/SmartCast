package com.smartcast.mobile

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import org.json.JSONObject

class CastControlClient(
    private val onStatus: (String) -> Unit,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient()
    private val handler = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var lastHost: String? = null
    private var lastPort: Int? = null
    private var pendingMessage: String? = null
    private var pendingStatus: String? = null
    private var retryAttemptsRemaining = 0

    fun connect(host: String, port: Int) {
        lastHost = host
        lastPort = port
        retryAttemptsRemaining = 5
        openSocket(host, port)
    }

    private fun openSocket(host: String, port: Int) {
        socket?.close(1000, "Reconnect")
        val request = Request.Builder()
            .url("ws://$host:$port/control")
            .build()

        onStatus("Connecting to $host:$port")
        socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    retryAttemptsRemaining = 0
                    onStatus("Connected")
                    webSocket.send(JSONObject().put("action", "hello").toString())
                    val queuedMessage = pendingMessage
                    val queuedStatus = pendingStatus
                    if (queuedMessage != null) {
                        if (webSocket.send(queuedMessage)) {
                            onStatus(queuedStatus ?: "Sent")
                        } else {
                            onStatus("Send failed")
                        }
                        pendingMessage = null
                        pendingStatus = null
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    onStatus(formatStatus(text))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (socket == webSocket) onStatus("Closing: $reason")
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (socket == webSocket) {
                        socket = null
                        onStatus("Disconnected")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (socket != webSocket) return
                    socket = null
                    val details = listOfNotNull(
                        t::class.java.simpleName.takeIf { it.isNotBlank() },
                        t.message?.takeIf { it.isNotBlank() },
                        response?.code?.let { "HTTP $it" },
                    ).joinToString(": ")
                    onStatus("Failed: ${details.ifBlank { "unknown" }}")
                    sendHttpFallback(
                        lastHost ?: return,
                        lastPort ?: return,
                        JSONObject().put("action", "hello").toString(),
                        "Connected over HTTP",
                    )
                    retryPendingMessage()
                    retryConnection()
                }
            },
        )
    }

    fun disconnect() {
        socket?.close(1000, "User disconnected")
        socket = null
        onStatus("Disconnected")
    }

    fun play(url: String, title: String) {
        val message = JSONObject()
            .put("action", "play")
            .put("url", url)
            .put("title", title)
            .toString()
        send(message, "Play sent: $title")
    }

    fun sendAction(action: String) {
        send(JSONObject().put("action", action).toString(), "Sent: $action")
    }

    fun seekBy(deltaMs: Long) {
        val message = JSONObject()
            .put("action", "seekBy")
            .put("deltaMs", deltaMs)
            .toString()
        val seconds = deltaMs / 1000
        send(message, "Seek ${if (seconds >= 0) "+$seconds" else seconds}s")
    }

    private fun send(message: String, successStatus: String) {
        val host = lastHost
        val port = lastPort
        if (host == null || port == null) {
            onStatus("Not connected")
            return
        }

        sendHttpFallback(host, port, message, successStatus)
    }

    private fun formatStatus(text: String): String {
        return runCatching {
            val json = JSONObject(text)
            if (json.optString("type") != "status") return@runCatching text
            val message = json.optString("message", json.optString("state", "Status"))
            val positionMs = json.optLong("positionMs", 0L)
            val durationMs = json.optLong("durationMs", 0L)
            if (durationMs > 0) {
                "$message (${formatTime(positionMs)} / ${formatTime(durationMs)})"
            } else {
                message
            }
        }.getOrElse { text }
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private fun retryPendingMessage() {
        val host = lastHost ?: return
        val port = lastPort ?: return
        if (pendingMessage == null) return
        handler.postDelayed({ openSocket(host, port) }, 500)
    }

    private fun retryConnection() {
        val host = lastHost ?: return
        val port = lastPort ?: return
        if (pendingMessage != null || retryAttemptsRemaining <= 0) return
        retryAttemptsRemaining -= 1
        handler.postDelayed({ openSocket(host, port) }, 1_000)
    }

    private fun sendHttpFallback(
        host: String,
        port: Int,
        message: String,
        successStatus: String,
    ) {
        val request = Request.Builder()
            .url("http://$host:$port/control")
            .post(message.toRequestBody(jsonMediaType))
            .build()

        onStatus("Sending over HTTP")
        client.newCall(request).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    handler.post {
                        onStatus("HTTP failed: ${e::class.java.simpleName}")
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val text = it.body?.string().orEmpty()
                        handler.post {
                            if (it.isSuccessful) {
                                onStatus(formatStatus(text).ifBlank { successStatus })
                            } else {
                                onStatus("HTTP failed: ${it.code}")
                            }
                        }
                    }
                }
            },
        )
    }
}
