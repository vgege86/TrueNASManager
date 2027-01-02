package com.vgege.nasmanager.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.ApiService
import com.vgege.nasmanager.core.api.AppContainer
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DockerImage
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.core.api.PeriodicTest
import com.vgege.nasmanager.core.api.Permissions
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolLayout
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.ShellTarget
import com.vgege.nasmanager.core.api.SmbClient
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.core.api.StartupTask
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.addGroup
import com.vgege.nasmanager.core.api.attachDisk
import com.vgege.nasmanager.core.api.createPool
import com.vgege.nasmanager.core.api.deleteCronJob
import com.vgege.nasmanager.core.api.deleteMachine
import com.vgege.nasmanager.core.api.deleteStartupTask
import com.vgege.nasmanager.core.api.displayAddress
import com.vgege.nasmanager.core.api.enableCronJob
import com.vgege.nasmanager.core.api.enableStartupTask
import com.vgege.nasmanager.core.api.expandPool
import com.vgege.nasmanager.core.api.lockDataset
import com.vgege.nasmanager.core.api.removeDevice
import com.vgege.nasmanager.core.api.runCronJob
import com.vgege.nasmanager.core.api.setAcl
import com.vgege.nasmanager.core.api.setMode
import com.vgege.nasmanager.core.api.setPeriodicTest
import com.vgege.nasmanager.core.api.unlockDataset
import com.vgege.nasmanager.core.api.updatesSystem
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.data.AppSort
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.data.Routes
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.data.beforeUpdating
import com.vgege.nasmanager.data.composeDraft
import com.vgege.nasmanager.data.configureDraft
import com.vgege.nasmanager.data.containerDraft
import com.vgege.nasmanager.data.cronDraft
import com.vgege.nasmanager.data.deviceDraft
import com.vgege.nasmanager.data.installDraft
import com.vgege.nasmanager.data.machineDraft
import com.vgege.nasmanager.data.methodDraft
import com.vgege.nasmanager.data.startupDraft
import com.vgege.nasmanager.data.updateDraft
import com.vgege.nasmanager.data.vmDraft
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.discard
import com.vgege.nasmanager.files.view
import com.vgege.nasmanager.ssh.ConsoleTarget
import com.vgege.nasmanager.ssh.SshManager
import com.vgege.nasmanager.ssh.TerminalSession
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

enum class Tab(@StringRes private val title: Int, @DrawableRes val icon: Int) {
    Dashboard(R.string.dashboard, R.drawable.ic_dashboard),
    Apps(R.string.apps, R.drawable.ic_apps),
    Storage(R.string.disks, R.drawable.ic_storage),
    Console(R.string.console, R.drawable.ic_terminal),
    More(R.string.more, R.drawable.ic_more),
    ;

    val label get() = tr(title)
}

/** Where to go from outside the app. */
enum class Opening { Alerts, Apps, Files, Console, Storage, Backups }

private const val NEW = "new"

