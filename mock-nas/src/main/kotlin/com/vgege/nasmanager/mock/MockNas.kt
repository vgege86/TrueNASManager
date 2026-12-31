package com.vgege.nasmanager.mock

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** A pretend TrueNAS: same protocol and answer shapes as 25.10, invented data, self-signed certificate. */
class MockNas(
    private val realtimeMillis: Long = 2_000,
    certificate: HeldCertificate = selfSigned(),
) : AutoCloseable {
    private val server = MockWebServer()
    private val ticker = Executors.newSingleThreadScheduledExecutor { Thread(it).apply { isDaemon = true } }
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val dismissed = mutableSetOf<String>()
    private var scrubbing = false

    /** Every method called, in order. */
    val calls = CopyOnWriteArrayList<String>()
    val port get() = server.port

    init {
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(tls.sslSocketFactory())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == "/api/current") {
                    MockResponse.Builder().webSocketUpgrade(Connection()).build()
                } else {
                    MockResponse(code = 404)
                }
        }
    }

    fun start(address: InetAddress = InetAddress.getLoopbackAddress(), port: Int = 0) = apply {
        server.start(address, port)
    }

    /** Drops every open connection, as when the NAS restarts. */
    fun dropConnections() {
        sockets.forEach { it.close(1001, "restarting") }
        sockets.clear()
    }

    override fun close() {
        ticker.shutdownNow()
        dropConnections()
        server.close()
    }

    private inner class Connection : WebSocketListener() {
        private var authenticated = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
            webSocket.close(1000, null)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val request = Json.parseToJsonElement(text).jsonObject
            val method = request.getValue("method").jsonPrimitive.content
            val params = request["params"] as? JsonArray ?: JsonArray(emptyList())
            calls += method
            val answer: Any = when {
                method == "auth.login_ex" -> login(params[0].jsonObject)
                !authenticated -> Failure("ENOTAUTHENTICATED", "Not authenticated")
                method == "core.subscribe" -> subscribe(webSocket, params[0].jsonPrimitive.content)
                else -> handle(method, params)
            }
            webSocket.send(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    if (answer is Failure) {
                        put("error", buildJsonObject {
                            put("code", -32001)
                            put("message", "Method call error")
                            put("data", buildJsonObject {
                                put("errname", answer.errname)
                                put("reason", answer.reason)
                            })
                        })
                    } else {
                        put("result", answer as JsonElement)
                    }
                    put("id", request["id"] ?: JsonNull)
                }.toString(),
            )
        }

        private fun login(data: JsonObject): JsonElement {
            authenticated = data["mechanism"]?.jsonPrimitive?.content == "API_KEY_PLAIN" &&
                data["username"]?.jsonPrimitive?.content == USERNAME &&
                data["api_key"]?.jsonPrimitive?.content == API_KEY
            return buildJsonObject { put("response_type", if (authenticated) "SUCCESS" else "AUTH_ERR") }
        }

        private fun subscribe(webSocket: WebSocket, collection: String): JsonElement {
            if (collection == "reporting.realtime") {
                ticker.scheduleAtFixedRate({ webSocket.send(realtime()) }, 0, realtimeMillis, TimeUnit.MILLISECONDS)
            }
            return JsonPrimitive("subscription-$collection")
        }
    }

    private class Failure(val errname: String, val reason: String)

    private fun handle(method: String, params: JsonArray): Any = when (method) {
        "system.info" -> Json.parseToJsonElement(SYSTEM_INFO)
        "alert.list" -> JsonArray(
            Json.parseToJsonElement(ALERTS).let { it as JsonArray }.map {
                val alert = it.jsonObject
                JsonObject(alert + ("dismissed" to JsonPrimitive(alert.getValue("uuid").jsonPrimitive.content in dismissed)))
            },
        )
        "alert.dismiss" -> JsonNull.also { dismissed += params[0].jsonPrimitive.content }
        "alert.restore" -> JsonNull.also { dismissed -= params[0].jsonPrimitive.content }
        "pool.query" -> Json.parseToJsonElement(pools(scrubbing))
        "pool.dataset.query" -> Json.parseToJsonElement(DATASETS)
        "pool.scrub.scrub" -> JsonPrimitive(101).also { scrubbing = params[1].jsonPrimitive.content == "START" }
        "disk.query" -> Json.parseToJsonElement(DISKS)
        "disk.temperatures" -> Json.parseToJsonElement("""{"sda": 34, "sdb": 36, "sdc": 47, "nvme0n1": null}""")
        "system.reboot", "system.shutdown" -> JsonPrimitive(102)
        else -> Failure("ENOMETHOD", "Method does not exist")
    }

    private fun realtime(): String {
        val cpu = Random.nextDouble(5.0, 45.0)
        val received = Random.nextInt(100_000, 90_000_000)
        val available = 9_000_000_000 + Random.nextLong(2_000_000_000)
        return """{"jsonrpc":"2.0","method":"collection_update","params":{"msg":"added",
            "collection":"reporting.realtime","fields":{
            "cpu":{"cpu":{"usage":$cpu,"temp":51},"cpu0":{"usage":$cpu,"temp":51}},
            "memory":{"arc_size":14000000000,"arc_free_memory":1,"arc_available_memory":1,
              "physical_memory_total":33554432000,"physical_memory_available":$available},
            "disks":{"read_ops":10,"read_bytes":5242880.0,"write_ops":5,"write_bytes":1048576.0,"busy":3.5},
            "interfaces":{"enp3s0":{"link_state":"LINK_STATE_UP","speed":1000,
              "received_bytes_rate":$received,"sent_bytes_rate":250000},
              "enp4s0":{"link_state":"LINK_STATE_DOWN","speed":0,"received_bytes_rate":0,"sent_bytes_rate":0}},
            "pools":{},"zfs":{}}}}"""
    }

    companion object {
        const val USERNAME = "demo"
        const val API_KEY = "1-demo"

        fun selfSigned(): HeldCertificate = HeldCertificate.Builder()
            .commonName("localhost")
            .organizationalUnit("Mock NAS")
            .duration(3650, TimeUnit.DAYS)
            .build()
    }
}
