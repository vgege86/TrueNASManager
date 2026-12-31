package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.data.Section

interface BackupActions {
    fun run(task: BackupTask)
    fun stop(task: BackupTask, job: Long)
    fun enable(task: BackupTask, enable: Boolean)
    fun delete(task: BackupTask)
    fun plan(plan: SnapshotPlan)
}

fun backupKey(task: BackupTask) = "backup:${task.kind}:${task.id}"

private fun BackupKind.label() = when (this) {
    BackupKind.SNAPSHOT -> "Snapshots automáticos"
    BackupKind.REPLICATION -> "Replicación"
    BackupKind.CLOUD_SYNC -> "Nube"
    BackupKind.CLOUD_BACKUP -> "TrueCloud"
    BackupKind.RSYNC -> "Rsync"
}

@Composable
fun BackupsScreen(
    backups: Section<Map<BackupKind, Section<List<BackupTask>>>>,
    datasets: List<Dataset>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: BackupActions,
) {
    var planning by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<BackupTask?>(null) }
    var deleting by remember { mutableStateOf<BackupTask?>(null) }
    val kinds = backups.value.orEmpty().filterValues { it.error != null || !it.value.isNullOrEmpty() }
    Column(Modifier.fillMaxSize()) {
        if (!readOnly && backups.value != null) ListBar("Programar snapshots", { planning = true }) {}
        if (kinds.isEmpty()) {
            Centered { SectionContent(backups) { Text("No hay ninguna copia programada.", textAlign = TextAlign.Center) } }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                kinds.forEach { (kind, section) ->
                    item(kind) { Text(kind.label(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                    section.error?.let { item("error:$kind") { Text(it, color = Status.bad, style = MaterialTheme.typography.bodyMedium) } }
                    items(section.value.orEmpty(), { backupKey(it) }) { task ->
                        BackupCard(task, backupKey(task) in busy, readOnly, actions, { running = task }, { deleting = task })
                    }
                }
            }
        }
    }
    if (planning) PlanDialog(datasets, { planning = false }, actions::plan)
    running?.let { task ->
        Confirm(
            "Ejecutar «${task.name}»", runWarning(task), "Ejecutar",
            dangerous = task.transferMode == "SYNC" || task.transferMode == "MOVE",
            onDismiss = { running = null }, onConfirm = { actions.run(task) },
        )
    }
    deleting?.let { task ->
        Confirm(
            "Eliminar «${task.name}»",
            if (task.kind == BackupKind.SNAPSHOT) {
                "No se harán más snapshots. Los que ya hay se quedan, y tendrás que borrarlos tú cuando sobren."
            } else {
                "No se harán más copias. Lo que ya se ha copiado se queda donde está."
            },
            "Eliminar", dangerous = true, onDismiss = { deleting = null }, onConfirm = { actions.delete(task) },
        )
    }
}

private fun runWarning(task: BackupTask) = if (task.kind == BackupKind.SNAPSHOT) {
    "Se hará un snapshot de ${task.source} ahora mismo."
} else {
    "De ${task.source}\na ${task.target}\n\n" + when {
        task.transferMode == "SYNC" -> "El destino quedará igual que el origen: lo que ya no esté en el origen se borrará del destino."
        task.transferMode == "MOVE" -> "Los archivos se borrarán del origen después de copiarlos."
        task.kind == BackupKind.REPLICATION -> "Se enviarán los snapshots que falten en el destino."
        else -> "Puede tardar. Seguirá aunque cierres la app."
    }
}

@Composable
private fun BackupCard(task: BackupTask, working: Boolean, readOnly: Boolean, actions: BackupActions, onRun: () -> Unit, onDelete: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.outline
    val (state, color) = when {
        task.state == BackupTask.State.RUNNING -> "En curso" to MaterialTheme.colorScheme.primary
        task.state == BackupTask.State.WAITING -> "En espera" to MaterialTheme.colorScheme.primary
        !task.enabled -> "Pausada" to quiet
        task.state == BackupTask.State.DONE -> "Correcta" to Status.good
        task.state == BackupTask.State.FAILED -> "Ha fallado" to Status.bad
        task.state == BackupTask.State.ABORTED -> "Cancelada" to Status.warning
        task.state == BackupTask.State.HELD -> "Retenida" to Status.warning
        else -> "Sin ejecutar" to quiet
    }
    ItemCard(
        title = task.name,
        state = state,
        color = color,
        detail = listOfNotNull(
            task.schedule?.let(::schedule) ?: "Solo a mano",
            task.retention?.let { "se guardan ${retention(it)}" },
        ).joinToString(" · "),
        busy = working,
        buttons = {
            val job = task.jobId
            if (!readOnly && !working) {
                if (task.active) {
                    if (job != null) OutlinedButton({ actions.stop(task, job) }) { Text("Detener") }
                } else if (task.enabled) {
                    OutlinedButton(onRun) { Text("Ejecutar ahora") }
                }
            }
        },
        menu = if (readOnly || working || task.active) emptyList() else listOf(
            MenuItem(if (task.enabled) "Pausar" else "Reanudar") { actions.enable(task, !task.enabled) },
            MenuItem("Eliminar", dangerous = true, onClick = onDelete),
        ),
    ) {
        if (task.kind != BackupKind.SNAPSHOT) {
            Labelled("De", task.source)
            Labelled("A", task.target)
        }
        if (task.lastRun > 0) Labelled(if (task.active) "Empezó" else "Última vez", date(task.lastRun))
        if (task.active) task.percent?.let { Progress((it / 100).toFloat()) }
        task.error?.takeIf { task.state == BackupTask.State.FAILED || task.state == BackupTask.State.HELD }?.let {
            Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = Status.bad, maxLines = 6)
        }
    }
}

