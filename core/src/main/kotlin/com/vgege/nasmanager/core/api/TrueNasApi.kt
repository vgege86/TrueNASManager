package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.form.appQuestions
import com.vgege.nasmanager.core.rpc.CollectionEvent
import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class LoginException(val reason: Reason) : Exception("Login failed: $reason") {
    enum class Reason { BAD_CREDENTIALS, EXPIRED, UNSUPPORTED }
}

class ReadOnlyException : Exception("Read-only mode is on")

/** A job that ended badly. */
class JobException(message: String) : Exception(message)

/** @param version that the catalog has, which needs another TrueNAS, or null if it has none. */
class NotInstallableException(val title: String, val version: String?) : Exception("$title ${version ?: "has no version"}")

/** @param failures why, by what it was for. */
class SomeFailedException(val method: String, val done: Int, val failures: Map<String, String>) : Exception(failures.toString())

/** It was there a moment ago. */
class NotInstalledException(val name: String) : Exception(name)

/** The connection dropped while waiting for a job, which goes on in the server. */
class JobDetachedException(cause: Throwable) : IOException(cause)

/** Something inside a folder of the NAS. */
data class PathEntry(val name: String, val folder: Boolean = true)

/** Typed access to the methods the app uses. Anything that changes the NAS goes through [change]. */
class TrueNasApi(internal val rpc: RpcClient, internal val readOnly: Boolean) {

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

    /** Those no pool is using, with whether they have something. */
    suspend fun freeDisks(): List<FreeDisk> {
        val options = buildJsonObject {
            put("join_partitions", true)
            put("type", "BOTH")
        }
        val answer = rpc.call("disk.details", options, timeoutMillis = SLOW) as JsonObject
        val disks = answer.values.flatMap { NasJson.decodeFromJsonElement<List<FreeDisk>>(it) }
        // One whose place a spare took is still in its pool, though the server does not count it as used.
        val taken = NasJson.decodeFromJsonElement<List<Pool>>(rpc.call("pool.query")).flatMap { it.topology?.disks.orEmpty() }.toSet()
        return disks.filter { it.pool == null && it.name !in taken }.sortedBy { it.name }
    }

    /** Ends when the new one is in its place. Copying the data goes on afterwards, as the scan of the pool. */
    suspend fun replaceDisk(pool: Pool, old: Vdev, new: FreeDisk, progress: (Job) -> Unit = {}) {
        val options = buildJsonObject {
            put("label", old.guid)
            put("disk", new.identifier)
            put("force", new.hasData)
        }
        job("pool.replace", JsonPrimitive(pool.id), options, progress = progress)
    }

    suspend fun offlineDisk(pool: Pool, disk: Vdev) = change("pool.offline", JsonPrimitive(pool.id), buildJsonObject { put("label", disk.guid) })

    suspend fun onlineDisk(pool: Pool, disk: Vdev) = change("pool.online", JsonPrimitive(pool.id), buildJsonObject { put("label", disk.guid) })

    /** Both are jobs: the server answers with a job number at once and then goes down. */
    suspend fun reboot(reason: String) = change("system.reboot", JsonPrimitive(reason))

    suspend fun shutdown(reason: String) = change("system.shutdown", JsonPrimitive(reason))

    suspend fun apps(): List<NasApp> =
        NasJson.decodeFromJsonElement<List<NasApp>>(rpc.call("app.query", timeoutMillis = SLOW)).sortedBy { it.name }

    suspend fun startApp(name: String) = job("app.start", JsonPrimitive(name))

    suspend fun stopApp(name: String) = job("app.stop", JsonPrimitive(name))

    suspend fun restartApp(name: String) {
        stopApp(name)
        startApp(name)
    }

    suspend fun redeployApp(name: String) = job("app.redeploy", JsonPrimitive(name))

    /** The apps that can be installed, without the long descriptions. */
    suspend fun catalog(): List<CatalogApp> = NasJson.decodeFromJsonElement<List<CatalogApp>>(
        rpc.call("app.available", JsonArray(emptyList()), select(CATALOG_FIELDS), timeoutMillis = SLOW),
    ).sortedBy { it.title.lowercase() }

    private suspend fun catalogEntry(app: CatalogApp) = rpc.call(
        "catalog.get_app_details", JsonPrimitive(app.name), buildJsonObject { put("train", app.train) }, timeoutMillis = SLOW,
    ).jsonObject

    suspend fun catalogDetails(app: CatalogApp): CatalogDetails = catalogDetails(catalogEntry(app))

    /** What has to be filled in to install the latest version of an app. */
    suspend fun appForm(app: CatalogApp): AppForm {
        val details = catalogEntry(app)
        val versions = details.child("versions").orEmpty().mapNotNull { (key, value) -> (value as? JsonObject)?.let { key to it } }
        // The latest one may need a newer TrueNAS than this.
        val (version, chosen) = versions.firstOrNull { (key, _) -> key == details.text("latest_version") } ?: versions.firstOrNull()
            ?: throw NotInstallableException(app.title, null)
        if ((chosen["supported"] as? JsonPrimitive)?.booleanOrNull == false) {
            throw NotInstallableException(app.title, version)
        }
        return AppForm(version, chosen.text("human_version") ?: version, appQuestions(chosen.child("schema") ?: JsonObject(emptyMap())))
    }

