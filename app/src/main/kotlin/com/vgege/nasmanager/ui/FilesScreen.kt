package com.vgege.nasmanager.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.SshFiles
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.FileTransfer
import com.vgege.nasmanager.files.ROOT
import com.vgege.nasmanager.files.fileProblem
import com.vgege.nasmanager.files.DatasetTie
import com.vgege.nasmanager.files.datasetTie
import com.vgege.nasmanager.files.parent
import com.vgege.nasmanager.files.sorted
import com.vgege.nasmanager.files.validName
import com.vgege.nasmanager.files.writable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed interface Listing {
    data object Loading : Listing
    data class Ready(val files: List<NasFile>) : Listing
    data class Unknown(val fingerprint: String, val algorithm: String, val changed: Boolean) : Listing
    data class Failed(val message: String) : Listing
}

interface FileActions {
    fun open(path: String)
    fun retry()
    fun trust(fingerprint: String)
    /** With an app of the phone, without keeping it. */
    fun preview(file: NasFile)
    fun download(file: NasFile)
    fun upload()
    fun createFolder(name: String)
    fun rename(file: NasFile, name: String)
    fun delete(file: NasFile)
    /** Leaves here what another app shared, or nowhere. */
    fun place()
    fun forget()
    fun cancel()
    fun dismiss()
    fun view(transfer: FileTransfer)
}

/** Ties the files of a NAS to the screen that shows them. */
@Composable
fun FilesTab(
    server: Server,
    datasets: List<Dataset>?,
    manager: FileManager,
    documents: Documents,
    onConfigure: () -> Unit,
    onTrust: (String) -> Unit,
    onView: (FileTransfer) -> Unit,
    incoming: List<Uri>,
    onPlaced: () -> Unit,
) {
    if (!server.ssh.ready) {
        Centered {
            Text("Para ver los ficheros hace falta el acceso SSH, el mismo de la consola.", textAlign = TextAlign.Center)
            Button(onConfigure) { Text("Configurar SSH") }
        }
        return
    }
    var folder by rememberSaveable { mutableStateOf(ROOT) }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var problem by remember { mutableStateOf<String?>(null) }
    var changing by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    val transfer by manager.transfer.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val shown = transfer?.takeIf { it.serverId == server.id }

    DisposableEffect(manager) { onDispose(manager::release) }
    LaunchedEffect(server.ssh, server.host, folder, round, shown?.result) {
        listing = try {
            Listing.Ready(manager.list(server, folder))
        } catch (e: CancellationException) {
            throw e
        } catch (e: HostKeyException) {
            Listing.Unknown(e.fingerprint, e.algorithm, e.changed)
        } catch (e: Exception) {
            Listing.Failed(fileProblem(server, e))
        }
    }
    LaunchedEffect(shown) {
        if (shown?.preview == true && shown.saved != null && shown.result != null) {
            onView(shown)
            manager.dismiss()
        }
    }
    BackHandler(folder != ROOT) {
        listing = Listing.Loading
        folder = parent(folder) ?: ROOT
    }

    fun change(block: (SshFiles) -> Unit) {
        changing = true
        scope.launch {
            try {
                manager.change(server, block)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = fileProblem(server, e)
            } finally {
                changing = false
                round++
            }
        }
    }

    val actions = object : FileActions {
        override fun open(path: String) {
            listing = Listing.Loading
            folder = path
        }

        override fun retry() {
            listing = Listing.Loading
            round++
        }

        override fun trust(fingerprint: String) = onTrust(fingerprint)
        override fun preview(file: NasFile) = manager.preview(server, file)
        override fun download(file: NasFile) = documents.create(file.name) { manager.download(server, file, it) }

        override fun upload() {
            val target = folder
            documents.choose { manager.upload(server, target, it) }
        }

        override fun createFolder(name: String) {
            val path = "$folder/$name"
            change { it.createFolder(path) }
        }

        override fun rename(file: NasFile, name: String) = change { it.rename(file.path, "${parent(file.path)}/$name") }
        override fun delete(file: NasFile) = change { it.delete(file) }
        override fun place() {
            manager.upload(server, folder, incoming)
            onPlaced()
        }

        override fun forget() = onPlaced()
        override fun cancel() = manager.cancel()
        override fun dismiss() = manager.dismiss()
        override fun view(transfer: FileTransfer) = onView(transfer)
    }
    FilesScreen(folder, listing, shown, transfer?.let { it.result == null } == true, changing, datasets, server.readOnly, actions, incoming.size)
    problem?.let { Notice("No se ha podido", it) { problem = null } }
}

