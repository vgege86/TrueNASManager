package com.vgege.nasmanager.data

import com.vgege.nasmanager.R
import com.vgege.nasmanager.tr
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What goes from one phone to another. */
@Serializable
data class Backup(val servers: List<Server>, val snippets: List<String> = emptyList())

class BackupException(message: String) : Exception(message)

/** How it is written: everything but how to get to the key is encrypted, since it opens each NAS. */
@Serializable
private data class Envelope(val format: String, val version: Int, val iterations: Int, val salt: String, val iv: String, val data: String)

private const val FORMAT = "nas-manager-backup"
private const val VERSION = 1

/** Makes trying passwords slow. What OWASP recommends for this function. */
private const val ITERATIONS = 600_000
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private val json = Json { ignoreUnknownKeys = true }

const val BACKUP_PASSWORD_MIN = 8

private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
    val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
    return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
}

/** Takes a second or two. */
fun sealBackup(backup: Backup, password: String): String {
    val random = SecureRandom()
    val salt = ByteArray(16).also(random::nextBytes)
    val iv = ByteArray(12).also(random::nextBytes)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
    val data = cipher.doFinal(json.encodeToString(backup).encodeToByteArray())
    val base64 = Base64.getEncoder()
    return Json.encodeToString(
        Envelope(FORMAT, VERSION, ITERATIONS, base64.encodeToString(salt), base64.encodeToString(iv), base64.encodeToString(data)),
    )
}

private fun envelope(text: String): Envelope {
    val envelope = try {
        json.decodeFromString<Envelope>(text)
    } catch (_: IllegalArgumentException) {
        null
    }
    // An absurd number of rounds would hang the phone.
    if (envelope?.format != FORMAT || envelope.iterations !in 1..10_000_000) throw BackupException(tr(R.string.this_file_is_not_a_backup))
    if (envelope.version > VERSION) throw BackupException(tr(R.string.this_backup_is_from_a_newer))
    return envelope
}

/** Fails if it is something else, before asking for a password. */
fun checkBackup(text: String) {
    envelope(text)
}

/** Takes a second or two. */
fun openBackup(text: String, password: String): Backup {
    val envelope = envelope(text)
    return try {
        val base64 = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val key = key(password, base64.decode(envelope.salt), envelope.iterations)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, base64.decode(envelope.iv)))
        json.decodeFromString<Backup>(cipher.doFinal(base64.decode(envelope.data)).decodeToString())
    } catch (_: GeneralSecurityException) {
        throw BackupException(tr(R.string.the_password_is_wrong_or_the))
    } catch (_: IllegalArgumentException) {
        throw BackupException(tr(R.string.the_file_is_damaged))
    }
}

/** Adds what a backup has. Those already here, even if added by hand, are replaced and not repeated. */
fun AppState.restore(backup: Backup): AppState {
    val merged = servers.toMutableList()
    for (server in backup.servers) {
        val index = merged.indexOfFirst { it.id == server.id }.takeIf { it >= 0 }
            ?: merged.indexOfFirst { it.host.equals(server.host, ignoreCase = true) && it.port == server.port && it.username == server.username }
        // Each phone has its own say on notifications, and has to be given permission for them.
        if (index >= 0) merged[index] = server.copy(id = merged[index].id, notify = merged[index].notify) else merged += server.copy(notify = false)
    }
    return copy(servers = merged, selectedId = selectedId ?: backup.servers.firstOrNull()?.id, snippets = (snippets + backup.snippets).distinct())
}
