package com.vgege.nasmanager.watch

import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Usage
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.bytes
import com.vgege.nasmanager.widget.WidgetData
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

private const val MORNING = 9

/** The Monday the last summary due is of, in days. */
fun dueWeek(now: LocalDateTime): Long =
    now.minusHours(MORNING.toLong()).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay()

/**
 * How a NAS is doing, a line for each thing.
 *
 * @param usage what each pool had used each day, by its name.
 */
fun weekly(data: WidgetData, usage: Map<String, List<Usage>>, today: Long): String = buildList {
    data.pools.forEach { pool ->
        val before = usage[pool.name].orEmpty().lastOrNull { it.day in today - 10..today - 7 }?.used
        val change = before?.let { pool.usedBytes?.minus(it) }
        add(
            listOfNotNull(
                pool.name + ": " + listOfNotNull(
                    if (pool.healthy) null else tr(R.string.it_needs_you_to_look),
                    pool.used?.let { tr(R.string.x_used_percent, (it * 100).toInt()) },
                ).joinToString(),
                pool.free?.let { tr(R.string.x_free, bytes(it)) },
                change?.let { if (it < 0) tr(R.string.x_less_in_a_week, bytes(-it)) else tr(R.string.x_more_in_a_week, bytes(it)) },
            ).joinToString(" · "),
        )
    }
    fun names(vararg kinds: Finding) = data.warnings.keys.count { Finding.of(it) in kinds }
    if ((data.backups ?: 0) > 0) {
        val late = names(Finding.Backup)
        add(if (late == 0) tr(R.string.backups_up_to_date) else trn(R.plurals.backups_late, late, late))
    }
    if (data.disks.isNotEmpty()) {
        val bad = data.disks.filter { Finding.Hot.prefix + it.name in data.warnings || Finding.Smart.prefix + it.name in data.warnings }
        add(if (bad.isEmpty()) tr(R.string.disks_without_problems) else tr(R.string.disks_to_look_at_x, bad.joinToString { it.name }))
    }
    data.apps?.takeIf { it.isNotEmpty() }?.let { apps ->
        val outdated = apps.filter { it.outdated }.map { it.name }.sorted()
        add(if (outdated.isEmpty()) tr(R.string.apps_up_to_date) else tr(R.string.apps_to_update_x, outdated.joinToString()))
    }
    if (data.alerts.isNotEmpty()) add(trn(R.plurals.pending_alerts, data.alerts.size, data.alerts.size))
}.joinToString("\n")
