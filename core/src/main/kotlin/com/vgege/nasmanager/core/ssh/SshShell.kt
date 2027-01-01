package com.vgege.nasmanager.core.ssh

import com.trilead.ssh2.Connection
import com.trilead.ssh2.InteractiveCallback
import com.trilead.ssh2.ServerHostKeyVerifier
import com.trilead.ssh2.Session
import com.trilead.ssh2.crypto.OpenSSHKeyEncoder
import com.trilead.ssh2.crypto.PEMDecoder
import com.trilead.ssh2.crypto.PublicKeyUtils
import com.trilead.ssh2.crypto.keys.Ed25519KeyPairGenerator
import com.trilead.ssh2.crypto.keys.Ed25519Provider
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

sealed interface SshAuth {
    class Password(val password: String) : SshAuth
    class PrivateKey(val pem: String) : SshAuth
}

/** The server's identity is not the one the user confirmed. */
class HostKeyException(val fingerprint: String, val algorithm: String, val changed: Boolean) :
    Exception("Unconfirmed host key $fingerprint")

class SshAuthException : IOException("SSH authentication failed")

class GeneratedKey(val privatePem: String, val publicLine: String)

object SshKeys {
    fun generate(comment: String): GeneratedKey {
        Ed25519Provider.insertIfNeeded()
        val pair = Ed25519KeyPairGenerator().generateKeyPair()
        return GeneratedKey(
            OpenSSHKeyEncoder.exportOpenSSH(pair.private, pair.public, comment),
            PublicKeyUtils.toAuthorizedKeysFormat(pair.public, comment),
        )
    }

    /** Same format as `ssh-keygen -l`, so it can be compared with what the server prints. */
    fun fingerprint(blob: ByteArray): String = "SHA256:" + Base64.getEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))
}

/** For what the library writes with one byte for each character, which breaks any that is not in English. */
internal fun String.oneByteEach() = String(encodeToByteArray(), Charsets.ISO_8859_1)

/** An interactive shell on another machine. No method blocks, so all may be called from the UI thread. */
interface RemoteShell {
    /** Starts delivering output. [onClosed] is called once, after the last output. */
    fun start(onOutput: (ByteArray, Int) -> Unit, onClosed: () -> Unit)
    fun write(data: ByteArray)
    fun resize(columns: Int, rows: Int)
    fun close()
}

class SshShell private constructor(private val connection: Connection, private val session: Session) : RemoteShell {
    private val writer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "ssh-writer").apply { isDaemon = true }
    }

    override fun start(onOutput: (ByteArray, Int) -> Unit, onClosed: () -> Unit) {
        writer.scheduleWithFixedDelay({ quietly { connection.sendIgnorePacket() } }, 30, 30, TimeUnit.SECONDS)
        thread(name = "ssh-reader", isDaemon = true) {
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val count = session.stdout.read(buffer)
                    if (count < 0) break
                    if (count > 0) onOutput(buffer, count)
                }
            } catch (_: IOException) {
                // The connection dropped: reported through onClosed like a normal exit.
            } finally {
                close()
                onClosed()
            }
        }
    }

    override fun write(data: ByteArray) = submit {
        session.stdin.write(data)
        session.stdin.flush()
    }

    override fun resize(columns: Int, rows: Int) = submit { session.resizePTY(columns, rows, 0, 0) }

    override fun close() {
        writer.shutdownNow()
        // Closing may write to the network, which Android forbids on the UI thread.
        thread(isDaemon = true) {
            session.close()
            connection.close()
        }
    }

    private fun submit(block: () -> Unit) {
        if (!writer.isShutdown) runCatching { writer.execute { quietly(block) } }
    }

    private fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            connection.close()
        }
    }

    companion object {
        /** Blocks. @param confirmedFingerprint identity the user confirmed earlier, or null on first use. */
        fun connect(
            host: String,
            port: Int,
            username: String,
            auth: SshAuth,
            confirmedFingerprint: String?,
            columns: Int = 80,
            rows: Int = 24,
        ): SshShell = openSsh(host, port, username, auth, confirmedFingerprint) { connection ->
            val session = connection.openSession()
            session.requestPTY("xterm-256color", columns, rows, 0, 0, null)
            session.startShell()
            SshShell(connection, session)
        }
    }
}

/** Blocks. Connects, checks who the server is, and logs in. */
internal fun <T> openSsh(
    host: String,
    port: Int,
    username: String,
    auth: SshAuth,
    confirmedFingerprint: String?,
    use: (Connection) -> T,
): T {
    Ed25519Provider.insertIfNeeded()
    val connection = Connection(host, port)
    var rejected: HostKeyException? = null
    val verifier = ServerHostKeyVerifier { _, _, algorithm, key ->
        val actual = SshKeys.fingerprint(key)
        val ok = actual == confirmedFingerprint
        if (!ok) rejected = HostKeyException(actual, algorithm, changed = confirmedFingerprint != null)
        ok
    }
    try {
        connection.connect(verifier, 10_000, 20_000)
        if (!authenticate(connection, username, auth)) throw SshAuthException()
        return use(connection)
    } catch (e: Exception) {
        connection.close()
        throw rejected ?: e
    }
}

private fun authenticate(connection: Connection, username: String, auth: SshAuth): Boolean = when (auth) {
    is SshAuth.PrivateKey ->
        connection.authenticateWithPublicKey(username, PEMDecoder.decode(auth.pem.toCharArray(), null))

    is SshAuth.Password -> when {
        connection.isAuthMethodAvailable(username, "password") ->
            connection.authenticateWithPassword(username, auth.password)

        connection.isAuthMethodAvailable(username, "keyboard-interactive") ->
            connection.authenticateWithKeyboardInteractive(
                username,
                InteractiveCallback { _, _, count, _, echo ->
                    Array(count) { if (echo[it]) "" else auth.password.oneByteEach() }
                },
            )

        else -> false
    }
}
