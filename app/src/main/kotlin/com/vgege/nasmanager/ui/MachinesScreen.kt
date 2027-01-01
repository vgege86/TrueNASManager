package com.vgege.nasmanager.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

enum class MachineAction { Start, Stop, ForceStop, Restart, Suspend, Resume }

@Composable
fun MachinesScreen(
    virtualMachines: Section<List<Machine>>,
    containers: Section<List<Machine>>,
    busy: Set<String>,
    readOnly: Boolean,
    onAction: (Machine, MachineAction) -> Unit,
    onShell: (Machine) -> Unit,
) {
    var confirm by remember { mutableStateOf<Pair<Machine, MachineAction>?>(null) }
    // Either kind may be missing or not allowed without that hiding the other.
    val all = virtualMachines.value.orEmpty() + containers.value.orEmpty()
    val answered = (virtualMachines.value != null || virtualMachines.error != null) &&
        (containers.value != null || containers.error != null)
    val section = Section(
        value = all.takeIf { it.isNotEmpty() || answered && virtualMachines.error == null },
        error = virtualMachines.error,
    )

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
                        machine.stopped -> OutlinedButton({ onAction(machine, MachineAction.Start) }) { Text(tr(R.string.start)) }
                        machine.suspended -> OutlinedButton({ onAction(machine, MachineAction.Resume) }) { Text(tr(R.string.resume)) }
                        machine.running -> OutlinedButton({ onShell(machine) }) { Text(tr(R.string.console)) }
                    }
                }
            },
            menu = buildList {
                if (readOnly || working || machine.stopped) return@buildList
                if (machine.running) {
                    if (machine.kind == Machine.Kind.VM) add(MenuItem(tr(R.string.pause)) { onAction(machine, MachineAction.Suspend) })
                    add(MenuItem(tr(R.string.restart)) { confirm = machine to MachineAction.Restart })
                    add(MenuItem(tr(R.string.shut_down)) { confirm = machine to MachineAction.Stop })
                }
                add(MenuItem(tr(R.string.force_shutdown), dangerous = true) { confirm = machine to MachineAction.ForceStop })
            },
        )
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
