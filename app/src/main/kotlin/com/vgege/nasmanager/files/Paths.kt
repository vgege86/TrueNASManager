package com.vgege.nasmanager.files

import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.data.FileSort
import com.vgege.nasmanager.tr

/** Where TrueNAS keeps the pools. Nothing is shown outside, where the system itself is. */
const val ROOT = "/mnt"

fun parent(folder: String) = if (folder == ROOT) null else folder.substringBeforeLast('/')

/** Next to the pools there is only the system disk, which is no place for files. */
fun writable(folder: String) = folder.startsWith("$ROOT/") && !inSnapshot(folder)

private const val SNAPSHOTS = "/.zfs/snapshot"

/** Nothing can be changed there. */
fun inSnapshot(path: String) = path.endsWith("/.zfs") || "$SNAPSHOTS/" in "$path/"

fun snapshotFolder(dataset: String, snapshot: String) = "$dataset$SNAPSHOTS/$snapshot"

/** Where what there is in a snapshot was, or null outside of one. */
fun original(path: String): String? {
    val (dataset, inside) = path.split("$SNAPSHOTS/", limit = 2).takeIf { it.size == 2 } ?: return null
    return dataset + inside.substringAfter('/', "").let { if (it.isEmpty()) "" else "/$it" }
}

fun validName(name: String) = name.isNotBlank() && '/' !in name && '\u0000' !in name && name != "." && name != ".." && name.encodeToByteArray().size <= 255

/** Nothing can be left inside itself, nor moved to where it already is. */
fun fits(carried: Carried, folder: String) = writable(folder) && carried.files.none {
    folder == it.path || folder.startsWith("${it.path}/") || carried.move && parent(it.path) == folder
}

/** [name], or the same with a number if it is taken. */
fun freeName(name: String, taken: Set<String>): String {
    if (name !in taken) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(1) { it + 1 }.map { "${name.take(dot)} ($it)${name.drop(dot)}" }.first { it !in taken }
}

/** What a folder has to do with the datasets, which look like folders too. */
enum class DatasetTie(val label: String) { Same(tr(R.string.dataset)), Inside(tr(R.string.contains_datasets)), Unknown("") }

/**
 * Emptying a dataset from here would take what the user thinks of as something else, so that one with a tie is not
 * touched. Without knowing which ones there are, any folder may have it.
 */
fun datasetTie(file: NasFile, datasets: List<Dataset>?): DatasetTie? {
    if (!file.folder || file.link) return null
    val paths = datasets?.flatMap { listOfNotNull("$ROOT/${it.id}", it.path) } ?: return DatasetTie.Unknown
    return when {
        file.path in paths -> DatasetTie.Same
        paths.any { it.startsWith("${file.path}/") } -> DatasetTie.Inside
        else -> null
    }
}

/** The folders first. The newest and the largest come before. */
fun sorted(files: List<NasFile>, hidden: Boolean, by: FileSort = FileSort.NAME): List<NasFile> {
    val order = compareBy<NasFile> { !it.folder }
    val then = when (by) {
        FileSort.NAME -> order
        FileSort.DATE -> order.thenByDescending { it.modified }
        // What a folder says is not what it has inside.
        FileSort.SIZE -> order.thenByDescending { if (it.folder) 0 else it.size }
    }
    return files.filter { hidden || !it.name.startsWith(".") }.sortedWith(then.thenBy { it.name.lowercase() })
}
