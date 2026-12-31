package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.ssh.SshManager

enum class Tab(val label: String, @DrawableRes val icon: Int) {
    Dashboard("Panel", R.drawable.ic_dashboard),
    Storage("Discos", R.drawable.ic_storage),
    Alerts("Alertas", R.drawable.ic_alerts),
    Console("Consola", R.drawable.ic_terminal),
}

private const val NEW = "new"

@Composable
fun Root(
    store: Store,
    ssh: SshManager,
    model: NasViewModel,
    onToggleLock: () -> Unit,
    onConsoleOpened: () -> Unit,
    onCopy: (String) -> Unit,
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
        )
        return
    }

    val state by model.state.collectAsStateWithLifecycle()
    val sessions by ssh.sessions.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    var tab by rememberSaveable { mutableStateOf(Tab.Dashboard) }

    MainScaffold(
        app = app,
        server = server,
        state = state,
        tab = tab,
        snackbar = snackbar,
        onTab = { tab = it },
        onSelect = { id -> store.update { it.copy(selectedId = id) } },
        onAdd = { editing = NEW },
        onEdit = { editing = server.id },
        onToggleLock = onToggleLock,
        onReboot = { model.act("Reiniciando el NAS…") { reboot("Reinicio pedido desde NAS Manager") } },
        onShutdown = { model.act("Apagando el NAS…") { shutdown("Apagado pedido desde NAS Manager") } },
    ) {
        if (tab == Tab.Console) {
            ConsoleScreen(
                server = server,
                sessions = sessions.filter { it.serverId == server.id },
                snippets = app.snippets,
                onSnippets = { list -> store.update { it.copy(snippets = list) } },
                onOpen = { onConsoleOpened(); ssh.open(server) },
                onClose = ssh::close,
                onReconnect = ssh::connect,
                onTrust = ssh::trustHost,
                onConfigure = { editing = server.id },
            )
        } else {
            ConnectedContent(state, onTrust = model::trustCertificate, onRetry = model::reconnect, onEdit = { editing = server.id }) {
                when (tab) {
                    Tab.Storage -> StorageScreen(it, server.readOnly) { pool, start ->
                        if (start) {
                            model.act("Verificación de $pool iniciada") { startScrub(pool) }
                        } else {
                            model.act("Verificación de $pool detenida") { stopScrub(pool) }
                        }
                    }
                    Tab.Alerts -> AlertsScreen(
                        it, server.readOnly,
                        onDismissAlert = { alert -> model.act("Alerta descartada") { dismissAlert(alert.uuid) } },
                        onRestore = { alert -> model.act("Alerta recuperada") { restoreAlert(alert.uuid) } },
                    )
                    else -> DashboardScreen(it) { tab = Tab.Alerts }
                }
            }
        }
    }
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
    content: @Composable () -> Unit,
) {
    var serverMenu by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }
    var power by remember { mutableStateOf<Power?>(null) }
    val pendingAlerts = (state as? NasState.Ready)?.data?.alerts?.value.orEmpty().count { !it.dismissed }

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
                            BadgedBox({ if (entry == Tab.Alerts && pendingAlerts > 0) Badge { Text("$pendingAlerts") } }) {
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
