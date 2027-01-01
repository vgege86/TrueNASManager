package com.vgege.nasmanager.mock

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Virtual machines and containers with what is connected to them, startup scripts and permissions. */
internal class MockMachines(private val release: Release, private val workloads: MockWorkloads) {
    private class Guest(val id: String, var values: JsonObject, var state: String = "STOPPED")
    private class Device(val id: Int, val owner: String, val values: JsonObject)

    /** What was asked of it, to look at it in the tests. */
    val calls = mutableListOf<Pair<String, JsonArray>>()

    private val vms = mutableListOf(
        Guest("1", vm("""{"name": "debian", "memory": 4096, "cores": 2, "threads": 2}"""), "RUNNING"),
        Guest("2", vm("""{"name": "windows", "memory": 8192, "cores": 4}""")),
    )
    private val containers = mutableListOf(
        if (release == Release.V26) {
            Guest("7", obj("""{"name": "alpine", "uuid": "u", "description": "", "autostart": true, "memory": null, "cpuset": null}"""), "RUNNING")
        } else {
            Guest("alpine", obj("""{"name": "alpine", "type": "CONTAINER", "cpu": "2", "memory": 536870912, "autostart": true, "image": {}}"""), "RUNNING")
        },
    )
    private val devices = mutableListOf(
        Device(1, "1", obj("""{"dtype": "DISK", "path": "/dev/zvol/tank/vm/debian", "type": "VIRTIO"}""")),
        Device(2, "1", obj("""{"dtype": "NIC", "type": "VIRTIO", "mac": "00:a0:98:12:34:56", "nic_attach": "br0"}""")),
        Device(3, "1", obj("""{"dtype": "DISPLAY", "type": "SPICE", "bind": "0.0.0.0", "port": 5900, "web": true, "web_port": 5901, "password": "x"}""")),
        Device(4, "7", obj("""{"dtype": "FILESYSTEM", "source": "/mnt/tank/media", "target": "/mnt/media"}""")),
    )
    private val incusDevices = mutableListOf(
        obj("""{"name": "eth0", "dev_type": "NIC", "readonly": true, "network": "incusbr0", "nic_type": null, "parent": null}"""),
        obj("""{"name": "disk0", "dev_type": "DISK", "readonly": false, "source": "/mnt/tank/media", "destination": "/mnt/media"}"""),
    )
    private var incusPool: String? = "tank"
    private val scripts = mutableListOf(
        obj(
            """{"id": 1, "type": "COMMAND", "command": "ethtool -s enp3s0 wol g", "script": "", "when": "POSTINIT", "enabled": true,
                "timeout": 10, "comment": "Encender por red"}""",
        ),
    )
    private val acls = mutableMapOf<String, JsonObject>()

    @Synchronized
    fun handle(method: String, params: JsonArray): Any? = answer(method, params)?.also { calls += method to params }

    private fun answer(method: String, params: JsonArray): Any? {
        val name = method.substringAfterLast('.')
        return when {
            method == "vm.query" -> found(vms, params, ::vmEntry)
            method.startsWith("vm.device.") -> device(name, "vm", params)
            method.startsWith("vm.") -> vm(name, method, params)
            method.startsWith("virt.") && release != Release.V26 -> incus(method.removePrefix("virt."), method, params)
            method.startsWith("container.device.") && release == Release.V26 -> device(name, "container", params)
            (method.startsWith("container.") || method == "lxc.config") && release == Release.V26 -> container(method, params)
            method.startsWith("initshutdownscript.") -> script(name, params)
            method.startsWith("filesystem.") -> permissions(method, params)
            else -> null
        }
    }

    private fun found(guests: List<Guest>, params: JsonArray, show: (Guest) -> JsonObject): JsonElement {
        val wanted = (params.firstOrNull() as? JsonArray)?.firstOrNull()?.jsonArray?.get(2)?.jsonPrimitive?.content
        return JsonArray(guests.filter { wanted == null || it.id == wanted }.map(show))
    }

