package com.vgege.nasmanager

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.ssh.FileChangedException
import com.vgege.nasmanager.core.ssh.FileException
import com.vgege.nasmanager.core.ssh.FileTooBigException
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.SshAuth
import com.vgege.nasmanager.core.ssh.SshFiles
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SshConfig
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.NotTextException
import com.vgege.nasmanager.files.PhoneFolder
import com.vgege.nasmanager.files.TextEdit
import com.vgege.nasmanager.files.everything
import com.vgege.nasmanager.files.save
import com.vgege.nasmanager.files.textual
import com.vgege.nasmanager.files.writable
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.MockSsh
import com.vgege.nasmanager.ui.EditorScreen
import com.vgege.nasmanager.ui.EditorTab
import com.vgege.nasmanager.ui.FilesTab
import com.vgege.nasmanager.ui.NasTheme
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// With it, the pretend NAS and the app do not understand each other, both being here.
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], qualifiers = "es-w411dp-h891dp-xhdpi", application = TestApp::class)
class EditorTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val yaml = """
        services:
          jellyfin:
            image: jellyfin/jellyfin:10.9
            ports:
              - "8096:8096"
            volumes:
              - /mnt/tank/media:/media:ro
              - /mnt/tank/apps/jellyfin/config:/config
            restart: unless-stopped
    """.trimIndent() + "\n"

    private fun edit(text: String) = TextEdit("1", "/mnt/tank/apps/compose.yaml", text.encodeToByteArray())

    private fun show(content: @Composable () -> Unit) =
        compose.setContent { NasTheme(true) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    private fun save(name: String) = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use {
        compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
    }

    @Test
    fun writing() {
        val edit = edit(yaml)
        show { EditorScreen(edit, false, false, { done += "save" }) { done += "close" } }
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Volver").performClick()
        assertEquals(listOf("close"), done)

        tap("Buscar")
        compose.onNodeWithText("Texto que buscar").performTextInput("10.9")
        tap("Siguiente")
        compose.onNodeWithTag("text").performTextInput("10.10")
        compose.onNodeWithText("• compose.yaml").assertExists()
        save("editor")
        assertEquals(yaml.replace("10.9", "10.10"), edit.content().first)
        tap("Guardar")
        tap("Deshacer")
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        tap("Rehacer")
        compose.onNodeWithText("Guardar").assertIsEnabled()
        tap("Ajustar líneas")
        save("editor-sin-ajustar")

        compose.onNodeWithContentDescription("Volver").performClick()
        assertEquals(listOf("close", "save"), done)
        tap("Descartar")
        assertEquals(listOf("close", "save", "close"), done)
    }

    @Test
    fun onlyLooking() {
        show { EditorScreen(edit(yaml), false, true, {}) { done += "close" } }
        for (text in listOf("Guardar", "Deshacer")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithTag("text").assertExists()
    }

    @Test
    fun whatWasNotTouchedStaysAsItWas() {
        for (text in listOf("", "a", "a\nb\n", "a\r\nb\r\n", "a\r\nb\nc", "a\rb", "\uFEFFa\r\nñ 🙂\r\n", "\uFEFF")) {
            val edit = edit(text)
            assertFalse(edit.changed)
            assertEquals(text, edit.content().second.decodeToString())
        }
        val windows = edit("\uFEFFa\r\nb\r\n")
        windows.state.edit { append("c\n") }
        assertTrue(windows.changed)
        assertEquals("\uFEFFa\r\nb\r\nc\r\n", windows.content().second.decodeToString())
        // "ñ" as it was written before, and what is not text at all.
        for (bytes in listOf(byteArrayOf(0x61, 0xF1.toByte(), 0x6F), byteArrayOf(0x61, 0, 0x62))) {
            assertThrows(NotTextException::class.java) { TextEdit("1", "/a", bytes) }
        }
    }

    @Test
    fun finding() {
        val edit = edit("Uno dos uno\nTRES")
        fun next(words: String) = edit.find(words).let { found -> if (found) edit.state.selection.min else -1 }
        assertEquals(listOf(0, 8, 0), List(3) { next("uno") })
        assertEquals(12, next("tres"))
        assertEquals(-1, next("cuatro"))
        assertEquals(-1, next(""))
    }

    @Test
    fun whichAreText() {
        for (name in listOf("a.yaml", "B.YML", "x.conf", "a.xml", ".env", ".env.local", "Dockerfile", "crontab", "a.b.json")) assertTrue(name, textual(name))
        for (name in listOf("a.jpg", "a.mkv", "a.tar.gz", "a.db", "a.pdf")) assertFalse(name, textual(name))
    }

    /** With the pretend NAS, as the app does it. */
    private fun withNas(test: suspend (MockSsh, FileManager, Server) -> Unit) = MockSsh().use { nas ->
        val identity = assertThrows(HostKeyException::class.java) { SshFiles.connect("127.0.0.1", nas.port, MockNas.USERNAME, SshAuth.Password(MockSsh.PASSWORD), null) }
        val server = Server(
            id = "1", name = "NAS", host = "127.0.0.1", username = "u", apiKey = "k",
            ssh = SshConfig(port = nas.port, username = MockNas.USERNAME, password = MockSsh.PASSWORD, hostFingerprint = identity.fingerprint),
        )
        val manager = FileManager(ApplicationProvider.getApplicationContext(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
        runBlocking { test(nas, manager, server) }
        manager.release()
    }

    private fun MockSsh.real(path: String) = root.resolve(path.drop(1))

    @Test
    fun editingOnTheNas() = withNas { nas, manager, server ->
        val file = manager.list(server, "/mnt/tank/fotos").single { it.name == "notas.txt" }
        manager.edit(server, file)
        val edit = manager.edit.value!!
        edit.state.edit { append("Adiós\n") }
        manager.save(server, edit)
        assertFalse(edit.changed)
        assertEquals("Hola\nAdiós\n", Files.readString(nas.real(file.path)))

        edit.state.edit { append("Yo\n") }
        Files.writeString(nas.real(file.path), "Otro\n")
        assertTrue(runCatching { manager.save(server, edit) }.exceptionOrNull() is FileChangedException)
        assertTrue(edit.changed)
        assertTrue(runCatching { manager.save(server.copy(readOnly = true), edit, anyway = true) }.exceptionOrNull() is ReadOnlyException)
        assertEquals("Otro\n", Files.readString(nas.real(file.path)))
        manager.save(server, edit, anyway = true)
        assertEquals("Hola\nAdiós\nYo\n", Files.readString(nas.real(file.path)))
        assertTrue(runCatching { manager.edit(server, file.copy(size = 10_000_000)) }.exceptionOrNull() is FileTooBigException)
        manager.closeEdit()
        assertNull(manager.edit.value)
    }

    @Test
    fun aFileComesBackFromASnapshot() = withNas { nas, manager, server ->
        val snapshot = "/mnt/tank/fotos/.zfs/snapshot/auto-1"
        Files.createDirectories(nas.real("$snapshot/viajes/2023"))
        Files.writeString(nas.real("$snapshot/notas.txt"), "Antes\n")
        Files.writeString(nas.real("$snapshot/viajes/2023/ruta.txt"), "Norte\n")
        suspend fun recover(folder: String) {
            manager.recover(server, manager.list(server, folder).filter { !it.folder }, folder)
            assertEquals(false, manager.transfer.first { it?.result != null }!!.failed)
            manager.dismiss()
        }
        recover(snapshot)
        assertEquals("what there is now stays", "Hola\n", Files.readString(nas.real("/mnt/tank/fotos/notas.txt")))
        assertEquals("Antes\n", Files.readString(nas.real("/mnt/tank/fotos/notas (1).txt")))
        // Its folders were deleted too.
        recover("$snapshot/viajes/2023")
        assertEquals("Norte\n", Files.readString(nas.real("/mnt/tank/fotos/viajes/2023/ruta.txt")))
        manager.recover(server, manager.list(server, "/mnt/tank/fotos"), "/mnt/tank/fotos")
        assertNull("only from a snapshot", manager.transfer.value)
        assertFalse(writable(snapshot))
        assertFalse(writable("/mnt/tank/fotos/.zfs"))
        assertTrue(writable("/mnt/tank/.zfsnotas"))
        assertTrue(manager.sizes(server, "/mnt/tank/fotos").getValue("viajes") > 0)
    }

    @Test
    fun aChangeOfAnotherIsAskedAbout() = withNas { nas, manager, server ->
        val file = manager.list(server, "/mnt/tank/fotos").single { it.name == "notas.txt" }
        manager.edit(server, file)
        show { EditorTab(server, manager) }
        compose.onNodeWithTag("text").performTextReplacement("Mío")
        Files.writeString(nas.real(file.path), "Otro")
        fun wait(condition: () -> Boolean) = compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
        tap("Guardar")
        wait { compose.onAllNodes(hasText("Guardar lo mío")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Otro", Files.readString(nas.real(file.path)))
        tap("Guardar lo mío")
        wait { Files.readString(nas.real(file.path)) == "Mío" && !manager.edit.value!!.changed }
        compose.onNodeWithContentDescription("Volver").performClick()
        compose.onNodeWithTag("text").assertDoesNotExist()
    }

    @Test
    fun theFolderIsStillThereAfterConnectingAgain() = withNas { _, manager, server ->
        val documents = Documents(Robolectric.buildActivity(ComponentActivity::class.java).get())
        var connected by mutableStateOf(true)
        show { if (connected) FilesTab(server, null, manager, documents, {}, {}, {}, emptyList(), {}, {}) }
        fun wait(text: String) = compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
        wait("tank")
        tap("tank")
        wait("fotos")
        connected = false
        compose.waitForIdle()
        compose.onNodeWithText("fotos").assertDoesNotExist()
        connected = true
        wait("fotos")
        compose.onNodeWithText("/mnt/tank").assertExists()
    }

    private class Disk(private val place: File) : PhoneFolder {
        override fun names() = place.list()!!.toSet()
        override fun folder(name: String) = Disk(File(place, name).apply { check(mkdir()) })
        override fun file(name: String, write: (OutputStream) -> Unit) {
            val file = File(place, name).apply { check(createNewFile()) }
            try {
                file.outputStream().use(write)
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
    }

    @Test
    fun severalAreDownloaded() = withNas { nas, manager, server ->
        val photos = nas.real("/mnt/tank/fotos")
        Files.createDirectories(photos.resolve("2024/vacia"))
        Files.writeString(photos.resolve("2024/notas.txt"), "Otra\n")
        Files.createSymbolicLink(photos.resolve("2024/enlace"), photos)
        val chosen = manager.list(server, "/mnt/tank/fotos").filter { it.name != ".oculto" }
        val place = Files.createTempDirectory("movil").toFile()
        File(place, "notas.txt").writeText("Ya estaba")

        manager.download(server, chosen, Disk(place))
        compose.waitUntil(20_000) { !manager.copying }
        val transfer = manager.transfer.value!!
        assertFalse(transfer.result, transfer.failed)
        assertEquals("3 ficheros", transfer.name)
        assertEquals("Descargado, salvo 1 que no se pueden leer o son enlaces: enlace", transfer.result)
        assertEquals(transfer.total, transfer.done)
        assertEquals(
            listOf("2024", "2024/notas.txt", "2024/playa.jpg", "2024/vacia", "notas (1).txt", "notas.txt"),
            place.walk().drop(1).map { it.relativeTo(place).path }.toList().sorted(),
        )
        assertEquals("Ya estaba", File(place, "notas.txt").readText())
        assertEquals("Hola\n", File(place, "notas (1).txt").readText())
        assertArrayEquals(Files.readAllBytes(photos.resolve("2024/playa.jpg")), File(place, "2024/playa.jpg").readBytes())
        place.deleteRecursively()
    }

    @Test
    fun whatCannotBeReadDoesNotStopTheRest() {
        fun file(path: String, folder: Boolean = false) = NasFile(path, folder, false, 3, 0)
        val denied = FileException(FileException.Reason.Denied, "no")
        val found = everything(listOf(file("/mnt/t/a", true), file("/mnt/t/b", true), file("/mnt/t/c"))) {
            if (it == "/mnt/t/b") throw denied else listOf(file("$it/1"), file("$it/2"))
        }
        assertEquals(listOf("b"), found.left.map { it.name })
        assertEquals(9, found.size)
        val place = Files.createTempDirectory("movil").toFile()
        val steps = mutableListOf<String>()
        val unread = save(found.files, Disk(place), { index, file -> steps += "$index ${file.name}" }) { file, output ->
            output.write(1)
            if (file.name == "1") throw denied
        }
        assertEquals(listOf("1"), unread.map { it.name })
        assertEquals(listOf("1 1", "2 2", "3 c"), steps)
        // Half a file would pass for a good one.
        assertEquals(listOf("a", "a/2", "c"), place.walk().drop(1).map { it.relativeTo(place).path }.toList().sorted())
        place.deleteRecursively()
    }
}
