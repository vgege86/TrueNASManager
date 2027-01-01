package com.vgege.nasmanager.core.ssh

import com.trilead.ssh2.Connection
import com.trilead.ssh2.SFTPException
import com.trilead.ssh2.SFTPv3Client
import com.trilead.ssh2.SFTPv3FileHandle
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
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
