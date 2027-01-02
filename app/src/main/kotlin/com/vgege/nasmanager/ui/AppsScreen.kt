package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.AppContainer
import com.vgege.nasmanager.core.api.AppStats
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import kotlinx.coroutines.flow.Flow

enum class AppAction { Start, Stop, Restart, Redeploy, Upgrade }

private enum class Updating { All, Some }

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
    stats: Map<String, AppStats>,
    logs: (NasApp, AppContainer) -> Flow<Section<List<String>>>,
    upgradeSummary: (NasApp) -> Flow<Section<UpgradeSummary>>,
    onAction: (NasApp, AppAction) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShell: (NasApp, AppContainer) -> Unit,
    onConfigure: (NasApp) -> Unit,
    onDelete: (NasApp, Boolean) -> Unit,
    onUpgradeAll: (List<NasApp>) -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<NasApp?>(null) }
    var updating by remember { mutableStateOf<Updating?>(null) }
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

    // An app that is stopped cannot be updated: TrueNAS refuses.
    val outdated = if (readOnly) emptyList() else apps.value.orEmpty().filter { it.upgradeAvailable && !it.stopped && !it.changing && appKey(it.name) !in busy }
    val updates: @Composable () -> Unit = {
        Panel(title = trn(R.plurals.apps_to_update, outdated.size, outdated.size)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ updating = Updating.All }) { Text(tr(R.string.update_all)) }
                OutlinedButton({ updating = Updating.Some }) { Text(tr(R.string.choose_which)) }
            }
        }
    }

    val words = search.trim()
    val found = apps.value?.filter { words.isEmpty() || it.title.contains(words, ignoreCase = true) || it.name.contains(words, ignoreCase = true) }
    Column {
        if (!apps.value.isNullOrEmpty()) {
            OutlinedTextField(
                search, { search = it }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                placeholder = { Text(tr(R.string.search_your_apps)) }, singleLine = true,
                trailingIcon = if (search.isEmpty()) null else ({ IconAction(R.drawable.ic_close, tr(R.string.clear_the_search)) { search = "" } }),
            )
        }
        // For a single one, its own button is enough.
        ItemList(
            apps.copy(value = found), tr(if (words.isEmpty()) R.string.there_are_no_apps_installed_you else R.string.nothing_matches),
            key = { it.name }, header = updates.takeIf { outdated.size > 1 && words.isEmpty() },
        ) { app ->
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
                detail = listOfNotNull(app.name.takeIf { it != app.title }, app.version, tr(R.string.custom).takeIf { app.custom }).joinToString(" · "),
                busy = working || app.changing,
                buttons = {
                    app.portals.entries.firstOrNull()?.takeIf { !app.stopped }?.let { portal ->
                        Button({ onOpenUrl(portal.value) }) { Text(tr(R.string.open)) }
                    }
                    if (!readOnly && !working) {
                        if (app.upgradeAvailable && !app.stopped) {
                            OutlinedButton({ request = AppRequest.Act(app, AppAction.Upgrade) }) { Text(tr(R.string.update)) }
                        }
                        if (app.stopped) OutlinedButton({ onAction(app, AppAction.Start) }) { Text(tr(R.string.start)) }
                    }
                },
                menu = buildList {
                    app.portals.entries.drop(1).forEach { add(MenuItem(tr(R.string.open_x, it.key)) { onOpenUrl(it.value) }) }
                    if (app.containers.isNotEmpty()) add(MenuItem(tr(R.string.view_logs)) { withContainer(app, app.containers, forShell = false) })
                    if (!readOnly && app.running.isNotEmpty()) add(MenuItem(tr(R.string.open_console)) { withContainer(app, app.running, forShell = true) })
                    if (!readOnly && !working) {
                        add(MenuItem(tr(R.string.configure)) { onConfigure(app) })
                        if (!app.stopped) {
                            add(MenuItem(tr(R.string.restart)) { request = AppRequest.Act(app, AppAction.Restart) })
                            add(MenuItem(tr(R.string.redeploy)) { request = AppRequest.Act(app, AppAction.Redeploy) })
                            add(MenuItem(tr(R.string.stop)) { request = AppRequest.Act(app, AppAction.Stop) })
                        }
                        add(MenuItem(tr(R.string.delete), dangerous = true) { deleting = app })
                    }
                },
            ) {
                stats[app.name]?.takeIf { !app.stopped }?.let { AppUsage(it) }
            }
    }
    }

    deleting?.let { app ->
        var withData by remember { mutableStateOf(false) }
        FormDialog(tr(R.string.delete_x_borrar_x, app.title), tr(R.string.delete), valid = true, { deleting = null }, { onDelete(app, withData) }) {
            Text(tr(R.string.it_will_be_removed_from_the))
            Check(tr(R.string.also_delete_the_data_in_the), withData) { withData = it }
            if (withData) Text(tr(R.string.that_data_cant_be_recovered), color = Status.bad)
        }
    }

    updating?.let { UpgradesDialog(outdated, it, { updating = null }, onUpgradeAll) }

    when (val current = request) {
        is AppRequest.PickContainer -> AlertDialog(
            onDismissRequest = { request = null },
            title = { Text(tr(R.string.which_container)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    current.containers.forEach { container ->
                        TextButton({
                            request = null
                            if (current.forShell) onShell(current.app, container) else reading = current.app to container
                        }) { Text(if (container.state == "running") container.service else tr(R.string.x_stopped, container.service)) }
                    }
                }
            },
            confirmButton = { TextButton({ request = null }) { Text(tr(R.string.cancel)) } },
        )
        is AppRequest.Act -> {
            val name = current.app.title
            val confirm = { onAction(current.app, current.action) }
            when (current.action) {
                AppAction.Upgrade -> UpgradeDialog(current.app, upgradeSummary, { request = null }, confirm)
                AppAction.Stop -> Confirm(tr(R.string.stop_x, name), tr(R.string.it_will_stop_working_until_you), tr(R.string.stop), onDismiss = { request = null }, onConfirm = confirm)
                AppAction.Restart -> Confirm(tr(R.string.restart_x, name), tr(R.string.it_wont_be_available_for_a), tr(R.string.restart), onDismiss = { request = null }, onConfirm = confirm)
                AppAction.Redeploy -> Confirm(
                    tr(R.string.redeploy_x, name), tr(R.string.its_containers_will_be_created_again),
                    tr(R.string.redeploy_desplegar), onDismiss = { request = null }, onConfirm = confirm,
                )
                AppAction.Start -> Unit
            }
        }
        null -> Unit
    }
}

