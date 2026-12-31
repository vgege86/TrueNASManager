package com.vgege.nasmanager.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.data.Section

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

    ItemList(section, "No hay máquinas virtuales ni contenedores.", key = { machineKey(it) }) { machine ->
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
                if (machine.isVm) "Máquina virtual" else "Contenedor",
                machine.cpus?.let { "$it CPU" },
                machine.memory?.let(::bytes),
                "arranca con el NAS".takeIf { machine.autostart },
                machine.description.takeIf { it.isNotBlank() },
            ).joinToString(" · "),
            busy = working,
            buttons = {
                if (!readOnly && !working) {
                    when {
                        machine.stopped -> OutlinedButton({ onAction(machine, MachineAction.Start) }) { Text("Iniciar") }
                        machine.suspended -> OutlinedButton({ onAction(machine, MachineAction.Resume) }) { Text("Reanudar") }
                        machine.running -> OutlinedButton({ onShell(machine) }) { Text("Consola") }
                    }
                }
            },
            menu = buildList {
                if (readOnly || working || machine.stopped) return@buildList
                if (machine.running) {
                    if (machine.kind == Machine.Kind.VM) add(MenuItem("Pausar") { onAction(machine, MachineAction.Suspend) })
                    add(MenuItem("Reiniciar") { confirm = machine to MachineAction.Restart })
                    add(MenuItem("Apagar") { confirm = machine to MachineAction.Stop })
                }
                add(MenuItem("Forzar apagado", dangerous = true) { confirm = machine to MachineAction.ForceStop })
            },
        )
    }

    confirm?.let { (machine, action) ->
        val done = { onAction(machine, action) }
        when (action) {
            MachineAction.Restart -> Confirm("Reiniciar ${machine.name}", "Se cerrará lo que esté haciendo.", "Reiniciar", onDismiss = { confirm = null }, onConfirm = done)
            MachineAction.Stop -> Confirm("Apagar ${machine.name}", "Se le pedirá que se apague de forma ordenada. Puede tardar un par de minutos.", "Apagar", onDismiss = { confirm = null }, onConfirm = done)
            else -> Confirm(
                "Forzar el apagado de ${machine.name}", "Es como quitarle la corriente: puede perder datos. Úsalo solo si no responde.",
                "Forzar", dangerous = true, onDismiss = { confirm = null }, onConfirm = done,
            )
        }
    }
}

fun machineKey(machine: Machine) = "${machine.kind}:${machine.id}"

private fun machineState(state: String) = when (state) {
    "RUNNING" -> "En marcha"
    "STOPPED" -> "Apagada"
    "SUSPENDED", "FROZEN" -> "En pausa"
    "STARTING" -> "Arrancando"
    "STOPPING" -> "Apagándose"
    "ERROR" -> "Error"
    else -> state
}
