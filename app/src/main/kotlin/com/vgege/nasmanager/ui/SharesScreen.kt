package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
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
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.SmbClient
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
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
    clients: Section<List<SmbClient>>? = null,
) {
    var kind by rememberSaveable { mutableStateOf(ShareKind.SMB) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Share?>(null) }
    val section = shares.getValue(kind)
    Column(Modifier.fillMaxSize()) {
        ListBar(null, {}) { Chips(ShareKind.entries, kind, { it.label() }) { kind = it } }
        if (!readOnly && section.value != null) {
            ListBar(tr(R.string.share_a_folder), { creating = true }) {}
        }
        val service = services.find { it.service == kind.service }
        if (service != null && !service.running) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Panel {
                    Text(
                        tr(R.string.the_x_service_is_stopped_nobody, kind.name),
                        color = Status.warning, style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!readOnly) {
                        OutlinedButton({ actions.startService(service) }, enabled = serviceKey(service) !in busy) { Text(tr(R.string.start_x, kind.name)) }
                    }
                }
            }
        }
        val connected: (@Composable () -> Unit)? = if (clients == null || kind != ShareKind.SMB || service?.running == false) null else ({ Connected(clients) })
        ItemList(section, tr(R.string.there_are_no_folders_shared_over, kind.name), key = { it.id }, header = connected) { share ->
            val working = shareKey(share) in busy
            ItemCard(
                title = share.name,
                state = when {
                    share.locked -> tr(R.string.locked)
                    share.enabled -> tr(R.string.shared)
                    else -> tr(R.string.disabled)
                },
                color = when {
                    share.locked -> Status.warning
                    share.enabled -> Status.good
                    else -> MaterialTheme.colorScheme.outline
                },
                detail = listOf(share.path, share.comment, if (share.readOnly) tr(R.string.read_only_solo_lectura) else "").filter { it.isNotBlank() }.joinToString(" · "),
                busy = working,
                menu = if (readOnly || working) emptyList() else listOf(
                    MenuItem(tr(R.string.stop_sharing), dangerous = true) { deleting = share },
                ),
            ) {
                if (share.kind == ShareKind.NFS) {
                    val open = share.networks.isEmpty()
                    Labelled(
                        tr(R.string.who_can_get_in), if (open) tr(R.string.every_device_on_the_network) else share.networks.joinToString(),
                        if (open) Status.warning else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.enabled), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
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
            tr(R.string.stop_sharing_x, share.name),
            tr(R.string.it_will_no_longer_be_reachable, share.path),
            tr(R.string.stop_sharing), dangerous = true, onDismiss = { deleting = null }, onConfirm = { actions.delete(share) },
        )
    }
}

/** Worth a look before restarting. */
@Composable
private fun Connected(clients: Section<List<SmbClient>>) = Panel(title = tr(R.string.connected_now)) {
    SectionContent(clients) { all ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (all.isEmpty()) Text(tr(R.string.nobody), style = MaterialTheme.typography.bodyMedium)
            all.forEach { client ->
                Column {
                    Text("${client.user} · ${client.address}", style = MaterialTheme.typography.titleSmall)
                    val open = client.files.size
                    val files = if (open == 0) null else trn(R.plurals.open_files, open, open, client.files.take(3).joinToString() + if (open > 3) "…" else "")
                    val detail = listOfNotNull(client.shares.joinToString().ifEmpty { null }, files).joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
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
        tr(R.string.share_a_folder), tr(R.string.share), parent != null && validName && !repeated && !taken && validNetworks, onDismiss,
        onConfirm = {
            parent?.let { onCreate(NewShare(kind, name, if (fresh) null else it.path, if (fresh) "${it.id}/$dataset" else it.id, list, onlyRead)) }
        },
    ) {
        Chips(listOf(true, false), fresh, { if (it) tr(R.string.new_folder_carpeta_nueva) else tr(R.string.it_already_exists) }) { fresh = it }
        Choice(if (fresh) tr(R.string.create_it_inside) else tr(R.string.dataset), parent, folders, { it.id }) {
            if (!fresh && (name.isEmpty() || name == parent?.name)) name = it.name
            parent = it
        }
        if (named) {
            Field(
                tr(R.string.name), name, validName && !repeated && !taken,
                hint = when {
                    repeated -> tr(R.string.there_is_already_a_share_with)
                    taken -> tr(R.string.that_dataset_already_exists)
                    fresh && validName && dataset != name -> tr(R.string.on_the_nas_it_will_be, dataset)
                    else -> null
                },
            ) { name = it }
        }
        if (kind == ShareKind.NFS) {
            Field(tr(R.string.networks_that_can_get_in), networks, validNetworks, tr(R.string.for_example_192_168_1_0)) { networks = it }
            Check(tr(R.string.read_only), onlyRead) { onlyRead = it }
            if (list.isEmpty()) {
                Text(
                    tr(R.string.nfs_asks_for_no_password_if),
                    color = Status.warning, style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Text(
                if (fresh) {
                    tr(R.string.it_can_be_used_by_the)
                } else {
                    tr(R.string.it_is_shared_with_the_permissions)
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
