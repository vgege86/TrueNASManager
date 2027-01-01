package com.vgege.nasmanager.mock

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.shell.ProcessShellFactory
import org.apache.sshd.sftp.server.SftpSubsystemFactory

/** The files of the pretend NAS, in a temporary folder. */
class MockSsh(host: String = "127.0.0.1", port: Int = 0) : AutoCloseable {
    val root: Path = Files.createTempDirectory("mock-nas")
    @Volatile var refuseCommands = false
    private val server = SshServer.setUpDefaultServer().apply {
        this.host = host
        this.port = port
        keyPairProvider = KeyPairProvider.wrap(KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair())
        setPasswordAuthenticator { user, password, _ -> user == MockNas.USERNAME && password == PASSWORD }
        subsystemFactories = listOf(SftpSubsystemFactory())
        // By the shell of this computer, where the files are elsewhere.
        commandFactory = CommandFactory { channel, command ->
            val local = if (refuseCommands) "echo 'Not a shell'; exit 1" else command.replace("'/mnt/", "'$root/mnt/")
            ProcessShellFactory(local, listOf(local)).createShell(channel)
        }
        fileSystemFactory = VirtualFileSystemFactory(root)
    }
    val port get() = server.port

    init {
        val photos = Files.createDirectories(root.resolve("mnt/tank/fotos/2024"))
        Files.write(photos.resolve("playa.jpg"), ByteArray(3_000_000) { (it * 31).toByte() })
        Files.writeString(photos.resolveSibling("notas.txt"), "Hola\n")
        Files.writeString(photos.resolveSibling(".oculto"), "")
        Files.createDirectories(root.resolve("mnt/backup"))
        server.start()
    }

    override fun close() {
        server.stop(true)
        root.toFile().deleteRecursively()
    }

    companion object {
        const val PASSWORD = "demo"
    }
}
