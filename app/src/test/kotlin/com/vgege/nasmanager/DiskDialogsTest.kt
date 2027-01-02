package com.vgege.nasmanager

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.PeriodicTest
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolLayout
import com.vgege.nasmanager.core.api.TemperatureRange
import com.vgege.nasmanager.core.api.Topology
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.core.ssh.SmartReport
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.SmartDay
import com.vgege.nasmanager.data.SmartGrowth
import com.vgege.nasmanager.files.sharedFiles
import com.vgege.nasmanager.ui.DiskActions
import com.vgege.nasmanager.ui.DiskScreen
import com.vgege.nasmanager.ui.DiskStep
import com.vgege.nasmanager.ui.DiskStepDialog
import com.vgege.nasmanager.ui.FileActions
import com.vgege.nasmanager.ui.FilesScreen
import com.vgege.nasmanager.ui.GrowPoolDialog
import com.vgege.nasmanager.ui.Listing
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.NewPoolScreen
import com.vgege.nasmanager.ui.StorageScreen
import com.vgege.nasmanager.ui.diskSteps
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class DiskDialogsTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val pool = Pool(1, "tank")
    private val disks = listOf(FreeDisk("{serial}A", "sde", "NEW-1", size = 2_000), FreeDisk("{serial}B", "sdf", "OLD-1", size = 500, exportedPool = "viejo"))

    private fun actions(free: List<FreeDisk>) = object : DiskActions {
        override fun free(): Flow<Section<List<FreeDisk>>> = flowOf(Section(free))
        override fun replace(pool: Pool, old: Vdev, new: FreeDisk) { done += "replace ${old.guid} ${new.name}" }
        override fun offline(pool: Pool, disk: Vdev) { done += "offline ${disk.guid}" }
        override fun online(pool: Pool, disk: Vdev) { done += "online ${disk.guid}" }
        override fun create(name: String, layout: PoolLayout, groups: List<List<FreeDisk>>) { done += "create $name $layout ${groups.map { group -> group.map { it.name } }}" }
        override fun addGroup(pool: Pool, layout: PoolLayout, disks: List<FreeDisk>) { done += "group ${pool.name} $layout ${disks.map { it.name }}" }
        override fun attach(pool: Pool, group: Vdev, disk: FreeDisk) { done += "attach ${pool.name} ${group.guid} ${disk.name}" }
        override fun expand(pool: Pool) { done += "expand ${pool.name}" }
        override fun temperatures(disk: Disk) = flowOf(Section(TemperatureRange(30.0, 46.0, 38.0)))
        override val sshReady get() = withSsh
        override fun configureSsh() { done += "ssh" }
        override val mayTest = true
        override val periodic = flowOf(Section(listOf(PeriodicTest.SHORT)))
        override fun setPeriodic(test: PeriodicTest?) { done += "periodic $test" }
        override suspend fun test(disk: Disk, test: SelfTest, minutes: Long?): String? {
            done += "test ${disk.name} $test $minutes"
            health = if (test == SelfTest.STOP) health.copy(value = health.value!!.copy(testing = null)) else health.copy(value = health.value!!.copy(testing = 30))
            return if (test == SelfTest.SHORT) "no quiere" else null
        }
        override fun growth(disk: Disk) = growth
        override fun smart(disk: Disk) = flowOf(health)
    }

    private var withSsh = true
    private var growth: SmartGrowth? = null
    private var health = Section(SmartReport(true, 31_245, 87, 8, 0, 0, 2, null, null, true, 1_245, null, 2, 430))
    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).onLast().assertExists()

    @Test
    fun theDisksAreCheckedFromTimeToTime() {
        val disk = DiskStatus(Disk(name = "sda", serial = "WD-1", size = 4_000, type = "HDD"), 41.0)
        compose.setContent { NasTheme(true) { StorageScreen(NasData(pools = Section(emptyList()), disks = Section(listOf(disk))), false, actions(disks)) { _, _ -> } } }
        compose.onNodeWithText("Corta, cada domingo").performScrollTo().performClick()
        compose.onNodeWithText("Larga, cada día 1").performScrollTo().performClick()
        compose.onNodeWithText("Ninguna").performScrollTo().performClick()
        assertEquals(listOf("periodic LONG", "periodic null"), done)
    }

    @Test
    fun aDiskChecksItself() {
        compose.setContent { NasTheme(true) { DiskScreen(DiskStatus(Disk(name = "sda", serial = "WD-1", size = 4_000, type = "HDD"), 41.0), actions(disks)) {} } }
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
        exists("Superada · hace 51 días de uso")
        tap("Prueba larga · 7 horas")
        exists("comprobando: 30 %")
        tap("Detener la prueba")
        tap("Prueba corta · 2 min")
        exists("no quiere")
        assertEquals(listOf("test sda LONG 430", "test sda STOP null", "test sda SHORT 2"), done)
    }

    @Test
    fun aDiskThatGetsWorseSaysSo() {
        growth = SmartGrowth(20_700, SmartDay(20_714, 8, 0, 0, 2), 3, 0, 0, 0)
        compose.setContent { NasTheme(true) { DiskScreen(DiskStatus(Disk(name = "sda", serial = "WD-1", size = 4_000, type = "HDD"), 41.0), actions(disks)) {} } }
        exists("ha empeorado: sectores dañados ya sustituidos +3")
    }

    @Test
    fun aPoolIsMadeOnlyOnceEverythingIsSaid() {
        compose.setContent { NasTheme(true) { NewPoolScreen(listOf("tank"), actions(disks)) { done += "back" } } }
        val create = compose.onNodeWithText("Crear el pool")
        create.assertIsNotEnabled()
        compose.onNodeWithText("Nombre").performTextInput("tank")
        exists("Ya hay uno con ese nombre")
        compose.onNodeWithText("Nombre").performTextReplacement("fotos")
        tap("sde ·")
        exists("Elige al menos 2 discos")
        tap("sdf ·")
        exists("es del pool viejo")
        exists("solo se aprovecha")
        create.assertIsNotEnabled()
        compose.onNodeWithText("Borrar todo lo que tengan estos discos").performScrollTo().performClick()
        create.performScrollTo().assertIsEnabled().performClick()
        assertEquals("only after confirming", emptyList<String>(), done)
        tap("Borrar y crear")
        compose.waitForIdle()
        assertEquals(listOf("create fotos MIRROR [[sde, sdf]]", "back"), done)
    }

    private val mirror = Pool(1, "tank", topology = Topology(data = listOf(Vdev(type = "MIRROR", name = "mirror-0", status = "ONLINE", guid = "m", children = listOf(disk("ONLINE", "a"), disk("ONLINE", "b"))))))

    private fun grow(pool: Pool = mirror, free: List<FreeDisk> = disks) = compose.setContent { NasTheme(true) { GrowPoolDialog(pool, actions(free)) {} } }

    @Test
    fun anotherGroupIsLikeTheOthers() {
        grow()
        exists("2 discos en Espejo")
        tap("sde ·")
        tap("Borrar todo lo que tengan")
        compose.onAllNodesWithText("Ampliar").onLast().assertIsNotEnabled()
        tap("sdf ·")
        // Choosing another asks again.
        compose.onAllNodesWithText("Ampliar").onLast().assertIsNotEnabled()
        tap("Borrar todo lo que tengan")
        tap("Ampliar")
        compose.waitForIdle()
        assertEquals(listOf("group tank MIRROR [sde, sdf]"), done)
    }

    @Test
    fun oneMoreDiskOrTheRoomLeft() {
        grow()
        tap("Un disco más en un grupo")
        tap("sde ·")
        tap("sdf ·")
        tap("Borrar todo lo que tengan")
        tap("Ampliar")
        compose.waitForIdle()
        assertEquals("only the last one chosen", listOf("attach tank m sdf"), done)
    }

    @Test
    fun withoutFreeDisksTheRoomLeftCanStillBeUsed() {
        grow(free = emptyList())
        exists("No hay ningún disco libre")
        compose.onAllNodesWithText("Ampliar").onLast().assertIsNotEnabled()
        tap("Aprovechar discos mayores")
        tap("Ampliar")
        compose.waitForIdle()
        assertEquals(listOf("expand tank"), done)
    }

    private fun details() = compose.setContent {
        NasTheme(true) { DiskScreen(DiskStatus(Disk(name = "sda", serial = "WD-1", size = 4_000, type = "HDD"), 41.0), actions(disks)) {} }
    }

    @Test
    fun aDiskTellsItsHealth() {
        details()
        exists("Funciona, pero da señales")
        exists("1.301 días")
        exists("46 °C")
        exists("revisa o cambia el cable")
    }

    @Test
    fun withoutSshItsHealthIsNotKnown() {
        withSsh = false
        details()
        compose.onNodeWithText("Configurar SSH").performScrollTo().performClick()
        assertEquals(listOf("ssh"), done)
    }

    private fun disk(status: String, guid: String = status) = Vdev(type = "DISK", status = status, disk = "sda", guid = guid)
    private fun steps(type: String, disk: Vdev, other: String) = diskSteps(disk, Vdev(type = type, children = listOf(disk, disk(other, "other"))))

    private fun show(step: DiskStep, free: List<FreeDisk> = disks) = compose.setContent {
        NasTheme(true) { DiskStepDialog(step, pool, disk("FAULTED", "g"), "WD-1", 1_000, actions(free)) {} }
    }

    private fun tap(text: String) = compose.onAllNodesWithText(text, substring = true).onLast().performClick()

    @Test
    fun onlyWhatMakesSenseIsOffered() {
        assertEquals(listOf(DiskStep.Replace, DiskStep.Offline), steps("MIRROR", disk("ONLINE"), "ONLINE"))
        // The last good copy cannot be taken out.
        assertEquals(listOf(DiskStep.Replace), steps("MIRROR", disk("ONLINE"), "FAULTED"))
        assertEquals(listOf(DiskStep.Online, DiskStep.Replace), steps("MIRROR", disk("OFFLINE"), "ONLINE"))
        assertEquals(listOf(DiskStep.Replace), steps("RAIDZ1", disk("UNAVAIL"), "ONLINE"))
        assertEquals(listOf(DiskStep.Replace), diskSteps(disk("ONLINE"), null))
        assertTrue(steps("REPLACING", disk("ONLINE"), "ONLINE").isEmpty())
        assertTrue(diskSteps(Vdev(type = "MIRROR", guid = "1"), null).isEmpty())
    }

    @Test
    fun replacing() {
        show(DiskStep.Replace)
        compose.onNodeWithText("Sustituir").assertIsNotEnabled()
        tap("Disco nuevo")
        tap("sdf")
        // One with something in it asks for more.
        compose.onNodeWithText("Este disco es del pool viejo", substring = true).assertExists()
        compose.onNodeWithText("Es más pequeño", substring = true).assertExists()
        compose.onNodeWithText("Sustituir").assertIsNotEnabled()
        tap("Borrar todo lo que tiene")
        compose.onNodeWithText("Sustituir").performClick()
        assertEquals(listOf("replace g sdf"), done)
    }

    @Test
    fun replacingWithAnEmptyOne() {
        show(DiskStep.Replace)
        tap("Disco nuevo")
        tap("sde")
        compose.onNodeWithText("Borrar todo", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Sustituir").performClick()
        assertEquals(listOf("replace g sde"), done)
    }

    @Test
    fun noneFree() {
        show(DiskStep.Replace, emptyList())
        compose.onNodeWithText("No hay ningún disco libre", substring = true).assertExists()
    }

    @Test
    fun takingOut() {
        show(DiskStep.Offline)
        compose.onNodeWithText("WD-1", substring = true).assertExists()
        compose.onNodeWithText("Retirar").performClick()
        assertEquals(listOf("offline g"), done)
    }

    @Test
    fun onlyWhatOtherAppsLendIsShared() {
        fun send(uri: String) = sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)), "own").map { it.toString() }
        assertEquals(listOf("content://media/1"), send("content://media/1"))
        assertTrue(send("file:///data/data/own/keys").isEmpty())
        assertTrue(send("content://own.files/opened/1").isEmpty())
        assertTrue(send("content://0@own.files/opened/1").isEmpty())
        val several = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.parse("content://a/1"), Uri.parse("content://a/2")))
        assertEquals(2, sharedFiles(several, "own").size)
        assertTrue(sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hi"), "own").isEmpty())
    }

    private fun showShared(folder: String) {
        val files = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(FileActions::class.java)) { _, method, _ -> done += method.name; null } as FileActions
        compose.setContent {
            NasTheme(true) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    FilesScreen(folder, Listing.Ready(emptyList<NasFile>()), null, false, false, emptyList(), false, files, 2)
                }
            }
        }
    }

    @Test
    fun sharedGoesWhereChosen() {
        showShared("/mnt/tank")
        compose.onNodeWithText("2 ficheros para subir").assertExists()
        compose.onNodeWithText("Subir aquí").performClick()
        assertEquals(listOf("place"), done)
    }

    @Test
    fun sharedNeedsAFolder() {
        showShared("/mnt")
        compose.onNodeWithText("Subir aquí").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performClick()
        assertEquals(listOf("forget"), done)
    }
}
