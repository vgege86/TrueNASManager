package com.vgege.nasmanager.mock

internal const val TB = 1_000_000_000_000L

internal const val SYSTEM_INFO = """{
  "version": "25.10.3", "buildtime": {"${'$'}date": 1760000000000}, "hostname": "nas-demo", "physmem": 33554432000,
  "model": "Intel(R) Core(TM) i5-12400", "cores": 12, "physical_cores": 6, "loadavg": [0.42, 0.51, 0.6],
  "uptime": "12 days, 4:03:02", "uptime_seconds": 1051382.5, "system_serial": null, "ecc_memory": false,
  "boottime": {"${'$'}date": 1760000000000}, "datetime": {"${'$'}date": 1761051382000}, "timezone": "Europe/Madrid"
}"""

internal const val ALERTS = """[
  {"uuid": "a1", "klass": "UPSOnline", "level": "INFO", "formatted": "UPS is on line power.", "text": "UPS",
   "datetime": {"${'$'}date": 1761000000000}, "one_shot": true, "key": "null", "args": null},
  {"uuid": "a2", "klass": "VolumeStatus", "level": "CRITICAL",
   "formatted": "Pool backup state is DEGRADED: One or more devices are faulted.", "text": "Pool %(volume)s",
   "datetime": {"${'$'}date": 1761040000000}, "one_shot": false, "key": "null", "args": {"volume": "backup"}},
  {"uuid": "a3", "klass": "DiskTemperatureTooHot", "level": "WARNING", "formatted": null,
   "text": "Disk sdc is running hot.", "datetime": {"${'$'}date": 1761050000000}, "one_shot": false, "key": "null"}
]"""

internal const val DISKS = """[
  {"identifier": "{serial}WD1", "name": "sda", "serial": "WD-0001", "model": "WDC WD40EFPX", "size": ${4 * TB},
   "type": "HDD", "rotationrate": 5400, "pool": "tank", "expiretime": null},
  {"identifier": "{serial}WD2", "name": "sdb", "serial": "WD-0002", "model": "WDC WD40EFPX", "size": ${4 * TB},
   "type": "HDD", "rotationrate": 5400, "pool": "tank", "expiretime": null},
  {"identifier": "{serial}ST1", "name": "sdc", "serial": "ST-0001", "model": "ST1000DM010", "size": $TB,
   "type": "HDD", "rotationrate": 7200, "pool": "backup", "expiretime": null},
  {"identifier": "{serial}NV1", "name": "nvme0n1", "serial": "NV-0001", "model": "Samsung SSD 980", "size": ${TB / 2},
   "type": "SSD", "rotationrate": null, "pool": "boot-pool", "expiretime": null}
]"""

private fun disk(name: String?, status: String, checksum: Int = 0) =
    """{"name": "${name ?: "12345678901234567890"}", "type": "DISK", "status": "$status", "disk": ${name?.let { "\"$it\"" }}, "guid": "guid-${name ?: "gone"}",
        "unavail_disk": ${if (name == null) """{"name": "sdd", "serial": "ST-0002", "model": "ST1000DM010", "size": $TB}""" else "null"},
        "stats": {"read_errors": 0, "write_errors": 0, "checksum_errors": $checksum}, "children": []}"""

private fun mirror(status: String, vararg disks: String) =
    """{"data": [{"name": "mirror-0", "type": "MIRROR", "status": "$status", "guid": "guid-${disks[0].substringAfter("guid\": \"").substringBefore('"')}-group",
        "stats": {"read_errors": 0, "write_errors": 0, "checksum_errors": 0}, "children": [${disks.joinToString()}]}],
        "log": [], "cache": [], "spare": [], "special": [], "dedup": []}"""

