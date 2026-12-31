package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.data.Section
import java.text.Normalizer

/** @param path of the folder to share, or null to create [dataset] for it. */
data class NewShare(
    val kind: ShareKind,
    val name: String,
    val path: String?,
    val dataset: String,
    val networks: List<String> = emptyList(),
    val readOnly: Boolean = false,
)

interface ShareActions {
    fun enable(share: Share, enable: Boolean)
    fun delete(share: Share)
    fun create(share: NewShare)
    fun startService(service: NasService)
}

fun shareKey(share: Share) = "share:${share.kind}:${share.id}"
fun newShareKey(kind: ShareKind) = "share:$kind:new"

private fun ShareKind.label() = if (this == ShareKind.SMB) "SMB (Windows, Mac)" else "NFS (Linux)"

@Composable
fun SharesScreen(
    shares: Map<ShareKind, Section<List<Share>>>,
    services: List<NasService>,
    datasets: List<Dataset>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: ShareActions,
) {
    var kind by rememberSaveable { mutableStateOf(ShareKind.SMB) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Share?>(null) }
    val section = shares.getValue(kind)
    Column(Modifier.fillMaxSize()) {
        ListBar(null, {}) { Chips(ShareKind.entries, kind, { it.label() }) { kind = it } }
        if (!readOnly && section.value != null) {
            ListBar("Compartir una carpeta", { creating = true }) {}
        }
        val service = services.find { it.service == kind.service }
        if (service != null && !service.running) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Panel {
                    Text(
                        "El servicio ${kind.name} está detenido: ahora mismo nadie puede entrar en estas carpetas.",
                        color = Status.warning, style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!readOnly) {
                        OutlinedButton({ actions.startService(service) }, enabled = serviceKey(service) !in busy) { Text("Iniciar ${kind.name}") }
                    }
                }
            }
        }
        ItemList(section, "No hay carpetas compartidas por ${kind.name}.", key = { it.id }) { share ->
            val working = shareKey(share) in busy
            ItemCard(
                title = share.name,
                state = when {
                    share.locked -> "Bloqueada"
                    share.enabled -> "Compartida"
                    else -> "Desactivada"
                },
                color = when {
                    share.locked -> Status.warning
                    share.enabled -> Status.good
                    else -> MaterialTheme.colorScheme.outline
                },
                detail = listOf(share.path, share.comment, if (share.readOnly) "solo lectura" else "").filter { it.isNotBlank() }.joinToString(" · "),
                busy = working,
                menu = if (readOnly || working) emptyList() else listOf(
                    MenuItem("Dejar de compartir", dangerous = true) { deleting = share },
                ),
            ) {
                if (share.kind == ShareKind.NFS) {
                    val open = share.networks.isEmpty()
                    Labelled(
                        "Pueden entrar", if (open) "todos los equipos de la red" else share.networks.joinToString(),
                        if (open) Status.warning else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activada", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(share.enabled, { actions.enable(share, it) }, enabled = !readOnly && !working)
                }
            }
        }
    }
    if (creating) {
        NewShareDialog(kind, datasets, section.value.orEmpty(), { creating = false }, actions::create)
    }
    deleting?.let { share ->
        Confirm(
            "Dejar de compartir ${share.name}",
            "Ya no se podrá entrar en ella desde otros equipos. Los archivos se quedan en ${share.path}.",
            "Dejar de compartir", dangerous = true, onDismiss = { deleting = null }, onConfirm = { actions.delete(share) },
        )
    }
}

private val NETWORK = Regex("[0-9A-Fa-f.:]+/\\d{1,3}")

@Composable
private fun NewShareDialog(kind: ShareKind, datasets: List<Dataset>, existing: List<Share>, onDismiss: () -> Unit, onCreate: (NewShare) -> Unit) {
    val folders = datasets.filter { it.path != null }
    var fresh by remember { mutableStateOf(true) }
    var parent by remember { mutableStateOf(folders.firstOrNull()) }
    var name by remember { mutableStateOf("") }
    var networks by remember { mutableStateOf("") }
    var onlyRead by remember { mutableStateOf(false) }

    // Over NFS an existing folder goes by its path, so it needs no name.
    val named = fresh || kind == ShareKind.SMB
    val dataset = datasetName(name)
    val validName = !named || SHARE_NAME.matches(name) && (!fresh || DATASET_NAME.matches(dataset))
    val repeated = kind == ShareKind.SMB && existing.any { it.name.equals(name, ignoreCase = true) }
    val taken = fresh && datasets.any { it.id == "${parent?.id}/$dataset" }
    val list = networks.split(',', ' ').filter { it.isNotBlank() }
    val validNetworks = list.all(NETWORK::matches)

    FormDialog(
        "Compartir una carpeta", "Compartir", parent != null && validName && !repeated && !taken && validNetworks, onDismiss,
        onConfirm = {
            parent?.let { onCreate(NewShare(kind, name, if (fresh) null else it.path, if (fresh) "${it.id}/$dataset" else it.id, list, onlyRead)) }
        },
    ) {
        Chips(listOf(true, false), fresh, { if (it) "Carpeta nueva" else "Ya existe" }) { fresh = it }
        Choice(if (fresh) "Crearla dentro de" else "Dataset", parent, folders, { it.id }) {
            if (!fresh && (name.isEmpty() || name == parent?.name)) name = it.name
            parent = it
        }
        if (named) {
            Field(
                "Nombre", name, validName && !repeated && !taken,
                hint = when {
                    repeated -> "Ya hay una compartida con ese nombre"
                    taken -> "Ese dataset ya existe"
                    fresh && validName && dataset != name -> "En el NAS se llamará $dataset"
                    else -> null
                },
            ) { name = it }
        }
        if (kind == ShareKind.NFS) {
            Field("Redes que pueden entrar", networks, validNetworks, "Por ejemplo 192.168.1.0/24") { networks = it }
            Check("Solo lectura", onlyRead) { onlyRead = it }
            if (list.isEmpty()) {
                Text(
                    "NFS no pide contraseña. Si no indicas ninguna red, podrá entrar cualquier equipo que llegue al NAS.",
                    color = Status.warning, style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Text(
                if (fresh) {
                    "Podrán usarla los usuarios del NAS que tengan activado el acceso por SMB."
                } else {
                    "Se comparte con los permisos que ya tiene. Si alguien no puede entrar, habrá que cambiarlos en TrueNAS."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private val SHARE_NAME = Regex("[\\p{L}0-9][\\p{L}0-9_. -]{0,78}[\\p{L}0-9_-]|[\\p{L}0-9]")
private val DATASET_NAME = Regex("[A-Za-z0-9_. -]+")

/** ZFS takes no accents. */
private fun datasetName(name: String) = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{Mn}"), "")
