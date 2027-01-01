package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.RpcException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// Creating, changing and deleting virtual machines and Linux containers

/** It was created, but not started. */
class NotStartedException(cause: Exception) : Exception(cause)

/** What can be connected to a machine. Not every kind of machine takes all of them. */
sealed interface NewDevice {
    /** @param volume the full name of the one to be made, such as `tank/vm/debian-disk`. */
    class NewDisk(val volume: String, val bytes: Long, val virtio: Boolean) : NewDevice

    /** @param path such as `/dev/zvol/tank/disk`. */
    class Disk(val path: String, val virtio: Boolean) : NewDevice
    class Cd(val path: String) : NewDevice
    class Network(val attach: String, val virtio: Boolean = true, val bridge: Boolean = true) : NewDevice

    /** @param address the one of the NAS it listens at. */
    class Display(val password: String, val address: String) : NewDevice

    /** A folder of the NAS seen from inside a container. */
    class Folder(val source: String, val target: String) : NewDevice
}

/** @param removable false for what comes from the configuration all of them share. */
data class MachineDevice(val id: String, val type: String, val values: JsonObject, val removable: Boolean = true) {
    fun text(name: String) = (values[name] as? JsonPrimitive)?.contentOrNull

    /** The disk made in ZFS for it, if that is what it is. */
    val volume get() = text("path")?.takeIf { type == "DISK" && it.startsWith(ZVOL) }?.removePrefix(ZVOL)?.replace('+', ' ')

    companion object {
        const val ZVOL = "/dev/zvol/"
    }
}

/**
 * What there is to choose from.
 *
 * @param disks volumes not in use by any machine, by their path.
 * @param bridges,interfaces to connect to. From an interface the machine reaches the network, but not the NAS itself.
 * @param firmware to start with secure boot, or null if this TrueNAS has none.
 */
class MachineChoices(
    val disks: Map<String, String> = emptyMap(),
    val bridges: List<String> = emptyList(),
    val interfaces: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
    val firmware: String? = null,
)

class ContainerImage(val id: String, val label: String, val version: String? = null)

/**
 * @param pool the one in use, or null if it has to be chosen.
 * @param incus the system of TrueNAS 25, where the network comes with the container.
 */
class ContainerChoices(val images: List<ContainerImage>, val pools: List<String>, val pool: String?, val networks: MachineChoices, val incus: Boolean)

private val Machine.Kind.namespace get() = if (this == Machine.Kind.VM) "vm" else "container"

/** What is not there, or may not be seen, does not prevent the rest. */
private suspend fun <T> TrueNasApi.optional(ask: suspend TrueNasApi.() -> T): T? = try {
    ask()
} catch (_: RpcException) {
    null
}

