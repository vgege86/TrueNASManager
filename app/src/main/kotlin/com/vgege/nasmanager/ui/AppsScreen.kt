package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.AppContainer
import com.vgege.nasmanager.core.api.AppStats
import com.vgege.nasmanager.core.api.DockerImage
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.data.AppSort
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

interface AppActions {
    fun act(app: NasApp, action: AppAction)
    fun open(url: String)
    fun shell(app: NasApp, container: AppContainer)
    fun configure(app: NasApp)
    fun delete(app: NasApp, withData: Boolean)
    fun upgrade(apps: List<NasApp>)
    fun rollback(app: NasApp, version: String, withData: Boolean)
    fun deleteImages(images: List<DockerImage>)
    fun sort(by: AppSort)
    fun icons(show: Boolean)
    fun logs(app: NasApp, container: AppContainer): Flow<Section<List<String>>>
    fun upgradeSummary(app: NasApp): Flow<Section<UpgradeSummary>>
    fun rollbackVersions(app: NasApp): Flow<Section<List<String>>>
    fun unusedImages(): Flow<Section<List<DockerImage>>>
}

/** What is busy while images are being deleted. */
const val IMAGES = "images"

private fun AppSort.label() = when (this) {
    AppSort.NAME -> tr(R.string.name)
    AppSort.CPU -> tr(R.string.cpu)
    AppSort.MEMORY -> tr(R.string.memory)
    AppSort.DISK -> tr(R.string.disk)
    AppSort.NETWORK -> tr(R.string.network)
}

/**
 * Their names, with what uses the most first. They do not move with each change, since one could tap on what has just
 * taken the place of another.
 *
 * @param round changes when asking for it again.
 */
@Composable
private fun appOrder(apps: List<NasApp>, sort: AppSort, stats: Map<String, AppStats>, round: Int): List<String> {
    // The use of the disk takes one more look to be known.
    val known = stats.values.any { it.written != null }
    return remember(apps.map { it.name to it.stopped }, sort, known, round) {
        fun use(app: NasApp): Double {
            val use = stats[app.name]?.takeIf { !app.stopped } ?: return -1.0
            return when (sort) {
                AppSort.NAME -> 0.0
                AppSort.CPU -> use.cpu
                AppSort.MEMORY -> use.memory.toDouble()
                AppSort.DISK -> (use.read ?: 0) + (use.written ?: 0).toDouble()
                AppSort.NETWORK -> (use.received + use.sent).toDouble()
            }
        }
        (if (sort == AppSort.NAME) apps else apps.sortedByDescending(::use)).map { it.name }
    }
}

