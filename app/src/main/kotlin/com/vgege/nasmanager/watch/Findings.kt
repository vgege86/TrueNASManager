package com.vgege.nasmanager.watch

import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.data.Forecast
import com.vgege.nasmanager.data.SmartGrowth
import com.vgege.nasmanager.data.SmartStore
import com.vgege.nasmanager.data.UsageStore
import com.vgege.nasmanager.data.forecast
import com.vgege.nasmanager.data.growth
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.Opening
import com.vgege.nasmanager.ui.temperature
import com.vgege.nasmanager.widget.WidgetData

/** What the app itself finds wrong, which TrueNAS gives no alert of. Goes before what it is about, in place of the id of an alert. */
enum class Finding(val prefix: String, val opens: Opening) {
    Hot("disk:", Opening.Storage), Full("full:", Opening.Storage), Smart("smart:", Opening.Storage), Backup("backup:", Opening.Backups);

    companion object {
        fun of(id: String) = entries.find { id.startsWith(it.prefix) }
    }
}

/** From which a disk is warm, and from which too hot. Flash runs hotter than spinning disks without that being a problem. */
fun limits(type: String?) = if (type == "HDD") 45 to 55 else 65 to 75

/** @param last what was found before. Once too hot, it has to cool down a bit for it to be over. */
fun hotDisks(disks: List<DiskStatus>, last: Set<String>): Map<String, String> = disks.mapNotNull { (disk, celsius) ->
    val id = Finding.Hot.prefix + disk.name
    val limit = limits(disk.type).second - if (id in last) 3 else 0
    if (celsius == null || celsius < limit) null else id to tr(R.string.the_disk_x_is_too_hot, disk.name, temperature(celsius))
}.toMap()

fun overdueBackups(tasks: List<BackupTask>, now: Long): Map<String, String> = tasks.mapNotNull { task ->
    val days = task.overdue(now) ?: return@mapNotNull null
    "${Finding.Backup.prefix}${task.kind} ${task.id}" to trn(R.plurals.the_backup_x_has_not_run, days.toInt(), task.name, days)
}.toMap()

private fun fillingPools(data: WidgetData, server: String, usage: UsageStore): Map<String, String> {
    val known = usage.of(server)
    return data.pools.mapNotNull { pool ->
        val id = Finding.Full.prefix + pool.name
        val free = pool.free ?: return@mapNotNull null
        val full = forecast(known[pool.name].orEmpty(), free, UsageStore.today()) as? Forecast.Full ?: return@mapNotNull null
        if (full.days > if (id in data.warnings) 40 else 30) return@mapNotNull null
        val days = full.days.coerceAtLeast(1)
        id to trn(R.plurals.x_will_be_full_in, days.toInt(), pool.name, days)
    }.toMap()
}

private fun failingDisks(data: WidgetData, server: String, smart: SmartStore): Map<String, String> {
    val known = smart.of(server)
    return data.disks.mapNotNull { (name, serial) ->
        val days = known[serial].orEmpty()
        if (days.maxByOrNull { it.day }?.testFailed == true) return@mapNotNull Finding.Smart.prefix + name to tr(R.string.the_disk_x_failed_its_test, name)
        val worse = growth(days)?.takeIf { it.worse } ?: return@mapNotNull null
        Finding.Smart.prefix + name to tr(R.string.the_disk_x_is_getting_worse, name, describe(worse))
    }.toMap()
}

fun describe(growth: SmartGrowth): String = listOfNotNull(
    (growth.reallocated to R.string.damaged_sectors_replaced).takeIf { it.first > 0 },
    (growth.pending to R.string.sectors_it_cant_read).takeIf { it.first > 0 },
    (growth.unreadable to R.string.errors_without_solution).takeIf { it.first > 0 },
    (growth.cableErrors to R.string.cable_errors).takeIf { it.first > 0 },
).joinToString { (more, what) -> tr(what).replaceFirstChar { it.lowercase() } + " +$more" }

/** With what is known thanks to what the app has written down. Does nothing if it did not answer. */
fun WidgetData.withHistory(server: String, usage: UsageStore, smart: SmartStore): WidgetData {
    if (failure != null) return this
    val rest = warnings.filterKeys { Finding.of(it) != Finding.Full && Finding.of(it) != Finding.Smart }
    return copy(warnings = rest + fillingPools(this, server, usage) + failingDisks(this, server, smart))
}
