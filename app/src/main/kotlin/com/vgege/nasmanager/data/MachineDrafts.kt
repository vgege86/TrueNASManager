package com.vgege.nasmanager.data

import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.MachineChoices
import com.vgege.nasmanager.core.api.NewDevice
import com.vgege.nasmanager.core.api.NotStartedException
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.addDevice
import com.vgege.nasmanager.core.api.containerChoices
import com.vgege.nasmanager.core.api.createContainer
import com.vgege.nasmanager.core.api.createVm
import com.vgege.nasmanager.core.api.machineChoices
import com.vgege.nasmanager.core.api.machineSettings
import com.vgege.nasmanager.core.api.updateMachine
import com.vgege.nasmanager.core.form.Condition
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.Format
import com.vgege.nasmanager.core.form.Option
import com.vgege.nasmanager.tr
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// The forms to create and change virtual machines and containers, and what is connected to them

private const val MIB_PER_GIB = 1024
private const val GIB = 1L shl 30
private const val OTHER = "other"
private const val WINDOWS = "windows"
private const val NEW = "new"
private const val EXISTING = "existing"
private const val NONE = "none"

internal fun options(vararg options: Pair<String, String>) = options.map { (value, label) -> Option(JsonPrimitive(value), label) }
internal fun sameAs(name: String, value: String) = listOf(Condition(name, "=", JsonPrimitive(value)))
internal fun given(name: String) = listOf(Condition(name, "=", JsonPrimitive(true)))

