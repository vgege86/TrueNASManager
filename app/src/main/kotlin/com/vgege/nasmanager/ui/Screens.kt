package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.util.Locale

private val ScreenPadding = PaddingValues(16.dp)
private val Gap = Arrangement.spacedBy(12.dp)


@Composable
fun DashboardScreen(data: NasData, onOpenAlerts: () -> Unit) {
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Gap) {
        val active = data.alerts.value.orEmpty().filter { !it.dismissed }
        if (active.any { it.severity >= 2 }) {
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Dot(alertColor(active.first()))
                        Text(
                            plainText(active.first().message),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                        )
                        TextButton(onOpenAlerts) { Text(if (active.size > 1) tr(R.string.view_x, active.size) else tr(R.string.view)) }
                    }
                }
            }
        }
        item {
            Panel(title = "CPU") {
                val now = data.realtime
                Labelled(tr(R.string.usage), now?.let { "%.0f %%".format(Locale.getDefault(), it.cpuPercent) } ?: "—")
                Sparkline(data.cpuHistory, slots = 60, max = 100f)
                now?.cpuTemperature?.let {
                    Labelled(tr(R.string.temperature), temperature(it), if (it >= 80) Status.bad else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        item {
            Panel(title = tr(R.string.memory)) {
                val now = data.realtime
                if (now == null || now.memoryTotal == 0L) {
                    Text("—")
                } else {
                    Labelled(tr(R.string.in_use), tr(R.string.x_of_x, bytes(now.memoryUsed), bytes(now.memoryTotal)))
                    // Plain colour: memory filled by the ZFS cache is normal, not a warning.
                    Progress(now.memoryUsed.toFloat() / now.memoryTotal)
                    Labelled(tr(R.string.of_which_zfs_cache), bytes(now.arcSize))
                }
            }
        }
        item {
            Panel(title = tr(R.string.network_and_disks)) {
                val now = data.realtime
                Labelled(tr(R.string.receiving), now?.let { bytes(it.receivedPerSecond) + "/s" } ?: "—")
                Sparkline(data.networkHistory, slots = 60, max = null)
                Labelled(tr(R.string.sending_enviando), now?.let { bytes(it.sentPerSecond) + "/s" } ?: "—")
                Labelled(tr(R.string.disk_reads), now?.let { bytes(it.diskReadPerSecond) + "/s" } ?: "—")
                Labelled(tr(R.string.disk_writes), now?.let { bytes(it.diskWritePerSecond) + "/s" } ?: "—")
            }
        }
        item {
            Panel(title = tr(R.string.storage)) {
                SectionContent(data.pools) { pools ->
                    Column(verticalArrangement = Gap) { pools.forEach { PoolSummary(it) } }
                }
            }
        }
        item {
            Panel(title = tr(R.string.system)) {
                SectionContent(data.info) { info ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Labelled(tr(R.string.name), info.hostname)
                        Labelled("TrueNAS", info.version)
                        Labelled(tr(R.string.up_for), duration(info.uptimeSeconds.toLong()))
                        Labelled(tr(R.string.processor), tr(R.string.x_x_threads, info.model, info.cores))
                    }
                }
            }
        }
    }
}

@Composable
private fun PoolSummary(status: PoolStatus) {
    val pool = status.pool
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(poolColor(status))
            Text(pool.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(poolStatus(pool.status), color = poolColor(status), style = MaterialTheme.typography.labelLarge)
        }
        val space = status.space
        if (space != null) {
            Usage(space.fraction)
            Text(
                tr(R.string.x_used_x_free, bytes(space.used), bytes(space.available)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun poolColor(status: PoolStatus) = when {
    !status.pool.healthy -> Status.bad
    status.pool.warning -> Status.warning
    else -> Status.good
}

private fun poolStatus(status: String) = when (status) {
    "ONLINE" -> tr(R.string.healthy)
    "DEGRADED" -> tr(R.string.degraded)
    "FAULTED" -> tr(R.string.faulted)
    "OFFLINE" -> tr(R.string.offline)
    "UNAVAIL" -> tr(R.string.unavailable)
    "REMOVED" -> tr(R.string.removed)
    else -> status
}

/** @param actions what to do with the disks of the pools, or null to only show them. */
@Composable
fun StorageScreen(data: NasData, readOnly: Boolean, actions: DiskActions? = null, busy: Set<String> = emptySet(), onScrub: (pool: String, start: Boolean) -> Unit) {
    var confirm by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var step by remember { mutableStateOf<Triple<Pool, Vdev, DiskStep>?>(null) }
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Gap) {
        val pools = data.pools.value
        if (pools == null) {
            item { Panel(title = tr(R.string.pools)) { SectionContent(data.pools) {} } }
        } else if (pools.isEmpty()) {
            item { Panel(title = tr(R.string.pools)) { Text(tr(R.string.there_are_no_pools)) } }
        } else {
            items(pools, key = { it.pool.id }) { status ->
                // While it is copying data to one, moving another would be too much.
                val free = !readOnly && actions != null && poolKey(status.pool) !in busy && !status.pool.resilvering
                val onStep = if (free) ({ disk: Vdev, chosen: DiskStep -> step = Triple(status.pool, disk, chosen) }) else null
                PoolCard(status, readOnly, poolKey(status.pool) in busy, onStep) { start -> confirm = status.pool.name to start }
            }
        }
        item {
            Panel(title = tr(R.string.disks)) {
                SectionContent(data.disks) { disks ->
                    Column(verticalArrangement = Gap) {
                        disks.forEachIndexed { index, disk ->
                            if (index > 0) HorizontalDivider()
                            DiskRow(disk)
                        }
                    }
                }
            }
        }
    }
    step?.let { (pool, disk, chosen) ->
        val known = data.disks.value?.firstOrNull { it.disk.name == disk.disk }?.disk
        if (actions != null) DiskStepDialog(chosen, pool, disk, known?.serial, known?.size, actions) { step = null }
    }
    confirm?.let { (pool, start) ->
        Confirm(
            title = if (start) tr(R.string.check_x, pool) else tr(R.string.stop_the_check),
            text = if (start) {
                tr(R.string.the_scrub_reads_the_whole_pool)
            } else {
                tr(R.string.the_scrub_of_x_will_be, pool)
            },
            action = if (start) tr(R.string.start) else tr(R.string.stop),
            onDismiss = { confirm = null },
            onConfirm = { onScrub(pool, start) },
        )
    }
}

@Composable
private fun PoolCard(status: PoolStatus, readOnly: Boolean, busy: Boolean, onStep: ((Vdev, DiskStep) -> Unit)?, onScrub: (Boolean) -> Unit) {
    val pool = status.pool
    Panel {
        PoolSummary(status)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        pool.statusDetail?.takeIf { !pool.healthy || pool.warning }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = poolColor(status))
        }
        pool.fragmentation?.let { Labelled(tr(R.string.fragmentation), "$it %") }
        pool.scan?.let { scan ->
            val resilver = scan.function == "RESILVER"
            if (scan.running) {
                val left = scan.secondsLeft?.let { " " + tr(R.string.x_left, duration(it)) }.orEmpty()
                Labelled(if (resilver) tr(R.string.resilver) else tr(R.string.check), "%.1f %%".format(Locale.getDefault(), scan.percentage ?: 0.0) + left)
                Progress(((scan.percentage ?: 0.0) / 100).toFloat())
            } else if (scan.endTime > 0) {
                val errors = scan.errors ?: 0
                Labelled(
                    if (resilver) tr(R.string.last_resilver) else tr(R.string.last_check),
                    date(scan.endTime) + if (errors > 0) " · " + trn(R.plurals.errors, errors.toInt(), errors) else "",
                    if (errors > 0) Status.bad else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        pool.topology?.let { topology ->
            HorizontalDivider()
            VdevGroup(tr(R.string.data), topology.data, onStep)
            VdevGroup(tr(R.string.metadata), topology.special, onStep)
            VdevGroup(tr(R.string.deduplication), topology.dedup, onStep)
            VdevGroup(tr(R.string.log), topology.log, onStep)
            VdevGroup(tr(R.string.cache), topology.cache, null)
            VdevGroup(tr(R.string.spare), topology.spare, null)
        }
        val scrubbing = pool.scan?.running == true && pool.scan?.function != "RESILVER"
        if (!readOnly && !pool.resilvering) {
            OutlinedButton(onClick = { onScrub(!scrubbing) }) {
                Text(if (scrubbing) tr(R.string.stop_check) else tr(R.string.check_now))
            }
        }
    }
}

@Composable
private fun VdevGroup(title: String, vdevs: List<Vdev>, onStep: ((Vdev, DiskStep) -> Unit)?) {
    if (vdevs.isEmpty()) return
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    vdevs.forEach { VdevRow(it, null, 0, onStep) }
}

@Composable
private fun VdevRow(vdev: Vdev, parent: Vdev?, depth: Int, onStep: ((Vdev, DiskStep) -> Unit)?) {
    val errors = vdev.stats?.total ?: 0
    val color = when {
        vdev.status !in listOf("ONLINE", "AVAIL", "") -> Status.bad
        errors > 0 -> Status.warning
        else -> Status.good
    }
    Row(
        Modifier.padding(start = (depth * 16).dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Dot(color)
        Text(
            when {
                vdev.type != "DISK" -> vdev.name
                vdev.disk != null -> vdev.disk.orEmpty()
                else -> tr(R.string.missing_disk) + vdev.missing?.serial?.ifEmpty { null }?.let { " · $it" }.orEmpty()
            },
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        val detail = listOfNotNull(
            poolStatus(vdev.status).takeIf { vdev.status !in listOf("ONLINE", "AVAIL", "") },
            trn(R.plurals.errors, errors.toInt(), errors).takeIf { errors > 0 },
        )
        if (detail.isNotEmpty()) {
            Text(detail.joinToString(" · "), color = color, style = MaterialTheme.typography.bodySmall)
        }
        val steps = if (onStep != null) diskSteps(vdev, parent) else emptyList()
        if (onStep != null && steps.isNotEmpty()) {
            OptionsMenu(tr(R.string.options_for_x, vdev.disk ?: tr(R.string.missing_disk_disco_ausente)), steps.map { MenuItem(it.label) { onStep(vdev, it) } })
        }
    }
    vdev.children.forEach { VdevRow(it, vdev, depth + 1, onStep) }
}

@Composable
private fun DiskRow(status: DiskStatus) {
    val disk = status.disk
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(disk.name + disk.pool?.let { " · $it" }.orEmpty(), style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(disk.model, disk.size?.let(::bytes), disk.type).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                tr(R.string.serial_no_x, disk.serial),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        status.temperature?.let {
            // Flash runs hotter than spinning disks without that being a problem.
            val (warm, hot) = if (disk.type == "HDD") 45 to 55 else 65 to 75
            val color = when {
                it >= hot -> Status.bad
                it >= warm -> Status.warning
                else -> Status.good
            }
            Text(temperature(it), color = color, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun alertColor(alert: Alert) = when {
    alert.dismissed -> MaterialTheme.colorScheme.outline
    alert.isCritical -> Status.bad
    alert.severity == 2 -> Status.warning
    else -> MaterialTheme.colorScheme.primary
}

private fun alertLevel(level: String) = when (level) {
    "INFO" -> tr(R.string.information)
    "NOTICE" -> tr(R.string.notice)
    "WARNING" -> tr(R.string.warning)
    "ERROR" -> tr(R.string.error)
    "CRITICAL" -> tr(R.string.critical)
    "ALERT" -> tr(R.string.alert)
    "EMERGENCY" -> tr(R.string.emergency)
    else -> level
}

@Composable
fun AlertsScreen(
    data: NasData,
    readOnly: Boolean,
    notify: Boolean,
    onNotify: (Boolean) -> Unit,
    onDismissAlert: (Alert) -> Unit,
    onRestore: (Alert) -> Unit,
) {
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Gap) {
        item(key = "notify") {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.alert_me_on_the_phone), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Switch(notify, onNotify)
                }
                Text(
                    tr(R.string.of_new_alerts_that_are_more),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val alerts = data.alerts.value.orEmpty()
        if (alerts.isEmpty()) item(key = "none") { Panel { SectionContent(data.alerts) { Text(tr(R.string.there_are_no_alerts_all_in)) } } }
        items(alerts, key = { it.uuid }) { alert ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dot(alertColor(alert))
                    Text(alertLevel(alert.level), color = alertColor(alert), style = MaterialTheme.typography.labelLarge)
                    Text(
                        date(alert.datetime),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(plainText(alert.message), style = MaterialTheme.typography.bodyMedium)
                if (!readOnly) {
                    TextButton(onClick = { if (alert.dismissed) onRestore(alert) else onDismissAlert(alert) }) {
                        Text(if (alert.dismissed) tr(R.string.restore_recuperar) else tr(R.string.discard))
                    }
                }
            }
        }
    }
}
