package com.vgege.nasmanager.mock

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Shares, accounts, backups and network. Changes last until the program ends. */
internal class MockAdministration(private val release: Release) {
    private val smbReadOnly = if (release == Release.V25_04) "ro" else "readonly"
    private val tables = mapOf(
        "sharing.smb" to """[
            {"id": 1, "name": "Fotos", "path": "/mnt/tank/fotos", "comment": "Fotos de la familia", "enabled": true, "$smbReadOnly": false, "locked": false},
            {"id": 2, "name": "archivo", "path": "/mnt/tank/copias", "comment": "", "enabled": false, "$smbReadOnly": true, "locked": null}]""",
        "sharing.nfs" to """[
            {"id": 1, "path": "/mnt/tank/media", "comment": "", "enabled": true, "ro": true, "locked": false,
             "networks": ["192.168.1.0/24"], "hosts": ["tele.lan"], "aliases": []}]""",
        "user" to """[
            ${user(1, 0, "root", builtin = true, roles = """"FULL_ADMIN"""")}, ${user(2, 1, "daemon", builtin = true)},
            ${user(70, 950, "demo", roles = """"FULL_ADMIN"""", groups = "40")},
            ${user(71, 3000, "marta", smb = true, groups = "90, 50")}, ${user(72, 3001, "invitado", smb = true, locked = true, groups = "90")}]""",
        "group" to """[
            {"id": 40, "gid": 544, "name": "builtin_administrators", "group": "builtin_administrators", "builtin": true, "local": true, "users": [1, 70], "roles": ["FULL_ADMIN"]},
            {"id": 50, "gid": 3100, "name": "familia", "group": "familia", "builtin": false, "local": true, "users": [71], "roles": []},
            {"id": 90, "gid": 545, "name": "builtin_users", "group": "builtin_users", "builtin": true, "local": true, "users": [71, 72], "roles": []}]""",
        "pool.snapshottask" to """[
            {"id": 1, "dataset": "tank/fotos", "recursive": true, "lifetime_value": 2, "lifetime_unit": "WEEK", "enabled": true,
             "naming_schema": "auto-%Y-%m-%d_%H-%M", "schedule": {"minute": "0", "hour": "0", "dom": "*", "month": "*", "dow": "*", "begin": "00:00", "end": "23:59"},
             "state": {"state": "FINISHED", "datetime": {"${'$'}date": 1767200000000}, "last_snapshot": "tank/fotos@auto-2026-01-02"}}]""",
        "replication" to """[
            {"id": 1, "name": "Fotos al NAS viejo", "direction": "PUSH", "transport": "SSH", "auto": true, "enabled": true,
             "ssh_credentials": {"attributes": {"private_key": "SECRET"}}, "source_datasets": ["tank/fotos"], "target_dataset": "viejo/fotos",
             "schedule": {"minute": "30", "hour": "3", "dom": "*", "month": "*", "dow": "*", "begin": "00:00", "end": "23:59"},
             "state": {"state": "ERROR", "datetime": {"${'$'}date": 1767200000000}, "error": "Connection refused."}, "job": null}]""",
        "cloudsync" to """[
            {"id": 1, "description": "Documentos a la nube", "direction": "PUSH", "transfer_mode": "SYNC", "path": "/mnt/tank/documentos",
             "credentials": {"id": 1, "name": "Backblaze", "provider": {"type": "B2", "key": "SECRET"}}, "encryption_password": "SECRET",
             "attributes": {"bucket": "mis-copias", "folder": "/documentos"}, "enabled": true, "locked": false,
             "schedule": {"minute": "00", "hour": "2", "dom": "*", "month": "*", "dow": "sun"}, "job": null}]""",
        "cloud_backup" to "[]",
        "rsynctask" to """[
            {"id": 1, "path": "/mnt/tank/web", "desc": "", "user": "root", "mode": "SSH", "direction": "PULL", "remotehost": "web.example.com",
             "remotemodule": null, "remotepath": "/var/www", "enabled": false, "locked": false,
             "schedule": {"minute": "*/15", "hour": "*", "dom": "*", "month": "*", "dow": "*"},
             "job": {"id": null, "logs_path": null, "method": "rsynctask.run", "state": "SUCCESS", "progress": {"percent": 100, "description": ""}, "error": null, "abortable": false,
                     "arguments": [1], "time_started": {"${'$'}date": 1767200000000}, "time_finished": {"${'$'}date": 1767200060000}}}]""",
    ).mapValues { (_, rows) -> json(rows).jsonArray.map { it.jsonObject }.toMutableList() }

    private var network = json(
        """{"id": 1, "hostname": "truenas", "domain": "local", "ipv4gateway": "", "ipv6gateway": "", "nameserver1": "1.1.1.1",
            "nameserver2": "", "nameserver3": "", "httpproxy": "", "hostname_local": "truenas"}""",
    ).jsonObject

    /** The last thing sent to each method that changes something. */
    val sent = mutableMapOf<String, JsonArray>()

