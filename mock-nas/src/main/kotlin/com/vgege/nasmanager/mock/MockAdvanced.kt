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

/** The catalog of apps, and the methods that describe the API itself. */
internal class MockAdvanced(release: Release, private val workloads: MockWorkloads) {
    private val methods = json(checkNotNull(javaClass.getResource("/methods.json")).readText())
        .jsonObject.getValue(if (release == Release.V26) "V26" else "V25_04").jsonObject
    private val cronJobs = mutableListOf(
        json(
            """{"id": 1, "enabled": true, "stderr": false, "stdout": true, "command": "/root/limpiar.sh", "description": "Limpieza", "user": "root",
                "schedule": {"minute": "00", "hour": "4", "dom": "*", "month": "*", "dow": "*"}}""",
        ).jsonObject,
    )
    private var docker = json(
        """{"id": 1, "enable_image_updates": true, "pool": "tank", "dataset": "tank/ix-apps", "nvidia": false,
            "address_pools": [{"base": "172.17.0.0/12", "size": 24}], "cidr_v6": "fdd0::/64"}""",
    ).jsonObject
    private val configured = mutableMapOf<String, JsonObject>()
    val sent = mutableMapOf<String, JsonArray>()

    @Synchronized
    fun handle(method: String, params: JsonArray): Any? {
        fun id() = params[0].jsonPrimitive.content.toInt()
        sent[method] = params
        return when (method) {
            "core.get_services" -> json(
                """{"cronjob": {"type": "crud", "config": {"cli_description": null}},
                    "docker": {"type": "config", "config": {"cli_description": "Apps service"}},
                    "core": {"type": "service", "config": {}}}""",
            )
            "core.get_methods" -> JsonObject(methods.filterKeys { it.substringBeforeLast('.') == params[0].jsonPrimitive.content })
            "cronjob.query" -> JsonArray(cronJobs)
            "cronjob.create" -> JsonObject(params[0].jsonObject + ("id" to JsonPrimitive(cronJobs.size + 1))).also { cronJobs += it }
            "cronjob.update" -> {
                val index = cronJobs.indexOfFirst { it["id"] == params[0] }
                JsonObject(cronJobs[index] + params[1].jsonObject).also { cronJobs[index] = it }
            }
            "cronjob.delete" -> JsonPrimitive(cronJobs.removeAll { it.getValue("id").jsonPrimitive.content.toInt() == id() })
            "cronjob.run" -> workloads.run(method)
            "docker.config" -> docker
            "docker.status" -> json("""{"status": "RUNNING", "description": "Application(s) are currently running"}""")
            "docker.update" -> workloads.run(method).also { docker = JsonObject(docker + params[0].jsonObject) }

            "app.available" -> json(CATALOG)
            "catalog.get_app_details" -> json(
                """{"name": "${params[0].jsonPrimitive.content}", "latest_version": "1.1.0", "home": "https://example.org/",
                    "app_readme": "<h1>Título</h1> <p>Ordena las <b>fotos</b> por fecha y lugar.</p> <!-- x-readme:warnings:start --> <p>WARNING</p> <!-- x-readme:warnings:end -->",
                    "screenshots": ["https://example.org/1.png", "http://example.org/2.png"], "tags": ["fotos", "álbum"], "last_update": "2026-12-31 16:41:06",
                    "sources": ["https://example.org", "https://example.org/code"], "risks": [{"key": "host_network", "label": "Host Networking"}],
                    "versions": {
                    "1.0.0": {"supported": true, "human_version": "3.0_1.0.0", "schema": {"groups": [], "questions": []}},
                    "1.1.0": {"app_metadata": {"changelog_url": "https://example.org/news", "run_as_context": [{"uid": 0, "gid": 0}]}, "supported": ${params[0].jsonPrimitive.content != "futuro"}, "human_version": "3.1_1.1.0", "schema": $QUESTIONS}}}""",
            )
            "app.create" -> {
                val app = params[0].jsonObject
                val name = app.getValue("app_name").jsonPrimitive.content
                when {
                    workloads.hasApp(name) -> Failure("EEXIST", "[EEXIST] Application with name $name already exists")
                    app["values"]?.jsonObject?.get("web")?.jsonObject?.get("port") == JsonPrimitive(80) -> workloads.run(
                        method, "[EINVAL] app_create.web.port: The port is being used by following services:\n1) \"0.0.0.0:80\" used by WebUI Service\n",
                    )
                    else -> workloads.run(method) {
                        workloads.addApp(name, app["custom_app"]?.jsonPrimitive?.content == "true")
                        configured[name] = app["values"]?.jsonObject ?: JsonObject(emptyMap())
                    }
                }
            }
            "app.update" -> workloads.run(method) {
                configured[params[0].jsonPrimitive.content] = params[1].jsonObject.values.first().jsonObject
            }
            "app.config" -> JsonObject(
                (configured[params[0].jsonPrimitive.content] ?: json(CONFIGURED).jsonObject) + ("ix_volumes" to JsonObject(emptyMap())),
            )
            "app.delete" -> workloads.run(method) { workloads.removeApp(params[0].jsonPrimitive.content) }
            "app.query" -> {
                val extra = params.getOrNull(1)?.jsonObject?.get("extra")?.jsonObject?.get("include_app_schema")
                if (extra == null) return null
                val name = params[0].jsonArray[0].jsonArray[2]
                val app = (workloads.handle("app.query", params) as JsonArray).map { it.jsonObject }.filter { it["name"] == name }
                JsonArray(app.map { JsonObject(it + ("version_details" to json("""{"schema": $QUESTIONS}"""))) })
            }
            "filesystem.listdir" -> {
                val all = json(
                    when (params[0].jsonPrimitive.contentOrNull) {
                        "/mnt" -> """[{"name": "tank", "type": "DIRECTORY"}, {"name": "backup", "type": "DIRECTORY"}]"""
                        "/mnt/tank" -> """[{"name": "media", "type": "DIRECTORY"}, {"name": "fotos", "type": "DIRECTORY"}, {"name": "iso", "type": "DIRECTORY"}]"""
                        "/mnt/tank/iso" -> """[{"name": "debian-13.iso", "type": "FILE"}, {"name": "viejas", "type": "DIRECTORY"}]"""
                        else -> "[]"
                    },
                ).jsonArray
                if (params[1].jsonArray.isEmpty()) all else JsonArray(all.filter { it.jsonObject["type"]?.jsonPrimitive?.content == "DIRECTORY" })
            }
            else -> null.also { sent.remove(method) }
        }
    }