    private fun vmEntry(it: Guest): JsonObject {
        val own = devices.filter { device -> device.owner == it.id }
        val status = obj("""{"state": "${it.state}", "pid": null, "domain_state": "${it.state}"}""")
        return JsonObject(
            it.values + mapOf(
                "id" to JsonPrimitive(it.id.toInt()), "status" to status, "devices" to JsonArray(own.map { device -> entry(device, "vm") }),
                "display_available" to JsonPrimitive(own.any { device -> device.values.text("dtype") == "DISPLAY" }),
            ),
        )
    }

    private fun entry(device: Device, kind: String) = JsonObject(
        mapOf("id" to JsonPrimitive(device.id), "attributes" to device.values, "order" to JsonPrimitive(1000), kind to JsonPrimitive(device.owner.toInt())),
    )

    private fun vm(action: String, method: String, params: JsonArray): Any? {
        fun guest() = vms.first { it.id == params[0].jsonPrimitive.content }
        fun to(state: String) = JsonNull.also { guest().state = state }
        return when (action) {
            "create" -> {
                val new = params[0].jsonObject
                if (vms.any { it.values.text("name") == new.text("name") }) return Failure("EINVAL", "[EINVAL] vm_create.name: This name already exists.")
                val guest = Guest("${vms.maxOf { it.id.toInt() } + 1}", JsonObject(vm("{}") + new)).also { vms += it }
                vmEntry(guest)
            }
            "update" -> guest().let { it.values = JsonObject(it.values + params[1].jsonObject); vmEntry(it) }
            "delete" -> {
                val guest = guest()
                if (guest.state != "STOPPED") return Failure("EFAULT", "VM is running")
                vms.remove(guest)
                devices.removeAll { it.owner == guest.id }
                JsonPrimitive(true)
            }
            "start", "resume" -> if (guest().values.text("memory") == "999424") Failure("ENOMEM", "[ENOMEM] Cannot guarantee memory for guest") else to("RUNNING")
            "suspend" -> to("SUSPENDED")
            "poweroff" -> to("STOPPED")
            "stop" -> workloads.run(method) { to("STOPPED") }
            "restart" -> workloads.run(method) { to("RUNNING") }
            "bootloader_ovmf_choices" -> json("""{"OVMF_CODE_4M.fd": "x", "OVMF_CODE_4M.secboot.fd": "x", "OVMF_CODE_4M.ms.fd": "x"}""")
            "get_display_web_uri" -> json("""{"error": null, "uri": "https://${params[1].jsonPrimitive.content}/vm/display/3/spice_auto.html?autoconnect=1"}""")
            else -> null
        }
    }

    private fun device(action: String, kind: String, params: JsonArray): Any? = when (action) {
        "nic_attach_choices" -> json(if (release != Release.V26) """{"enp3s0": "enp3s0", "br0": "br0"}""" else if (kind == "vm") """{"BRIDGE": ["br0"], "MACVLAN": ["enp3s0"]}""" else """{"BRIDGE": ["truenasbr0", "br0"], "MACVLAN": ["enp3s0"]}""")
        "disk_choices" -> json("""{"/dev/zvol/tank/vm/debian": "tank/vm/debian", "/dev/zvol/tank/vm/copia": "tank/vm/copia"}""")
        "bind_choices" -> json("""{"127.0.0.1": "127.0.0.1", "0.0.0.0": "0.0.0.0", "192.168.1.10": "192.168.1.10"}""")
        "query" -> JsonArray(devices.map { entry(it, kind) })
        "create" -> {
            val asked = params[0].jsonObject
            val values = asked.getValue("attributes").jsonObject
            if (values.text("path").count { it == '/' } == 3 && values.text("dtype") == "CDROM") {
                Failure("EINVAL", "[EINVAL] vm_device_create.attributes.path: The path must be a dataset or a directory within a dataset.")
            } else {
                val device = Device((devices.maxOfOrNull { it.id } ?: 0) + 1, asked.text(kind), values)
                devices += device
                entry(device, kind)
            }
        }
        "delete" -> JsonPrimitive(devices.removeAll { it.id == params[0].jsonPrimitive.content.toInt() })
        else -> null
    }

