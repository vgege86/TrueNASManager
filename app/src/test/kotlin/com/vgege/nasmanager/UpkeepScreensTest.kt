package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.Dependents
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.GraphKind
import com.vgege.nasmanager.core.api.History
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.JobProgress
import com.vgege.nasmanager.core.api.Series
import com.vgege.nasmanager.core.api.UpdateStatus
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.beforeUpdating
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.ui.DatasetActions
import com.vgege.nasmanager.ui.DatasetsScreen
import com.vgege.nasmanager.ui.HistoryScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.UpdateScreen
import com.vgege.nasmanager.ui.graphName
import com.vgege.nasmanager.ui.quotaBytes
import com.vgege.nasmanager.ui.quotaText
import com.vgege.nasmanager.ui.scale
import java.io.File
import kotlin.math.sin
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class UpkeepScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()

    private fun show(dark: Boolean = true, content: @Composable () -> Unit) =
        compose.setContent { NasTheme(dark) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }

    private fun save(name: String, dialog: Boolean = false) {
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        val node = if (dialog) compose.onNode(isDialog()) else compose.onAllNodes(isRoot()).onFirst()
        file.outputStream().use { node.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onLast().performClick()
    private fun type(label: String, text: String) =
        compose.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextReplacement(text)

    private val gib = 1_073_741_824L
    private val datasets = listOf(
        Dataset("tank", false, 5_000 * gib, 3_000 * gib, "/mnt/tank", compression = "LZ4"),
        Dataset("tank/fotos", false, 1_700 * gib, 300 * gib, "/mnt/tank/fotos", 2_000 * gib, "LZ4", true),
        Dataset("tank/fotos/2024", false, 700 * gib, 300 * gib, "/mnt/tank/fotos/2024", null, "ZSTD"),
        Dataset("tank/debian", true, 30 * gib, 3_000 * gib, null, null, "LZ4", true),
    )

    private val actions = object : DatasetActions {
        override fun files(dataset: Dataset) { done += "archivos ${dataset.id}" }
        override fun permissions(dataset: Dataset) { done += "permisos ${dataset.id}" }
        override fun create(name: String, purpose: DatasetPurpose, quota: Long?, compression: String?) { done += "create $name $purpose $quota $compression" }
        override fun update(dataset: Dataset, quota: Long?, compression: String?) { done += "update ${dataset.id} $quota $compression" }
        override fun delete(dataset: Dataset) { done += "delete ${dataset.id}" }
        override fun unlock(dataset: Dataset, secret: String) { done += "unlock ${dataset.id} $secret" }
        override fun lock(dataset: Dataset, force: Boolean) { done += "lock ${dataset.id} $force" }
        override fun dependents(dataset: Dataset) = flowOf(Section(listOf(Dependents("SMB Share", listOf("Fotos")))))
    }

    private var asTree by mutableStateOf(false)
    private var shown by mutableStateOf(Section(datasets))

    private fun showDatasets(readOnly: Boolean = false, at: String? = null, tree: Boolean = false) {
        asTree = tree
        show {
            var current by remember { mutableStateOf(at) }
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            DatasetsScreen(shown, emptySet(), readOnly, asTree, { asTree = it }, current, { current = it }, actions)
        }
    }

    private var back: OnBackPressedDispatcher? = null

    private fun encrypted(locked: Boolean, format: String = "PASSPHRASE", ownKey: Boolean = true) =
        Dataset("tank/privado", false, 1, 1, if (locked) null else "/mnt/tank/privado", keyFormat = format, locked = locked, ownKey = ownKey)

    private fun showOnly(dataset: Dataset, readOnly: Boolean = false) {
        shown = Section(listOf(datasets[0], dataset))
        showDatasets(readOnly, dataset.id)
    }

    @Test
    fun aLockedDatasetOpensWithItsPassword() {
        showOnly(encrypted(locked = true))
        compose.onNodeWithText("Desbloquear").performClick()
        compose.onAllNodesWithText("Desbloquear").onLast().assertIsNotEnabled()
        compose.onNodeWithText("Contraseña de cifrado").performTextInput("abre-sesamo")
        compose.onAllNodesWithText("Desbloquear").onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("unlock tank/privado abre-sesamo"), done)
    }

    @Test
    fun anOpenOneCanBeLocked() {
        showOnly(encrypted(locked = false))
        compose.onNodeWithContentDescription("Opciones de tank/privado").performClick()
        compose.onNodeWithText("Bloquear").performClick()
        compose.onAllNodesWithText("Bloquear").onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("lock tank/privado false"), done)
    }

    @Test
    fun oneThatOpensWithAnotherIsNotAskedFor() {
        showOnly(encrypted(locked = true, ownKey = false))
        compose.onNodeWithText("Se abre al desbloquear", substring = true).assertExists()
        compose.onNodeWithText("Desbloquear").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun datasetsAreGoneThroughByLevels() {
        showDatasets()
        compose.onNodeWithText("2 datasets dentro · 2,9 TiB libres").assertExists()
        compose.onNodeWithText("fotos").assertDoesNotExist()
        tap("tank")
        compose.onNodeWithText("4,9 TiB usados · 2,9 TiB libres").assertExists()
        compose.onNodeWithText("2024").assertDoesNotExist()
        save("datasets-niveles")
        tap("fotos")
        tap("2024")
        compose.onNodeWithText("Sin datasets dentro").assertExists()
        tap("Ver archivos")
        assertEquals(listOf("archivos tank/fotos/2024"), done)
        compose.runOnUiThread { back!!.onBackPressed() }
        compose.onNodeWithText("1 dataset dentro").assertExists()
        // By the trail.
        tap("Pools")
        compose.onNodeWithText("fotos").assertDoesNotExist()
        compose.runOnIdle { assertFalse(back!!.hasEnabledCallbacks()) }
    }

    @Test
    fun deletingOneGoesBackToWhatItWasIn() {
        showDatasets(at = "tank/fotos/2024")
        shown = Section(datasets.filter { "fotos" !in it.id })
        compose.onNodeWithText("1 dataset dentro").assertExists()
        compose.onNodeWithText("debian").assertExists()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun datasetsAsATree() {
        showDatasets(at = "tank/fotos")
        tap("Árbol")
        // Open where it was.
        compose.onNodeWithText("2024").assertExists()
        compose.onNodeWithText("1,7 TiB de una cuota de 2,0 TiB").assertExists()
        save("datasets-arbol")
        compose.onNode(hasContentDescription("Plegar tank/fotos")).performClick()
        compose.onNodeWithText("2024").assertDoesNotExist()
        tap("debian")
        compose.onNodeWithText("Ver archivos").assertDoesNotExist()
        tap("Niveles")
        compose.onNodeWithText("30,0 GiB usados").assertExists()
    }

    @Test
    fun aDatasetIsCreated() {
        showDatasets(at = "tank")
        tap("Crear aquí")
        type("Nombre", "fotos")
        compose.onNodeWithText("Crear").assertIsNotEnabled()
        type("Nombre", "vídeos")
        compose.onNodeWithText("Crear").assertIsNotEnabled()
        type("Nombre", "videos")
        type("Cuota en GiB", "0,5")
        compose.onNodeWithText("Crear").assertIsNotEnabled()
        type("Cuota en GiB", "1,5")
        save("dataset-nuevo", dialog = true)
        tap("Crear")
        assertEquals(listOf("create tank/videos GENERIC ${gib * 3 / 2} null"), done)
    }

    @Test
    fun onlyWhatChangesIsSent() {
        showDatasets(at = "tank/fotos")
        tap("Ajustar")
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        type("Cuota en GiB", "")
        tap("Guardar")
        assertEquals("update tank/fotos 0 null", done.single())
    }

    @Test
    fun deletingTakesWritingTheName() {
        showDatasets(at = "tank")
        // The pool itself is not deleted from here.
        compose.onNode(hasContentDescription("Opciones de tank")).assertDoesNotExist()
        tap("fotos")
        compose.onNode(hasContentDescription("Opciones de tank/fotos")).performClick()
        tap("Borrar")
        compose.onNodeWithText("• tank/fotos/2024", substring = true).assertExists()
        compose.onNodeWithText("SMB Share: Fotos", substring = true).assertExists()
        compose.onNodeWithText("Borrar para siempre").assertIsNotEnabled()
        type("Escribe fotos para confirmar", "fotos")
        save("dataset-borrar", dialog = true)
        compose.onNodeWithText("Borrar para siempre").assertIsEnabled().performClick()
        assertEquals(listOf("delete tank/fotos"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun nothingCanBeDoneInReadOnlyMode() {
        showDatasets(readOnly = true, at = "tank", tree = true)
        save("datasets")
        compose.onNodeWithText("Ajustar").assertDoesNotExist()
        compose.onNodeWithText("Crear un dataset").assertDoesNotExist()
        compose.onNode(hasContentDescription("Opciones de tank")).assertDoesNotExist()
        tap("Niveles")
        compose.onNodeWithText("Crear aquí").assertDoesNotExist()
        tap("fotos")
        compose.onNode(hasContentDescription("Opciones de tank/fotos")).performClick()
        compose.onNodeWithText("Borrar").assertDoesNotExist()
        compose.onNodeWithText("Permisos").performClick()
        assertEquals(listOf("permisos tank/fotos"), done)
    }

    @Test
    fun quotasAreReadAsWritten() {
        assertEquals(gib, quotaBytes("1"))
        assertEquals(gib * 5 / 2, quotaBytes(" 2,5 "))
        for (bad in listOf("", "0", "0.9", "-3", "mucho", "NaN", "1e30")) assertNull(bad, quotaBytes(bad))
        assertEquals("", quotaText(null))
        assertEquals("2000", quotaText(2_000 * gib))
    }

    private val disks = listOf(Disk(name = "sda", serial = "WD-0001", model = "WDC WD40EFPX"), Disk(name = "sdb", serial = "", model = "Otro"))

    private fun history(kind: GraphKind): List<History> {
        val (middle, wave) = when (kind) {
            GraphKind.CPU -> 30.0 to 20.0
            GraphKind.CPU_TEMPERATURE, GraphKind.DISK_TEMPERATURE -> 46.0 to 7.0
            GraphKind.MEMORY, GraphKind.ARC -> 9e9 to 3e9
            else -> 50e6 to 45e6
        }
        val count = if (kind == GraphKind.NETWORK || kind == GraphKind.DISK) 2 else 1
        val series = List(count) { line ->
            Series(List(History.POINTS) { if (it in 40..52) null else (middle / (line + 1) + wave / (line + 1) * sin(it / 9f + line)).toFloat() }, middle / (line + 1), (middle + wave) / (line + 1))
        }
        return listOf(History(if (kind == GraphKind.DISK) "HDD | x | {serial}WD-0001" else "enp3s0", 1_760_000_000, 1_760_086_400, series))
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun aGraphIsTouched() {
        show { HistoryScreen(disks) { kind, _ -> flowOf(Section(history(kind))) } }
        save("graficas-cpu")
        tap("Red")
        compose.onNodeWithText("enp3s0").assertExists()
        compose.onAllNodesWithText("En conjunto").onFirst().assertExists()
        compose.onAllNodesWithTag("graph").onFirst().performTouchInput { click(centerLeft.copy(x = width * 0.25f)) }
        compose.onNodeWithText("En conjunto").assertDoesNotExist()
        save("graficas-red")
        compose.onAllNodesWithTag("graph").onFirst().performTouchInput { click(centerLeft.copy(x = width * 0.38f)) }
        compose.onAllNodesWithText("sin datos").onFirst().assertExists()
        tap("Discos")
        compose.onNodeWithText("sda · WDC WD40EFPX").assertExists()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun graphsInDaylight() {
        show(dark = false) { HistoryScreen(disks) { kind, _ -> flowOf(Section(history(kind))) } }
        tap("Discos")
        save("graficas-claro")
    }

    @Test
    fun scalesAreRound() {
        assertEquals(0.0 to 100.0, scale(GraphKind.CPU, 1.0, 7.0))
        assertEquals(30.0 to 50.0, scale(GraphKind.DISK_TEMPERATURE, 34.0, 41.0))
        assertEquals(40.0 to 50.0, scale(GraphKind.DISK_TEMPERATURE, 40.0, 40.0))
        assertEquals(0.0 to 20.0 * 1024 * 1024, scale(GraphKind.NETWORK, 0.0, 12.0 * 1024 * 1024))
        assertEquals(0.0 to 1000.0 * 1024, scale(GraphKind.DISK, 0.0, 600.0 * 1024))
        assertEquals(0.0 to 1024.0, scale(GraphKind.NETWORK, 0.0, 0.0))
    }

    @Test
    fun disksAreCalledAsElsewhere() {
        assertEquals("sda · WDC WD40EFPX", graphName("HDD | WDC WD40EFPX Model | {serial}WD-0001", disks))
        assertEquals("sdb · Otro", graphName("sdb | Type: HDD | Model: Otro | Serial: Unknown", disks))
        assertEquals("enp3s0", graphName("enp3s0", disks))
    }

    @Composable
    private fun Update(status: UpdateStatus, last: Job? = null, readOnly: Boolean = false) = UpdateScreen(
        "25.10.3", Section(status), last, false, readOnly, { reboot, accepted, config -> done += "install $reboot $accepted $config" }, { done += "reboot" }, { done += "check" }, {},
    )

    private val new = UpdateStatus.Available("25.10.4", "https://www.truenas.com/docs/")

    @Test
    fun anUpdateIsInstalled() {
        show { Update(new) }
        save("actualizar")
        tap("Actualizar")
        compose.onNodeWithText("Reiniciar el NAS al terminar").performClick()
        tap("Actualizar")
        assertEquals(listOf("install true false true"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun aWarningCanBeAccepted() {
        show { Update(new, Job(9, "update.run", state = "FAILED", error = "[EAGAIN] Third-party software will be lost")) }
        compose.onNodeWithText("Third-party software will be lost").assertExists()
        save("actualizar-aviso")
        tap("Actualizar de todos modos")
        tap("Actualizar")
        assertEquals(listOf("install false true false"), done)
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp-xhdpi")
    fun whileItUpdatesNothingElseIsOffered() {
        show { Update(new, Job(9, "update.run", state = "RUNNING", progress = JobProgress(42.0, "Downloading"))) }
        compose.onNodeWithText("42 % · Downloading").assertExists()
        compose.onNodeWithText("Actualizar").assertDoesNotExist()
        save("actualizando")
    }

    @Test
    fun theSettingsNeedNotBeSaved() {
        show { Update(new) }
        tap("Actualizar")
        compose.onNodeWithText("Guardar antes la configuración en el móvil").performClick()
        compose.onNodeWithText("Sin esa copia", substring = true).assertExists()
        tap("Actualizar")
        assertEquals(listOf("install false false false"), done)
    }

    @Test
    fun withoutTheSettingsItIsNotUpdated() {
        val failure = runCatching { kotlinx.coroutines.runBlocking { beforeUpdating { throw java.io.IOException("Empty file") } } }.exceptionOrNull()!!
        assertEquals(true, describe(failure).startsWith("No se ha actualizado"))
    }

    @Test
    fun afterwardsItIsRestarted() {
        show { Update(UpdateStatus.RebootNeeded) }
        tap("Reiniciar el NAS")
        tap("Reiniciar")
        assertEquals(listOf("reboot"), done)
    }

    @Test
    fun readOnlyModeOnlyLooks() {
        show { Update(new, readOnly = true) }
        compose.onNodeWithText("25.10.4").assertExists()
        compose.onNodeWithText("Actualizar").assertDoesNotExist()
    }
}
