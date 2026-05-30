package com.smartcast.tv

import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoWSD
import fi.iki.elonen.NanoWSD.WebSocket
import fi.iki.elonen.NanoWSD.WebSocketFrame
import fi.iki.elonen.NanoWSD.WebSocketFrame.CloseCode
import java.io.IOException

class CastControlServer(
    port: Int,
    private val onEvent: (String) -> Unit,
    private val onCommand: (String) -> String?,
) : NanoWSD(port) {
    private val clients = mutableSetOf<WebSocket>()

    override fun openWebSocket(handshake: IHTTPSession): WebSocket {
        return ControlSocket(handshake)
    }

    override fun serveHttp(session: IHTTPSession): Response {
        if (session.uri != "/control" || session.method != Method.POST) {
            return newFixedLengthResponse(
                Response.Status.NOT_FOUND,
                "text/plain",
                "Not found",
            )
        }

        return runCatching {
            val body = mutableMapOf<String, String>()
            session.parseBody(body)
            val message = body["postData"].orEmpty()
            val response = onCommand(message) ?: """{"type":"status","state":"ok","message":"OK"}"""
            newFixedLengthResponse(Response.Status.OK, "application/json", response)
        }.getOrElse { error ->
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json",
                """{"type":"status","state":"error","message":"${error.message ?: "HTTP command error"}"}""",
            )
        }
    }

    private inner class ControlSocket(handshake: IHTTPSession) : WebSocket(handshake) {
        override fun onOpen() {
            synchronized(clients) {
                clients += this
            }
            onEvent("Mobile connected")
        }

        override fun onClose(
            code: CloseCode?,
            reason: String?,
            initiatedByRemote: Boolean,
        ) {
            val hasClients = synchronized(clients) {
                clients -= this
                clients.isNotEmpty()
            }
            onEvent(if (hasClients) "Mobile connected" else "Mobile disconnected")
        }

        override fun onMessage(message: WebSocketFrame) {
            val text = message.textPayload ?: ""
            onEvent("Received: $text")
            val response = onCommand(text)
            if (response != null) {
                send(response)
            }
        }

        override fun onPong(pong: WebSocketFrame) = Unit

        override fun onException(exception: IOException?) {
            val hasClients = synchronized(clients) {
                clients -= this
                clients.isNotEmpty()
            }
            onEvent(
                if (hasClients) {
                    "Mobile connected"
                } else {
                    "Socket error: ${exception?.message ?: "unknown"}"
                },
            )
        }
    }
}
