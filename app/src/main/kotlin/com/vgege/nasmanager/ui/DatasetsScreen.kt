package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.Dependents
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import kotlinx.coroutines.flow.Flow

interface DatasetActions {
    fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?)

    /** With only what changes, and a quota of 0 for none. */
    fun update(dataset: Dataset, quota: Long?, compression: String?)
    fun delete(dataset: Dataset)
    fun permissions(dataset: Dataset)
    fun dependents(dataset: Dataset): Flow<Section<List<Dependents>>>
}

fun datasetKey(id: String) = "dataset:$id"

private const val INHERIT = "INHERIT"
private const val GIB = 1_073_741_824L

private fun compressionName(value: String) = when (value) {
    INHERIT -> tr(R.string.that_of_the_dataset_it_is)
    "LZ4" -> tr(R.string.lz4_the_usual_one)
    "ZSTD" -> tr(R.string.zstd_takes_less_space_and_is)
    "OFF" -> tr(R.string.no_compression)
    else -> value
}

private fun DatasetPurpose.label() = when (this) {
    DatasetPurpose.GENERIC -> tr(R.string.general)
    DatasetPurpose.SMB -> tr(R.string.sharing_over_smb_windows)
    DatasetPurpose.NFS -> tr(R.string.sharing_over_nfs)
    DatasetPurpose.APPS -> tr(R.string.app_data)
}

/** In gibibytes as typed, with either decimal sign. Null when it is not a size TrueNAS takes. */
internal fun quotaBytes(text: String): Long? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 1 && it < 1e9 }?.let { (it * GIB).toLong() }

internal fun quotaText(bytes: Long?): String =
    if (bytes == null) "" else DecimalFormat("0.###", DecimalFormatSymbols(Texts.locale)).format(bytes.toDouble() / GIB)

