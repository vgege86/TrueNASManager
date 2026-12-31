package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.CollectionEvent
import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class LoginException(val reason: Reason) : Exception("Login failed: $reason") {
    enum class Reason { BAD_CREDENTIALS, EXPIRED, UNSUPPORTED }
}

class ReadOnlyException : Exception("Read-only mode is on")

/** A job that ended badly. */
class JobException(message: String) : Exception(message)

/** The connection dropped while waiting for a job, which goes on in the server. */
class JobDetachedException(cause: Throwable) : IOException(cause)

/** Typed access to the methods the app uses. Anything that changes the NAS goes through [change]. */
class TrueNasApi(private val rpc: RpcClient, private val readOnly: Boolean) {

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

    suspend fun upgradeSummary(name: String): UpgradeSummary =
        NasJson.decodeFromJsonElement(rpc.call("app.upgrade_summary", JsonPrimitive(name)))

    suspend fun upgradeApp(name: String) = job("app.upgrade", JsonPrimitive(name))

    /** The last lines of a container and then the new ones, until it stops. */
    fun appLogs(app: String, containerId: String): Flow<String> {
        val arguments = buildJsonObject {
            put("app_name", app)
            put("container_id", containerId)
            put("tail_lines", 500)
        }
        val collection = "app.container_log_follow:$arguments"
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
                    fields?.text("data")?.let { emit(it.trimEnd().replace(ANSI, "")) }
                    true
                }
            }
            .onCompletion {
                subscription?.let {
                    withContext(NonCancellable) { runCatching { rpc.call("core.unsubscribe", it) } }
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
    suspend fun createDataset(name: String, sharedAs: ShareKind): String {
        if (readOnly) throw ReadOnlyException()
        val created = rpc.call(
            "pool.dataset.create",
            buildJsonObject {
                put("name", name)
                put("share_type", sharedAs.name)
            },
            timeoutMillis = SLOW,
        ) as? JsonObject
        return created?.text("mountpoint") ?: "/mnt/$name"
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

    /** Starts a job and waits until it ends. */
    private suspend fun job(method: String, vararg params: JsonElement) {
        if (readOnly) throw ReadOnlyException()
        val id = rpc.call(method, *params) as? JsonPrimitive ?: return
        val filters = buildJsonArray {
            add(buildJsonArray {
                add("id")
                add("=")
                add(id)
            })
        }
        try {
            while (true) {
                val job = queryJobs(filters, JsonObject(emptyMap())).firstOrNull() ?: return
                if (!job.active) {
                    if (job.state != "SUCCESS") throw JobException(job.error ?: job.state)
                    return
                }
                delay(700)
            }
        } catch (e: IOException) {
            throw JobDetachedException(e)
        }
    }

    /** Methods this server is known not to have. */
    private val missing = ConcurrentHashMap.newKeySet<String>()

    private suspend fun <T> newOrOld(method: String, new: suspend (String) -> T, old: suspend () -> T): T {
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

    private suspend fun change(method: String, vararg params: JsonElement) {
        if (readOnly) throw ReadOnlyException()
        rpc.call(method, *params)
    }

    private companion object {
        const val REALTIME = "reporting.realtime"
        const val ALERTS = "alert.list"
        const val SLOW = 120_000L
        val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        val JOB_FIELDS = listOf(
            "id", "method", "description", "state", "progress", "error", "abortable", "transient",
            "time_started", "time_finished",
        )
        val LOCAL = buildJsonArray {
            add(buildJsonArray {
                add("local")
                add("=")
                add(true)
            })
        }
        val USER_FIELDS = listOf(
            "id", "uid", "username", "full_name", "builtin", "immutable", "smb", "locked", "password_disabled", "groups", "roles",
        )
        val GROUP_FIELDS = listOf("id", "gid", "name", "builtin", "users", "roles")

        /** Just what is shown: the rest includes passwords and keys of the cloud. */
        val BACKUP_FIELDS = run {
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

private fun JsonObject.child(key: String) = this[key] as? JsonObject
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.rawLong(key: String) = child(key)?.text("rawvalue")?.toLongOrNull()
private fun JsonObject.parsedLong(key: String) = child(key)?.number("parsed")?.toLong()
