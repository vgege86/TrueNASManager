package com.vgege.nasmanager

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.files.sharedFiles
import com.vgege.nasmanager.ui.DiskActions
import com.vgege.nasmanager.ui.DiskStep
import com.vgege.nasmanager.ui.DiskStepDialog
import com.vgege.nasmanager.ui.FileActions
import com.vgege.nasmanager.ui.FilesScreen
import com.vgege.nasmanager.ui.Listing
import com.vgege.nasmanager.ui.NasTheme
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
@Config(sdk = [35], qualifiers = "es", application = android.app.Application::class)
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