@Composable
fun DatasetsScreen(datasets: Section<List<Dataset>>, busy: Set<String>, readOnly: Boolean, actions: DatasetActions) {
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Dataset?>(null) }
    var deleting by remember { mutableStateOf<Dataset?>(null) }
    val list = datasets.value.orEmpty()
    Column(Modifier.fillMaxSize()) {
        if (!readOnly && list.isNotEmpty()) ListBar(tr(R.string.create_a_dataset), { creating = true }) {}
        ItemList(datasets, tr(R.string.there_are_no_datasets), key = { it.id }) { dataset ->
            val working = datasetKey(dataset.id) in busy
            ItemCard(
                title = dataset.id,
                state = dataset.used?.let(::bytes) ?: "—",
                color = MaterialTheme.colorScheme.primary,
                detail = listOfNotNull(
                    if (dataset.isVolume) tr(R.string.volume_the_disk_of_a_machine) else null,
                    dataset.available?.takeIf { !dataset.isVolume }?.let { tr(R.string.x_free, bytes(it)) },
                    dataset.compression?.let { if (it == "OFF") tr(R.string.not_compressed) else tr(R.string.x_compression, it) },
                ).joinToString(" · "),
                busy = working,
                buttons = { if (!readOnly && !working) OutlinedButton({ editing = dataset }) { Text(tr(R.string.adjust)) } },
                menu = buildList {
                    if (dataset.path?.let(::hasPermissions) == true) add(MenuItem(tr(R.string.permissions)) { actions.permissions(dataset) })
                    if (!readOnly && !working && !dataset.isRoot) add(MenuItem(tr(R.string.delete), dangerous = true) { deleting = dataset })
                },
            ) {
                val quota = dataset.quota
                val used = dataset.used
                if (quota != null && used != null) {
                    Usage((used.toDouble() / quota).toFloat())
                    Text(tr(R.string.x_of_a_quota_of_x, bytes(used), bytes(quota)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (creating) NewDatasetDialog(list, { creating = false }, actions)
    editing?.let { EditDatasetDialog(it, { editing = null }, actions) }
    deleting?.let { DeleteDatasetDialog(it, list, { deleting = null }, actions) }
}

@Composable
private fun NewDatasetDialog(datasets: List<Dataset>, onDismiss: () -> Unit, actions: DatasetActions) {
    val parents = datasets.filter { !it.isVolume }
    var parent by remember { mutableStateOf(parents.firstOrNull()) }
    var name by remember { mutableStateOf("") }
    var purpose by remember { mutableStateOf(DatasetPurpose.GENERIC) }
    var quota by remember { mutableStateOf("") }
    var compression by remember { mutableStateOf(INHERIT) }
    val wellNamed = DATASET.matches(name)
    val taken = datasets.any { it.id == "${parent?.id}/$name" }
    val validQuota = quota.isBlank() || quotaBytes(quota) != null
    FormDialog(
        tr(R.string.create_a_dataset), tr(R.string.create), parent != null && wellNamed && !taken && validQuota, onDismiss,
        onConfirm = {
            parent?.let { actions.create("${it.id}/$name", purpose, quotaBytes(quota), compression.takeIf { value -> value != INHERIT }) }
        },
    ) {
        Choice(tr(R.string.inside), parent, parents, { it.id }) { parent = it }
        Field(
            tr(R.string.name), name, wellNamed && !taken,
            hint = when {
                taken -> tr(R.string.it_already_exists)
                !wellNamed && name.isNotEmpty() -> tr(R.string.unaccented_letters_numbers_spaces_and)
                else -> null
            },
        ) { name = it }
        Choice(tr(R.string.used_for), purpose, DatasetPurpose.entries, { it.label() }) { purpose = it }
        QuotaField(quota, validQuota) { quota = it }
        Choice(tr(R.string.compression), compression, listOf(INHERIT, "LZ4", "ZSTD", "OFF"), ::compressionName) { compression = it }
    }
}

@Composable
private fun QuotaField(value: String, valid: Boolean, onChange: (String) -> Unit) =
    Field(tr(R.string.quota_in_gib), value, valid, tr(R.string.the_most_it_can_take_up), onChange = onChange)

@Composable
private fun EditDatasetDialog(dataset: Dataset, onDismiss: () -> Unit, actions: DatasetActions) {
    val quotaBefore = quotaText(dataset.quota)
    // At the top there is nothing to have it from.
    val compressionBefore = if (dataset.compressionInherited && !dataset.isRoot) INHERIT else dataset.compression
    var quota by remember { mutableStateOf(quotaBefore) }
    var compression by remember { mutableStateOf(compressionBefore) }
    val validQuota = quota.isBlank() || quota == quotaBefore || quotaBytes(quota) != null
    val changed = quota.trim() != quotaBefore || compression != compressionBefore
    FormDialog(
        tr(R.string.adjust_x, dataset.name), tr(R.string.save), changed && validQuota, onDismiss,
        onConfirm = {
            actions.update(
                dataset,
                quota = if (quota.trim() == quotaBefore) null else quotaBytes(quota) ?: 0,
                compression = compression.takeIf { it != compressionBefore },
            )
        },
    ) {
        if (!dataset.isVolume) QuotaField(quota, validQuota) { quota = it }
        val options = listOfNotNull(INHERIT.takeIf { !dataset.isRoot }, "LZ4", "ZSTD", "OFF")
        Choice(tr(R.string.compression), compression, (options + listOfNotNull(compressionBefore)).distinct(), ::compressionName) { compression = it }
        Text(tr(R.string.the_new_compression_only_applies_to), style = MaterialTheme.typography.bodySmall)
    }
}

/** What this loses cannot be got back, so it takes writing the name. */
@Composable
private fun DeleteDatasetDialog(dataset: Dataset, datasets: List<Dataset>, onDismiss: () -> Unit, actions: DatasetActions) {
    var typed by remember { mutableStateOf("") }
    val dependents by remember(dataset.id) { actions.dependents(dataset) }.collectAsStateWithLifecycle(Section())
    val inside = datasets.filter { it.id.startsWith("${dataset.id}/") }
    val asked = dependents.value != null || dependents.error != null
    FormDialog(tr(R.string.delete_x_borrar_x, dataset.id), tr(R.string.delete_forever), asked && typed.trim() == dataset.name, onDismiss, { actions.delete(dataset) }) {
        Text(dataset.used?.let { tr(R.string.its_x_of_data_and_all, bytes(it)) } ?: tr(R.string.its_data_and_all_its_snapshots), color = Status.bad)
        if (inside.isNotEmpty()) Text(tr(R.string.also_the_datasets_inside_it) + inside.joinToString("\n") { "• ${it.id}" })
        val list = dependents.value
        when {
            !asked -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            list == null -> Text(tr(R.string.what_is_using_it_could_not, dependents.error), color = Status.warning)
            list.isNotEmpty() -> Text(
                tr(R.string.it_is_being_used_by_the) +
                    list.joinToString("\n") { "• ${it.type}: ${it.names.joinToString()}" },
                color = Status.warning,
            )
        }
        Field(tr(R.string.type_x_to_confirm, dataset.name), typed) { typed = it }
    }
}

private val DATASET = Regex("[A-Za-z0-9_.-]([A-Za-z0-9_. -]*[A-Za-z0-9_.-])?")