internal fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.flag(name: String) = (this[name] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.gib(name: String) = (this[name] as? JsonPrimitive)?.doubleOrNull

private fun vmName(default: String? = null) = Field(
    "name", tr(R.string.name), FieldType.Text(length = 1..150, pattern = Regex("^[a-zA-Z_0-9]+$"), patternHelp = tr(R.string.vm_name_rule)),
    required = true, default = default?.let(::JsonPrimitive),
)

private fun containerName() = Field(
    "name", tr(R.string.name),
    FieldType.Text(length = 1..63, pattern = Regex("^[a-zA-Z]([-a-zA-Z0-9]*[a-zA-Z0-9])?$"), patternHelp = tr(R.string.container_name_rule)),
    required = true,
)

private fun cpus() = Field("cpus", tr(R.string.processors), FieldType.Number(whole = true, min = 1.0, max = 255.0), required = true, default = JsonPrimitive(2))
private fun description() = Field("description", tr(R.string.description), FieldType.Text(), default = JsonPrimitive(""))
private fun withTheNas(default: Boolean) = Field("autostart", tr(R.string.start_with_the_nas), FieldType.Flag, required = true, default = JsonPrimitive(default))
private fun startNow() = Field("start", tr(R.string.start_it_when_done), FieldType.Flag, required = true, default = JsonPrimitive(true))

private fun memoryLimit() = Field(
    "memory", tr(R.string.memory_limit_gib), FieldType.Number(whole = false, min = 0.0625), help = tr(R.string.memory_limit_help), nullable = true,
)

/** @param none whether it can do without one. */
private fun network(choices: MachineChoices, none: Boolean): Field {
    val options = choices.bridges.map { Option(JsonPrimitive(it), tr(R.string.x_bridge, it)) } +
        choices.interfaces.map { Option(JsonPrimitive(it), it) } +
        if (none) options(NONE to tr(R.string.without_network)) else emptyList()
    return Field(
        "network", tr(R.string.network), FieldType.Text(options),
        help = if (choices.bridges.isEmpty()) tr(R.string.no_bridge_help) else tr(R.string.bridge_help),
        required = true, default = options.firstOrNull()?.value,
    )
}

private fun MachineChoices.toNetwork(chosen: String, virtio: Boolean) =
    if (chosen == NONE || chosen.isEmpty()) null else NewDevice.Network(chosen, virtio, bridge = chosen in bridges)

private fun diskType(default: String?, showIf: List<Condition> = emptyList()) = Field(
    "disk_type", tr(R.string.disk_connection),
    FieldType.Text(options("VIRTIO" to tr(R.string.virtio_fast), "AHCI" to tr(R.string.sata_compatible))),
    help = tr(R.string.disk_connection_help), required = true, default = default?.let(::JsonPrimitive), showIf = showIf,
)

/** The disk of a machine: one to be made, one that is there or, where there is a choice, none. */
private suspend fun TrueNasApi.diskFields(choices: MachineChoices, none: Boolean, shared: List<Field>): List<Field> {
    val parents = datasets().filter { !it.isVolume }.map { Option(JsonPrimitive(it.id), it.id) }
    val kinds = buildList {
        if (parents.isNotEmpty()) add(NEW to tr(R.string.create_a_new_one))
        if (choices.disks.isNotEmpty()) add(EXISTING to tr(R.string.existing_disk))
        if (none) add(NONE to tr(R.string.without_disk))
    }
    val some = listOf(Condition("disk", "!=", JsonPrimitive(NONE)))
    return listOf(
        Field("disk", tr(R.string.disk), FieldType.Text(options(*kinds.toTypedArray())), required = true, default = kinds.firstOrNull()?.let { JsonPrimitive(it.first) }),
        Field(
            "disk_parent", tr(R.string.keep_it_in), FieldType.Text(parents), help = tr(R.string.keep_it_in_help),
            required = true, default = parents.singleOrNull()?.value, showIf = sameAs("disk", NEW),
        ),
        Field("disk_size", tr(R.string.size_gib), FieldType.Number(whole = true, min = 1.0), required = true, default = JsonPrimitive(32), showIf = sameAs("disk", NEW)),
        Field(
            "disk_path", tr(R.string.existing_disk), FieldType.Text(choices.disks.map { (path, name) -> Option(JsonPrimitive(path), name) }),
            help = tr(R.string.existing_disk_help), required = true, showIf = sameAs("disk", EXISTING),
        ),
    ) + shared.map { Field(it.name, it.label, it.type, it.help, it.required, it.default, showIf = it.showIf + some) }
}

/** @param name of the machine, which the disk is named after. */
private suspend fun TrueNasApi.toDisk(values: JsonObject, name: String): NewDevice? {
    val virtio = values.text("disk_type") == "VIRTIO"
    return when (values.text("disk")) {
        NEW -> {
            val parent = values.text("disk_parent")
            val taken = datasets().map { it.id }.toSet()
            val volume = generateSequence(0) { it + 1 }.map { "$parent/$name-disk$it" }.first { it !in taken }
            NewDevice.NewDisk(volume, values.text("disk_size").toLong() * GIB, virtio)
        }
        EXISTING -> NewDevice.Disk(values.text("disk_path"), virtio)
        else -> null
    }
}

private fun cdField(required: Boolean) = Field(
    "cd", tr(R.string.installation_image), FieldType.Text(format = Format.AbsolutePath, path = true, file = true), help = tr(R.string.installation_image_help), required = required,
)

private fun displayFields(choices: MachineChoices, showIf: List<Condition>) = listOf(
    Field(
        "password", tr(R.string.display_password), FieldType.Text(length = 1..8), help = tr(R.string.display_password_help),
        required = true, secret = true, showIf = showIf,
    ),
    Field(
        "address", tr(R.string.listens_at), FieldType.Text(choices.addresses.ifEmpty { listOf("0.0.0.0") }.map { Option(JsonPrimitive(it), if (it == "0.0.0.0") tr(R.string.any_address) else it) }),
        required = true, default = JsonPrimitive("0.0.0.0").takeIf { choices.addresses.isEmpty() || "0.0.0.0" in choices.addresses } ?: JsonPrimitive(choices.addresses.first()),
        showIf = showIf,
    ),
)

/** Creates what was asked for, telling apart that it could not be started. */
private suspend fun outcome(name: String, create: suspend () -> Unit): Outcome = try {
    create()
    Outcome(tr(R.string.x_created, name))
} catch (e: NotStartedException) {
    Outcome(tr(R.string.created_but_not_started, name, describe(e.cause!!)), failed = true)
}

suspend fun TrueNasApi.vmDraft(): FormDraft {
    val choices = machineChoices(Machine.Kind.VM)
    val windows = sameAs("system", WINDOWS)
    return FormDraft(
        title = tr(R.string.create_virtual_machine),
        sections = listOf(
            "" to listOf(
                vmName(),
                Field(
                    "system", tr(R.string.operating_system),
                    FieldType.Text(options(OTHER to tr(R.string.linux_or_other), WINDOWS to "Windows")), help = tr(R.string.operating_system_help),
                    required = true, default = JsonPrimitive(OTHER),
                ),
                description(),
            ),
            tr(R.string.power) to listOf(
                cpus(),
                Field("memory", tr(R.string.memory_gib), FieldType.Number(whole = false, min = 0.25), required = true, default = JsonPrimitive(4)),
            ),
            tr(R.string.disks) to diskFields(choices, none = true, listOf(diskType("VIRTIO", sameAs("system", OTHER)))) + cdField(required = false),
            tr(R.string.network) to listOf(network(choices, none = true)),
            tr(R.string.display) to listOf(
                Field("display", tr(R.string.with_display), FieldType.Flag, help = tr(R.string.with_display_help), required = true, default = JsonPrimitive(true)),
            ) + displayFields(choices, given("display")),
            tr(R.string.startup) to listOf(withTheNas(true), startNow()),
        ),
        action = tr(R.string.create),
    ) { draft, _ ->
        val values = draft.values
        val name = values.text("name")
        // What Windows needs to be installed without looking for drivers first.
        val isWindows = windows.all { values[it.name] == it.value }
        val settings = buildJsonObject {
            put("name", name)
            put("description", values.text("description"))
            put("vcpus", 1)
            put("cores", values.text("cpus").toInt())
            put("threads", 1)
            put("memory", (values.gib("memory")!! * MIB_PER_GIB).roundToLong())
            put("autostart", values.flag("autostart"))
            put("ensure_display_device", values.flag("display"))
            if (isWindows) {
                put("hyperv_enlightenments", true)
                put("trusted_platform_module", true)
                choices.firmware?.let {
                    put("enable_secure_boot", true)
                    put("bootloader_ovmf", it)
                }
            }
        }
        val disk = toDisk(if (isWindows) JsonObject(values + ("disk_type" to JsonPrimitive("AHCI"))) else values, name)
        val devices = listOfNotNull(
            disk,
            values.text("cd").takeIf { it.isNotEmpty() }?.let(NewDevice::Cd),
            choices.toNetwork(values.text("network"), virtio = !isWindows),
            if (values.flag("display")) NewDevice.Display(values.text("password"), values.text("address")) else null,
        )
        outcome(name) { createVm(settings, devices, start = values.flag("start")) }
    }
}

suspend fun TrueNasApi.containerDraft(): FormDraft {
    val choices = containerChoices()
    // Since 27, and always in those of TrueNAS 25.
    val limits = choices.incus || major(systemInfo().version) >= 27
    val images = choices.images.map { Option(JsonPrimitive(it.id), it.label) }
    val pools = choices.pools.map { Option(JsonPrimitive(it), it) }
    return FormDraft(
        title = tr(R.string.create_container),
        sections = listOf(
            "" to listOfNotNull(
                Field("image", tr(R.string.distribution), FieldType.Text(images), help = tr(R.string.distribution_help), required = true),
                containerName(),
                description().takeIf { !choices.incus },
                // In those of TrueNAS 25 the pool is the same for all.
                if (choices.incus && choices.pool != null) null else Field(
                    "pool", tr(R.string.pool), FieldType.Text(pools), help = if (choices.incus) tr(R.string.containers_pool_help) else "",
                    required = true, default = (choices.pool ?: choices.pools.singleOrNull())?.let(::JsonPrimitive),
                ),
            ),
            tr(R.string.power) to listOfNotNull(
                memoryLimit().takeIf { limits },
                Field("cpus", tr(R.string.processors), FieldType.Number(whole = true, min = 1.0), help = tr(R.string.processors_limit_help), nullable = true).takeIf { choices.incus },
            ),
            tr(R.string.network) to listOfNotNull(network(choices.networks, none = true).takeIf { !choices.incus }),
            tr(R.string.startup) to listOf(withTheNas(true), startNow()),
        ),
        action = tr(R.string.create),
    ) { draft, progress ->
        val values = draft.values
        val name = values.text("name")
        outcome(name) {
            createContainer(
                choices, choices.images.first { it.id == values.text("image") }, name, values.text("description"),
                pool = values.text("pool").ifEmpty { choices.pool.orEmpty() },
                memory = values.gib("memory")?.let { (it * GIB).roundToLong() },
                cpus = values.text("cpus").ifEmpty { null },
                autostart = values.flag("autostart"),
                network = choices.networks.toNetwork(values.text("network"), virtio = true),
                start = values.flag("start"),
                progress = progress,
            )
        }
    }
}

internal fun major(version: String) = Regex("(\\d+)\\.\\d+").find(version)?.groupValues?.get(1)?.toInt() ?: 0

/** What can be changed of one that exists. */
suspend fun TrueNasApi.machineDraft(machine: Machine): FormDraft {
    val current = machineSettings(machine)
    val vm = machine.kind == Machine.Kind.VM
    val bytes = machine.kind == Machine.Kind.INCUS
    val perGib = if (bytes) GIB.toDouble() else MIB_PER_GIB.toDouble()
    val threads = listOf("vcpus", "cores", "threads").map { (current[it] as? JsonPrimitive)?.intOrNull ?: 1 }.reduce(Int::times)
    val known = JsonObject(
        current + buildMap<String, JsonElement> {
            (current["memory"] as? JsonPrimitive)?.longOrNull?.let { put("memory", number(it / perGib)) }
            if (vm) put("cpus", JsonPrimitive(threads)) else if (bytes) put("cpus", (current["cpu"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.let(::JsonPrimitive) ?: JsonNull)
        },
    )
    val renamed = if (vm) vmName() else containerName()
    return FormDraft(
        title = machine.name,
        sections = listOf(
            "" to listOfNotNull(
                renamed.takeIf { machine.stopped && !bytes },
                description().takeIf { !bytes },
                cpus().takeIf { vm },
                Field("memory", tr(R.string.memory_gib), FieldType.Number(whole = false, min = 0.02), required = true).takeIf { vm },
                // Some processors in particular may have been chosen, such as 0-3.
                Field("cpus", tr(R.string.processors), FieldType.Number(whole = true, min = 1.0), help = tr(R.string.processors_limit_help), nullable = true)
                    .takeIf { bytes && (current["cpu"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() != null || bytes && current["cpu"] in listOf(null, JsonNull) },
                memoryLimit().takeIf { !vm && "memory" in current },
                withTheNas(false),
            ),
        ),
        action = tr(R.string.save),
        help = if (machine.stopped) "" else tr(R.string.changes_need_restart),
        editing = true,
        onlyChanges = true,
        start = { root -> JsonObject((root.type as FieldType.Group).fields.mapNotNull { field -> known[field.name]?.takeIf { it != JsonNull }?.let { field.name to it } }.toMap()) },
    ) { draft, _ ->
        val values = draft.values
        val changes = buildJsonObject {
            (draft.before.keys + values.keys).filter { draft.before[it] != values[it] }.forEach { name ->
                when (name) {
                    "memory" -> put(name, values.gib(name)?.let { JsonPrimitive((it * perGib).roundToLong()) } ?: JsonNull)
                    "cpus" -> if (vm) {
                        put("vcpus", 1)
                        put("cores", values.text(name).toInt())
                        put("threads", 1)
                    } else {
                        put("cpu", values[name]?.let { JsonPrimitive(values.text(name)) } ?: JsonNull)
                    }
                    else -> put(name, values[name] ?: JsonPrimitive(""))
                }
            }
        }
        updateMachine(machine, changes)
        Outcome(tr(R.string.changes_saved))
    }
}

/** Without decimals where there are none. */
private fun number(value: Double) = if (value % 1 == 0.0) JsonPrimitive(value.toLong()) else JsonPrimitive((value * 1000).roundToLong() / 1000.0)

enum class DeviceKind { Disk, Cd, Network, Display, Folder }

suspend fun TrueNasApi.deviceDraft(machine: Machine, kind: DeviceKind): FormDraft {
    val choices = if (kind == DeviceKind.Cd || kind == DeviceKind.Folder) MachineChoices() else machineChoices(machine.kind)
    val (title, fields) = when (kind) {
        DeviceKind.Disk -> tr(R.string.add_disk) to diskFields(choices, none = false, listOf(diskType("VIRTIO")))
        DeviceKind.Cd -> tr(R.string.add_cd) to listOf(cdField(required = true))
        DeviceKind.Network -> tr(R.string.add_network) to listOfNotNull(
            network(choices, none = false),
            Field(
                "network_type", tr(R.string.card), FieldType.Text(options("VIRTIO" to tr(R.string.virtio_fast), "E1000" to tr(R.string.e1000_compatible))),
                required = true, default = JsonPrimitive("VIRTIO"),
            ).takeIf { machine.kind == Machine.Kind.VM },
        )
        DeviceKind.Display -> tr(R.string.add_display) to displayFields(choices, emptyList())
        DeviceKind.Folder -> tr(R.string.add_folder) to listOf(
            Field("source", tr(R.string.folder_of_the_nas), FieldType.Text(format = Format.AbsolutePath, path = true), required = true),
            Field("target", tr(R.string.seen_inside_as), FieldType.Text(format = Format.AbsolutePath), help = tr(R.string.seen_inside_as_help), required = true),
        )
    }
    return FormDraft(title, listOf("" to fields), tr(R.string.add), help = if (machine.isVm && !machine.stopped) tr(R.string.changes_need_restart) else "") { draft, _ ->
        val values = draft.values
        val device = when (kind) {
            DeviceKind.Disk -> toDisk(values, machine.name)
            DeviceKind.Cd -> NewDevice.Cd(values.text("cd"))
            DeviceKind.Network -> choices.toNetwork(values.text("network"), values.text("network_type") != "E1000")
            DeviceKind.Display -> NewDevice.Display(values.text("password"), values.text("address"))
            DeviceKind.Folder -> NewDevice.Folder(values.text("source"), values.text("target"))
        }
        addDevice(machine, device!!)
        Outcome(tr(R.string.added_to_x, machine.name))
    }
}