private fun JsonElement?.names() = (this as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

suspend fun TrueNasApi.machineChoices(kind: Machine.Kind): MachineChoices {
    if (kind == Machine.Kind.INCUS) {
        fun names(answer: JsonElement?) = (answer as? JsonObject)?.keys.orEmpty().toList()
        return MachineChoices(
            bridges = names(optional { rpc.call("virt.device.nic_choices", JsonPrimitive("BRIDGED")) }),
            interfaces = names(optional { rpc.call("virt.device.nic_choices", JsonPrimitive("MACVLAN")) }),
        )
    }
    val networks = (optional { rpc.call("${kind.namespace}.device.nic_attach_choices") } as? JsonObject).orEmpty()
    // TrueNAS 25 gives them all together, by their name.
    val grouped = networks.values.any { it is JsonArray }
    val bridges = if (grouped) networks["BRIDGE"].names() else networks.keys.filter(BRIDGE::containsMatchIn)
    val interfaces = if (grouped) networks["MACVLAN"].names() else networks.keys - bridges.toSet()
    if (kind == Machine.Kind.CONTAINER) return MachineChoices(bridges = bridges, interfaces = interfaces.toList())
    val disks = (optional { rpc.call("vm.device.disk_choices") } as? JsonObject).orEmpty().mapValues { (path, name) -> (name as? JsonPrimitive)?.contentOrNull ?: path }
    val used = (optional { rpc.call("vm.device.query") } as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.child("attributes")?.text("path") }.toSet()
    return MachineChoices(
        disks = disks.filterKeys { it !in used },
        bridges = bridges,
        interfaces = interfaces.toList(),
        addresses = (optional { rpc.call("vm.device.bind_choices") } as? JsonObject)?.keys.orEmpty().toList(),
        firmware = (optional { rpc.call("vm.bootloader_ovmf_choices") } as? JsonObject)?.keys.orEmpty().filter { "secboot" in it.lowercase() }
            .let { all -> all.find { it == "OVMF_CODE_4M.secboot.fd" } ?: all.firstOrNull() },
    )
}

suspend fun TrueNasApi.containerChoices(): ContainerChoices = newOrOld(
    "container.image.query_registry",
    { method ->
        // Asked for on the internet by the NAS.
        val images = (rpc.call(method, timeoutMillis = TrueNasApi.SLOW) as JsonArray).filterIsInstance<JsonObject>().mapNotNull { image ->
            val name = image.text("name") ?: return@mapNotNull null
            val version = (image["versions"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("version") }.maxOrNull() ?: return@mapNotNull null
            ContainerImage(name, name.split(':').filter { it !in COMMON }.joinToString(" "), version)
        }
        val pools = (rpc.call("container.pool_choices") as JsonObject).keys.toList()
        val preferred = (optional { rpc.call("lxc.config") } as? JsonObject)?.text("preferred_pool")
        ContainerChoices(images.sortedBy { it.label.lowercase() }, pools, preferred ?: pools.singleOrNull(), machineChoices(Machine.Kind.CONTAINER), incus = false)
    },
    {
        val images = (rpc.call("virt.instance.image_choices", timeoutMillis = TrueNasApi.SLOW) as JsonObject).mapNotNull { (id, it) ->
            val image = it as? JsonObject
            ContainerImage(id, image?.text("label") ?: id).takeIf { "CONTAINER" in image?.get("instance_types").names() }
        }
        val pools = (rpc.call("virt.global.pool_choices") as JsonObject).keys.filter { !it.startsWith("[") }
        val pool = (rpc.call("virt.global.config") as JsonObject).text("pool")
        ContainerChoices(images.sortedBy { it.label.lowercase() }, pools, pool, MachineChoices(), incus = true)
    },
)

private val COMMON = setOf("amd64", "default")

/** @param settings as `vm.create` takes them. If something cannot be connected, nothing is left behind. */
suspend fun TrueNasApi.createVm(settings: JsonObject, devices: List<NewDevice>, start: Boolean) {
    val id = created("vm.create", settings)
    val machine = Machine(Machine.Kind.VM, id, settings.text("name").orEmpty(), "STOPPED", isVm = true)
    var disk = false
    undoing({ deleteMachine(machine, withDisks = disk) }) {
        devices.forEach {
            addDevice(machine, it)
            if (it is NewDevice.NewDisk) disk = true
        }
    }
    if (start) starting { startMachine(machine) }
}

/** @param memory in bytes, or null without a limit. */
suspend fun TrueNasApi.createContainer(
    choices: ContainerChoices, image: ContainerImage, name: String, description: String, pool: String, memory: Long?, cpus: String?,
    autostart: Boolean, network: NewDevice.Network?, start: Boolean, progress: (Job) -> Unit = {},
) {
    if (choices.incus) {
        // Until there is a place for them, containers are turned off.
        if (choices.pool == null) job("virt.global.update", buildJsonObject { put("pool", pool) }, progress = progress)
        job(
            "virt.instance.create",
            buildJsonObject {
                put("name", name)
                put("image", image.id)
                put("autostart", autostart)
                cpus?.let { put("cpu", it) }
                memory?.let { put("memory", it) }
            },
            progress = progress,
        )
        // Those that start with the NAS are already running.
        if (start && !autostart) starting { startMachine(Machine(Machine.Kind.INCUS, name, name, "STOPPED")) }
        return
    }
    val settings = buildJsonObject {
        put("name", name)
        put("description", description)
        put("autostart", autostart)
        put("pool", pool)
        cpus?.let { put("cpuset", it) }
        memory?.let { put("memory", it / MIB) }
        putJsonObject("image") {
            put("name", image.id)
            put("version", image.version)
        }
    }
    val id = (jobResult(job("container.create", settings, progress = progress)) as? JsonObject)?.text("id") ?: containers().first { it.name == name }.id
    val machine = Machine(Machine.Kind.CONTAINER, id, name, "STOPPED")
    undoing({ deleteMachine(machine) }) { network?.let { addDevice(machine, it) } }
    if (start) starting { startMachine(machine) }
}

private suspend fun TrueNasApi.created(method: String, settings: JsonObject): String {
    if (readOnly) throw ReadOnlyException()
    return rpc.call(method, settings, timeoutMillis = TrueNasApi.SLOW).let { it as JsonObject }.text("id").orEmpty()
}

private suspend fun undoing(undo: suspend () -> Unit, work: suspend () -> Unit) {
    try {
        work()
    } catch (e: Throwable) {
        // What went wrong matters more than what goes wrong afterwards.
        withContext(NonCancellable) { runCatching { undo() } }
        throw e
    }
}

private suspend fun starting(start: suspend () -> Unit) = try {
    start()
} catch (e: RpcException) {
    throw NotStartedException(e)
} catch (e: JobException) {
    throw NotStartedException(e)
}

/** How it is set up, as the NAS says it. */
suspend fun TrueNasApi.machineSettings(machine: Machine): JsonObject {
    val namespace = if (machine.kind == Machine.Kind.INCUS) "virt.instance" else machine.kind.namespace
    return (rpc.call("$namespace.query", where("id", machine.key)) as JsonArray).firstOrNull() as? JsonObject ?: throw NotInstalledException(machine.name)
}

suspend fun TrueNasApi.updateMachine(machine: Machine, changes: JsonObject) {
    when (machine.kind) {
        Machine.Kind.INCUS -> job("virt.instance.update", machine.key, changes)
        else -> change("${machine.kind.namespace}.update", machine.key, changes)
    }
}

/**
 * @param withDisks also deletes the volumes of a virtual machine, with all they hold.
 * @param withSnapshots also deletes those of a container, without which TrueNAS refuses if there are any.
 */
suspend fun TrueNasApi.deleteMachine(machine: Machine, withDisks: Boolean = false, withSnapshots: Boolean = false) {
    when (machine.kind) {
        Machine.Kind.VM -> change("vm.delete", machine.key, buildJsonObject { put("zvols", withDisks) })
        Machine.Kind.INCUS -> job("virt.instance.delete", machine.key)
        Machine.Kind.CONTAINER -> job("container.delete", machine.key, buildJsonObject { put("recursive", withSnapshots) })
    }
}

suspend fun TrueNasApi.machineDevices(machine: Machine): List<MachineDevice> {
    if (machine.kind == Machine.Kind.INCUS) {
        return (rpc.call("virt.instance.device_list", machine.key) as JsonArray).filterIsInstance<JsonObject>().map {
            MachineDevice(it.text("name").orEmpty(), it.text("dev_type").orEmpty(), it, (it["readonly"] as? JsonPrimitive)?.booleanOrNull != true)
        }
    }
    return (machineSettings(machine)["devices"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map {
        val values = it.child("attributes") ?: JsonObject(emptyMap())
        MachineDevice(it.text("id").orEmpty(), values.text("dtype").orEmpty(), values)
    }
}

suspend fun TrueNasApi.addDevice(machine: Machine, device: NewDevice) {
    if (machine.kind == Machine.Kind.INCUS) {
        change("virt.instance.device_add", machine.key, incusDevice(device))
        return
    }
    val attributes = buildJsonObject {
        when (device) {
            is NewDevice.NewDisk -> {
                put("dtype", "DISK")
                put("create_zvol", true)
                put("zvol_name", device.volume)
                put("zvol_volsize", device.bytes)
                put("type", if (device.virtio) "VIRTIO" else "AHCI")
            }
            is NewDevice.Disk -> {
                put("dtype", "DISK")
                put("path", device.path)
                put("type", if (device.virtio) "VIRTIO" else "AHCI")
            }
            is NewDevice.Cd -> {
                put("dtype", "CDROM")
                put("path", device.path)
            }
            is NewDevice.Network -> {
                put("dtype", "NIC")
                put("nic_attach", device.attach)
                put("type", if (device.virtio) "VIRTIO" else "E1000")
            }
            is NewDevice.Display -> {
                put("dtype", "DISPLAY")
                put("type", "SPICE")
                put("bind", device.address)
                put("password", device.password)
                put("web", true)
            }
            is NewDevice.Folder -> {
                put("dtype", "FILESYSTEM")
                put("source", device.source)
                put("target", device.target)
            }
        }
    }
    change(
        "${machine.kind.namespace}.device.create",
        buildJsonObject {
            put(machine.kind.namespace, machine.key)
            put("attributes", attributes)
        },
    )
}

private fun incusDevice(device: NewDevice) = buildJsonObject {
    when (device) {
        is NewDevice.Folder -> {
            put("dev_type", "DISK")
            put("source", device.source)
            put("destination", device.target)
        }
        is NewDevice.Network -> {
            put("dev_type", "NIC")
            put("nic_type", if (device.bridge) "BRIDGED" else "MACVLAN")
            put("parent", device.attach)
        }
        else -> throw IllegalArgumentException("Containers have no ${device::class.simpleName}")
    }
}

/** @param withDisk also deletes the volume behind a disk. Only while the machine is off. */
suspend fun TrueNasApi.removeDevice(machine: Machine, device: MachineDevice, withDisk: Boolean = false) {
    if (machine.kind == Machine.Kind.INCUS) {
        change("virt.instance.device_delete", machine.key, JsonPrimitive(device.id))
    } else {
        change("${machine.kind.namespace}.device.delete", JsonPrimitive(device.id.toLong()), buildJsonObject { put("zvol", withDisk) })
    }
}

/** The web page with the screen of a virtual machine. @param host as the NAS is reached, with its port. */
suspend fun TrueNasApi.displayAddress(machine: Machine, host: String): String {
    val answer = rpc.call("vm.get_display_web_uri", machine.key, JsonPrimitive(host), buildJsonObject { put("protocol", "HTTPS") }) as JsonObject
    return answer.text("uri") ?: throw JobException(answer.text("error").orEmpty())
}

/** What TrueNAS lets a bridge be called. */
private val BRIDGE = Regex("^(truenas)?br\\d+$")

internal const val MIB = 1024L * 1024
