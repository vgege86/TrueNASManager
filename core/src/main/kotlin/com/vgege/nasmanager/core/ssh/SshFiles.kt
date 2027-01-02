package com.vgege.nasmanager.core.ssh

import com.trilead.ssh2.ChannelCondition
import com.trilead.ssh2.Connection
import com.trilead.ssh2.SFTPException
import com.trilead.ssh2.SFTPv3Client
import com.trilead.ssh2.SFTPv3FileAttributes
import com.trilead.ssh2.SFTPv3FileHandle
import com.trilead.ssh2.Session
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue

/** @param modified in seconds, or 0. */
data class NasFile(val path: String, val folder: Boolean, val link: Boolean, val size: Long, val modified: Long) {
    val name get() = path.substringAfterLast('/')
}

/** The NAS answered that it cannot be done. The connection is still good. */
class FileException(val reason: Reason, message: String) : IOException(message) {
    enum class Reason { Denied, Missing, Other }
}

/** It is no longer as it was when it was read. */
class FileChangedException : IOException("The file has changed")

/** There is more of it than what was asked for. */
class FileTooBigException : IOException("The file is too big")

/** The shell of the SSH user does not run what it is asked to. */
class NoCommandsException : IOException("The shell runs no commands")

/** It was copied, but what was to be moved is still where it was. */
class OriginalLeftException(message: String) : IOException(message)

/** The connection was lost, and the NAS goes on copying. */
class UnattendedCopyException : IOException("Connection lost")

/** The files of the NAS, as the SSH user sees them. Every method blocks, and only one may be used at a time. */
class SshFiles private constructor(private val connection: Connection) : AutoCloseable {
    private val sftp = client()

    private fun client() = SFTPv3Client(connection).apply { charset = "UTF-8" }

    /** What links point to is not followed, so that deleting one never reaches what is behind it. */
    fun list(folder: String): List<NasFile> = answered {
        sftp.ls(folder).filter { it.filename != "." && it.filename != ".." }.map {
            val path = "${folder.trimEnd('/')}/${it.filename}"
            NasFile(path, it.attributes.isDirectory, it.attributes.isSymlink, it.attributes.size ?: 0, it.attributes.mtime ?: 0)
        }
    }

    fun createFolder(path: String) = answered { sftp.mkdir(path, 0b111_111_101) }

    /** Fails if there is something at [to]. */
    fun rename(from: String, to: String) = answered { sftp.mv(from, to) }

    /**
     * To [to], where there must be nothing. Within a dataset it is immediate, and to another one it has to be copied.
     *
     * @param progress as in [copy].
     */
    fun move(file: NasFile, to: String, progress: (Long, Long?) -> Unit) {
        try {
            rename(file.path, to)
        } catch (e: FileException) {
            // It does not say that it is because of the dataset.
            if (e.reason != FileException.Reason.Other) throw e
            copy(file, to, move = true, progress)
        }
    }

    /**
     * To [to], where there must be nothing. The NAS itself does it, so that nothing comes through the phone, and it ends it
     * even if the connection is lost. The copy gets the permissions that belong to where it goes.
     *
     * @param move whether to delete the original once it is copied.
     * @param progress gets the bytes that are done and how many there are, if known, and cancels by throwing.
     */
    fun copy(file: NasFile, to: String, move: Boolean = false, progress: (Long, Long?) -> Unit) {
        // Until it is whole it has another name.
        val partial = "${to.substringBeforeLast('/')}/.nas-manager-${UUID.randomUUID()}.part"
        val values = listOf(COPY, "sh", file.path, partial, to, if (move) "move" else "copy")
        val session = connection.openSession()
        var process: String? = null
        try {
            val command = "sh -c " + values.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
            session.execCommand(command.oneByteEach())
            val output = session.stdout
            val line = ByteArrayOutputStream()
            var problem = ""
            var total: Long? = null
            var done = 0L
            while (true) {
                val state = session.waitForCondition(ChannelCondition.STDOUT_DATA or ChannelCondition.EOF, 500)
                while (output.available() > 0) {
                    val byte = output.read()
                    if (byte != '\n'.code) {
                        line.write(byte)
                        continue
                    }
                    val text = line.toString("UTF-8")
                    line.reset()
                    val value = text.substringAfter(' ')
                    when {
                        // Before this, the shell may have greeted.
                        process == null -> if (text.startsWith("nas-manager ")) process = value
                        text.startsWith("total ") -> total = value.toLongOrNull()
                        text.startsWith("done ") -> done = value.toLongOrNull() ?: done
                        text.startsWith("end ") -> return ended(value, problem)
                        problem.isEmpty() -> problem = text
                    }
                }
                if (state and ChannelCondition.EOF != 0 && output.available() == 0) break
                // There is no way to stop it before.
                if (process != null) progress(done, total)
            }
            throw if (process == null) NoCommandsException() else UnattendedCopyException()
        } catch (e: CancellationException) {
            process?.let { id -> runCatching { stop(id, session) } }
            throw e
        } finally {
            session.close()
        }
    }

