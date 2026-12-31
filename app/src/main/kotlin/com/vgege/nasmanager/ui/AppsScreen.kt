package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.core.api.AppContainer
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.data.Section
import kotlinx.coroutines.flow.Flow

enum class AppAction { Start, Stop, Restart, Redeploy, Upgrade }

/** What is chosen from a card and needs something else before happening. */
private sealed interface AppRequest {
    val app: NasApp

    data class Act(override val app: NasApp, val action: AppAction) : AppRequest
    data class PickContainer(override val app: NasApp, val containers: List<AppContainer>, val forShell: Boolean) : AppRequest
}

@Composable
fun AppsScreen(
    apps: Section<List<NasApp>>,
    busy: Set<String>,
    readOnly: Boolean,
    logs: (NasApp, AppContainer) -> Flow<Section<List<String>>>,
    upgradeSummary: (NasApp) -> Flow<Section<UpgradeSummary>>,
    onAction: (NasApp, AppAction) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShell: (NasApp, AppContainer) -> Unit,
    onConfigure: (NasApp) -> Unit,
    onDelete: (NasApp, Boolean) -> Unit,
) {
    var deleting by remember { mutableStateOf<NasApp?>(null) }
    var request by remember { mutableStateOf<AppRequest?>(null) }
    var reading by remember { mutableStateOf<Pair<NasApp, AppContainer>?>(null) }

    reading?.let { (app, container) ->
        LogsScreen("${app.title} · ${container.service}", remember(container.id) { logs(app, container) }) { reading = null }
        return
    }

    fun withContainer(app: NasApp, containers: List<AppContainer>, forShell: Boolean) {
        val only = containers.singleOrNull()
        when {
            only == null -> request = AppRequest.PickContainer(app, containers, forShell)
            forShell -> onShell(app, only)
            else -> reading = app to only
        }
    }

    ItemList(apps, "No hay apps instaladas. En «Catálogo» puedes elegir una.", key = { it.name }) { app ->
        val working = appKey(app.name) in busy
        ItemCard(
            title = app.title,
            state = appState(app.state),
            color = when {
                app.state == "RUNNING" -> Status.good
                app.state == "CRASHED" -> Status.bad
                app.changing -> Status.warning
                else -> MaterialTheme.colorScheme.outline
            },
            detail = listOfNotNull(app.name.takeIf { it != app.title }, app.version, "personalizada".takeIf { app.custom }).joinToString(" · "),
            busy = working || app.changing,
            buttons = {
                app.portals.entries.firstOrNull()?.takeIf { !app.stopped }?.let { portal ->
                    Button({ onOpenUrl(portal.value) }) { Text("Abrir") }
                }
                if (!readOnly && !working) {
                    // An app that is stopped cannot be updated: TrueNAS refuses.
                    if (app.upgradeAvailable && !app.stopped) {
                        OutlinedButton({ request = AppRequest.Act(app, AppAction.Upgrade) }) { Text("Actualizar") }
                    }
                    if (app.stopped) OutlinedButton({ onAction(app, AppAction.Start) }) { Text("Iniciar") }
                }
            },
            menu = buildList {
                app.portals.entries.drop(1).forEach { add(MenuItem("Abrir ${it.key}") { onOpenUrl(it.value) }) }
                if (app.containers.isNotEmpty()) add(MenuItem("Ver registros") { withContainer(app, app.containers, forShell = false) })
                if (!readOnly && app.running.isNotEmpty()) add(MenuItem("Abrir consola") { withContainer(app, app.running, forShell = true) })
                if (!readOnly && !working) {
                    add(MenuItem("Configurar") { onConfigure(app) })
                    if (!app.stopped) {
                        add(MenuItem("Reiniciar") { request = AppRequest.Act(app, AppAction.Restart) })
                        add(MenuItem("Volver a desplegar") { request = AppRequest.Act(app, AppAction.Redeploy) })
                        add(MenuItem("Detener") { request = AppRequest.Act(app, AppAction.Stop) })
                    }
                    add(MenuItem("Borrar", dangerous = true) { deleting = app })
                }
            },
        )
    }

    deleting?.let { app ->
        var withData by remember { mutableStateOf(false) }
        FormDialog("Borrar ${app.title}", "Borrar", valid = true, { deleting = null }, { onDelete(app, withData) }) {
            Text("Se eliminará del NAS. Las carpetas tuyas que use no se tocan.")
            Check("Borrar también los datos del espacio propio de la app", withData) { withData = it }
            if (withData) Text("Esos datos no se podrán recuperar.", color = Status.bad)
        }
    }

    when (val current = request) {
        is AppRequest.PickContainer -> AlertDialog(
            onDismissRequest = { request = null },
            title = { Text("¿Qué contenedor?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    current.containers.forEach { container ->
                        TextButton({
                            request = null
                            if (current.forShell) onShell(current.app, container) else reading = current.app to container
                        }) { Text(container.service + if (container.state == "running") "" else " (parado)") }
                    }
                }
            },
            confirmButton = { TextButton({ request = null }) { Text("Cancelar") } },
        )
        is AppRequest.Act -> {
            val name = current.app.title
            val confirm = { onAction(current.app, current.action) }
            when (current.action) {
                AppAction.Upgrade -> UpgradeDialog(current.app, upgradeSummary, { request = null }, confirm)
                AppAction.Stop -> Confirm("Detener $name", "Dejará de funcionar hasta que vuelvas a iniciarla.", "Detener", onDismiss = { request = null }, onConfirm = confirm)
                AppAction.Restart -> Confirm("Reiniciar $name", "No estará disponible durante unos segundos.", "Reiniciar", onDismiss = { request = null }, onConfirm = confirm)
                AppAction.Redeploy -> Confirm(
                    "Volver a desplegar $name", "Se crearán de nuevo sus contenedores con la configuración actual. Los datos se conservan.",
                    "Desplegar", onDismiss = { request = null }, onConfirm = confirm,
                )
                AppAction.Start -> Unit
            }
        }
        null -> Unit
    }
}

