package com.vgege.nasmanager.ui

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.PeriodicTest
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolLayout
import com.vgege.nasmanager.core.api.TemperatureRange
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.core.ssh.SmartReport
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.SmartGrowth
import com.vgege.nasmanager.tr
import kotlinx.coroutines.flow.Flow

interface DiskActions {
    /** Those that could take the place of another. */
    fun free(): Flow<Section<List<FreeDisk>>>
    fun replace(pool: Pool, old: Vdev, new: FreeDisk)
    fun offline(pool: Pool, disk: Vdev)
    fun online(pool: Pool, disk: Vdev)

    /** A new pool, with its disks already shared out in [groups]. */
    fun create(name: String, layout: PoolLayout, groups: List<List<FreeDisk>>)
    fun addGroup(pool: Pool, layout: PoolLayout, disks: List<FreeDisk>)
    fun attach(pool: Pool, group: Vdev, disk: FreeDisk)
    fun expand(pool: Pool)

    /** Of the last week. */
    fun temperatures(disk: Disk): Flow<Section<TemperatureRange>>

    /** TrueNAS does not tell the health of the disks, which takes SSH. */
    val sshReady: Boolean
    fun configureSsh()
    fun smart(disk: Disk): Flow<Section<SmartReport>>

    /** Whether it may be told to check itself. */
    val mayTest: Boolean

    /**
     * Gives why it could not be, or null if all went well.
     *
     * @param minutes how long it takes, if the disk says.
     */
    suspend fun test(disk: Disk, test: SelfTest, minutes: Long?): String?

    /** What all the disks do from time to time: nothing, or one of them. Null if that is not for the app to say. */
    val periodic: Flow<Section<List<PeriodicTest>?>>
    fun setPeriodic(test: PeriodicTest?)

    /** How it has changed, or null if it is the first time. */
    fun growth(disk: Disk): SmartGrowth?
}

const val PERIODIC_TEST = "disks:test"

fun poolKey(pool: Pool) = "pool:${pool.id}"

/** Something to do with a disk of a pool. */
enum class DiskStep(@StringRes private val title: Int) {
    Replace(R.string.replace_with_another_disk), Offline(R.string.take_out_of_the_pool), Online(R.string.bring_back_online);

    val label get() = tr(title)
}

/** @param parent the group it is in, or null when it is on its own. */
fun diskSteps(disk: Vdev, parent: Vdev?): List<DiskStep> = when {
    disk.type != "DISK" || disk.guid.isEmpty() -> emptyList()
    // It is being replaced already, or a spare took its place.
    parent?.type in listOf("REPLACING", "SPARE") -> emptyList()
    disk.status == "OFFLINE" -> listOf(DiskStep.Online, DiskStep.Replace)
    // Only if the others know what it has.
    parent != null && disk.status in listOf("ONLINE", "DEGRADED", "FAULTED") && parent.children.any { it !== disk && it.status == "ONLINE" } ->
        listOf(DiskStep.Replace, DiskStep.Offline)
    else -> listOf(DiskStep.Replace)
}

/** As printed on its label, which is how to tell it from the others with the NAS open. */
private fun identity(disk: Vdev, serial: String?) =
    listOfNotNull(disk.disk ?: tr(R.string.the_missing_disk), (serial ?: disk.missing?.serial)?.ifEmpty { null }?.let { tr(R.string.serial_number_x, it) }).joinToString(", ")

@Composable
fun DiskStepDialog(step: DiskStep, pool: Pool, disk: Vdev, serial: String?, oldSize: Long?, actions: DiskActions, onDismiss: () -> Unit) {
    val which = identity(disk, serial)
    when (step) {
        DiskStep.Offline -> Confirm(
            tr(R.string.take_out_of_the_pool),
            tr(R.string.x_will_stop_using_x_your, pool.name, which),
            tr(R.string.take_out), dangerous = true, onDismiss = onDismiss, onConfirm = { actions.offline(pool, disk) },
        )
        DiskStep.Online -> Confirm(
            tr(R.string.bring_back_online), tr(R.string.x_will_use_x_again_and, pool.name, which), tr(R.string.bring_online),
            onDismiss = onDismiss, onConfirm = { actions.online(pool, disk) },
        )
        DiskStep.Replace -> ReplaceDialog(pool, disk, which, oldSize ?: disk.missing?.size, actions, onDismiss)
    }
}

@Composable
private fun ReplaceDialog(pool: Pool, old: Vdev, which: String, oldSize: Long?, actions: DiskActions, onDismiss: () -> Unit) {
    val free by remember(actions) { actions.free() }.collectAsStateWithLifecycle(Section())
    var chosen by remember { mutableStateOf<FreeDisk?>(null) }
    var erase by remember { mutableStateOf(false) }
    val new = chosen
    FormDialog(tr(R.string.replace_a_disk), tr(R.string.replace), new != null && (!new.hasData || erase), onDismiss, { new?.let { actions.replace(pool, old, it) } }) {
        Text(tr(R.string.in_x_x_goes_out_and, pool.name, which))
        SectionContent(free) { disks ->
            if (disks.isEmpty()) {
                Text(tr(R.string.there_are_no_free_disks_connect), color = Status.warning)
            } else {
                Choice(tr(R.string.new_disk), new, disks, { listOfNotNull(it.name, it.size?.let(::bytes), it.serial.ifEmpty { null }).joinToString(" · ") }) {
                    chosen = it
                    erase = false
                }
            }
        }
        if (new != null) {
            new.model?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (oldSize != null && new.size != null && new.size!! < oldSize) {
                Text(tr(R.string.it_is_smaller_than_the_one), color = Status.warning)
            }
            if (new.sameSerial.isNotEmpty()) {
                Text(tr(R.string.it_has_the_same_serial_number, new.sameSerial.joinToString()), color = Status.warning)
            }
            if (new.hasData) {
                val what = new.exportedPool?.let { tr(R.string.this_disk_belongs_to_the_pool, it) } ?: tr(R.string.this_disk_is_not_empty)
                Text(what, color = Status.bad)
                Check(tr(R.string.erase_everything_on_it), erase) { erase = it }
            }
            Text(tr(R.string.copying_the_data_to_the_new), style = MaterialTheme.typography.bodySmall)
        }
    }
}