    /**
     * What each folder in [folder] takes up in the disks, by its name, with all it has inside. Those that cannot be
     * read in full count for what can be, and the snapshots, which may be seen as a folder, do not count.
     *
     * @param waiting is called now and then, and cancels by throwing.
     */
    fun sizes(folder: String, waiting: () -> Unit): Map<String, Long> {
        val found = mutableListOf<Pair<String, Long>>()
        each("du -0 --exclude=.zfs --block-size=1 --max-depth=1 -- \"$1\"", listOf(folder), waiting) { text ->
            text.substringBefore('\t').toLongOrNull()?.let { found += text.substringAfterLast('/') to it }
            true
        }
        // The last one is the folder itself.
        return found.dropLast(1).toMap()
    }

    /**
     * What has [name] in its own, in [folder] and in all those inside, but for the snapshots and what Docker keeps to itself.
     *
     * @param most how many are enough.
     */
    fun find(folder: String, name: String, most: Int, waiting: () -> Unit): List<NasFile> {
        // What is typed is not a pattern.
        val pattern = "*" + name.replace(Regex("[\\\\*?\\[\\]]")) { "\\" + it.value } + "*"
        val found = mutableListOf<NasFile>()
        each("find \"$1\" -mindepth 1 \\( -name .zfs -o -name .ix-apps \\) -prune -o -iname \"$2\" -printf \"%y %s %T@ %P\\0\"", listOf(folder, pattern), waiting) { text ->
            val parts = text.split(' ', limit = 4)
            if (parts.size == 4) found += NasFile("$folder/${parts[3]}", parts[0] == "d", parts[0] == "l", parts[1].toLongOrNull() ?: 0, parts[2].substringBefore('.').toLongOrNull() ?: 0)
            found.size < most
        }
        return found
    }

    /**
     * Runs something that may take long, and gives each thing it writes, ended by a zero byte, as it comes.
     *
     * @param values its `$1`, `$2`…
     * @param found whether to go on.
     */
    private fun each(command: String, values: List<String>, waiting: () -> Unit, found: (String) -> Boolean) {
        val session = connection.openSession()
        var process: String? = null
        try {
            val quoted = values.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
            session.execCommand("sh -c 'echo \"nas-manager $$\"; exec $command 2>/dev/null' sh $quoted".oneByteEach())
            val output = session.stdout
            val piece = ByteArrayOutputStream()
            while (true) {
                val state = session.waitForCondition(ChannelCondition.STDOUT_DATA or ChannelCondition.EOF, 500)
                while (output.available() > 0) {
                    val byte = output.read()
                    if (byte != (if (process == null) '\n'.code else 0)) {
                        piece.write(byte)
                        continue
                    }
                    val text = piece.toString("UTF-8")
                    piece.reset()
                    if (process == null) {
                        if (text.startsWith("nas-manager ")) process = text.substringAfter(' ')
                    } else if (!found(text)) {
                        runCatching { stop(process, session) }
                        return
                    }
                }
                if (state and ChannelCondition.EOF != 0 && output.available() == 0) break
                waiting()
            }
            if (process == null) throw NoCommandsException()
        } catch (e: CancellationException) {
            process?.let { id -> runCatching { stop(id, session) } }
            throw e
        } finally {
            session.close()
        }
    }

    private fun ended(code: String, problem: String) {
        if (code == "0") return
        if (code == "3") throw OriginalLeftException(problem)
        val reason = when {
            "Permission denied" in problem || "Operation not permitted" in problem -> FileException.Reason.Denied
            "No such file" in problem -> FileException.Reason.Missing
            else -> FileException.Reason.Other
        }
        throw FileException(reason, problem)
    }

    /** Closing the connection would not do it. */
    private fun stop(process: String, copying: Session) {
        val session = connection.openSession()
        try {
            session.execCommand("kill $process")
            session.waitForCondition(ChannelCondition.EOF, 3_000)
        } finally {
            session.close()
        }
        // Until it has cleaned up.
        copying.waitForCondition(ChannelCondition.EOF, 3_000)
    }