/** What it is using right now. */
@Composable
private fun AppUsage(stats: AppStats) {
    fun rate(value: Long?) = if (value == null) "—" else bytes(value) + "/s"
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(0.6f, tr(R.string.cpu), listOf((if (stats.cpu < 10) "%.1f %%" else "%.0f %%").format(Texts.locale, stats.cpu))),
            Triple(0.9f, tr(R.string.memory), listOf(bytes(stats.memory))),
            Triple(1.2f, tr(R.string.disk), listOf(tr(R.string.reads_x, rate(stats.read)), tr(R.string.writes_x, rate(stats.written)))),
            Triple(1f, tr(R.string.network), listOf("↓ " + rate(stats.received), "↑ " + rate(stats.sent))),
        ).forEach { (weight, label, values) ->
            Column(Modifier.weight(weight)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                values.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

fun appKey(name: String) = "app:$name"

private fun appState(state: String) = when (state) {
    "RUNNING" -> tr(R.string.running)
    "STOPPED" -> tr(R.string.stopped)
    "DEPLOYING" -> tr(R.string.deploying)
    "STOPPING" -> tr(R.string.stopping)
    "CRASHED" -> tr(R.string.failed)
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
        title = { Text(tr(R.string.update_x, app.title)) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(tr(R.string.it_will_restart_if_its_data))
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
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(tr(R.string.update)) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

/** @param updating whether to take them all, or to choose first. */
@Composable
private fun UpgradesDialog(apps: List<NasApp>, updating: Updating, onDismiss: () -> Unit, onConfirm: (List<NasApp>) -> Unit) {
    val all = updating == Updating.All
    var names by remember { mutableStateOf(emptySet<String>()) }
    // The list may change while the dialog is open.
    val chosen = if (all) apps else apps.filter { it.name in names }
    FormDialog(
        if (all) tr(R.string.update_all) else tr(R.string.choose_which), trn(R.plurals.update_apps, chosen.size, chosen.size),
        valid = chosen.isNotEmpty(), onDismiss, { onConfirm(chosen) },
    ) {
        if (all) {
            Text(apps.joinToString("\n") { "• ${it.title}" })
        } else {
            Check(tr(R.string.all_of_them), chosen.size == apps.size) { on -> names = if (on) apps.map { it.name }.toSet() else emptySet() }
            HorizontalDivider()
            apps.forEach { app -> Check(app.title, app.name in names) { on -> names = if (on) names + app.name else names - app.name } }
        }
        Text(tr(R.string.updating_several_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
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
            lines.isEmpty() -> Centered { Text(tr(R.string.waiting_for_logs)) }
            else -> SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), list) {
                    items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}
