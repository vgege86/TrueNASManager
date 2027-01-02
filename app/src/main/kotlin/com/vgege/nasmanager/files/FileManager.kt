package com.vgege.nasmanager.files

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.content.FileProvider
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.ssh.FileChangedException
import com.vgege.nasmanager.core.ssh.FileException
import com.vgege.nasmanager.core.ssh.FileTooBigException
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.NoCommandsException
import com.vgege.nasmanager.core.ssh.OriginalLeftException
import com.vgege.nasmanager.core.ssh.SshFiles
import com.vgege.nasmanager.core.ssh.UnattendedCopyException
import com.vgege.nasmanager.data.Routes
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.ssh.SshService
import com.vgege.nasmanager.ssh.auth
import com.vgege.nasmanager.ssh.sshProblem
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.bytes
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TransferKind { Download, Upload, Copy, Move }

/** Files chosen to be left somewhere else of the same NAS. */
data class Carried(val serverId: String, val files: List<NasFile>, val move: Boolean)

/**
 * Something that is being copied, or that was.
 *
 * @param total or null when it is not known.
 * @param result how it ended, or null while it goes on.
 * @param saved what was downloaded, to open it.
 */
data class FileTransfer(
    val serverId: String,
    val name: String,
    val kind: TransferKind,
    val done: Long = 0,
    val total: Long? = null,
    val result: String? = null,
    val failed: Boolean = false,
    val saved: Uri? = null,
    /** Only to be seen now. */
    val preview: Boolean = false,
)

/** With more than these, it is better to say more of the name. */
const val MOST_FOUND = 500

/** Looks at and changes the files of the NAS. What is being copied goes on when the app is left. */
class FileManager(private val context: Context, private val scope: CoroutineScope) {
    private val _transfer = MutableStateFlow<FileTransfer?>(null)
    val transfer: StateFlow<FileTransfer?> = _transfer.asStateFlow()
    val copying get() = _transfer.value?.let { it.result == null } == true
    private var job: Job? = null

    /** The folder each server was last seen in, by its id: the screen goes away whenever the app connects again. */
    val places = mutableMapOf<String, String>()

    private val _carried = MutableStateFlow<Carried?>(null)
    val carried: StateFlow<Carried?> = _carried.asStateFlow()

    fun carry(files: Carried?) {
        _carried.value = files
    }

    private val _edit = MutableStateFlow<TextEdit?>(null)

    /** Here, so that what is half written outlives the screen. */
    val edit: StateFlow<TextEdit?> = _edit.asStateFlow()

    suspend fun edit(server: Server, file: NasFile) {
        if (file.size > MOST_TEXT) throw FileTooBigException()
        _edit.value = TextEdit(server.id, file.path, looking(server) { it.read(file.path, MOST_TEXT) })
    }

    /** @param anyway even if the file has changed in the NAS meanwhile. */
    suspend fun save(server: Server, edit: TextEdit, anyway: Boolean = false) {
        val (text, bytes) = edit.content()
        // Once begun, it is known how it ends.
        withContext(NonCancellable) {
            change(server) { it.write(edit.path, bytes, edit.original.takeIf { !anyway }) }
            edit.saved(text, bytes)
        }
    }

    fun closeEdit() {
        _edit.value = null
    }

    /** The connection to look around with, kept since each one takes a while. */
    private var looking: Pair<Server, SshFiles>? = null
    private val turn = Mutex()

    private fun connect(server: Server) =
        SshFiles.connect(Routes.of(server).host, server.ssh.port, server.ssh.username, server.ssh.auth(), server.ssh.hostFingerprint)

    private suspend fun <T> use(target: Server, block: (SshFiles) -> T): T = withContext(Dispatchers.IO) {
        val server = Routes.of(target)
        turn.withLock {
            val kept = looking?.takeIf { it.first.ssh == server.ssh && it.first.host == server.host }?.second
            if (kept == null) forget()
            try {
                val files = kept ?: connect(server).also { looking = server to it }
                block(files)
            } catch (e: Exception) {
                if (e !is FileException && e !is FileTooBigException && e !is FileChangedException) forget()
                throw e
            }
        }
    }

    private fun forget() {
        looking?.second?.close()
        looking = null
    }

    /** Nobody is looking any more. */
    fun release() {
        scope.launch(Dispatchers.IO) { turn.withLock { forget() } }
    }

    /** Looking changes nothing, so that if the connection was lost meanwhile it can be done again. */
    private suspend fun <T> looking(server: Server, block: (SshFiles) -> T): T {
        val kept = looking != null
        return try {
            use(server, block)
        } catch (e: IOException) {
            if (!kept || e is FileException || e is FileTooBigException) throw e
            use(server, block)
        }
    }