@Composable
fun AppsScreen(
    apps: Section<List<NasApp>>,
    busy: Set<String>,
    readOnly: Boolean,
    stats: Map<String, AppStats>,
    sort: AppSort,
    icons: Boolean?,
    actions: AppActions,
    round: Int = 0,
) {
    var cleaning by remember { mutableStateOf(false) }
    var goingBack by remember { mutableStateOf<NasApp?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<NasApp?>(null) }
    var updating by remember { mutableStateOf<Updating?>(null) }
    var request by remember { mutableStateOf<AppRequest?>(null) }
    var reading by remember { mutableStateOf<Pair<NasApp, AppContainer>?>(null) }

    reading?.let { (app, container) ->
        LogsScreen("${app.title} · ${container.service}", remember(container.id) { actions.logs(app, container) }) { reading = null }
        return
    }

    fun withContainer(app: NasApp, containers: List<AppContainer>, forShell: Boolean) {
        val only = containers.singleOrNull()
        when {
            only == null -> request = AppRequest.PickContainer(app, containers, forShell)
            forShell -> actions.shell(app, only)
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
    val installed = apps.value
    val order = appOrder(installed.orEmpty(), sort, stats, round)
    val found = installed?.filter { matches(words, it.title, it.name) }?.sortedBy { order.indexOf(it.name) }
    Column {
        if (!installed.isNullOrEmpty()) {
            SearchField(search, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), tr(R.string.search_your_apps)) { search = it }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box {
                    var choosing by remember { mutableStateOf(false) }
                    TextButton({ choosing = true }) { Text(tr(R.string.sorted_by_x, sort.label()) + " ▾") }
                    DropdownMenu(choosing, { choosing = false }) {
                        AppSort.entries.forEach { DropdownMenuItem({ Text(it.label()) }, { choosing = false; actions.sort(it) }) }
                    }
                }
                if (!readOnly) TextButton({ cleaning = true }, enabled = IMAGES !in busy) { Text(tr(R.string.free_up_space)) }
            }
        }
        ItemList(
            apps.copy(value = found), tr(if (words.isEmpty()) R.string.there_are_no_apps_installed_you else R.string.nothing_matches),
            key = { it.name },
            // For a single one, its own button is enough.
            header = if (words.isNotEmpty() || (outdated.size < 2 && icons != null)) null else ({
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (icons == null) {
                        Panel(title = tr(R.string.show_the_icon_of_each_app)) {
                            Text(tr(R.string.icons_hint), style = MaterialTheme.typography.bodyMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button({ actions.icons(true) }) { Text(tr(R.string.show_them)) }
                                OutlinedButton({ actions.icons(false) }) { Text(tr(R.string.no_thanks)) }
                            }
                        }
                    }
                    if (outdated.size > 1) updates()
                }
            }),
        ) { app ->
            val working = appKey(app.name) in busy
            ItemCard(
                title = app.title,
                state = appState(app.state),
                color = when {
                    app.state == "RUNNING" -> Status.good
                    app.crashed -> Status.bad
                    app.changing -> Status.warning
                    else -> MaterialTheme.colorScheme.outline
                },
                detail = listOfNotNull(app.name.takeIf { it != app.title }, app.version, tr(R.string.custom).takeIf { app.custom }).joinToString(" · "),
                busy = working || app.changing,
                buttons = {
                    app.portals.entries.firstOrNull()?.takeIf { !app.stopped }?.let { portal ->
                        Button({ actions.open(portal.value) }) { Text(tr(R.string.open)) }
                    }
                    if (!readOnly && !working) {
                        if (app.upgradeAvailable && !app.stopped) {
                            OutlinedButton({ request = AppRequest.Act(app, AppAction.Upgrade) }) { Text(tr(R.string.update)) }
                        }
                        if (app.stopped) OutlinedButton({ actions.act(app, AppAction.Start) }) { Text(tr(R.string.start)) }
                    }
                },
                menu = buildList {
                    app.portals.entries.drop(1).forEach { add(MenuItem(tr(R.string.open_x, it.key)) { actions.open(it.value) }) }
                    if (app.containers.isNotEmpty()) add(MenuItem(tr(R.string.view_logs)) { withContainer(app, app.containers, forShell = false) })
                    if (!readOnly && app.running.isNotEmpty()) add(MenuItem(tr(R.string.open_console)) { withContainer(app, app.running, forShell = true) })
                    if (!readOnly && !working) {
                        add(MenuItem(tr(R.string.configure)) { actions.configure(app) })
                        if (!app.stopped) {
                            add(MenuItem(tr(R.string.restart)) { request = AppRequest.Act(app, AppAction.Restart) })
                            add(MenuItem(tr(R.string.redeploy)) { request = AppRequest.Act(app, AppAction.Redeploy) })
                            // The custom ones have no versions, and TrueNAS refuses with those that are stopped.
                            if (!app.custom) add(MenuItem(tr(R.string.go_back_to_an_earlier_version)) { goingBack = app })
                            add(MenuItem(tr(R.string.stop)) { request = AppRequest.Act(app, AppAction.Stop) })
                        }
                        add(MenuItem(tr(R.string.delete), dangerous = true) { deleting = app })
                    }
                },
                picture = if (icons == true) ({ AppPicture(app.title, app.icon) }) else null,
            ) {
                stats[app.name]?.takeIf { !app.stopped }?.let { AppUsage(it) }
            }
        }
    }

    deleting?.let { app ->
        var withData by remember { mutableStateOf(false) }
        FormDialog(tr(R.string.delete_x_borrar_x, app.title), tr(R.string.delete), valid = true, { deleting = null }, { actions.delete(app, withData) }) {
            Text(tr(R.string.it_will_be_removed_from_the))
            Check(tr(R.string.also_delete_the_data_in_the), withData) { withData = it }
            if (withData) Text(tr(R.string.that_data_cant_be_recovered), color = Status.bad)
        }
    }

    updating?.let { UpgradesDialog(outdated, it, { updating = null }, actions::upgrade) }
    goingBack?.let { RollbackDialog(it, actions) { goingBack = null } }
    if (cleaning) ImagesDialog(apps.value.orEmpty().any { it.stopped }, actions) { cleaning = false }

    when (val current = request) {
        is AppRequest.PickContainer -> AlertDialog(
            onDismissRequest = { request = null },
            title = { Text(tr(R.string.which_container)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    current.containers.forEach { container ->
                        TextButton({
                            request = null
                            if (current.forShell) actions.shell(current.app, container) else reading = current.app to container
                        }) { Text(if (container.state == "running") container.service else tr(R.string.x_stopped, container.service)) }
                    }
                }
            },
            confirmButton = { TextButton({ request = null }) { Text(tr(R.string.cancel)) } },
        )
        is AppRequest.Act -> {
            val name = current.app.title
            val confirm = { actions.act(current.app, current.action) }
            when (current.action) {
                AppAction.Upgrade -> UpgradeDialog(current.app, actions::upgradeSummary, { request = null }, confirm)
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
private fun RollbackDialog(app: NasApp, actions: AppActions, onDismiss: () -> Unit) {
    val section by remember(app.name) { actions.rollbackVersions(app) }.collectAsStateWithLifecycle(Section())
    val versions = section.value
    var version by remember { mutableStateOf<String?>(null) }
    var withData by remember { mutableStateOf<Boolean?>(null) }
    val chosen = version ?: versions?.firstOrNull()
    FormDialog(
        tr(R.string.go_back_x, app.title), tr(R.string.go_back), valid = chosen != null && withData != null, onDismiss,
        { actions.rollback(app, chosen!!, withData!!) },
    ) {
        when {
            versions == null -> SectionContent(section) {}
            versions.isEmpty() -> Text(tr(R.string.no_earlier_versions))
            else -> {
                Text(tr(R.string.version), style = MaterialTheme.typography.titleSmall)
                Chips(versions, chosen, { it.orEmpty() }) { version = it }
                Text(tr(R.string.numbers_of_truenas, app.packaged), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Either may be the wrong one, so that it is not chosen for the user.
                Text(tr(R.string.and_its_data), style = MaterialTheme.typography.titleSmall)
                Option(tr(R.string.leave_the_data), tr(R.string.leave_the_data_hint), withData == false) { withData = false }
                Option(tr(R.string.data_go_back_too), tr(R.string.data_go_back_too_hint), withData == true) { withData = true }
                Text(tr(R.string.folders_of_the_nas_are_left), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Option(title: String, hint: String, chosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose).padding(vertical = 6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(chosen, null)
    Column {
        Text(title)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** @param someStopped whether there may be images among them of apps that are only stopped. */
@Composable
private fun ImagesDialog(someStopped: Boolean, actions: AppActions, onDismiss: () -> Unit) {
    val section by remember { actions.unusedImages() }.collectAsStateWithLifecycle(Section())
    val images = section.value
    var ids by remember { mutableStateOf(emptySet<String>()) }
    val chosen = images.orEmpty().filter { it.id in ids }
    FormDialog(
        tr(R.string.free_up_space), if (chosen.isEmpty()) tr(R.string.delete) else tr(R.string.delete_x_of_images, bytes(chosen.sumOf { it.size })),
        valid = chosen.isNotEmpty(), onDismiss, { actions.deleteImages(chosen) },
    ) {
        when {
            images == null -> SectionContent(section) {}
            images.isEmpty() -> Text(tr(R.string.no_unused_images))
            else -> {
                Text(tr(R.string.unused_images_hint))
                if (someStopped) Text(tr(R.string.stopped_images_hint), color = Status.warning)
                Check(tr(R.string.all_of_them) + " · " + bytes(images.sumOf { it.size }), chosen.size == images.size) { on -> ids = if (on) images.map { it.id }.toSet() else emptySet() }
                HorizontalDivider()
                images.forEach { image ->
                    Check((image.name ?: tr(R.string.replaced_image)) + " · " + bytes(image.size), image.id in ids) { on -> ids = if (on) ids + image.id else ids - image.id }
                }
            }
        }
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