private enum class Frequency(val label: String) { Hourly("Cada hora"), Daily("Cada día"), Weekly("Cada semana"), Monthly("Cada mes") }

private val RETENTIONS = listOf(
    Retention(1, "DAY"), Retention(1, "WEEK"), Retention(2, "WEEK"), Retention(1, "MONTH"),
    Retention(3, "MONTH"), Retention(6, "MONTH"), Retention(1, "YEAR"),
)

@Composable
private fun PlanDialog(datasets: List<Dataset>, onDismiss: () -> Unit, onPlan: (SnapshotPlan) -> Unit) {
    var dataset by remember { mutableStateOf<Dataset?>(null) }
    var recursive by remember { mutableStateOf(false) }
    var frequency by remember { mutableStateOf(Frequency.Daily) }
    var hour by remember { mutableStateOf(0) }
    var kept by remember { mutableStateOf(RETENTIONS[2]) }
    FormDialog(
        "Programar snapshots", "Programar", dataset != null, onDismiss,
        onConfirm = {
            val schedule = when (frequency) {
                Frequency.Hourly -> Schedule()
                Frequency.Daily -> Schedule(hour = "$hour")
                Frequency.Weekly -> Schedule(hour = "$hour", dow = "sun")
                Frequency.Monthly -> Schedule(hour = "$hour", dom = "1")
            }
            dataset?.let { onPlan(SnapshotPlan(it.id, recursive, schedule, kept)) }
        },
    ) {
        Choice("Dataset", dataset, datasets, { it.id }) { dataset = it }
        Check("Incluir los datasets que contiene", recursive) { recursive = it }
        Choice("Cuándo", frequency, Frequency.entries, { it.label }) { frequency = it }
        if (frequency != Frequency.Hourly) Choice("Hora", hour, (0..23).toList(), { "%02d:00".format(it) }) { hour = it }
        Choice("Guardarlos", kept, RETENTIONS, ::retention) { kept = it }
        Text("Pasado ese tiempo, el NAS los borra solo.", style = MaterialTheme.typography.bodySmall)
    }
}
