package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Badge
import androidx.compose.material3.FilterChip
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
import com.vgege.nasmanager.files.snapshotFolder
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow

private enum class MoreGroup(@StringRes private val title: Int) {
    State(R.string.state_of_the_nas), Storage(R.string.storage), Copies(R.string.backups_and_tasks), Network(R.string.network_and_services), System(R.string.system);

    val label get() = tr(title)
}

enum class MoreItem(private val group: MoreGroup, @StringRes private val title: Int, @StringRes private val about: Int, @DrawableRes val icon: Int) {
    Alerts(MoreGroup.State, R.string.alerts, R.string.warnings_from_the_nas, R.drawable.ic_alerts),
    History(MoreGroup.State, R.string.graphs, R.string.cpu_memory_network_disks_and_temperatures, R.drawable.ic_chart),
    Jobs(MoreGroup.State, R.string.tasks, R.string.what_the_nas_is_doing, R.drawable.ic_dashboard),
    Files(MoreGroup.Storage, R.string.files, R.string.view_download_upload_and_delete, R.drawable.ic_file),
    Datasets(MoreGroup.Storage, R.string.datasets, R.string.create_set_quotas_and_delete, R.drawable.ic_storage),
    Snapshots(MoreGroup.Storage, R.string.snapshots, R.string.create_restore_and_delete, R.drawable.ic_backup),
    Shares(MoreGroup.Storage, R.string.shared_folders, R.string.those_seen_from_other_devices, R.drawable.ic_folder),
    Backups(MoreGroup.Copies, R.string.backups, R.string.automatic_snapshots_replication_cloud_and, R.drawable.ic_backup),
    Tasks(MoreGroup.Copies, R.string.scheduled_tasks, R.string.scheduled_tasks_about, R.drawable.ic_list),
    Config(MoreGroup.Copies, R.string.save_the_configuration, R.string.copy_of_the_truenas_settings, R.drawable.ic_backup),
    Network(MoreGroup.Network, R.string.network, R.string.interfaces_name_gateway_and_dns, R.drawable.ic_network),
    Services(MoreGroup.Network, R.string.services, R.string.smb_nfs_ssh_and_others, R.drawable.ic_list),
    Machines(MoreGroup.System, R.string.machines_and_containers, R.string.machines_and_containers_about, R.drawable.ic_apps),
    Users(MoreGroup.System, R.string.users, R.string.accounts_passwords_and_groups, R.drawable.ic_person),
    Update(MoreGroup.System, R.string.update_truenas, R.string.installed_version_and_whether_there_is, R.drawable.ic_update),
    Advanced(MoreGroup.System, R.string.advanced, R.string.all_the_other_truenas_options, R.drawable.ic_tune),
    ;

    val label get() = tr(title)
    val detail get() = tr(about)
    val section get() = group.label
}

