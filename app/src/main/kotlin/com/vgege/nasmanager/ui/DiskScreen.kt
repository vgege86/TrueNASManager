package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.core.ssh.SmartReport
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.SmartGrowth
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.watch.describe
import com.vgege.nasmanager.watch.limits
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun heat(celsius: Double, type: String?): Color {
    val (warm, hot) = limits(type)
    return if (celsius >= hot) Status.bad else if (celsius >= warm) Status.warning else Status.good
}

/** What a disk is and how it is doing. */
@Composable
fun DiskScreen(status: DiskStatus, actions: DiskActions, onBack: () -> Unit) {
    val disk = status.disk
    Column(Modifier.fillMaxSize()) {
        Header(disk.name, onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).readable().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Panel {
                disk.model?.let { Labelled(tr(R.string.model), it) }
                Labelled(tr(R.string.serial_number), disk.serial.ifEmpty { "—" })
                disk.size?.let { Labelled(tr(R.string.size), bytes(it)) }
                disk.type?.let { Labelled(tr(R.string.type), it + disk.rotationrate?.takeIf { rate -> rate > 0 }?.let { rate -> " · $rate rpm" }.orEmpty()) }
                Labelled(tr(R.string.pool), disk.pool ?: tr(R.string.no_pool_uses_it))
            }
            Panel(title = tr(R.string.temperature)) {
                Labelled(tr(R.string.now), status.temperature?.let(::temperature) ?: "—", status.temperature?.let { heat(it, disk.type) } ?: Color.Unspecified)
                val week by remember(actions, disk.name) { actions.temperatures(disk) }.collectAsStateWithLifecycle(Section())
                // Without it, what there is now is enough.
                week.value?.let { range ->
                    range.avg?.let { Labelled(tr(R.string.average_of_the_week), temperature(it)) }
                    range.max?.let { Labelled(tr(R.string.highest_of_the_week), temperature(it), heat(it, disk.type)) }
                }
            }
            Panel(title = tr(R.string.health)) {
                if (!actions.sshReady) {
                    Text(tr(R.string.truenas_only_tells_it_through_ssh))
                    Button(actions::configureSsh) { Text(tr(R.string.set_up_ssh)) }
                } else {
                    var round by remember { mutableStateOf(0) }
                    var report by remember { mutableStateOf(Section<SmartReport>()) }
                    LaunchedEffect(round) {
                        // What there was stays until there is something newer.
                        actions.smart(disk).collect { if (it.value != null || it.error != null || report.value == null) report = it }
                        if (report.value?.testing != null) {
                            delay(30_000)
                            round++
                        }
                    }
                    SectionContent(report) { Health(it, remember(it) { actions.growth(disk) }) }
                    if (report.error != null) OutlinedButton({ report = Section(); round++ }) { Text(tr(R.string.try_again)) }
                    report.value?.let { SelfTests(it, disk, actions) { round++ } }
                }
            }
        }
    }
}

/** It tells how far the one under way is, or lets one be started. */
@Composable
private fun SelfTests(report: SmartReport, disk: Disk, actions: DiskActions, onChange: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun tell(test: SelfTest, minutes: Long? = null) {
        busy = true
        problem = null
        scope.launch {
            try {
                problem = actions.test(disk, test, minutes)
                onChange()
            } finally {
                busy = false
            }
        }
    }
    val testing = report.testing
    if (testing != null) {
        Text(tr(R.string.checking_itself_x, testing), style = MaterialTheme.typography.titleSmall)
        Progress(testing / 100f)
        Hint(tr(R.string.it_goes_on_even_if_you_leave))
        if (actions.mayTest) OutlinedButton({ tell(SelfTest.STOP) }, enabled = !busy) { Text(tr(R.string.stop_the_test)) }
    } else if (actions.mayTest) {
        Hint(tr(R.string.self_test_hint))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun label(name: Int, minutes: Long?) = tr(name) + minutes?.let { " · " + length(it) }.orEmpty()
            OutlinedButton({ tell(SelfTest.SHORT, report.shortTest) }, enabled = !busy) { Text(label(R.string.short_test, report.shortTest)) }
            OutlinedButton({ tell(SelfTest.LONG, report.longTest) }, enabled = !busy) { Text(label(R.string.long_test, report.longTest)) }
        }
    }
    problem?.let { Text(it, color = Status.bad) }
}

private fun length(minutes: Long) = if (minutes < 90) "$minutes min" else ((minutes + 30) / 60).let { trn(R.plurals.hours, it.toInt(), it) }

private fun span(hours: Long) =
    if (hours >= 48) trn(R.plurals.days, (hours / 24).toInt(), "%,d".format(Texts.locale, hours / 24)) else trn(R.plurals.hours, hours.toInt(), hours)

private const val DAY = 86_400_000L

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Health(report: SmartReport, growth: SmartGrowth?) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val (color, text) = when (report.verdict) {
        SmartReport.Verdict.GOOD -> Status.good to tr(R.string.the_disk_is_fine)
        SmartReport.Verdict.WATCH -> Status.warning to tr(R.string.it_works_but_it_shows_signs)
        SmartReport.Verdict.BAD -> Status.bad to tr(R.string.the_disk_says_it_is_about)
    }
    Text(text, color = color, style = MaterialTheme.typography.titleSmall)
    when {
        growth == null -> Hint(tr(R.string.from_now_on_the_app_writes))
        growth.worse -> Text(tr(R.string.since_x_it_has_got_worse, day(growth.since * DAY), describe(growth)), color = Status.bad, style = MaterialTheme.typography.bodyMedium)
        else -> Hint(tr(R.string.no_worse_since_x, day(growth.since * DAY)))
    }
    @Composable
    fun count(label: Int, value: Long?) {
        if (value != null) Labelled(tr(label), "%,d".format(Texts.locale, value), if (value > 0) Status.warning else MaterialTheme.colorScheme.onSurface)
    }
    report.hours?.let { Labelled(tr(R.string.time_on), span(it)) }
    report.starts?.let { Labelled(tr(R.string.times_turned_on), "%,d".format(Texts.locale, it)) }
    report.wear?.let { Labelled(tr(R.string.life_used), "$it %", if (it >= 90) Status.warning else MaterialTheme.colorScheme.onSurface) }
    report.written?.let { Labelled(tr(R.string.written_in_all), bytes(it)) }
    count(R.string.damaged_sectors_replaced, report.reallocated)
    count(R.string.sectors_it_cant_read, report.pending)
    count(R.string.errors_without_solution, report.unreadable)
    count(R.string.cable_errors, report.cableErrors)
    report.lastTest?.let { Labelled(tr(R.string.last_self_test), (if (it) tr(R.string.passed) else tr(R.string.failed)) + report.lastTestAge?.let { age -> " · " + tr(R.string.x_of_use_ago, span(age)) }.orEmpty(), if (it) MaterialTheme.colorScheme.onSurface else Status.bad) }
    if ((report.cableErrors ?: 0) > 0) Hint(tr(R.string.cable_errors_are_usually_old))
}
