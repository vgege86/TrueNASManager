package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.CatalogApp
import com.vgege.nasmanager.core.form.readable
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

fun catalogKey(app: CatalogApp) = "catalog:${app.train}/${app.name}"

@Composable
fun CatalogScreen(
    catalog: Section<List<CatalogApp>>,
    busy: Set<String>,
    readOnly: Boolean,
    onInstall: (CatalogApp) -> Unit,
    onCompose: () -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val apps = catalog.value
    if (apps == null) {
        Centered { SectionContent(catalog) {} }
        return
    }
    val words = search.trim().split(' ').filter { it.isNotEmpty() }
    val found = apps.filter { app ->
        (category == null || category in app.categories) && words.all { word ->
            listOf(app.name, app.title, app.description).any { it.contains(word, ignoreCase = true) }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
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
        if (found.isEmpty()) item { Text(tr(R.string.no_app_matches)) }
        items(found, key = ::catalogKey) { app ->
            Panel(title = app.title) {
                Text(app.description, style = MaterialTheme.typography.bodyMedium)
                val origin = when (app.train) {
                    "stable" -> tr(R.string.official)
                    "community" -> tr(R.string.community)
                    else -> app.train
                }
                Text(
                    listOfNotNull(app.version, origin, tr(R.string.already_installed).takeIf { app.installed }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    catalogKey(app) in busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    !app.healthy -> Text(tr(R.string.its_entry_in_the_catalog_has), color = Status.warning)
                    !readOnly -> OutlinedButton({ onInstall(app) }) { Text(tr(R.string.install)) }
                }
            }
        }
    }
}
