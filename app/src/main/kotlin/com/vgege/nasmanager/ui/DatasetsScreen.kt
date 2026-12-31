package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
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
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.Dependents
import com.vgege.nasmanager.data.Section
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlinx.coroutines.flow.Flow

interface DatasetActions {
    fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?)

    /** With only what changes, and a quota of 0 for none. */
    fun update(dataset: Dataset, quota: Long?, compression: String?)
    fun delete(dataset: Dataset)
    fun dependents(dataset: Dataset): Flow<Section<List<Dependents>>>
}

fun datasetKey(id: String) = "dataset:$id"

private const val INHERIT = "INHERIT"
private const val GIB = 1_073_741_824L

private fun compressionName(value: String) = when (value) {
    INHERIT -> "La del dataset que lo contiene"
    "LZ4" -> "LZ4, la habitual"
    "ZSTD" -> "ZSTD, ocupa menos y es más lenta"
    "OFF" -> "Sin compresión"
    else -> value
}

private fun DatasetPurpose.label() = when (this) {
    DatasetPurpose.GENERIC -> "General"
    DatasetPurpose.SMB -> "Compartir por SMB (Windows)"
    DatasetPurpose.NFS -> "Compartir por NFS"
    DatasetPurpose.APPS -> "Datos de apps"
}

/** In gibibytes as typed, with either decimal sign. Null when it is not a size TrueNAS takes. */
internal fun quotaBytes(text: String): Long? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 1 && it < 1e9 }?.let { (it * GIB).toLong() }

internal fun quotaText(bytes: Long?): String =
    if (bytes == null) "" else DecimalFormat("0.###", DecimalFormatSymbols(Locale.getDefault())).format(bytes.toDouble() / GIB)

@Composable
fun DatasetsScreen(datasets: Section<List<Dataset>>, busy: Set<String>, readOnly: Boolean, actions: DatasetActions) {
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Dataset?>(null) }
    var deleting by remember { mutableStateOf<Dataset?>(null) }
    val list = datasets.value.orEmpty()
    Column(Modifier.fillMaxSize()) {
        if (!readOnly && list.isNotEmpty()) ListBar("Crear un dataset", { creating = true }) {}
        ItemList(datasets, "No hay ningún dataset.", key = { it.id }) { dataset ->
            val working = datasetKey(dataset.id) in busy
            ItemCard(
                title = dataset.id,
                state = dataset.used?.let(::bytes) ?: "—",
                color = MaterialTheme.colorScheme.primary,
                detail = listOfNotNull(
                    if (dataset.isVolume) "Volumen, el disco de una máquina" else null,
                    dataset.available?.takeIf { !dataset.isVolume }?.let { "${bytes(it)} libres" },
                    dataset.compression?.let { if (it == "OFF") "sin comprimir" else "compresión $it" },
                ).joinToString(" · "),
                busy = working,
                buttons = { if (!readOnly && !working) OutlinedButton({ editing = dataset }) { Text("Ajustar") } },
                menu = if (readOnly || working || dataset.isRoot) emptyList() else listOf(MenuItem("Borrar", dangerous = true) { deleting = dataset }),
            ) {
                val quota = dataset.quota
                val used = dataset.used
                if (quota != null && used != null) {
                    Usage((used.toDouble() / quota).toFloat())
                    Text("${bytes(used)} de una cuota de ${bytes(quota)}", style = MaterialTheme.typography.bodySmall)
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
        "Crear un dataset", "Crear", parent != null && wellNamed && !taken && validQuota, onDismiss,
        onConfirm = {
            parent?.let { actions.create("${it.id}/$name", purpose, quotaBytes(quota), compression.takeIf { value -> value != INHERIT }) }
        },
    ) {
        Choice("Dentro de", parent, parents, { it.id }) { parent = it }
        Field(
            "Nombre", name, wellNamed && !taken,
            hint = when {
                taken -> "Ya existe"
                !wellNamed && name.isNotEmpty() -> "Letras sin acentos, números, espacios y _ - ."
                else -> null
            },
        ) { name = it }
        Choice("Para", purpose, DatasetPurpose.entries, { it.label() }) { purpose = it }
        QuotaField(quota, validQuota) { quota = it }
        Choice("Compresión", compression, listOf(INHERIT, "LZ4", "ZSTD", "OFF"), ::compressionName) { compression = it }
    }
}

@Composable
private fun QuotaField(value: String, valid: Boolean, onChange: (String) -> Unit) =
    Field("Cuota en GiB", value, valid, "Lo máximo que puede ocupar, desde 1. Vacía, sin límite.", onChange = onChange)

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
        "Ajustar ${dataset.name}", "Guardar", changed && validQuota, onDismiss,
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
        Choice("Compresión", compression, (options + listOfNotNull(compressionBefore)).distinct(), ::compressionName) { compression = it }
        Text("La compresión nueva solo se aplica a lo que se escriba a partir de ahora.", style = MaterialTheme.typography.bodySmall)
    }
}

/** What this loses cannot be got back, so it takes writing the name. */
@Composable
private fun DeleteDatasetDialog(dataset: Dataset, datasets: List<Dataset>, onDismiss: () -> Unit, actions: DatasetActions) {
    var typed by remember { mutableStateOf("") }
    val dependents by remember(dataset.id) { actions.dependents(dataset) }.collectAsStateWithLifecycle(Section())
    val inside = datasets.filter { it.id.startsWith("${dataset.id}/") }
    val asked = dependents.value != null || dependents.error != null
    FormDialog("Borrar ${dataset.id}", "Borrar para siempre", asked && typed.trim() == dataset.name, onDismiss, { actions.delete(dataset) }) {
        Text("Se borrarán ${dataset.used?.let { "sus ${bytes(it)} de" } ?: "sus"} datos y todos sus snapshots. No se puede deshacer.", color = Status.bad)
        if (inside.isNotEmpty()) Text("También los datasets que tiene dentro:\n" + inside.joinToString("\n") { "• ${it.id}" })
        val list = dependents.value
        when {
            !asked -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            list == null -> Text("No se ha podido saber qué lo está usando: ${dependents.error}", color = Status.warning)
            list.isNotEmpty() -> Text(
                "Lo está usando esto, que se borrará o dejará de funcionar:\n" +
                    list.joinToString("\n") { "• ${it.type}: ${it.names.joinToString()}" },
                color = Status.warning,
            )
        }
        Field("Escribe ${dataset.name} para confirmar", typed) { typed = it }
    }
}

private val DATASET = Regex("[A-Za-z0-9_.-]([A-Za-z0-9_. -]*[A-Za-z0-9_.-])?")