/** @param copying something, maybe of another NAS, so that nothing else can be copied. */
@Composable
fun FilesScreen(
    folder: String,
    listing: Listing,
    transfer: FileTransfer?,
    copying: Boolean,
    changing: Boolean,
    datasets: List<Dataset>?,
    readOnly: Boolean,
    actions: FileActions,
    incoming: Int = 0,
) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NasFile?>(null) }
    var deleting by remember { mutableStateOf<NasFile?>(null) }
    val changeable = !readOnly && writable(folder)
    Column {
        Text(folder, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(hidden, { hidden = !hidden }, { Text("Ocultos") })
            Box(Modifier.weight(1f))
            if (changeable && listing is Listing.Ready) {
                TextButton({ creating = true }, enabled = !changing) { Text("Nueva carpeta") }
                TextButton(actions::upload, enabled = !copying) { Text("Subir") }
            }
        }
        if (incoming > 0) {
            Panel(Modifier.padding(16.dp), title = if (incoming == 1) "1 fichero para subir" else "$incoming ficheros para subir") {
                Text(
                    when {
                        readOnly -> "Este NAS está en solo lectura. Elige otro arriba, o quítaselo al editarlo."
                        writable(folder) -> (if (incoming == 1) "Se subirá" else "Se subirán") + " a $folder"
                        else -> "Entra en la carpeta donde quieres " + if (incoming == 1) "dejarlo" else "dejarlos"
                    },
                )
                Row {
                    TextButton(actions::place, enabled = changeable && !copying && listing is Listing.Ready) { Text("Subir aquí") }
                    TextButton(actions::forget) { Text("Cancelar") }
                }
            }
        }
        if (transfer != null) TransferCard(transfer, actions)
        if (changing) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (listing) {
            Listing.Loading -> Centered { CircularProgressIndicator() }
            is Listing.Failed -> Centered {
                Text(listing.message, textAlign = TextAlign.Center)
                Button(actions::retry) { Text("Reintentar") }
                parent(folder)?.let { OutlinedButton({ actions.open(it) }) { Text("Subir un nivel") } }
            }
            is Listing.Unknown -> HostIdentity(listing.fingerprint, listing.algorithm, listing.changed, actions::trust)
            is Listing.Ready -> {
                val files = remember(listing, hidden) { sorted(listing.files, hidden) }
                LazyColumn {
                    parent(folder)?.let { up ->
                        item {
                            ListItem(
                                headlineContent = { Text("..") },
                                leadingContent = { Icon(painterResource(R.drawable.ic_back), "Subir un nivel") },
                                modifier = Modifier.clickable { actions.open(up) },
                            )
                        }
                    }
                    items(files, { it.path }) { file ->
                        val tie = datasetTie(file, datasets)
                        FileRow(
                            file, tie,
                            onClick = { if (file.folder || file.link) actions.open(file.path) else if (!copying) actions.preview(file) },
                            menu = buildList {
                                if (!file.folder && !copying) {
                                    add(MenuItem("Abrir") { actions.preview(file) })
                                    add(MenuItem("Guardar en el móvil") { actions.download(file) })
                                }
                                if (changeable && tie == null && !changing) {
                                    add(MenuItem("Cambiar el nombre") { renaming = file })
                                    add(MenuItem("Borrar", dangerous = true) { deleting = file })
                                }
                            },
                        )
                    }
                    if (files.isEmpty()) {
                        item {
                            val some = listing.files.isNotEmpty()
                            Text(if (some) "Solo hay ficheros ocultos" else "Está vacía", Modifier.padding(16.dp))
                        }
                    }
                }
            }
        }
    }
    val taken = (listing as? Listing.Ready)?.files.orEmpty().map { it.name }.toSet()
    if (creating) NameDialog("Nueva carpeta", "Crear", "", taken, { creating = false }, actions::createFolder)
    renaming?.let { file -> NameDialog("Cambiar el nombre", "Cambiar", file.name, taken, { renaming = null }) { actions.rename(file, it) } }
    deleting?.let { file ->
        val content = if (file.folder && !file.link) "Se borrará la carpeta con todo lo que tiene dentro." else "Se borrará del NAS."
        Confirm(
            "Borrar ${file.name}", "$content No pasa por ninguna papelera: solo se podría recuperar de un snapshot.",
            "Borrar", dangerous = true, onDismiss = { deleting = null }, onConfirm = { actions.delete(file) },
        )
    }
}

@Composable
private fun FileRow(file: NasFile, tie: DatasetTie?, onClick: () -> Unit, menu: List<MenuItem>) {
    val details = listOfNotNull(
        when {
            file.link -> "Enlace"
            file.folder -> tie?.label?.ifEmpty { null }
            else -> bytes(file.size)
        },
        if (file.modified > 0) date(file.modified * 1000) else null,
    )
    ListItem(
        headlineContent = { Text(file.name) },
        supportingContent = { Text(details.joinToString(" · ")) },
        leadingContent = {
            val icon = if (file.folder) R.drawable.ic_folder else R.drawable.ic_file
            Icon(painterResource(icon), if (file.folder) "Carpeta" else "Fichero", tint = if (file.folder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingContent = {
            if (menu.isNotEmpty()) {
                OptionsMenu("Opciones de ${file.name}", menu)
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun TransferCard(transfer: FileTransfer, actions: FileActions) {
    Panel(Modifier.padding(16.dp), title = transfer.name) {
        val result = transfer.result
        if (result != null) {
            Text(result, color = if (transfer.failed) Status.bad else Color.Unspecified)
            Row {
                if (transfer.saved != null) TextButton({ actions.view(transfer) }) { Text("Abrir") }
                TextButton(actions::dismiss) { Text("Cerrar") }
            }
        } else {
            val total = transfer.total
            if (total != null && total > 0) Progress((transfer.done.toFloat() / total).coerceIn(0f, 1f)) else LinearProgressIndicator(Modifier.fillMaxWidth())
            val verb = if (transfer.upload) "Subiendo" else "Descargando"
            Text("$verb · ${bytes(transfer.done)}${if (total != null) " de ${bytes(total)}" else ""}")
            TextButton(actions::cancel) { Text("Cancelar") }
        }
    }
}

@Composable
private fun NameDialog(title: String, action: String, start: String, taken: Set<String>, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val used = name in taken && name != start
    FormDialog(title, action, validName(name) && name != start && !used, onDismiss, { onConfirm(name) }) {
        Field("Nombre", name, validName(name) && !used, if (used) "Ya hay algo con ese nombre" else null) { name = it }
    }
}

@Composable
private fun Notice(title: String, text: String, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onDismiss) { Text("Cerrar") } },
    )
}
