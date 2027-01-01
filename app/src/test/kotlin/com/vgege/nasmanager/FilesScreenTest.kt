package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.files.FileTransfer
import com.vgege.nasmanager.files.freeName
import com.vgege.nasmanager.files.DatasetTie
import com.vgege.nasmanager.files.datasetTie
import com.vgege.nasmanager.files.parent
import com.vgege.nasmanager.files.validName
import com.vgege.nasmanager.files.writable
import com.vgege.nasmanager.ui.ConfigScreen
import com.vgege.nasmanager.ui.ConnectedContent
import com.vgege.nasmanager.ui.FileActions
import com.vgege.nasmanager.ui.FilesScreen
import com.vgege.nasmanager.ui.Listing
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.configFileName
import com.vgege.nasmanager.data.NasState
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es", application = android.app.Application::class)
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val actions = object : FileActions {
        override fun open(path: String) { done += "open $path" }
        override fun retry() { done += "retry" }
        override fun trust(fingerprint: String) { done += "trust $fingerprint" }
        override fun preview(file: NasFile) { done += "preview ${file.name}" }
        override fun place() { done += "place" }
        override fun forget() { done += "forget" }
        override fun download(file: NasFile) { done += "download ${file.name}" }
        override fun upload() { done += "upload" }
        override fun createFolder(name: String) { done += "create $name" }
        override fun rename(file: NasFile, name: String) { done += "rename ${file.name} $name" }
        override fun delete(file: NasFile) { done += "delete ${file.name}" }
        override fun cancel() { done += "cancel" }
        override fun dismiss() { done += "dismiss" }
        override fun view(transfer: FileTransfer) { done += "view" }
    }
    private val folder = "/mnt/tank"
    private val files = listOf(
        NasFile("$folder/vídeo.mp4", false, false, 1_500_000_000, 1_790_000_000),
        NasFile("$folder/fotos", true, false, 4, 1_790_000_000),
        NasFile("$folder/Apuntes", true, false, 4, 1_790_000_000),
        NasFile("$folder/.oculto", false, false, 4, 1_790_000_000),
    )
    private val datasets = listOf(Dataset("tank", false, 1, 1), Dataset("tank/fotos/2024", false, 1, 1))

    private fun show(content: @Composable () -> Unit) =
        compose.setContent { NasTheme(true) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }

    private fun showFiles(readOnly: Boolean = false, transfer: FileTransfer? = null, sets: List<Dataset>? = datasets) =
        show { FilesScreen(folder, Listing.Ready(files), transfer, transfer != null && transfer.result == null, false, sets, readOnly, actions) }

    private fun save(name: String) {
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use {
            compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onLast().performClick()
    private fun menu(name: String) = compose.onNodeWithContentDescription("Opciones de $name").performClick()

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun picture() {
        showFiles(transfer = FileTransfer("1", "vídeo.mp4", false, 620_000_000, 1_500_000_000))
        save("archivos")
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun configPicture() {
        show { ConfigScreen(false) { done += "save $it" } }
        save("configuracion")
        tap("Guardar en el móvil")
        tap("Incluir la clave que abre las contraseñas guardadas")
        tap("Guardar en el móvil")
        assertEquals(listOf("save true", "save false"), done)
    }

    @Test
    fun lookingAndDownloading() {
        showFiles()
        compose.onNodeWithText(".oculto").assertDoesNotExist()
        tap("Ocultos")
        compose.onNodeWithText(".oculto").assertExists()
        tap("fotos")
        tap("vídeo.mp4")
        tap("Subir")
        compose.onNodeWithContentDescription("Subir un nivel").performClick()
        assertEquals(listOf("open $folder/fotos", "preview vídeo.mp4", "upload", "open /mnt"), done)
    }

    @Test
    fun changingNamesAndDeleting() {
        showFiles()
        menu("Apuntes")
        tap("Cambiar el nombre")
        compose.onNode(hasSetTextAction()).performTextReplacement("fotos")
        compose.onNodeWithText("Cambiar").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Notas")
        tap("Cambiar")
        menu("Apuntes")
        tap("Borrar")
        compose.onNodeWithText("todo lo que tiene dentro", substring = true).assertExists()
        assertEquals(listOf("rename Apuntes Notas"), done)
        tap("Borrar")
        assertEquals("delete Apuntes", done.last())
    }

    @Test
    fun aFolderWithADatasetInsideIsNotTouched() {
        showFiles()
        compose.onNodeWithContentDescription("Opciones de fotos").assertDoesNotExist()
        compose.onNodeWithText("Contiene datasets", substring = true).assertExists()
        assertEquals(DatasetTie.Inside, datasetTie(files[1], datasets))
        assertEquals(DatasetTie.Same, datasetTie(files[1].copy(path = "$folder/fotos/2024"), datasets))
        assertNull(datasetTie(files[2], datasets))
        // Names that only begin the same.
        assertNull(datasetTie(files[1].copy(path = "$folder/foto"), datasets))
        assertEquals(DatasetTie.Unknown, datasetTie(files[2], null))
        assertNull(datasetTie(files[0], null))
    }

    @Test
    fun readOnlyStillDownloads() {
        showFiles(readOnly = true)
        for (text in listOf("Subir", "Nueva carpeta")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithContentDescription("Opciones de Apuntes").assertDoesNotExist()
        menu("vídeo.mp4")
        compose.onNodeWithText("Borrar").assertDoesNotExist()
        tap("Guardar en el móvil")
        assertEquals(listOf("download vídeo.mp4"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun oneCopyAtATime() {
        showFiles(transfer = FileTransfer("1", "a", true, 1, null))
        compose.onNodeWithText("Subir").assertIsNotEnabled()
        tap("vídeo.mp4")
        tap("Cancelar")
        assertEquals(listOf("cancel"), done)
    }

    @Test
    fun turningItOn() {
        show { ConnectedContent(NasState.Failed("No responde", retrying = true), {}, {}, {}, { done += "wake" }) {} }
        tap("Encender el NAS")
        assertEquals(listOf("wake"), done)
    }

    @Test
    fun names() {
        assertEquals("a.txt", freeName("a.txt", setOf("b")))
        assertEquals("a (2).txt", freeName("a.txt", setOf("a.txt", "a (1).txt")))
        assertEquals(".env (1)", freeName(".env", setOf(".env")))
        assertEquals("b (1)", freeName("b", setOf("b")))
        for (bad in listOf("", " ", ".", "..", "a/b", "ñ".repeat(128))) assertFalse(bad, validName(bad))
        assertTrue(validName("año 1.txt"))
        assertEquals("/mnt", parent("/mnt/tank"))
        assertNull(parent("/mnt"))
        assertFalse(writable("/mnt"))
        assertTrue(writable("/mnt/tank"))
        assertEquals("truenas-Mi-NAS-25.10.3-2027-01-01.tar", configFileName("Mi NAS/", "25.10.3", true, LocalDate.of(2027, 1, 1)))
    }
}
