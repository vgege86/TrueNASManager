package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.Dependents
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import kotlinx.coroutines.flow.Flow

interface DatasetActions {
    fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?)

    /** With only what changes, and a quota of 0 for none. */
    fun update(dataset: Dataset, quota: Long?, compression: String?)
    fun delete(dataset: Dataset)

    /** @param secret its password, or its key if it has no password. */
    fun unlock(dataset: Dataset, secret: String)
    fun lock(dataset: Dataset, force: Boolean)
    fun permissions(dataset: Dataset)
    fun files(dataset: Dataset)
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

/**
 * By levels, as folders, or all in a tree, as each one prefers.
 *
 * @param at the one being looked at, or null for the list of pools.
 */
@Composable
fun DatasetsScreen(
    datasets: Section<List<Dataset>>,
    busy: Set<String>,
    readOnly: Boolean,
    asTree: Boolean,
    onAsTree: (Boolean) -> Unit,
    at: String?,
    onAt: (String?) -> Unit,
    actions: DatasetActions,
) {
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Dataset?>(null) }
    var deleting by remember { mutableStateOf<Dataset?>(null) }
    var unlocking by remember { mutableStateOf<Dataset?>(null) }
    var locking by remember { mutableStateOf<Dataset?>(null) }
    val list = datasets.value.orEmpty()
    if (list.isEmpty()) {
        ItemList(datasets, tr(R.string.there_are_no_datasets), key = { it.id }) {}
        return
    }
    val tree = remember(list) { DatasetTree(list) }
    // What was being looked at may have just been deleted.
    val current = remember(tree, at) { tree.nearest(at) }
    val panel: @Composable (Dataset, Modifier) -> Unit = { dataset, modifier ->
        DatasetPanel(dataset, datasetKey(dataset.id) in busy, readOnly, { editing = it }, { deleting = it }, { unlocking = it }, { locking = it }, actions, modifier)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (!asTree) Trail(current, onAt) else if (!readOnly) TextButton({ creating = true }) { Text(tr(R.string.create_a_dataset)) }
            }
            TextButton({ onAsTree(!asTree) }) {
                Icon(painterResource(if (asTree) R.drawable.ic_folder else R.drawable.ic_list), null, Modifier.size(18.dp))
                Text(tr(if (asTree) R.string.by_levels else R.string.as_a_tree), Modifier.padding(start = 8.dp))
            }
        }
        if (asTree) Branches(tree, current, onAt, panel) else Level(tree, current, onAt, panel, if (readOnly) null else ({ creating = true }))
    }
    if (creating) NewDatasetDialog(list, current, { creating = false }, actions)
    editing?.let { EditDatasetDialog(it, { editing = null }, actions) }
    unlocking?.let { UnlockDialog(it, { unlocking = null }, actions) }
    locking?.let { LockDialog(it, { locking = null }, actions) }
    deleting?.let { DeleteDatasetDialog(it, list, { deleting = null }, actions) }
}

private fun parentId(id: String) = id.substringBeforeLast('/', "").ifEmpty { null }

/** What each one has inside, with what takes up the most first. */
private class DatasetTree(list: List<Dataset>) {
    private val byId = list.associateBy { it.id }
    private val inside = list.sortedByDescending { it.used ?: 0 }.groupBy { dataset -> parentId(dataset.id)?.takeIf { it in byId } }

    val pools get() = inside(null)
    fun inside(id: String?) = inside[id].orEmpty()

    /** That one, or else the closest to it of those it was in. */
    fun nearest(id: String?) = generateSequence(id, ::parentId).firstNotNullOfOrNull { byId[it] }

    /** With how deep each one is, leaving out what is in those not [open]. */
    fun visible(open: Set<String>): List<Pair<Dataset, Int>> {
        fun from(id: String?, depth: Int): List<Pair<Dataset, Int>> =
            inside(id).flatMap { listOf(it to depth) + if (it.id in open) from(it.id, depth + 1) else emptyList() }
        return from(null, 0)
    }
}

/** How much of what it can take up is taken. */
private fun fullness(dataset: Dataset): Float? {
    val used = dataset.used ?: return null
    val most = dataset.quota ?: dataset.available?.let { used + it } ?: return null
    return if (most > 0) (used.toDouble() / most).toFloat() else null
}

