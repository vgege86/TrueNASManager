package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.CatalogApp
import com.vgege.nasmanager.core.api.CatalogDetails
import com.vgege.nasmanager.core.form.readable
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import kotlinx.coroutines.flow.Flow

fun catalogKey(app: CatalogApp) = "catalog:${app.train}/${app.name}"

@Composable
fun CatalogScreen(
    catalog: Section<List<CatalogApp>>,
    busy: Set<String>,
    readOnly: Boolean,
    onInstall: (CatalogApp) -> Unit,
    onCompose: () -> Unit,
    icons: Boolean?,
    onIcons: (Boolean) -> Unit,
    details: (CatalogApp) -> Flow<Section<CatalogDetails>>,
    onOpenUrl: (String) -> Unit,
) {
    // So that closing the details goes back to the same place.
    val place = rememberLazyStaggeredGridState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val apps = catalog.value
    if (apps == null) {
        Centered { SectionContent(catalog) {} }
        return
    }
    val install: @Composable (CatalogApp) -> Unit = { app ->
        when {
            catalogKey(app) in busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
            !app.healthy -> Text(tr(R.string.its_entry_in_the_catalog_has), color = Status.warning)
            !readOnly -> Button({ onInstall(app) }) { Text(tr(R.string.install)) }
        }
    }
    apps.find { catalogKey(it) == open }?.let { app ->
        DetailsScreen(app, icons == true, remember(open) { details(app) }, onOpenUrl, { open = null }) { install(app) }
        return
    }
    val words = search.trim()
    val found = remember(apps, category, words) {
        apps.filter { (category == null || category in it.categories) && matches(words, it.name, it.title, it.description) }
    }
    CardGrid(state = place) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(search) { search = it }
                val categories = listOf<String?>(null) + apps.flatMap { it.categories }.distinct().sorted()
                var picking by rememberSaveable { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TextButton({ picking = true }) { Text((category?.let(::readable) ?: tr(R.string.all_categories)) + " ▾") }
                    if (!readOnly) TextButton(onCompose) { Text("Docker Compose") }
                }
                if (picking) PickDialog(tr(R.string.category), categories, { it?.let(::readable) ?: tr(R.string.all_categories) }, { picking = false }) { category = it }
            }
        }
        if (icons == null) item("icons", span = StaggeredGridItemSpan.FullLine) { IconsQuestion(onIcons) }
        if (found.isEmpty()) item { Text(tr(R.string.no_app_matches)) }
        items(found, key = ::catalogKey) { app ->
            Panel(Modifier.clickable { open = catalogKey(app) }) {
                Heading(app, icons == true)
                Text(app.description, style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    install(app)
                    TextButton({ open = catalogKey(app) }) { Text(tr(R.string.details)) }
                }
            }
        }
    }
}

@Composable
private fun Heading(app: CatalogApp, icon: Boolean) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (icon) AppPicture(app.title, app.icon, 48.dp)
    Column {
        Text(app.title, style = MaterialTheme.typography.titleMedium)
        val origin = when (app.train) {
            "stable" -> tr(R.string.official)
            "community" -> tr(R.string.community)
            else -> app.train
        }
        Text(
            listOfNotNull(app.version, origin, tr(R.string.already_installed).takeIf { app.installed }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** @param pictures whether the user has agreed to downloading them. */
@Composable
private fun DetailsScreen(
    app: CatalogApp, pictures: Boolean, details: Flow<Section<CatalogDetails>>, onOpenUrl: (String) -> Unit, onBack: () -> Unit, install: @Composable () -> Unit,
) {
    BackHandler(onBack = onBack)
    val section by details.collectAsStateWithLifecycle(Section())
    var show by remember { mutableStateOf(pictures) }
    Column {
        Header(tr(R.string.details), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).readable().padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Heading(app, pictures)
            install()
            SectionContent(section) { about ->
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(plainText(about.about).ifEmpty { app.description })
                    if (about.screenshots.isNotEmpty()) {
                        if (show) {
                            Screenshots(about.screenshots)
                        } else {
                            OutlinedButton({ show = true }) { Text(tr(R.string.download_its_screenshots)) }
                        }
                    }
                    if (about.risks.isNotEmpty() || about.asRoot) {
                        Panel(title = tr(R.string.what_it_may_ask_for)) {
                            about.risks.forEach { (key, name) -> Text("• " + (RISKS[key]?.let { tr(it) } ?: name)) }
                            if (about.asRoot) Text("• " + tr(R.string.risk_root))
                            Text(tr(R.string.what_it_may_ask_for_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Panel {
                        app.version?.let { Labelled(tr(R.string.version), it) }
                        about.updated?.let { Labelled(tr(R.string.updated_on), day(it)) }
                        if (app.categories.isNotEmpty()) Labelled(tr(R.string.category), app.categories.joinToString { readable(it) })
                        if (about.tags.isNotEmpty()) Labelled(tr(R.string.tags), about.tags.joinToString())
                    }
                    Column {
                        about.home?.let { url -> TextButton({ onOpenUrl(url) }) { Text(tr(R.string.its_website)) } }
                        about.changes?.let { url -> TextButton({ onOpenUrl(url) }) { Text(tr(R.string.what_is_new_in_it)) } }
                        about.sources.forEach { url -> TextButton({ onOpenUrl(url) }) { Text(url.removePrefix("https://").trimEnd('/')) } }
                    }
                }
            }
        }
    }
}

private val RISKS = mapOf(
    "host_network" to R.string.risk_host_network,
    "docker_access" to R.string.risk_docker_access,
    "host_capabilities" to R.string.risk_host_capabilities,
    "mdns" to R.string.risk_mdns,
    "security_profiles" to R.string.risk_security_profiles,
    "privileged" to R.string.risk_privileged,
    "truenas_api_access" to R.string.risk_truenas_api_access,
    "host_pid" to R.string.risk_host_pid,
    "host_ipc" to R.string.risk_host_ipc,
)
