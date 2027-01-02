package com.vgege.nasmanager.core.ssh

import com.trilead.ssh2.ChannelCondition
import com.trilead.ssh2.Connection
import java.io.IOException

/**
 * What a command writes when run as root, with the password of the user if sudo asks for it. Null if it may not be.
 *
 * @param done whether that is what it writes once it has run.
 */
internal fun asRoot(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, command: String, done: (String) -> Boolean): String? =
    openSsh(host, port, username, auth, confirmedFingerprint) { connection ->
        try {
            val first = connection.run(if (username == "root") command else "sudo -n $command", null)
            val password = (auth as? SshAuth.Password)?.password
            val answer = if (done(first) || username == "root" || password == null) first else connection.run("sudo -S -p '' $command", password)
            answer.takeIf(done)
        } finally {
            connection.close()
        }
    }

/** What it writes, whatever the code it ends with, which some use to tell of other things. */
private fun Connection.run(command: String, input: String?): String {
    val session = openSession()
    try {
        session.execCommand(command)
        if (input != null) session.stdin.write((input + "\n").encodeToByteArray())
        session.stdin.close()
        val output = java.io.ByteArrayOutputStream()
        val deadline = System.nanoTime() + 60_000_000_000
        while (true) {
            val state = session.waitForCondition(ChannelCondition.STDOUT_DATA or ChannelCondition.EOF, 1_000)
            while (session.stdout.available() > 0) output.write(session.stdout.read())
            // Unread, it would fill up and hold the command.
            while (session.stderr.available() > 0) session.stderr.read()
            if (state and ChannelCondition.EOF != 0 && session.stdout.available() == 0) return output.toString("UTF-8")
            if (System.nanoTime() > deadline) throw IOException("No answer to the command")
        }
    } finally {
        session.close()
    }
}