    /** With all it has inside. [cancelled] is asked before each one. */
    fun delete(file: NasFile, cancelled: () -> Boolean = { false }) {
        if (cancelled()) throw CancellationException()
        if (!file.folder || file.link) return answered { sftp.rm(file.path) }
        list(file.path).forEach { delete(it, cancelled) }
        answered { sftp.rmdir(file.path) }
    }

    /** @param progress gets the bytes that are done, and ends the download by throwing. */
    fun download(path: String, output: OutputStream, progress: (Long) -> Unit) = answered {
        parallel({ it.openFileRO(path) }) { pool, clients ->
            val pending = ArrayDeque<Future<ByteArray>>()
            var asked = 0L
            var done = 0L
            while (true) {
                while (pending.size < WORKERS) {
                    val from = asked
                    pending += pool.submit<ByteArray> { clients.borrow { (client, handle) -> client.readFully(handle, from) } }
                    asked += BLOCK
                }
                val block = pending.removeFirst().result()
                output.write(block)
                done += block.size
                progress(done)
                if (block.size < BLOCK) break
            }
        }
    }

    /** To a name that is not in use. Until it is whole it has another one, and if it fails it leaves nothing behind. */
    fun upload(input: InputStream, path: String, progress: (Long) -> Unit) {
        val partial = "${path.substringBeforeLast('/')}/.${path.substringAfterLast('/')}.part"
        try {
            answered {
                sftp.closeFile(sftp.createFileTruncate(partial))
                parallel({ it.openFileRW(partial) }) { pool, clients ->
                    val pending = ArrayDeque<Future<*>>()
                    var done = 0L
                    while (true) {
                        val block = input.readBlock()
                        val from = done
                        if (block.isNotEmpty()) {
                            pending += pool.submit { clients.borrow { (client, handle) -> client.writeFully(handle, from, block) } }
                            done += block.size
                        }
                        while (pending.size >= (if (block.size < BLOCK) 1 else WORKERS)) pending.removeFirst().result()
                        progress(done)
                        if (block.size < BLOCK) break
                    }
                }
                sftp.mv(partial, path)
            }
        } catch (e: Throwable) {
            runCatching { sftp.rm(partial) }
            throw e
        }
    }

    /** All of it, for files of up to [limit] bytes. */
    fun read(path: String, limit: Int): ByteArray = answered {
        val handle = sftp.openFileRO(path)
        try {
            val read = ByteArrayOutputStream()
            do {
                val block = sftp.readFully(handle, read.size().toLong())
                read.write(block)
                if (read.size() > limit) throw FileTooBigException()
            } while (block.size == BLOCK)
            read.toByteArray()
        } finally {
            runCatching { sftp.closeFile(handle) }
        }
    }

    /**
     * Changes what a file has. It is the same file, so that it keeps its owner and its permissions.
     *
     * @param expected what it had, so as not to lose what another changed meanwhile, or null to write it anyway.
     */
    fun write(path: String, content: ByteArray, expected: ByteArray?) {
        if (expected != null) {
            val now = try {
                read(path, expected.size)
            } catch (_: FileTooBigException) {
                throw FileChangedException()
            }
            if (!now.contentEquals(expected)) throw FileChangedException()
        }
        // The new content goes first to another file: if there is no room for it, the good one is not touched, and if the
        // connection is lost halfway, it is there whole.
        val spare = "${path.substringBeforeLast('/')}/.${path.substringAfterLast('/')}.new"
        val kept = try {
            answered {
                sftp.closeFile(sftp.createFileTruncate(spare, SFTPv3FileAttributes().apply { permissions = 0b110_000_000 }))
                sftp.fill(spare, content)
            }
            true
        } catch (e: FileException) {
            runCatching { sftp.rm(spare) }
            // The file may be theirs, and the folder not.
            if (e.reason != FileException.Reason.Denied) throw e
            false
        }
        answered {
            try {
                sftp.fill(path, content)
            } catch (e: SFTPException) {
                if (kept) runCatching { sftp.rm(spare) }
                throw e
            }
            if (kept) sftp.rm(spare)
        }
    }

    private fun SFTPv3Client.fill(path: String, content: ByteArray) {
        val handle = openFileRW(path)
        try {
            writeFully(handle, 0, content)
            fsetstat(handle, SFTPv3FileAttributes().apply { size = content.size.toLong() })
        } finally {
            runCatching { closeFile(handle) }
        }
    }

