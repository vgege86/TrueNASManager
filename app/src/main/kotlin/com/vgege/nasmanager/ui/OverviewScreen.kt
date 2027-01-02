package com.vgege.nasmanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.widget.WidgetData

/** Every NAS at a glance. @param known by the id of each one, without those that have not answered yet. */
@Composable
fun OverviewScreen(servers: List<Server>, known: Map<String, WidgetData>, onSelect: (Server) -> Unit) = CardGrid {
    items(servers, key = { it.id }) { server -> ServerCard(server, known[server.id]) { onSelect(server) } }
}

@Composable
private fun ServerCard(server: Server, data: WidgetData?, onClick: () -> Unit) = Panel(Modifier.clickable(onClick = onClick)) {
    val color = when {
        data == null -> MaterialTheme.colorScheme.outline
        data.failure != null || data.pools.any { !it.healthy } -> Status.bad
        data.warnings.isNotEmpty() -> Status.warning
        else -> Status.good
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(color)
        Text(server.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (data != null) {
            Text(
                when {
                    data.failure != null -> tr(R.string.does_not_answer)
                    data.warnings.isNotEmpty() -> trn(R.plurals.things_to_look_at, data.warnings.size, data.warnings.size)
                    else -> tr(R.string.all_well)
                },
                color = color, style = MaterialTheme.typography.labelLarge,
            )
        }
    }
    if (data == null) {
        LinearProgressIndicator()
        return@Panel
    }
    data.failure?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    // What was known before it stopped answering is no longer news.
    if (data.failure != null) return@Panel
    data.warnings.values.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2) }
    data.pools.forEach { pool ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier, Arrangement.spacedBy(8.dp)) {
                Text(pool.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (pool.healthy) MaterialTheme.colorScheme.onSurface else Status.bad)
                pool.free?.let { Text(tr(R.string.x_free, bytes(it)), style = MaterialTheme.typography.bodySmall) }
            }
            pool.used?.let { Usage(it) }
        }
    }
    data.apps?.takeIf { it.isNotEmpty() }?.let { apps ->
        val outdated = apps.count { it.outdated }
        Text(
            tr(R.string.x_of_x_apps_running, apps.count { it.state == "RUNNING" }, apps.size) +
                if (outdated > 0) " · " + trn(R.plurals.can_be_updated, outdated, outdated) else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