/** Where one is, to go back to any of those before. */
@Composable
private fun Trail(current: Dataset?, onAt: (String?) -> Unit) {
    val ids = generateSequence(current?.id, ::parentId).toList().reversed()
    val scroll = rememberScrollState()
    // The end is what matters when it does not fit.
    LaunchedEffect(current?.id, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        (listOf<String?>(null) + ids).forEach { id ->
            if (id != null) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(
                { onAt(id) }, enabled = id != current?.id, contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(id?.substringAfterLast('/') ?: tr(R.string.pools), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Level(
    tree: DatasetTree,
    current: Dataset?,
    onAt: (String?) -> Unit,
    panel: @Composable (Dataset, Modifier) -> Unit,
    onCreate: (() -> Unit)?,
) {
    BackHandler(current != null) { onAt(current?.let { parentId(it.id) }) }
    val inside = if (current == null) tree.pools else tree.inside(current.id)
    // Each level from its top.
    key(current?.id) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (current != null) {
                item("panel") { panel(current, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) }
                if (!current.isVolume) {
                    item("inside") {
                        ListBar(onCreate?.let { tr(R.string.create_here) }, { onCreate?.invoke() }) { Text(datasetsInside(inside.size), style = MaterialTheme.typography.titleMedium) }
                    }
                }
            }
            items(inside, key = { "in " + it.id }) { dataset ->
                DatasetRow(dataset, tree.inside(dataset.id).size, if (current == null) fullness(dataset) else share(dataset, current)) { onAt(dataset.id) }
            }
        }
    }
}

private fun share(dataset: Dataset, of: Dataset): Float? {
    val all = of.used ?: return null
    return dataset.used?.takeIf { all > 0 }?.let { (it.toDouble() / all).toFloat() }
}

private fun datasetsInside(count: Int) = if (count == 0) tr(R.string.no_datasets_inside) else trn(R.plurals.datasets_inside, count, count)

@Composable
private fun DatasetRow(dataset: Dataset, inside: Int, share: Float?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Icon(
        painterResource(if (dataset.isRoot || dataset.isVolume) R.drawable.ic_storage else R.drawable.ic_folder), null,
        tint = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.weight(1f)) {
        Text(dataset.name, style = MaterialTheme.typography.bodyLarge)
        Text(
            listOfNotNull(
                if (dataset.locked) tr(R.string.dataset_locked) else null,
                if (dataset.isVolume) tr(R.string.volume_the_disk_of_a_machine) else datasetsInside(inside),
                dataset.quota?.let { tr(R.string.quota_of_x, bytes(it)) },
                dataset.available?.takeIf { dataset.isRoot }?.let { tr(R.string.x_free, bytes(it)) },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Of a pool, how full it is; of the rest, how much of what it is in.
        if (share != null) Box(Modifier.padding(top = 6.dp)) { if (dataset.isRoot) Usage(share) else Progress(share) }
    }
    Text(dataset.used?.let(::bytes) ?: "—", style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Branches(tree: DatasetTree, current: Dataset?, onAt: (String?) -> Unit, panel: @Composable (Dataset, Modifier) -> Unit) {
    // From the start, the pools and the way to what was being looked at.
    var open by rememberSaveable { mutableStateOf(tree.pools.map { it.id } + generateSequence(current?.id, ::parentId)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(tree.visible(open.toSet()), key = { it.first.id }) { (dataset, depth) ->
            val chosen = dataset.id == current?.id
            val start = (minOf(depth, 7) * 20).dp
            Column {
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable {
                            onAt(dataset.id.takeIf { !chosen })
                            if (!chosen && dataset.id !in open) open = open + dataset.id
                        }
                        .padding(start = start + 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isOpen = dataset.id in open
                    Box(Modifier.size(48.dp), Alignment.Center) {
                        if (tree.inside(dataset.id).isNotEmpty()) {
                            Box(Modifier.rotate(if (isOpen) 0f else -90f)) {
                                IconAction(R.drawable.ic_expand, tr(if (isOpen) R.string.fold_x else R.string.unfold_x, dataset.id)) {
                                    open = if (isOpen) open - dataset.id else open + dataset.id
                                }
                            }
                        }
                    }
                    Text(dataset.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(dataset.used?.let(::bytes) ?: "—", style = MaterialTheme.typography.labelLarge)
                }
                if (chosen) panel(dataset, Modifier.padding(start = start + 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp))
            }
        }
    }
}

/** One of them, with all that can be done to it. */
@Composable
private fun DatasetPanel(
    dataset: Dataset,
    working: Boolean,
    readOnly: Boolean,
    onEdit: (Dataset) -> Unit,
    onDelete: (Dataset) -> Unit,
    onUnlock: (Dataset) -> Unit,
    onLock: (Dataset) -> Unit,
    actions: DatasetActions,
    modifier: Modifier,
) = Panel(modifier) {
    val menu = buildList {
        if (dataset.path?.let(::hasPermissions) == true) add(MenuItem(tr(R.string.permissions)) { actions.permissions(dataset) })
        // One with a key instead of a password opens by itself.
        if (!readOnly && !working && dataset.keyFormat == "PASSPHRASE" && dataset.ownKey && !dataset.locked) add(MenuItem(tr(R.string.lock)) { onLock(dataset) })
        if (!readOnly && !working && !dataset.isRoot) add(MenuItem(tr(R.string.delete), dangerous = true) { onDelete(dataset) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(dataset.name, style = MaterialTheme.typography.titleLarge)
            Text(
                listOfNotNull(
                    if (dataset.isVolume) tr(R.string.volume_the_disk_of_a_machine) else null,
                    if (dataset.keyFormat != null) tr(R.string.encrypted) else null,
                    dataset.compression?.let { if (it == "OFF") tr(R.string.not_compressed) else tr(R.string.x_compression, it) },
                ).joinToString(" · ").replaceFirstChar { it.titlecase(Texts.locale) },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (menu.isNotEmpty()) OptionsMenu(tr(R.string.options_for_x, dataset.id), menu)
    }
    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (dataset.locked) {
        Text(tr(if (dataset.ownKey) R.string.it_is_locked_its_files_cant else R.string.it_is_locked_it_opens_with), color = Status.warning, style = MaterialTheme.typography.bodyMedium)
    }
    val used = dataset.used
    val quota = dataset.quota
    val available = dataset.available
    if (!dataset.isVolume) fullness(dataset)?.let { Usage(it) }
    if (used != null) {
        Text(
            when {
                quota != null -> tr(R.string.x_of_a_quota_of_x, bytes(used), bytes(quota))
                available != null && !dataset.isVolume -> tr(R.string.x_used_x_free, bytes(used), bytes(available))
                else -> tr(R.string.x_used, bytes(used))
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val parts = listOf(dataset.byFiles to R.string.its_files, dataset.byInside to R.string.the_datasets_inside, dataset.bySnapshots to R.string.snapshots)
        .filter { (bytes, _) -> bytes != null && bytes > 0 }
    // With only its files there is nothing to tell apart.
    if (parts.size > 1) parts.forEach { (bytes, what) -> Labelled(tr(what), bytes(bytes!!)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dataset.locked && dataset.ownKey && !readOnly && !working) Button({ onUnlock(dataset) }) { Text(tr(R.string.unlock)) }
        if (dataset.path != null) Button({ actions.files(dataset) }) { Text(tr(R.string.view_files)) }
        if (!readOnly && !working) OutlinedButton({ onEdit(dataset) }) { Text(tr(R.string.adjust)) }
    }
}

private val HEX_KEY = Regex("[0-9a-fA-F]{64}")

@Composable
private fun UnlockDialog(dataset: Dataset, onDismiss: () -> Unit, actions: DatasetActions) {
    var secret by remember { mutableStateOf("") }
    val byPassword = dataset.keyFormat == "PASSPHRASE"
    val valid = if (byPassword) secret.length >= 8 else HEX_KEY.matches(secret.trim())
    FormDialog(tr(R.string.unlock_x, dataset.id), tr(R.string.unlock), valid, onDismiss, { actions.unlock(dataset, if (byPassword) secret else secret.trim()) }) {
        Field(
            tr(if (byPassword) R.string.encryption_password else R.string.encryption_key), secret, valid,
            tr(if (byPassword) R.string.the_one_you_chose_when_encrypting else R.string.sixty_four_characters_as_in), secret = true,
        ) { secret = it }
        Text(tr(R.string.it_goes_to_the_nas_and), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LockDialog(dataset: Dataset, onDismiss: () -> Unit, actions: DatasetActions) {
    var force by remember { mutableStateOf(false) }
    FormDialog(tr(R.string.lock_dataset_x, dataset.id), tr(R.string.lock), true, onDismiss, { actions.lock(dataset, force) }) {
        Text(tr(R.string.nobody_will_get_to_its_files))
        Check(tr(R.string.even_if_something_is_using_it), force) { force = it }
    }
}

@Composable
private fun NewDatasetDialog(datasets: List<Dataset>, within: Dataset?, onDismiss: () -> Unit, actions: DatasetActions) {
    val parents = datasets.filter { !it.isVolume }
    var parent by remember { mutableStateOf(within?.takeIf { it in parents } ?: parents.firstOrNull()) }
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
