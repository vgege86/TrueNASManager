package com.vgege.nasmanager.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.ApiService
import com.vgege.nasmanager.core.api.AppStats
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.CatalogApp
import com.vgege.nasmanager.core.api.CatalogDetails
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Dependents
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.DockerImage
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.GraphKind
import com.vgege.nasmanager.core.api.History
import com.vgege.nasmanager.core.api.JobDetachedException
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.LoginException
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.MachineDevice
import com.vgege.nasmanager.core.api.NotInstallableException
import com.vgege.nasmanager.core.api.NotInstalledException
import com.vgege.nasmanager.core.api.PathEntry
import com.vgege.nasmanager.core.api.Period
import com.vgege.nasmanager.core.api.Permissions
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.Realtime
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.ShellDeniedException
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.core.api.SomeFailedException
import com.vgege.nasmanager.core.api.SystemInfo
import com.vgege.nasmanager.core.api.TemperatureRange
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.UnlockException
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.core.api.Ups
import com.vgege.nasmanager.core.api.cronJobs
import com.vgege.nasmanager.core.api.keepWake
import com.vgege.nasmanager.core.api.machineDevices
import com.vgege.nasmanager.core.api.periodicTest
import com.vgege.nasmanager.core.api.permissions
import com.vgege.nasmanager.core.api.startupTasks
import com.vgege.nasmanager.core.api.temperatures
import com.vgege.nasmanager.core.api.ups
import com.vgege.nasmanager.core.form.at
import com.vgege.nasmanager.core.rpc.CertificateInfo
import com.vgege.nasmanager.core.rpc.NoRouteException
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.core.rpc.wakeOnLan
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.core.ssh.SmartException
import com.vgege.nasmanager.core.ssh.SmartReport
import com.vgege.nasmanager.core.ssh.WakeCard
import com.vgege.nasmanager.core.ssh.WakeDeniedException
import com.vgege.nasmanager.core.ssh.enableWake
import com.vgege.nasmanager.core.ssh.readSmart
import com.vgege.nasmanager.core.ssh.readWake
import com.vgege.nasmanager.core.ssh.selfTest
import com.vgege.nasmanager.ssh.auth
import com.vgege.nasmanager.ssh.sshProblem
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.watch.withHistory
import com.vgege.nasmanager.widget.WidgetData
import com.vgege.nasmanager.widget.summary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/** A piece of the screen that loads, and fails, on its own. */
data class Section<out T>(val value: T? = null, val error: String? = null)

data class NasData(
    val info: Section<SystemInfo> = Section(),
    val alerts: Section<List<Alert>> = Section(),
    val pools: Section<List<PoolStatus>> = Section(),
    val disks: Section<List<DiskStatus>> = Section(),
    val ups: Ups? = null,
    /** By the name of the pool. */
    val forecasts: Map<String, Forecast> = emptyMap(),
    val realtime: Realtime? = null,
    val cpuHistory: List<Float> = emptyList(),
    val networkHistory: List<Float> = emptyList(),
) {
    val pendingAlerts get() = alerts.value.orEmpty().count { !it.dismissed }
}

sealed interface NasState {
    data object Connecting : NasState
    /** @param host where it was found. @param other whether that is the second address of the NAS. */
    data class Untrusted(val certificate: CertificateInfo, val changed: Boolean, val host: String? = null, val other: Boolean = false) : NasState
    /** @param retrying false when trying again without changing something is pointless. */
    data class Failed(val message: String, val retrying: Boolean) : NasState
    data class Ready(val data: NasData) : NasState
}

@OptIn(ExperimentalCoroutinesApi::class)
class NasViewModel(private val store: Store, private val usage: UsageStore? = null, private val history: SmartStore? = null) : ViewModel() {
    private class Target(val server: Server, val attempt: Int) {
        private val identity = listOf(
            attempt, server.id, server.host, server.port, server.username, server.apiKey,
            server.certificateSha256, server.readOnly, server.otherHost, server.otherPort, server.otherCertificateSha256,
        )

