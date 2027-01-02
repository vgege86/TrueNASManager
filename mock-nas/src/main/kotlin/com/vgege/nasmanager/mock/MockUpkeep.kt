package com.vgege.nasmanager.mock

import kotlin.math.PI
import kotlin.math.sin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Datasets, history and updates. */
internal class MockUpkeep(private val release: Release, private val workloads: MockWorkloads) {
    private class Entry(val id: String, val used: Long, val available: Long, val volume: Boolean = false, var quota: Long? = null, var compression: String? = null, val secret: String? = null, var locked: Boolean = false)

    private val datasets = mutableListOf(
        Entry("tank", 5 * TB, 3 * TB, compression = "LZ4"), Entry("tank/fotos", TB, 3 * TB, quota = 2 * 1_099_511_627_776),
        Entry("tank/vm", TB / 10, 3 * TB), Entry("tank/vm/debian", TB / 10, 3 * TB, volume = true, compression = "OFF"),
        Entry("backup", 9 * TB / 10, TB / 10, compression = "ZSTD"),
        Entry("tank/privado", TB / 50, 3 * TB, secret = PASSPHRASE, locked = true),
    )
    private var updated = false
    var updateWarning: String? = null
    val sent = mutableMapOf<String, JsonArray>()

    @Synchronized
    fun handle(method: String, params: JsonArray): Any? {
        fun entry() = datasets.first { it.id == params[0].jsonPrimitive.content }
        val old = release == Release.V25_04
        return when (method) {
            "pool.dataset.query" -> json(datasets.filter { '/' !in it.id }.joinToString(",", "[", "]", transform = ::tree))
            "pool.dataset.create" -> {
                sent[method] = params
                val data = params[0].jsonObject
                val id = data.text("name")
                if (datasets.any { it.id == id }) return Failure("EINVAL", "[EINVAL] pool_dataset_create.name: Path /mnt/$id already exists")
                datasets += Entry(id, 100_000, 3 * TB).also { change(it, data) }
                json(tree(datasets.last()))
            }
            "pool.dataset.update" -> json(tree(entry().also { sent[method] = params; change(it, params[1].jsonObject) }))
            "pool.dataset.delete" -> {
                sent[method] = params
                val id = entry().id
                val inside = datasets.any { it.id.startsWith("$id/") }
                if (inside && params[1].jsonObject.text("recursive") != "true") {
                    return Failure("ENOTEMPTY", "[ENOTEMPTY] Failed to delete dataset: cannot destroy '$id': filesystem has children")
                }
                JsonPrimitive(datasets.removeAll { it.id == id || it.id.startsWith("$id/") })
            }
            "pool.dataset.unlock" -> {
                sent[method] = params
                val given = (params[1].jsonObject.getValue("datasets") as JsonArray)[0].jsonObject.text("passphrase")
                val dataset = entry()
                val right = given == dataset.secret
                workloads.run(
                    method,
                    result = if (right) """{"unlocked": ["${dataset.id}"], "failed": {}}""" else """{"unlocked": [], "failed": {"${dataset.id}": {"error": "Invalid Key", "skipped": []}}}""",
                ) { if (right) dataset.locked = false }
            }
            "pool.dataset.lock" -> {
                sent[method] = params
                workloads.run(method, result = "true") { entry().locked = true }
            }
            "disk.temperature_agg" -> json("""{"${(params[0] as JsonArray)[0].jsonPrimitive.content}": {"min": 29, "max": 41.5, "avg": 34.2}}""")
            "pool.dataset.attachments" -> json(
                if (entry().id == "tank/fotos") """[{"type": "SMB Share", "service": "cifs", "attachments": ["Fotos"]}]""" else "[]",
            )
            "reporting.netdata_graph" -> graph(params[0].jsonPrimitive.content, params[1].jsonObject.text("unit"))
            "update.status" -> if (old) null else json(
                if (updated) {
                    """{"code": "ERROR", "status": null, "update_download_progress": null, "error": {"errname": "EREBOOTREQUIRED",
                        "reason": "System update was already applied, system reboot is required."}}"""
                } else {
                    """{"code": "NORMAL", "error": null, "update_download_progress": null, "status": {
                        "current_version": {"train": "TrueNAS-SCALE-Goldeye", "profile": "GENERAL", "matches_profile": true},
                        "new_version": {"version": "25.10.4", "manifest": {}, "release_notes": null, "release_notes_url": "https://www.truenas.com/docs/"}}}"""
                },
            )
            "update.check_available" -> if (!old) null else json(
                if (updated) {
                    """{"status": "REBOOT_REQUIRED"}"""
                } else {
                    """{"status": "AVAILABLE", "version": "25.10.4", "release_notes_url": "https://www.truenas.com/docs/", "changelog": ""}"""
                },
            )
            "update.run" -> if (old) null else update(method, params)
            "update.update" -> if (old) update(method, params) else Failure("EINVAL", "[EINVAL] update_update.reboot: Extra inputs are not permitted")
            else -> null
        }
    }

    private fun update(method: String, params: JsonArray): JsonElement {
        sent[method] = params
        val warning = updateWarning?.takeIf { params[0].jsonObject.text("resume") != "true" }
        return workloads.run(method, warning?.let { "[EAGAIN] $it" }) { updated = true }
    }

