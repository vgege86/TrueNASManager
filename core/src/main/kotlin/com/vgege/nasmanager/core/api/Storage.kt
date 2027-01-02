package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * How the disks of a group keep the data.
 *
 * @param least how many disks each group needs.
 * @param parity how many of them are for recovering the rest. In a mirror, all but one are.
 */
enum class PoolLayout(val least: Int, private val parity: Int) {
    STRIPE(1, 0), MIRROR(2, 0), RAIDZ1(3, 1), RAIDZ2(4, 2), RAIDZ3(5, 3);

    /** How many disks of a group of [width] may fail without losing anything. */
    fun spare(width: Int) = if (this == MIRROR) width - 1 else parity

    /** About what fits in a group: each disk gives no more than the smallest does. */
    fun usable(sizes: List<Long>): Long = when {
        sizes.isEmpty() -> 0
        this == STRIPE -> sizes.sum()
        this == MIRROR -> sizes.min()
        else -> sizes.min() * (sizes.size - parity).coerceAtLeast(0)
    }

    /** In how many disks for each group so many can be shared out evenly. */
    fun widths(disks: Int): List<Int> =
        if (this == STRIPE) listOfNotNull(disks.takeIf { it > 0 }) else (least..disks).filter { disks % it == 0 }

    /** With those of a similar size together, so that the least is wasted. */
    fun groups(disks: List<FreeDisk>, width: Int): List<List<FreeDisk>> = disks.sortedByDescending { it.size ?: 0 }.chunked(width)
}

/** How a pool may grow with groups like those it has, or null when it cannot be told. */
class GroupKind(val layout: PoolLayout, val width: Int)

val Pool.groupKind: GroupKind? get() {
    val groups = topology?.data.orEmpty()
    val type = groups.map { it.type }.distinct().singleOrNull() ?: return null
    if (type == "DISK") return GroupKind(PoolLayout.STRIPE, 1)
    val layout = PoolLayout.entries.find { it.name == type } ?: return null
    return groups.map { it.children.size }.distinct().singleOrNull()?.let { GroupKind(layout, it) }
}

/** The groups one more disk can be added to. */
val Pool.growable: List<Vdev> get() = topology?.data.orEmpty().filter { group ->
    group.guid.isNotEmpty() && group.status == "ONLINE" && (group.type == "DISK" || PoolLayout.entries.any { it != PoolLayout.STRIPE && it.name == group.type })
}

private fun JsonArrayBuilder.group(layout: PoolLayout, disks: List<FreeDisk>) = addJsonObject {
    put("type", layout.name)
    putJsonArray("disks") { disks.forEach { add(it.name) } }
}

/** Erases all the disks it is made of. Disks that say they are the same one are accepted, as the user has been warned. */
suspend fun TrueNasApi.createPool(name: String, layout: PoolLayout, groups: List<List<FreeDisk>>, progress: (Job) -> Unit = {}) {
    val data = buildJsonObject {
        put("name", name)
        putJsonObject("topology") { putJsonArray("data") { groups.forEach { group(layout, it) } } }
        if (groups.flatten().any { it.sameSerial.isNotEmpty() }) put("allow_duplicate_serials", true)
    }
    job("pool.create", data, progress = progress)
}

/** One more group, which can never be taken out of a pool with parity. */
suspend fun TrueNasApi.addGroup(pool: Pool, layout: PoolLayout, disks: List<FreeDisk>) {
    val data = buildJsonObject {
        putJsonObject("topology") { putJsonArray("data") { group(layout, disks) } }
        if (disks.any { it.sameSerial.isNotEmpty() }) put("allow_duplicate_serials", true)
    }
    job("pool.update", JsonPrimitive(pool.id), data)
}

/** One more disk in a group: a disk on its own becomes a mirror, a mirror has one more copy, and one with parity has more room. */
suspend fun TrueNasApi.attachDisk(pool: Pool, group: Vdev, disk: FreeDisk) {
    val options = buildJsonObject {
        put("target_vdev", group.guid)
        put("new_disk", disk.name)
        if (disk.sameSerial.isNotEmpty()) put("allow_duplicate_serials", true)
    }
    job("pool.attach", JsonPrimitive(pool.id), options)
}

