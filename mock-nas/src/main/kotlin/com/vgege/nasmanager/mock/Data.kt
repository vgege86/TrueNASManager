package com.vgege.nasmanager.mock

private const val TB = 1_000_000_000_000L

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

internal const val DATASETS = """[
  {"id": "tank", "name": "tank", "mountpoint": "/mnt/tank", "used": {"parsed": ${5 * TB}, "rawvalue": "x", "value": "5T"},
   "available": {"parsed": ${3 * TB}, "rawvalue": "x", "value": "3T"}, "type": "FILESYSTEM", "children": [
     {"id": "tank/fotos", "name": "tank/fotos", "mountpoint": "/mnt/tank/fotos", "type": "FILESYSTEM", "used": {"parsed": $TB, "rawvalue": "x"},
      "available": {"parsed": ${3 * TB}, "rawvalue": "x"}, "children": []},
     {"id": "tank/vm", "name": "tank/vm", "mountpoint": "/mnt/tank/vm", "type": "FILESYSTEM", "used": {"parsed": ${TB / 10}, "rawvalue": "x"},
      "available": {"parsed": ${3 * TB}, "rawvalue": "x"}, "children": [
       {"id": "tank/vm/debian", "name": "tank/vm/debian", "type": "VOLUME", "used": {"parsed": ${TB / 10}, "rawvalue": "x"},
        "available": {"parsed": ${3 * TB}, "rawvalue": "x"}, "children": []}]}]},
  {"id": "backup", "name": "backup", "mountpoint": "/mnt/backup", "used": {"parsed": ${9 * TB / 10}, "rawvalue": "x", "value": "900G"},
   "available": {"parsed": ${TB / 10}, "rawvalue": "x", "value": "100G"}, "children": []}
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
    """{"name": "${name ?: "12345678901234567890"}", "type": "DISK", "status": "$status", "disk": ${name?.let { "\"$it\"" }},
        "stats": {"read_errors": 0, "write_errors": 0, "checksum_errors": $checksum}, "children": []}"""

private fun mirror(status: String, vararg disks: String) =
    """{"data": [{"name": "mirror-0", "type": "MIRROR", "status": "$status",
        "stats": {"read_errors": 0, "write_errors": 0, "checksum_errors": 0}, "children": [${disks.joinToString()}]}],
        "log": [], "cache": [], "spare": [], "special": [], "dedup": []}"""

internal fun pools(scrubbing: Boolean): String {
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
       "scan": $scan, "topology": ${mirror("ONLINE", disk("sda", "ONLINE"), disk("sdb", "ONLINE"))}},
      {"id": 2, "name": "backup", "guid": "2", "status": "DEGRADED", "healthy": false, "warning": false,
       "status_code": "FAULTED_DEV_R", "status_detail": "One or more devices are faulted in response to persistent errors.",
       "size": $TB, "allocated": ${9 * TB / 10}, "fragmentation": "21", "scan": null,
       "topology": ${mirror("DEGRADED", disk("sdc", "ONLINE", 3), disk(null, "FAULTED"))}}
    ]"""
}

internal val LOGS = listOf(
    "[INFO] Starting server version 10.9.11",
    "\u001b[33m[WARN]\u001b[0m Hardware acceleration is not available",
    "[INFO] Listening on port 8096",
)
