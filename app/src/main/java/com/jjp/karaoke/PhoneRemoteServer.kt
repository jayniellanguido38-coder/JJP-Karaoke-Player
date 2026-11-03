
package com.jjp.karaoke

import android.content.Context
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Local HTTP + WebSocket server for JJP Karaoke Phone Remote.
 *
 * GET /                  -> phone-remote.html
 * GET /monitor-frame.jpg -> latest JPEG frame from MainActivity
 * WS  /ws                -> remote commands and TV updates
 */
class PhoneRemoteServer(
    context: Context,
    private val port: Int = 8080
) {
    private val appContext = context.applicationContext

    private val clients =
        ConcurrentHashMap.newKeySet<DefaultWebSocketServerSession>()

    private val serverScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var stopServer: (() -> Unit)? = null

    fun start(
        onCommand: (String) -> Unit,
        onClientConnected: (() -> Unit)? = null,
        monitorFrameProvider: (() -> ByteArray?)? = null
    ): Result<Unit> {

        if (stopServer != null) {
            return Result.success(Unit)
        }

        return runCatching {
            val engine = embeddedServer(
                factory = Netty,
                host = "0.0.0.0",
                port = port
            ) {
                install(WebSockets)

                routing {

                    get("/") {
                        val html = withContext(Dispatchers.IO) {
                            appContext.assets
                                .open("phone-remote.html")
                                .bufferedReader()
                                .use { it.readText() }
                        }

                        call.respondText(
                            html,
                            ContentType.Text.Html
                        )
                    }

                    // Phone Playback Monitor image endpoint
                    get("/monitor-frame.jpg") {

                        val frameBytes: ByteArray? = try {
                            monitorFrameProvider?.invoke()
                        } catch (_: Exception) {
                            null
                        }

                        if (frameBytes == null || frameBytes.isEmpty()) {

                            call.respond(HttpStatusCode.NoContent)

                        } else {

                            call.respondBytes(
                                bytes = frameBytes,
                                contentType = ContentType.parse("image/jpeg"),
                                status = HttpStatusCode.OK
                            )
                        }
                    }

                    // Phone Remote WebSocket
                    webSocket("/ws") {

                        clients.add(this)

                        try {
                            onClientConnected?.invoke()

                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    try {
                                        onCommand(frame.readText())
                                    } catch (_: Exception) {
                                        // Keep connection alive if a command is invalid.
                                    }
                                }
                            }

                        } finally {
                            clients.remove(this)
                        }
                    }
                }
            }

            engine.start(wait = false)

            stopServer = {
                clients.clear()

                engine.stop(
                    gracePeriodMillis = 500,
                    timeoutMillis = 1500
                )
            }
        }
    }

    fun broadcast(message: String) {
        serverScope.launch {

            val disconnected =
                mutableListOf<DefaultWebSocketServerSession>()

            for (client in clients) {
                try {
                    client.send(Frame.Text(message))
                } catch (_: Exception) {
                    disconnected.add(client)
                }
            }

            clients.removeAll(disconnected.toSet())
        }
    }

    fun stop() {
        val stopAction = stopServer
        stopServer = null

        try {
            stopAction?.invoke()
        } catch (_: Exception) {
            // Ignore an already-stopped server.
        }
    }

    fun isRunning(): Boolean = stopServer != null

    fun getPort(): Int = port
}