    private fun container(method: String, params: JsonArray): Any? {
        fun guest() = containers.first { it.id == params[0].jsonPrimitive.content }
        fun entry(it: Guest) = JsonObject(
            it.values + mapOf(
                "id" to JsonPrimitive(it.id.toInt()), "status" to obj("""{"state": "${it.state}", "pid": 1, "domain_state": null}"""),
                "devices" to JsonArray(devices.filter { device -> device.owner == it.id }.map { device -> entry(device, "container") }),
            ),
        )
        return when (method) {
            "container.query" -> found(containers, params, ::entry)
            "container.image.query_registry" -> json(
                """[{"name": "alpine:3.22:amd64:default", "versions": [{"version": "20261220"}, {"version": "20261231"}]},
                    {"name": "debian:trixie:amd64:default", "versions": [{"version": "20261230"}]},
                    {"name": "ubuntu:noble:amd64:default", "versions": [{"version": "20261230"}]}]""",
            )
            "container.pool_choices" -> json("""{"tank": "tank", "backup": "backup"}""")
            "lxc.config" -> json("""{"id": 1, "preferred_pool": "tank", "bridge": null}""")
            "container.create" -> {
                val guest = Guest("${(containers.maxOfOrNull { it.id.toInt() } ?: 0) + 1}", params[0].jsonObject)
                workloads.run(method, result = entry(guest).toString()) { containers += guest }
            }
            "container.update" -> guest().let { it.values = JsonObject(it.values + params[1].jsonObject); entry(it) }
            "container.delete" -> workloads.run(method) { containers.remove(guest()) }
            "container.start" -> JsonNull.also { guest().state = "RUNNING" }
            "container.stop" -> workloads.run(method) { guest().state = "STOPPED" }
            else -> null
        }
    }

    private fun incus(action: String, method: String, params: JsonArray): Any? {
        fun guest() = containers.first { it.id == params[0].jsonPrimitive.content }
        return when (action) {
            "global.config" -> json("""{"id": 1, "state": "${if (incusPool == null) "NO_POOL" else "INITIALIZED"}", "pool": ${incusPool?.let { "\"$it\"" }}, "storage_pools": []}""")
            "global.pool_choices" -> json("""{"": "[Disabled]", "[Disabled]": "[Disabled]", "tank": "tank"}""")
            "global.update" -> workloads.run(method) { incusPool = params[0].jsonObject.text("pool") }
            "device.nic_choices" -> json(if (params[0].jsonPrimitive.content == "BRIDGED") """{"br0": "br0"}""" else """{"enp3s0": "enp3s0"}""")
            "instance.image_choices" -> json(
                """{"alpine/3.22/default": {"label": "Alpine 3.22 (amd64, default)", "os": "Alpine", "instance_types": ["CONTAINER", "VM"]},
                    "windows/vm": {"label": "Solo VM", "instance_types": ["VM"]}}""",
            )
            "instance.query" -> found(containers, params) { JsonObject(it.values + mapOf("id" to JsonPrimitive(it.id), "status" to JsonPrimitive(it.state))) }
            "instance.create" -> workloads.run(method) {
                val new = params[0].jsonObject
                containers += Guest(new.text("name"), JsonObject(new + ("type" to JsonPrimitive("CONTAINER"))), if (new.flag("autostart")) "RUNNING" else "STOPPED")
            }
            "instance.update" -> workloads.run(method) { guest().let { it.values = JsonObject(it.values + params[1].jsonObject) } }
            "instance.delete" -> workloads.run(method) { containers.remove(guest()) }
            "instance.start" -> workloads.run(method) { guest().state = "RUNNING" }
            "instance.stop" -> workloads.run(method) { guest().state = "STOPPED" }
            "instance.device_list" -> JsonArray(incusDevices)
            "instance.device_add" -> JsonPrimitive(incusDevices.add(JsonObject(params[1].jsonObject + ("name" to JsonPrimitive("disk${incusDevices.size}")))))
            "instance.device_delete" -> JsonPrimitive(incusDevices.removeAll { it["name"] == params[1] })
            else -> null
        }
    }

