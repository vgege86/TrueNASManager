package com.vgege.nasmanager.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val MOST_BYTES = 8_000_000
const val SOURCE = "https://github.com/vgege86/TrueNASManager"
private const val LATEST = "https://api.github.com/repos/vgege86/TrueNASManager/releases/latest"

/** Only for what the user has asked for: the rest stays between the phone and the NAS. Blocks. */
internal fun download(address: String): ByteArray {
    val connection = URL(address).openConnection() as? HttpsURLConnection ?: throw IOException("Not https")
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        // Otherwise it tells the model of the phone.
        connection.setRequestProperty("User-Agent", "NAS Manager")
        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
        return connection.inputStream.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                bytes.write(buffer, 0, read)
                if (bytes.size() > MOST_BYTES) throw IOException("Too big")
            }
            bytes.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}

/** The version of the app there is in GitHub, such as `1.5.0`, or null if it does not say. */
suspend fun latestVersion(): String? = withContext(Dispatchers.IO) {
    try {
        Json.parseToJsonElement(download(LATEST).decodeToString()).jsonObject["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v")
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** Whether one version comes after another. One that is not made of numbers does not. */
fun newer(version: String, than: String): Boolean {
    fun parts(text: String): List<Int>? = text.split('.').map { it.toIntOrNull() ?: return null }
    val (new, old) = (parts(version) ?: return false) to (parts(than) ?: return false)
    for (index in 0 until maxOf(new.size, old.size)) {
        val difference = (new.getOrNull(index) ?: 0) - (old.getOrNull(index) ?: 0)
        if (difference != 0) return difference > 0
    }
    return false
}
