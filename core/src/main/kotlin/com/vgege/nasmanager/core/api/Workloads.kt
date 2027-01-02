package com.vgege.nasmanager.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class NasApp(
    val name: String,
    val state: String = "",
    @SerialName("upgrade_available") val upgradeAvailable: Boolean = false,
    @SerialName("custom_app") val custom: Boolean = false,
    @SerialName("human_version") val version: String = "",
    /** That of TrueNAS, which is the one it asks for. */
    @SerialName("version") val packaged: String = "",
    val metadata: JsonObject = JsonObject(emptyMap()),
    val portals: Map<String, String> = emptyMap(),
    @SerialName("active_workloads") val workloads: AppWorkloads = AppWorkloads(),
) {
    val title get() = (metadata["title"] as? JsonPrimitive)?.contentOrNull?.takeIf { !custom } ?: name
    val stopped get() = state == "STOPPED"
    val changing get() = state == "DEPLOYING" || state == "STOPPING"

    /** One of its containers has ended with an error, which nobody asked for. */
    val crashed get() = state == "CRASHED"

    /** Where its picture is, outside of the NAS. All the custom ones have the same. */
    val icon get() = (metadata["icon"] as? JsonPrimitive)?.contentOrNull?.takeIf { !custom && it.startsWith("https://") }
    val containers get() = workloads.containers
    val running get() = containers.filter { it.state == "running" }
}

@Serializable
data class AppWorkloads(@SerialName("container_details") val containers: List<AppContainer> = emptyList())

@Serializable
data class AppContainer(
    val id: String,
    @SerialName("service_name") val service: String = "",
    val image: String = "",
    val state: String = "",
)

/** What the containers of an app are made from, downloaded to the NAS. */
@Serializable
data class DockerImage(
    val id: String,
    @SerialName("repo_tags") val tags: List<String> = emptyList(),
    @SerialName("repo_digests") val digests: List<String> = emptyList(),
    val size: Long = 0,
) {
    private val names get() = tags.filter { !it.startsWith(NONE) }.ifEmpty { digests.filter { !it.startsWith(NONE) } }

    /** Null when it was replaced by a newer one of the same name. */
    val name get() = names.firstOrNull()?.substringBefore("@sha256:")

    /** Whether it is what a container says to be made from. */
    fun isFor(image: String) = image == id || (tags + digests).any { complete(it) == complete(image) }
}

private const val NONE = "<none>"

/** Docker leaves out what is the usual. */
private fun complete(image: String): String {
    val short = image.removePrefix("docker.io/").removePrefix("library/")
    return if ('@' in short || ':' in short.substringAfterLast('/')) short else "$short:latest"
}

@Serializable
data class UpgradeSummary(
    @SerialName("upgrade_human_version") val version: String = "",
    val changelog: String? = null,
)

/** A virtual machine or a Linux container, whichever of the three systems TrueNAS has had runs it. */
data class Machine(
    val kind: Kind,
    val id: String,
    val name: String,
    val state: String,
    val description: String = "",
    val isVm: Boolean = false,
    val cpus: String? = null,
    val memory: Long? = null,
    val autostart: Boolean = false,
    /** Whether it has a screen to look at, which the NAS shows as a web page. */
    val display: Boolean = false,
) {
    enum class Kind { VM, INCUS, CONTAINER }

    val running get() = state == "RUNNING"
    val suspended get() = state == "SUSPENDED"
    val stopped get() = state == "STOPPED"

    /** Incus identifies by name, the others by number. */
    internal val key: JsonElement get() = if (kind == Kind.INCUS) JsonPrimitive(id) else JsonPrimitive(id.toLong())
}

@Serializable
internal data class MachineStatus(val state: String = "UNKNOWN")

@Serializable
internal data class VmEntry(
    val id: Long,
    val name: String,
    val description: String = "",
    val vcpus: Int = 1,
    val cores: Int = 1,
    val threads: Int = 1,
    /** In MiB. */
    val memory: Long = 0,
    val autostart: Boolean = false,
    @SerialName("display_available") val display: Boolean = false,
    val status: MachineStatus = MachineStatus(),
) {
    fun toMachine() = Machine(
        Machine.Kind.VM, id.toString(), name, status.state, description, isVm = true,
        cpus = (vcpus * cores * threads).toString(), memory = memory * 1024 * 1024, autostart = autostart, display = display,
    )
}

