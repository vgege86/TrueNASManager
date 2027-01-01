package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

enum class MachineAction { Start, Stop, ForceStop, Restart, Suspend, Resume }

interface MachineActions {
    fun control(machine: Machine, action: MachineAction)
    fun createVm()
    fun createContainer()
    fun edit(machine: Machine)

    /** @param withData its disks, for a virtual machine, or its snapshots, for a container. */
    fun delete(machine: Machine, withData: Boolean)

    /** Shows its screen, if it has one. */
    fun display(machine: Machine)
}

const val NEW_VM = "machine:vm"
const val NEW_CONTAINER = "machine:container"

@Composable
fun MachinesScreen(
    virtualMachines: Section<List<Machine>>,
    containers: Section<List<Machine>>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: MachineActions,
    onShell: (Machine) -> Unit,
    onDevices: (Machine) -> Unit,
) {
    val onAction = actions::control
    var deleting by remember { mutableStateOf<Machine?>(null) }
    var confirm by remember { mutableStateOf<Pair<Machine, MachineAction>?>(null) }
    // Either kind may be missing or not allowed without that hiding the other.
    val all = virtualMachines.value.orEmpty() + containers.value.orEmpty()
    val answered = (virtualMachines.value != null || virtualMachines.error != null) &&
        (containers.value != null || containers.error != null)
    val section = Section(
        value = all.takeIf { it.isNotEmpty() || answered && virtualMachines.error == null },
        error = virtualMachines.error,
    )

    Column(Modifier.fillMaxSize()) {
        if (!readOnly && answered) {
            FlowRow(Modifier.padding(horizontal = 8.dp)) {
                TextButton(actions::createVm, enabled = NEW_VM !in busy) { Text("+ ${tr(R.string.virtual_machine)}") }
                TextButton(actions::createContainer, enabled = NEW_CONTAINER !in busy) { Text("+ ${tr(R.string.container)}") }
            }
        }
        if (NEW_VM in busy || NEW_CONTAINER in busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        MachineList(section, busy, readOnly, actions, { confirm = it }, { deleting = it }, onShell, onDevices)
    }

    confirm?.let { (machine, action) ->
        val done = { onAction(machine, action) }
        when (action) {
            MachineAction.Restart -> Confirm(tr(R.string.restart_x, machine.name), tr(R.string.whatever_it_is_doing_will_be), tr(R.string.restart), onDismiss = { confirm = null }, onConfirm = done)
            MachineAction.Stop -> Confirm(tr(R.string.shut_down_x, machine.name), tr(R.string.it_will_be_asked_to_shut), tr(R.string.shut_down), onDismiss = { confirm = null }, onConfirm = done)
            else -> Confirm(
                tr(R.string.force_x_to_shut_down, machine.name), tr(R.string.it_is_like_pulling_the_plug),
                tr(R.string.force), dangerous = true, onDismiss = { confirm = null }, onConfirm = done,
            )
        }
    }
    deleting?.let { machine ->
        var withData by remember(machine) { mutableStateOf(false) }
        FormDialog(tr(R.string.delete_x, machine.name), tr(R.string.delete), true, { deleting = null }, { actions.delete(machine, withData) }) {
            Text(tr(if (machine.isVm && machine.kind == Machine.Kind.VM) R.string.delete_vm_text else R.string.delete_container_text))
            when (machine.kind) {
                Machine.Kind.VM -> Check(tr(R.string.also_delete_its_disks), withData) { withData = it }
                Machine.Kind.CONTAINER -> Check(tr(R.string.also_delete_its_snapshots), withData) { withData = it }
                Machine.Kind.INCUS -> Unit
            }
            if (withData || machine.kind != Machine.Kind.VM) Text(tr(R.string.this_cant_be_undone), color = Status.bad)
        }
    }
}

@Composable
private fun MachineList(
    section: Section<List<Machine>>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: MachineActions,
    onConfirm: (Pair<Machine, MachineAction>) -> Unit,
    onDelete: (Machine) -> Unit,
    onShell: (Machine) -> Unit,
    onDevices: (Machine) -> Unit,
) {
    ItemList(section, tr(R.string.there_are_no_virtual_machines_or), key = { machineKey(it) }) { machine ->
        val working = machineKey(machine) in busy
        ItemCard(
            title = machine.name,
            state = machineState(machine.state),
            color = when {
                machine.running -> Status.good
                machine.suspended -> Status.warning
                machine.state == "ERROR" -> Status.bad
                else -> MaterialTheme.colorScheme.outline
            },
            detail = listOfNotNull(
                if (machine.isVm) tr(R.string.virtual_machine) else tr(R.string.container),
                machine.cpus?.let { "$it CPU" },
                machine.memory?.let(::bytes),
                tr(R.string.starts_with_the_nas).takeIf { machine.autostart },
                machine.description.takeIf { it.isNotBlank() },
            ).joinToString(" · "),
            busy = working,
            buttons = {
                if (!readOnly && !working) {
                    when {
                        machine.stopped -> OutlinedButton({ actions.control(machine, MachineAction.Start) }) { Text(tr(R.string.start)) }
                        machine.suspended -> OutlinedButton({ actions.control(machine, MachineAction.Resume) }) { Text(tr(R.string.resume)) }
                        machine.running -> OutlinedButton({ onShell(machine) }) { Text(tr(R.string.console)) }
                    }
                }
            },
            menu = buildList {
                if (machine.running && machine.display) add(MenuItem(tr(R.string.see_its_display)) { actions.display(machine) })
                add(MenuItem(tr(R.string.devices)) { onDevices(machine) })
                if (readOnly || working) return@buildList
                add(MenuItem(tr(R.string.edit)) { actions.edit(machine) })
                if (machine.stopped || machine.state == "ERROR") {
                    add(MenuItem(tr(R.string.delete), dangerous = true) { onDelete(machine) })
                    return@buildList
                }
                if (machine.running) {
                    if (machine.kind == Machine.Kind.VM) add(MenuItem(tr(R.string.pause)) { actions.control(machine, MachineAction.Suspend) })
                    add(MenuItem(tr(R.string.restart)) { onConfirm(machine to MachineAction.Restart) })
                    add(MenuItem(tr(R.string.shut_down)) { onConfirm(machine to MachineAction.Stop) })
                }
                add(MenuItem(tr(R.string.force_shutdown), dangerous = true) { onConfirm(machine to MachineAction.ForceStop) })
            },
        )
    }
}

fun machineKey(machine: Machine) = "${machine.kind}:${machine.id}"

private fun machineState(state: String) = when (state) {
    "RUNNING" -> tr(R.string.running)
    "STOPPED" -> tr(R.string.off)
    "SUSPENDED", "FROZEN" -> tr(R.string.paused_en_pausa)
    "STARTING" -> tr(R.string.starting)
    "STOPPING" -> tr(R.string.shutting_down)
    "ERROR" -> tr(R.string.error)
    else -> state
}
