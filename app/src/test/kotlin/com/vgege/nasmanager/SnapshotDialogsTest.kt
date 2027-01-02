package com.vgege.nasmanager

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.SnapshotActions
import com.vgege.nasmanager.ui.SnapshotsScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Apart from [ScreenshotTest] because, at its screen size, Robolectric never settles with a text field in a dialog. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class SnapshotDialogsTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val actions = object : SnapshotActions {
        override fun create(dataset: String, name: String, recursive: Boolean) { done += "create $dataset@$name $recursive" }
        override fun rollback(snapshot: Snapshot, destroyNewer: Boolean) = Unit
        override fun delete(snapshot: Snapshot) = Unit
        override fun clone(snapshot: Snapshot, newDataset: String) { done += "clone ${snapshot.id} $newDataset" }
    }

    @Before
    fun open() {
        val snapshots = listOf(Snapshot("tank/fotos@b", 200, 1_761_050_000_000, 120_000_000, 1))
        compose.setContent {
            NasTheme {
                SnapshotsScreen(Section(listOf(Dataset("tank/fotos", false, 1, 1, path = "/mnt/tank/fotos"))), { flowOf(Section(snapshots)) }, emptySet(), false, actions) { done += it }
            }
        }
        compose.onNodeWithText("fotos").performClick()
    }

    @Test
    fun seeWhatIsInside() {
        compose.onNodeWithText("Ver sus archivos").performClick()
        assertEquals(listOf("/mnt/tank/fotos/.zfs/snapshot/b"), done)
    }

    @Test
    fun create() {
        compose.onNodeWithText("Crear snapshot").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("con espacio")
        compose.onNodeWithText("Crear").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("antes")
        compose.onNodeWithText("Incluir los datasets que contiene").performClick()
        compose.onNodeWithText("Crear").performClick()
        assertEquals(listOf("create tank/fotos@antes true"), done)
    }

    @Test
    fun copyElsewhere() {
        compose.onNode(hasContentDescription("Opciones de b")).performClick()
        compose.onNodeWithText("Copiar a un dataset nuevo").performClick()
        compose.onNodeWithText("Copiar").performClick()
        assertEquals(listOf("clone tank/fotos@b tank/fotos-copia"), done)
    }
}
