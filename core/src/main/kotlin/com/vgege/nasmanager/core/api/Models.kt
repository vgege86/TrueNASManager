package com.vgege.nasmanager.core.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** TrueNAS sends dates as `{"$date": epochMillis}`. */
object NasDateSerializer : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("NasDate", PrimitiveKind.LONG)

    override fun deserialize(decoder: Decoder): Long = nasDate((decoder as JsonDecoder).decodeJsonElement())

    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
}

internal fun nasDate(element: JsonElement): Long {
    val value = if (element is JsonObject) element["\$date"] else element
    return (value as? JsonPrimitive)?.longOrNull ?: 0L
}

@Serializable
data class SystemInfo(
    val version: String = "",
    val hostname: String = "",
    val physmem: Long = 0,
    val model: String = "",
    val cores: Int = 0,
    val loadavg: List<Double> = emptyList(),
    @SerialName("uptime_seconds") val uptimeSeconds: Double = 0.0,
)

@Serializable
data class Alert(
    val uuid: String,
    val level: String = "INFO",
    val klass: String = "",
    val formatted: String? = null,
    val text: String = "",
    val dismissed: Boolean = false,
    @Serializable(NasDateSerializer::class) val datetime: Long = 0,
) {
    val message get() = formatted ?: text
    val severity get() = ALERT_LEVELS.indexOf(level).coerceAtLeast(0)
    val isCritical get() = severity >= ALERT_LEVELS.indexOf("ERROR")
}

private val ALERT_LEVELS = listOf("INFO", "NOTICE", "WARNING", "ERROR", "CRITICAL", "ALERT", "EMERGENCY")

@Serializable
data class Pool(
    val id: Int,
    val name: String,
    val status: String = "UNKNOWN",
    val healthy: Boolean = true,
    val warning: Boolean = false,
    @SerialName("status_detail") val statusDetail: String? = null,
    val size: Long? = null,
    val allocated: Long? = null,
    val fragmentation: String? = null,
    val scan: PoolScan? = null,
    val topology: Topology? = null,
) {
    /** Copying to a disk what it lacks. */
    val resilvering get() = scan?.running == true && scan.function == "RESILVER"
}

@Serializable
data class PoolScan(
    val function: String? = null,
    val state: String? = null,
    val percentage: Double? = null,
    val errors: Long? = null,
    @SerialName("total_secs_left") val secondsLeft: Long? = null,
    @Serializable(NasDateSerializer::class) @SerialName("end_time") val endTime: Long = 0,
) {
    val running get() = state == "SCANNING"
}

@Serializable
data class Topology(
    val data: List<Vdev> = emptyList(),
    val log: List<Vdev> = emptyList(),
    val cache: List<Vdev> = emptyList(),
    val spare: List<Vdev> = emptyList(),
    val special: List<Vdev> = emptyList(),
    val dedup: List<Vdev> = emptyList(),
) {
    /** The names of all those in it, whatever they are for. */
    val disks: List<String> get() {
        fun Vdev.names(): List<String> = listOfNotNull(disk) + children.flatMap { it.names() }
        return (data + log + cache + spare + special + dedup).flatMap { it.names() }
    }
}

@Serializable
data class Vdev(
    val name: String = "",
    val type: String = "",
    val status: String = "",
    val disk: String? = null,
    val stats: VdevStats? = null,
    val guid: String = "",
    /** What is known of the disk that is not answering. */
    @SerialName("unavail_disk") val missing: MissingDisk? = null,
    val children: List<Vdev> = emptyList(),
)

@Serializable
data class MissingDisk(val serial: String = "", val model: String? = null, val size: Long? = null)

/**
 * One that no pool is using.
 *
 * @param exportedPool the pool it belongs to, disconnected without deleting it.
 * @param sameSerial others that say they are this same one, as those of some USB boxes do.
 */
@Serializable
data class FreeDisk(
    val identifier: String,
    val name: String,
    val serial: String = "",
    val model: String? = null,
    val size: Long? = null,
    @SerialName("imported_zpool") internal val pool: String? = null,
    @SerialName("exported_zpool") val exportedPool: String? = null,
    @SerialName("duplicate_serial") val sameSerial: List<String> = emptyList(),
    internal val partitions: JsonArray = JsonArray(emptyList()),
) {
    val hasData get() = exportedPool != null || partitions.isNotEmpty()
}

@Serializable
data class VdevStats(
    @SerialName("read_errors") val readErrors: Long = 0,
    @SerialName("write_errors") val writeErrors: Long = 0,
    @SerialName("checksum_errors") val checksumErrors: Long = 0,
) {
    val total get() = readErrors + writeErrors + checksumErrors
}

/** Usable space of a pool, as its root dataset reports it: [Pool.size] counts parity as well. */
data class PoolSpace(val used: Long, val available: Long) {
    val total get() = used + available
    val fraction get() = if (total > 0) (used.toDouble() / total).toFloat() else 0f
}

data class PoolStatus(val pool: Pool, val space: PoolSpace?)

@Serializable
data class Disk(
    val identifier: String = "",
    val name: String,
    val serial: String = "",
    val model: String? = null,
    val size: Long? = null,
    val type: String? = null,
    val rotationrate: Int? = null,
    val pool: String? = null,
)

data class DiskStatus(val disk: Disk, val temperature: Double?)

data class Realtime(
    val cpuPercent: Double,
    val cpuTemperature: Double?,
    val memoryTotal: Long,
    val memoryAvailable: Long,
    val arcSize: Long,
    val receivedPerSecond: Double,
    val sentPerSecond: Double,
    val diskReadPerSecond: Double,
    val diskWritePerSecond: Double,
) {
    val memoryUsed get() = (memoryTotal - memoryAvailable).coerceAtLeast(0)
}
