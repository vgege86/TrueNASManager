package com.vgege.nasmanager.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.ApiService
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.ShellTarget
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.updatesSystem
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.data.composeDraft
import com.vgege.nasmanager.data.configureDraft
import com.vgege.nasmanager.data.installDraft
import com.vgege.nasmanager.data.methodDraft
import com.vgege.nasmanager.data.updateDraft
import com.vgege.nasmanager.data.beforeUpdating
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.discard
import com.vgege.nasmanager.files.view
import com.vgege.nasmanager.ssh.ConsoleTarget
import com.vgege.nasmanager.ssh.SshManager
import com.vgege.nasmanager.ssh.TerminalSession
import java.io.IOException
import java.time.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

enum class Tab(val label: String, @DrawableRes val icon: Int) {
    Dashboard("Panel", R.drawable.ic_dashboard),
    Apps("Apps", R.drawable.ic_apps),
    Storage("Discos", R.drawable.ic_storage),
    Console("Consola", R.drawable.ic_terminal),
    More("Más", R.drawable.ic_more),
}

private const val NEW = "new"

@Composable
fun Root(
    store: Store,
    ssh: SshManager,
    files: FileManager,
    documents: Documents,
    model: NasViewModel,
    onToggleLock: () -> Unit,
    onConsoleOpened: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onNotify: (Server, Boolean) -> Unit,
    openAlerts: Boolean,
    onAlertsOpened: () -> Unit,
    incoming: List<Uri>,
    onPlaced: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    val app by store.state.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val server = app.selected

    if (server == null || editing != null) {
        val target = app.servers.find { it.id == editing }
        BackHandler(server != null) { editing = null }
        ServerFormScreen(
            server = target,
            onBack = if (server == null) null else ({ editing = null }),
            onCopy = onCopy,
            onDelete = {
                target?.let { old ->
                    ssh.closeAll(old.id)
                    store.update { state -> state.copy(servers = state.servers.filter { it.id != old.id }) }
                }
                editing = null
            },
            onSave = { saved ->
                store.update { state ->
                    val known = state.servers.any { it.id == saved.id }
                    state.copy(
                        servers = if (known) state.servers.map { if (it.id == saved.id) saved else it } else state.servers + saved,
                        selectedId = saved.id,
                    )
                }
                if (saved.readOnly) ssh.closeAll(saved.id)
                editing = null
            },
            onImport = onImport,
        )
        return
    }

    val state by model.state.collectAsStateWithLifecycle()
    val sessions by ssh.sessions.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.messages.collect {
            // What went wrong takes longer to read.
            snackbar.showSnackbar(it.text, withDismissAction = it.failed, duration = if (it.failed) SnackbarDuration.Long else SnackbarDuration.Short)
        }
    }
    var tab by rememberSaveable { mutableStateOf(Tab.Dashboard) }
    var more by rememberSaveable { mutableStateOf<MoreItem?>(null) }
    var console by remember { mutableStateOf<TerminalSession?>(null) }

    if (openAlerts) {
        LaunchedEffect(Unit) {
            tab = Tab.More
            more = MoreItem.Alerts
            onAlertsOpened()
        }
    }

    if (incoming.isNotEmpty()) {
        LaunchedEffect(incoming, server.id) {
            model.openService(null)
            tab = Tab.More
            more = MoreItem.Files
        }
    }

    fun openConsole(target: ConsoleTarget) {
        onConsoleOpened()
        console = ssh.open(server, target)
        tab = Tab.Console
    }

    // So that what was open and searched for is still there after a form, which takes the whole screen.
    val saved = rememberSaveableStateHolder()
    val answer by model.answer.collectAsStateWithLifecycle()
    answer?.let {
        AnswerScreen(it, onCopy, model::closeAnswer)
        return
    }
    val form by model.form.collectAsStateWithLifecycle()
    form?.let {
        key(it) { FormScreen(it, model::folders, { model.submit(it) }, model::closeForm) }
        return
    }

    saved.SaveableStateProvider("main") {
        MainScaffold(
            app = app,
            server = server,
            state = state,
            tab = tab,
            snackbar = snackbar,
            onTab = {
                if (it == Tab.More) {
                    more = null
                    model.openService(null)
                }
                tab = it
            },
            onSelect = { id ->
                model.openService(null)
                store.update { it.copy(selectedId = id) }
            },
            onAdd = { editing = NEW },
            onEdit = { editing = server.id },
            onToggleLock = onToggleLock,
            onReboot = { model.act("Reiniciando el NAS…") { reboot("Reinicio pedido desde NAS Manager") } },
            onShutdown = { model.act("Apagando el NAS…") { shutdown("Apagado pedido desde NAS Manager") } },
            onExport = onExport,
            onImport = onImport,
        ) {
            if (tab == Tab.Console) {
                ConsoleScreen(
                    server = server,
                    sessions = sessions.filter { it.serverId == server.id },
                    selected = console,
                    snippets = app.snippets,
                    onSnippets = { list -> store.update { it.copy(snippets = list) } },
                    onSelect = { console = it },
                    onOpen = ::openConsole,
                    onClose = ssh::close,
                    onReconnect = ssh::connect,
                    onTrust = ssh::trustHost,
                    onConfigure = { editing = server.id },
                )
            } else {
                ConnectedContent(state, onTrust = model::trustCertificate, onRetry = model::reconnect, onEdit = { editing = server.id }, onWake = if (server.macs.isEmpty()) null else ({ model.wake(server) })) { data ->
                    // Another NAS starts afresh, without what was open or half chosen in this one.
                    key(server.id) {
                        when (tab) {
                            Tab.Apps -> WorkloadsTab(model, server.readOnly, onOpenUrl, ::openConsole)
                            Tab.Storage -> StorageScreen(data, server.readOnly, remember(model) { ModelDiskActions(model) }, model.busy.collectAsStateWithLifecycle().value) { pool, start ->
                                if (start) {
                                    model.act("Verificación de $pool iniciada") { startScrub(pool) }
                                } else {
                                    model.act("Verificación de $pool detenida") { stopScrub(pool) }
                                }
                            }
                            Tab.More -> MoreTab(
                                model, data, server, more, onOpenUrl, { onNotify(server, it) }, documents,
                                files = { datasets ->
                                    val context = LocalContext.current
                                    FilesTab(
                                        server, datasets, files, documents, { editing = server.id },
                                        onTrust = { print -> store.updateServer(server.id) { it.copy(ssh = it.ssh.copy(hostFingerprint = print)) } },
                                        onView = { transfer -> transfer.saved?.let { context.view(it, transfer.name) } },
                                        incoming, onPlaced,
                                    )
                                },
                            ) { more = it }
                            else -> DashboardScreen(data) { more = MoreItem.Alerts; tab = Tab.More }
                        }
                    }
                }
            }
        }
    }
}