@Serializable
internal data class IncusEntry(
    val id: String,
    val name: String,
    val type: String = "CONTAINER",
    val status: String = "UNKNOWN",
    val cpu: String? = null,
    /** In bytes. */
    val memory: Long? = null,
    val autostart: Boolean = false,
) {
    fun toMachine() = Machine(
        Machine.Kind.INCUS, id, name, status, isVm = type == "VM", cpus = cpu, memory = memory, autostart = autostart,
    )
}

@Serializable
internal data class ContainerEntry(
    val id: Long,
    val name: String,
    val description: String = "",
    /** In MiB, or null without a limit. */
    val memory: Long? = null,
    val cpuset: String? = null,
    val autostart: Boolean = false,
    val status: MachineStatus = MachineStatus(),
) {
    fun toMachine() = Machine(
        Machine.Kind.CONTAINER, id.toString(), name, status.state, description, memory = memory?.let { it * 1024 * 1024 }, autostart = autostart,
    )
}

@Serializable
data class NasService(val id: Int, val service: String, val enable: Boolean = false, val state: String = "") {
    val running get() = state == "RUNNING"
}

enum class ServiceAction { START, STOP, RESTART }

/**
 * @param path where its files are, or null when they are out of reach: zvols, and what is locked or not mounted.
 * @param quota the most it can take up, in bytes, with all it has inside.
 * @param compression as TrueNAS calls it, such as `LZ4`.
 */
/**
 * What an app is using.
 *
 * @param cpu percentage of all that the NAS has.
 * @param received bytes per second, as the rest but the memory.
 * @param read null until there is something to compare with.
 */
data class AppStats(val cpu: Double, val memory: Long, val received: Long, val sent: Long, val read: Long?, val written: Long?)

@Serializable
internal data class AppStatsEntry(
    @SerialName("app_name") val name: String,
    @SerialName("cpu_usage") val cpu: Double = 0.0,
    val memory: Long = 0,
    val networks: List<Network> = emptyList(),
    val blkio: Disk = Disk(),
) {
    @Serializable
    data class Network(@SerialName("rx_bytes") val received: Long = 0, @SerialName("tx_bytes") val sent: Long = 0)

    /** Since its containers started, unlike the rest. */
    @Serializable
    data class Disk(val read: Long = 0, val write: Long = 0)

    /** @param before what it was [seconds] ago. */
    fun toStats(before: AppStatsEntry?, seconds: Double): AppStats {
        // They start again from zero along with the containers.
        fun rate(now: Long, then: Long?) = if (then == null) null else if (now < then) 0 else ((now - then) / seconds).toLong()
        return AppStats(
            cpu, memory, networks.sumOf { it.received }.coerceAtLeast(0), networks.sumOf { it.sent }.coerceAtLeast(0),
            rate(blkio.read, before?.blkio?.read), rate(blkio.write, before?.blkio?.write),
        )
    }
}

data class Dataset(
    val id: String,
    val isVolume: Boolean,
    val used: Long?,
    val available: Long?,
    val path: String? = null,
    val quota: Long? = null,
    val compression: String? = null,
    val compressionInherited: Boolean = false,
    /** What opens it, such as `PASSPHRASE` or `HEX`, or null when it is not encrypted. */
    val keyFormat: String? = null,
    val locked: Boolean = false,
    /** Whether it has a key of its own, instead of that of the one it is in. */
    val ownKey: Boolean = false,
    /** Of what it uses, its own files, its snapshots and the datasets inside it. */
    val byFiles: Long? = null,
    val bySnapshots: Long? = null,
    val byInside: Long? = null,
) {
    /** The pool itself. */
    val isRoot get() = '/' !in id
    val name get() = id.substringAfterLast('/')
    val depth get() = id.count { it == '/' }
}

/** @param created epoch milliseconds, 0 when unknown. */
data class Snapshot(
    val id: String,
    val transaction: Long,
    val created: Long,
    val used: Long?,
    val referenced: Long?,
) {
    val dataset get() = id.substringBefore('@')
    val name get() = id.substringAfter('@')
}

@Serializable
data class Job(
    /** 0 for the last run of a backup before the NAS was restarted: TrueNAS keeps how it ended, but not its id. */
    val id: Long = 0,
    val method: String = "",
    val description: String? = null,
    val state: String = "",
    val progress: JobProgress = JobProgress(),
    val error: String? = null,
    val abortable: Boolean = false,
    val transient: Boolean = false,
    @Serializable(NasDateSerializer::class) @SerialName("time_started") val started: Long = 0,
    @Serializable(NasDateSerializer::class) @SerialName("time_finished") val finished: Long = 0,
) {
    val active get() = state == "RUNNING" || state == "WAITING"
}

@Serializable
data class JobProgress(val percent: Double? = null, val description: String? = null)
