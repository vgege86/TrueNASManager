package com.vgege.nasmanager.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Server(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 443,
    val username: String,
    val apiKey: String,
    val certificateSha256: String? = null,
    /** Another way to get to it, such as that of a VPN, or nothing. */
    val otherHost: String = "",
    val otherPort: Int = 443,
    /** Null while it is the same as the first one. */
    val otherCertificateSha256: String? = null,
    val readOnly: Boolean = false,
    val ssh: SshConfig = SshConfig(),
    /** Whether to tell of its alerts without the app being open. */
    val notify: Boolean = false,
    /** And whether also of the apps that can be updated. */
    val notifyUpdates: Boolean = true,
    /** Whether to look each day, through SSH, at the health of its disks. */
    val watchDisks: Boolean = false,
    /** Of its network cards, learnt while it is on, to turn it on. */
    val macs: List<String> = emptyList(),
)

/** From one hour of the day to another, which may be of the next day. */
@Serializable
data class Quiet(val from: Int = 23, val to: Int = 8) {
    fun covers(hour: Int) = if (from <= to) hour in from until to else hour >= from || hour < to
}

@Serializable
data class SshConfig(
    val username: String = "",
    val port: Int = 22,
    val password: String = "",
    val privateKey: String = "",
    val publicKey: String = "",
    val useKey: Boolean = false,
    val hostFingerprint: String? = null,
) {
    val ready get() = username.isNotBlank() && (if (useKey) privateKey else password).isNotEmpty()
}

@Serializable
enum class Theme { SYSTEM, LIGHT, DARK }

/** What the apps of a NAS are sorted by. */
enum class AppSort { NAME, CPU, MEMORY, DISK, NETWORK }

/** What the files of a folder are sorted by. */
enum class FileSort { NAME, DATE, SIZE }

/** What the dashboard is made of. */
enum class Card { CPU, MEMORY, TRAFFIC, STORAGE, UPS, SYSTEM }

@Serializable
data class AppState(
    val servers: List<Server> = emptyList(),
    val selectedId: String? = null,
    val lock: Boolean = false,
    val snippets: List<String> = listOf("zpool status", "zfs list", "htop", "df -h", "docker ps"),
    val theme: Theme = Theme.SYSTEM,
    val fahrenheit: Boolean = false,
    /** Of the text of the consoles, in sp. */
    val consoleSize: Int = CONSOLE_SIZE,
    /** Whether the phone stays on while a console is on screen. */
    val keepAwake: Boolean = false,
    /** Whether others, such as the list of recent apps, cannot see what is on screen. */
    val hidden: Boolean = false,
    /** Whether the datasets are shown all in a tree instead of by levels. */
    val datasetTree: Boolean = false,
    val appSort: AppSort = AppSort.NAME,
    val fileSort: FileSort = FileSort.NAME,
    /** Whether to download the pictures of the apps, which are not in the NAS. Null until the user says. */
    val appIcons: Boolean? = null,
    /** Whether the dashboard has only the figures. */
    val compact: Boolean = false,
    /** Those of the dashboard, in their order. */
    val cards: List<Card> = Card.entries,
    /** Whether to use the colours Android takes from the wallpaper instead of those of the app. */
    val phoneColours: Boolean = false,
    /** When only what is serious may be notified, or null for never. */
    val quiet: Quiet? = null,
    /** Whether to tell on Mondays how each NAS with notifications is doing. */
    val weekly: Boolean = false,
    /** Whether to ask GitHub, once a day, if there is a newer version of the app. */
    val updates: Boolean = false,
    /** The last day it was asked, and the version there was. */
    val updatesDay: Long = 0,
    val latest: String? = null,
    /** The one the user does not want to hear about any more. */
    val skipped: String? = null,
) {
    val selected get() = servers.find { it.id == selectedId } ?: servers.firstOrNull()

    companion object {
        const val CONSOLE_SIZE = 11
    }
}

/** Everything the app remembers, in one file encrypted with a key held by the Android Keystore. */
class Store(context: Context, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(context.filesDir, "state.bin"))
    private val writing = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    /** True when saved data existed but could not be read, for instance after the Keystore was reset. */
    var lostData = false
        private set

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    fun update(change: (AppState) -> AppState) {
        _state.update(change)
        scope.launch(Dispatchers.IO) {
            // Always writes the latest state, so the order in which these run does not matter.
            writing.withLock { save(_state.value) }
        }
    }

    fun updateServer(id: String, change: (Server) -> Server) = update { state ->
        state.copy(servers = state.servers.map { if (it.id == id) change(it) else it })
    }

    private fun load(): AppState {
        if (!file.baseFile.exists()) return AppState()
        return try {
            val bytes = file.readFully()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            json.decodeFromString(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString())
        } catch (_: Exception) {
            lostData = true
            AppState()
        }
    }

    private fun save(state: AppState) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(json.encodeToString(state).encodeToByteArray())
        val stream = file.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private companion object {
        const val ALIAS = "state"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