/** @param states that of the disks that are not as at first, by guid. @param replaced the new disk in place of the absent one. */
internal fun pools(scrubbing: Boolean, states: Map<String, String> = emptyMap(), replaced: String? = null): String {
    fun status(name: String) = states["guid-$name"] ?: "ONLINE"
    val scan = if (scrubbing) {
        """{"function": "SCRUB", "state": "SCANNING", "percentage": 37.5, "errors": 0, "total_secs_left": 5400,
            "start_time": {"${'$'}date": 1761050000000}, "end_time": null}"""
    } else {
        """{"function": "SCRUB", "state": "FINISHED", "percentage": 100.0, "errors": 0, "total_secs_left": null,
            "start_time": {"${'$'}date": 1760900000000}, "end_time": {"${'$'}date": 1760920000000}}"""
    }
    return """[
      {"id": 1, "name": "tank", "guid": "1", "status": "ONLINE", "healthy": true, "warning": false,
       "status_code": "OK", "status_detail": null, "size": ${8 * TB}, "allocated": ${5 * TB}, "fragmentation": "4",
       "scan": $scan, "topology": ${mirror("ONLINE", disk("sda", status("sda")), disk("sdb", status("sdb")))}},
      {"id": 2, "name": "backup", "guid": "2", "status": "DEGRADED", "healthy": false, "warning": false,
       "status_code": "FAULTED_DEV_R", "status_detail": "One or more devices are faulted in response to persistent errors.",
       "size": $TB, "allocated": ${9 * TB / 10}, "fragmentation": "21", "scan": null,
       "topology": ${mirror("DEGRADED", disk("sdc", status("sdc"), 3), if (replaced == null) disk(null, "FAULTED") else disk(replaced, "ONLINE"))}}
    ]"""
}

internal val LOGS = listOf(
    "[INFO] Starting server version 10.9.11",
    "\u001b[33m[WARN]\u001b[0m Hardware acceleration is not available",
    "[INFO] Listening on port 8096",
)

internal const val FREE_DISKS = """{"used": [
  {"identifier": "{serial}WD1", "name": "sda", "devname": "sda", "serial": "WD-0001", "model": "WDC", "size": ${4 * TB}, "partitions": [{}],
   "imported_zpool": "tank", "exported_zpool": null, "duplicate_serial": []},
  {"identifier": "{serial}OLD", "name": "sdf", "devname": "sdf", "serial": "OLD-1", "model": "ST2000DM008", "size": ${2 * TB}, "partitions": [{}],
   "imported_zpool": null, "exported_zpool": "viejo", "duplicate_serial": []}],
 "unused": [
  {"identifier": "{serial}ST1", "name": "sdc", "devname": "sdc", "serial": "ST-0001", "model": "ST1000DM010", "size": $TB, "partitions": [{}],
   "imported_zpool": null, "exported_zpool": null, "duplicate_serial": []},
  {"identifier": "{serial}NEW", "name": "sde", "devname": "sde", "serial": "NEW-1", "model": "ST2000DM008", "size": ${2 * TB}, "partitions": [],
   "imported_zpool": null, "exported_zpool": null, "duplicate_serial": []},
  {"identifier": "{serial}TO1", "name": "sdg", "devname": "sdg", "serial": "TO-0001", "model": "TOSHIBA HDWG440", "size": ${4 * TB}, "partitions": [],
   "imported_zpool": null, "exported_zpool": null, "duplicate_serial": []},
  {"identifier": "{serial}TO2", "name": "sdh", "devname": "sdh", "serial": "TO-0002", "model": "TOSHIBA HDWG440", "size": ${4 * TB}, "partitions": [],
   "imported_zpool": null, "exported_zpool": null, "duplicate_serial": []}]}"""

/** A pool made of [groups], each a type and its disks. */
internal fun newPool(id: Int, name: String, groups: List<Pair<String, List<String>>>) =
    """{"id": $id, "name": "$name", "guid": "$id", "status": "ONLINE", "healthy": true, "warning": false, "status_code": "OK", "status_detail": null,
        "size": ${4 * TB}, "allocated": 1000000, "fragmentation": "0", "scan": null, "topology": {"data": [${
        groups.withIndex().joinToString { (index, group) ->
            if (group.first == "STRIPE") group.second.joinToString { disk(it, "ONLINE") } else {
                """{"name": "${group.first.lowercase()}-$index", "type": "${group.first}", "status": "ONLINE", "guid": "$id-$index",
                    "stats": {"read_errors": 0, "write_errors": 0, "checksum_errors": 0}, "children": [${group.second.joinToString { disk(it, "ONLINE") }}]}"""
            }
        }
    }], "log": [], "cache": [], "spare": [], "special": [], "dedup": []}}"""