    suspend fun list(server: Server, folder: String): List<NasFile> = looking(server) { it.list(folder) }

    suspend fun change(server: Server, block: (SshFiles) -> Unit) {
        if (server.readOnly) throw ReadOnlyException()
        use(server, block)
    }

    fun download(server: Server, file: NasFile, target: Uri) = transfer(server, FileTransfer(server.id, file.name, TransferKind.Download, total = file.size)) { files, progress ->
        try {
            val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException()
            output.use { files.download(file.path, it, progress) }
        } catch (e: Throwable) {
            context.discard(target)
            throw e
        }
        _transfer.update { it?.copy(saved = target) }
        tr(R.string.downloaded)
    }

    /** Several, with all that the folders have inside, to a folder of the phone. */
    fun download(server: Server, chosen: List<NasFile>, target: PhoneFolder) =
        transfer(server, FileTransfer(server.id, trn(R.plurals.items, chosen.size, chosen.size), TransferKind.Download)) { files, progress ->
            val found = everything(chosen) {
                progress(0)
                files.list(it)
            }
            val amount = found.files.count { !it.folder }
            _transfer.update { it?.copy(total = found.size) }
            var done = 0L
            val unread = save(
                found.files, target,
                each = { index, file -> _transfer.update { it?.copy(name = tr(R.string.x_x_of_x, file.name, index, amount)) } },
            ) { file, output ->
                files.download(file.path, output) { progress(done + it) }
                done += file.size
            }
            _transfer.update { it?.copy(name = trn(R.plurals.files, amount - unread.size, amount - unread.size)) }
            val left = (found.left + unread).map { it.name }
            val names = left.take(5).joinToString() + if (left.size > 5) "…" else ""
            if (left.isEmpty()) tr(R.string.downloaded) else tr(R.string.downloaded_but_x, left.size, names)
        }

    /** Downloads it to where Android may delete it, to open it with another app. */
    fun preview(server: Server, file: NasFile) = transfer(server, FileTransfer(server.id, file.name, TransferKind.Download, total = file.size, preview = true)) { files, progress ->
        val place = File(context.cacheDir, "opened")
        // The last one is not needed any more.
        place.deleteRecursively()
        if (file.size > place.parentFile!!.usableSpace) throw PhoneFullException()
        val target = File(place, "${System.nanoTime()}/${file.name}").apply { parentFile!!.mkdirs() }
        try {
            target.outputStream().use { files.download(file.path, it, progress) }
        } catch (e: Throwable) {
            place.deleteRecursively()
            throw e
        }
        _transfer.update { it?.copy(saved = FileProvider.getUriForFile(context, context.packageName + PROVIDER, target)) }
        tr(R.string.opened)
    }

    fun upload(server: Server, folder: String, sources: List<Uri>) {
        if (server.readOnly) return
        transfer(server, FileTransfer(server.id, context.describe(sources.first()).first, TransferKind.Upload)) { files, progress ->
            sources.forEachIndexed { index, source ->
                val (name, size) = context.describe(source)
                val label = if (sources.size > 1) tr(R.string.x_x_of_x, name, index + 1, sources.size) else name
                _transfer.update { it?.copy(name = label, done = 0, total = size) }
                val taken = files.list(folder).map { it.name }.toSet()
                val free = freeName(name.replace('/', '_'), taken)
                val input = try {
                    context.contentResolver.openInputStream(source)
                } catch (_: FileNotFoundException) {
                    null
                } catch (_: SecurityException) {
                    null
                } ?: throw UnreadableException()
                input.use { files.upload(it, "$folder/$free", progress) }
            }
            if (sources.size > 1) _transfer.update { it?.copy(name = trn(R.plurals.files, sources.size, sources.size)) }
            tr(R.string.uploaded_to_x, folder)
        }
    }

    /** Takes what is chosen in the [folder] of a snapshot back to where it was, next to what there is now with the same name. */
    fun recover(server: Server, files: List<NasFile>, folder: String) {
        val target = original(folder) ?: return
        if (server.readOnly || copying) return
        transfer(server, FileTransfer(server.id, files.first().name, TransferKind.Copy)) { nas, progress ->
            // It may have been deleted with the folder it was in.
            generateSequence(target, ::parent).takeWhile { it != ROOT }.toList().reversed().forEach { path ->
                if (nas.list(path.substringBeforeLast('/')).none { it.path == path }) nas.createFolder(path)
            }
            copyAll(nas, files, target, progress)
            tr(R.string.recovered_in_x, target)
        }
    }