    @Synchronized
    fun handle(method: String, params: JsonArray, job: (String) -> JsonElement): Any? {
        val table = tables[method.substringBeforeLast('.')]
        val action = method.substringAfterLast('.')
        if (action != "query") sent[method] = params
        return when {
            method == "network.general.summary" ->
                json("""{"ips": {}, "default_routes": ["192.168.1.1"], "nameservers": ["${network.text("nameserver1")}"]}""")
            method == "network.configuration.config" -> network
            method == "network.configuration.update" -> {
                val gateway = params[0].jsonObject.text("ipv4gateway")
                if (gateway.isNotEmpty() && !gateway.startsWith("192.168.1.")) {
                    return invalid("global_configuration_update.ipv4gateway", "Gateway $gateway is unreachable")
                }
                network = JsonObject(network + params[0].jsonObject)
                network
            }
            method == "interface.query" -> json(INTERFACES)
            method == "pool.dataset.create" -> {
                val name = params[0].jsonObject.text("name")
                json("""{"id": "$name", "name": "$name", "type": "FILESYSTEM", "mountpoint": "/mnt/$name"}""")
            }
            table == null -> null
            action == "query" -> JsonArray(select(filter(table, params), params))
            action == "create" -> create(method, table, params[0].jsonObject)
            action == "update" -> {
                val index = table.indexOfFirst { it["id"] == params[0] }
                // Hashed by the real one.
                table[index] = JsonObject(table[index] + (params[1].jsonObject - "password"))
                table[index]
            }
            action == "delete" -> JsonPrimitive(table.removeAll { it["id"] == params[0] })
            action == "run" || action == "sync" -> {
                val index = table.indexOfFirst { it["id"] == params[0] }
                if ("state" in table[index]) {
                    table[index] = JsonObject(table[index] + ("state" to json("""{"state": "FINISHED", "datetime": {"${'$'}date": 1767300000000}}""")))
                }
                if (method == "pool.snapshottask.run") JsonNull else job(method).also { id ->
                    table[index] = JsonObject(
                        table[index] + ("job" to json(
                            """{"id": $id, "method": "$method", "state": "RUNNING", "progress": {"percent": 42, "description": ""}, "error": null,
                                "abortable": ${action == "sync"}, "time_started": {"${'$'}date": 1767300000000}, "time_finished": null}""",
                        )),
                    )
                }
            }
            else -> null
        }
    }

    private fun create(method: String, table: MutableList<JsonObject>, data: JsonObject): Any {
        val id = JsonPrimitive(1 + table.maxOfOrNull { it.getValue("id").jsonPrimitive.content.toLong() }.let { it ?: 0 })
        val name = data.text("name")
        when (method) {
            "user.create" -> {
                if (table.any { it.text("username") == data.text("username") }) {
                    return invalid("user_create.username", "The username \"${data.text("username")}\" already exists.")
                }
                table += JsonObject(
                    json(user(0, 3010, data.text("username"))).jsonObject + (data - "password" - "group_create") + ("id" to id),
                )
            }
            "group.create" -> {
                table += JsonObject(mapOf("id" to id, "gid" to id, "name" to JsonPrimitive(name), "local" to JsonPrimitive(true)))
                return id
            }
            "sharing.smb.create" -> {
                if (table.any { it.text("name").equals(name, ignoreCase = true) }) {
                    return invalid("sharingsmb_create.name", "Share names are case-insensitive and must be unique")
                }
                table += JsonObject(data + mapOf("id" to id, "enabled" to JsonPrimitive(true)))
            }
            else -> table += JsonObject(mapOf("enabled" to JsonPrimitive(true)) + data + ("id" to id))
        }
        return table.last()
    }

    /** Only the one kind of filter the app uses here: `["local", "=", true]`. */
    private fun filter(rows: List<JsonObject>, params: JsonArray): List<JsonObject> {
        val filter = params.getOrNull(0)?.jsonArray?.firstOrNull()?.jsonArray ?: return rows
        return rows.filter { it[filter[0].jsonPrimitive.content] == filter[2] }
    }

    private fun select(rows: List<JsonObject>, params: JsonArray): List<JsonObject> {
        val fields = params.getOrNull(1)?.jsonObject?.get("select")?.jsonArray?.map { it.jsonPrimitive.content } ?: return rows
        return rows.map { row ->
            val kept = mutableMapOf<String, JsonElement>()
            fields.forEach { field ->
                val key = field.substringBefore('.')
                val value = row[key] ?: return@forEach
                if ('.' !in field) {
                    kept[key] = value
                } else {
                    val inner = field.substringAfter('.')
                    val nested = (kept[key] as? JsonObject).orEmpty()
                    kept[key] = JsonObject(nested + (inner to value.jsonObject.getValue(inner)))
                }
            }
            JsonObject(kept)
        }
    }

    private fun invalid(field: String, message: String) = Failure("EINVAL", "[EINVAL] $field: $message\n", code = -32602)

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun user(
        id: Int, uid: Int, name: String, builtin: Boolean = false, smb: Boolean = false, locked: Boolean = false,
        groups: String = "", roles: String = "",
    ) = """{"id": $id, "uid": $uid, "username": "$name", "full_name": "${name.replaceFirstChar(Char::uppercase)}", "builtin": $builtin,
        "immutable": $builtin, "smb": $smb, "locked": $locked, "password_disabled": false, "unixhash": "SECRET", "smbhash": "SECRET",
        "local": true, "group": {"id": $id}, "groups": [$groups], "roles": [$roles]}"""

    private companion object {
        const val INTERFACES = """[
            {"id": "enp3s0", "name": "enp3s0", "type": "PHYSICAL", "description": "", "ipv4_dhcp": true, "aliases": [],
             "state": {"name": "enp3s0", "link_state": "LINK_STATE_UP", "active_media_subtype": "1000Mb/s Twisted Pair", "link_address": "aa:bb:cc:00:11:22",
               "aliases": [{"type": "LINK", "address": "aa:bb:cc:00:11:22"}, {"type": "INET", "address": "192.168.1.10", "netmask": 24, "broadcast": "192.168.1.255"},
                           {"type": "INET6", "address": "fe80::1", "netmask": 64}]}},
            {"id": "enp4s0", "name": "enp4s0", "type": "PHYSICAL", "description": "Reserva", "ipv4_dhcp": false, "aliases": [],
             "state": {"name": "enp4s0", "link_state": "LINK_STATE_DOWN", "active_media_subtype": "", "link_address": "aa:bb:cc:00:11:23", "aliases": []}}]"""
    }
}
