package com.vgege.nasmanager.core.ssh

import java.io.IOException

/** Whether a network card can turn on the NAS, and whether it will. The BIOS also has a say, which cannot be read. */
data class WakeCard(val supported: Boolean, val on: Boolean)

/** The user may not run ethtool. */
class WakeDeniedException : IOException("Not allowed to run ethtool")

private val CARD = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

/** What leaves it on. It is forgotten when the NAS restarts, so it has to be run each time. */
fun wakeCommand(card: String) = "/usr/sbin/ethtool -s $card wol g"

/** Blocks. */
fun readWake(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, card: String): WakeCard {
    // It goes in a command, and comes from elsewhere.
    require(CARD.matches(card)) { "Not a network card: $card" }
    // Without being root it answers, but leaves this out.
    return parseWake(asRoot(host, port, username, auth, confirmedFingerprint, "/usr/sbin/ethtool $card") { "Settings for" in it } ?: throw WakeDeniedException())
}

/** Blocks. Until the NAS restarts. */
fun enableWake(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, card: String) {
    require(CARD.matches(card)) { "Not a network card: $card" }
    asRoot(host, port, username, auth, confirmedFingerprint, wakeCommand(card) + " && echo done") { "done" in it } ?: throw WakeDeniedException()
}

internal fun parseWake(text: String): WakeCard {
    fun line(name: String) = text.lineSequence().map { it.trim() }.find { it.startsWith("$name:") }?.substringAfter(':')?.trim().orEmpty()
    return WakeCard(supported = 'g' in line("Supports Wake-on"), on = 'g' in line("Wake-on"))
}
