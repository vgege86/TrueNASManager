package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow

enum class MoreItem(@StringRes private val title: Int, @StringRes private val about: Int, @DrawableRes val icon: Int) {
    Alerts(R.string.alerts, R.string.warnings_from_the_nas, R.drawable.ic_alerts),
    History(R.string.graphs, R.string.cpu_memory_network_disks_and_temperatures, R.drawable.ic_chart),
    Files(R.string.files, R.string.view_download_upload_and_delete, R.drawable.ic_file),
    Shares(R.string.shared_folders, R.string.those_seen_from_other_devices, R.drawable.ic_folder),
    Machines(R.string.machines_and_containers, R.string.machines_and_containers_about, R.drawable.ic_apps),
    Users(R.string.users, R.string.accounts_passwords_and_groups, R.drawable.ic_person),
    Backups(R.string.backups, R.string.automatic_snapshots_replication_cloud_and, R.drawable.ic_backup),
    Tasks(R.string.scheduled_tasks, R.string.scheduled_tasks_about, R.drawable.ic_list),
    Network(R.string.network, R.string.interfaces_name_gateway_and_dns, R.drawable.ic_network),
    Services(R.string.services, R.string.smb_nfs_ssh_and_others, R.drawable.ic_list),
    Datasets(R.string.datasets, R.string.create_set_quotas_and_delete, R.drawable.ic_storage),
    Snapshots(R.string.snapshots, R.string.create_restore_and_delete, R.drawable.ic_backup),
    Jobs(R.string.tasks, R.string.what_the_nas_is_doing, R.drawable.ic_dashboard),
    Config(R.string.save_the_configuration, R.string.copy_of_the_truenas_settings, R.drawable.ic_backup),
    Update(R.string.update_truenas, R.string.installed_version_and_whether_there_is, R.drawable.ic_update),
    Advanced(R.string.advanced, R.string.all_the_other_truenas_options, R.drawable.ic_tune),
    ;

    val label get() = tr(title)
    val detail get() = tr(about)
}

@Composable
fun MoreScreen(pendingAlerts: Int, onOpen: (MoreItem) -> Unit) {
    LazyColumn {
        items(MoreItem.entries) { item ->
            ListItem(
                headlineContent = { Text(item.label) },
                supportingContent = { Text(item.detail) },
                leadingContent = { Icon(painterResource(item.icon), null) },
                trailingContent = { if (item == MoreItem.Alerts && pendingAlerts > 0) Badge { Text("$pendingAlerts") } },
                modifier = Modifier.clickable { onOpen(item) },
            )
        }
    }
}

// Services

@Composable
fun ServicesScreen(
    services: Section<List<NasService>>,
    busy: Set<String>,
    readOnly: Boolean,
    onControl: (NasService, ServiceAction) -> Unit,
    onAutostart: (NasService, Boolean) -> Unit,
) {
    var stopping by remember { mutableStateOf<NasService?>(null) }
    ItemList(services, tr(R.string.there_are_no_services), key = { it.id }) { service ->
        val working = serviceKey(service) in busy
        ItemCard(
            title = serviceName(service.service),
            state = if (service.running) tr(R.string.running) else tr(R.string.stopped_detenido),
            color = if (service.running) Status.good else MaterialTheme.colorScheme.outline,
            detail = null,
            busy = working,
            buttons = {
                if (!readOnly && !working) {
                    if (service.running) {
                        OutlinedButton({ stopping = service }) { Text(tr(R.string.stop)) }
                    } else {
                        OutlinedButton({ onControl(service, ServiceAction.START) }) { Text(tr(R.string.start)) }
                    }
                }
            },
            menu = if (readOnly || working || !service.running) emptyList() else listOf(
                MenuItem(tr(R.string.restart)) { onControl(service, ServiceAction.RESTART) },
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(R.string.start_with_the_nas), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(service.enable, { onAutostart(service, it) }, enabled = !readOnly && !working)
            }
        }
    }
    stopping?.let { service ->
        Confirm(
            tr(R.string.stop_x, serviceName(service.service)),
            if (service.service == "ssh") {
                tr(R.string.new_ssh_connections_will_be_refused)
            } else {
                tr(R.string.the_connections_using_it_will_be)
            },
            tr(R.string.stop), onDismiss = { stopping = null }, onConfirm = { onControl(service, ServiceAction.STOP) },
        )
    }
}

