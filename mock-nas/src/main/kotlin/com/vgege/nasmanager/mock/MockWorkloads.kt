package com.vgege.nasmanager.mock

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Apps, machines, services, snapshots and jobs. Changes last until the program ends. */
internal class MockWorkloads(private val release: Release) {
    private class Entry(val name: String, var state: String, var flag: Boolean = false)
    private class MockJob(val id: Long, val method: String, var polls: Int, val error: String?, var result: String = "\"hecho\"")

    private val apps = mutableListOf(Entry("jellyfin", "RUNNING", true), Entry("nextcloud", "RUNNING"), Entry("mi-web", "STOPPED"), Entry("paperless", "RUNNING", true))
    private val customApps = mutableSetOf("mi-web")
    private val vms = listOf(Entry("debian", "RUNNING"), Entry("windows", "STOPPED"))
    private val guests = listOf(Entry("alpine", "RUNNING"))
    private val services = listOf(
        Entry("cifs", "RUNNING", true), Entry("ftp", "STOPPED"), Entry("nfs", "STOPPED"),
        Entry("snmp", "STOPPED"), Entry("ssh", "RUNNING", true),
    )
    private val snapshots = mutableListOf(
        "tank/fotos@auto-2026-01-01" to 100L, "tank/fotos@auto-2026-01-02" to 200L, "tank/fotos@antes-de-ordenar" to 99L,
    )
    private val jobs = mutableListOf(
        MockJob(1, "pool.scrub.scrub", 0, null),
        MockJob(2, "replication.run", 0, "[EFAULT] Connection refused"),
        MockJob(3, "cloudsync.sync", 1_000_000, null),
    )

    /** Null when the method does not exist in this release. */
    @Synchronized
    fun handle(method: String, params: JsonArray): Any? {
        fun text(index: Int) = params[index].jsonPrimitive.content
        fun flag(index: Int, key: String) = params.getOrNull(index)?.jsonObject?.get(key)?.jsonPrimitive?.booleanOrNull == true
        fun app() = apps.first { it.name == text(0) }
        return when (method) {
            "app.query" -> json(apps.joinToString(",", "[", "]", transform = ::app))
            "app.start" -> job(method) { app().state = "RUNNING" }
            "app.stop" -> job(method) { app().state = "STOPPED" }
            "app.redeploy" -> job(method) { app().state = "RUNNING" }
            "app.upgrade" -> if (app().flag) job(method) { app().flag = false } else job(method, "[EFAULT] No upgrade available for '${text(0)}'") {}
            "core.bulk" -> {
                val wanted = (params[1] as JsonArray).map { one -> apps.first { it.name == (one as JsonArray)[0].jsonPrimitive.content } }
                val results = wanted.joinToString(",", "[", "]") {
                    val error = if (it.flag) "null" else "\"[EFAULT] No upgrade available for '${it.name}'\""
                    """{"job_id": 1, "result": null, "error": $error}"""
                }
                job(method) { wanted.forEach { it.flag = false } }.also { jobs.last().result = results }
            }
            "app.upgrade_summary" -> json(
                """{"latest_version": "1.3.0", "latest_human_version": "10.9.12_1.3.0", "upgrade_version": "1.3.0",
                    "upgrade_human_version": "10.9.12_1.3.0", "available_versions_for_upgrade": [],
                    "changelog": "Corrige la reproducción en algunos televisores."}""",
            )
            "vm.query" -> json(vms.withIndex().joinToString(",", "[", "]") { (index, vm) -> vm(index + 1, vm) })
            "vm.start", "vm.resume" -> direct { vm(params).state = "RUNNING" }
            "vm.suspend" -> direct { vm(params).state = "SUSPENDED" }
            "vm.poweroff" -> direct { vm(params).state = "STOPPED" }
            "vm.stop" -> job(method) { vm(params).state = "STOPPED" }
            "vm.restart" -> job(method) { vm(params).state = "RUNNING" }
            "service.query" -> json(
                services.withIndex().joinToString(",", "[", "]") { (index, it) ->
                    """{"id": ${index + 1}, "service": "${it.name}", "enable": ${it.flag}, "state": "${it.state}", "pids": []}"""
                },
            )
            "service.update" -> JsonPrimitive(1).also {
                services[text(0).toInt() - 1].flag = flag(1, "enable")
            }
            "core.get_jobs" -> queryJobs(params)
            "core.job_abort" -> direct { jobs.removeAll { it.id == text(0).toLong() } }
            "pool.dataset.query" -> null
            else -> handleReleaseSpecific(method, params)
        }
    }