    private fun copyAll(nas: SshFiles, chosen: List<NasFile>, folder: String, progress: (Long) -> Unit, move: Boolean = false) {
        chosen.forEachIndexed { index, file ->
            val label = if (chosen.size > 1) tr(R.string.x_x_of_x, file.name, index + 1, chosen.size) else file.name
            _transfer.update { it?.copy(name = label, done = 0, total = null) }
            val target = "$folder/" + freeName(file.name, nas.list(folder).map { it.name }.toSet())
            val step = { done: Long, total: Long? ->
                progress(done)
                _transfer.update { it?.copy(total = total) }
            }
            if (move) nas.move(file, target, step) else nas.copy(file, target, progress = step)
        }
        if (chosen.size > 1) _transfer.update { it?.copy(name = trn(R.plurals.items, chosen.size, chosen.size)) }
    }

    /** What each folder takes up, by its name. It may take minutes, so that it has its own connection. */
    suspend fun sizes(server: Server, folder: String): Map<String, Long> = withContext(Dispatchers.IO) {
        connect(server).use { files -> files.sizes(folder) { ensureActive() } }
    }

    /** What is called like that in [folder], or anywhere inside. It may also take long. */
    suspend fun find(server: Server, folder: String, name: String): List<NasFile> = withContext(Dispatchers.IO) {
        connect(server).use { files -> files.find(folder, name, MOST_FOUND) { ensureActive() } }
    }

    /** Leaves in [folder] what was being carried. */
    fun place(server: Server, folder: String) {
        val (_, moved, move) = _carried.value?.takeIf { it.serverId == server.id && fits(it, folder) } ?: return
        if (server.readOnly || copying) return
        _carried.value = null
        transfer(server, FileTransfer(server.id, moved.first().name, if (move) TransferKind.Move else TransferKind.Copy)) { files, progress ->
            copyAll(files, moved, folder, progress, move)
            tr(if (move) R.string.moved_to_x else R.string.copied_to_x, folder)
        }
    }

    /** One at a time. Has its own connection, so that one can go on looking around. */
    private fun transfer(server: Server, start: FileTransfer, work: suspend (SshFiles, (Long) -> Unit) -> String) {
        if (copying) return
        _transfer.value = start
        job = scope.launch(Dispatchers.IO) {
            val scope = this
            val ended = try {
                connect(server).use { files ->
                    // Cancelling is noticed at the next piece. If none comes, this ends the wait.
                    val watcher = this@FileManager.scope.launch(Dispatchers.IO) {
                        while (scope.isActive) delay(1_000)
                        delay(5_000)
                        files.close()
                    }
                    try {
                        val result = work(files) { done ->
                            ensureActive()
                            _transfer.update { it?.copy(done = done) }
                        }
                        _transfer.value?.copy(result = result)
                    } finally {
                        watcher.cancel()
                    }
                }
            } catch (_: CancellationException) {
                null
            } catch (e: Exception) {
                _transfer.value?.copy(result = if (isActive) fileProblem(server, e) else null, failed = true)?.takeIf { it.result != null }
            }
            _transfer.value = ended
            SshService.stopIfIdle(context)
        }
        SshService.start(context)
    }

    fun cancel() {
        job?.cancel()
    }

    /** The user has seen how it ended. */
    fun dismiss() {
        if (!copying) _transfer.value = null
    }
}

class PhoneFullException : IOException("No space left")

/** Something of the phone: what shared it may have been closed, or have deleted it. */
class UnreadableException : IOException("Not readable")

fun fileProblem(server: Server, e: Exception): String = when {
    e is FileTooBigException -> tr(R.string.too_big_to_edit, bytes(MOST_TEXT.toLong()))
    e is NotTextException -> tr(R.string.it_is_not_text)
    e is PhoneFullException || (e.cause as? ErrnoException)?.errno == OsConstants.ENOSPC -> tr(R.string.it_doesnt_fit_on_the_phone)
    e is UnreadableException -> tr(R.string.the_phone_wont_let_this_file)
    e is NoCommandsException -> tr(R.string.the_ssh_shell_runs_no_commands, server.ssh.username)
    e is OriginalLeftException -> tr(R.string.copied_but_not_deleted, e.message)
    e is UnattendedCopyException -> tr(R.string.the_nas_goes_on_copying)
    e is FileException && e.reason == FileException.Reason.Denied -> tr(R.string.your_ssh_user_x_is_not, server.ssh.username)
    e is FileException && e.reason == FileException.Reason.Missing -> tr(R.string.it_no_longer_exists)
    e is FileException -> tr(R.string.the_nas_did_not_allow_it, e.message)
    else -> sshProblem(server, e)
}