fun serviceKey(service: NasService) = "service:${service.service}"

fun serviceName(service: String) = when (service) {
    "cifs" -> "SMB (Windows)"
    "iscsitarget" -> "iSCSI"
    "smartd" -> "S.M.A.R.T."
    "nvmet" -> "NVMe-oF"
    else -> service.uppercase()
}

// Snapshots

private sealed interface SnapshotRequest {
    data object Create : SnapshotRequest
    data class Rollback(val snapshot: Snapshot, val newer: Int) : SnapshotRequest
    data class Delete(val snapshot: Snapshot) : SnapshotRequest
    data class Clone(val snapshot: Snapshot) : SnapshotRequest
}

interface SnapshotActions {
    fun create(dataset: String, name: String, recursive: Boolean)
    fun rollback(snapshot: Snapshot, destroyNewer: Boolean)
    fun delete(snapshot: Snapshot)
    fun clone(snapshot: Snapshot, newDataset: String)
}

@Composable
fun SnapshotsScreen(
    datasets: Section<List<Dataset>>,
    snapshots: (String) -> Flow<Section<List<Snapshot>>>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: SnapshotActions,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val dataset = chosen
    if (dataset == null) {
        ItemList(datasets, tr(R.string.there_are_no_datasets_no_hay), key = { it.id }) {
            Row(
                Modifier.fillMaxWidth().clickable { chosen = it.id }.padding(start = (it.depth * 16).dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(it.name + if (it.isVolume) " (zvol)" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                it.used?.let { used ->
                    Text(bytes(used), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    BackHandler { chosen = null }
    val section by remember(dataset) { snapshots(dataset) }.collectAsStateWithLifecycle(Section())
    var request by remember(dataset) { mutableStateOf<SnapshotRequest?>(null) }
    val working = snapshotKey(dataset) in busy
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dataset, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
            if (!readOnly) TextButton({ request = SnapshotRequest.Create }, enabled = !working) { Text(tr(R.string.create_snapshot)) }
        }
        val list = section.value.orEmpty()
        ItemList(section, tr(R.string.this_dataset_has_no_snapshots), key = { it.id }) { snapshot ->
            ItemCard(
                title = snapshot.name,
                state = snapshot.used?.let(::bytes).orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                detail = snapshot.created.takeIf { it > 0 }?.let(::date),
                busy = working,
                menu = if (readOnly || working) emptyList() else listOf(
                    MenuItem(tr(R.string.copy_to_a_new_dataset)) { request = SnapshotRequest.Clone(snapshot) },
                    MenuItem(tr(R.string.restore), dangerous = true) {
                        request = SnapshotRequest.Rollback(snapshot, list.count { it.transaction > snapshot.transaction })
                    },
                    MenuItem(tr(R.string.delete), dangerous = true) { request = SnapshotRequest.Delete(snapshot) },
                ),
            )
        }
    }

    val dismiss = { request = null }
    when (val current = request) {
        SnapshotRequest.Create -> CreateSnapshotDialog(dataset, dismiss) { name, recursive -> actions.create(dataset, name, recursive) }
        is SnapshotRequest.Delete -> Confirm(
            tr(R.string.delete_x_borrar_x, current.snapshot.name), tr(R.string.you_wont_be_able_to_go),
            tr(R.string.delete), dangerous = true, onDismiss = dismiss, onConfirm = { actions.delete(current.snapshot) },
        )
        is SnapshotRequest.Rollback -> Confirm(
            tr(R.string.restore_x, current.snapshot.name),
            tr(R.string.x_will_go_back_to_how, dataset, date(current.snapshot.created)) +
                when (current.newer) {
                    0 -> ""
                    else -> "\n\n" + trn(R.plurals.newer_snapshots_too, current.newer, current.newer)
                } + tr(R.string.to_recover_only_some_files_copy),
            tr(R.string.restore), dangerous = true, onDismiss = dismiss,
            onConfirm = { actions.rollback(current.snapshot, destroyNewer = current.newer > 0) },
        )
        is SnapshotRequest.Clone -> NameDialog(
            tr(R.string.copy_to_a_new_dataset), tr(R.string.you_will_see_the_files_of),
            tr(R.string.name_of_the_dataset), suggestion = tr(R.string.x_copy, dataset), action = tr(R.string.copy), valid = ::validDataset, onDismiss = dismiss,
        ) { actions.clone(current.snapshot, it) }
        null -> Unit
    }
}

fun snapshotKey(dataset: String) = "snapshot:$dataset"

private val SNAPSHOT_NAME = Regex("[A-Za-z0-9_.:-]+")
private fun validDataset(name: String) = name.split('/').let { parts -> parts.size > 1 && parts.all { it.isNotBlank() } } && '@' !in name

@Composable
private fun CreateSnapshotDialog(dataset: String, onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var recursive by remember { mutableStateOf(false) }
    val suggestion = remember { "manual-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) }
    NameDialog(
        tr(R.string.create_snapshot), tr(R.string.keeps_x_just_as_it_is, dataset), tr(R.string.name), suggestion, tr(R.string.create),
        valid = SNAPSHOT_NAME::matches, onDismiss = onDismiss,
        extra = {
            Check(tr(R.string.include_the_datasets_inside_it), recursive) { recursive = it }
        },
    ) { onCreate(it, recursive) }
}

@Composable
private fun NameDialog(
    title: String,
    text: String,
    label: String,
    suggestion: String,
    action: String,
    valid: (String) -> Boolean,
    onDismiss: () -> Unit,
    extra: @Composable () -> Unit = {},
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(suggestion) }
    FormDialog(title, action, valid(name), onDismiss, { onConfirm(name) }) {
        Text(text)
        Field(label, name, valid(name)) { name = it.trim() }
        extra()
    }
}

// Jobs

@Composable
fun JobsScreen(jobs: Section<List<Job>>, readOnly: Boolean, onAbort: (Job) -> Unit) {
    var aborting by remember { mutableStateOf<Job?>(null) }
    // The transient ones are the server's own housekeeping.
    val shown = Section(jobs.value?.filter { !it.transient }, jobs.error)
    ItemList(shown, tr(R.string.there_are_no_recent_tasks), key = { it.id }) { job ->
        ItemCard(
            title = job.description?.takeIf { it.isNotBlank() } ?: job.method,
            state = when (job.state) {
                "RUNNING" -> tr(R.string.in_progress)
                "WAITING" -> tr(R.string.waiting)
                "SUCCESS" -> tr(R.string.finished)
                "FAILED" -> tr(R.string.failed)
                "ABORTED" -> tr(R.string.cancelled)
                else -> job.state
            },
            color = when (job.state) {
                "RUNNING", "WAITING" -> MaterialTheme.colorScheme.primary
                "SUCCESS" -> Status.good
                "FAILED" -> Status.bad
                else -> MaterialTheme.colorScheme.outline
            },
            detail = listOfNotNull(
                job.method.takeIf { !job.description.isNullOrBlank() },
                job.started.takeIf { it > 0 }?.let(::date),
            ).joinToString(" · "),
            buttons = {
                if (job.active && job.abortable && !readOnly) OutlinedButton({ aborting = job }) { Text(tr(R.string.cancel_task)) }
            },
        ) {
            if (job.active) {
                Progress(((job.progress.percent ?: 0.0) / 100).toFloat())
                job.progress.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            job.error?.takeIf { job.state == "FAILED" }?.let {
                Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = Status.bad, maxLines = 6)
            }
        }
    }
    aborting?.let { job ->
        Confirm(
            tr(R.string.cancel_the_task), tr(R.string.x_will_stop_and_be_left, job.description?.takeIf { it.isNotBlank() } ?: job.method),
            tr(R.string.stop), dangerous = true, onDismiss = { aborting = null }, onConfirm = { onAbort(job) },
        )
    }
}
