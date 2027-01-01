package com.vgege.nasmanager.files

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.vgege.nasmanager.core.ssh.FileException
import com.vgege.nasmanager.core.ssh.NasFile
import java.io.IOException
import java.io.OutputStream

/** Somewhere to leave what is downloaded. */
interface PhoneFolder {
    fun names(): Set<String>
    fun folder(name: String): PhoneFolder

    /** If [write] fails, it leaves nothing. */
    fun file(name: String, write: (OutputStream) -> Unit)
}

/** A folder that the user chose, or one inside it. */
class ChosenFolder(private val context: Context, private val tree: Uri, private val id: String = DocumentsContract.getTreeDocumentId(tree)) : PhoneFolder {
    private val uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    override fun names(): Set<String> {
        val inside = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        return context.contentResolver.query(inside, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            buildSet { while (it.moveToNext()) it.getString(0)?.let(::add) }
        }.orEmpty()
    }

    private fun create(type: String, name: String) =
        DocumentsContract.createDocument(context.contentResolver, uri, type, name) ?: throw IOException("The phone did not create $name")

    override fun folder(name: String) =
        ChosenFolder(context, tree, DocumentsContract.getDocumentId(create(DocumentsContract.Document.MIME_TYPE_DIR, name)))

    override fun file(name: String, write: (OutputStream) -> Unit) {
        val file = create("application/octet-stream", name)
        try {
            (context.contentResolver.openOutputStream(file, "wt") ?: throw IOException()).use(write)
        } catch (e: Throwable) {
            context.discard(file)
            throw e
        }
    }
}

/** @param left those that could not be read, and the links, which are not followed. */
class Found(val files: List<NasFile>, val left: List<NasFile>) {
    val size = files.filter { !it.folder }.sumOf { it.size }
}

/** All there is in [chosen], each folder before what it has inside. */
fun everything(chosen: List<NasFile>, list: (String) -> List<NasFile>): Found {
    val files = mutableListOf<NasFile>()
    val left = mutableListOf<NasFile>()
    fun add(file: NasFile) {
        if (file.link) {
            left += file
            return
        }
        val inside = try {
            if (file.folder) list(file.path) else emptyList()
        } catch (_: FileException) {
            left += file
            return
        }
        files += file
        inside.forEach(::add)
    }
    chosen.forEach(::add)
    return Found(files, left)
}

/**
 * Leaves [files], as [everything] gives them, in [target].
 *
 * @param each is told of each one, before it.
 * @return those that could not be read.
 */
fun save(files: List<NasFile>, target: PhoneFolder, each: (index: Int, NasFile) -> Unit, download: (NasFile, OutputStream) -> Unit): List<NasFile> {
    val folders = mutableMapOf<String, PhoneFolder>()
    val taken = target.names().toMutableSet()
    val left = mutableListOf<NasFile>()
    var index = 0
    for (file in files) {
        val within = folders[parent(file.path)]
        val name = if (within == null) freeName(file.name, taken).also(taken::add) else file.name
        if (file.folder) {
            folders[file.path] = (within ?: target).folder(name)
            continue
        }
        each(++index, file)
        try {
            (within ?: target).file(name) { download(file, it) }
        } catch (_: FileException) {
            left += file
        }
    }
    return left
}