private enum class Workloads(val label: String) { Apps("Apps"), Catalog("Catálogo"), Machines("Máquinas") }

/** Apps, those that could be installed, and the machines next to them. */
@Composable
private fun WorkloadsTab(model: NasViewModel, readOnly: Boolean, onOpenUrl: (String) -> Unit, onConsole: (ConsoleTarget) -> Unit) {
    var section by rememberSaveable { mutableStateOf(Workloads.Apps) }
    val busy by model.busy.collectAsStateWithLifecycle()
    Column {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Workloads.entries.forEach { FilterChip(it == section, { section = it }, { Text(it.label) }) }
        }
        if (section == Workloads.Catalog) {
            val catalog by model.catalog.collectAsStateWithLifecycle()
            CatalogScreen(
                catalog, busy, readOnly,
                onInstall = { app -> model.prepare(catalogKey(app)) { installDraft(app) } },
                onCompose = { model.openForm(composeDraft()) },
            )
        } else if (section == Workloads.Machines) {
            val virtualMachines by model.virtualMachines.collectAsStateWithLifecycle()
            val containers by model.containers.collectAsStateWithLifecycle()
            MachinesScreen(
                virtualMachines, containers, busy, readOnly,
                onAction = { machine, action ->
                    val done = when (action) {
                        MachineAction.Start, MachineAction.Resume -> "${machine.name} está en marcha"
                        MachineAction.Stop -> "${machine.name} ha recibido la orden de apagarse"
                        MachineAction.ForceStop -> "${machine.name} se ha apagado"
                        MachineAction.Restart -> "${machine.name} se ha reiniciado"
                        MachineAction.Suspend -> "${machine.name} está en pausa"
                    }
                    model.act(done, machineKey(machine)) {
                        when (action) {
                            MachineAction.Start -> startMachine(machine)
                            MachineAction.Stop -> stopMachine(machine)
                            MachineAction.ForceStop -> stopMachine(machine, force = true)
                            MachineAction.Restart -> restartMachine(machine)
                            MachineAction.Suspend -> suspendMachine(machine)
                            MachineAction.Resume -> resumeMachine(machine)
                        }
                    }
                },
                onShell = { onConsole(ConsoleTarget(it.name, ShellTarget.Guest(it))) },
            )
        } else {
            val apps by model.apps.collectAsStateWithLifecycle()
            AppsScreen(
                apps, busy, readOnly,
                logs = { app, container -> model.logs(app.name, container.id) },
                upgradeSummary = { model.upgradeSummary(it.name) },
                onAction = { app, action ->
                    val done = when (action) {
                        AppAction.Start -> "${app.title} está en marcha"
                        AppAction.Stop -> "${app.title} se ha detenido"
                        AppAction.Restart -> "${app.title} se ha reiniciado"
                        AppAction.Redeploy -> "${app.title} se ha desplegado de nuevo"
                        AppAction.Upgrade -> "${app.title} se ha actualizado"
                    }
                    model.act(done, appKey(app.name)) {
                        when (action) {
                            AppAction.Start -> startApp(app.name)
                            AppAction.Stop -> stopApp(app.name)
                            AppAction.Restart -> restartApp(app.name)
                            AppAction.Redeploy -> redeployApp(app.name)
                            AppAction.Upgrade -> upgradeApp(app.name)
                        }
                    }
                },
                onOpenUrl = onOpenUrl,
                onShell = { app, container -> onConsole(ConsoleTarget(app.title, ShellTarget.App(app.name, container.id))) },
                onConfigure = { app -> model.prepare(appKey(app.name)) { configureDraft(app.name, app.title, app.custom) } },
                onDelete = { app, withData -> model.act("${app.title} se ha borrado", appKey(app.name)) { deleteApp(app.name, withData) } },
            )
        }
    }
}

