package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.PeriodicTest
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.onBattery
import com.vgege.nasmanager.data.Card
import com.vgege.nasmanager.data.Forecast
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn

private val Gap = Arrangement.spacedBy(12.dp)

private fun Card.label() = when (this) {
    Card.CPU -> tr(R.string.cpu)
    Card.MEMORY -> tr(R.string.memory)
    Card.TRAFFIC -> tr(R.string.network_and_disks)
    Card.STORAGE -> tr(R.string.storage)
    Card.UPS -> tr(R.string.ups)
    Card.SYSTEM -> tr(R.string.system)
}

/**
 * @param compact with only the figures, so that it all fits without scrolling.
 * @param cards what to show, in that order.
 */
@Composable
fun DashboardScreen(
    data: NasData,
    compact: Boolean = false,
    cards: List<Card> = Card.entries,
    onCompact: (Boolean) -> Unit = {},
    onCards: (List<Card>) -> Unit = {},
    onOpenAlerts: () -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val line = StaggeredGridItemSpan.FullLine
    CardGrid(if (compact) 150.dp else 340.dp) {
        item("view", span = line) {
            Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                TextButton({ onCompact(!compact) }) {
                    Icon(painterResource(if (compact) R.drawable.ic_list else R.drawable.ic_dashboard), null, Modifier.size(18.dp))
                    Text(tr(if (compact) R.string.in_detail else R.string.compact), Modifier.padding(start = 8.dp))
                }
                IconAction(R.drawable.ic_tune, tr(R.string.choose_what_is_seen)) { choosing = true }
            }
        }
        val active = data.alerts.value.orEmpty().filter { !it.dismissed }
        if (active.any { it.severity >= 2 }) {
            item("alerts", span = line) {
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
        // Most have none.
        (if (data.ups == null) cards - Card.UPS else cards).forEach { card ->
            if (!compact) {
                item(card) { CardInDetail(card, data) }
            } else if (card == Card.TRAFFIC) {
                item("network") { TrafficTile(tr(R.string.network), data.realtime?.let { "↓ ${bytes(it.receivedPerSecond)}/s" to "↑ ${bytes(it.sentPerSecond)}/s" }) }
                item("disks") {
                    TrafficTile(tr(R.string.disks), data.realtime?.let { tr(R.string.reads_x, bytes(it.diskReadPerSecond) + "/s") to tr(R.string.writes_x, bytes(it.diskWritePerSecond) + "/s") })
                }
            } else {
                item(card, span = if (card == Card.STORAGE || card == Card.SYSTEM || card == Card.UPS) line else StaggeredGridItemSpan.SingleLane) { Tile(card, data) }
            }
        }
    }
    if (choosing) CardsDialog(cards, { choosing = false }, onCards)
}

@Composable
private fun CardInDetail(card: Card, data: NasData) = Panel(title = card.label()) {
    val now = data.realtime
    when (card) {
        Card.CPU -> {
            Labelled(tr(R.string.usage), now?.let { "%.0f %%".format(Texts.locale, it.cpuPercent) } ?: "—")
            Sparkline(data.cpuHistory, slots = 60, max = 100f)
            now?.cpuTemperature?.let {
                Labelled(tr(R.string.temperature), temperature(it), if (it >= 80) Status.bad else MaterialTheme.colorScheme.onSurface)
            }
        }
        Card.MEMORY -> if (now == null || now.memoryTotal == 0L) {
            Text("—")
        } else {
            Labelled(tr(R.string.in_use), tr(R.string.x_of_x, bytes(now.memoryUsed), bytes(now.memoryTotal)))
            // Plain colour: memory filled by the ZFS cache is normal, not a warning.
            Progress(now.memoryUsed.toFloat() / now.memoryTotal)
            Labelled(tr(R.string.of_which_zfs_cache), bytes(now.arcSize))
        }
        Card.TRAFFIC -> {
            Labelled(tr(R.string.receiving), now?.let { bytes(it.receivedPerSecond) + "/s" } ?: "—")
            Sparkline(data.networkHistory, slots = 60, max = null)
            Labelled(tr(R.string.sending_enviando), now?.let { bytes(it.sentPerSecond) + "/s" } ?: "—")
            Labelled(tr(R.string.disk_reads), now?.let { bytes(it.diskReadPerSecond) + "/s" } ?: "—")
            Labelled(tr(R.string.disk_writes), now?.let { bytes(it.diskWritePerSecond) + "/s" } ?: "—")
        }
        Card.STORAGE -> SectionContent(data.pools) { pools ->
            Column(verticalArrangement = Gap) { pools.forEach { PoolSummary(it) } }
        }
        Card.UPS -> data.ups?.let { ups ->
            val onBattery = data.alerts.value.orEmpty().onBattery
            Labelled(tr(R.string.mains), tr(if (onBattery) R.string.on_battery else R.string.on_mains), if (onBattery) Status.bad else Status.good)
            ups.charge?.let {
                Labelled(tr(R.string.battery), "%.0f %%".format(Texts.locale, it))
                Progress((it / 100).toFloat(), chargeColor(it))
            }
            ups.seconds?.let { Labelled(tr(R.string.would_last), duration(it.toLong())) }
            ups.load?.let { Labelled(tr(R.string.load), "%.0f %%".format(Texts.locale, it), if (it >= 80) Status.warning else MaterialTheme.colorScheme.onSurface) }
        }
        Card.SYSTEM -> SectionContent(data.info) { info ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Labelled(tr(R.string.name), info.hostname)
                Labelled("TrueNAS", info.version)
                Labelled(tr(R.string.up_for), duration(info.uptimeSeconds.toLong()))
                Labelled(tr(R.string.processor), tr(R.string.x_x_threads, info.model, info.cores))
            }
        }
    }
}