    private fun json(text: String): JsonElement = if (text.isEmpty()) JsonNull else Json.parseToJsonElement(text)

    private companion object {
        const val CATALOG = """[
            {"name": "fototeca", "title": "Fototeca", "description": "Tus fotos, ordenadas y con copia desde el móvil.", "train": "stable",
             "categories": ["media"], "installed": false, "recommended": true, "latest_app_version": "3.1", "healthy": true},
            {"name": "jellyfin", "title": "Jellyfin", "description": "Vídeo y música en casa.", "train": "community",
             "categories": ["media"], "installed": true, "recommended": false, "latest_app_version": "10.9.12", "healthy": true},
            {"name": "adguard-home", "title": "AdGuard Home", "description": "Bloquea la publicidad en toda la red.", "train": "community",
             "categories": ["networking"], "installed": false, "recommended": false, "latest_app_version": "0.107", "healthy": true},
            {"name": "futuro", "title": "Futuro", "description": "Pide un TrueNAS más nuevo.", "train": "stable",
             "categories": ["productivity"], "installed": false, "recommended": false, "latest_app_version": "9", "healthy": true}]"""

        const val CONFIGURED = """{"TZ": "Europe/Madrid", "web": {"port": 8096, "password": "secreta-1", "hosts": ["nas.local"]},
            "storage": {"library": {"type": "host_path", "host_path_config": {"path": "/mnt/tank/media"}}, "extra": []}, "release": "estable"}"""

        const val QUESTIONS = """{"groups": [{"name": "Configuración", "description": ""}, {"name": "Almacenamiento", "description": ""}],
          "questions": [
            {"variable": "TZ", "label": "Zona horaria", "group": "Configuración", "schema": {"type": "string", "default": "Etc/UTC", "required": true,
              "enum": [{"value": "Etc/UTC", "description": "Etc/UTC"}, {"value": "Europe/Madrid", "description": "Europe/Madrid"}]}},
            {"variable": "web", "label": "", "group": "Configuración", "schema": {"type": "dict", "attrs": [
              {"variable": "port", "label": "Puerto web", "schema": {"type": "int", "default": 30080, "min": 1, "max": 65535, "required": true}},
              {"variable": "password", "label": "Contraseña", "description": "La del administrador. </br> Al menos 8 caracteres.",
               "schema": {"type": "string", "required": true, "private": true, "min_length": 8}},
              {"variable": "hosts", "label": "Nombres permitidos", "schema": {"type": "list", "default": [], "items": [
                {"variable": "host", "label": "Nombre", "schema": {"type": "string", "required": true}}]}}]}},
            {"variable": "storage", "label": "", "group": "Almacenamiento", "schema": {"type": "dict", "attrs": [
              {"variable": "library", "label": "Biblioteca", "schema": {"type": "dict", "attrs": [
                {"variable": "type", "label": "Tipo", "schema": {"type": "string", "required": true, "default": "ix_volume", "enum": [
                  {"value": "host_path", "description": "Carpeta del NAS"}, {"value": "ix_volume", "description": "Espacio propio de la app"}]}},
                {"variable": "ix_volume_config", "label": "Espacio propio", "schema": {"type": "dict", "show_if": [["type", "=", "ix_volume"]], "attrs": [
                  {"variable": "dataset_name", "label": "Nombre", "schema": {"type": "string", "required": true, "hidden": true, "default": "library"}}]}},
                {"variable": "host_path_config", "label": "Carpeta del NAS", "schema": {"type": "dict", "show_if": [["type", "=", "host_path"]], "attrs": [
                  {"variable": "path", "label": "Carpeta", "schema": {"type": "hostpath", "required": true}}]}}]}},
              {"variable": "extra", "label": "Otras carpetas", "schema": {"type": "list", "default": [], "items": [
                {"variable": "entry", "label": "Carpeta", "schema": {"type": "dict", "attrs": [
                  {"variable": "read_only", "label": "Solo lectura", "schema": {"type": "boolean", "default": false}},
                  {"variable": "path", "label": "Carpeta", "schema": {"type": "hostpath", "required": true}}]}}]}}]}},
            {"variable": "release", "label": "Edición", "group": "Configuración", "schema": {"type": "string", "hidden": true, "default": "estable"}}]}"""
    }
}
