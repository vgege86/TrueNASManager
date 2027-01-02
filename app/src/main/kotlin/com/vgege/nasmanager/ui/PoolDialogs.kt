package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolLayout
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.groupKind
import com.vgege.nasmanager.core.api.growable
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn

/** While a new pool is being made. */
const val NEW_POOL = "pool:new"

/** What ZFS takes, without the words it keeps for itself. */
private val POOL_NAME = Regex("(?!(mirror|raidz|draid|spare|log)|c[0-9])[A-Za-z][A-Za-z0-9_.-]{0,49}")

private fun PoolLayout.label() = when (this) {
    PoolLayout.STRIPE -> tr(R.string.no_protection)
    PoolLayout.MIRROR -> tr(R.string.mirror)
    else -> name
}

private fun PoolLayout.meaning() = when (this) {
    PoolLayout.STRIPE -> tr(R.string.all_the_space_but_if_one)
    PoolLayout.MIRROR -> tr(R.string.the_same_data_in_every_disk)
    PoolLayout.RAIDZ1 -> tr(R.string.one_disk_may_fail_without)
    PoolLayout.RAIDZ2 -> tr(R.string.two_disks_may_fail_without)
    PoolLayout.RAIDZ3 -> tr(R.string.three_disks_may_fail_without)
}

private fun describe(disk: FreeDisk) = listOfNotNull(disk.name, disk.size?.let(::bytes), disk.model, disk.serial.ifEmpty { null }).joinToString(" · ")

/** What would be lost with them, said of each one. */
@Composable
private fun Losses(disks: List<FreeDisk>) = disks.forEach { disk ->
    if (disk.hasData) {
        val what = disk.exportedPool?.let { tr(R.string.this_disk_belongs_to_the_pool, it) } ?: tr(R.string.this_disk_is_not_empty)
        Text("${disk.name}: $what", color = Status.bad)
    }
    if (disk.sameSerial.isNotEmpty()) Text("${disk.name}: " + tr(R.string.it_has_the_same_serial_number, disk.sameSerial.joinToString()), color = Status.warning)
}

/** @param most how many can be chosen, the last ones staying, or null for any number. */
@Composable
private fun DiskChoice(disks: List<FreeDisk>, chosen: List<FreeDisk>, most: Int? = null, onChosen: (List<FreeDisk>) -> Unit) = Column {
    disks.forEach { disk ->
        Check(describe(disk), disk in chosen) { on -> onChosen(if (on) (chosen + disk).let { if (most == null) it else it.takeLast(most) } else chosen - disk) }
    }
}

/** From no pool to one that works, with the disks that nobody uses. */
@Composable
fun NewPoolScreen(pools: List<String>, actions: DiskActions, onBack: () -> Unit) {
    val free by remember(actions) { actions.free() }.collectAsStateWithLifecycle(Section())
    var name by remember { mutableStateOf("") }
    var layout by remember { mutableStateOf(PoolLayout.MIRROR) }
    var chosen by remember { mutableStateOf(emptyList<FreeDisk>()) }
    var width by remember { mutableStateOf<Int?>(null) }
    var erase by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val widths = layout.widths(chosen.size)
    // Mirrors of two are the usual ones, and the rest are better together.
    val each = width?.takeIf { it in widths } ?: if (layout == PoolLayout.MIRROR) widths.firstOrNull() else widths.lastOrNull()
    val groups = if (each == null) emptyList() else layout.groups(chosen, each)
    val taken = pools.any { it.equals(name, ignoreCase = true) }
    val wellNamed = POOL_NAME.matches(name)
    Column(Modifier.fillMaxSize()) {
        Header(tr(R.string.create_a_pool), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).readable().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            SectionContent(free) { disks ->
                if (disks.isEmpty()) {
                    Text(tr(R.string.there_are_no_free_disks_connect), color = Status.warning)
                    return@SectionContent
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field(
                        tr(R.string.name), name, wellNamed && !taken,
                        if (taken) tr(R.string.there_is_already_one_with_that) else tr(R.string.letters_and_numbers_without_spaces),
                    ) { name = it }
                    Text(tr(R.string.free_disks), style = MaterialTheme.typography.titleMedium)
                    DiskChoice(disks, chosen) {
                        chosen = it
                        erase = false
                    }
                    Text(tr(R.string.protection), style = MaterialTheme.typography.titleMedium)
                    Chips(PoolLayout.entries, layout, { it.label() }) { layout = it }
                    Text(layout.meaning(), color = if (layout == PoolLayout.STRIPE) Status.warning else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (widths.size > 1 && each != null) {
                        Text(tr(R.string.disks_in_each_group))
                        Chips(widths, each, { trn(R.plurals.groups_of, chosen.size / it, chosen.size / it, it) }) { width = it }
                    }
                    if (groups.isEmpty()) {
                        Text(
                            if (chosen.size < layout.least) trn(R.plurals.choose_at_least, layout.least, layout.least) else tr(R.string.they_cant_be_shared_out_evenly),
                            color = Status.warning,
                        )
                    } else {
                        Panel {
                            Labelled(tr(R.string.space_for_your_data), "≈ " + bytes(groups.sumOf { group -> layout.usable(group.map { it.size ?: 0 }) }))
                            Labelled(tr(R.string.disks_that_may_fail), failures(layout, each ?: 0, groups.size), if (layout == PoolLayout.STRIPE) Status.bad else MaterialTheme.colorScheme.onSurface)
                            if (layout != PoolLayout.STRIPE && groups.any { group -> group.map { it.size }.distinct().size > 1 }) {
                                Text(tr(R.string.of_the_larger_disks_only_what), style = MaterialTheme.typography.bodySmall, color = Status.warning)
                            }
                        }
                    }
                    Losses(chosen)
                    if (chosen.any { it.hasData }) Check(tr(R.string.erase_everything_on_them), erase) { erase = it }
                    Button({ confirming = true }, enabled = wellNamed && !taken && groups.isNotEmpty() && (erase || chosen.none { it.hasData })) { Text(tr(R.string.create_the_pool)) }
                }
            }
        }
    }
    if (confirming) {
        Confirm(
            tr(R.string.create_x, name),
            tr(R.string.everything_on_these_disks_will_be, chosen.joinToString("\n") { "• " + describe(it) }),
            tr(R.string.erase_and_create), dangerous = true, onDismiss = { confirming = false },
        ) {
            actions.create(name, layout, groups)
            onBack()
        }
    }
}

