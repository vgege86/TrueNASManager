package com.vgege.nasmanager.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.LoginException
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.Realtime
import com.vgege.nasmanager.core.api.SystemInfo
import com.vgege.nasmanager.core.api.TrueNasApi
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
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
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
)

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

    @Volatile
    private var api: TrueNasApi? = null

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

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

    fun act(done: String, action: suspend TrueNasApi.() -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val current = api
                if (current == null) {
                    "Sin conexión con el NAS"
                } else {
                    current.action()
                    done
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                describe(e)
            }
            _messages.send(message)
            refresh.update { it + 1 }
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
                api = current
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
                api = null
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

fun describe(e: Throwable): String = when (e) {
    is ReadOnlyException -> "El modo de solo lectura está activado para este servidor"
    is LoginException -> when (e.reason) {
        LoginException.Reason.BAD_CREDENTIALS -> "Usuario o clave API incorrectos"
        LoginException.Reason.EXPIRED -> "La clave API ha caducado o está revocada"
        LoginException.Reason.UNSUPPORTED -> "El servidor no admite este tipo de acceso"
    }
    is RpcException -> if (e.notAuthorized) "Tu usuario no tiene permiso para esto" else e.message.orEmpty()
    is java.net.UnknownHostException -> "No se encuentra el servidor. Revisa la dirección y que estés en la misma red o VPN"
    is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
        "El servidor no responde. ¿Estás en la misma red o con la VPN activada?"
    is java.net.ProtocolException -> "El servidor no ofrece la API necesaria. Hace falta TrueNAS 25.04 o posterior"
    else -> "Conexión perdida (${e.message ?: e.javaClass.simpleName})"
}
