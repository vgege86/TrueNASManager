package com.vgege.nasmanager.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.data.Section
import kotlinx.coroutines.flow.Flow

interface DiskActions {
    /** Those that could take the place of another. */
    fun free(): Flow<Section<List<FreeDisk>>>
    fun replace(pool: Pool, old: Vdev, new: FreeDisk)
    fun offline(pool: Pool, disk: Vdev)
    fun online(pool: Pool, disk: Vdev)
}

fun poolKey(pool: Pool) = "pool:${pool.id}"

/** Something to do with a disk of a pool. */
enum class DiskStep(val label: String) { Replace("Sustituir por otro disco"), Offline("Retirar del pool"), Online("Volver a activar") }

/** @param parent the group it is in, or null when it is on its own. */
fun diskSteps(disk: Vdev, parent: Vdev?): List<DiskStep> = when {
    disk.type != "DISK" || disk.guid.isEmpty() -> emptyList()
    // It is being replaced already, or a spare took its place.
    parent?.type in listOf("REPLACING", "SPARE") -> emptyList()
    disk.status == "OFFLINE" -> listOf(DiskStep.Online, DiskStep.Replace)
    // Only if the others know what it has.
    parent != null && disk.status in listOf("ONLINE", "DEGRADED", "FAULTED") && parent.children.any { it !== disk && it.status == "ONLINE" } ->
        listOf(DiskStep.Replace, DiskStep.Offline)
    else -> listOf(DiskStep.Replace)
}

/** As printed on its label, which is how to tell it from the others with the NAS open. */
private fun identity(disk: Vdev, serial: String?) =
    listOfNotNull(disk.disk ?: "el disco ausente", (serial ?: disk.missing?.serial)?.ifEmpty { null }?.let { "n.º de serie $it" }).joinToString(", ")

@Composable
fun DiskStepDialog(step: DiskStep, pool: Pool, disk: Vdev, serial: String?, oldSize: Long?, actions: DiskActions, onDismiss: () -> Unit) {
    val which = identity(disk, serial)
    when (step) {
        DiskStep.Offline -> Confirm(
            "Retirar del pool",
            "${pool.name} dejará de usar $which. Tus datos siguen, pero con menos protección: si falla otro disco podrías perderlos. " +
                "Apunta el número de serie antes de sacarlo.",
            "Retirar", dangerous = true, onDismiss = onDismiss, onConfirm = { actions.offline(pool, disk) },
        )
        DiskStep.Online -> Confirm(
            "Volver a activar", "${pool.name} volverá a usar $which y lo pondrá al día.", "Activar",
            onDismiss = onDismiss, onConfirm = { actions.online(pool, disk) },
        )
        DiskStep.Replace -> ReplaceDialog(pool, disk, which, oldSize ?: disk.missing?.size, actions, onDismiss)
    }
}

@Composable
private fun ReplaceDialog(pool: Pool, old: Vdev, which: String, oldSize: Long?, actions: DiskActions, onDismiss: () -> Unit) {
    val free by remember(actions) { actions.free() }.collectAsStateWithLifecycle(Section())
    var chosen by remember { mutableStateOf<FreeDisk?>(null) }
    var erase by remember { mutableStateOf(false) }
    val new = chosen
    FormDialog("Sustituir un disco", "Sustituir", new != null && (!new.hasData || erase), onDismiss, { new?.let { actions.replace(pool, old, it) } }) {
        Text("En ${pool.name} se quita $which, y entra el que elijas.")
        SectionContent(free) { disks ->
            if (disks.isEmpty()) {
                Text("No hay ningún disco libre. Conecta el nuevo y vuelve aquí.", color = Status.warning)
            } else {
                Choice("Disco nuevo", new, disks, { listOfNotNull(it.name, it.size?.let(::bytes), it.serial.ifEmpty { null }).joinToString(" · ") }) {
                    chosen = it
                    erase = false
                }
            }
        }
        if (new != null) {
            new.model?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (oldSize != null && new.size != null && new.size!! < oldSize) {
                Text("Es más pequeño que el que sustituye. Lo más probable es que TrueNAS no lo acepte.", color = Status.warning)
            }
            if (new.sameSerial.isNotEmpty()) {
                Text("Tiene el mismo número de serie que ${new.sameSerial.joinToString()}. Asegúrate de cuál es.", color = Status.warning)
            }
            if (new.hasData) {
                val what = new.exportedPool?.let { "Este disco es del pool $it, que ahora no está en uso." } ?: "Este disco no está vacío."
                Text(what, color = Status.bad)
                Check("Borrar todo lo que tiene", erase) { erase = it }
            }
            Text("Copiar los datos al disco nuevo puede tardar horas. El NAS se puede seguir usando mientras.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
