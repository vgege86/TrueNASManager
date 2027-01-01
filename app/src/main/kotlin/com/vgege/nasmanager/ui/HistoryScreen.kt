package com.vgege.nasmanager.ui

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.GraphKind
import com.vgege.nasmanager.core.api.History
import com.vgege.nasmanager.core.api.Period
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log
import kotlin.math.pow
import kotlinx.coroutines.flow.Flow

private enum class Subject(@StringRes private val title: Int, val kinds: List<GraphKind>) {
    Processor(R.string.cpu, listOf(GraphKind.CPU, GraphKind.CPU_TEMPERATURE)),
    Memory(R.string.memory, listOf(GraphKind.MEMORY, GraphKind.ARC)),
    Network(R.string.network, listOf(GraphKind.NETWORK)),
    Disks(R.string.disks, listOf(GraphKind.DISK, GraphKind.DISK_TEMPERATURE)),
    ;

    val label get() = tr(title)
}

private fun Period.label() = when (this) {
    Period.HOUR -> tr(R.string.hour)
    Period.DAY -> tr(R.string.day)
    Period.WEEK -> tr(R.string.week)
    Period.MONTH -> tr(R.string.month)
}

private fun GraphKind.title() = when (this) {
    GraphKind.CPU -> tr(R.string.processor_usage)
    GraphKind.CPU_TEMPERATURE -> tr(R.string.processor_temperature)
    GraphKind.MEMORY -> tr(R.string.available_memory)
    GraphKind.ARC -> tr(R.string.zfs_cache)
    GraphKind.NETWORK -> tr(R.string.network_traffic)
    GraphKind.DISK -> tr(R.string.reads_and_writes)
    GraphKind.DISK_TEMPERATURE -> tr(R.string.temperature)
}

private fun GraphKind.series() = when (this) {
    GraphKind.NETWORK -> listOf(tr(R.string.received), tr(R.string.sent))
    GraphKind.DISK -> listOf(tr(R.string.read), tr(R.string.written))
    else -> listOf("")
}

private fun GraphKind.text(value: Double) = when (this) {
    GraphKind.CPU -> "%.0f %%".format(Locale.getDefault(), value)
    GraphKind.CPU_TEMPERATURE, GraphKind.DISK_TEMPERATURE -> temperature(value)
    GraphKind.MEMORY, GraphKind.ARC -> bytes(value)
    GraphKind.NETWORK, GraphKind.DISK -> bytes(value) + "/s"
}

/** From where to where the scale goes, in round numbers. */
internal fun scale(kind: GraphKind, lowest: Double, highest: Double): Pair<Double, Double> = when (kind) {
    GraphKind.CPU -> 0.0 to 100.0
    // Changes of temperature matter, not how far it is from zero.
    GraphKind.CPU_TEMPERATURE, GraphKind.DISK_TEMPERATURE -> {
        val from = floor(lowest / 10) * 10
        from to maxOf(ceil(highest / 10) * 10, from + 10)
    }
    else -> {
        val unit = 1024.0.pow(floor(log(maxOf(highest, 1024.0), 1024.0)))
        val amount = highest / unit
        val step = 10.0.pow(floor(log(maxOf(amount, 1.0), 10.0)))
        0.0 to (listOf(1, 2, 5, 10).map { it * step }.first { it >= amount * 0.999 } * unit)
    }
}

/** The name of the NAS for a disk is long, and until 25.04 it lacks the usual one. */
internal fun graphName(id: String, disks: List<Disk>): String {
    val disk = disks.find { it.serial.isNotEmpty() && it.serial in id } ?: disks.find { id.substringBefore(" |") == it.name } ?: return id
    return listOfNotNull(disk.name, disk.model).joinToString(" · ")
}

@Composable
fun HistoryScreen(disks: List<Disk>, history: (GraphKind, Period) -> Flow<Section<List<History>>>) {
    var subject by rememberSaveable { mutableStateOf(Subject.Processor) }
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Chips(Subject.entries, subject, { it.label }) { subject = it }
            Chips(Period.entries, period, { it.label() }) { period = it }
        }
        items(subject.kinds, key = { "$it $period" }) { kind ->
            val section by remember(kind, period) { history(kind, period) }.collectAsStateWithLifecycle(Section())
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val graphs = section.value
                if (graphs.isNullOrEmpty()) {
                    Panel(title = kind.title()) {
                        SectionContent(section) {
                            Text(tr(R.string.truenas_does_not_keep_this_data), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    graphs.forEach { graph ->
                        val name = if (kind == GraphKind.NETWORK || kind == GraphKind.DISK || kind == GraphKind.DISK_TEMPERATURE) graphName(graph.of, disks) else null
                        Graph(kind, period, name, graph)
                    }
                }
            }
        }
    }
}