    private fun change(entry: Entry, data: JsonObject) {
        data["quota"]?.let { entry.quota = it.jsonPrimitive.longOrNull?.takeIf { bytes -> bytes > 0 } }
        data["compression"]?.let { entry.compression = it.jsonPrimitive.content.takeIf { name -> name != "INHERIT" } }
    }

    private fun tree(entry: Entry): String {
        val children = datasets.filter { it.id.startsWith("${entry.id}/") && '/' !in it.id.removePrefix("${entry.id}/") }
        val compression = entry.compression ?: datasets.first { it.id == entry.id.substringBefore('/') }.compression
        return """{"id": "${entry.id}", "name": "${entry.id}", "type": "${if (entry.volume) "VOLUME" else "FILESYSTEM"}",
            "encrypted": ${entry.secret != null}, "locked": ${entry.locked}, "encryption_root": ${if (entry.secret != null) "\"${entry.id}\"" else null},
            "key_format": {"parsed": "x", "rawvalue": "x", "value": ${if (entry.secret != null) "\"PASSPHRASE\"" else null}},
            "mountpoint": ${if (entry.volume) null else "\"/mnt/${entry.id}\""},
            "used": {"parsed": ${entry.used}, "rawvalue": "${entry.used}", "value": "x"},
            "available": {"parsed": ${entry.available}, "rawvalue": "${entry.available}", "value": "x"},
            ${if (entry.volume) "" else """"quota": {"parsed": ${entry.quota}, "rawvalue": "${entry.quota ?: 0}", "value": null, "source": "LOCAL"},"""}
            "compression": {"parsed": "x", "rawvalue": "x", "value": "$compression", "source": "${if (entry.compression == null) "INHERITED" else "LOCAL"}"},
            "usedbydataset": {"parsed": ${entry.used - 300_000_000 - children.sumOf { it.used }}}, "usedbysnapshots": {"parsed": 300000000},
            "usedbychildren": {"parsed": ${children.sumOf { it.used }}},
            "children": ${children.joinToString(",", "[", "]", transform = ::tree)}}"""
    }

    /** Waves, with a point a minute at most, and a night with the NAS off when that much is asked for. */
    private fun graph(name: String, unit: String): JsonElement {
        val seconds = mapOf("HOUR" to 3_600L, "DAY" to 86_400L, "WEEK" to 604_800L, "MONTH" to 2_592_000L).getValue(unit)
        val end = System.currentTimeMillis() / 1000
        val start = end - seconds
        fun one(identifier: String, legend: String, vararg waves: Pair<Double, Double>): String {
            val rows = (0L..720L).filter { unit == "HOUR" || it !in 200L..250L }.joinToString(",") { step ->
                val values = waves.withIndex().joinToString(",") { (index, wave) ->
                    "%.2f".format(java.util.Locale.ROOT, wave.first + wave.second * sin(step * PI / 90 + index * 2))
                }
                "[${start + seconds * step / 720},$values]"
            }
            return """{"name": "$name", "identifier": "$identifier", "legend": ["time",$legend], "data": [$rows],
                "start": $start, "end": $end, "aggregations": {"min": {}, "mean": {}, "max": {}}}"""
        }
        val disks = if (release == Release.V25_04) {
            listOf("HDD | WDC WD40EFPX Model | {serial}WD-0001", "HDD | WDC WD40EFPX Model | {serial}WD-0002")
        } else {
            listOf("sda | Type: HDD | Model: WDC WD40EFPX | Serial: WD-0001", "sdb | Type: HDD | Model: WDC WD40EFPX | Serial: WD-0002")
        }
        return json(
            when (name) {
                "cpu" -> listOf(one(name, "\"cpu\",\"cpu0\",\"cpu1\"", 30.0 to 20.0, 90.0 to 1.0, 1.0 to 0.0))
                "cputemp" -> listOf(one(name, "\"cpu0\",\"cpu1\"", 50.0 to 5.0, 54.0 to 5.0))
                "memory" -> listOf(one(name, "\"available\"", 9e9 to 3e9))
                "arcsize" -> listOf(one(name, "\"size\"", 14e9 to 1e9))
                "interface" -> listOf(
                    one("enp3s0", "\"received\",\"sent\"", 400_000.0 to 300_000.0, 100_000.0 to 80_000.0),
                    """{"name": "interface", "identifier": "enp4s0", "legend": ["time","received","sent"], "data": [], "start": $start, "end": $end}""",
                )
                "disk" -> disks.map { one(it, "\"reads\",\"writes\"", 60_000.0 to 50_000.0, 20_000.0 to 15_000.0) }
                "disktemp" -> disks.map { one(it, "\"temperature_value\"", 36.0 to 4.0) }
                "upscharge" -> listOf(one(name, "\"charge\"", 97.0 to 0.0))
                "upsruntime" -> listOf(one(name, "\"runtime\"", 2_520.0 to 0.0))
                "upsload" -> listOf(one(name, "\"load\"", 18.0 to 0.0))
                else -> emptyList()
            }.joinToString(",", "[", "]"),
        )
    }

    companion object {
        /** What opens the encrypted dataset. */
        const val PASSPHRASE = "abre-sesamo"
    }

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content.orEmpty()

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
}