fun appKey(name: String) = "app:$name"

private fun appState(state: String) = when (state) {
    "RUNNING" -> "En marcha"
    "STOPPED" -> "Detenida"
    "DEPLOYING" -> "Desplegando"
    "STOPPING" -> "Deteniéndose"
    "CRASHED" -> "Ha fallado"
    else -> state
}

@Composable
private fun UpgradeDialog(
    app: NasApp,
    summary: (NasApp) -> Flow<Section<UpgradeSummary>>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    // Custom apps have no catalogue entry: updating them means downloading newer images.
    val flow = remember(app.name) { summary(app).takeIf { !app.custom } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Actualizar ${app.title}") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("Se reiniciará. Haz antes un snapshot de sus datos si son importantes.")
                if (flow != null) {
                    val section by flow.collectAsStateWithLifecycle(Section())
                    SectionContent(section) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${app.version} → ${it.version}", style = MaterialTheme.typography.titleSmall)
                            it.changelog?.let { changes -> Text(plainText(changes), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text("Actualizar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun LogsScreen(title: String, logs: Flow<Section<List<String>>>, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val section by logs.collectAsStateWithLifecycle(Section())
    val list = rememberLazyListState()
    val lines = section.value.orEmpty()
    var started by remember { mutableStateOf(false) }
    // Follows the end, unless the user has gone back to read.
    LaunchedEffect(lines) {
        if (lines.isNotEmpty() && (!started || !list.canScrollForward)) {
            list.scrollToItem(lines.lastIndex)
            started = true
        }
    }
    Column(Modifier.fillMaxSize()) {
        Header(title, onBack)
        when {
            section.error != null -> Centered { SectionContent(section) {} }
            lines.isEmpty() -> Centered { Text("Esperando registros…") }
            else -> SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), list) {
                    items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}