@Composable
private fun Graph(kind: GraphKind, period: Period, name: String?, history: History) {
    val context = LocalContext.current
    fun time(millis: Long, long: Boolean) = DateUtils.formatDateTime(
        context, millis,
        when {
            period == Period.HOUR || period == Period.DAY && !long -> DateUtils.FORMAT_SHOW_TIME
            long -> DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
            else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        },
    )
    val names = kind.series()
    val colors = listOf(Status.first, Status.second)
    val values = history.series.flatMap { it.points }.filterNotNull()
    val (from, to) = scale(kind, values.min().toDouble(), values.max().toDouble())
    var chosen by remember(kind, period) { mutableStateOf<Int?>(null) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall

    Panel(title = kind.title()) {
        if (name != null) Text(name, style = small, color = dim)
        // Which line is which, with what it was at the moment touched, or in all.
        Text(chosen?.let { time(history.time(it), long = true) } ?: tr(R.string.overall), style = small, color = dim)
        history.series.forEachIndexed { index, series ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (history.series.size > 1) {
                    Canvas(Modifier.size(14.dp, 3.dp)) { drawLine(colors[index], Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round) }
                    Text(names[index], style = MaterialTheme.typography.bodyMedium)
                }
                val at = chosen
                Text(
                    when {
                        at == null -> tr(R.string.average_x_maximum_x, kind.text(series.average), kind.text(series.highest))
                        else -> series.points[at]?.let { kind.text(it.toDouble()) } ?: tr(R.string.no_data)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Text(kind.text(to), style = small, color = dim)
        val grid = MaterialTheme.colorScheme.outlineVariant
        val ink = MaterialTheme.colorScheme.onSurface
        val surface = MaterialTheme.colorScheme.surfaceContainerLow
        val described = history.series.withIndex().joinToString { (index, series) ->
            tr(R.string.x_average_x_maximum_x, names[index], kind.text(series.average), kind.text(series.highest)).trim()
        }
        Canvas(
            Modifier.fillMaxWidth().height(120.dp).testTag("graph")
                .semantics { contentDescription = "${kind.title()}: $described" }
                .pointerInput(history) {
                    fun slot(x: Float) = (x / size.width * History.POINTS).toInt().coerceIn(0, History.POINTS - 1)
                    detectTapGestures { slot(it.x).let { slot -> chosen = if (chosen == slot) null else slot } }
                }
                .pointerInput(history) {
                    detectHorizontalDragGestures { change, _ ->
                        chosen = (change.position.x / size.width * History.POINTS).toInt().coerceIn(0, History.POINTS - 1)
                    }
                },
        ) {
            fun x(index: Int) = size.width * (index + 0.5f) / History.POINTS
            fun y(value: Float) = (size.height * (1 - (value - from) / (to - from))).toFloat().coerceIn(0f, size.height)
            for (line in 0..2) (size.height * line / 2).let { drawLine(grid, Offset(0f, it), Offset(size.width, it), 1.dp.toPx() / 2) }
            history.series.forEachIndexed { index, series ->
                val path = Path()
                series.points.forEachIndexed { slot, value ->
                    if (value == null) return@forEachIndexed
                    // What is not known is a gap in the line.
                    if (series.points.getOrNull(slot - 1) == null) {
                        path.moveTo(x(slot), y(value))
                        if (series.points.getOrNull(slot + 1) == null) drawCircle(colors[index], 1.dp.toPx(), Offset(x(slot), y(value)))
                    } else {
                        path.lineTo(x(slot), y(value))
                    }
                }
                drawPath(path, colors[index], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            chosen?.let { slot ->
                drawLine(ink.copy(alpha = 0.6f), Offset(x(slot), 0f), Offset(x(slot), size.height), 1.dp.toPx())
                history.series.forEachIndexed { index, series ->
                    val value = series.points[slot] ?: return@forEachIndexed
                    drawCircle(surface, 6.dp.toPx(), Offset(x(slot), y(value)))
                    drawCircle(colors[index], 4.dp.toPx(), Offset(x(slot), y(value)))
                }
            }
        }
        Box(Modifier.fillMaxWidth()) {
            Text("${kind.text(from)} · ${time(history.start * 1000, long = false)}", Modifier.align(Alignment.CenterStart), style = small, color = dim)
            Text(if (period == Period.HOUR || period == Period.DAY) time(history.end * 1000, long = false) else tr(R.string.today), Modifier.align(Alignment.CenterEnd), style = small, color = dim)
        }
    }
}
