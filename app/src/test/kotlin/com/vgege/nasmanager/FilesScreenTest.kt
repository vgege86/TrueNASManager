package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.data.FileSort
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.files.Carried
import com.vgege.nasmanager.files.DatasetTie
import com.vgege.nasmanager.files.FileTransfer
import com.vgege.nasmanager.files.TransferKind
import com.vgege.nasmanager.files.datasetTie
import com.vgege.nasmanager.files.fits
import com.vgege.nasmanager.files.freeName
import com.vgege.nasmanager.files.parent
import com.vgege.nasmanager.files.sorted
import com.vgege.nasmanager.files.validName
import com.vgege.nasmanager.files.writable
import com.vgege.nasmanager.ui.ConfigScreen
import com.vgege.nasmanager.ui.ConnectedContent
import com.vgege.nasmanager.ui.FileActions
import com.vgege.nasmanager.ui.FilesScreen
import com.vgege.nasmanager.ui.Listing
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.configFileName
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
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val actions = object : FileActions {
        override fun permissions(folder: NasFile) { done += "permisos ${folder.path}" }
        override fun open(path: String) { done += "open $path" }
        override fun retry() { done += "retry" }
        override fun trust(fingerprint: String) { done += "trust $fingerprint" }
        override fun preview(file: NasFile) { done += "preview ${file.name}" }
        override fun place() { done += "place" }
        override fun forget() { done += "forget" }
        override fun download(file: NasFile) { done += "download ${file.name}" }
        override fun download(files: List<NasFile>) { done += "download all ${files.joinToString { it.name }}" }
        override fun edit(file: NasFile) { done += "edit ${file.name}" }
        override fun upload() { done += "upload" }
        override fun createFolder(name: String) { done += "create $name" }
        override fun rename(file: NasFile, name: String) { done += "rename ${file.name} $name" }
        override fun delete(files: List<NasFile>) { done += "delete ${files.joinToString { it.name }}" }
        override fun carry(files: List<NasFile>, move: Boolean) { done += "carry ${files.joinToString { it.name }} $move" }
        override fun recover(files: List<NasFile>) { done += "recover ${files.joinToString { it.name }}" }
        override fun measure(on: Boolean) { done += "measure $on" }
        override fun sort(by: FileSort) { done += "sort $by" }
        override fun find(name: String?) { done += "find $name" }
        override fun leave() { done += "leave" }
        override fun drop() { done += "drop" }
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
    private val texts = listOf(
        NasFile("$folder/docker-compose.yaml", false, false, 900, 1_790_000_000), NasFile("$folder/enorme.log", false, false, 50_000_000, 1_790_000_000),
        NasFile("$folder/foto.jpg", false, false, 900, 1_790_000_000),
    )
    private val datasets = listOf(Dataset("tank", false, 1, 1), Dataset("tank/fotos/2024", false, 1, 1))

    private fun show(content: @Composable () -> Unit) =
        compose.setContent { NasTheme(true) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }

    private fun showFiles(readOnly: Boolean = false, transfer: FileTransfer? = null, sets: List<Dataset>? = datasets, files: List<NasFile> = this.files) =
        show { FilesScreen(folder, Listing.Ready(files), transfer, transfer != null && transfer.result == null, false, sets, readOnly, actions) }

    @Test
    fun filesAreSorted() {
        val some = listOf(
            NasFile("$folder/b", false, false, 5, 30), NasFile("$folder/a", false, false, 9, 10), NasFile("$folder/c", false, false, 5, 20), NasFile("$folder/z", true, false, 99, 1),
        )
        fun by(sort: FileSort) = sorted(some, false, sort).joinToString("") { it.name }
        assertEquals(listOf("zabc", "zbca", "zabc"), FileSort.entries.map(::by))
        showFiles()
        compose.onNodeWithText("Orden: Nombre ▾").performClick()
        compose.onNodeWithText("Fecha").performClick()
        assertEquals(listOf("sort DATE"), done)
    }

    @Test
    fun searchingAlsoInside() {
        val inside = listOf(NasFile("$folder/fotos/2024/playa.jpg", false, false, 1_000, 1_790_000_000), NasFile("$folder/playas", true, false, 4, 1_790_000_000))
        var found by mutableStateOf<Section<List<NasFile>>?>(null)
        show { FilesScreen(folder, Listing.Ready(files), null, false, false, datasets, false, actions, found = found) }
        compose.onNodeWithText("Buscar").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(" playa ")
        compose.onNodeWithText("Buscar también dentro de las carpetas").performClick()
        assertEquals("find playa", done.last())
        found = Section(inside)
        compose.onNodeWithText("2 encontrados").assertExists()
        compose.onNodeWithText("fotos/2024").assertExists()
        compose.onNodeWithText("playa.jpg").performClick()
        compose.onNodeWithContentDescription("Opciones de playa.jpg").performClick()
        compose.onNodeWithText("Abrir su carpeta").performClick()
        compose.onNodeWithText("playas").performClick()
        assertEquals(listOf("preview playa.jpg", "open $folder/fotos/2024", "open $folder/playas"), done.takeLast(3))
        compose.onNode(hasSetTextAction()).performTextInput("x")
        assertEquals("what was found is no longer what is asked", "find null", done.last())
    }

    @Test
    fun whatIsInASnapshotCanOnlyGoBack() {
        val old = "/mnt/tank/fotos/.zfs/snapshot/auto-1"
        show { FilesScreen(old, Listing.Ready(listOf(NasFile("$old/notas.txt", false, false, 4, 1_790_000_000))), null, false, false, datasets, false, actions) }
        compose.onNodeWithText("Esto es un snapshot", substring = true).assertExists()
        compose.onNodeWithText("Subir").assertDoesNotExist()
        compose.onNode(hasContentDescription("Opciones de notas.txt")).performClick()
        for (text in listOf("Borrar", "Mover", "Cambiar nombre", "Editar")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithText("Devolver a su sitio").performClick()
        assertEquals(listOf("recover notas.txt"), done)
    }

    @Test
    fun whatTakesUpTheMostGoesFirst() {
        show {
            FilesScreen(
                folder, Listing.Ready(files), null, false, false, datasets, false, actions,
                sizes = Section(mapOf("Apuntes" to 2_000_000_000, "fotos" to 9_000_000_000)),
            )
        }
        val tops = listOf("fotos", "Apuntes", "vídeo.mp4").map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        compose.onNodeWithText("Qué ocupa").performClick()
        assertEquals(listOf("measure false"), done)
        save("archivos-espacio")
    }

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
        showFiles(transfer = FileTransfer("1", "vídeo.mp4", TransferKind.Download, 620_000_000, 1_500_000_000))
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
        menu("fotos")
        for (text in listOf("Borrar", "Mover", "Renombrar")) compose.onNodeWithText(text).assertDoesNotExist()
        tap("Permisos")
        assertEquals(listOf("permisos $folder/fotos"), done)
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
        menu("Apuntes")
        for (text in listOf("Borrar", "Mover", "Renombrar")) compose.onNodeWithText(text).assertDoesNotExist()
        tap("Permisos")
        menu("vídeo.mp4")
        compose.onNodeWithText("Borrar").assertDoesNotExist()
        tap("Guardar en el móvil")
        assertEquals(listOf("permisos $folder/Apuntes", "download vídeo.mp4"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun oneCopyAtATime() {
        showFiles(transfer = FileTransfer("1", "a", TransferKind.Upload, 1, null))
        compose.onNodeWithText("Subir").assertIsNotEnabled()
        tap("vídeo.mp4")
        tap("Cancelar")
        assertEquals(listOf("cancel"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun choosingSeveral() {
        showFiles()
        menu("Apuntes")
        tap("Mover")
        compose.onNodeWithText("vídeo.mp4").performTouchInput { longClick() }
        tap("Apuntes")
        // With a dataset inside.
        tap("fotos")
        compose.onNodeWithText("2 seleccionados").assertExists()
        save("elegir-archivos")
        tap("Copiar")
        compose.onNodeWithText("2 seleccionados").assertDoesNotExist()
        menu("Apuntes")
        tap("Seleccionar")
        tap("vídeo.mp4")
        tap("Borrar")
        compose.onNodeWithText("2 elementos", substring = true).assertExists()
        tap("Borrar")
        assertEquals(listOf("carry Apuntes true", "carry vídeo.mp4, Apuntes false", "delete vídeo.mp4, Apuntes"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun downloadingSeveral() {
        // It changes nothing in the NAS.
        showFiles(readOnly = true)
        compose.onNodeWithText("vídeo.mp4").performTouchInput { longClick() }
        tap("Apuntes")
        for (text in listOf("Copiar", "Mover", "Borrar")) compose.onNodeWithText(text).assertDoesNotExist()
        tap("Guardar en el móvil")
        // Just one is saved with the name one wants.
        compose.onNodeWithText("vídeo.mp4").performTouchInput { longClick() }
        tap("Guardar en el móvil")
        compose.onNodeWithText("Apuntes").performTouchInput { longClick() }
        tap("Guardar en el móvil")
        assertEquals(listOf("download all vídeo.mp4, Apuntes", "download vídeo.mp4", "download all Apuntes"), done)
        // Except for the datasets, and what is hidden.
        compose.onNodeWithText("Apuntes").performTouchInput { longClick() }
        tap("Seleccionar todo")
        compose.onNodeWithText("2 seleccionados").assertExists()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun textsAreEdited() {
        showFiles(files = texts)
        tap("docker-compose.yaml")
        // The phone would get stuck.
        tap("enorme.log")
        tap("foto.jpg")
        menu("docker-compose.yaml")
        compose.onNodeWithText("Abrir con otra app").assertExists()
        tap("Editar")
        menu("foto.jpg")
        compose.onNodeWithText("Editar").assertDoesNotExist()
        assertEquals(listOf("edit docker-compose.yaml", "preview enorme.log", "preview foto.jpg", "edit docker-compose.yaml"), done)
    }

    @Test
    fun searching() {
        showFiles(files = texts)
        tap("Buscar")
        compose.onNode(hasSetTextAction()).performTextReplacement("LOG")
        compose.onNodeWithText("enorme.log").assertExists()
        compose.onNodeWithText("foto.jpg").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("nada")
        compose.onNodeWithText("No hay nada que coincida.").assertExists()
        tap("Buscar")
        compose.onNodeWithText("foto.jpg").assertExists()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun leavingThemElsewhere() {
        var where by mutableStateOf("$folder/Apuntes")
        val carried = Carried("1", files.take(1), true)
        show { FilesScreen(where, Listing.Ready(emptyList()), null, false, false, datasets, false, actions, carried = carried) }
        compose.onNodeWithText("Mover: vídeo.mp4").assertExists()
        save("mover-archivos")
        tap("Mover aquí")
        tap("Cancelar")
        where = folder
        compose.onNodeWithText("Mover aquí").assertIsNotEnabled()
        assertEquals(listOf("leave", "drop"), done)

        val notes = Carried("1", listOf(files[2]), false)
        assertTrue(fits(notes, folder))
        assertTrue(fits(notes, "$folder/Apuntes 2"))
        for (bad in listOf("$folder/Apuntes", "$folder/Apuntes/a", "/mnt")) assertFalse(bad, fits(notes, bad))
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