/** Uses the room left by having replaced the disks with larger ones. */
suspend fun TrueNasApi.expandPool(pool: Pool) {
    job("pool.expand", JsonPrimitive(pool.id))
}

/** What did not open, as TrueNAS says it. */
class UnlockException(message: String) : Exception(message)

/** Opens an encrypted dataset, and those inside that open with the same [secret]. */
suspend fun TrueNasApi.unlockDataset(dataset: Dataset, secret: String) {
    val options = buildJsonObject {
        put("recursive", true)
        putJsonArray("datasets") {
            addJsonObject {
                put("name", dataset.id)
                put(if (dataset.keyFormat == "PASSPHRASE") "passphrase" else "key", secret)
                put("recursive", true)
            }
        }
    }
    val result = jobResult(job("pool.dataset.unlock", JsonPrimitive(dataset.id), options)) as? JsonObject
    // The job ends well even if nothing was unlocked. Those inside may have a key of their own, which is asked for apart.
    val failure = result?.child("failed")?.child(dataset.id) ?: return
    throw UnlockException(failure.text("error").orEmpty())
}

/** @param force even if something is using its files. */
suspend fun TrueNasApi.lockDataset(dataset: Dataset, force: Boolean) {
    job("pool.dataset.lock", JsonPrimitive(dataset.id), buildJsonObject { put("force_umount", force) })
}

/**
 * The battery the NAS is plugged into.
 *
 * @param charge in percent, as [load], which is how much of what it can give is being used.
 * @param seconds how long it would last.
 */
data class Ups(val charge: Double?, val seconds: Double?, val load: Double?)

/** Null when it has none, or its service is not running. */
suspend fun TrueNasApi.ups(): Ups? {
    val service = services().find { it.service == "ups" }
    if (service?.running != true) return null
    suspend fun last(graph: String): Double? {
        val answer = try {
            rpc.call("reporting.netdata_graph", JsonPrimitive(graph), buildJsonObject { put("unit", "HOUR") }, timeoutMillis = TrueNasApi.SLOW)
        } catch (_: RpcException) {
            return null
        }
        val graphed = (answer as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val time = (graphed["legend"] as? JsonArray).orEmpty().indexOfFirst { (it as? JsonPrimitive)?.contentOrNull == "time" }.coerceAtLeast(0)
        val rows = (graphed["data"] as? JsonArray).orEmpty().filterIsInstance<JsonArray>()
        fun JsonArray.number(index: Int) = (getOrNull(index) as? JsonPrimitive)?.doubleOrNull
        // The very last ones may not have been worked out yet.
        return rows.sortedByDescending { it.number(time) ?: 0.0 }.take(10)
            .firstNotNullOfOrNull { row -> row.indices.filter { it != time }.firstNotNullOfOrNull { row.number(it) } }
    }
    return Ups(last("upscharge"), last("upsruntime"), last("upsload"))
}

/** Whether it is living off the battery, by the last thing that was told of it. */
val List<Alert>.onBattery: Boolean get() =
    filter { it.klass == "UPSOnBattery" || it.klass == "UPSOnline" }.maxByOrNull { it.datetime }?.klass == "UPSOnBattery"

@Serializable
data class TemperatureRange(val min: Double? = null, val max: Double? = null, val avg: Double? = null)

/** How hot a disk has been this last week. */
suspend fun TrueNasApi.temperatures(disk: String): TemperatureRange? {
    val answer = rpc.call("disk.temperature_agg", buildJsonArray { add(disk) }, JsonPrimitive(7), timeoutMillis = TrueNasApi.SLOW) as? JsonObject
    return answer?.child(disk)?.let { NasJson.decodeFromJsonElement<TemperatureRange>(it) }?.takeIf { it.max != null }
}
