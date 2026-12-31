package com.vgege.nasmanager.ssh

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.ShellTarget
import com.vgege.nasmanager.core.api.WebShell
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.RemoteShell
import com.vgege.nasmanager.core.ssh.SshAuth
import com.vgege.nasmanager.core.ssh.SshAuthException
import com.vgege.nasmanager.core.ssh.SshShell
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.data.describe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory

sealed interface SshStatus {
    data object Connecting : SshStatus
    data object Connected : SshStatus
    data object Closed : SshStatus
    data class UnknownHost(val fingerprint: String, val algorithm: String, val changed: Boolean) : SshStatus
    data class Failed(val message: String) : SshStatus
}

/** One-shot Ctrl and Alt for the on-screen keys: they apply to the next key only. */
class StickyModifiers : ModifierManager {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)

    val mask get() = (if (alt) 2 else 0) or (if (ctrl) 4 else 0)

    override fun isCtrlActive() = ctrl
    override fun isAltActive() = alt
    override fun isShiftActive() = false
    override fun clearTransients() {
        ctrl = false
        alt = false
    }
}

/** @param shell what the NAS's own shell opens, or null to use SSH. */
data class ConsoleTarget(val name: String, val shell: ShellTarget?) {
    companion object {
        val Ssh = ConsoleTarget("SSH", null)
        val Nas = ConsoleTarget("TrueNAS", ShellTarget.Nas)
    }
}

/** A console tab. All its members are used from the main thread, except [shell], read by terminal callbacks. */
class TerminalSession(val serverId: String, val target: ConsoleTarget, internal val number: Int) {
    val title get() = if (number > 1) "${target.name} $number" else target.name

    var status by mutableStateOf<SshStatus>(SshStatus.Connecting)
    val modifiers = StickyModifiers()

    @Volatile
    internal var shell: RemoteShell? = null

    @Volatile
    internal var removed = false

    val emulator: TerminalEmulator = TerminalEmulatorFactory.create(
        onKeyboardInput = { shell?.write(it) },
        onResize = { shell?.resize(it.columns, it.rows) },
        maxScrollbackLines = 5_000,
    )

    fun send(text: String) {
        shell?.write(text.toByteArray())
    }
}

class SshManager(private val context: Context, private val scope: CoroutineScope, private val store: Store) {
    private val _sessions = MutableStateFlow<List<TerminalSession>>(emptyList())
    val sessions: StateFlow<List<TerminalSession>> = _sessions.asStateFlow()

    fun open(server: Server, target: ConsoleTarget): TerminalSession {
        val used = _sessions.value.filter { it.serverId == server.id && it.target.name == target.name }.map { it.number }
        val session = TerminalSession(server.id, target, generateSequence(1) { it + 1 }.first { it !in used })
        _sessions.update { it + session }
        SshService.start(context)
        connect(session)
        return session
    }

    fun connect(session: TerminalSession) {
        val server = store.state.value.servers.find { it.id == session.serverId } ?: return
        session.status = SshStatus.Connecting
        scope.launch {
            try {
                val size = session.emulator.dimensions
                if (server.readOnly) throw ReadOnlyException()
                val shell = withContext(Dispatchers.IO) { connect(server, session.target, size.columns, size.rows) }
                if (session.removed) {
                    shell.close()
                    return@launch
                }
                session.shell = shell
                session.status = SshStatus.Connected
                shell.start(
                    onOutput = { data, count -> if (!session.removed) runCatching { session.emulator.writeInput(data, 0, count) } },
                    onClosed = {
                        scope.launch {
                            if (session.shell === shell) {
                                session.shell = null
                                session.status = SshStatus.Closed
                            }
                        }
                    },
                )
                // The screen may have been laid out while connecting.
                session.emulator.dimensions.let { if (it != size) shell.resize(it.columns, it.rows) }
            } catch (e: HostKeyException) {
                session.status = SshStatus.UnknownHost(e.fingerprint, e.algorithm, e.changed)
            } catch (_: SshAuthException) {
                session.status = SshStatus.Failed(
                    if (server.ssh.useKey) {
                        "El servidor no acepta la clave. ¿Has pegado la clave pública en tu usuario de TrueNAS?"
                    } else {
                        "Usuario o contraseña incorrectos, o el usuario no puede entrar por SSH con contraseña."
                    },
                )
            } catch (e: Exception) {
                session.status = SshStatus.Failed(
                    if (session.target.shell != null || e is ReadOnlyException) {
                        describe(e)
                    } else {
                        "No se puede conectar a ${server.host}:${server.ssh.port}. " +
                            "¿Está activado el servicio SSH?\n(${e.message ?: e.javaClass.simpleName})"
                    },
                )
            }
        }
    }

    private suspend fun connect(server: Server, target: ConsoleTarget, columns: Int, rows: Int): RemoteShell =
        if (target.shell != null) {
            WebShell.connect(
                server.host, server.port, server.certificateSha256, server.username, server.apiKey,
                target.shell, columns, rows,
            )
        } else {
            SshShell.connect(
                host = server.host,
                port = server.ssh.port,
                username = server.ssh.username,
                auth = with(server.ssh) { if (useKey) SshAuth.PrivateKey(privateKey) else SshAuth.Password(password) },
                confirmedFingerprint = server.ssh.hostFingerprint,
                columns = columns,
                rows = rows,
            )
        }

    fun trustHost(session: TerminalSession, fingerprint: String) {
        store.updateServer(session.serverId) { it.copy(ssh = it.ssh.copy(hostFingerprint = fingerprint)) }
        connect(session)
    }

    fun close(session: TerminalSession) {
        session.removed = true
        _sessions.update { it - session }
        session.shell?.close()
        session.shell = null
        if (_sessions.value.isEmpty()) SshService.stopIfIdle(context)
        // Lets the terminal leave the screen before its native memory is released.
        scope.launch(Dispatchers.Main) {
            delay(1_000)
            session.emulator.close()
        }
    }

    fun closeAll(serverId: String? = null) =
        _sessions.value.filter { serverId == null || it.serverId == serverId }.forEach(::close)
}
