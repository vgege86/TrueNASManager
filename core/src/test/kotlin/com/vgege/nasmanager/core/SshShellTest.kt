package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.SshAuth
import com.vgege.nasmanager.core.ssh.SshAuthException
import com.vgege.nasmanager.core.ssh.SshKeys
import com.vgege.nasmanager.core.ssh.SshShell
import org.apache.sshd.common.config.keys.AuthorizedKeyEntry
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyPairGenerator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SshShellTest {
    private val key = SshKeys.generate("test")
    private val environment = java.util.concurrent.ConcurrentHashMap<String, String>()
    private lateinit var server: SshServer

    @Before
    fun setUp() {
        val authorized = AuthorizedKeyEntry.parseAuthorizedKeyEntry(key.publicLine).resolvePublicKey(null, null)
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            keyPairProvider = KeyPairProvider.wrap(
                KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair(),
            )
            setPasswordAuthenticator { user, password, _ -> user == "admin" && password == "secret" }
            setPublickeyAuthenticator { user, offered, _ ->
                user == "admin" && KeyUtils.compareKeys(offered, authorized)
            }
            setShellFactory { EchoShell() }
            start()
        }
    }

    @After
    fun tearDown() = server.stop(true)

    private fun connect(auth: SshAuth, fingerprint: String?) =
        SshShell.connect("127.0.0.1", server.port, "admin", auth, fingerprint, columns = 100, rows = 30)

    private fun fingerprint(): String = try {
        connect(SshAuth.Password("secret"), null).close()
        throw AssertionError("Host key should need confirmation")
    } catch (e: HostKeyException) {
        assertFalse(e.changed)
        e.fingerprint
    }

    private fun converse(auth: SshAuth) {
        val shell = connect(auth, fingerprint())
        val output = StringBuffer()
        val closed = CountDownLatch(1)
        shell.start({ data, count -> output.append(String(data, 0, count)) }, closed::countDown)
        shell.write("hola\n".toByteArray())
        shell.write("q".toByteArray())
        assertTrue(closed.await(10, TimeUnit.SECONDS))
        assertEquals("hola\n", output.toString())
        assertEquals("xterm-256color", environment["TERM"])
        assertEquals("100", environment["COLUMNS"])
        shell.write("late".toByteArray())
    }

    @Test
    fun `password session`() = converse(SshAuth.Password("secret"))

    @Test
    fun `generated key session`() = converse(SshAuth.PrivateKey(key.privatePem))

    @Test(expected = SshAuthException::class)
    fun `wrong password`() {
        connect(SshAuth.Password("nope"), fingerprint())
    }

    @Test
    fun `changed host key is refused`() {
        try {
            connect(SshAuth.Password("secret"), "SHA256:other")
            fail()
        } catch (e: HostKeyException) {
            assertTrue(e.changed)
        }
    }

    /** Echoes until it reads a "q". */
    private inner class EchoShell : Command {
        private lateinit var input: InputStream
        private lateinit var output: OutputStream
        private lateinit var exit: ExitCallback

        override fun setInputStream(stream: InputStream) { input = stream }
        override fun setOutputStream(stream: OutputStream) { output = stream }
        override fun setErrorStream(stream: OutputStream) = Unit
        override fun setExitCallback(callback: ExitCallback) { exit = callback }

        override fun start(channel: ChannelSession, env: Environment) {
            environment.putAll(env.env)
            Thread {
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || byte == 'q'.code) break
                    output.write(byte)
                    output.flush()
                }
                exit.onExit(0)
            }.start()
        }

        override fun destroy(channel: ChannelSession) = Unit
    }
}
