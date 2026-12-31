package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.ssh.RemoteShell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException

/** What a [WebShell] opens. */
sealed interface ShellTarget {
    data object Nas : ShellTarget
    data class App(val app: String, val containerId: String) : ShellTarget
    data class Guest(val machine: Machine) : ShellTarget
}

class ShellDeniedException(reason: String) : IOException(reason)

/**
 * The shell of TrueNAS's own web page. It needs no SSH service, and also reaches inside apps and machines.
 *
 * It has its own API connection, so that it outlives the screens: that connection is also what resizes it.
 */
class WebShell private constructor(private val rpc: RpcClient) : RemoteShell {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val output = Channel<ByteArray>(Channel.UNLIMITED)
    private val connected = CompletableDeferred<String>()
    private val sizes = Channel<Pair<Int, Int>>(Channel.CONFLATED)
    private lateinit var socket: WebSocket

    private inner class Listener(private val greeting: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(greeting)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { NasJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            when ((message["msg"] as? JsonPrimitive)?.contentOrNull) {
                "connected" -> connected.complete(message.getValue("id").jsonPrimitive.content)
                "failed" -> connected.completeExceptionally(
                    ShellDeniedException(((message["error"] as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull.orEmpty()),
                )
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            output.trySend(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            ended(IOException("Closed by server ($code) $reason".trim()))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(t)
    }

    private fun ended(cause: Throwable) {
        connected.completeExceptionally(cause)
        output.close()
    }

    override fun start(onOutput: (ByteArray, Int) -> Unit, onClosed: () -> Unit) {
        scope.launch {
            for (data in output) onOutput(data, data.size)
        }.invokeOnCompletion {
            close()
            onClosed()
        }
    }

    override fun write(data: ByteArray) {
        socket.send(data.toByteString())
    }

    override fun resize(columns: Int, rows: Int) {
        sizes.trySend(columns to rows)
    }

    override fun close() {
        output.close()
        if (::socket.isInitialized) socket.close(1000, null)
        rpc.close()
        scope.cancel()
    }

    companion object {
        suspend fun connect(
            host: String,
            port: Int,
            certificateSha256: String?,
            username: String,
            apiKey: String,
            target: ShellTarget,
            columns: Int = 80,
            rows: Int = 24,
        ): WebShell {
            val rpc = RpcClient.connect(host, port, certificateSha256)
            val shell = WebShell(rpc)
            try {
                TrueNasApi(rpc, readOnly = false).login(username, apiKey)
                // Valid once and for a minute. Not tied to the address, which may differ between IPv4 and IPv6.
                val token = rpc.call(
                    "auth.generate_token",
                    JsonPrimitive(60), JsonObject(emptyMap()), JsonPrimitive(false), JsonPrimitive(true),
                ).jsonPrimitive.content
                val greeting = buildJsonObject {
                    put("token", token)
                    put("options", target.options())
                }
                shell.socket = rpc.openSocket("/websocket/shell", shell.Listener(greeting.toString()))
                val id = withTimeoutOrNull(20_000) { shell.connected.await() } ?: throw IOException("Connection timed out")
                shell.scope.launch {
                    for ((width, height) in shell.sizes) {
                        try {
                            rpc.call("core.resize_shell", JsonPrimitive(id), JsonPrimitive(width), JsonPrimitive(height))
                        } catch (_: RpcException) {
                            // The shell has just ended, which is reported on its own.
                        } catch (_: IOException) {
                        }
                    }
                }
                shell.resize(columns, rows)
                return shell
            } catch (e: Throwable) {
                shell.close()
                throw e
            }
        }

        private fun ShellTarget.options(): JsonObject = buildJsonObject {
            when (this@options) {
                ShellTarget.Nas -> Unit
                is ShellTarget.App -> {
                    put("app_name", app)
                    put("container_id", containerId)
                    // Before TrueNAS 26 the default is bash, which many images do not have.
                    put("command", "/bin/sh")
                }
                is ShellTarget.Guest -> when (machine.kind) {
                    Machine.Kind.VM -> put("vm_id", machine.key)
                    Machine.Kind.INCUS -> put("virt_instance_id", machine.key)
                    Machine.Kind.CONTAINER -> put("container_id", machine.key)
                }
            }
        }
    }
}