@Composable
fun Root(
    store: Store,
    ssh: SshManager,
    files: FileManager,
    documents: Documents,
    model: NasViewModel,
    onConsoleOpened: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onNotify: (Server, Boolean) -> Unit,
    onTest: (Server, Disk, SelfTest, minutes: Long?) -> Unit,
    opening: Opening?,
    onOpened: () -> Unit,
    incoming: List<Uri>,
    onPlaced: () -> Unit,
    onImport: () -> Unit,
    settings: @Composable (onBack: () -> Unit) -> Unit,
) {
    val app by store.state.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var inSettings by rememberSaveable { mutableStateOf(false) }
    val server = app.selected

    if (server == null && inSettings) {
        settings { inSettings = false }
        return
    }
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
            onSettings = { inSettings = true },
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
    var workloads by rememberSaveable { mutableStateOf(Workloads.Apps) }
    var more by rememberSaveable { mutableStateOf<MoreItem?>(null) }
    // Here, as the screen goes away whenever the app connects again.
    var dataset by rememberSaveable(server.id) { mutableStateOf<String?>(null) }
    var console by remember { mutableStateOf<TerminalSession?>(null) }
    var seeingAll by rememberSaveable { mutableStateOf(false) }

    if (opening != null) {
        LaunchedEffect(opening) {
            model.openService(null)
            inSettings = false
            seeingAll = false
            when (opening) {
                Opening.Console -> tab = Tab.Console
                Opening.Storage -> tab = Tab.Storage
                Opening.Apps -> {
                    workloads = Workloads.Apps
                    tab = Tab.Apps
                }
                Opening.Files, Opening.Alerts, Opening.Backups -> {
                    more = when (opening) {
                        Opening.Files -> MoreItem.Files
                        Opening.Backups -> MoreItem.Backups
                        else -> MoreItem.Alerts
                    }
                    tab = Tab.More
                }
            }
            onOpened()
        }
    }

    if (incoming.isNotEmpty()) {
        LaunchedEffect(incoming, server.id) {
            model.openService(null)
            inSettings = false
            seeingAll = false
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
        key(it) { FormScreen(it, model::folder, { model.submit(it) }, model::closeForm) }
        return
    }

    if (inSettings) {
        settings { inSettings = false }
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
                seeingAll = false
                tab = it
            },
            onSelect = { id ->
                model.openService(null)
                seeingAll = false
                store.update { it.copy(selectedId = id) }
            },
            onAdd = { editing = NEW },
            onEdit = { editing = server.id },
            onReboot = { model.act(tr(R.string.restarting_the_nas)) { reboot(tr(R.string.restart_requested_from_nas_manager)) } },
            onShutdown = { model.act(tr(R.string.shutting_down_the_nas)) { shutdown(tr(R.string.shutdown_requested_from_nas_manager)) } },
            onSettings = { inSettings = true },
            onSeeAll = { seeingAll = true },
            clients = model.smbClients,
        ) {
            if (seeingAll) {
                BackHandler { seeingAll = false }
                val known by model.overview.collectAsStateWithLifecycle()
                val refreshing by model.refreshing.collectAsStateWithLifecycle()
                Column {
                    Header(tr(R.string.all_your_nas)) { seeingAll = false }
                    Refreshable(refreshing, model::refreshAll) {
                        OverviewScreen(app.servers, known) { chosen ->
                            model.openService(null)
                            seeingAll = false
                            tab = Tab.Dashboard
                            store.update { it.copy(selectedId = chosen.id) }
                        }
                    }
                }
            } else if (tab == Tab.Console) {
                ConsoleScreen(
                    server = Routes.of(server),
                    sessions = sessions.filter { it.serverId == server.id },
                    selected = console,
                    snippets = app.snippets,
                    onSnippets = { list -> store.update { it.copy(snippets = list) } },
                    onSelect = { console = it },
                    textSize = app.consoleSize,
                    keepAwake = app.keepAwake,
                    onOpen = ::openConsole,
                    onClose = ssh::close,
                    onReconnect = ssh::connect,
                    onTrust = ssh::trustHost,
                    onConfigure = { editing = server.id },
                )
            } else {
                ConnectedContent(state, onTrust = { model.trustCertificate(it, (state as? NasState.Untrusted)?.other == true) }, onRetry = model::reconnect, onEdit = { editing = server.id }, onWake = if (server.macs.isEmpty()) null else ({ model.wake(server) })) { data ->
                    val refreshing by model.refreshing.collectAsStateWithLifecycle()
                    val pulled: @Composable (@Composable () -> Unit) -> Unit = { Refreshable(refreshing, model::refreshAll, it) }
                    // Another NAS starts afresh, without what was open or half chosen in this one.
                    key(server.id) {
                        when (tab) {
                            Tab.Apps -> pulled { WorkloadsTab(model, server, workloads, { workloads = it }, onOpenUrl, ::openConsole, app, store::update) }
                            Tab.Storage -> pulled { StorageScreen(data, server.readOnly, remember(model, server) { ModelDiskActions(model, server, { editing = server.id }, onTest) }, model.busy.collectAsStateWithLifecycle().value) { pool, start ->
                                if (start) {
                                    model.act(tr(R.string.check_of_x_started, pool)) { startScrub(pool) }
                                } else {
                                    model.act(tr(R.string.check_of_x_stopped, pool)) { stopScrub(pool) }
                                }
                            } }
                            Tab.More -> MoreTab(
                                model, data, server, more, onOpenUrl, { onNotify(server, it) }, { change -> store.updateServer(server.id, change) },
                                { path ->
                                    files.places[server.id] = path
                                    more = MoreItem.Files
                                },
                                documents,
                                onConfigure = { editing = server.id },
                                files = { datasets, onPermissions ->
                                    val context = LocalContext.current
                                    FilesTab(
                                        Routes.of(server), datasets, files, documents, { editing = server.id },
                                        onTrust = { print -> store.updateServer(server.id) { it.copy(ssh = it.ssh.copy(hostFingerprint = print)) } },
                                        onView = { transfer -> transfer.saved?.let { context.view(it, transfer.name) } },
                                        incoming, onPlaced, onPermissions, app.fileSort, { by -> store.update { it.copy(fileSort = by) } },
                                    )
                                },
                                editor = { EditorTab(server, files) },
                                pulled = pulled,
                                datasets = { list, busy, onPermissions ->
                                    val actions = remember(model, server.id) {
                                        ModelDatasetActions(model, onPermissions) { path ->
                                            files.places[server.id] = path
                                            more = MoreItem.Files
                                        }
                                    }
                                    DatasetsScreen(
                                        list, busy, server.readOnly, app.datasetTree, { tree -> store.update { it.copy(datasetTree = tree) } },
                                        dataset, { dataset = it }, actions,
                                    )
                                },
                            ) {
                                dataset = null
                                if (it == MoreItem.Machines) {
                                    workloads = Workloads.Machines
                                    tab = Tab.Apps
                                } else {
                                    more = it
                                }
                            }
                            else -> pulled {
                                DashboardScreen(
                                    data, app.compact, app.cards, { on -> store.update { it.copy(compact = on) } }, { cards -> store.update { it.copy(cards = cards) } },
                                ) { more = MoreItem.Alerts; tab = Tab.More }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class Workloads(@StringRes private val title: Int) {
    Apps(R.string.apps), Catalog(R.string.catalog), Machines(R.string.vms_and_containers);

    val label get() = tr(title)
}

/** Apps, those that could be installed, and the machines next to them. */
@Composable
private fun WorkloadsTab(
    model: NasViewModel,
    server: Server,
    section: Workloads,
    onSection: (Workloads) -> Unit,
    onOpenUrl: (String) -> Unit,
    onConsole: (ConsoleTarget) -> Unit,
    app: AppState,
    onSettings: ((AppState) -> AppState) -> Unit,
) {
    val readOnly = server.readOnly
    var devicesOf by rememberSaveable { mutableStateOf<String?>(null) }
    val busy by model.busy.collectAsStateWithLifecycle()
    Column {
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Workloads.entries.forEach { FilterChip(it == section, { onSection(it) }, { Text(it.label) }) }
        }
        if (section == Workloads.Catalog) {
            val catalog by model.catalog.collectAsStateWithLifecycle()
            CatalogScreen(
                catalog, busy, readOnly,
                onInstall = { app -> model.prepare(catalogKey(app)) { installDraft(app) } },
                onCompose = { model.openForm(composeDraft()) },
                app.appIcons, { on -> onSettings { it.copy(appIcons = on) } }, model::catalogDetails, onOpenUrl,
            )
        } else if (section == Workloads.Machines) {
            val virtualMachines by model.virtualMachines.collectAsStateWithLifecycle()
            val containers by model.containers.collectAsStateWithLifecycle()
            val open = (virtualMachines.value.orEmpty() + containers.value.orEmpty()).find { machineKey(it) == devicesOf }
            if (open != null) {
                val devices by remember(model, devicesOf) { model.devices(open) }.collectAsStateWithLifecycle(Section())
                DevicesScreen(
                    open, devices, machineKey(open) in busy, readOnly,
                    onAdd = { kind -> model.prepare(machineKey(open)) { deviceDraft(open, kind) } },
                    onRemove = { device, withDisk -> model.act(tr(R.string.changes_saved), machineKey(open)) { removeDevice(open, device, withDisk) } },
                ) { devicesOf = null }
            } else MachinesScreen(
                virtualMachines, containers, busy, readOnly,
                remember(model, server) { ModelMachineActions(model, server, onOpenUrl) },
                onShell = { onConsole(ConsoleTarget(it.name, ShellTarget.Guest(it))) },
                onDevices = { devicesOf = machineKey(it) },
            )
        } else {
            val apps by model.apps.collectAsStateWithLifecycle()
            val stats by model.appStats.collectAsStateWithLifecycle()
            val round by model.asked.collectAsStateWithLifecycle()
            AppsScreen(
                apps, busy, readOnly, stats, app.appSort, app.appIcons,
                remember(model, server) { ModelAppActions(model, onSettings, { onOpenUrl(Routes.url(server, it)) }, onConsole) }, round,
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
    onServer: ((Server) -> Server) -> Unit,
    onFolder: (String) -> Unit,
    documents: Documents,
    onConfigure: () -> Unit,
    files: @Composable (List<Dataset>?, onPermissions: (String) -> Unit) -> Unit,
    editor: @Composable () -> Unit,
    pulled: @Composable (@Composable () -> Unit) -> Unit,
    datasets: @Composable (Section<List<Dataset>>, busy: Set<String>, onPermissions: (String) -> Unit) -> Unit,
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
    var permissionsOf by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        Header(service?.name ?: item.label, back)
        // The files are not asked for as the rest.
        val frame = if (item == MoreItem.Files) { inside: @Composable () -> Unit -> inside() } else pulled
        frame { when (item) {
            MoreItem.Alerts -> AlertsScreen(
                data, readOnly, server.notify, onNotify,
                onDismissAlert = { alert -> model.act(tr(R.string.alert_dismissed)) { dismissAlert(alert.uuid) } },
                onRestore = { alert -> model.act(tr(R.string.alert_restored)) { restoreAlert(alert.uuid) } },
                server.notifyUpdates, { on -> onServer { it.copy(notifyUpdates = on) } },
                server.watchDisks.takeIf { server.ssh.ready }, { on -> onServer { it.copy(watchDisks = on) } },
            )
            MoreItem.History -> HistoryScreen(data.disks.value.orEmpty().map { it.disk }, model::history)
            MoreItem.Datasets -> {
                val list by model.datasets.collectAsStateWithLifecycle()
                datasets(list, busy) { permissionsOf = it }
            }
            MoreItem.Files -> {
                val list by model.datasets.collectAsStateWithLifecycle()
                files(list.value) { permissionsOf = it }
            }
            // It is next to the apps.
            MoreItem.Machines -> Unit
            MoreItem.Tasks -> {
                val cron by model.cronJobs.collectAsStateWithLifecycle()
                val startup by model.startupTasks.collectAsStateWithLifecycle()
                if (NEW_CRON in busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                TasksScreen(cron, startup, busy, readOnly, remember(model) { ModelTaskActions(model) })
            }
            MoreItem.Config -> {
                val context = LocalContext.current.applicationContext
                ConfigScreen(CONFIG_KEY in busy) { secrets ->
                    documents.create(configFileName(server.name, data.info.value?.version, secrets, LocalDate.now())) { uri ->
                        model.actOnReturn(tr(R.string.configuration_saved), CONFIG_KEY, { context.discard(uri) }) {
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
                                model.actOnReturn(tr(R.string.configuration_saved_and_update_under_way), UPDATE_KEY, { if (!saved) context.discard(uri) }) {
                                    beforeUpdating {
                                        (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { saveConfig(true, it) }
                                    }
                                    saved = true
                                    installUpdate(reboot, accepted)
                                }
                            }
                        } else {
                            model.act(tr(R.string.update_under_way), UPDATE_KEY) { installUpdate(reboot, accepted) }
                        }
                    },
                    onReboot = { model.act(tr(R.string.restarting_the_nas)) { reboot(tr(R.string.restart_after_updating_requested_from_nas)) } },
                    onCheck = model::refresh,
                    onOpenUrl = onOpenUrl,
                )
            }
            MoreItem.Shares -> {
                val smb by model.smbShares.collectAsStateWithLifecycle()
                val nfs by model.nfsShares.collectAsStateWithLifecycle()
                val services by model.services.collectAsStateWithLifecycle()
                val datasets by model.datasets.collectAsStateWithLifecycle()
                val clients by model.smbClients.collectAsStateWithLifecycle()
                SharesScreen(
                    mapOf(ShareKind.SMB to smb, ShareKind.NFS to nfs), services.value.orEmpty(), datasets.value.orEmpty(),
                    busy, readOnly, remember(model) { ModelShareActions(model) }, clients,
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
                NetworkScreen(network, busy, readOnly, remember(model, server) { ModelWakeActions(model, server, onConfigure) }) { old, new -> model.act(tr(R.string.network_updated), NETWORK_KEY) { updateNetwork(old, new) } }
            }
            MoreItem.Services -> {
                val services by model.services.collectAsStateWithLifecycle()
                ServicesScreen(
                    services, busy, readOnly,
                    onControl = { service, action ->
                        val name = serviceName(service.service)
                        val done = when (action) {
                            ServiceAction.START -> tr(R.string.x_started, name)
                            ServiceAction.STOP -> tr(R.string.x_stopped_x_detenido, name)
                            ServiceAction.RESTART -> tr(R.string.x_restarted, name)
                        }
                        model.act(done, serviceKey(service)) { controlService(service.service, action) }
                    },
                    onAutostart = { service, enable ->
                        val name = serviceName(service.service)
                        val done = if (enable) tr(R.string.x_will_start_with_the_nas, name) else tr(R.string.x_will_no_longer_start_with, name)
                        model.act(done, serviceKey(service)) { setServiceAutostart(service, enable) }
                    },
                )
            }
            MoreItem.Snapshots -> {
                val datasets by model.datasets.collectAsStateWithLifecycle()
                SnapshotsScreen(datasets, model::snapshots, busy, readOnly, remember(model) { ModelSnapshotActions(model) }, onFolder)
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
                JobsScreen(jobs, readOnly) { job -> model.act(tr(R.string.task_cancelled)) { abortJob(job.id) } }
            }
        } }
    }
    if (item == MoreItem.Files) editor()
    permissionsOf?.let { path ->
        val permissions by remember(model, path) { model.permissions(path) }.collectAsStateWithLifecycle(Section())
        val users by model.users.collectAsStateWithLifecycle()
        val groups by model.groups.collectAsStateWithLifecycle()
        // On top, so that what is below stays where it was.
        Surface(Modifier.fillMaxSize()) {
            PermissionsScreen(
                path, permissions, users.value.orEmpty(), groups.value.orEmpty(), permissionsKey(path) in busy, readOnly,
                onSave = { current, access, owners ->
                    model.act(tr(R.string.permissions_changed), permissionsKey(path)) {
                        if (current.type == Permissions.Type.DISABLED) setMode(path, current.modeWith(access), owners) else setAcl(path, current.entriesWith(access), owners)
                    }
                },
            ) { permissionsOf = null }
        }
    }
}

private class ModelServiceActions(private val model: NasViewModel, private val service: ApiService) : ServiceActions {
    override fun open(method: ApiMethod, known: Map<String, JsonElement>) = model.openForm(methodDraft(method, known))

    override fun update(method: ApiMethod, id: JsonElement?, current: JsonObject) =
        // What does not say what it takes is filled in by hand.
        model.openForm(updateDraft(method, id, if (id == null) service.name else entryTitle(current), current) ?: methodDraft(method))

    override fun delete(method: ApiMethod, id: JsonElement, title: String) =
        model.act(tr(R.string.x_deleted, title), "${service.name}:$title") { callMethod(method, listOf(id)) }
}

private class ModelAppActions(
    private val model: NasViewModel,
    private val onSettings: ((AppState) -> AppState) -> Unit,
    private val onOpenUrl: (String) -> Unit,
    private val onConsole: (ConsoleTarget) -> Unit,
) : AppActions {
    override fun act(app: NasApp, action: AppAction) {
        val done = when (action) {
            AppAction.Start -> tr(R.string.x_is_running, app.title)
            AppAction.Stop -> tr(R.string.x_has_stopped, app.title)
            AppAction.Restart -> tr(R.string.x_has_restarted, app.title)
            AppAction.Redeploy -> tr(R.string.x_has_been_redeployed, app.title)
            AppAction.Upgrade -> tr(R.string.x_has_been_updated, app.title)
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
    }

    override fun open(url: String) = onOpenUrl(url)
    override fun shell(app: NasApp, container: AppContainer) = onConsole(ConsoleTarget(app.title, ShellTarget.App(app.name, container.id)))
    override fun configure(app: NasApp) = model.prepare(appKey(app.name)) { configureDraft(app.name, app.title, app.custom) }

    override fun delete(app: NasApp, withData: Boolean) =
        model.act(tr(R.string.x_has_been_deleted, app.title), appKey(app.name)) { deleteApp(app.name, withData) }

    override fun upgrade(apps: List<NasApp>) =
        model.act(trn(R.plurals.apps_updated, apps.size, apps.size), apps.map { appKey(it.name) }.toSet()) { upgradeApps(apps.map { it.name }) }

    override fun rollback(app: NasApp, version: String, withData: Boolean) =
        model.act(tr(R.string.x_is_back_to_x, app.title, version), appKey(app.name)) { rollbackApp(app.name, version, withData) }

    override fun deleteImages(images: List<DockerImage>) =
        model.act(trn(R.plurals.images_deleted, images.size, images.size), IMAGES) { deleteImages(images) }

    override fun sort(by: AppSort) {
        onSettings { it.copy(appSort = by) }
        // Choosing the same one sorts them again.
        model.ask()
    }

    override fun icons(show: Boolean) = onSettings { it.copy(appIcons = show) }
    override fun logs(app: NasApp, container: AppContainer) = model.logs(app.name, container.id)
    override fun upgradeSummary(app: NasApp) = model.upgradeSummary(app.name)
    override fun rollbackVersions(app: NasApp) = model.rollbackVersions(app.name)
    override fun unusedImages() = model.unusedImages()
}

private class ModelWakeActions(private val model: NasViewModel, private val server: Server, private val onConfigure: () -> Unit) : WakeActions {
    override val sshReady get() = server.ssh.ready
    override fun configureSsh() = onConfigure()
    override fun state(card: String) = model.wakeCard(server, card)
    override suspend fun enable(card: String) = model.enableWake(server, card)
}

private class ModelDiskActions(
    private val model: NasViewModel, private val server: Server, private val onConfigure: () -> Unit,
    private val onTest: (Server, Disk, SelfTest, Long?) -> Unit,
) : DiskActions {
    override fun free() = model.freeDisks()

    override fun replace(pool: Pool, old: Vdev, new: FreeDisk) =
        model.act(tr(R.string.x_is_now_in_x_the, new.name, pool.name), poolKey(pool)) { replaceDisk(pool, old, new) }

    override fun offline(pool: Pool, disk: Vdev) = model.act(tr(R.string.x_taken_out_of_x, disk.disk ?: tr(R.string.the_disk), pool.name), poolKey(pool)) { offlineDisk(pool, disk) }
    override fun online(pool: Pool, disk: Vdev) = model.act(tr(R.string.x_is_back_online, disk.disk ?: tr(R.string.the_disk)), poolKey(pool)) { onlineDisk(pool, disk) }

    override fun create(name: String, layout: PoolLayout, groups: List<List<FreeDisk>>) =
        model.act(tr(R.string.the_pool_x_is_ready, name), NEW_POOL) { createPool(name, layout, groups) }

    override fun addGroup(pool: Pool, layout: PoolLayout, disks: List<FreeDisk>) = grow(pool) { addGroup(pool, layout, disks) }
    override fun attach(pool: Pool, group: Vdev, disk: FreeDisk) = grow(pool) { attachDisk(pool, group, disk) }
    override fun expand(pool: Pool) = grow(pool) { expandPool(pool) }
    private fun grow(pool: Pool, action: suspend TrueNasApi.() -> Unit) = model.act(tr(R.string.x_has_been_expanded, pool.name), poolKey(pool), action)

    override fun temperatures(disk: Disk) = model.temperatures(disk)
    override val sshReady get() = server.ssh.ready
    override fun configureSsh() = onConfigure()
    override fun smart(disk: Disk) = model.smart(server, disk)
    override val mayTest get() = !server.readOnly
    override suspend fun test(disk: Disk, test: SelfTest, minutes: Long?) = model.test(server, disk, test).also { if (it == null) onTest(server, disk, test, minutes) }
    override val periodic get() = model.periodicTests
    override fun setPeriodic(test: PeriodicTest?) {
        val name = when (test) {
            null -> ""
            PeriodicTest.SHORT -> tr(R.string.short_test_of_the_disks)
            PeriodicTest.LONG -> tr(R.string.long_test_of_the_disks)
        }
        model.act(tr(if (test == null) R.string.periodic_test_off else R.string.periodic_test_on), PERIODIC_TEST) { setPeriodicTest(test, name) }
    }
    override fun growth(disk: Disk) = model.growth(server, disk)
}

private class ModelMachineActions(private val model: NasViewModel, private val server: Server, private val onOpenUrl: (String) -> Unit) : MachineActions {
    override fun control(machine: Machine, action: MachineAction) {
        val done = when (action) {
            MachineAction.Start, MachineAction.Resume -> tr(R.string.x_is_running, machine.name)
            MachineAction.Stop -> tr(R.string.x_has_been_told_to_shut, machine.name)
            MachineAction.ForceStop -> tr(R.string.x_has_been_shut_down, machine.name)
            MachineAction.Restart -> tr(R.string.x_has_restarted, machine.name)
            MachineAction.Suspend -> tr(R.string.x_is_paused, machine.name)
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
    }

    override fun createVm() = model.prepare(NEW_VM) { vmDraft() }
    override fun createContainer() = model.prepare(NEW_CONTAINER) { containerDraft() }
    override fun edit(machine: Machine) = model.prepare(machineKey(machine)) { machineDraft(machine) }

    override fun delete(machine: Machine, withData: Boolean) =
        model.act(tr(R.string.x_has_been_deleted, machine.name), machineKey(machine)) { deleteMachine(machine, withDisks = withData, withSnapshots = withData) }

    override fun display(machine: Machine) = model.act(tr(R.string.opening_the_display), machineKey(machine)) {
        val now = Routes.of(server)
        val host = if (':' in now.host) "[${now.host}]" else now.host
        val address = displayAddress(machine, if (now.port == 443) host else "$host:${now.port}")
        withContext(Dispatchers.Main) { onOpenUrl(address) }
    }
}

private class ModelTaskActions(private val model: NasViewModel) : TaskActions {
    override fun edit(job: CronJob?) = model.prepare(job?.let(::taskKey) ?: NEW_CRON) { cronDraft(job) }
    override fun edit(task: StartupTask?) = model.openForm(startupDraft(task))
    override fun run(job: CronJob) = model.act(tr(R.string.x_has_finished, taskName(job)), taskKey(job)) { runCronJob(job) }

    override fun enable(job: CronJob, enable: Boolean) =
        model.act(tr(if (enable) R.string.x_resumed else R.string.x_paused, taskName(job)), taskKey(job)) { enableCronJob(job, enable) }

    override fun enable(task: StartupTask, enable: Boolean) =
        model.act(tr(if (enable) R.string.x_resumed else R.string.x_paused, taskName(task)), taskKey(task)) { enableStartupTask(task, enable) }

    override fun delete(job: CronJob) = model.act(tr(R.string.x_deleted_x_eliminada, taskName(job)), taskKey(job)) { deleteCronJob(job) }
    override fun delete(task: StartupTask) = model.act(tr(R.string.x_deleted_x_eliminada, taskName(task)), taskKey(task)) { deleteStartupTask(task) }
}

private class ModelDatasetActions(
    private val model: NasViewModel,
    private val onPermissions: (String) -> Unit,
    private val onFiles: (String) -> Unit,
) : DatasetActions {
    override fun files(dataset: Dataset) {
        dataset.path?.let(onFiles)
    }

    override fun permissions(dataset: Dataset) {
        dataset.path?.let(onPermissions)
    }

    override fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?) =
        model.act(tr(R.string.x_created, name), "dataset:new") { createDataset(name, purpose, quota, compression) }

    override fun update(dataset: Dataset, quota: Long?, compression: String?) =
        model.act(tr(R.string.x_updated, dataset.id), datasetKey(dataset.id)) { updateDataset(dataset, quota, compression) }

    override fun delete(dataset: Dataset) = model.act(tr(R.string.x_deleted_x_borrado, dataset.id), datasetKey(dataset.id)) { deleteDataset(dataset) }

    override fun unlock(dataset: Dataset, secret: String) = model.act(tr(R.string.x_is_unlocked, dataset.id), datasetKey(dataset.id)) { unlockDataset(dataset, secret) }
    override fun lock(dataset: Dataset, force: Boolean) = model.act(tr(R.string.x_is_locked, dataset.id), datasetKey(dataset.id)) { lockDataset(dataset, force) }

    override fun dependents(dataset: Dataset) = model.dependents(dataset)
}

private class ModelSnapshotActions(private val model: NasViewModel) : SnapshotActions {
    override fun create(dataset: String, name: String, recursive: Boolean) =
        model.act(tr(R.string.snapshot_created), snapshotKey(dataset)) { createSnapshot(dataset, name, recursive) }

    override fun rollback(snapshot: Snapshot, destroyNewer: Boolean) =
        model.act(tr(R.string.x_restored, snapshot.dataset), snapshotKey(snapshot.dataset)) { rollbackSnapshot(snapshot.id, destroyNewer) }

    override fun delete(snapshot: Snapshot) =
        model.act(tr(R.string.snapshot_deleted), snapshotKey(snapshot.dataset)) { deleteSnapshot(snapshot.id) }

    override fun clone(snapshot: Snapshot, newDataset: String) =
        model.act(tr(R.string.copied_to_x, newDataset), snapshotKey(snapshot.dataset)) { cloneSnapshot(snapshot.id, newDataset) }
}

private class ModelShareActions(private val model: NasViewModel) : ShareActions {
    override fun enable(share: Share, enable: Boolean) =
        model.act(if (enable) tr(R.string.x_enabled, share.name) else tr(R.string.x_disabled, share.name), shareKey(share)) { setShareEnabled(share, enable) }

    override fun delete(share: Share) = model.act(tr(R.string.x_is_no_longer_shared, share.name), shareKey(share)) { deleteShare(share) }

    override fun create(share: NewShare) = model.act(tr(R.string.shared_folder), newShareKey(share.kind)) {
        val path = share.path ?: createDataset(share.dataset, share.kind)
        when (share.kind) {
            ShareKind.SMB -> createSmbShare(share.name, path)
            ShareKind.NFS -> createNfsShare(path, share.networks, share.readOnly)
        }
    }

    override fun startService(service: NasService) =
        model.act(tr(R.string.x_started, serviceName(service.service)), serviceKey(service)) { controlService(service.service, ServiceAction.START) }
}

private class ModelUserActions(private val model: NasViewModel) : UserActions {
    override fun create(username: String, fullName: String, password: String, smb: Boolean) =
        model.act(tr(R.string.user_x_created, username), "user:new") { createUser(username, fullName, password, smb) }

    override fun setPassword(user: NasUser, password: String) =
        model.act(tr(R.string.password_of_x_changed, user.username), userKey(user)) { setPassword(user, password) }

    override fun setLocked(user: NasUser, locked: Boolean) =
        model.act(if (locked) tr(R.string.x_locked, user.username) else tr(R.string.x_unlocked, user.username), userKey(user)) { setUserLocked(user, locked) }

    override fun setGroups(user: NasUser, groups: Set<Long>) =
        model.act(tr(R.string.groups_of_x_saved, user.username), userKey(user)) { setUserGroups(user, groups) }

    override fun delete(user: NasUser) = model.act(tr(R.string.x_deleted_x_eliminado, user.username), userKey(user)) { deleteUser(user) }

    override fun createGroup(name: String) = model.act(tr(R.string.group_x_created, name), "group:new") { createGroup(name) }

    override fun deleteGroup(group: NasGroup) = model.act(tr(R.string.group_x_deleted, group.name), groupKey(group)) { deleteGroup(group) }
}

private class ModelBackupActions(private val model: NasViewModel) : BackupActions {
    override fun run(task: BackupTask) =
        model.act(if (task.kind == BackupKind.SNAPSHOT) tr(R.string.snapshot_requested) else tr(R.string.backup_under_way), backupKey(task)) { runBackup(task) }

    override fun stop(task: BackupTask, job: Long) = model.act(tr(R.string.backup_stopped), backupKey(task)) { abortJob(job) }

    override fun enable(task: BackupTask, enable: Boolean) =
        model.act(if (enable) tr(R.string.x_resumed, task.name) else tr(R.string.x_paused, task.name), backupKey(task)) { setBackupEnabled(task, enable) }

    override fun delete(task: BackupTask) = model.act(tr(R.string.x_deleted_x_eliminada, task.name), backupKey(task)) { deleteBackup(task) }

    override fun plan(plan: SnapshotPlan) = model.act(tr(R.string.snapshots_scheduled), "backup:new") { createSnapshotTask(plan) }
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
    onReboot: () -> Unit,
    onShutdown: () -> Unit,
    onSettings: () -> Unit = {},
    onSeeAll: () -> Unit = {},
    clients: Flow<Section<List<SmbClient>>> = emptyFlow(),
    content: @Composable () -> Unit,
) {
    var serverMenu by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }
    var power by remember { mutableStateOf<Power?>(null) }
    val pendingAlerts = (state as? NasState.Ready)?.data?.pendingAlerts ?: 0
    // In a tablet, or a phone on its side, the height is what is scarce.
    val wide = LocalConfiguration.current.let { it.screenWidthDp >= 600 }
    val icon: @Composable (Tab) -> Unit = { entry ->
        BadgedBox({ if (entry == Tab.More && pendingAlerts > 0) Badge { Text("$pendingAlerts") } }) { Icon(painterResource(entry.icon), null) }
    }

    Row {
        if (wide) {
            NavigationRail {
                Tab.entries.forEach { entry -> NavigationRailItem(entry == tab, { onTab(entry) }, { icon(entry) }, label = { Text(entry.label) }) }
            }
        }
        Scaffold(
            Modifier.weight(1f).then(if (wide) Modifier.consumeWindowInsets(NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start)) else Modifier),
            topBar = {
                TopAppBar(
                    title = {
                        Row(Modifier.clickable { serverMenu = true }, verticalAlignment = Alignment.CenterVertically) {
                            Text(server.name, maxLines = 1)
                            Icon(painterResource(R.drawable.ic_expand), tr(R.string.switch_nas))
                            DropdownMenu(serverMenu, { serverMenu = false }) {
                                app.servers.forEach {
                                    DropdownMenuItem({ Text(it.name) }, { serverMenu = false; onSelect(it.id) })
                                }
                                if (app.servers.size > 1) DropdownMenuItem({ Text(tr(R.string.see_them_all)) }, { serverMenu = false; onSeeAll() })
                                DropdownMenuItem({ Text(tr(R.string.add_another_nas)) }, { serverMenu = false; onAdd() })
                            }
                        }
                    },
                    actions = {
                        Box {
                            IconAction(R.drawable.ic_more, tr(R.string.more_options)) { optionsMenu = true }
                            DropdownMenu(optionsMenu, { optionsMenu = false }) {
                                DropdownMenuItem({ Text(tr(R.string.edit_this_nas)) }, { optionsMenu = false; onEdit() })
                                DropdownMenuItem({ Text(tr(R.string.settings_of_the_app)) }, { optionsMenu = false; onSettings() })
                                if (state is NasState.Ready && !server.readOnly) {
                                    DropdownMenuItem({ Text(tr(R.string.restart_the_nas)) }, { optionsMenu = false; power = Power.Reboot })
                                    DropdownMenuItem(
                                        { Text(tr(R.string.shut_down_the_nas), color = Status.bad) },
                                        { optionsMenu = false; power = Power.Shutdown },
                                    )
                                }
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (!wide) NavigationBar {
                    Tab.entries.forEach { entry ->
                        NavigationBarItem(selected = entry == tab, onClick = { onTab(entry) }, label = { Text(entry.label) }, icon = { icon(entry) })
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) { content() }
        }
        }

        // Asked for only when it matters. Without an answer, or without permission for it, nothing is said.
        val using = if (power == null) "" else {
            val now by remember(clients) { clients }.collectAsStateWithLifecycle(Section())
            now.value.orEmpty().takeIf { it.isNotEmpty() }?.let { "\n\n" + tr(R.string.in_use_now_by_x, it.joinToString { client -> "${client.user} (${client.address})" }) }.orEmpty()
        }
        when (power) {
            Power.Reboot -> Confirm(
                tr(R.string.restart_x, server.name),
                tr(R.string.backups_apps_and_connections_in_progress) + using,
                tr(R.string.restart), dangerous = true, onDismiss = { power = null }, onConfirm = onReboot,
            )
            Power.Shutdown -> Confirm(
                tr(R.string.shut_down_x, server.name),
                tr(R.string.you_wont_be_able_to_turn) + using,
                tr(R.string.shut_down), dangerous = true, onDismiss = { power = null }, onConfirm = onShutdown,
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
                    tr(R.string.it_will_try_again_automatically),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onRetry) { Text(tr(R.string.try_again_now)) }
            OutlinedButton(onEdit) { Text(tr(R.string.check_the_details)) }
            // After being refused it is clearly on.
            if (onWake != null && state.retrying) OutlinedButton(onWake) { Text(tr(R.string.turn_on_the_nas)) }
        }
        is NasState.Untrusted -> Centered {
            Text(
                if (state.changed) tr(R.string.the_certificate_of_the_nas_has_changed) else tr(R.string.unverified_certificate),
                style = MaterialTheme.typography.titleMedium,
                color = if (state.changed) Status.bad else Color.Unspecified,
            )
            Text(
                if (state.changed) {
                    tr(R.string.this_is_normal_if_you_have)
                } else if (state.other) {
                    tr(R.string.it_is_that_of_the_second)
                } else {
                    tr(R.string.this_is_usual_in_truenas_which)
                },
                textAlign = TextAlign.Center,
            )
            Text(
                listOfNotNull(state.host, "SHA-256", state.certificate.sha256, "", state.certificate.subject, tr(R.string.expires_x, date(state.certificate.notAfterMillis))).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Button({ onTrust(state.certificate.sha256) }) { Text(tr(R.string.accept_this_certificate)) }
        }
    }
}