    private fun handleReleaseSpecific(method: String, params: JsonArray): Any? {
        val snapshots = if (release == Release.V25_04) "zfs.snapshot." else "pool.snapshot."
        val guest = guests.first()
        return when {
            method.startsWith(snapshots) -> snapshot(method.removePrefix(snapshots), params)
            method == "service.control" && release != Release.V25_04 -> control(params[0].jsonPrimitive.content, params[1], params[2], asJob = true)
            method.startsWith("service.") && release == Release.V25_04 ->
                control(method.removePrefix("service.").uppercase(), params[0], params[1], asJob = false)
            method == "virt.instance.query" && release != Release.V26 -> json(
                """[{"id": "alpine", "name": "alpine", "type": "CONTAINER", "status": "${guest.state}", "cpu": "2",
                     "memory": 536870912, "autostart": true, "image": {}}]""",
            )
            method == "virt.instance.start" && release != Release.V26 -> job(method) { guest.state = "RUNNING" }
            method == "virt.instance.stop" && release != Release.V26 -> job(method) { guest.state = "STOPPED" }
            method == "container.query" && release == Release.V26 -> json(
                """[{"id": 7, "uuid": "u", "name": "alpine", "description": "", "autostart": true,
                     "status": {"state": "${guest.state}", "pid": 1, "domain_state": null}}]""",
            )
            method == "container.start" && release == Release.V26 -> direct { guest.state = "RUNNING" }
            method == "container.stop" && release == Release.V26 -> job(method) { guest.state = "STOPPED" }
            else -> null
        }
    }

    private fun control(verb: String, service: JsonElement, options: JsonElement, asJob: Boolean): Any? {
        if (verb !in listOf("START", "STOP", "RESTART")) return null
        val entry = services.first { it.name == service.jsonPrimitive.content }
        val silent = options.jsonObject["silent"]?.jsonPrimitive?.booleanOrNull ?: true
        // The UPS-less SNMP of this NAS never starts.
        val fails = entry.name == "snmp" && verb != "STOP" && !silent
        val action = { entry.state = if (verb == "STOP") "STOPPED" else "RUNNING" }
        return when {
            asJob -> if (fails) job("service.control", "[EFAULT] Service not running after start") {} else job("service.control", action = action)
            fails -> Failure("EFAULT", "Service not running after start")
            else -> JsonPrimitive(true).also { action() }
        }
    }

    private fun snapshot(action: String, params: JsonArray): Any? {
        fun options() = params[params.lastIndex].jsonObject
        return when (action) {
            "query" -> {
                val dataset = (params[0] as JsonArray).first().let { (it as JsonArray)[2].jsonPrimitive.content }
                json(snapshots.filter { it.first.startsWith("$dataset@") }.joinToString(",", "[", "]") { (id, transaction) ->
                    """{"id": "$id", "name": "$id", "pool": "tank", "type": "SNAPSHOT", "createtxg": "$transaction",
                        "snapshot_name": "${id.substringAfter('@')}", "dataset": "$dataset", "properties": {
                        "creation": {"value": "x", "rawvalue": "${1_767_200_000 + transaction * 1000}", "parsed": {"${'$'}date": 1}},
                        "used": {"value": "1M", "rawvalue": "${transaction * 1_000_000}", "parsed": 1},
                        "referenced": {"value": "1T", "rawvalue": "1000000000000", "parsed": 1}}}"""
                })
            }
            "create" -> {
                val id = options().text("dataset") + "@" + options().text("name")
                if (snapshots.any { it.first == id }) return Failure("EEXIST", "Failed to snapshot $id: already exists")
                snapshots += id to 1 + snapshots.maxOf { it.second }
                JsonObject(emptyMap())
            }
            "delete" -> JsonPrimitive(true).also { snapshots.removeAll { it.first == params[0].jsonPrimitive.content } }
            "rollback" -> {
                val (id, transaction) = snapshots.first { it.first == params[0].jsonPrimitive.content }
                val newer = snapshots.filter { it.first.substringBefore('@') == id.substringBefore('@') && it.second > transaction }
                if (newer.isNotEmpty() && options()["recursive"]?.jsonPrimitive?.booleanOrNull != true) {
                    return Failure("EFAULT", "Failed to rollback snapshot: more recent snapshots exist")
                }
                snapshots.removeAll(newer)
                JsonNull
            }
            "clone" -> JsonPrimitive(true)
            else -> null
        }
    }

