package com.vgege.nasmanager.core.rpc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

val NasJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/** An error answered by the server. */
class RpcException(val code: Int, message: String, val errname: String?) : Exception(message) {
    val methodMissing get() = code == -32601
    val notAuthorized get() = errname == "EACCES" || errname == "EPERM" || errname == "ENOTAUTHENTICATED"
}

class RpcTimeoutException(method: String) : IOException("No answer to $method")

/** @param type `added`, `changed`, `removed`, or [ENDED] when the server stops sending, with the error if any. */
class CollectionEvent(val collection: String, val type: String, val fields: JsonElement?) {
    companion object {
        const val ENDED = "ended"
    }
}

/**
 * One JSON-RPC 2.0 connection to TrueNAS (25.04 or later).
 *
 * Only TLS is supported, on purpose: TrueNAS revokes an API key that is used over plain ws://.
 */
class RpcClient private constructor(private val http: OkHttpClient, private val base: String) {
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()
    private val opened = CompletableDeferred<Unit>()

    // The server rejects calls beyond 20 in flight per connection and queues them beyond 10.
    private val inFlight = Semaphore(8)
    private lateinit var socket: WebSocket

    private val _events = MutableSharedFlow<CollectionEvent>(
        extraBufferCapacity = 1024,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<CollectionEvent> = _events.asSharedFlow()

    /** Completes, with the cause, when the connection is gone. */
    val closed = CompletableDeferred<Throwable>()

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            runCatching { dispatch(NasJson.parseToJsonElement(text).jsonObject) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            finish(IOException("Closed by server ($code) $reason".trim()))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish(t)
    }

    private fun finish(cause: Throwable) {
        closed.complete(cause)
        opened.completeExceptionally(cause)
        // Calls may be ending meanwhile. The map's own iterator bears it, but toList() does not.
        for (id in pending.keys) pending.remove(id)?.completeExceptionally(cause)
    }

    private fun dispatch(message: JsonObject) {
        if (message["method"]?.jsonPrimitive?.contentOrNull == "collection_update") {
            val params = message["params"]?.jsonObject ?: return
            _events.tryEmit(
                CollectionEvent(
                    params["collection"]?.jsonPrimitive?.contentOrNull ?: return,
                    params["msg"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    params["fields"],
                ),
            )
            return
        }
        if (message["method"]?.jsonPrimitive?.contentOrNull == "notify_unsubscribed") {
            val params = message["params"]?.jsonObject ?: return
            val collection = params["collection"]?.jsonPrimitive?.contentOrNull ?: return
            _events.tryEmit(CollectionEvent(collection, CollectionEvent.ENDED, params["error"]))
            return
        }
        val call = pending.remove((message["id"] as? JsonPrimitive)?.longOrNull ?: return) ?: return
        val error = message["error"] as? JsonObject
        if (error == null) {
            call.complete(message["result"] ?: JsonNull)
        } else {
            val data = error["data"] as? JsonObject
            call.completeExceptionally(
                RpcException(
                    code = (error["code"] as? JsonPrimitive)?.intOrNull ?: 0,
                    message = (data?.get("reason") as? JsonPrimitive)?.contentOrNull
                        ?: (error["message"] as? JsonPrimitive)?.contentOrNull
                        ?: "Unknown error",
                    errname = (data?.get("errname") as? JsonPrimitive)?.contentOrNull,
                ),
            )
        }
    }

    suspend fun call(method: String, vararg params: JsonElement, timeoutMillis: Long = 30_000): JsonElement =
        inFlight.withPermit {
            val id = nextId.getAndIncrement()
            val answer = CompletableDeferred<JsonElement>()
            pending[id] = answer
            try {
                // Checked after registering, so a close racing with this call cannot leave it waiting.
                if (closed.isCompleted) throw IOException("Connection closed", closed.await())
                val request = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", JsonArray(params.toList()))
                }
                if (!socket.send(request.toString())) throw IOException("Connection closed")
                withTimeoutOrNull(timeoutMillis) { answer.await() } ?: throw RpcTimeoutException(method)
            } finally {
                pending.remove(id)
            }
        }

    /** Another WebSocket to the same server, under the same TLS rules. It is closed by whoever asks for it. */
    internal fun openSocket(path: String, listener: WebSocketListener): WebSocket =
        http.newWebSocket(Request.Builder().url(base + path).build(), listener)

    /** Blocks. Writes what the server leaves at [path], and returns how much it was. */
    internal fun download(path: String, output: OutputStream): Long {
        // What is being sent never stops for so long, unlike the socket, which is quiet when there is nothing to say.
        val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
        client.newCall(Request.Builder().url(base + path).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} ${response.body.string().take(300)}".trim())
            return response.body.byteStream().copyTo(output)
        }
    }

    fun close() {
        socket.close(1000, null)
        finish(IOException("Closed"))
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        /** @param pinnedSha256 fingerprint of a certificate the user confirmed, or null. */
        suspend fun connect(host: String, port: Int, pinnedSha256: String?): RpcClient {
            val tls = PinningTls(pinnedSha256)
            val http = OkHttpClient.Builder()
                .sslSocketFactory(tls.socketFactory, tls.trustManager)
                .hostnameVerifier(tls.hostnameVerifier(OkHostnameVerifier))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
            val authority = if (':' in host && !host.startsWith("[")) "[$host]" else host
            val client = RpcClient(http, "https://$authority:$port")
            client.socket = client.openSocket("/api/current", client.listener)
            try {
                withTimeoutOrNull(20_000) { client.opened.await() } ?: throw IOException("Connection timed out")
            } catch (e: Throwable) {
                client.close()
                tls.rejected?.let { throw UntrustedCertificateException(it, changed = pinnedSha256 != null) }
                throw e
            }
            return client
        }
    }
}
