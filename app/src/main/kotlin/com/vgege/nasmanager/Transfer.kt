package com.vgege.nasmanager

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.vgege.nasmanager.data.Backup
import com.vgege.nasmanager.data.BackupException
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.data.checkBackup
import com.vgege.nasmanager.data.openBackup
import com.vgege.nasmanager.data.restore
import com.vgege.nasmanager.data.sealBackup
import com.vgege.nasmanager.ui.ExportDialog
import com.vgege.nasmanager.ui.ImportDialog
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Takes the servers to a file, wherever the user wants it, and back. Has to be created along with the activity. */
class Transfer(private val activity: FragmentActivity, private val store: () -> Store, private val tell: (String) -> Unit) {
    private var asking by mutableStateOf(false)

    /** Never written down: if Android ends the app meanwhile, it has to be typed again. */
    private var password: String? = null
    private var file by mutableStateOf<String?>(null)
    private var error by mutableStateOf<String?>(null)
    private var reading by mutableStateOf<Job?>(null)

    private val create = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val chosen = password
        password = null
        if (uri != null) activity.lifecycleScope.launch { write(uri, chosen) }
    }

    private val open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) activity.lifecycleScope.launch { read(uri) }
    }

    fun export() {
        asking = true
    }

    /** Of any type, since not every place to keep files knows that of this one. */
    fun import() = open.launch(arrayOf("*/*"))

    private suspend fun write(uri: Uri, chosen: String?) {
        val state = store().state.value
        val done = chosen != null && try {
            withContext(Dispatchers.IO) {
                val text = sealBackup(Backup(state.servers, state.snippets), chosen)
                activity.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } ?: throw IOException()
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!done) {
            // Half a backup would pass for a good one.
            withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(activity.contentResolver, uri) } }
        }
        tell(if (done) tr(R.string.backup_saved) else tr(R.string.the_backup_could_not_be_saved))
    }

    private suspend fun read(uri: Uri) {
        try {
            val text = withContext(Dispatchers.IO) {
                activity.contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = ByteArray(LIMIT)
                    var size = 0
                    while (size < LIMIT) size += stream.read(bytes, size, LIMIT - size).takeIf { it > 0 } ?: break
                    bytes.decodeToString(0, size)
                } ?: throw IOException()
            }
            checkBackup(text)
            error = null
            file = text
        } catch (e: BackupException) {
            tell(e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            tell(tr(R.string.the_file_could_not_be_read))
        }
    }

    private fun decrypt(text: String, password: String) {
        error = null
        reading = activity.lifecycleScope.launch {
            try {
                val backup = withContext(Dispatchers.Default) { openBackup(text, password) }
                store().update { it.restore(backup) }
                file = null
                val count = backup.servers.size
                tell(if (count == 1) tr(R.string.x_imported, backup.servers.single().name) else trn(R.plurals.servers_imported, count, count))
            } catch (e: BackupException) {
                error = e.message
            } finally {
                reading = null
            }
        }
    }

    @Composable
    fun Dialogs() {
        if (asking) {
            ExportDialog({ asking = false }) {
                password = it
                create.launch("nas-manager-${LocalDate.now()}.json")
            }
        }
        file?.let { text ->
            ImportDialog(
                reading != null, error,
                onDismiss = {
                    reading?.cancel()
                    file = null
                },
                onConfirm = { decrypt(text, it) },
            )
        }
    }

    private companion object {
        /** Far more than any backup takes up. */
        const val LIMIT = 2_000_000
    }
}