        override fun equals(other: Any?) = other is Target && other.identity == identity
        override fun hashCode() = identity.hashCode()
    }

    private val attempt = MutableStateFlow(0)
    private val refresh = MutableStateFlow(0)

    /** The connection in use, if any. */
    private val api = MutableStateFlow<TrueNasApi?>(null)

    private val _messages = Channel<Notice>(Channel.BUFFERED)
    val messages: Flow<Notice> = _messages.receiveAsFlow()

    /** Connected only while a screen is looking, so nothing drains the battery in the background. */
    val state: StateFlow<NasState> = combine(store.state, attempt) { app, n -> app.selected?.let { Target(it, n) } }
        .distinctUntilChanged()
        .flatMapLatest { if (it == null) flowOf(NasState.Connecting) else connection(it.server) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NasState.Connecting)

    fun reconnect() = attempt.update { it + 1 }

    /** @param other whether it is that of the second address. */
    fun trustCertificate(sha256: String, other: Boolean = false) {
        store.state.value.selected?.let { server ->
            store.updateServer(server.id) { if (other) it.copy(otherCertificateSha256 = sha256) else it.copy(certificateSha256 = sha256) }
        }
    }

    val apps = live(10_000) { apps() }

    /** Nothing while it cannot be known, such as with the apps being set up. */
    val appStats: StateFlow<Map<String, AppStats>> = api.flatMapLatest { current ->
        flow {
            while (true) {
                emit(emptyMap())
                if (current != null) emitAll(current.appStats().catch { })
                delay(15_000)
            }
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val virtualMachines = live(10_000) { virtualMachines() }
    val containers = live(10_000) { containers() }
    val services = live(15_000) { services() }
    val cronJobs = live(30_000) { cronJobs() }
    val startupTasks = live(30_000) { startupTasks() }
    val datasets = live(60_000) { datasets() }
    val jobs = live(3_000) { jobs() }
    val smbShares = live(30_000) { shares(ShareKind.SMB) }
    /** Who is using the SMB shares. */
    val smbClients = live(10_000) { smbClients() }
    val nfsShares = live(30_000) { shares(ShareKind.NFS) }
    val users = live(60_000) { users() }
    val groups = live(60_000) { groups() }
    val network = live(15_000) { network() }

    /** Each kind apart, since a restricted key may see some and not others. */
    val backups = live(5_000) { BackupKind.entries.associateWith { kind -> load { backupTasks(kind) } } }

    fun snapshots(dataset: String): Flow<Section<List<Snapshot>>> = watch(60_000) { snapshots(dataset) }

    fun history(kind: GraphKind, period: Period): Flow<Section<List<History>>> = watch(60_000) { history(kind, period) }

    fun temperatures(disk: Disk): Flow<Section<TemperatureRange>> = once { temperatures(disk.name) ?: TemperatureRange() }

    /** Through SSH, apart from the connection to TrueNAS. */
    fun smart(server: Server, disk: Disk): Flow<Section<SmartReport>> = flow {
        emit(Section())
        val now = Routes.of(server)
        val report = try {
            val read = readSmart(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, disk.name)
            history?.add(server.id, disk.serial, SmartDay(UsageStore.today(), read))
            Section(read)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Section(error = smartProblem(now, e))
        }
        emit(report)
    }.flowOn(Dispatchers.IO)

    private fun smartProblem(server: Server, e: Exception) = when (e) {
        is SmartException -> when (e.reason) {
            SmartException.Reason.Denied -> tr(R.string.your_ssh_user_x_may_not_read_smart, server.ssh.username)
            SmartException.Reason.Unsupported -> tr(R.string.this_disk_does_not_tell_its_health)
            SmartException.Reason.Refused -> tr(R.string.the_disk_refused_x, e.message.orEmpty())
        }
        is HostKeyException -> tr(R.string.open_the_console_once_to_confirm)
        else -> sshProblem(server, e)
    }

    /** Through SSH: TrueNAS does not tell. */
    fun wakeCard(server: Server, card: String): Flow<Section<WakeCard>> = flow {
        emit(Section())
        val now = Routes.of(server)
        emit(
            try {
                Section(readWake(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, card))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Section(error = wakeProblem(now, e))
            },
        )
    }.flowOn(Dispatchers.IO)

    /** Now, and each time the NAS starts. Gives why not, if that is the case. */
    suspend fun enableWake(server: Server, card: String): String? = withContext(Dispatchers.IO) {
        val now = Routes.of(server)
        try {
            enableWake(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, card)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext wakeProblem(now, e)
        }
        val name = tr(R.string.turn_on_through_the_network)
        act(tr(R.string.wake_is_on), "wake:$card") { keepWake(card, name) }
        null
    }

    private fun wakeProblem(server: Server, e: Exception) = when (e) {
        is WakeDeniedException -> tr(R.string.your_ssh_user_x_may_not_use_ethtool, server.ssh.username)
        is HostKeyException -> tr(R.string.open_the_console_once_to_confirm)
        else -> sshProblem(server, e)
    }

    /** What the disks are told to do from time to time. */
    val periodicTests = live(30_000) { cronJobs().mapNotNull { it.periodicTest } }

    /** Tells a disk to check itself, or to stop. Gives why not, if that is the case. */
    suspend fun test(server: Server, disk: Disk, test: SelfTest): String? = withContext(Dispatchers.IO) {
        val now = Routes.of(server)
        try {
            selfTest(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, disk.name, test)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            smartProblem(now, e)
        }
    }

    /** How a disk has changed since it is being looked at. */
    fun growth(server: Server, disk: Disk): SmartGrowth? = history?.let { growth(it.of(server.id)[disk.serial].orEmpty()) }

    /** What is known of every NAS, by its id, looked at while it is on screen. */
    val overview: StateFlow<Map<String, WidgetData>> = store.state.map { it.servers }.distinctUntilChanged().flatMapLatest { servers ->
        channelFlow {
            val known = MutableStateFlow(emptyMap<String, WidgetData>())
            launch { known.collect { send(it) } }
            combine(refresh, ticks(30_000)) { _, _ -> }.conflate().collect {
                loading.update { it + 1 }
                try {
                    coroutineScope {
                        servers.forEach { server ->
                            launch {
                                val data = summary(server, known.value[server.id] ?: WidgetData(), apps = true)
                                val whole = if (usage == null || history == null) data else data.withHistory(server.id, usage, history)
                                known.update { it + (server.id to whole) }
                            }
                        }
                    }
                } finally {
                    loading.update { it - 1 }
                }
            }
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun freeDisks(): Flow<Section<List<FreeDisk>>> = once { freeDisks() }

    fun devices(machine: Machine): Flow<Section<List<MachineDevice>>> = watch(30_000) { machineDevices(machine) }

    /** Not asked for again by itself, as it may be being changed. */
    fun permissions(path: String): Flow<Section<Permissions>> = api.flatMapLatest { current ->
        if (current == null) flowOf(Section()) else refresh.map { load { current.permissions(path) } }
    }.flowOn(Dispatchers.IO)

    fun dependents(dataset: Dataset): Flow<Section<List<Dependents>>> = once { dependents(dataset) }

    /** Each look makes the NAS ask on the internet. */
    val updateStatus = live(900_000) { updateStatus() }

    fun refresh() = refresh.update { it + 1 }

    private val _asked = MutableStateFlow(0)

    /** How many times the user has asked for everything to be looked at again. */
    val asked: StateFlow<Int> = _asked.asStateFlow()

    fun ask() = _asked.update { it + 1 }

    /** What is being asked to the NAS right now. */
    private val loading = MutableStateFlow(0)
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** As the user wants to see it happen, until all has been answered. */
    fun refreshAll() {
        if (_refreshing.value) return
        _refreshing.value = true
        ask()
        refresh()
        viewModelScope.launch {
            delay(600)
            withTimeoutOrNull(15_000) { loading.first { it == 0 } }
            _refreshing.value = false
        }
    }

    fun upgradeSummary(app: String): Flow<Section<UpgradeSummary>> = once { upgradeSummary(app) }

    fun catalogDetails(app: CatalogApp): Flow<Section<CatalogDetails>> = once { catalogDetails(app) }

    fun rollbackVersions(app: String): Flow<Section<List<String>>> = once { rollbackVersions(app) }

    fun unusedImages(): Flow<Section<List<DockerImage>>> = once { unusedImages() }

    /** The latest lines, oldest first. */
    fun logs(app: String, containerId: String): Flow<Section<List<String>>> = flow {
        val current = api.value ?: return@flow
        emitAll(current.appLogs(app, containerId).runningFold(emptyList<String>()) { lines, line -> (lines + line).takeLast(1_000) })
    }.map { Section(it) }
        .catch { emit(Section(error = describe(it))) }
        .conflate()
        .flowOn(Dispatchers.IO)

    /** What does not change while connected, asked for once. */
    private fun <T> once(ask: suspend TrueNasApi.() -> T): Flow<Section<T>> = api.flatMapLatest { current ->
        flow {
            emit(Section())
            if (current != null) emit(load { current.ask() })
        }
    }.flowOn(Dispatchers.IO)

    val catalog = live(600_000) { catalog() }

    // Advanced mode

    val apiServices = once { apiServices() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Section())

    private val _service = MutableStateFlow<ApiService?>(null)
    val service: StateFlow<ApiService?> = _service.asStateFlow()

    fun openService(service: ApiService?) {
        _service.value = service
    }

    /** What the open service can do. */
    val methods: StateFlow<Section<List<ApiMethod>>> = _service
        .flatMapLatest { service -> if (service == null) flowOf(Section()) else once { apiMethods(service.name) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Section())

    /** What the open service keeps, if that can be listed. */
    val contents: StateFlow<Section<List<JsonObject>>> = methods.flatMapLatest { section ->
        val reader = section.value?.let { list -> list.find { it.action == "config" && it.parameters.isEmpty() } ?: list.find { it.lists } }
        // Without permission to read it, it is not among the methods.
        if (reader == null) flowOf(Section(section.value?.let { emptyList() }, section.error)) else watch(30_000) { contents(reader) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Section())

    // Forms. Kept here because filling one in may take leaving the app, which drops the connection.

    private val _form = MutableStateFlow<FormDraft?>(null)
    val form: StateFlow<FormDraft?> = _form.asStateFlow()

    private val _answer = MutableStateFlow<Answer?>(null)
    val answer: StateFlow<Answer?> = _answer.asStateFlow()

    fun openForm(draft: FormDraft) {
        _form.value = draft
    }

    fun closeForm() {
        _form.value = null
    }

    fun closeAnswer() {
        _answer.value = null
    }

    /** Opens a form that needs something from the NAS first. */
    fun prepare(key: String, make: suspend TrueNasApi.() -> FormDraft) {
        if (key in _busy.value) return
        _busy.update { it + key }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                openForm(connected().make())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.send(Notice(describe(e), failed = true))
            } finally {
                _busy.update { it - key }
            }
        }
    }

    /** Sends a form, which stays open until it goes well. */
    fun submit(draft: FormDraft) {
        if (draft.sending != null) return
        draft.sending = ""
        draft.error = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val outcome = draft.submit(connected(), draft) { job -> draft.sending = progressText(job) }
                if (_form.value === draft) _form.value = null
                if (outcome.answer != null) _answer.value = Answer(draft.title, outcome.answer)
                _messages.send(Notice(outcome.done, outcome.failed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val problem = describe(e) { path -> draft.root.at(path)?.label }
                draft.error = problem
                // Closed meanwhile, there is no other place to say it.
                if (_form.value !== draft) _messages.send(Notice(problem, failed = true))
            } finally {
                draft.sending = null
            }
            refresh.update { it + 1 }
        }
    }

    suspend fun folder(path: String, files: Boolean): Section<List<PathEntry>> = withContext(Dispatchers.IO) { load { connected().folder(path, files) } }

    /** The connection, giving it time to come back when the app has just been returned to. */
    private suspend fun connected(): TrueNasApi =
        withTimeoutOrNull(15_000) { api.filterNotNull().first() } ?: throw JobException(tr(R.string.no_connection_to_the_nas))

    private val _busy = MutableStateFlow<Set<String>>(emptySet())

    /** What has an action under way: the keys given to [act]. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** Asks again and again while there is a connection. Keeps the last answer between one and the next. */
    private fun <T> watch(period: Long, ask: suspend TrueNasApi.() -> T): Flow<Section<T>> = api.flatMapLatest { current ->
        if (current == null) flowOf(Section()) else combine(refresh, ticks(period)) { _, _ -> }.map { load { current.ask() } }
    }.flowOn(Dispatchers.IO)

    /** The same, shared, and only while a screen shows it. */
    private fun <T> live(period: Long, ask: suspend TrueNasApi.() -> T): StateFlow<Section<T>> =
        watch(period, ask).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Section())

    /** @param key what the action is on, so that its card shows it as busy and it is not started twice. */
    fun act(done: String, key: String? = null, action: suspend TrueNasApi.() -> Unit) = act(done, setOfNotNull(key), null, action)

    /** On several things at once. */
    fun act(done: String, keys: Set<String>, action: suspend TrueNasApi.() -> Unit) = act(done, keys, null, action)

    /**
     * For what follows choosing a file: the app was not on screen, so that the connection may have been closed.
     *
     * @param onFailure cleans up, whatever went wrong.
     */
    fun actOnReturn(done: String, key: String, onFailure: () -> Unit, action: suspend TrueNasApi.() -> Unit) = act(done, setOf(key), onFailure, action)

    private fun act(done: String, keys: Set<String>, onFailure: (() -> Unit)?, action: suspend TrueNasApi.() -> Unit) {
        if (keys.any { it in _busy.value }) {
            onFailure?.invoke()
            return
        }
        _busy.update { it + keys }
        viewModelScope.launch(Dispatchers.IO) {
            val notice = try {
                val current = if (onFailure == null) api.value else withTimeoutOrNull(30_000) { api.filterNotNull().first() }
                if (current == null) {
                    onFailure?.invoke()
                    Notice(tr(R.string.no_connection_to_the_nas), failed = true)
                } else {
                    current.action()
                    Notice(done, failed = false)
                }
            } catch (e: CancellationException) {
                onFailure?.invoke()
                throw e
            } catch (e: Exception) {
                onFailure?.invoke()
                Notice(describe(e), failed = true)
            } finally {
                _busy.update { it - keys }
            }
            refresh.update { it + 1 }
            _messages.send(notice)
        }
    }

    private fun connection(server: Server): Flow<NasState> = channelFlow {
        var pause = 2_000L
        while (true) {
            send(NasState.Connecting)
            var rpc: RpcClient? = null
            // The address in use, or the one that what went wrong is of.
            var route = 0
            val failure: Throwable = try {
                val (index, client) = server.connect()
                rpc = client
                route = index
                Routes.reached(server, index)
                val current = TrueNasApi(rpc, server.readOnly)
                current.login(server.username, server.apiKey)
                api.value = current
                pause = 2_000
                coroutineScope {
                    val work = launch { observe(server, current) { send(NasState.Ready(it)) } }
                    launch { quietly { learnMacs(server.id, current.macs()) } }
                    val cause = rpc.closed.await()
                    work.cancel()
                    cause
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoRouteException) {
                route = e.index
                e.cause
            } catch (e: Exception) {
                e
            } finally {
                api.value = null
                rpc?.close()
            }
            when (failure) {
                is UntrustedCertificateException -> {
                    send(// Another way may be through something with a certificate of its own.
                        NasState.Untrusted(failure.certificate, failure.changed && (route == 0 || server.otherCertificateSha256 != null), server.by(route).host, other = route > 0))
                    return@channelFlow
                }
                // Insisting with a bad key only fills the server's audit log.
                is LoginException -> {
                    send(NasState.Failed(describe(failure), retrying = false))
                    return@channelFlow
                }
            }
            send(NasState.Failed(describe(failure), retrying = true))
            delay(pause)
            pause = (pause * 2).coerceAtMost(30_000)
        }
    }

    private fun learnMacs(id: String, macs: List<String>) {
        val known = store.state.value.servers.find { it.id == id }?.macs
        if (macs.isNotEmpty() && known != macs) store.updateServer(id) { it.copy(macs = macs) }
    }

    /** There is no answer to this, so that all there is to say is that it was sent. */
    fun wake(server: Server) {
        viewModelScope.launch(Dispatchers.IO) {
            _messages.send(wakeUp(server))
        }
    }

    private suspend fun observe(server: Server, api: TrueNasApi, publish: suspend (NasData) -> Unit) = coroutineScope {
        val data = MutableStateFlow(NasData())
        launch { data.collect { publish(it) } }
        launch { data.update { it.copy(info = load { api.systemInfo() }) } }
        launch {
            quietly {
                api.realtime().collect { sample ->
                    data.update {
                        it.copy(
                            realtime = sample,
                            cpuHistory = (it.cpuHistory + sample.cpuPercent.toFloat()).takeLast(HISTORY),
                            networkHistory = (it.networkHistory + sample.receivedPerSecond.toFloat()).takeLast(HISTORY),
                        )
                    }
                }
            }
        }
        launch { combine(refresh, ticks(60_000)) { _, _ -> }.collect { quietly { api.ups().let { ups -> data.update { it.copy(ups = ups) } } } } }
        launch { quietly { api.alertChanges().collect { refreshAlerts(api, data) } } }
        launch {
            combine(refresh, ticks(30_000)) { _, _ -> }.collect {
                coroutineScope {
                    launch { refreshAlerts(api, data) }
                    launch {
                        val pools = load { api.pools() }
                        val forecasts = pools.value?.let { foresee(server, it) }
                        data.update { it.copy(pools = pools, forecasts = forecasts ?: it.forecasts) }
                    }
                    launch { val disks = load { api.disks() }; data.update { it.copy(disks = disks) } }
                }
            }
        }
    }

    private fun foresee(server: Server, pools: List<PoolStatus>): Map<String, Forecast> {
        val spaces = pools.mapNotNull { status -> status.space?.let { status.pool.name to it } }.toMap()
        val known = usage?.add(server.id, spaces.mapValues { it.value.used }) ?: return emptyMap()
        return spaces.mapValues { (name, space) -> forecast(known.getValue(name), space.available, UsageStore.today()) }
    }

    private suspend fun refreshAlerts(api: TrueNasApi, data: MutableStateFlow<NasData>) {
        val alerts = load { api.alerts() }
        data.update { it.copy(alerts = alerts) }
    }

    private suspend fun <T> load(block: suspend () -> T): Section<T> = try {
        loading.update { it + 1 }
        Section(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Section(error = describe(e))
    } finally {
        loading.update { it - 1 }
    }

    /** For extras whose absence the screen already shows, such as live graphs with a restricted key. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun ticks(period: Long) = flow {
        while (true) {
            emit(Unit)
            delay(period)
        }
    }

    private companion object {
        const val HISTORY = 60
    }
}

/** How something the user asked for ended. */
class Notice(val text: String, val failed: Boolean)

/** Blocks. */
fun wakeUp(server: Server): Notice = try {
    wakeOnLan(server.macs)
    Notice(tr(R.string.wake_up_order_sent_it_may), failed = false)
} catch (_: java.io.IOException) {
    Notice(tr(R.string.it_could_not_be_sent_are), failed = true)
}

/** TrueNAS starts its messages with a code such as `[EFAULT]`, and then the field at fault, such as `user_create.username`. */
private val ERRNO = Regex("^\\[E[A-Z]+] (?:([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)+): )?", RegexOption.MULTILINE)

private fun clean(message: String?, label: (List<String>) -> String?) = message.orEmpty().replace(ERRNO) { match ->
    match.groupValues[1].takeIf { it.isNotEmpty() }?.let { label(it.split('.').drop(1)) }?.let { tr(R.string.problem_with, it, "") }.orEmpty()
}.trim()

/** The settings could not be saved, so that TrueNAS was left as it was. */
class NotUpdatedException(cause: Exception) : Exception(cause)

/** Runs what has to go well before updating. */
suspend fun beforeUpdating(work: suspend () -> Unit) = try {
    work()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw NotUpdatedException(e)
}

/** @param label the name on screen of the field at a path, if it is there. */
fun describe(e: Throwable, label: (List<String>) -> String? = { null }): String = when (e) {
    is NotUpdatedException -> tr(R.string.it_was_not_updated_because_the, describe(e.cause!!))
    is JobException -> clean(e.message, label)
    is NotInstallableException -> e.version?.let { tr(R.string.not_supported_here, e.title, it) } ?: tr(R.string.not_in_the_catalog, e.title)
    is SomeFailedException -> listOfNotNull(
        trn(if (e.method == "app.upgrade") R.plurals.apps_updated else R.plurals.images_deleted, e.done, e.done).takeIf { e.done > 0 },
        // All of them would not fit.
        tr(if (e.method == "app.upgrade") R.string.not_updated else R.string.not_deleted) + "\n" + e.failures.entries.take(3).joinToString("\n") { (name, why) -> "$name: ${clean(why, label).take(150)}" },
        trn(R.plurals.and_more, e.failures.size - 3, e.failures.size - 3).takeIf { e.failures.size > 3 },
    ).joinToString("\n")
    is NotInstalledException -> tr(R.string.no_longer_installed, e.name)
    is JobDetachedException -> tr(R.string.the_connection_was_lost_but_the)
    is NoRouteException -> describe(e.cause, label)
    is UnlockException -> if (e.message == "Invalid Key") tr(R.string.that_does_not_open_it) else e.message.orEmpty()
    is ShellDeniedException -> tr(R.string.your_user_cant_use_this_console)
    is UntrustedCertificateException -> tr(R.string.the_certificate_of_the_nas_has)
    is ReadOnlyException -> tr(R.string.read_only_mode_is_on_for)
    is LoginException -> when (e.reason) {
        LoginException.Reason.BAD_CREDENTIALS -> tr(R.string.wrong_user_or_api_key)
        LoginException.Reason.EXPIRED -> tr(R.string.the_api_key_has_expired_or)
        LoginException.Reason.UNSUPPORTED -> tr(R.string.the_server_does_not_support_this)
    }
    is RpcException -> when {
        e.notAuthorized -> tr(R.string.your_user_is_not_allowed_to)
        e.methodMissing -> tr(R.string.your_version_of_truenas_does_not)
        else -> clean(e.message, label)
    }
    is java.net.UnknownHostException -> tr(R.string.the_server_cant_be_found_check)
    is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
        tr(R.string.the_server_is_not_responding_are)
    is java.net.ProtocolException -> tr(R.string.the_server_does_not_offer_the)
    is SerializationException -> tr(R.string.the_app_did_not_understand_the, e.message.orEmpty().lineSequence().first().take(200))
    else -> tr(R.string.connection_lost_x, e.message ?: e.javaClass.simpleName)
}