@Composable
fun MoreScreen(pendingAlerts: Int, onOpen: (MoreItem) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val found = MoreItem.entries.filter { matches(search.trim(), it.label, it.detail, it.section) }
    Column {
        SearchField(search, Modifier.padding(horizontal = 16.dp), tr(R.string.search_an_option)) { search = it }
        LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (found.isEmpty()) item { Text(tr(R.string.nothing_matches), Modifier.padding(16.dp)) }
            found.groupBy { it.section }.forEach { (section, entries) ->
                item(section, { GridItemSpan(maxLineSpan) }) {
                    Text(section, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                items(entries) { item ->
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
    onFiles: (String) -> Unit = {},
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
    // Those of a locked one, or of the disk of a machine, cannot be seen.
    val place = datasets.value?.find { it.id == dataset }?.path
    var bySize by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dataset, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
            if (!readOnly) TextButton({ request = SnapshotRequest.Create }, enabled = !working) { Text(tr(R.string.create_snapshot)) }
        }
        val list = section.value.orEmpty()
        if (list.size > 1) {
            FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                FilterChip(!bySize, { bySize = false }, { Text(tr(R.string.by_date)) })
                FilterChip(bySize, { bySize = true }, { Text(tr(R.string.by_size)) })
            }
            if (bySize) Text(tr(R.string.what_each_one_frees), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ItemList(if (bySize) section.copy(value = section.value?.sortedByDescending { it.used ?: 0 }) else section, tr(R.string.this_dataset_has_no_snapshots), key = { it.id }) { snapshot ->
            ItemCard(
                title = snapshot.name,
                state = snapshot.used?.let(::bytes).orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                detail = snapshot.created.takeIf { it > 0 }?.let(::date),
                busy = working,
                buttons = { if (place != null) OutlinedButton({ onFiles(snapshotFolder(place, snapshot.name)) }) { Text(tr(R.string.see_its_files)) } },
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
            title = jobTitle(job),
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
                // Whichever of the two is not the title.
                listOf(job.description, job.method).firstOrNull { !it.isNullOrBlank() && it != jobTitle(job) },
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
            tr(R.string.cancel_the_task), tr(R.string.x_will_stop_and_be_left, jobTitle(job)),
            tr(R.string.stop), dangerous = true, onDismiss = { aborting = null }, onConfirm = { onAbort(job) },
        )
    }
}

/** What TrueNAS says of it often is nothing, and then there is only the method. */
internal fun jobTitle(job: Job): String = jobNames[job.method]?.let { tr(it) } ?: job.description?.takeIf { it.isNotBlank() } ?: job.method

private val jobNames = mapOf(
    "app.create" to R.string.install_an_app,
    "app.update" to R.string.change_an_app,
    "app.upgrade" to R.string.update_an_app,
    "app.delete" to R.string.delete_an_app,
    "app.start" to R.string.start_an_app,
    "app.stop" to R.string.stop_an_app,
    "app.redeploy" to R.string.redeploy_an_app,
    "app.rollback" to R.string.go_back_with_an_app,
    "app.pull_images" to R.string.update_the_images_of_an_app,
    "app.image.pull" to R.string.download_an_image,
    "catalog.sync" to R.string.sync_the_catalog,
    "docker.update" to R.string.change_the_apps_settings,
    "core.bulk" to R.string.several_at_once,
    "cloudsync.sync" to R.string.cloud_copy,
    "cloudsync.sync_onetime" to R.string.cloud_copy,
    "cloud_backup.sync" to R.string.cloud_backup_copy,
    "cloud_backup.restore" to R.string.cloud_restore,
    "replication.run" to R.string.replication_job,
    "replication.run_onetime" to R.string.replication_job,
    "replication.restore" to R.string.replication_restore,
    "rsynctask.run" to R.string.rsync_copy,
    "cronjob.run" to R.string.run_a_scheduled_task,
    "pool.scrub.scrub" to R.string.check_of_a_pool,
    "pool.scrub.run" to R.string.check_of_a_pool,
    "boot.scrub" to R.string.check_of_the_boot_disk,
    "pool.resilver" to R.string.resilver_of_a_pool,
    "pool.create" to R.string.create_a_pool,
    "pool.update" to R.string.change_a_pool,
    "pool.export" to R.string.export_a_pool,
    "pool.import_pool" to R.string.import_a_pool,
    "pool.replace" to R.string.replace_a_disk,
    "disk.wipe" to R.string.wipe_a_disk,
    "pool.dataset.lock" to R.string.lock_a_dataset,
    "pool.dataset.unlock" to R.string.unlock_a_dataset,
    "filesystem.setacl" to R.string.change_permissions,
    "filesystem.setperm" to R.string.change_permissions,
    "filesystem.chown" to R.string.change_permissions,
    "filesystem.get" to R.string.read_a_file,
    "filesystem.put" to R.string.write_a_file,
    "config.save" to R.string.save_the_truenas_settings,
    "config.upload" to R.string.restore_the_truenas_settings,
    "update.update" to R.string.update_truenas_job,
    "update.run" to R.string.update_truenas_job,
    "update.download" to R.string.download_an_update,
    "system.reboot" to R.string.restart_the_nas_job,
    "system.shutdown" to R.string.shut_down_the_nas_job,
    "service.control" to R.string.control_a_service,
    "vm.stop" to R.string.stop_a_machine,
    "vm.restart" to R.string.restart_a_machine,
    "virt.instance.create" to R.string.create_a_container,
    "container.create" to R.string.create_a_container,
    "virt.instance.start" to R.string.start_a_container,
    "container.start" to R.string.start_a_container,
    "virt.instance.stop" to R.string.stop_a_container,
    "container.stop" to R.string.stop_a_container,
    "certificate.create" to R.string.create_a_certificate,
    "mail.send" to R.string.send_an_email,
)