@Composable
private fun MoreTab(
    model: NasViewModel,
    data: NasData,
    server: Server,
    item: MoreItem?,
    onOpenUrl: (String) -> Unit,
    onNotify: (Boolean) -> Unit,
    documents: Documents,
    files: @Composable (List<Dataset>?) -> Unit,
    onItem: (MoreItem?) -> Unit,
) {
    val readOnly = server.readOnly
    if (item == null) {
        MoreScreen(data.pendingAlerts) { onItem(it) }
        return
    }
    val service by model.service.collectAsStateWithLifecycle()
    val back = { if (service != null) model.openService(null) else onItem(null) }
    BackHandler(onBack = back)
    val busy by model.busy.collectAsStateWithLifecycle()
    Column {
        Header(service?.name ?: item.label, back)
        when (item) {
            MoreItem.Alerts -> AlertsScreen(
                data, readOnly, server.notify, onNotify,
                onDismissAlert = { alert -> model.act("Alerta descartada") { dismissAlert(alert.uuid) } },
                onRestore = { alert -> model.act("Alerta recuperada") { restoreAlert(alert.uuid) } },
            )
            MoreItem.History -> HistoryScreen(data.disks.value.orEmpty().map { it.disk }, model::history)
            MoreItem.Datasets -> {
                val datasets by model.datasets.collectAsStateWithLifecycle()
                DatasetsScreen(datasets, busy, readOnly, remember(model) { ModelDatasetActions(model) })
            }
            MoreItem.Files -> {
                val datasets by model.datasets.collectAsStateWithLifecycle()
                files(datasets.value)
            }
            MoreItem.Config -> {
                val context = LocalContext.current.applicationContext
                ConfigScreen(CONFIG_KEY in busy) { secrets ->
                    documents.create(configFileName(server.name, data.info.value?.version, secrets, LocalDate.now())) { uri ->
                        model.actOnReturn("Configuración guardada", CONFIG_KEY, { context.discard(uri) }) {
                            (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { saveConfig(secrets, it) }
                        }
                    }
                }
            }
            MoreItem.Update -> {
                val status by model.updateStatus.collectAsStateWithLifecycle()
                val jobs by model.jobs.collectAsStateWithLifecycle()
                val last = jobs.value.orEmpty().firstOrNull { it.updatesSystem }
                val context = LocalContext.current.applicationContext
                // Once it ends, what there was to install has changed.
                LaunchedEffect(last?.active) { if (last?.state == "SUCCESS") model.refresh() }
                UpdateScreen(
                    data.info.value?.version, status, last, UPDATE_KEY in busy, readOnly,
                    onInstall = { reboot, accepted, config ->
                        if (config) {
                            documents.create(configFileName(server.name, data.info.value?.version, true, LocalDate.now())) { uri ->
                                var saved = false
                                // Once it is whole it stays, even if updating fails.
                                model.actOnReturn("Configuración guardada y actualización en marcha", UPDATE_KEY, { if (!saved) context.discard(uri) }) {
                                    beforeUpdating {
                                        (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { saveConfig(true, it) }
                                    }
                                    saved = true
                                    installUpdate(reboot, accepted)
                                }
                            }
                        } else {
                            model.act("Actualización en marcha", UPDATE_KEY) { installUpdate(reboot, accepted) }
                        }
                    },
                    onReboot = { model.act("Reiniciando el NAS…") { reboot("Reinicio tras actualizar, pedido desde NAS Manager") } },
                    onCheck = model::refresh,
                    onOpenUrl = onOpenUrl,
                )
            }
            MoreItem.Shares -> {
                val smb by model.smbShares.collectAsStateWithLifecycle()
                val nfs by model.nfsShares.collectAsStateWithLifecycle()
                val services by model.services.collectAsStateWithLifecycle()
                val datasets by model.datasets.collectAsStateWithLifecycle()
                SharesScreen(
                    mapOf(ShareKind.SMB to smb, ShareKind.NFS to nfs), services.value.orEmpty(), datasets.value.orEmpty(),
                    busy, readOnly, remember(model) { ModelShareActions(model) },
                )
            }
            MoreItem.Users -> {
                val users by model.users.collectAsStateWithLifecycle()
                val groups by model.groups.collectAsStateWithLifecycle()
                UsersScreen(users, groups, server.username, busy, readOnly, remember(model) { ModelUserActions(model) })
            }
            MoreItem.Backups -> {
                val backups by model.backups.collectAsStateWithLifecycle()
                val datasets by model.datasets.collectAsStateWithLifecycle()
                BackupsScreen(backups, datasets.value.orEmpty(), busy, readOnly, remember(model) { ModelBackupActions(model) })
            }
            MoreItem.Network -> {
                val network by model.network.collectAsStateWithLifecycle()
                NetworkScreen(network, busy, readOnly) { old, new -> model.act("Red actualizada", NETWORK_KEY) { updateNetwork(old, new) } }
            }
            MoreItem.Services -> {
                val services by model.services.collectAsStateWithLifecycle()
                ServicesScreen(
                    services, busy, readOnly,
                    onControl = { service, action ->
                        val done = when (action) {
                            ServiceAction.START -> "iniciado"
                            ServiceAction.STOP -> "detenido"
                            ServiceAction.RESTART -> "reiniciado"
                        }
                        model.act("${serviceName(service.service)} $done", serviceKey(service)) { controlService(service.service, action) }
                    },
                    onAutostart = { service, enable ->
                        val done = if (enable) "arrancará con el NAS" else "ya no arrancará con el NAS"
                        model.act("${serviceName(service.service)} $done", serviceKey(service)) { setServiceAutostart(service, enable) }
                    },
                )
            }
            MoreItem.Snapshots -> {
                val datasets by model.datasets.collectAsStateWithLifecycle()
                SnapshotsScreen(datasets, model::snapshots, busy, readOnly, remember(model) { ModelSnapshotActions(model) })
            }
            MoreItem.Advanced -> {
                val open = service
                if (open == null) {
                    val services by model.apiServices.collectAsStateWithLifecycle()
                    ServiceListScreen(services, model::openService)
                } else {
                    val methods by model.methods.collectAsStateWithLifecycle()
                    val contents by model.contents.collectAsStateWithLifecycle()
                    ServiceScreen(
                        methods, contents, open.kind == ApiService.Kind.SETTINGS, readOnly, remember(model, open) { ModelServiceActions(model, open) },
                    )
                }
            }
            MoreItem.Jobs -> {
                val jobs by model.jobs.collectAsStateWithLifecycle()
                JobsScreen(jobs, readOnly) { job -> model.act("Tarea cancelada") { abortJob(job.id) } }
            }
        }
    }
}

private class ModelServiceActions(private val model: NasViewModel, private val service: ApiService) : ServiceActions {
    override fun open(method: ApiMethod, known: Map<String, JsonElement>) = model.openForm(methodDraft(method, known))

    override fun update(method: ApiMethod, id: JsonElement?, current: JsonObject) =
        // What does not say what it takes is filled in by hand.
        model.openForm(updateDraft(method, id, if (id == null) service.name else entryTitle(current), current) ?: methodDraft(method))

    override fun delete(method: ApiMethod, id: JsonElement, title: String) =
        model.act("«$title» borrado", "${service.name}:$title") { callMethod(method, listOf(id)) }
}

private class ModelDiskActions(private val model: NasViewModel) : DiskActions {
    override fun free() = model.freeDisks()

    override fun replace(pool: Pool, old: Vdev, new: FreeDisk) =
        model.act("${new.name} ya está en ${pool.name}. Ahora se copian los datos", poolKey(pool)) { replaceDisk(pool, old, new) }

    override fun offline(pool: Pool, disk: Vdev) = model.act("${disk.disk ?: "El disco"} retirado de ${pool.name}", poolKey(pool)) { offlineDisk(pool, disk) }
    override fun online(pool: Pool, disk: Vdev) = model.act("${disk.disk ?: "El disco"} activado", poolKey(pool)) { onlineDisk(pool, disk) }
}

private class ModelDatasetActions(private val model: NasViewModel) : DatasetActions {
    override fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?) =
        model.act("$name creado", "dataset:new") { createDataset(name, purpose, quota, compression) }

    override fun update(dataset: Dataset, quota: Long?, compression: String?) =
        model.act("${dataset.id} actualizado", datasetKey(dataset.id)) { updateDataset(dataset, quota, compression) }

    override fun delete(dataset: Dataset) = model.act("${dataset.id} borrado", datasetKey(dataset.id)) { deleteDataset(dataset) }

    override fun dependents(dataset: Dataset) = model.dependents(dataset)
}

private class ModelSnapshotActions(private val model: NasViewModel) : SnapshotActions {
    override fun create(dataset: String, name: String, recursive: Boolean) =
        model.act("Snapshot creado", snapshotKey(dataset)) { createSnapshot(dataset, name, recursive) }

    override fun rollback(snapshot: Snapshot, destroyNewer: Boolean) =
        model.act("${snapshot.dataset} restaurado", snapshotKey(snapshot.dataset)) { rollbackSnapshot(snapshot.id, destroyNewer) }

    override fun delete(snapshot: Snapshot) =
        model.act("Snapshot borrado", snapshotKey(snapshot.dataset)) { deleteSnapshot(snapshot.id) }

    override fun clone(snapshot: Snapshot, newDataset: String) =
        model.act("Copiado en $newDataset", snapshotKey(snapshot.dataset)) { cloneSnapshot(snapshot.id, newDataset) }
}

private class ModelShareActions(private val model: NasViewModel) : ShareActions {
    override fun enable(share: Share, enable: Boolean) =
        model.act("${share.name} ${if (enable) "activada" else "desactivada"}", shareKey(share)) { setShareEnabled(share, enable) }

    override fun delete(share: Share) = model.act("${share.name} ya no se comparte", shareKey(share)) { deleteShare(share) }

    override fun create(share: NewShare) = model.act("Carpeta compartida", newShareKey(share.kind)) {
        val path = share.path ?: createDataset(share.dataset, share.kind)
        when (share.kind) {
            ShareKind.SMB -> createSmbShare(share.name, path)
            ShareKind.NFS -> createNfsShare(path, share.networks, share.readOnly)
        }
    }

    override fun startService(service: NasService) =
        model.act("${serviceName(service.service)} iniciado", serviceKey(service)) { controlService(service.service, ServiceAction.START) }
}

private class ModelUserActions(private val model: NasViewModel) : UserActions {
    override fun create(username: String, fullName: String, password: String, smb: Boolean) =
        model.act("Usuario $username creado", "user:new") { createUser(username, fullName, password, smb) }

    override fun setPassword(user: NasUser, password: String) =
        model.act("Contraseña de ${user.username} cambiada", userKey(user)) { setPassword(user, password) }

    override fun setLocked(user: NasUser, locked: Boolean) =
        model.act("${user.username} ${if (locked) "bloqueado" else "desbloqueado"}", userKey(user)) { setUserLocked(user, locked) }

    override fun setGroups(user: NasUser, groups: Set<Long>) =
        model.act("Grupos de ${user.username} guardados", userKey(user)) { setUserGroups(user, groups) }

    override fun delete(user: NasUser) = model.act("${user.username} eliminado", userKey(user)) { deleteUser(user) }

    override fun createGroup(name: String) = model.act("Grupo $name creado", "group:new") { createGroup(name) }

    override fun deleteGroup(group: NasGroup) = model.act("Grupo ${group.name} eliminado", groupKey(group)) { deleteGroup(group) }
}

private class ModelBackupActions(private val model: NasViewModel) : BackupActions {
    override fun run(task: BackupTask) =
        model.act(if (task.kind == BackupKind.SNAPSHOT) "Snapshot pedido" else "Copia en marcha", backupKey(task)) { runBackup(task) }

    override fun stop(task: BackupTask, job: Long) = model.act("Copia detenida", backupKey(task)) { abortJob(job) }

    override fun enable(task: BackupTask, enable: Boolean) =
        model.act("«${task.name}» ${if (enable) "reanudada" else "pausada"}", backupKey(task)) { setBackupEnabled(task, enable) }

    override fun delete(task: BackupTask) = model.act("«${task.name}» eliminada", backupKey(task)) { deleteBackup(task) }

    override fun plan(plan: SnapshotPlan) = model.act("Snapshots programados", "backup:new") { createSnapshotTask(plan) }
}

private enum class Power { Reboot, Shutdown }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(
    app: AppState,
    server: Server,
    state: NasState,
    tab: Tab,
    snackbar: SnackbarHostState,
    onTab: (Tab) -> Unit,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: () -> Unit,
    onToggleLock: () -> Unit,
    onReboot: () -> Unit,
    onShutdown: () -> Unit,
    onExport: () -> Unit = {},
    onImport: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    var serverMenu by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }
    var power by remember { mutableStateOf<Power?>(null) }
    val pendingAlerts = (state as? NasState.Ready)?.data?.pendingAlerts ?: 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(Modifier.clickable { serverMenu = true }, verticalAlignment = Alignment.CenterVertically) {
                        Text(server.name, maxLines = 1)
                        Icon(painterResource(R.drawable.ic_expand), "Cambiar de NAS")
                        DropdownMenu(serverMenu, { serverMenu = false }) {
                            app.servers.forEach {
                                DropdownMenuItem({ Text(it.name) }, { serverMenu = false; onSelect(it.id) })
                            }
                            DropdownMenuItem({ Text("Añadir otro NAS") }, { serverMenu = false; onAdd() })
                        }
                    }
                },
                actions = {
                    Box {
                        IconAction(R.drawable.ic_more, "Más opciones") { optionsMenu = true }
                        DropdownMenu(optionsMenu, { optionsMenu = false }) {
                            DropdownMenuItem({ Text("Editar este NAS") }, { optionsMenu = false; onEdit() })
                            DropdownMenuItem(
                                { Text(if (app.lock) "Quitar bloqueo con huella" else "Bloquear la app con huella") },
                                { optionsMenu = false; onToggleLock() },
                            )
                            DropdownMenuItem({ Text("Exportar los NAS") }, { optionsMenu = false; onExport() })
                            DropdownMenuItem({ Text("Importar NAS") }, { optionsMenu = false; onImport() })
                            if (state is NasState.Ready && !server.readOnly) {
                                DropdownMenuItem({ Text("Reiniciar el NAS") }, { optionsMenu = false; power = Power.Reboot })
                                DropdownMenuItem(
                                    { Text("Apagar el NAS", color = Status.bad) },
                                    { optionsMenu = false; power = Power.Shutdown },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = entry == tab,
                        onClick = { onTab(entry) },
                        label = { Text(entry.label) },
                        icon = {
                            BadgedBox({ if (entry == Tab.More && pendingAlerts > 0) Badge { Text("$pendingAlerts") } }) {
                                Icon(painterResource(entry.icon), null)
                            }
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) { content() }
    }

    when (power) {
        Power.Reboot -> Confirm(
            "Reiniciar ${server.name}",
            "Se cortarán las copias, las apps y las conexiones en curso. Tardará unos minutos en volver.",
            "Reiniciar", dangerous = true, onDismiss = { power = null }, onConfirm = onReboot,
        )
        Power.Shutdown -> Confirm(
            "Apagar ${server.name}",
            "Desde la app no podrás volver a encenderlo: tendrás que hacerlo en el propio equipo.",
            "Apagar", dangerous = true, onDismiss = { power = null }, onConfirm = onShutdown,
        )
        null -> Unit
    }
}

@Composable
fun ConnectedContent(
    state: NasState,
    onTrust: (String) -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onWake: (() -> Unit)? = null,
    content: @Composable (NasData) -> Unit,
) {
    when (state) {
        is NasState.Ready -> content(state.data)
        NasState.Connecting -> Centered { CircularProgressIndicator() }
        is NasState.Failed -> Centered {
            Text(state.message, textAlign = TextAlign.Center)
            if (state.retrying) {
                Text(
                    "Se reintentará automáticamente",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onRetry) { Text("Reintentar ahora") }
            OutlinedButton(onEdit) { Text("Revisar los datos") }
            // After being refused it is clearly on.
            if (onWake != null && state.retrying) OutlinedButton(onWake) { Text("Encender el NAS") }
        }
        is NasState.Untrusted -> Centered {
            Text(
                if (state.changed) "El certificado del NAS ha cambiado" else "Certificado sin verificar",
                style = MaterialTheme.typography.titleMedium,
                color = if (state.changed) Status.bad else Color.Unspecified,
            )
            Text(
                if (state.changed) {
                    "Es normal si lo has renovado o has reinstalado TrueNAS. Si no, puede que alguien esté " +
                        "suplantando a tu NAS: no lo aceptes."
                } else {
                    "Es lo habitual en TrueNAS, que crea su propio certificado. Acéptalo solo si estás en tu red " +
                        "de casa; a partir de ahora la app exigirá siempre este mismo."
                },
                textAlign = TextAlign.Center,
            )
            Text(
                "SHA-256\n${state.certificate.sha256}\n\n${state.certificate.subject}\n" +
                    "Caduca: ${date(state.certificate.notAfterMillis)}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Button({ onTrust(state.certificate.sha256) }) { Text("Aceptar este certificado") }
        }
    }
}
