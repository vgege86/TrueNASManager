package com.vgege.nasmanager.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.JobDetachedException
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.LoginException
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.Realtime
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.ShellDeniedException
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.core.api.SystemInfo
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.core.rpc.CertificateInfo
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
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

/** A piece of the screen that loads, and fails, on its own. */
data class Section<out T>(val value: T? = null, val error: String? = null)

data class NasData(
    val info: Section<SystemInfo> = Section(),
    val alerts: Section<List<Alert>> = Section(),
    val pools: Section<List<PoolStatus>> = Section(),
    val disks: Section<List<DiskStatus>> = Section(),
    val realtime: Realtime? = null,
    val cpuHistory: List<Float> = emptyList(),
    val networkHistory: List<Float> = emptyList(),
) {
    val pendingAlerts get() = alerts.value.orEmpty().count { !it.dismissed }
}

sealed interface NasState {
    data object Connecting : NasState
    data class Untrusted(val certificate: CertificateInfo, val changed: Boolean) : NasState
    /** @param retrying false when trying again without changing something is pointless. */
    data class Failed(val message: String, val retrying: Boolean) : NasState
    data class Ready(val data: NasData) : NasState
}

@OptIn(ExperimentalCoroutinesApi::class)
class NasViewModel(private val store: Store) : ViewModel() {
    private class Target(val server: Server, val attempt: Int) {
        private val identity = listOf(
            attempt, server.id, server.host, server.port, server.username, server.apiKey,
            server.certificateSha256, server.readOnly,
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

    fun trustCertificate(sha256: String) {
        store.state.value.selected?.let { server ->
            store.updateServer(server.id) { it.copy(certificateSha256 = sha256) }
        }
    }

    val apps = live(10_000) { apps() }
    val virtualMachines = live(10_000) { virtualMachines() }
    val containers = live(10_000) { containers() }
    val services = live(15_000) { services() }
    val datasets = live(60_000) { datasets() }
    val jobs = live(3_000) { jobs() }
    val smbShares = live(30_000) { shares(ShareKind.SMB) }
    val nfsShares = live(30_000) { shares(ShareKind.NFS) }
    val users = live(60_000) { users() }
    val groups = live(60_000) { groups() }
    val network = live(15_000) { network() }

    /** Each kind apart, since a restricted key may see some and not others. */
    val backups = live(5_000) { BackupKind.entries.associateWith { kind -> load { backupTasks(kind) } } }

    fun snapshots(dataset: String): Flow<Section<List<Snapshot>>> = watch(60_000) { snapshots(dataset) }

    fun upgradeSummary(app: String): Flow<Section<UpgradeSummary>> = flow {
        val current = api.value ?: return@flow
        emit(load { current.upgradeSummary(app) })
    }.flowOn(Dispatchers.IO)

    /** The latest lines, oldest first. */
    fun logs(app: String, containerId: String): Flow<Section<List<String>>> = flow {
        val current = api.value ?: return@flow
        emitAll(current.appLogs(app, containerId).runningFold(emptyList<String>()) { lines, line -> (lines + line).takeLast(1_000) })
    }.map { Section(it) }
        .catch { emit(Section(error = describe(it))) }
        .conflate()
        .flowOn(Dispatchers.IO)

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
    fun act(done: String, key: String? = null, action: suspend TrueNasApi.() -> Unit) {
        if (key != null) {
            if (key in _busy.value) return
            _busy.update { it + key }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val notice = try {
                val current = api.value
                if (current == null) {
                    Notice("Sin conexión con el NAS", failed = true)
                } else {
                    current.action()
                    Notice(done, failed = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Notice(describe(e), failed = true)
            } finally {
                if (key != null) _busy.update { it - key }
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
            val failure: Throwable = try {
                rpc = RpcClient.connect(server.host, server.port, server.certificateSha256)
                val current = TrueNasApi(rpc, server.readOnly)
                current.login(server.username, server.apiKey)
                api.value = current
                pause = 2_000
                coroutineScope {
                    val work = launch { observe(current) { send(NasState.Ready(it)) } }
                    val cause = rpc.closed.await()
                    work.cancel()
                    cause
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            } finally {
                api.value = null
                rpc?.close()
            }
            when (failure) {
                is UntrustedCertificateException -> {
                    send(NasState.Untrusted(failure.certificate, failure.changed))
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

    private suspend fun observe(api: TrueNasApi, publish: suspend (NasData) -> Unit) = coroutineScope {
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
        launch { quietly { api.alertChanges().collect { refreshAlerts(api, data) } } }
        launch {
            combine(refresh, ticks(30_000)) { _, _ -> }.collect {
                coroutineScope {
                    launch { refreshAlerts(api, data) }
                    launch { val pools = load { api.pools() }; data.update { it.copy(pools = pools) } }
                    launch { val disks = load { api.disks() }; data.update { it.copy(disks = disks) } }
                }
            }
        }
    }

    private suspend fun refreshAlerts(api: TrueNasApi, data: MutableStateFlow<NasData>) {
        val alerts = load { api.alerts() }
        data.update { it.copy(alerts = alerts) }
    }

    private suspend fun <T> load(block: suspend () -> T): Section<T> = try {
        Section(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Section(error = describe(e))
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

/** TrueNAS starts its messages with a code such as `[EFAULT]`, and then the field at fault, such as `user_create.username`. */
private val ERRNO = Regex("^\\[E[A-Z]+] ([a-z0-9_]+(\\.[a-z0-9_]+)+: )?", RegexOption.MULTILINE)

private fun clean(message: String?) = message.orEmpty().replace(ERRNO, "").trim()

fun describe(e: Throwable): String = when (e) {
    is JobException -> clean(e.message)
    is JobDetachedException -> "Se ha perdido la conexión, pero la tarea sigue en el NAS"
    is ShellDeniedException -> "Tu usuario no puede usar esta consola. En TrueNAS necesita un privilegio con «Web Shell» activado"
    is UntrustedCertificateException -> "El certificado del NAS no está aceptado. Abre el panel para revisarlo"
    is ReadOnlyException -> "El modo de solo lectura está activado para este servidor"
    is LoginException -> when (e.reason) {
        LoginException.Reason.BAD_CREDENTIALS -> "Usuario o clave API incorrectos"
        LoginException.Reason.EXPIRED -> "La clave API ha caducado o está revocada"
        LoginException.Reason.UNSUPPORTED -> "El servidor no admite este tipo de acceso"
    }
    is RpcException -> when {
        e.notAuthorized -> "Tu usuario no tiene permiso para esto"
        e.methodMissing -> "Tu versión de TrueNAS no ofrece esta función"
        else -> clean(e.message)
    }
    is java.net.UnknownHostException -> "No se encuentra el servidor. Revisa la dirección y que estés en la misma red o VPN"
    is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
        "El servidor no responde. ¿Estás en la misma red o con la VPN activada?"
    is java.net.ProtocolException -> "El servidor no ofrece la API necesaria. Hace falta TrueNAS 25.04 o posterior"
    else -> "Conexión perdida (${e.message ?: e.javaClass.simpleName})"
}
