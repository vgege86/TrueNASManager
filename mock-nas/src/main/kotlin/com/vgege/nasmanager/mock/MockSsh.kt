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
    @Volatile private var testing = false
    @Volatile private var waking = false

    /** Whether sudo asks for the password, as it does unless told otherwise. */
    @Volatile var sudoAsks = true
    private val server = SshServer.setUpDefaultServer().apply {
        this.host = host
        this.port = port
        keyPairProvider = KeyPairProvider.wrap(KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair())
        setPasswordAuthenticator { user, password, _ -> user == MockNas.USERNAME && password == PASSWORD }
        subsystemFactories = listOf(SftpSubsystemFactory())
        // By the shell of this computer, where the files are elsewhere.
        commandFactory = CommandFactory { channel, command ->
            val local = if ("smartctl" in command) smartctl(command) else if ("ethtool" in command) ethtool(command) else if (refuseCommands) "echo 'Not a shell'; exit 1" else command.replace(Regex("'/mnt(?=[/'])")) { "'$root/mnt" }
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

    /** As that of a disk with a few damaged sectors. It ends with a code other than 0 to tell of them. */
    private fun smartctl(command: String): String {
        val test = Regex("-t (short|long)|-X").find(command)?.value
        val refused = testing && test?.startsWith("-t") == true
        val said = when {
            refused -> """{"smartctl": {"messages": [{"string": "Can't start self-test without aborting current test", "severity": "error"}], "exit_status": 4}}""".replace("'", "")
            test != null -> """{"smartctl": {"exit_status": 0}}"""
            testing -> SMART.replaceFirst("{", """{"ata_smart_data": {"self_test": {"status": {"value": 247, "remaining_percent": 70}, "polling_minutes": {"short": 2, "extended": 430}}}, """)
            else -> SMART.replaceFirst("{", """{"ata_smart_data": {"self_test": {"status": {"value": 0, "passed": true}, "polling_minutes": {"short": 2, "extended": 430}}}, """)
        }
        // Asked without the password, it does not get to do it.
        if (test != null && ("sudo -S" in command || !sudoAsks)) testing = test != "-X"
        return asRoot(command, "printf '%s' '$said'; exit 64")
    }

    private fun ethtool(command: String): String {
        val on = "wol g" in command
        if (on && ("sudo -S" in command || !sudoAsks)) waking = true
        val said = "Settings for enp3s0:\\n\\tSpeed: 1000Mb/s\\n\\tSupports Wake-on: pumbg\\n\\tWake-on: ${if (waking) "g" else "d"}\\n"
        return asRoot(command, if (on) "echo done" else "printf '$said'")
    }

    private fun asRoot(command: String, answer: String): String {
        return when {
            "sudo -S" in command -> "read typed; if [ \"\$typed\" = $PASSWORD ]; then $answer; fi; exit 1"
            sudoAsks -> "echo 'sudo: a password is required' >&2; exit 1"
            else -> answer
        }
    }

    override fun close() {
        server.stop(true)
        root.toFile().deleteRecursively()
    }

    companion object {
        const val PASSWORD = "demo"

        const val SMART = """{"smartctl": {"version": [7, 4], "exit_status": 64}, "device": {"name": "/dev/sda", "protocol": "ATA"},
            "model_name": "WDC WD40EFPX", "smart_status": {"passed": true}, "power_on_time": {"hours": 31245}, "power_cycle_count": 87,
            "ata_smart_attributes": {"table": [
              {"id": 5, "name": "Reallocated_Sector_Ct", "value": 199, "raw": {"value": 8, "string": "8"}},
              {"id": 197, "name": "Current_Pending_Sector", "value": 200, "raw": {"value": 0, "string": "0"}},
              {"id": 198, "name": "Offline_Uncorrectable", "value": 200, "raw": {"value": 0, "string": "0"}},
              {"id": 199, "name": "UDMA_CRC_Error_Count", "value": 200, "raw": {"value": 2, "string": "2"}}]},
            "ata_smart_self_test_log": {"standard": {"table": [
              {"type": {"value": 1, "string": "Short offline"}, "lifetime_hours": 30000, "status": {"value": 0, "string": "Completed without error", "passed": true}}]}}}"""
    }
}
