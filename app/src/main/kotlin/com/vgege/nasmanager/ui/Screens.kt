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
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.data.NasData
import java.util.Locale

private val ScreenPadding = PaddingValues(16.dp)
private val Gap = Arrangement.spacedBy(12.dp)

private fun celsius(value: Double) = "%.0f °C".format(Locale.getDefault(), value)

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
                        TextButton(onOpenAlerts) { Text(if (active.size > 1) "Ver ${active.size}" else "Ver") }
                    }
                }
            }
        }
        item {
            Panel(title = "CPU") {
                val now = data.realtime
                Labelled("Uso", now?.let { "%.0f %%".format(Locale.getDefault(), it.cpuPercent) } ?: "—")
                Sparkline(data.cpuHistory, slots = 60, max = 100f)
                now?.cpuTemperature?.let {
                    Labelled("Temperatura", celsius(it), if (it >= 80) Status.bad else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        item {
            Panel(title = "Memoria") {
                val now = data.realtime
                if (now == null || now.memoryTotal == 0L) {
                    Text("—")
                } else {
                    Labelled("En uso", "${bytes(now.memoryUsed)} de ${bytes(now.memoryTotal)}")
                    // Plain colour: memory filled by the ZFS cache is normal, not a warning.
                    Progress(now.memoryUsed.toFloat() / now.memoryTotal)
                    Labelled("De ello, caché ZFS", bytes(now.arcSize))
                }
            }
        }
        item {
            Panel(title = "Red y discos") {
                val now = data.realtime
                Labelled("Recibiendo", now?.let { bytes(it.receivedPerSecond) + "/s" } ?: "—")
                Sparkline(data.networkHistory, slots = 60, max = null)
                Labelled("Enviando", now?.let { bytes(it.sentPerSecond) + "/s" } ?: "—")
                Labelled("Lectura de disco", now?.let { bytes(it.diskReadPerSecond) + "/s" } ?: "—")
                Labelled("Escritura en disco", now?.let { bytes(it.diskWritePerSecond) + "/s" } ?: "—")
            }
        }
        item {
            Panel(title = "Almacenamiento") {
                SectionContent(data.pools) { pools ->
                    Column(verticalArrangement = Gap) { pools.forEach { PoolSummary(it) } }
                }
            }
        }
        item {
            Panel(title = "Sistema") {
                SectionContent(data.info) { info ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Labelled("Nombre", info.hostname)
                        Labelled("TrueNAS", info.version)
                        Labelled("Encendido hace", duration(info.uptimeSeconds.toLong()))
                        Labelled("Procesador", "${info.model} (${info.cores} hilos)")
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
                "${bytes(space.used)} usados · ${bytes(space.available)} libres",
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
    "ONLINE" -> "Correcto"
    "DEGRADED" -> "Degradado"
    "FAULTED" -> "Averiado"
    "OFFLINE" -> "Desconectado"
    "UNAVAIL" -> "No disponible"
    "REMOVED" -> "Retirado"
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
            item { Panel(title = "Pools") { SectionContent(data.pools) {} } }
        } else if (pools.isEmpty()) {
            item { Panel(title = "Pools") { Text("No hay ningún pool") } }
        } else {
            items(pools, key = { it.pool.id }) { status ->
                // While it is copying data to one, moving another would be too much.
                val free = !readOnly && actions != null && poolKey(status.pool) !in busy && !status.pool.resilvering
                val onStep = if (free) ({ disk: Vdev, chosen: DiskStep -> step = Triple(status.pool, disk, chosen) }) else null
                PoolCard(status, readOnly, poolKey(status.pool) in busy, onStep) { start -> confirm = status.pool.name to start }
            }
        }
        item {
            Panel(title = "Discos") {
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
            title = if (start) "Verificar $pool" else "Detener la verificación",
            text = if (start) {
                "El scrub lee todo el pool para detectar y reparar errores. Puede tardar horas y el NAS irá más lento."
            } else {
                "Se cancelará el scrub de $pool. La próxima vez empezará desde el principio."
            },
            action = if (start) "Iniciar" else "Detener",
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
        pool.fragmentation?.let { Labelled("Fragmentación", "$it %") }
        pool.scan?.let { scan ->
            val name = if (scan.function == "RESILVER") "Reconstrucción" else "Verificación"
            if (scan.running) {
                val left = scan.secondsLeft?.let { " · quedan ${duration(it)}" }.orEmpty()
                Labelled(name, "%.1f %%".format(Locale.getDefault(), scan.percentage ?: 0.0) + left)
                Progress(((scan.percentage ?: 0.0) / 100).toFloat())
            } else if (scan.endTime > 0) {
                val errors = scan.errors ?: 0
                Labelled(
                    "Última ${name.lowercase()}",
                    date(scan.endTime) + if (errors > 0) " · $errors errores" else "",
                    if (errors > 0) Status.bad else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        pool.topology?.let { topology ->
            HorizontalDivider()
            VdevGroup("Datos", topology.data, onStep)
            VdevGroup("Metadatos", topology.special, onStep)
            VdevGroup("Deduplicación", topology.dedup, onStep)
            VdevGroup("Registro", topology.log, onStep)
            VdevGroup("Caché", topology.cache, null)
            VdevGroup("Reserva", topology.spare, null)
        }
        val scrubbing = pool.scan?.running == true && pool.scan?.function != "RESILVER"
        if (!readOnly && !pool.resilvering) {
            OutlinedButton(onClick = { onScrub(!scrubbing) }) {
                Text(if (scrubbing) "Detener verificación" else "Verificar ahora")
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
                else -> "Disco ausente" + vdev.missing?.serial?.ifEmpty { null }?.let { " · $it" }.orEmpty()
            },
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        val detail = listOfNotNull(
            poolStatus(vdev.status).takeIf { vdev.status !in listOf("ONLINE", "AVAIL", "") },
            "$errors errores".takeIf { errors > 0 },
        )
        if (detail.isNotEmpty()) {
            Text(detail.joinToString(" · "), color = color, style = MaterialTheme.typography.bodySmall)
        }
        val steps = if (onStep != null) diskSteps(vdev, parent) else emptyList()
        if (onStep != null && steps.isNotEmpty()) {
            OptionsMenu("Opciones de ${vdev.disk ?: "disco ausente"}", steps.map { MenuItem(it.label) { onStep(vdev, it) } })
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
                "N.º de serie ${disk.serial}",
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
            Text(celsius(it), color = color, style = MaterialTheme.typography.titleMedium)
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
    "INFO" -> "Información"
    "NOTICE" -> "Aviso"
    "WARNING" -> "Advertencia"
    "ERROR" -> "Error"
    "CRITICAL" -> "Crítica"
    "ALERT" -> "Urgente"
    "EMERGENCY" -> "Emergencia"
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
                    Text("Avisarme en el móvil", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Switch(notify, onNotify)
                }
                Text(
                    "De las alertas nuevas que no sean solo informativas, y de si el NAS deja de responder mientras estás en la red " +
                        "desde la que lo usas. Se comprueba cada 15 minutos más o menos; con el móvil en reposo, menos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val alerts = data.alerts.value.orEmpty()
        if (alerts.isEmpty()) item(key = "none") { Panel { SectionContent(data.alerts) { Text("No hay alertas. Todo en orden.") } } }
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
                        Text(if (alert.dismissed) "Recuperar" else "Descartar")
                    }
                }
            }
        }
    }
}
