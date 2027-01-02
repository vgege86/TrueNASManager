package com.vgege.nasmanager.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.SshFiles
import com.vgege.nasmanager.data.FileSort
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.files.Carried
import com.vgege.nasmanager.files.ChosenFolder
import com.vgege.nasmanager.files.DatasetTie
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.FileTransfer
import com.vgege.nasmanager.files.MOST_FOUND
import com.vgege.nasmanager.files.MOST_TEXT
import com.vgege.nasmanager.files.ROOT
import com.vgege.nasmanager.files.TransferKind
import com.vgege.nasmanager.files.datasetTie
import com.vgege.nasmanager.files.fileProblem
import com.vgege.nasmanager.files.fits
import com.vgege.nasmanager.files.original
import com.vgege.nasmanager.files.parent
import com.vgege.nasmanager.files.sorted
import com.vgege.nasmanager.files.textual
import com.vgege.nasmanager.files.validName
import com.vgege.nasmanager.files.writable
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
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
    /** To a folder of the phone. */
    fun download(files: List<NasFile>)
    /** Or only to see it, in read-only mode. */
    fun edit(file: NasFile)
    fun upload()
    fun createFolder(name: String)
    fun permissions(folder: NasFile)
    fun rename(file: NasFile, name: String)
    fun delete(files: List<NasFile>)
    /** Takes them, to leave them in another folder. */
    fun carry(files: List<NasFile>, move: Boolean)
    /** From a snapshot to where they were. */
    fun recover(files: List<NasFile>)
    /** Finds out what each folder takes up, or forgets it. */
    fun measure(on: Boolean)
    fun sort(by: FileSort)
    /** Also in the folders inside. Null to go back to what the folder has. */
    fun find(name: String?)
    /** Leaves here those taken. */
    fun leave()
    fun drop()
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
    onPermissions: (String) -> Unit,
    sort: FileSort = FileSort.NAME,
    onSort: (FileSort) -> Unit = {},
) {
    if (!server.ssh.ready) {
        Centered {
            Text(tr(R.string.viewing_files_needs_ssh_access_the), textAlign = TextAlign.Center)
            Button(onConfigure) { Text(tr(R.string.set_up_ssh)) }
        }
        return
    }
    var folder by rememberSaveable { mutableStateOf(manager.places[server.id] ?: ROOT) }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var problem by remember { mutableStateOf<String?>(null) }
    var changing by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    val transfer by manager.transfer.collectAsStateWithLifecycle()
    val carried by manager.carried.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val shown = transfer?.takeIf { it.serverId == server.id }
    val edit by manager.edit.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var measuring by rememberSaveable { mutableStateOf(false) }
    var sizes by remember { mutableStateOf(Section<Map<String, Long>>()) }

    // Of the folder it was asked in.
    var wanted by rememberSaveable(folder) { mutableStateOf<String?>(null) }
    var found by remember(folder) { mutableStateOf<Section<List<NasFile>>?>(null) }
    LaunchedEffect(wanted, folder, server.ssh) {
        val name = wanted
        found = if (name == null) null else Section()
        if (name != null) found = try {
            Section(manager.find(server, folder, name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Section(error = fileProblem(server, e))
        }
    }

    DisposableEffect(manager) { onDispose(manager::release) }
    LaunchedEffect(server.ssh, server.host, folder, round, shown?.result, edit == null) {
        manager.places[server.id] = folder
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

    // Once it can be seen, and again when what it has changes. All the pools at once would take too long.
    val ready = listing as? Listing.Ready
    LaunchedEffect(measuring, folder, ready) {
        sizes = Section()
        if (!measuring || ready == null || folder == ROOT) return@LaunchedEffect
        sizes = try {
            Section(manager.sizes(server, folder))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Section(error = fileProblem(server, e))
        }
    }

    fun work(block: suspend () -> Unit) {
        changing = true
        scope.launch {
            try {
                block()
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

    fun change(block: (SshFiles) -> Unit) = work { manager.change(server, block) }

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

        override fun download(files: List<NasFile>) = documents.folder { manager.download(server, files, ChosenFolder(context, it)) }
        override fun edit(file: NasFile) = work { manager.edit(server, file) }

        override fun upload() {
            val target = folder
            documents.choose { manager.upload(server, target, it) }
        }

        override fun createFolder(name: String) {
            val path = "$folder/$name"
            change { it.createFolder(path) }
        }

        override fun permissions(folder: NasFile) = onPermissions(folder.path)
        override fun rename(file: NasFile, name: String) = change { it.rename(file.path, "${parent(file.path)}/$name") }
        override fun delete(files: List<NasFile>) = change { nas -> files.forEach { nas.delete(it) } }
        override fun carry(files: List<NasFile>, move: Boolean) = manager.carry(Carried(server.id, files, move))
        override fun recover(files: List<NasFile>) = manager.recover(server, files, folder)
        override fun measure(on: Boolean) {
            measuring = on
        }

        override fun sort(by: FileSort) = onSort(by)
        override fun find(name: String?) {
            wanted = name
        }

        override fun leave() = manager.place(server, folder)
        override fun drop() = manager.carry(null)
        override fun place() {
            manager.upload(server, folder, incoming)
            onPlaced()
        }

        override fun forget() = onPlaced()
        override fun cancel() = manager.cancel()
        override fun dismiss() = manager.dismiss()
        override fun view(transfer: FileTransfer) = onView(transfer)
    }
    FilesScreen(folder, listing, shown, transfer?.let { it.result == null } == true, changing, datasets, server.readOnly, actions, incoming.size, carried?.takeIf { it.serverId == server.id && !server.readOnly }, sizes.takeIf { measuring && folder != ROOT }, sort, found)
    problem?.let { Notice(tr(R.string.it_could_not_be_done), it) { problem = null } }
}

/**
 * @param copying something, maybe of another NAS, so that nothing else can be copied.
 * @param sizes what each folder takes up, by its name, or null when it is not to be shown.
 * @param found what was searched for also in the folders inside, or null if nothing was.
 */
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
    carried: Carried? = null,
    sizes: Section<Map<String, Long>>? = null,
    sort: FileSort = FileSort.NAME,
    found: Section<List<NasFile>>? = null,
) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    // In this folder only.
    var search by rememberSaveable(folder) { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NasFile?>(null) }
    var deleting by remember { mutableStateOf(emptyList<NasFile>()) }
    // By path, since the list is loaded again now and then.
    var chosen by remember(folder) { mutableStateOf(emptySet<String>()) }
    val measured = sizes?.value
    fun taken(file: NasFile) = if (!file.folder || file.link) file.size else measured?.get(file.name)
    val files = remember(listing, hidden, search, measured, sort) {
        val matching = sorted((listing as? Listing.Ready)?.files.orEmpty(), hidden, sort).filter { it.name.contains(search.orEmpty().trim(), ignoreCase = true) }
        if (measured == null) matching else matching.sortedByDescending { taken(it) ?: 0 }
    }
    // Of all there is, even what is not shown.
    val whole = if (measured == null) 0 else (listing as? Listing.Ready)?.files.orEmpty().sumOf { taken(it) ?: 0 }
    val old = original(folder) != null
    val some = (listing as? Listing.Ready)?.files.orEmpty().filter { it.path in chosen }
    BackHandler(some.isNotEmpty()) { chosen = emptySet() }
    BackHandler(some.isEmpty() && search != null) { search = null; actions.find(null) }
    val changeable = !readOnly && writable(folder)
    Column {
        Text(folder, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (some.isNotEmpty()) {
            Panel(Modifier.padding(16.dp), title = trn(R.plurals.chosen, some.size, some.size)) {
                FlowRow {
                    TextButton(
                        {
                            val one = some.singleOrNull()?.takeIf { !it.folder }
                            if (one != null) actions.download(one) else actions.download(some)
                            chosen = emptySet()
                        },
                        enabled = !copying,
                    ) { Text(tr(R.string.save_to_the_phone)) }
                    if (old && !readOnly) {
                        TextButton({ actions.recover(some); chosen = emptySet() }, enabled = !copying) { Text(tr(R.string.recover)) }
                        TextButton({ actions.carry(some, false); chosen = emptySet() }) { Text(tr(R.string.copy)) }
                    }
                    if (changeable) {
                        TextButton({ actions.carry(some, false); chosen = emptySet() }) { Text(tr(R.string.copy)) }
                        TextButton({ actions.carry(some, true); chosen = emptySet() }) { Text(tr(R.string.move)) }
                        TextButton({ deleting = some }, enabled = !changing) { Text(tr(R.string.delete), color = Status.bad) }
                    }
                    TextButton({ chosen += files.filter { datasetTie(it, datasets) == null }.map { it.path } }) { Text(tr(R.string.choose_all)) }
                    TextButton({ chosen = emptySet() }) { Text(tr(R.string.cancel)) }
                }
            }
        } else FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            FilterChip(hidden, { hidden = !hidden }, { Text(tr(R.string.hidden)) })
            if (folder != ROOT) FilterChip(sizes != null, { actions.measure(sizes == null) }, { Text(tr(R.string.what_takes_up_space)) })
            FilterChip(search != null, { search = if (search == null) "" else null; actions.find(null) }, { Text(tr(R.string.search)) })
            // By size when that is what is shown.
            if (sizes == null) Box {
                var choosing by remember { mutableStateOf(false) }
                TextButton({ choosing = true }) { Text(tr(R.string.sorted_by_x, sort.label()) + " ▾") }
                DropdownMenu(choosing, { choosing = false }) {
                    FileSort.entries.forEach { DropdownMenuItem({ Text(it.label()) }, { choosing = false; actions.sort(it) }) }
                }
            }
            if (changeable && listing is Listing.Ready) {
                TextButton({ creating = true }, enabled = !changing) { Text(tr(R.string.new_folder)) }
                TextButton(actions::upload, enabled = !copying) { Text(tr(R.string.upload)) }
            }
        }
        if (old) Text(tr(R.string.this_is_how_it_was), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = Status.warning)
        if (sizes != null && measured == null && listing is Listing.Ready) {
            sizes.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = Status.bad) } ?: Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(tr(R.string.adding_it_up), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        search?.let {
            OutlinedTextField(
                it, { text -> search = text; if (found != null) actions.find(null) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                label = { Text(tr(R.string.search_in_this_folder)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (it.isNotBlank()) actions.find(it.trim()) }),
            )
            if (found == null && listing is Listing.Ready) {
                TextButton({ actions.find(it.trim()) }, Modifier.padding(horizontal = 8.dp), enabled = it.isNotBlank()) { Text(tr(R.string.search_inside_the_folders)) }
            }
        }
        if (incoming > 0) {
            Panel(Modifier.padding(16.dp), title = trn(R.plurals.files_to_upload, incoming, incoming)) {
                Text(
                    when {
                        readOnly -> tr(R.string.this_nas_is_read_only_choose)
                        writable(folder) -> trn(R.plurals.will_be_uploaded, incoming, folder)
                        else -> trn(R.plurals.choose_where_to_leave, incoming)
                    },
                )
                Row {
                    TextButton(actions::place, enabled = changeable && !copying && listing is Listing.Ready) { Text(tr(R.string.upload_here)) }
                    TextButton(actions::forget) { Text(tr(R.string.cancel)) }
                }
            }
        }
        if (carried != null && incoming == 0 && some.isEmpty()) {
            val what = carried.files.singleOrNull()?.name ?: trn(R.plurals.items, carried.files.size, carried.files.size)
            Panel(Modifier.padding(16.dp), title = tr(if (carried.move) R.string.move_x else R.string.copy_x, what)) {
                val fits = fits(carried, folder)
                Text(if (fits) tr(R.string.it_will_go_to_x, folder) else tr(R.string.open_the_folder_to_leave_it_in))
                Row {
                    TextButton(actions::leave, enabled = fits && !copying && !changing && listing is Listing.Ready) {
                        Text(tr(if (carried.move) R.string.move_here else R.string.copy_here))
                    }
                    TextButton(actions::drop) { Text(tr(R.string.cancel)) }
                }
            }
        }
        if (transfer != null) TransferCard(transfer, actions)
        if (changing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (found != null && listing is Listing.Ready) Found(folder, found, hidden, sort, copying, changing, actions) else when (listing) {
            Listing.Loading -> Centered { CircularProgressIndicator() }
            is Listing.Failed -> Centered {
                Text(listing.message, textAlign = TextAlign.Center)
                Button(actions::retry) { Text(tr(R.string.try_again)) }
                parent(folder)?.let { OutlinedButton({ actions.open(it) }) { Text(tr(R.string.up_one_level)) } }
            }
            is Listing.Unknown -> HostIdentity(listing.fingerprint, listing.algorithm, listing.changed, actions::trust)
            is Listing.Ready -> {
                Refreshable(false, actions::retry) { LazyColumn(Modifier.fillMaxSize()) {
                    parent(folder)?.let { up ->
                        item {
                            ListItem(
                                headlineContent = { Text("..") },
                                leadingContent = { Icon(painterResource(R.drawable.ic_back), tr(R.string.up_one_level)) },
                                modifier = Modifier.clickable { actions.open(up) },
                            )
                        }
                    }
                    items(files, { it.path }) { file ->
                        val tie = datasetTie(file, datasets)
                        // The same for all that can be done to it.
                        val own = changeable && tie == null
                        // Downloading them does not need to change anything.
                        val choosable = (writable(folder) || old) && tie == null
                        val text = !file.folder && !file.link && textual(file.name)
                        val toggle = { chosen = if (file.path in chosen) chosen - file.path else chosen + file.path }
                        FileRow(
                            file, tie, chosen = if (some.isEmpty() || !choosable) null else file.path in chosen,
                            onLongClick = if (choosable) toggle else null,
                            onClick = {
                                when {
                                    some.isNotEmpty() -> if (choosable) toggle()
                                    file.folder || file.link -> actions.open(file.path)
                                    text && file.size <= MOST_TEXT -> if (!changing) actions.edit(file)
                                    !copying -> actions.preview(file)
                                }
                            },
                            menu = buildList {
                                if (text && !changing) add(MenuItem(tr(if (changeable) R.string.edit else R.string.see_the_text)) { actions.edit(file) })
                                if (!file.folder && !copying) {
                                    add(MenuItem(tr(if (text) R.string.open_with_another_app else R.string.open)) { actions.preview(file) })
                                    add(MenuItem(tr(R.string.save_to_the_phone)) { actions.download(file) })
                                }
                                if (choosable) add(MenuItem(tr(R.string.choose_it)) { toggle() })
                                if (old && choosable && !readOnly) {
                                    if (!copying) add(MenuItem(tr(R.string.recover)) { actions.recover(listOf(file)) })
                                    add(MenuItem(tr(R.string.copy)) { actions.carry(listOf(file), false) })
                                }
                                if (own) {
                                    add(MenuItem(tr(R.string.copy)) { actions.carry(listOf(file), false) })
                                    add(MenuItem(tr(R.string.move)) { actions.carry(listOf(file), true) })
                                }
                                if (file.folder && hasPermissions(file.path)) add(MenuItem(tr(R.string.permissions)) { actions.permissions(file) })
                                if (own && !changing) {
                                    add(MenuItem(tr(R.string.rename)) { renaming = file })
                                    add(MenuItem(tr(R.string.delete), dangerous = true) { deleting = listOf(file) })
                                }
                            }.takeIf { some.isEmpty() }.orEmpty(),
                            size = if (measured == null) null else taken(file),
                            share = taken(file)?.takeIf { measured != null && whole > 0 }?.let { (it.toDouble() / whole).toFloat() },
                        )
                    }
                    if (files.isEmpty()) {
                        item {
                            Text(if (!search.isNullOrBlank()) tr(R.string.nothing_matches) else if (listing.files.isNotEmpty()) tr(R.string.there_are_only_hidden_files) else tr(R.string.it_is_empty), Modifier.padding(16.dp))
                        }
                    }
                } }
            }
        }
    }
    val taken = (listing as? Listing.Ready)?.files.orEmpty().map { it.name }.toSet()
    if (creating) NameDialog(tr(R.string.new_folder), tr(R.string.create), "", taken, { creating = false }, actions::createFolder)
    renaming?.let { file -> NameDialog(tr(R.string.rename), tr(R.string.rename_cambiar), file.name, taken, { renaming = null }) { actions.rename(file, it) } }
    if (deleting.isNotEmpty()) {
        val files = deleting
        val content = if (files.size > 1) tr(R.string.they_will_be_deleted_from_the) else if (files[0].folder && !files[0].link) tr(R.string.the_folder_will_be_deleted_with) else tr(R.string.it_will_be_deleted_from_the)
        Confirm(
            tr(R.string.delete_x_borrar_x, files.singleOrNull()?.name ?: trn(R.plurals.items, files.size, files.size)), tr(R.string.x_it_does_not_go_to, content),
            tr(R.string.delete), dangerous = true, onDismiss = { deleting = emptyList() }, onConfirm = { chosen = emptySet(); actions.delete(files) },
        )
    }
}

private fun FileSort.label() = when (this) {
    FileSort.NAME -> tr(R.string.name)
    FileSort.DATE -> tr(R.string.date_modified)
    FileSort.SIZE -> tr(R.string.size)
}

/** What was found in the folders inside. To change any of it, its folder has to be opened. */
@Composable
private fun Found(folder: String, found: Section<List<NasFile>>, hidden: Boolean, sort: FileSort, copying: Boolean, changing: Boolean, actions: FileActions) {
    val all = found.value
    if (all == null) return Centered {
        found.error?.let { Text(it, textAlign = TextAlign.Center) } ?: run {
            CircularProgressIndicator()
            Text(tr(R.string.searching_it_may_take_long), textAlign = TextAlign.Center)
            OutlinedButton({ actions.find(null) }) { Text(tr(R.string.cancel)) }
        }
    }
    val files = remember(all, hidden, sort) { sorted(all, hidden, sort) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            val count = trn(R.plurals.x_found, files.size, files.size)
            Text(
                if (all.size >= MOST_FOUND) tr(R.string.only_the_first_x, MOST_FOUND) else if (files.isEmpty()) tr(R.string.nothing_matches) else count,
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        items(files, { it.path }) { file ->
            val home = parent(file.path) ?: folder
            val text = !file.folder && !file.link && textual(file.name)
            FileRow(
                file, null, chosen = null, onLongClick = null,
                onClick = {
                    when {
                        file.folder || file.link -> actions.open(file.path)
                        text && file.size <= MOST_TEXT -> if (!changing) actions.edit(file)
                        !copying -> actions.preview(file)
                    }
                },
                menu = buildList {
                    add(MenuItem(tr(R.string.open_its_folder)) { actions.open(home) })
                    if (!file.folder && !file.link && !copying) add(MenuItem(tr(R.string.save_to_the_phone)) { actions.download(file) })
                },
                size = null, share = null, place = home.removePrefix(folder).removePrefix("/"),
            )
        }
    }
}

/**
 * @param place the folder it is in, when it is not the open one.
 * @param chosen null when it cannot be, or none is.
 * @param share how much of the folder is taken up by this.
 */
@Composable
private fun FileRow(file: NasFile, tie: DatasetTie?, chosen: Boolean?, onLongClick: (() -> Unit)?, onClick: () -> Unit, menu: List<MenuItem>, size: Long?, share: Float?, place: String = "") {
    val details = listOfNotNull(
        when {
            file.link -> tr(R.string.link)
            file.folder -> listOfNotNull(tie?.label?.ifEmpty { null }, size?.let(::bytes)).joinToString(" · ").ifEmpty { null }
            else -> bytes(file.size)
        },
        if (file.modified > 0) date(file.modified * 1000) else null,
    )
    ListItem(
        headlineContent = { Text(file.name) },
        supportingContent = {
            Column {
                if (place.isNotEmpty()) Text(place, color = MaterialTheme.colorScheme.primary)
                Text(details.joinToString(" · "))
                if (share != null) Box(Modifier.padding(top = 4.dp)) { Progress(share) }
            }
        },
        leadingContent = {
            if (chosen != null) return@ListItem Checkbox(chosen, null)
            val icon = if (file.folder) R.drawable.ic_folder else R.drawable.ic_file
            Icon(painterResource(icon), if (file.folder) tr(R.string.folder) else tr(R.string.file_fichero), tint = if (file.folder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingContent = {
            if (menu.isNotEmpty()) {
                OptionsMenu(tr(R.string.options_for_x, file.name), menu)
            }
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = tr(R.string.choose_it)),
    )
}

@Composable
private fun TransferCard(transfer: FileTransfer, actions: FileActions) {
    Panel(Modifier.padding(16.dp), title = transfer.name) {
        val result = transfer.result
        if (result != null) {
            Text(result, color = if (transfer.failed) Status.bad else Color.Unspecified)
            Row {
                if (transfer.saved != null) TextButton({ actions.view(transfer) }) { Text(tr(R.string.open)) }
                TextButton(actions::dismiss) { Text(tr(R.string.close)) }
            }
        } else {
            val total = transfer.total
            if (total != null && total > 0) Progress((transfer.done.toFloat() / total).coerceIn(0f, 1f)) else LinearProgressIndicator(Modifier.fillMaxWidth())
            val verb = when (transfer.kind) {
                TransferKind.Download -> tr(R.string.downloading)
                TransferKind.Upload -> tr(R.string.uploading)
                TransferKind.Copy -> tr(R.string.copying)
                TransferKind.Move -> tr(R.string.moving)
            }
            Text("$verb · " + if (total == null) bytes(transfer.done) else tr(R.string.x_of_x, bytes(transfer.done), bytes(total)))
            TextButton(actions::cancel) { Text(tr(R.string.cancel)) }
        }
    }
}

@Composable
private fun NameDialog(title: String, action: String, start: String, taken: Set<String>, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val used = name in taken && name != start
    FormDialog(title, action, validName(name) && name != start && !used, onDismiss, { onConfirm(name) }) {
        Field(tr(R.string.name), name, validName(name) && !used, if (used) tr(R.string.there_is_already_something_with_that) else null) { name = it }
    }
}

@Composable
fun Notice(title: String, text: String, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.close)) } },
    )
}
