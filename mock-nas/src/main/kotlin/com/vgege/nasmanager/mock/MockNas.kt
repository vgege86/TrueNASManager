package com.vgege.nasmanager.mock

import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/** Answered as an error of the method itself. */
internal open class Failure(val errname: String, val reason: String, val code: Int = -32001)

private object NoMethod : Failure("", "", -32601)

/** The versions whose API differs in something the app uses. */
enum class Release { V25_04, V25_10, V26 }

/** A pretend TrueNAS: same protocol and answer shapes as the real one, invented data, self-signed certificate. */
class MockNas(
    private val release: Release = Release.V25_10,
    private val realtimeMillis: Long = 2_000,
    certificate: HeldCertificate = selfSigned(),
) : AutoCloseable {
    private val server = MockWebServer()
    private val ticker = Executors.newSingleThreadScheduledExecutor { Thread(it).apply { isDaemon = true } }
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val dismissed = mutableSetOf<String>()
    private var scrubbing = false
    private val workloads = MockWorkloads(release)
    private val guests = MockMachines(release, workloads)

    /** What was asked about machines, containers, startup tasks and permissions. */
    val asked: List<Pair<String, JsonArray>> get() = guests.calls
    private val administration = MockAdministration(release)
    private val advanced = MockAdvanced(release, workloads)
    private val upkeep = MockUpkeep(release, workloads)
    @Volatile private var downloadToken: String? = null
    private val tokens = CopyOnWriteArrayList<String>()

    /** Options received by the web shell, and the sizes it was given. */
    val shellOptions = CopyOnWriteArrayList<JsonObject>()
    /** The options of each replaced disk. */
    val replacements = CopyOnWriteArrayList<JsonObject>()
    /** What was asked to make pools, or to make them larger. */
    val poolChanges = CopyOnWriteArrayList<Pair<String, JsonArray>>()
    private val created = CopyOnWriteArrayList<String>()
    private val diskStates = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var replacement: String? = null
    /** As it says it may do some day with what it does not document. */
    @Volatile var hidePrivate = false
    @Volatile private var privateAllowed = false
    val downloads = CopyOnWriteArrayList<JsonArray>()
    @Volatile
    var refuseShells = false
    val shellSizes = CopyOnWriteArrayList<Pair<Int, Int>>()

    /** Every method called, in order. */
    val calls = CopyOnWriteArrayList<String>()
    val port get() = server.port

    /** As when one of its containers ends with an error. */
    fun crash(app: String) = workloads.crash(app)

    /** The parameters last given to a method that changes something. */
    fun sent(method: String): JsonArray = administration.sent[method] ?: upkeep.sent[method] ?: advanced.sent.getValue(method)

    /** What TrueNAS would warn of before updating. */
    var updateWarning by upkeep::updateWarning

    init {
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(tls.sslSocketFactory())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.url.encodedPath) {
                    "/_download/77" -> if (request.url.queryParameter("auth_token") == downloadToken) {
                        downloadToken = null
                        MockResponse.Builder().body(CONFIG).build()
                    } else {
                        MockResponse(code = 401)
                    }
                    "/api/current" -> MockResponse.Builder().webSocketUpgrade(Connection()).build()
                    "/websocket/shell" -> MockResponse.Builder().webSocketUpgrade(Shell()).build()
                    else -> MockResponse(code = 404)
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
                            put("code", answer.code)
                            put("message", if (answer === NoMethod) "Method does not exist" else "Method call error")
                            if (answer === NoMethod) return@buildJsonObject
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
            if (collection.startsWith("app.stats")) {
                val written = AtomicLong(5_000_000_000)
                ticker.scheduleAtFixedRate({ webSocket.send(appStats(collection, written.addAndGet(Random.nextLong(9_000_000)))) }, 0, realtimeMillis, TimeUnit.MILLISECONDS)
            }
            if (collection.startsWith("app.container_log_follow:")) {
                ticker.schedule({ sendLogs(webSocket, collection) }, 50, TimeUnit.MILLISECONDS)
            }
            return JsonPrimitive("subscription-$collection")
        }

        private fun sendLogs(webSocket: WebSocket, collection: String) {
            fun notify(method: String, build: JsonObjectBuilder.() -> Unit) = webSocket.send(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    putJsonObject("params") {
                        put("collection", collection)
                        build()
                    }
                }.toString(),
            )
            LOGS.forEach { line ->
                notify("collection_update") {
                    put("msg", "added")
                    putJsonObject("fields") {
                        put("data", line + "\n")
                        put("timestamp", "2026-01-01 10:00:00+00:00")
                    }
                }
            }
            notify("notify_unsubscribed") { put("error", JsonNull) }
        }
    }

    /** Echoes what is typed; "exit" ends it. */
    private inner class Shell : WebSocketListener() {
        private var authenticated = false
        private val typed = StringBuilder()

        override fun onMessage(webSocket: WebSocket, text: String) {
            val request = Json.parseToJsonElement(text).jsonObject
            if (!tokens.remove(request["token"]?.jsonPrimitive?.content) || refuseShells) {
                webSocket.send("""{"msg": "failed", "error": {"error": 207, "reason": "Invalid token"}}""")
                return
            }
            authenticated = true
            shellOptions += request["options"]?.jsonObject ?: JsonObject(emptyMap())
            webSocket.send("""{"msg": "connected", "id": "shell-1"}""")
            webSocket.send("\u001b[1;32mdemo@nas-demo\u001b[0m:~$ ".encodeUtf8())
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!authenticated) return
            val data = bytes.utf8()
            typed.append(data)
            webSocket.send(data.replace("\r", "\r\n").encodeUtf8())
            if (data.endsWith("\r")) {
                val command = typed.trim().toString()
                typed.clear()
                if (command == "exit") webSocket.close(1000, null) else webSocket.send("$ ".encodeUtf8())
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }

    private fun handle(method: String, params: JsonArray): Any = when (method) {
        "core.download" -> {
            require(params[0].jsonPrimitive.content == "config.save" && params[1] is JsonArray && params.size == 3)
            downloads += params
            downloadToken = "t${Random.nextInt()}"
            JsonArray(listOf(JsonPrimitive(77), JsonPrimitive("/_download/77?auth_token=$downloadToken")))
        }
        "system.info" -> Json.parseToJsonElement(SYSTEM_INFO)
        "alert.list" -> JsonArray(
            Json.parseToJsonElement(ALERTS).let { it as JsonArray }.map {
                val alert = it.jsonObject
                JsonObject(alert + ("dismissed" to JsonPrimitive(alert.getValue("uuid").jsonPrimitive.content in dismissed)))
            },
        )
        "alert.dismiss" -> JsonNull.also { dismissed += params[0].jsonPrimitive.content }
        "alert.restore" -> JsonNull.also { dismissed -= params[0].jsonPrimitive.content }
        "pool.query" -> JsonArray(Json.parseToJsonElement(pools(scrubbing, diskStates, replacement)) as JsonArray + created.map { Json.parseToJsonElement(it) })
        "disk.details" -> Json.parseToJsonElement(FREE_DISKS)
        "pool.offline", "pool.online" -> {
            diskStates[params[1].jsonObject.getValue("label").jsonPrimitive.content] = if (method == "pool.offline") "OFFLINE" else "ONLINE"
            JsonPrimitive(true)
        }
        "pool.replace" -> {
            val options = params[1].jsonObject
            replacements += options
            when (options.getValue("disk").jsonPrimitive.content) {
                "{serial}NEW" -> workloads.start(method, null) { replacement = "sde" }
                else -> workloads.start(method, if (options["force"] == JsonPrimitive(true)) null else "[EINVAL] options.force: Force must be specified.") { replacement = "sdf" }
            }
        }
        "pool.scrub.scrub" -> JsonPrimitive(101).also { scrubbing = params[1].jsonPrimitive.content == "START" }
        "pool.create" -> {
            poolChanges += method to params
            val data = params[0].jsonObject
            val name = data.getValue("name").jsonPrimitive.content
            val groups = (data.getValue("topology").jsonObject.getValue("data") as JsonArray).map { group ->
                group.jsonObject.getValue("type").jsonPrimitive.content to (group.jsonObject.getValue("disks") as JsonArray).map { it.jsonPrimitive.content }
            }
            workloads.start(method, if (name == "tank") "[EEXIST] pool_create.name: A pool with this name already exists." else null) {
                created += newPool(10 + created.size, name, groups)
            }
        }
        "pool.update", "pool.attach", "pool.expand" -> workloads.start(method, null) { poolChanges += method to params }
        "core.set_options" -> JsonObject(emptyMap()).also { privateAllowed = true }
        "smb.status" -> if (hidePrivate && !privateAllowed) NoMethod else Json.parseToJsonElement(if (params[0].jsonPrimitive.content == "LOCKS") SMB_FILES else SMB_CLIENTS)
        "disk.query" -> Json.parseToJsonElement(DISKS)
        "disk.temperatures" -> Json.parseToJsonElement("""{"sda": 34, "sdb": 36, "sdc": 47, "nvme0n1": null}""")
        "system.reboot", "system.shutdown" -> JsonPrimitive(102)
        "auth.generate_token" -> JsonPrimitive("token-${tokens.size}-${System.nanoTime()}".also { tokens += it })
        "core.unsubscribe" -> JsonNull
        "core.resize_shell" -> JsonNull.also { shellSizes += params[1].jsonPrimitive.int to params[2].jsonPrimitive.int }
        else -> upkeep.handle(method, params) ?: advanced.handle(method, params) ?: administration.handle(method, params) { workloads.start(it) } ?: guests.handle(method, params) ?: workloads.handle(method, params) ?: NoMethod
    }

    /** As TrueNAS gives them: the disk, since each app started. Those that are stopped, with zeros. */
    private fun appStats(collection: String, written: Long): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", "collection_update")
        putJsonObject("params") {
            put("msg", "added")
            put("collection", collection)
            put("fields", Json.parseToJsonElement(
                """[{"app_name":"jellyfin","cpu_usage":${Random.nextInt(2, 30)},"memory":851443712,
                "networks":[{"interface_name":"eth0","rx_bytes":${Random.nextInt(90_000)},"tx_bytes":${Random.nextInt(4_000_000)}},
                  {"interface_name":"eth1","rx_bytes":0,"tx_bytes":1000}],"blkio":{"read":12000000,"write":$written}},
                {"app_name":"nextcloud","cpu_usage":0.4,"memory":412876800,
                "networks":[{"interface_name":"eth0","rx_bytes":320,"tx_bytes":180}],"blkio":{"read":9000000,"write":4000000}},
                {"app_name":"mi-web","cpu_usage":0,"memory":0,"networks":[],"blkio":{"read":0,"write":0}}]""",
            ))
        }
    }.toString()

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

        /** What saving the configuration gives. */
        const val CONFIG = "SQLite format 3 (demo)"

        fun selfSigned(): HeldCertificate = HeldCertificate.Builder()
            .commonName("localhost")
            .organizationalUnit("Mock NAS")
            .duration(3650, TimeUnit.DAYS)
            .build()
    }
}

