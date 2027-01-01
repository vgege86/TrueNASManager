package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.ApiService
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.form.hideSecrets
import com.vgege.nasmanager.core.form.prettyJson
import com.vgege.nasmanager.core.form.readable
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Every part of TrueNAS, also those without a screen of their own. */
@Composable
fun ServiceListScreen(services: Section<List<ApiService>>, onOpen: (ApiService) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val list = services.value
    if (list == null) {
        Centered { SectionContent(services) {} }
        return
    }
    val found = list.filter { it.name.contains(search.trim(), ignoreCase = true) || it.description.contains(search.trim(), ignoreCase = true) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(R.string.everything_the_api_of_your_truenas),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SearchField(search) { search = it }
            }
        }
        items(found, key = { it.name }) { service ->
            ListItem(
                headlineContent = { Text(service.name) },
                supportingContent = {
                    Text(
                        service.description.ifBlank {
                            when (service.kind) {
                                ApiService.Kind.LIST -> tr(R.string.list)
                                ApiService.Kind.SETTINGS -> tr(R.string.settings)
                                ApiService.Kind.OTHER -> tr(R.string.operations)
                            }
                        },
                    )
                },
                modifier = Modifier.clickable { onOpen(service) },
            )
        }
    }
}

interface ServiceActions {
    /** @param known what is already chosen of what it takes, by name. */
    fun open(method: ApiMethod, known: Map<String, JsonElement> = emptyMap())

    /** @param id of what is changed, or null for settings. */
    fun update(method: ApiMethod, id: JsonElement?, current: JsonObject)
    fun delete(method: ApiMethod, id: JsonElement, title: String)
}

private val TITLES = listOf("name", "username", "title", "description", "comment", "dataset", "path", "command", "target", "id")

/** The best there is to tell something apart in a list. */
fun entryTitle(entry: JsonObject): String =
    TITLES.firstNotNullOfOrNull { key -> (entry[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } } ?: tr(R.string.unnamed)

@Composable
fun ServiceScreen(
    methods: Section<List<ApiMethod>>, contents: Section<List<JsonObject>>, settings: Boolean, readOnly: Boolean, actions: ServiceActions,
) {
    val list = methods.value
    if (list == null) {
        Centered { SectionContent(methods) {} }
        return
    }
    var openId by remember { mutableStateOf<JsonElement?>(null) }
    val entry = openId?.let { id -> contents.value?.find { it["id"] == id } }
    fun method(action: String) = list.find { it.action == action }.takeIf { !readOnly }
    if (entry != null && !settings) {
        BackHandler { openId = null }
        EntryScreen(entry, list, readOnly, actions, ::method) { openId = null }
        return
    }

    val others = list.filter { it.action !in setOf("create", "update", "delete", "query", "config", "get_instance") || it.action == "query" && !it.lists }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val readable = settings || list.any { it.lists }
        if (settings) {
            item {
                Panel(title = tr(R.string.settings)) {
                    SectionContent(contents) { values ->
                        val current = values.firstOrNull()
                        if (current == null) {
                            Text(tr(R.string.your_user_cant_see_these_settings))
                            return@SectionContent
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Values(current)
                            method("update")?.let { Button({ actions.update(it, null, current) }) { Text(tr(R.string.edit)) } }
                        }
                    }
                }
            }
        } else if (readable) {
            method("create")?.let { item { Button({ actions.open(it) }) { Text(tr(R.string.create)) } } }
            val entries = contents.value
            when {
                entries == null -> item { SectionContent(contents) {} }
                entries.isEmpty() -> item { Text(tr(R.string.there_is_nothing_yet)) }
                else -> {
                    items(entries) { entry ->
                        Panel(Modifier.clickable(enabled = entry["id"] != null) { openId = entry["id"] }) {
                            Text(entryTitle(entry), style = MaterialTheme.typography.titleMedium)
                            entry["id"]?.let {
                                val id = (it as? JsonPrimitive)?.contentOrNull.orEmpty()
                                if (id != entryTitle(entry)) Text(tr(R.string.id_x, id), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (entries.size >= TrueNasApi.CONTENTS_LIMIT) item { Text(tr(R.string.there_are_more_only_x_are, TrueNasApi.CONTENTS_LIMIT)) }
                }
            }
        }
        operations(others.filter { !readOnly || it.reads }) { actions.open(it) }
    }
}

private fun LazyListScope.operations(methods: List<ApiMethod>, onOpen: (ApiMethod) -> Unit) {
    if (methods.isEmpty()) return
    item { Text(tr(R.string.operations), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
    items(methods, key = { it.name }) { method ->
        ListItem(
            headlineContent = { Text(method.name) },
            supportingContent = {
                val text = if (method.withFile) tr(R.string.it_needs_to_send_or_receive) else plainText(method.description)
                if (text.isNotEmpty()) Text(text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            },
            modifier = Modifier.clickable(enabled = !method.withFile) { onOpen(method) },
        )
    }
}

@Composable
private fun EntryScreen(
    entry: JsonObject, methods: List<ApiMethod>, readOnly: Boolean, actions: ServiceActions, method: (String) -> ApiMethod?, onBack: () -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    val id = entry.getValue("id")
    val title = entryTitle(entry)
    // Those that start by asking which one.
    val own = methods.filter {
        it.action !in setOf("create", "update", "delete", "query", "get_instance") && it.parameters.firstOrNull()?.name in setOf("id", "id_") &&
            (!readOnly || it.reads)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(onBack) { Text(tr(R.string.back_to_the_list)) } }
        item {
            Panel(title = title) {
                Values(entry)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    method("update")?.let { Button({ actions.update(it, id, entry) }) { Text(tr(R.string.edit)) } }
                    method("delete")?.let { OutlinedButton({ deleting = true }) { Text(tr(R.string.delete), color = Status.bad) } }
                }
            }
        }
        operations(own) { actions.open(it, mapOf(it.parameters.first().name to id)) }
    }
    if (deleting) {
        Confirm(tr(R.string.delete_x, title), tr(R.string.this_cant_be_undone), tr(R.string.delete), dangerous = true, { deleting = false }) {
            method("delete")?.let { actions.delete(it, id, title) }
        }
    }
}

/** What something holds, one line each, without what looks secret until asked. */
@Composable
private fun Values(values: JsonObject) {
    var secrets by remember { mutableStateOf(false) }
    val hidden = remember(values) { hideSecrets(values) as JsonObject }
    (if (secrets) values else hidden).forEach { (name, value) ->
        when {
            value is JsonPrimitive -> Labelled(readable(name), plain(value))
            (value as? JsonArray)?.isEmpty() == true || (value as? JsonObject)?.isEmpty() == true -> Labelled(readable(name), "—")
            value is JsonArray && value.all { it is JsonPrimitive } -> Labelled(readable(name), value.joinToString { plain(it as JsonPrimitive) })
            else -> {
                var open by remember { mutableStateOf(false) }
                Text(
                    readable(name) + if (open) " ▴" else " ▾", Modifier.clickable { open = !open },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (open) Text(prettyJson(value).take(LONGEST), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
    if (hidden != values) TextButton({ secrets = !secrets }) { Text(if (secrets) tr(R.string.hide_secrets) else tr(R.string.show_secrets)) }
}

private const val LONGEST = 10_000

private fun plain(value: JsonPrimitive) = when {
    value == JsonNull || value.content.isEmpty() -> "—"
    !value.isString && value.content == "true" -> tr(R.string.yes)
    !value.isString && value.content == "false" -> tr(R.string.no)
    else -> value.content.take(300)
}
