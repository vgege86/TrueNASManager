package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.vgege.nasmanager.core.api.MachineDevice
import com.vgege.nasmanager.data.DeviceKind
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

private fun DeviceKind.label() = when (this) {
    DeviceKind.Disk -> tr(R.string.disk)
    DeviceKind.Cd -> tr(R.string.cd)
    DeviceKind.Network -> tr(R.string.network)
    DeviceKind.Display -> tr(R.string.display)
    DeviceKind.Folder -> tr(R.string.folder)
}

/** What can be connected to each, which depends on what runs it. */
private fun kinds(machine: Machine) = when {
    machine.kind == Machine.Kind.VM -> listOf(DeviceKind.Disk, DeviceKind.Cd, DeviceKind.Network, DeviceKind.Display)
    machine.isVm -> listOf(DeviceKind.Network)
    else -> listOf(DeviceKind.Folder, DeviceKind.Network)
}

private fun deviceName(device: MachineDevice) = when (device.type) {
    "DISK" -> tr(if (device.text("destination") != null) R.string.folder else R.string.disk)
    "RAW" -> tr(R.string.disk)
    "CDROM" -> tr(R.string.cd)
    "NIC" -> tr(R.string.network)
    "DISPLAY" -> tr(R.string.display)
    "FILESYSTEM" -> tr(R.string.folder)
    else -> device.type
}

private fun deviceDetail(device: MachineDevice) = when (device.type) {
    "NIC" -> listOfNotNull(device.text("nic_attach") ?: device.text("parent") ?: device.text("network"), device.text("mac"))
    "DISPLAY" -> listOfNotNull(device.text("type"), device.text("bind")?.let { address -> device.text("port")?.let { "$address:$it" } ?: address })
    else -> {
        val target = device.text("target") ?: device.text("destination")
        listOfNotNull((device.text("path") ?: device.text("source"))?.removePrefix(MachineDevice.ZVOL)?.let { if (target == null) it else "$it → $target" } ?: target)
    }
}.joinToString(" · ")

@Composable
fun DevicesScreen(
    machine: Machine,
    section: Section<List<MachineDevice>>,
    busy: Boolean,
    readOnly: Boolean,
    onAdd: (DeviceKind) -> Unit,
    onRemove: (MachineDevice, withDisk: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var removing by remember { mutableStateOf<MachineDevice?>(null) }
    BackHandler(onBack = onClose)
    Column {
        Header(tr(R.string.devices_of_x, machine.name), onClose)
        // A virtual machine only lets go of them while it is off.
        val fixed = machine.kind == Machine.Kind.VM && !machine.stopped
        if (!readOnly) {
            FlowRow(Modifier.padding(horizontal = 8.dp)) {
                kinds(machine).forEach { kind -> TextButton({ onAdd(kind) }, enabled = !busy) { Text("+ ${kind.label()}") } }
            }
            if (fixed) Text(tr(R.string.shut_it_down_to_remove), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        ItemList(section, tr(R.string.it_has_no_devices), key = { it.id }) { device ->
            ItemCard(
                title = deviceName(device), state = "", color = MaterialTheme.colorScheme.primary, detail = deviceDetail(device),
                menu = if (readOnly || fixed || busy || !device.removable) emptyList() else listOf(MenuItem(tr(R.string.remove), dangerous = true) { removing = device }),
            )
        }
    }
    removing?.let { device ->
        var withDisk by remember(device) { mutableStateOf(false) }
        val volume = device.volume
        FormDialog(
            tr(R.string.remove_x, deviceName(device)), tr(R.string.remove), true, { removing = null }, { onRemove(device, withDisk) },
        ) {
            Text(tr(R.string.remove_device_text, machine.name))
            if (volume != null) {
                Check(tr(R.string.also_delete_its_data, volume), withDisk) { withDisk = it }
                if (withDisk) Text(tr(R.string.this_cant_be_undone), color = Status.bad)
            }
        }
    }
}