    private fun script(action: String, params: JsonArray): Any? = when (action) {
        "query" -> JsonArray(scripts)
        "create" -> JsonObject(mapOf("enabled" to JsonPrimitive(true)) + params[0].jsonObject + ("id" to JsonPrimitive(scripts.size + 1))).also { scripts += it }
        "update" -> scripts.indexOfFirst { it["id"] == params[0] }.let { index -> JsonObject(scripts[index] + params[1].jsonObject).also { scripts[index] = it } }
        "delete" -> JsonPrimitive(scripts.removeAll { it["id"] == params[0] })
        else -> null
    }

    private fun permissions(method: String, params: JsonArray): Any? {
        fun acl(path: String) = acls[path] ?: obj(if ("fotos" in path) POSIX else if ("simple" in path) SIMPLE else NFS4)
        return when (method) {
            "filesystem.getacl" -> JsonObject(acl(params[0].jsonPrimitive.content) + ("path" to params[0]))
            "filesystem.stat" -> json("""{"mode": 16877, "uid": 0, "gid": 0, "user": "root", "group": "root", "acl": true, "type": "DIRECTORY"}""")
            "filesystem.setacl" -> params[0].jsonObject.let { new ->
                val old = acl(new.text("path"))
                workloads.run(method) {
                    acls[new.text("path")] = JsonObject(old + new.filterKeys { it == "user" || it == "group" } + ("acl" to new.getValue("dacl")))
                }
            }
            "filesystem.setperm" -> workloads.run(method)
            else -> null
        }
    }

    companion object {
        private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
        private fun obj(text: String) = json(text).jsonObject
        private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true

        private fun vm(values: String) = JsonObject(
            obj("""{"description": "", "vcpus": 1, "cores": 1, "threads": 1, "memory": 1024, "autostart": true}""") + obj(values),
        )

        private const val NFS4 = """{"uid": 1000, "gid": 1000, "user": "ana", "group": "familia", "acltype": "NFS4", "trivial": false, "acl": [
            {"tag": "owner@", "type": "ALLOW", "perms": {"BASIC": "FULL_CONTROL"}, "flags": {"BASIC": "INHERIT"}, "id": -1, "who": null},
            {"tag": "group@", "type": "ALLOW", "perms": {"BASIC": "MODIFY"}, "flags": {"BASIC": "INHERIT"}, "id": -1, "who": null},
            {"tag": "GROUP", "type": "ALLOW", "perms": {"BASIC": "MODIFY"}, "flags": {"BASIC": "INHERIT"}, "id": 545, "who": "builtin_users"},
            {"tag": "USER", "type": "ALLOW", "perms": {"READ_DATA": true, "WRITE_DATA": false, "EXECUTE": false},
             "flags": {"FILE_INHERIT": true, "DIRECTORY_INHERIT": false}, "id": 568, "who": "apps"}]}"""
        private const val POSIX = """{"uid": 1000, "gid": 1000, "user": "ana", "group": "familia", "acltype": "POSIX1E", "trivial": true, "acl": [
            {"tag": "USER_OBJ", "default": false, "perms": {"READ": true, "WRITE": true, "EXECUTE": true}, "id": -1, "who": null},
            {"tag": "GROUP_OBJ", "default": false, "perms": {"READ": true, "WRITE": false, "EXECUTE": true}, "id": -1, "who": null},
            {"tag": "OTHER", "default": false, "perms": {"READ": true, "WRITE": false, "EXECUTE": true}, "id": -1, "who": null}]}"""
        private const val SIMPLE = """{"uid": 0, "gid": 0, "user": "root", "group": "root", "acltype": "DISABLED", "trivial": true, "acl": null}"""
    }
}