    private class Worker(val client: SFTPv3Client, val handle: SFTPv3FileHandle) {
        operator fun component1() = client
        operator fun component2() = handle
    }

    private inline fun <T> BlockingQueue<Worker>.borrow(block: (Worker) -> T): T {
        val worker = take()
        return try {
            block(worker)
        } finally {
            add(worker)
        }
    }

    /** The library waits for each answer before asking again, which far from home is most of the time. So, several ask at once. */
    private fun parallel(open: (SFTPv3Client) -> SFTPv3FileHandle, work: (ExecutorService, BlockingQueue<Worker>) -> Unit) {
        val pool = Executors.newFixedThreadPool(WORKERS) { Thread(it, "sftp").apply { isDaemon = true } }
        val opened = mutableListOf<SFTPv3Client>()
        try {
            val workers = LinkedBlockingQueue<Worker>()
            repeat(WORKERS) {
                val client = client().also(opened::add)
                workers += Worker(client, open(client))
            }
            work(pool, workers)
        } finally {
            pool.shutdownNow()
            // Takes the open files with it.
            opened.forEach { runCatching { it.close() } }
        }
    }

    override fun close() {
        connection.close()
    }

    private fun <T> answered(block: () -> T): T = try {
        block()
    } catch (e: SFTPException) {
        val reason = when (e.serverErrorCode) {
            2 -> FileException.Reason.Missing
            3 -> FileException.Reason.Denied
            else -> FileException.Reason.Other
        }
        throw FileException(reason, e.serverErrorMessage ?: e.message.orEmpty())
    }

    companion object {
        private const val WORKERS = 6

        /** What each one asks for at a time. */
        private const val BLOCK = 256 * 1024

        /** The most that every server takes in a message. */
        private const val MESSAGE = 32_000

        /**
         * Gets the original, the name until it is whole, the final one, and "move" or "copy". It tells its process, how much
         * there is, how much is done, and how it ended. What else it writes are problems.
         *
         * Nothing of another dataset is deleted, even if it is inside.
         */
        private val COPY = """
            exec 2>&1
            export LC_ALL=C
            trap '' HUP PIPE
            c=
            end() { echo "end $1"; exit; }
            trap 'kill ${'$'}c 2>/dev/null; wait ${'$'}c; rm -rf -- "$2"; end 4' TERM
            echo "nas-manager $$"
            du -sb -- "$1" 2>/dev/null | sed 's/^\([0-9]*\).*/total \1/;q' &
            cp -RP --preserve=timestamps -- "$1" "$2" &
            c=$!
            s=0.2
            while sleep ${'$'}s; kill -0 ${'$'}c 2>/dev/null; do
                s=1
                du -sb -- "$2" 2>/dev/null | sed 's/^\([0-9]*\).*/done \1/;q'
            done
            wait ${'$'}c || { rm -rf -- "$2"; end 1; }
            trap '' TERM
            if [ -e "$3" ] || [ -L "$3" ]; then rm -rf -- "$2"; echo "File exists"; end 2; fi
            mv -T -- "$2" "$3" || { rm -rf -- "$2"; end 1; }
            if [ "$4" = move ]; then rm -rf --one-file-system -- "$1" || end 3; fi
            end 0
        """.trimIndent()

        /** Blocks. Same parameters as [SshShell.connect]. */
        fun connect(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?): SshFiles =
            openSsh(host, port, username, auth, confirmedFingerprint, ::SshFiles)

        private fun SFTPv3Client.readFully(handle: SFTPv3FileHandle, from: Long): ByteArray {
            val block = ByteArray(BLOCK)
            var size = 0
            while (size < BLOCK) {
                val count = read(handle, from + size, block, size, minOf(MESSAGE, BLOCK - size))
                if (count <= 0) break
                size += count
            }
            return if (size == BLOCK) block else block.copyOf(size)
        }

        private fun SFTPv3Client.writeFully(handle: SFTPv3FileHandle, from: Long, block: ByteArray) {
            for (start in block.indices step MESSAGE) write(handle, from + start, block, start, minOf(MESSAGE, block.size - start))
        }

        private fun InputStream.readBlock(): ByteArray {
            val block = ByteArray(BLOCK)
            var size = 0
            while (size < BLOCK) size += read(block, size, BLOCK - size).takeIf { it >= 0 } ?: break
            return if (size == BLOCK) block else block.copyOf(size)
        }

        private fun <T> Future<T>.result(): T = try {
            get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}