    suspend fun installApp(app: CatalogApp, name: String, version: String, values: JsonObject, progress: (Job) -> Unit) {
        job(
            "app.create",
            buildJsonObject {
                put("app_name", name)
                put("catalog_app", app.name)
                put("train", app.train)
                put("version", version)
                put("values", values)
            },
            progress = progress,
        )
    }

    /** An app described by a Docker Compose file. */
    suspend fun installCompose(name: String, compose: String, progress: (Job) -> Unit) {
        job(
            "app.create",
            buildJsonObject {
                put("app_name", name)
                put("custom_app", true)
                put("custom_compose_config_string", compose)
            },
            progress = progress,
        )
    }

    /** How an app of the catalog was filled in, and with what. */
    suspend fun installedForm(name: String): Pair<AppForm, JsonObject> {
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("id")
                add("=")
                add(name)
            })
        }
        val options = buildJsonObject { putJsonObject("extra") { put("include_app_schema", true) } }
        val app = (rpc.call("app.query", filters, options, timeoutMillis = SLOW) as JsonArray).firstOrNull() as? JsonObject
            ?: throw NotInstalledException(name)
        val version = app.text("version").orEmpty()
        val schema = app.child("version_details")?.child("schema") ?: JsonObject(emptyMap())
        val values = rpc.call("app.config", JsonPrimitive(name)) as? JsonObject ?: JsonObject(emptyMap())
        return AppForm(version, app.text("human_version") ?: version, appQuestions(schema)) to values
    }

    suspend fun configureApp(name: String, values: JsonObject, progress: (Job) -> Unit) {
        job("app.update", JsonPrimitive(name), buildJsonObject { put("values", values) }, progress = progress)
    }

    /** What a custom app is made of: its Compose file, as TrueNAS keeps it. */
    suspend fun compose(name: String): JsonObject = rpc.call("app.config", JsonPrimitive(name)).jsonObject

    suspend fun setCompose(name: String, compose: JsonElement, progress: (Job) -> Unit) {
        job("app.update", JsonPrimitive(name), buildJsonObject { put("custom_compose_config", compose) }, progress = progress)
    }

    /** @param withData also deletes what the app keeps in the space TrueNAS made for it. Other folders are never touched. */
    suspend fun deleteApp(name: String, withData: Boolean) {
        job(
            "app.delete", JsonPrimitive(name),
            buildJsonObject {
                put("remove_images", true)
                put("remove_ix_volumes", withData)
            },
        )
    }

    /** What is inside a folder, to choose something: only folders, or files too. */
    suspend fun folder(path: String, files: Boolean = false): List<PathEntry> {
        val filters = if (files) JsonArray(emptyList()) else where("type", JsonPrimitive("DIRECTORY"))
        val found = rpc.call("filesystem.listdir", JsonPrimitive(path), filters, select(listOf("name", "type")), timeoutMillis = SLOW) as JsonArray
        return found.mapNotNull { entry ->
            if (entry !is JsonObject) return@mapNotNull null
            val type = entry.text("type")
            if (type == "DIRECTORY" || type == "FILE") entry.text("name")?.let { PathEntry(it, type == "DIRECTORY") } else null
        }.sortedWith(compareBy({ !it.folder }, { it.name.lowercase() }))
    }

    /** Every part of the API, for the advanced mode. */
    suspend fun apiServices(): List<ApiService> = rpc.call("core.get_services", timeoutMillis = SLOW).jsonObject.map { (name, it) ->
        val service = it as JsonObject
        ApiService(
            name,
            when (service.text("type")) {
                "crud" -> ApiService.Kind.LIST
                "config" -> ApiService.Kind.SETTINGS
                else -> ApiService.Kind.OTHER
            },
            service.child("config")?.text("cli_description").orEmpty(),
        )
    }.sortedBy { it.name }

    /** What a part of the API can do, as far as this user is allowed to. */
    suspend fun apiMethods(service: String): List<ApiMethod> =
        rpc.call("core.get_methods", JsonPrimitive(service), timeoutMillis = SLOW).jsonObject
            .mapNotNull { (name, it) -> (it as? JsonObject)?.let { method -> apiMethod(name, method) } }
            .sortedBy { it.name }

    internal suspend fun jobResult(id: JsonElement): JsonElement {
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("id")
                add("=")
                add(id)
            })
        }
        val job = (rpc.call("core.get_jobs", filters, select(listOf("id", "result"))) as? JsonArray)?.firstOrNull() as? JsonObject
        return job?.get("result") ?: JsonNull
    }

    /** The first things of a list, or the settings as its only element. */
    suspend fun contents(method: ApiMethod): List<JsonObject> {
        val answer = if (method.lists) {
            callMethod(method, listOf(JsonArray(emptyList()), buildJsonObject { put("limit", CONTENTS_LIMIT) }))
        } else {
            callMethod(method, emptyList())
        }
        return if (answer is JsonArray) answer.filterIsInstance<JsonObject>() else listOfNotNull(answer as? JsonObject)
    }

    /** Calls any method. In read-only mode, only those known to change nothing. */
    suspend fun callMethod(method: ApiMethod, arguments: List<JsonElement>, progress: (Job) -> Unit = {}): JsonElement = when {
        readOnly && !method.reads -> throw ReadOnlyException()
        method.job -> job(method.name, *arguments.toTypedArray(), progress = progress).let { id ->
            if (id == JsonNull) id else jobResult(id)
        }
        else -> rpc.call(method.name, *arguments.toTypedArray(), timeoutMillis = SLOW)
    }

    suspend fun upgradeSummary(name: String): UpgradeSummary =
        NasJson.decodeFromJsonElement(rpc.call("app.upgrade_summary", JsonPrimitive(name)))

    suspend fun upgradeApp(name: String) = job("app.upgrade", JsonPrimitive(name))

    /** One after another, by the NAS itself, so that it goes on without the phone. One that fails does not stop the rest. */
    suspend fun upgradeApps(names: List<String>) = bulk("app.upgrade", names) { listOf(JsonPrimitive(it)) }

    /** @param items what to do it to, each with the name to tell of it. */
    private suspend fun <T> bulk(method: String, items: List<T>, arguments: (T) -> List<JsonElement>, name: (T) -> String) {
        val id = job("core.bulk", JsonPrimitive(method), JsonArray(items.map { JsonArray(arguments(it)) }))
        // The job itself always ends well.
        val results = jobResult(id) as? JsonArray ?: return
        val failures = items.zip(results).mapNotNull { (item, result) ->
            ((result as? JsonObject)?.get("error") as? JsonPrimitive)?.contentOrNull?.let { name(item) to it }
        }
        if (failures.isNotEmpty()) throw SomeFailedException(method, items.size - failures.size, failures.toMap())
    }

    private suspend fun bulk(method: String, names: List<String>, arguments: (String) -> List<JsonElement>) = bulk(method, names, arguments) { it }

    /** The versions an app can go back to, the latest first. */
    suspend fun rollbackVersions(name: String): List<String> =
        NasJson.decodeFromJsonElement<List<String>>(rpc.call("app.rollback_versions", JsonPrimitive(name))).reversed()

    /** @param withData whether what it keeps in its own storage also goes back to how it was before updating. */
    suspend fun rollbackApp(name: String, version: String, withData: Boolean) = job(
        "app.rollback", JsonPrimitive(name),
        buildJsonObject {
            put("app_version", version)
            put("rollback_snapshot", withData)
        },
    )

    /** The images that no container is made from, the largest first. Those of the apps that are stopped are among them. */
    suspend fun unusedImages(): List<DockerImage> {
        val used = apps().flatMap { it.containers }.map { it.image }
        return NasJson.decodeFromJsonElement<List<DockerImage>>(rpc.call("app.image.query", timeoutMillis = SLOW))
            .filter { image -> used.none(image::isFor) }.sortedByDescending { it.size }
    }

    /** Docker itself refuses to delete one that is in use. */
    suspend fun deleteImages(images: List<DockerImage>) =
        bulk("app.image.delete", images, { listOf(JsonPrimitive(it.id), buildJsonObject { put("force", false) }) }) { it.name ?: it.id.take(19) }

    /** The last lines of a container and then the new ones, until it stops. */
    fun appLogs(app: String, containerId: String): Flow<String> {
        val arguments = buildJsonObject {
            put("app_name", app)
            put("container_id", containerId)
            put("tail_lines", 500)
        }
        return subscription("app.container_log_follow:$arguments")
            .mapNotNull { (it as? JsonObject)?.text("data")?.trimEnd()?.replace(ANSI, "") }
    }

    /** What is told of a [collection], until it ends. */
    private fun subscription(collection: String): Flow<JsonElement> {
        var subscription: JsonElement? = null
        return rpc.events
            .onSubscription { subscription = rpc.call("core.subscribe", JsonPrimitive(collection)) }
            .filter { it.collection == collection }
            .transformWhile { event ->
                val fields = event.fields as? JsonObject
                if (event.type == CollectionEvent.ENDED) {
                    if (fields != null) throw JobException(fields.text("reason") ?: "Unknown error")
                    false
                } else {
                    event.fields?.let { emit(it) }
                    true
                }
            }
            .onCompletion {
                subscription?.let {
                    withContext(NonCancellable) { runCatching { rpc.call("core.unsubscribe", it) } }
                }
            }
    }

    /** What each app is using, by its name, every few seconds until TrueNAS has no more to say. */
    fun appStats(): Flow<Map<String, AppStats>> {
        var before = emptyMap<String, AppStatsEntry>()
        var at = 0L
        return subscription("app.stats:" + buildJsonObject { put("interval", APP_STATS_SECONDS) }).map { fields ->
            val entries = NasJson.decodeFromJsonElement<List<AppStatsEntry>>(fields).associateBy { it.name }
            val now = System.nanoTime()
            // Held up on their way, two may arrive together, but there was still that time between them.
            val seconds = ((now - at) / 1e9).coerceAtLeast(APP_STATS_SECONDS.toDouble())
            entries.mapValues { (name, entry) -> entry.toStats(before[name], seconds) }.also {
                before = entries
                at = now
            }
        }
    }

    suspend fun virtualMachines(): List<Machine> =
        NasJson.decodeFromJsonElement<List<VmEntry>>(rpc.call("vm.query", timeoutMillis = SLOW))
            .map(VmEntry::toMachine).sortedBy { it.name }

    /** Linux containers: `container` since TrueNAS 26, Incus instances before. */
    suspend fun containers(): List<Machine> = newOrOld(
        "container.query",
        { NasJson.decodeFromJsonElement<List<ContainerEntry>>(rpc.call(it)).map(ContainerEntry::toMachine) },
        { NasJson.decodeFromJsonElement<List<IncusEntry>>(rpc.call("virt.instance.query")).map(IncusEntry::toMachine) },
    ).sortedBy { it.name }

    suspend fun startMachine(machine: Machine) = when (machine.kind) {
        Machine.Kind.VM -> change("vm.start", machine.key)
        Machine.Kind.INCUS -> job("virt.instance.start", machine.key)
        Machine.Kind.CONTAINER -> change("container.start", machine.key)
    }

    /** @param force cuts the power instead of asking the guest to shut down. */
    suspend fun stopMachine(machine: Machine, force: Boolean = false) = when (machine.kind) {
        Machine.Kind.VM -> if (force) change("vm.poweroff", machine.key) else job("vm.stop", machine.key)
        Machine.Kind.INCUS -> job("virt.instance.stop", machine.key, incusStop(force))
        Machine.Kind.CONTAINER -> job("container.stop", machine.key, buildJsonObject { put("force", force) })
    }

    suspend fun restartMachine(machine: Machine) = when (machine.kind) {
        Machine.Kind.VM -> job("vm.restart", machine.key)
        Machine.Kind.INCUS -> job("virt.instance.restart", machine.key, incusStop(force = false))
        Machine.Kind.CONTAINER -> {
            stopMachine(machine)
            startMachine(machine)
        }
    }

    /** Only virtual machines can be paused. */
    suspend fun suspendMachine(machine: Machine) = change("vm.suspend", machine.key)

    suspend fun resumeMachine(machine: Machine) = change("vm.resume", machine.key)

    private fun incusStop(force: Boolean) = buildJsonObject {
        put("force", force)
        put("timeout", if (force) -1 else 90)
    }

    suspend fun services(): List<NasService> =
        NasJson.decodeFromJsonElement<List<NasService>>(rpc.call("service.query")).sortedBy { it.service }

    suspend fun controlService(service: String, action: ServiceAction) {
        // Otherwise a service that does not start is reported as a success.
        val options = buildJsonObject { put("silent", false) }
        newOrOld(
            "service.control",
            { job(it, JsonPrimitive(action.name), JsonPrimitive(service), options) },
            { change("service.${action.name.lowercase()}", JsonPrimitive(service), options) },
        )
    }

    suspend fun setServiceAutostart(service: NasService, enable: Boolean) =
        change("service.update", JsonPrimitive(service.id), buildJsonObject { put("enable", enable) })

    /** Every dataset and zvol, parents before children. */
    suspend fun datasets(): List<Dataset> {
        val options = buildJsonObject {
            putJsonObject("extra") {
                put("flat", false)
                put("retrieve_user_props", false)
                putJsonArray("properties") {
                    add("used")
                    add("available")
                    add("mountpoint")
                    add("quota")
                    add("compression")
                    add("encryption")
                    add("keystatus")
                    add("keyformat")
                    add("encryptionroot")
                    add("usedbydataset")
                    add("usedbysnapshots")
                    add("usedbychildren")
                }
            }
        }
        val answer = rpc.call("pool.dataset.query", JsonArray(emptyList()), options, timeoutMillis = SLOW) as JsonArray
        val found = mutableListOf<Dataset>()
        fun visit(element: JsonElement) {
            val dataset = element as? JsonObject ?: return
            found += Dataset(
                id = dataset.text("id") ?: return,
                isVolume = dataset.text("type") == "VOLUME",
                used = dataset.parsedLong("used"),
                available = dataset.parsedLong("available"),
                path = dataset.text("mountpoint")?.takeIf { it.startsWith("/mnt/") && dataset.text("locked") != "true" },
                quota = dataset.parsedLong("quota")?.takeIf { it > 0 },
                compression = dataset.child("compression")?.text("value")?.uppercase(),
                compressionInherited = dataset.child("compression")?.text("source") !in listOf(null, "LOCAL"),
                keyFormat = dataset.child("key_format")?.text("value")?.uppercase()?.takeIf { dataset.text("encrypted") == "true" },
                locked = dataset.text("locked") == "true",
                ownKey = dataset.text("encryption_root") == dataset.text("id"),
                byFiles = dataset.parsedLong("usedbydataset"),
                bySnapshots = dataset.parsedLong("usedbysnapshots"),
                byInside = dataset.parsedLong("usedbychildren"),
            )
            (dataset["children"] as? JsonArray)?.forEach(::visit)
        }
        answer.forEach(::visit)
        return found.sortedBy { it.id }
    }

    /** Newest first. */
    suspend fun snapshots(dataset: String): List<Snapshot> {
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("dataset")
                add("=")
                add(dataset)
            })
        }
        val options = buildJsonObject {
            putJsonObject("extra") {
                putJsonArray("properties") {
                    add("creation")
                    add("used")
                    add("referenced")
                }
            }
        }
        return (snapshotCall("query", filters, options) as JsonArray).filterIsInstance<JsonObject>().mapNotNull {
            val properties = it.child("properties")
            Snapshot(
                id = it.text("id") ?: return@mapNotNull null,
                transaction = it.text("createtxg")?.toLongOrNull() ?: 0,
                created = (properties?.rawLong("creation") ?: 0) * 1000,
                used = properties?.rawLong("used"),
                referenced = properties?.rawLong("referenced"),
            )
        }.sortedByDescending { it.transaction }
    }

    suspend fun createSnapshot(dataset: String, name: String, recursive: Boolean) = snapshotChange(
        "create",
        buildJsonObject {
            put("dataset", dataset)
            put("name", name)
            put("recursive", recursive)
        },
    )

    suspend fun deleteSnapshot(id: String) = snapshotChange("delete", JsonPrimitive(id))

    /** @param destroyNewer ZFS refuses to go back past newer snapshots unless they are destroyed. */
    suspend fun rollbackSnapshot(id: String, destroyNewer: Boolean) =
        snapshotChange("rollback", JsonPrimitive(id), buildJsonObject { put("recursive", destroyNewer) })

    suspend fun cloneSnapshot(id: String, newDataset: String) = snapshotChange(
        "clone",
        buildJsonObject {
            put("snapshot", id)
            put("dataset_dst", newDataset)
        },
    )

    private suspend fun snapshotChange(action: String, vararg params: JsonElement) {
        if (readOnly) throw ReadOnlyException()
        snapshotCall(action, *params)
    }

    /** `pool.snapshot` since 25.10, `zfs.snapshot` in 25.04. */
    private suspend fun snapshotCall(action: String, vararg params: JsonElement): JsonElement = newOrOld(
        "pool.snapshot.$action",
        { rpc.call(it, *params, timeoutMillis = SLOW) },
        { rpc.call("zfs.snapshot.$action", *params, timeoutMillis = SLOW) },
    )

    suspend fun shares(kind: ShareKind): List<Share> =
        NasJson.decodeFromJsonElement<List<ShareEntry>>(rpc.call("${kind.namespace}.query"))
            .map { it.toShare(kind) }.sortedBy { it.name.lowercase() }

    /** Who is using the SMB shares now. It needs a full administrator. */
    suspend fun smbClients(): List<SmbClient> {
        val sessions = (smbStatus("ALL") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        if (sessions.isEmpty()) return emptyList()
        // Each computer has a process of its own in the NAS, which is all that the open files tell.
        val files = mutableMapOf<String, MutableSet<String>>()
        try {
            (smbStatus("LOCKS") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { file ->
                val name = file.text("filename")?.substringAfterLast('/')?.takeIf { it.isNotEmpty() && it != "." } ?: return@forEach
                file.child("opens")?.values?.filterIsInstance<JsonObject>()?.forEach { open ->
                    open.child("server_id")?.text("pid")?.let { files.getOrPut(it, ::mutableSetOf) += name }
                }
            }
        } catch (_: RpcException) {
            // Who there is matters more.
        }
        return sessions.map { session ->
            val shares = (session["share_connections"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { it.text("service") }
            SmbClient(
                id = session.text("session_id").orEmpty(),
                user = session.text("username").orEmpty(),
                address = session.text("remote_machine").orEmpty(),
                // That one is how they talk to each other.
                shares = shares.filter { it != "IPC$" }.distinct().sorted(),
                files = session.child("server_id")?.text("pid")?.let(files::get).orEmpty().sorted(),
            )
        }.sortedBy { it.user.lowercase() }
    }

    /** It is not one of those TrueNAS documents, though its web uses it. It may come to ask for this to be said first. */
    private suspend fun smbStatus(what: String): JsonElement = try {
        rpc.call("smb.status", JsonPrimitive(what), timeoutMillis = SLOW)
    } catch (e: RpcException) {
        if (!e.methodMissing) throw e
        rpc.call("core.set_options", buildJsonObject { put("private_methods", true) })
        rpc.call("smb.status", JsonPrimitive(what), timeoutMillis = SLOW)
    }

    suspend fun setShareEnabled(share: Share, enable: Boolean) =
        change("${share.kind.namespace}.update", JsonPrimitive(share.id), buildJsonObject { put("enabled", enable) })

    /** The files stay. */
    suspend fun deleteShare(share: Share) = change("${share.kind.namespace}.delete", JsonPrimitive(share.id))

    suspend fun createSmbShare(name: String, path: String) = change(
        "sharing.smb.create",
        buildJsonObject {
            put("name", name)
            put("path", path)
        },
    )

    /** @param networks who may connect, as `192.168.1.0/24`; empty means everybody. */
    suspend fun createNfsShare(path: String, networks: List<String>, readOnly: Boolean) = change(
        "sharing.nfs.create",
        buildJsonObject {
            put("path", path)
            put("networks", JsonArray(networks.map(::JsonPrimitive)))
            put("ro", readOnly)
        },
    )

    /** With the permissions that suit how it will be shared. Returns its path. */
    suspend fun createDataset(name: String, sharedAs: ShareKind): String = createDataset(name, DatasetPurpose.valueOf(sharedAs.name))

    /**
     * @param quota in bytes, at least a gibibyte.
     * @param compression null to have that of the dataset it is in.
     */
    suspend fun createDataset(name: String, purpose: DatasetPurpose, quota: Long? = null, compression: String? = null): String {
        if (readOnly) throw ReadOnlyException()
        val created = rpc.call(
            "pool.dataset.create",
            buildJsonObject {
                put("name", name)
                put("share_type", purpose.name)
                if (quota != null) put("quota", quota)
                if (compression != null) put("compression", compression)
            },
            timeoutMillis = SLOW,
        ) as? JsonObject
        return created?.text("mountpoint") ?: "/mnt/$name"
    }

    /**
     * Changes only what is given.
     *
     * @param quota in bytes, 0 to remove it.
     * @param compression what is already written stays as it was.
     */
    suspend fun updateDataset(dataset: Dataset, quota: Long? = null, compression: String? = null) = change(
        "pool.dataset.update",
        JsonPrimitive(dataset.id),
        buildJsonObject {
            if (quota != null) put("quota", quota)
            if (compression != null) put("compression", compression)
        },
    )

    /** The shares, apps and tasks that use a dataset, or anything in it. TrueNAS deletes or stops them when it goes. */
    suspend fun dependents(dataset: Dataset): List<Dependents> =
        (rpc.call("pool.dataset.attachments", JsonPrimitive(dataset.id), timeoutMillis = SLOW) as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>().map { entry ->
                val names = (entry["attachments"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                Dependents(entry.text("type").orEmpty(), names)
            }

    /** With its files, its snapshots and everything inside. */
    suspend fun deleteDataset(dataset: Dataset) {
        if (readOnly) throw ReadOnlyException()
        // Without this, having a snapshot is enough for ZFS to refuse.
        val options = buildJsonObject { put("recursive", true) }
        rpc.call("pool.dataset.delete", JsonPrimitive(dataset.id), options, timeoutMillis = 5 * SLOW)
    }

    /** One for each disk or interface, without those nothing is known of. */
    suspend fun history(kind: GraphKind, period: Period): List<History> {
        val query = buildJsonObject { put("unit", period.name) }
        val answer = rpc.call("reporting.netdata_graph", JsonPrimitive(kind.graph), query, timeoutMillis = SLOW) as? JsonArray
        return answer.orEmpty().mapNotNull { (it as? JsonObject)?.let { graph -> parseHistory(kind, graph) } }.sortedBy { it.of }
    }

    /** The NAS asks the servers of TrueNAS. */
    suspend fun updateStatus(): UpdateStatus = newOrOld("update.status", { updateStatus(it) }, ::oldUpdateStatus)

    private suspend fun updateStatus(method: String): UpdateStatus {
        val answer = rpc.call(method, timeoutMillis = SLOW).jsonObject
        val error = answer.child("error")
        if (error != null) {
            return if (error.text("errname") == "EREBOOTREQUIRED") UpdateStatus.RebootNeeded else UpdateStatus.Unknown(error.text("reason").orEmpty())
        }
        val new = answer.child("status")?.child("new_version") ?: return UpdateStatus.UpToDate
        return UpdateStatus.Available(new.text("version").orEmpty(), new.text("release_notes_url"))
    }

    private suspend fun oldUpdateStatus(): UpdateStatus {
        val answer = rpc.call("update.check_available", timeoutMillis = SLOW).jsonObject
        return when (val status = answer.text("status")) {
            "AVAILABLE" -> UpdateStatus.Available(answer.text("version").orEmpty(), answer.text("release_notes_url"))
            "UNAVAILABLE" -> UpdateStatus.UpToDate
            "REBOOT_REQUIRED" -> UpdateStatus.RebootNeeded
            else -> UpdateStatus.Unknown(status.orEmpty())
        }
    }

    /**
     * Only starts it: how it goes is in [jobs].
     *
     * @param accepted what the last attempt warned of, see [awaitsConsent].
     */
    suspend fun installUpdate(reboot: Boolean, accepted: Boolean) {
        if (readOnly) throw ReadOnlyException()
        val options = buildJsonObject {
            put("reboot", reboot)
            put("resume", accepted)
        }
        // Since 25.10 `update.update` is something else, so it must be tried last.
        newOrOld("update.run", { rpc.call(it, options) }, { rpc.call("update.update", options) })
    }

    /** Local ones. Password hashes, which come by default, are not asked for. */
    suspend fun users(): List<NasUser> =
        NasJson.decodeFromJsonElement<List<NasUser>>(rpc.call("user.query", LOCAL, select(USER_FIELDS), timeoutMillis = SLOW))
            .filter { it.shown }.sortedBy { it.username.lowercase() }

    suspend fun groups(): List<NasGroup> =
        NasJson.decodeFromJsonElement<List<NasGroup>>(rpc.call("group.query", LOCAL, select(GROUP_FIELDS), timeoutMillis = SLOW))
            .sortedBy { it.name.lowercase() }

    /** @param smb whether shared folders will let them in. */
    suspend fun createUser(username: String, fullName: String, password: String, smb: Boolean) = change(
        "user.create",
        buildJsonObject {
            put("username", username)
            put("full_name", fullName)
            put("password", password)
            put("smb", smb)
            put("group_create", true)
        },
    )

    suspend fun setPassword(user: NasUser, password: String) = updateUser(user) {
        put("password", password)
        if (user.passwordDisabled) put("password_disabled", false)
    }

    suspend fun setUserLocked(user: NasUser, locked: Boolean) = updateUser(user) { put("locked", locked) }

    /** Replaces them all, so [groups] must include the ones to keep. */
    suspend fun setUserGroups(user: NasUser, groups: Collection<Long>) =
        updateUser(user) { put("groups", JsonArray(groups.map(::JsonPrimitive))) }

    private suspend fun updateUser(user: NasUser, changes: JsonObjectBuilder.() -> Unit) =
        change("user.update", JsonPrimitive(user.id), buildJsonObject(changes))

    /** Their own group goes too if nobody else is in it. */
    suspend fun deleteUser(user: NasUser) = change("user.delete", JsonPrimitive(user.id))

    suspend fun createGroup(name: String) = change("group.create", buildJsonObject { put("name", name) })

    /** Its members stay. */
    suspend fun deleteGroup(group: NasGroup) = change("group.delete", JsonPrimitive(group.id))

    suspend fun backupTasks(kind: BackupKind): List<BackupTask> {
        val answer = rpc.call("${kind.namespace}.query", JsonArray(emptyList()), select(BACKUP_FIELDS.getValue(kind)), timeoutMillis = SLOW)
        return NasJson.decodeFromJsonElement<List<BackupEntry>>(answer).map { it.toTask(kind) }.sortedBy { it.name.lowercase() }
    }

    /** Only starts it: it may take hours, and its progress is in [backupTasks]. */
    suspend fun runBackup(task: BackupTask) = change("${task.kind.namespace}.${task.kind.run}", JsonPrimitive(task.id))

    suspend fun setBackupEnabled(task: BackupTask, enable: Boolean) =
        change("${task.kind.namespace}.update", JsonPrimitive(task.id), buildJsonObject { put("enabled", enable) })

    suspend fun createSnapshotTask(plan: SnapshotPlan) = change(
        "pool.snapshottask.create",
        buildJsonObject {
            put("dataset", plan.dataset)
            put("recursive", plan.recursive)
            put("lifetime_value", plan.retention.value)
            put("lifetime_unit", plan.retention.unit)
            putJsonObject("schedule") {
                put("minute", plan.schedule.minute)
                put("hour", plan.schedule.hour)
                put("dom", plan.schedule.dom)
                put("month", plan.schedule.month)
                put("dow", plan.schedule.dow)
            }
        },
    )

    /** What it has copied or saved stays. */
    suspend fun deleteBackup(task: BackupTask) = change("${task.kind.namespace}.delete", JsonPrimitive(task.id))

    suspend fun network(): Network {
        val summary = NasJson.decodeFromJsonElement<NetworkSummary>(rpc.call("network.general.summary"))
        return Network(
            interfaces = NasJson.decodeFromJsonElement<List<InterfaceEntry>>(rpc.call("interface.query"))
                .map(InterfaceEntry::toInterface).sortedBy { it.name },
            settings = NasJson.decodeFromJsonElement(rpc.call("network.configuration.config")),
            gateways = summary.gateways,
            nameservers = summary.nameservers,
        )
    }

    /** Those of the cards themselves, to turn the NAS on through them. */
    suspend fun macs(): List<String> =
        NasJson.decodeFromJsonElement<List<InterfaceEntry>>(rpc.call("interface.query")).mapNotNull(InterfaceEntry::cardMac).distinct()

    /**
     * Writes a copy of all the settings of TrueNAS, which its web can restore.
     *
     * @param secrets whether to add the key its passwords are encrypted with. Without it, they have to be typed again
     * after restoring in another disk.
     */
    suspend fun saveConfig(secrets: Boolean, output: OutputStream) {
        val options = buildJsonObject {
            put("secretseed", secrets)
            put("root_authorized_keys", secrets)
        }
        val name = JsonPrimitive(if (secrets) "truenas.tar" else "truenas.db")
        val answer = rpc.call("core.download", JsonPrimitive("config.save"), JsonArray(listOf(options)), name, timeoutMillis = SLOW) as JsonArray
        val path = answer[1].jsonPrimitive.content
        val size = withContext(Dispatchers.IO) { rpc.download(path, output) }
        // TrueNAS 25.04 says nothing else when it fails.
        if (size == 0L) throw IOException("Empty file")
    }

    /** Sends only what differs, so that nothing else is validated or restarted. */
    suspend fun updateNetwork(old: NetworkSettings, new: NetworkSettings) {
        val before = NasJson.encodeToJsonElement(old).jsonObject
        // Defaults are left out when encoding, and here an emptied field is precisely a change.
        val after = NasJson.encodeToJsonElement(new).jsonObject
        val changes = (before.keys + after.keys).associateWith { after[it] ?: JsonPrimitive("") }.filter { (key, value) -> value != before[key] }
        if (changes.isNotEmpty()) change("network.configuration.update", JsonObject(changes))
    }

    private fun select(fields: List<String>) = buildJsonObject { put("select", JsonArray(fields.map(::JsonPrimitive))) }

    /** Latest first. Arguments and results are not asked for: they may hold passwords. */
    suspend fun jobs(): List<Job> = queryJobs(
        JsonArray(emptyList()),
        buildJsonObject {
            putJsonArray("order_by") { add("-id") }
            put("limit", 50)
        },
    )

    suspend fun abortJob(id: Long) = change("core.job_abort", JsonPrimitive(id))

    private suspend fun queryJobs(filters: JsonArray, options: JsonObject): List<Job> {
        return NasJson.decodeFromJsonElement(rpc.call("core.get_jobs", filters, JsonObject(options + select(JOB_FIELDS))))
    }

    /** Starts a job and waits until it ends. Gives its id, or null if there was none. */
    internal suspend fun job(method: String, vararg params: JsonElement, progress: (Job) -> Unit = {}): JsonElement {
        if (readOnly) throw ReadOnlyException()
        val id = rpc.call(method, *params) as? JsonPrimitive ?: return JsonNull
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("id")
                add("=")
                add(id)
            })
        }
        try {
            while (true) {
                val job = queryJobs(filters, JsonObject(emptyMap())).firstOrNull() ?: return JsonNull
                if (!job.active) {
                    if (job.state != "SUCCESS") throw JobException(job.error ?: job.state)
                    return id
                }
                progress(job)
                delay(700)
            }
        } catch (e: IOException) {
            throw JobDetachedException(e)
        }
    }

    /** Methods this server is known not to have. */
    private val missing = ConcurrentHashMap.newKeySet<String>()

    internal suspend fun <T> newOrOld(method: String, new: suspend (String) -> T, old: suspend () -> T): T {
        if (method !in missing) {
            try {
                return new(method)
            } catch (e: RpcException) {
                if (!e.methodMissing) throw e
                missing += method
            }
        }
        return old()
    }

    fun realtime(): Flow<Realtime> = rpc.events
        .onSubscription { rpc.call("core.subscribe", JsonPrimitive(REALTIME)) }
        .filter { it.collection.substringBefore(':') == REALTIME }
        .mapNotNull { (it.fields as? JsonObject)?.let(::parseRealtime) }

    /** Emits whenever the list of alerts may have changed. */
    fun alertChanges(): Flow<Unit> = rpc.events
        .onSubscription { rpc.call("core.subscribe", JsonPrimitive(ALERTS)) }
        .filter { it.collection == ALERTS }
        .mapNotNull { }

    internal suspend fun change(method: String, vararg params: JsonElement) {
        if (readOnly) throw ReadOnlyException()
        rpc.call(method, *params)
    }

    companion object {
        /** More than this would take too long to go through by hand. */
        const val CONTENTS_LIMIT = 200

        private const val REALTIME = "reporting.realtime"
        private const val ALERTS = "alert.list"
        internal const val SLOW = 120_000L
        private const val APP_STATS_SECONDS = 5
        private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        private val CATALOG_FIELDS = listOf(
            "name", "title", "description", "train", "categories", "installed", "recommended", "home", "latest_app_version", "healthy", "icon_url",
        )
        private val JOB_FIELDS = listOf(
            "id", "method", "description", "state", "progress", "error", "abortable", "transient",
            "time_started", "time_finished",
        )
        private val LOCAL = buildJsonArray {
            add(buildJsonArray {
                add("local")
                add("=")
                add(true)
            })
        }
        private val USER_FIELDS = listOf(
            "id", "uid", "username", "full_name", "builtin", "immutable", "smb", "locked", "password_disabled", "groups", "roles",
        )
        private val GROUP_FIELDS = listOf("id", "gid", "name", "builtin", "users", "roles")

        /** Just what is shown: the rest includes passwords and keys of the cloud. */
        private val BACKUP_FIELDS = run {
            val cloud = listOf(
                "id", "enabled", "schedule", "job", "description", "path", "credentials.name", "attributes.bucket", "attributes.folder",
            )
            mapOf(
                BackupKind.SNAPSHOT to listOf("id", "enabled", "schedule", "state", "dataset", "lifetime_value", "lifetime_unit"),
                BackupKind.REPLICATION to
                    listOf("id", "enabled", "schedule", "state", "job", "name", "auto", "source_datasets", "target_dataset"),
                BackupKind.CLOUD_SYNC to cloud + listOf("direction", "transfer_mode"),
                BackupKind.CLOUD_BACKUP to cloud,
                BackupKind.RSYNC to listOf(
                    "id", "enabled", "schedule", "job", "desc", "path", "direction", "remotehost", "remotemodule", "remotepath",
                ),
            )
        }
    }
}

/** The filter for what has a value. */
internal fun where(name: String, value: JsonElement) = buildJsonArray {
    add(buildJsonArray {
        add(name)
        add("=")
        add(value)
    })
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

internal fun JsonObject.child(key: String) = this[key] as? JsonObject
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.rawLong(key: String) = child(key)?.text("rawvalue")?.toLongOrNull()
private fun JsonObject.parsedLong(key: String) = child(key)?.number("parsed")?.toLong()
