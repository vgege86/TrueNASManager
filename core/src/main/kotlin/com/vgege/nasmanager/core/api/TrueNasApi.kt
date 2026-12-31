package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onSubscription
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class LoginException(val reason: Reason) : Exception("Login failed: $reason") {
    enum class Reason { BAD_CREDENTIALS, EXPIRED, UNSUPPORTED }
}

class ReadOnlyException : Exception("Read-only mode is on")

/** Typed access to the methods the app uses. Anything that changes the NAS goes through [change]. */
class TrueNasApi(private val rpc: RpcClient, private val readOnly: Boolean) {

    suspend fun login(username: String, apiKey: String) {
        val answer = rpc.call(
            "auth.login_ex",
            buildJsonObject {
                put("mechanism", "API_KEY_PLAIN")
                put("username", username)
                put("api_key", apiKey)
                putJsonObject("login_options") { put("user_info", false) }
            },
        ).jsonObject
        when (answer.text("response_type")) {
            "SUCCESS" -> Unit
            "AUTH_ERR" -> throw LoginException(LoginException.Reason.BAD_CREDENTIALS)
            "EXPIRED" -> throw LoginException(LoginException.Reason.EXPIRED)
            else -> throw LoginException(LoginException.Reason.UNSUPPORTED)
        }
    }

    suspend fun systemInfo(): SystemInfo = NasJson.decodeFromJsonElement(rpc.call("system.info"))

    suspend fun alerts(): List<Alert> =
        NasJson.decodeFromJsonElement<List<Alert>>(rpc.call("alert.list"))
            .sortedWith(compareBy<Alert> { it.dismissed }.thenByDescending { it.severity }.thenByDescending { it.datetime })

    suspend fun dismissAlert(uuid: String) = change("alert.dismiss", JsonPrimitive(uuid))

    suspend fun restoreAlert(uuid: String) = change("alert.restore", JsonPrimitive(uuid))

    suspend fun pools(): List<PoolStatus> {
        val pools = NasJson.decodeFromJsonElement<List<Pool>>(rpc.call("pool.query"))
        if (pools.isEmpty()) return emptyList()
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("id")
                add("in")
                add(JsonArray(pools.map { JsonPrimitive(it.name) }))
            })
        }
        val options = buildJsonObject {
            putJsonObject("extra") {
                put("retrieve_children", false)
                putJsonArray("properties") {
                    add("used")
                    add("available")
                }
            }
        }
        // Space is secondary: a locked pool or a restricted key must not hide the pool itself.
        val roots = try {
            rpc.call("pool.dataset.query", filters, options) as? JsonArray
        } catch (_: RpcException) {
            null
        }
        val space = roots.orEmpty().mapNotNull { root ->
            val dataset = root as? JsonObject ?: return@mapNotNull null
            val used = dataset.parsedLong("used") ?: return@mapNotNull null
            val available = dataset.parsedLong("available") ?: return@mapNotNull null
            dataset.text("id") to PoolSpace(used, available)
        }.toMap()
        return pools.map { PoolStatus(it, space[it.name]) }
    }

    suspend fun startScrub(pool: String) = change("pool.scrub.scrub", JsonPrimitive(pool), JsonPrimitive("START"))

    suspend fun stopScrub(pool: String) = change("pool.scrub.scrub", JsonPrimitive(pool), JsonPrimitive("STOP"))

    suspend fun disks(): List<DiskStatus> {
        val options = buildJsonObject { putJsonObject("extra") { put("pools", true) } }
        val disks = NasJson.decodeFromJsonElement<List<Disk>>(rpc.call("disk.query", JsonArray(emptyList()), options))
        val temperatures = try {
            rpc.call("disk.temperatures") as? JsonObject
        } catch (_: RpcException) {
            null
        }
        return disks.sortedBy { it.name }.map { DiskStatus(it, temperatures?.number(it.name)) }
    }

    /** Both are jobs: the server answers with a job number at once and then goes down. */
    suspend fun reboot(reason: String) = change("system.reboot", JsonPrimitive(reason))

    suspend fun shutdown(reason: String) = change("system.shutdown", JsonPrimitive(reason))

    fun realtime(): Flow<Realtime> = rpc.events
        .onSubscription { rpc.call("core.subscribe", JsonPrimitive(REALTIME)) }
        .filter { it.collection.substringBefore(':') == REALTIME }
        .mapNotNull { (it.fields as? JsonObject)?.let(::parseRealtime) }

    /** Emits whenever the list of alerts may have changed. */
    fun alertChanges(): Flow<Unit> = rpc.events
        .onSubscription { rpc.call("core.subscribe", JsonPrimitive(ALERTS)) }
        .filter { it.collection == ALERTS }
        .mapNotNull { }

    private suspend fun change(method: String, vararg params: JsonElement) {
        if (readOnly) throw ReadOnlyException()
        rpc.call(method, *params)
    }

    private companion object {
        const val REALTIME = "reporting.realtime"
        const val ALERTS = "alert.list"
    }
}

internal fun parseRealtime(fields: JsonObject): Realtime {
    val cpu = fields.child("cpu")?.child("cpu")
    val memory = fields.child("memory")
    val disks = fields.child("disks")
    val interfaces = fields.child("interfaces")?.values.orEmpty().filterIsInstance<JsonObject>()
    return Realtime(
        cpuPercent = cpu?.number("usage") ?: 0.0,
        cpuTemperature = cpu?.number("temp"),
        memoryTotal = memory?.number("physical_memory_total")?.toLong() ?: 0,
        memoryAvailable = memory?.number("physical_memory_available")?.toLong() ?: 0,
        arcSize = memory?.number("arc_size")?.toLong() ?: 0,
        receivedPerSecond = interfaces.sumOf { it.number("received_bytes_rate") ?: 0.0 },
        sentPerSecond = interfaces.sumOf { it.number("sent_bytes_rate") ?: 0.0 },
        diskReadPerSecond = disks?.number("read_bytes") ?: 0.0,
        diskWritePerSecond = disks?.number("write_bytes") ?: 0.0,
    )
}

private fun JsonObject.child(key: String) = this[key] as? JsonObject
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.parsedLong(key: String) = child(key)?.number("parsed")?.toLong()
