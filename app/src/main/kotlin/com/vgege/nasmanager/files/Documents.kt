package com.vgege.nasmanager.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import com.vgege.nasmanager.R
import com.vgege.nasmanager.tr

/** Asks for places of the phone. Belongs to the activity, and not to a screen, since the app may be locked meanwhile. */
class Documents(private val activity: ComponentActivity) {
    private var onCreated: ((Uri) -> Unit)? = null
    private var onFolder: ((Uri) -> Unit)? = null

    /** The last one that was chosen, to begin there. */
    private var folder: Uri? = null
    private var onChosen: ((List<Uri>) -> Unit)? = null

    private val create = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val action = onCreated
        onCreated = null
        // Android ended the app meanwhile, and what it was for is gone.
        if (uri != null) action?.invoke(uri) ?: activity.discard(uri)
    }

    private val open = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val action = onChosen
        onChosen = null
        if (uris.isNotEmpty()) action?.invoke(uris)
    }

    private val tree = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val action = onFolder
        onFolder = null
        if (uri != null) {
            folder = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            action?.invoke(uri)
        }
    }

    fun folder(action: (Uri) -> Unit) {
        onFolder = action
        tree.launch(folder)
    }

    fun create(name: String, action: (Uri) -> Unit) {
        onCreated = action
        create.launch(name)
    }

    fun choose(action: (List<Uri>) -> Unit) {
        onChosen = action
        open.launch(arrayOf("*/*"))
    }
}

/** Half a file would pass for a good one. */
fun Context.discard(uri: Uri) {
    runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
}

/** The name and the size, if known, of something chosen by the user. */
fun Context.describe(uri: Uri): Pair<String, Long?> {
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    val found = runCatching {
        contentResolver.query(uri, columns, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) null else it.getLong(1)) else null
        }
    }.getOrNull()
    return (found?.first ?: uri.lastPathSegment ?: tr(R.string.file)) to found?.second
}

/** Opens it with whatever app the phone has for it. */
fun Context.view(uri: Uri, name: String) {
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, tr(R.string.there_is_no_app_to_open_it), Toast.LENGTH_LONG).show()
    }
}

/** What comes after the name of the app in the address of the files it lends to others. */
const val PROVIDER = ".files"

/**
 * What another app shared. Only what that app lends: a plain path would be read as this app, and so could be that of
 * its own keys, and the same goes for what this one lends.
 */
fun sharedFiles(intent: Intent, own: String): List<Uri> {
    val uris = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }
    return uris.filter { it.scheme == "content" && it.authority?.substringAfterLast('@') != own + PROVIDER }
}
