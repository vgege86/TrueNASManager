package com.vgege.nasmanager

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.Backup
import com.vgege.nasmanager.data.BackupException
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SshConfig
import com.vgege.nasmanager.data.checkBackup
import com.vgege.nasmanager.data.openBackup
import com.vgege.nasmanager.data.restore
import com.vgege.nasmanager.data.sealBackup
import com.vgege.nasmanager.ui.ExportDialog
import com.vgege.nasmanager.ui.NasTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class BackupTest {
    @get:Rule
    val compose = createComposeRule()

    private val home = Server(
        "1", "Casa", "nas.local", 444, "yo", "1-clave-api", "AA:BB", "nas.red.ts.net", 8443, "CC:DD", true, SshConfig("root", 2222, "ssh-secreta", "PRIVADA", "PUBLICA", true, "SHA256:x"), true,
    )

    @Test
    fun everythingComesBack() {
        val backup = Backup(listOf(home), listOf("htop"))
        val text = sealBackup(backup, "contraseña larga")
        for (secret in listOf("clave-api", "ssh-secreta", "PRIVADA", "nas.local", "contraseña")) assertFalse(secret, secret in text)
        checkBackup(text)
        assertEquals(backup, openBackup(text, "contraseña larga"))
        assertThrows(BackupException::class.java) { openBackup(text, "contraseña corta") }
        assertFalse("each one is encrypted differently", text == sealBackup(backup, "contraseña larga"))
    }

    @Test
    fun whatIsNotABackupIsRefused() {
        val text = sealBackup(Backup(listOf(home)), "12345678")
        for (bad in listOf("", "hola", "{}", "[]", text.take(200), text.replace("\"version\":1", "\"version\":9"), text.replace("600000", "2000000000"))) {
            assertThrows(bad.take(40), BackupException::class.java) { checkBackup(bad) }
        }
        val data = text.substringAfter("\"data\":\"").substringBefore('"')
        val touched = text.replace(data, data.reversed().trimStart('='))
        assertThrows(BackupException::class.java) { openBackup(touched, "12345678") }
    }

    @Test
    fun restoringAddsAndReplacesWithoutRepeating() {
        val fresh = AppState().restore(Backup(listOf(home), listOf("htop", "nuevo")))
        assertEquals("1", fresh.selected?.id)
        assertFalse("this phone has not been asked", fresh.servers.single().notify)
        assertEquals(1, fresh.snippets.count { it == "htop" })
        assertTrue("nuevo" in fresh.snippets)

        val other = Server("2", "Otro", "otro", username = "a", apiKey = "b")
        val byHand = home.copy(id = "9", name = "A mano", apiKey = "vieja", notify = true)
        val merged = AppState(listOf(other, byHand), "2").restore(Backup(listOf(home.copy(notify = false))))
        assertEquals(listOf("2", "9"), merged.servers.map { it.id })
        assertEquals("1-clave-api", merged.servers[1].apiKey)
        assertTrue(merged.servers[1].notify)
        assertEquals("2", merged.selectedId)
    }

    @Test
    fun thePasswordIsAskedForTwice() {
        var chosen = ""
        compose.setContent { NasTheme { ExportDialog({}) { chosen = it } } }
        fun type(label: String, text: String) = compose.onNode(hasText(label) and hasSetTextAction()).performTextReplacement(text)
        type("Contraseña", "corta")
        type("Repítela", "corta")
        compose.onNodeWithText("Elegir dónde").assertIsNotEnabled()
        type("Contraseña", "bastante larga")
        compose.onNodeWithText("No coinciden").assertExists()
        type("Repítela", "bastante larga")
        compose.onNodeWithText("Elegir dónde").assertIsEnabled().performClick()
        assertEquals("bastante larga", chosen)
    }
}