private const val SMB_CLIENTS = """[
    {"session_id": "1700000001", "server_id": {"pid": "4101", "task_id": "0", "vnn": "4294967295", "unique_id": "1"}, "uid": 3000, "gid": 3000,
     "username": "ana", "groupname": "familia", "remote_machine": "192.168.1.23", "hostname": "ipv4:192.168.1.23:50122", "session_dialect": "SMB3_11",
     "share_connections": [
       {"service": "fotos", "session_id": "1700000001", "tcon_id": "1", "machine": "192.168.1.23", "connected_at": "2026-01-02T10:00:00.000000+00:00"},
       {"service": "IPC${'$'}", "session_id": "1700000001", "tcon_id": "2", "machine": "192.168.1.23", "connected_at": "2026-01-02T10:00:00.000000+00:00"}]},
    {"session_id": "1700000002", "server_id": {"pid": "4102", "task_id": "0", "vnn": "4294967295", "unique_id": "2"}, "uid": 3001, "gid": 3000,
     "username": "tele", "groupname": "familia", "remote_machine": "192.168.1.40", "hostname": "ipv4:192.168.1.40:41002", "session_dialect": "SMB3_11"}]"""

private const val SMB_FILES = """[
    {"service_path": "/mnt/tank/fotos", "filename": "2024/playa.jpg", "fileid": {"devid": 1, "inode": 2, "extid": 0}, "num_pending_deletes": 0,
     "opens": {"4101/11": {"server_id": {"pid": "4101", "task_id": "0", "vnn": "4294967295", "unique_id": "1"}, "uid": 3000, "share_file_id": "11"}}},
    {"service_path": "/mnt/tank/fotos", "filename": ".", "fileid": {"devid": 1, "inode": 1, "extid": 0}, "num_pending_deletes": 0,
     "opens": {"4101/10": {"server_id": {"pid": "4101", "task_id": "0", "vnn": "4294967295", "unique_id": "1"}, "uid": 3000, "share_file_id": "10"}}}]"""