private fun failures(layout: PoolLayout, width: Int, groups: Int): String {
    val spare = layout.spare(width)
    return if (spare == 0) tr(R.string.none_if_one_fails_you_lose) else if (groups == 1) "$spare" else tr(R.string.x_in_each_group, spare)
}

private enum class Growth { GROUP, DISK, ROOM }

/** The ways a pool has to hold more. */
@Composable
fun GrowPoolDialog(pool: Pool, actions: DiskActions, onDismiss: () -> Unit) {
    val free by remember(actions) { actions.free() }.collectAsStateWithLifecycle(Section())
    val kind = pool.groupKind
    val growable = pool.growable
    val ways = listOfNotNull(Growth.GROUP.takeIf { kind != null }, Growth.DISK.takeIf { growable.isNotEmpty() }, Growth.ROOM)
    var way by remember { mutableStateOf(ways.first()) }
    var group by remember { mutableStateOf(growable.firstOrNull()) }
    var chosen by remember { mutableStateOf(emptyList<FreeDisk>()) }
    var erase by remember { mutableStateOf(false) }
    val needed = if (way == Growth.DISK) 1 else if (way == Growth.GROUP) kind?.width ?: 1 else 0
    val valid = way == Growth.ROOM || chosen.size == needed && erase && (way != Growth.DISK || group != null)
    FormDialog(tr(R.string.expand_x, pool.name), tr(R.string.expand), valid, onDismiss, {
        when (way) {
            Growth.GROUP -> kind?.let { actions.addGroup(pool, it.layout, chosen) }
            Growth.DISK -> group?.let { actions.attach(pool, it, chosen.single()) }
            Growth.ROOM -> actions.expand(pool)
        }
    }) {
        Chips(ways, way, {
            when (it) {
                Growth.GROUP -> if (kind?.width == 1) tr(R.string.add_a_disk) else tr(R.string.add_a_group)
                Growth.DISK -> if (kind?.width == 1) tr(R.string.turn_it_into_a_mirror) else tr(R.string.one_more_disk_in_a_group)
                Growth.ROOM -> tr(R.string.use_larger_disks)
            }
        }) {
            way = it
            chosen = emptyList()
            erase = false
        }
        Text(
            when (way) {
                Growth.GROUP -> if (kind?.width == 1) tr(R.string.the_pool_will_have_the_space) else trn(R.plurals.another_group_like_those, needed, needed, kind?.layout?.label().orEmpty())
                Growth.DISK -> growthOf(group)
                Growth.ROOM -> tr(R.string.if_you_have_replaced_every_disk)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (way == Growth.ROOM) return@FormDialog
        if (way == Growth.DISK && growable.size > 1) Choice(tr(R.string.group), group, growable, { it.groupName() }) { group = it }
        SectionContent(free) { disks ->
            if (disks.size < needed) {
                Text(if (disks.isEmpty()) tr(R.string.there_are_no_free_disks_connect) else trn(R.plurals.there_are_not_enough_free_disks, needed, needed), color = Status.warning)
            } else {
                DiskChoice(disks, chosen, needed) {
                    chosen = it
                    erase = false
                }
            }
        }
        if (chosen.isNotEmpty()) {
            Losses(chosen)
            Text(tr(R.string.it_cant_be_undone_disks_added), color = Status.warning)
            Check(tr(R.string.erase_everything_on_them), erase) { erase = it }
        }
    }
}

private fun Vdev.groupName() = if (type == "DISK") disk ?: name else name + " (" + children.mapNotNull { it.disk }.joinToString() + ")"

private fun growthOf(group: Vdev?) = when (group?.type) {
    "DISK" -> tr(R.string.the_new_disk_will_have_a)
    "MIRROR" -> tr(R.string.one_more_copy_so_that_one)
    else -> tr(R.string.the_group_will_have_the_space)
}
