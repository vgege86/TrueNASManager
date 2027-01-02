package com.vgege.nasmanager.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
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
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

interface BackupActions {
    fun run(task: BackupTask)
    fun stop(task: BackupTask, job: Long)
    fun enable(task: BackupTask, enable: Boolean)
    fun delete(task: BackupTask)
    fun plan(plan: SnapshotPlan)
}

fun backupKey(task: BackupTask) = "backup:${task.kind}:${task.id}"

private fun BackupKind.label() = when (this) {
    BackupKind.SNAPSHOT -> tr(R.string.automatic_snapshots)
    BackupKind.REPLICATION -> tr(R.string.replication)
    BackupKind.CLOUD_SYNC -> tr(R.string.cloud)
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
        if (!readOnly && backups.value != null) ListBar(tr(R.string.schedule_snapshots), { planning = true }) {}
        if (kinds.isEmpty()) {
            Centered { SectionContent(backups) { Text(tr(R.string.no_backups_are_scheduled), textAlign = TextAlign.Center) } }
        } else {
            CardGrid {
                kinds.forEach { (kind, section) ->
                    item(kind, span = StaggeredGridItemSpan.FullLine) { Text(kind.label(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                    section.error?.let { item("error:$kind", span = StaggeredGridItemSpan.FullLine) { Text(it, color = Status.bad, style = MaterialTheme.typography.bodyMedium) } }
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
            tr(R.string.run_x, task.name), runWarning(task), tr(R.string.run),
            dangerous = task.transferMode == "SYNC" || task.transferMode == "MOVE",
            onDismiss = { running = null }, onConfirm = { actions.run(task) },
        )
    }
    deleting?.let { task ->
        Confirm(
            tr(R.string.delete_x_eliminar_x, task.name),
            if (task.kind == BackupKind.SNAPSHOT) {
                tr(R.string.no_more_snapshots_will_be_taken)
            } else {
                tr(R.string.no_more_copies_will_be_made)
            },
            tr(R.string.delete_eliminar), dangerous = true, onDismiss = { deleting = null }, onConfirm = { actions.delete(task) },
        )
    }
}

private fun runWarning(task: BackupTask) = if (task.kind == BackupKind.SNAPSHOT) {
    tr(R.string.a_snapshot_of_x_will_be, task.source)
} else {
    tr(R.string.from_x_to_x, task.source, task.target) + when {
        task.transferMode == "SYNC" -> tr(R.string.the_destination_will_be_made_identical)
        task.transferMode == "MOVE" -> tr(R.string.the_files_will_be_deleted_from)
        task.kind == BackupKind.REPLICATION -> tr(R.string.the_snapshots_missing_in_the_destination)
        else -> tr(R.string.it_may_take_a_while_it)
    }
}

@Composable
private fun BackupCard(task: BackupTask, working: Boolean, readOnly: Boolean, actions: BackupActions, onRun: () -> Unit, onDelete: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.outline
    val (state, color) = when {
        task.state == BackupTask.State.RUNNING -> tr(R.string.in_progress) to MaterialTheme.colorScheme.primary
        task.state == BackupTask.State.WAITING -> tr(R.string.waiting) to MaterialTheme.colorScheme.primary
        !task.enabled -> tr(R.string.paused) to quiet
        task.state == BackupTask.State.DONE -> tr(R.string.successful) to Status.good
        task.state == BackupTask.State.FAILED -> tr(R.string.failed) to Status.bad
        task.state == BackupTask.State.ABORTED -> tr(R.string.cancelled) to Status.warning
        task.state == BackupTask.State.HELD -> tr(R.string.on_hold) to Status.warning
        else -> tr(R.string.never_run) to quiet
    }
    ItemCard(
        title = task.name,
        state = state,
        color = color,
        detail = listOfNotNull(
            task.schedule?.let(::schedule) ?: tr(R.string.only_by_hand),
            task.retention?.let { tr(R.string.kept_for_x, retention(it)) },
        ).joinToString(" · "),
        busy = working,
        buttons = {
            val job = task.jobId
            if (!readOnly && !working) {
                if (task.active) {
                    if (job != null) OutlinedButton({ actions.stop(task, job) }) { Text(tr(R.string.stop)) }
                } else if (task.enabled) {
                    OutlinedButton(onRun) { Text(tr(R.string.run_now)) }
                }
            }
        },
        menu = if (readOnly || working || task.active) emptyList() else listOf(
            MenuItem(if (task.enabled) tr(R.string.pause) else tr(R.string.resume)) { actions.enable(task, !task.enabled) },
            MenuItem(tr(R.string.delete_eliminar), dangerous = true, onClick = onDelete),
        ),
    ) {
        if (task.kind != BackupKind.SNAPSHOT) {
            Labelled(tr(R.string.from), task.source)
            Labelled("A", task.target)
        }
        if (task.lastRun > 0) Labelled(if (task.active) tr(R.string.started) else tr(R.string.last_time), date(task.lastRun))
        if (task.active) task.percent?.let { Progress((it / 100).toFloat()) }
        task.error?.takeIf { task.state == BackupTask.State.FAILED || task.state == BackupTask.State.HELD }?.let {
            Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = Status.bad, maxLines = 6)
        }
    }
}

private enum class Frequency(@StringRes private val title: Int) {
    Hourly(R.string.every_hour), Daily(R.string.every_day), Weekly(R.string.every_week), Monthly(R.string.every_month);

    val label get() = tr(title)
}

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
        tr(R.string.schedule_snapshots), tr(R.string.schedule), dataset != null, onDismiss,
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
        Choice(tr(R.string.dataset), dataset, datasets, { it.id }) { dataset = it }
        Check(tr(R.string.include_the_datasets_inside_it), recursive) { recursive = it }
        Choice(tr(R.string.when_to), frequency, Frequency.entries, { it.label }) { frequency = it }
        if (frequency != Frequency.Hourly) Choice(tr(R.string.time), hour, (0..23).toList(), { "%02d:00".format(it) }) { hour = it }
        Choice(tr(R.string.keep_them_for), kept, RETENTIONS, ::retention) { kept = it }
        Text(tr(R.string.after_that_time_the_nas_deletes), style = MaterialTheme.typography.bodySmall)
    }
}