@Composable
private fun chargeColor(percent: Double) = if (percent < 20) Status.bad else if (percent < 50) Status.warning else Status.good

@Composable
private fun TileFrame(title: String, content: @Composable ColumnScope.() -> Unit) = Panel(Modifier.heightIn(min = TILE)) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    content()
}

private val TILE = 124.dp

@Composable
private fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun TrafficTile(title: String, rates: Pair<String, String>?) = TileFrame(title) {
    Text(rates?.first ?: "—", style = MaterialTheme.typography.titleSmall)
    Text(rates?.second.orEmpty(), style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Tile(card: Card, data: NasData) {
    val now = data.realtime
    when (card) {
        Card.CPU -> TileFrame(card.label()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(now?.let { "%.0f %%".format(Texts.locale, it.cpuPercent) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                now?.cpuTemperature?.let { Hint(temperature(it), if (it >= 80) Status.bad else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Progress(((now?.cpuPercent ?: 0.0) / 100).toFloat())
        }
        Card.MEMORY -> TileFrame(card.label()) {
            val share = now?.takeIf { it.memoryTotal > 0 }?.let { it.memoryUsed.toFloat() / it.memoryTotal }
            Text(share?.let { "%.0f %%".format(Texts.locale, it * 100) } ?: "—", style = MaterialTheme.typography.titleLarge)
            Progress(share ?: 0f)
            if (now != null && share != null) Hint(tr(R.string.x_of_x, bytes(now.memoryUsed), bytes(now.memoryTotal)))
        }
        Card.STORAGE -> Panel {
            SectionContent(data.pools) { pools ->
                Column(verticalArrangement = Gap) {
                    pools.forEach { status ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Dot(poolColor(status))
                                Text(status.pool.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                if (status.pool.healthy && !status.pool.warning) {
                                    status.space?.let { Hint(tr(R.string.x_free, bytes(it.available))) }
                                } else {
                                    Hint(poolStatus(status.pool.status), poolColor(status))
                                }
                            }
                            status.space?.let { Usage(it.fraction) }
                        }
                    }
                }
            }
        }
        Card.UPS -> data.ups?.let { ups ->
            TileFrame(card.label()) {
                Text(ups.charge?.let { "%.0f %%".format(Texts.locale, it) } ?: "—", style = MaterialTheme.typography.titleLarge)
                ups.charge?.let { Progress((it / 100).toFloat(), chargeColor(it)) }
                if (data.alerts.value.orEmpty().onBattery) Hint(tr(R.string.on_battery), Status.bad) else ups.seconds?.let { Hint(duration(it.toLong())) }
            }
        }
        Card.SYSTEM -> Panel {
            SectionContent(data.info) { Text("${it.hostname} · TrueNAS ${it.version} · ${duration(it.uptimeSeconds.toLong())}", style = MaterialTheme.typography.bodySmall) }
        }
        Card.TRAFFIC -> Unit
    }
}

@Composable
private fun CardsDialog(cards: List<Card>, onDismiss: () -> Unit, onConfirm: (List<Card>) -> Unit) {
    var order by remember { mutableStateOf(cards + (Card.entries - cards.toSet())) }
    var shown by remember { mutableStateOf(cards.toSet()) }
    fun move(card: Card, by: Int) {
        val at = order.indexOf(card)
        order = (order - card).toMutableList().apply { add(at + by, card) }
    }
    FormDialog(tr(R.string.choose_what_is_seen), tr(R.string.save), shown.isNotEmpty(), onDismiss, { onConfirm(order.filter { it in shown }) }) {
        order.forEachIndexed { index, card ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Check(card.label(), card in shown) { on -> shown = if (on) shown + card else shown - card } }
                if (index > 0) Box(Modifier.rotate(180f)) { IconAction(R.drawable.ic_expand, tr(R.string.move_x_up, card.label())) { move(card, -1) } }
                if (index < order.lastIndex) IconAction(R.drawable.ic_expand, tr(R.string.move_x_down, card.label())) { move(card, 1) } else Box(Modifier.size(48.dp))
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
    var growing by remember { mutableStateOf<Pool?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    if (actions != null && creating) {
        BackHandler { creating = false }
        NewPoolScreen(data.pools.value.orEmpty().map { it.pool.name }, actions) { creating = false }
        return
    }
    val open = data.disks.value?.find { it.disk.name == shown }
    if (actions != null && open != null) {
        BackHandler { shown = null }
        DiskScreen(open, actions) { shown = null }
        return
    }
    CardGrid {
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
                val onGrow = if (free && status.pool.healthy && status.pool.scan?.running != true) ({ growing = status.pool }) else null
                PoolCard(status, data.forecasts[status.pool.name], readOnly, poolKey(status.pool) in busy, onStep, onGrow) { start -> confirm = status.pool.name to start }
            }
        }
        if (!readOnly && actions != null) {
            item("create") {
                if (NEW_POOL in busy) Panel(title = tr(R.string.creating_the_pool)) { LinearProgressIndicator(Modifier.fillMaxWidth()) } else OutlinedButton({ creating = true }) { Text(tr(R.string.create_a_pool)) }
            }
        }
        item("disks") {
            Panel(title = tr(R.string.disks)) {
                SectionContent(data.disks) { disks ->
                    Column(verticalArrangement = Gap) {
                        disks.forEachIndexed { index, disk ->
                            if (index > 0) HorizontalDivider()
                            DiskRow(disk, if (actions == null) null else ({ shown = disk.disk.name }))
                        }
                    }
                }
            }
        }
        if (!readOnly && actions != null && !data.disks.value.isNullOrEmpty()) item("periodic") { Periodic(actions, PERIODIC_TEST in busy) }
    }
    step?.let { (pool, disk, chosen) ->
        val known = data.disks.value?.firstOrNull { it.disk.name == disk.disk }?.disk
        if (actions != null) DiskStepDialog(chosen, pool, disk, known?.serial, known?.size, actions) { step = null }
    }
    growing?.let { pool -> if (actions != null) GrowPoolDialog(pool, actions) { growing = null } }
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

/** TrueNAS no longer has it in its web. */
@Composable
private fun Periodic(actions: DiskActions, busy: Boolean) {
    val known by remember(actions) { actions.periodic }.collectAsStateWithLifecycle(Section())
    // A key that may not see the tasks cannot make them either.
    val current = known.value ?: return
    Panel(title = tr(R.string.periodic_test)) {
        Hint(tr(R.string.periodic_test_hint))
        Chips(listOf(null) + PeriodicTest.entries, current.firstOrNull(), {
            when (it) {
                null -> tr(R.string.none_ninguna).replaceFirstChar(Char::uppercase)
                PeriodicTest.SHORT -> tr(R.string.short_each_week)
                PeriodicTest.LONG -> tr(R.string.long_each_month)
            }
        }) { if (!busy && it != current.firstOrNull()) actions.setPeriodic(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun PoolCard(
    status: PoolStatus, forecast: Forecast?, readOnly: Boolean, busy: Boolean,
    onStep: ((Vdev, DiskStep) -> Unit)?, onGrow: (() -> Unit)?, onScrub: (Boolean) -> Unit,
) {
    val pool = status.pool
    var explaining by remember { mutableStateOf(false) }
    Panel {
        PoolSummary(status)
        forecast?.let { ForecastText(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        pool.statusDetail?.takeIf { !pool.healthy || pool.warning }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = poolColor(status))
        }
        pool.fragmentation?.let {
            // Only together do they slow it down.
            val slow = (it.toIntOrNull() ?: 0) >= 50 && (status.space?.fraction ?: 0f) > 0.8f
            Box(Modifier.clickable(onClickLabel = tr(R.string.what_is_it)) { explaining = true }) {
                Labelled(tr(R.string.fragmentation_what_is_it), "$it %", if (slow) Status.warning else Color.Unspecified)
            }
        }
        pool.scan?.let { scan ->
            val resilver = scan.function == "RESILVER"
            if (scan.running) {
                val left = scan.secondsLeft?.let { " " + tr(R.string.x_left, duration(it)) }.orEmpty()
                Labelled(if (resilver) tr(R.string.resilver) else tr(R.string.check), "%.1f %%".format(Texts.locale, scan.percentage ?: 0.0) + left)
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onScrub(!scrubbing) }) {
                    Text(if (scrubbing) tr(R.string.stop_check) else tr(R.string.check_now))
                }
                if (onGrow != null) OutlinedButton(onGrow) { Text(tr(R.string.expand)) }
            }
        }
    }
    if (explaining) {
        AlertDialog(
            { explaining = false }, { TextButton({ explaining = false }) { Text(tr(R.string.close)) } },
            title = { Text(tr(R.string.fragmentation)) }, text = { Text(tr(R.string.it_is_that_of_the_free_space), Modifier.verticalScroll(rememberScrollState())) },
        )
    }
}

@Composable
private fun ForecastText(forecast: Forecast) = Text(
    when (forecast) {
        is Forecast.Learning -> trn(R.plurals.learning_how_fast_it_fills, forecast.days, forecast.days)
        Forecast.Steady -> tr(R.string.it_barely_grows)
        is Forecast.Full -> tr(R.string.at_this_rate_it_will_be, about(forecast.days), bytes(forecast.weekly))
    },
    style = MaterialTheme.typography.bodySmall,
    color = if (forecast is Forecast.Full && forecast.days < 60) Status.warning else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** No more exact than such a guess can be. */
private fun about(days: Long): String {
    val (unit, count) = when {
        days < 14 -> R.plurals.days to days.coerceAtLeast(1)
        days < 60 -> R.plurals.weeks to days / 7
        days < 730 -> R.plurals.months to days / 30
        else -> R.plurals.years to days / 365
    }
    return trn(unit, count.toInt(), count)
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
private fun DiskRow(status: DiskStatus, onOpen: (() -> Unit)?) {
    val disk = status.disk
    Row(if (onOpen == null) Modifier else Modifier.clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
            Text(temperature(it), color = heat(it, disk.type), style = MaterialTheme.typography.titleMedium)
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
    updates: Boolean = true,
    onUpdates: (Boolean) -> Unit = {},
    disks: Boolean? = null,
    onDisks: (Boolean) -> Unit = {},
) {
    CardGrid {
        item(key = "notify", span = StaggeredGridItemSpan.FullLine) {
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
                if (notify) Check(tr(R.string.also_of_the_apps_that_can), updates, onUpdates)
                if (notify && disks != null) Check(tr(R.string.look_each_day_at_the_health), disks, onDisks)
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