    fun hasApp(name: String) = apps.any { it.name == name }

    fun addApp(name: String, custom: Boolean) {
        apps += Entry(name, "RUNNING").also { if (custom) customApps += name }
    }

    fun removeApp(name: String) = apps.removeAll { it.name == name }

    @Synchronized
    fun run(method: String, error: String? = null, action: () -> Unit = {}): JsonElement = job(method, error, action)

    /** A long one, so that it can be seen and aborted. */
    @Synchronized
    fun start(method: String): JsonElement = job(method) {}.also { jobs.last().polls = 1_000 }

    fun start(method: String, error: String?, action: () -> Unit) = job(method, error, action)

    private fun job(method: String, error: String? = null, action: () -> Unit): JsonElement {
        val job = MockJob(jobs.maxOf { it.id } + 1, method, polls = 2, error = error)
        jobs += job
        if (error == null) action()
        return JsonPrimitive(job.id)
    }

    private fun direct(action: () -> Unit): JsonElement = JsonNull.also { action() }

    /** A job is seen running once or twice before it ends. */
    private fun queryJobs(params: JsonArray): JsonElement {
        val wanted = (params[0] as JsonArray).firstOrNull()?.let { (it as JsonArray)[2].jsonPrimitive.content.toLong() }
        return json(jobs.filter { wanted == null || it.id == wanted }.sortedByDescending { it.id }.joinToString(",", "[", "]") {
            val active = it.polls-- > 0
            val state = if (active) "RUNNING" else if (it.error != null) "FAILED" else "SUCCESS"
            val error = it.error?.takeIf { !active }?.let(::JsonPrimitive) ?: JsonNull
            """{"id": ${it.id}, "method": "${it.method}", "description": null, "state": "$state", "abortable": $active,
                "transient": false, "error": $error, "result": ${if (active) "null" else it.result}, "progress": {"percent": ${if (active) 42 else 100}, "description": "", "extra": null},
                "time_started": {"${'$'}date": 1767200000000}, "time_finished": ${if (active) "null" else "{\"${'$'}date\": 1767200060000}"}}"""
        })
    }

    private fun vm(params: JsonArray) = vms[params[0].jsonPrimitive.content.toInt() - 1]

    private fun vm(id: Int, it: Entry) =
        """{"id": $id, "name": "${it.name}", "description": "", "vcpus": 1, "cores": 2, "threads": 2, "memory": 4096,
            "autostart": true, "devices": [], "status": {"state": "${it.state}", "pid": null, "domain_state": "${it.state}"}}"""

    private fun app(it: Entry) =
        """{"id": "${it.name}", "name": "${it.name}", "state": "${it.state}", "upgrade_available": ${it.flag},
            "latest_version": null, "image_updates_available": false, "custom_app": ${it.name in customApps},
            "human_version": "1.2.3", "version": "1.2.3", "notes": null,
            "metadata": {"title": "${it.name.replaceFirstChar(Char::uppercase)}", "train": "stable"},
            "portals": {"Web UI": "http://192.168.1.10:8096/"},
            "active_workloads": {"containers": 1, "container_details": ${
            if (it.state == "STOPPED") "[]" else """[{"id": "c-${it.name}", "service_name": "${it.name}",
            "image": "demo/${it.name}:latest", "state": "running", "port_config": [], "volume_mounts": []},
            {"id": "p-${it.name}", "service_name": "permissions", "image": "demo/init:1", "state": "exited"}]"""
        }}}"""

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
