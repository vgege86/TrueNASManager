package com.vgege.nasmanager

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.ssh.WakeCard
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.ui.BackupActions
import com.vgege.nasmanager.ui.BackupsScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.NetworkScreen
import com.vgege.nasmanager.ui.NewShare
import com.vgege.nasmanager.ui.ShareActions
import com.vgege.nasmanager.ui.SharesScreen
import com.vgege.nasmanager.ui.UserActions
import com.vgege.nasmanager.ui.UsersScreen
import com.vgege.nasmanager.ui.WakeActions
import com.vgege.nasmanager.ui.schedule
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class AdministrationScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<Any>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { NasTheme { content() } }
    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun type(label: String, text: String) = compose.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextReplacement(text)
    private fun menu(title: String, option: String) {
        compose.onNode(hasContentDescription("Opciones de $title")).performScrollTo().performClick()
        tap(option)
    }

    private val shareActions = object : ShareActions {
        override fun enable(share: Share, enable: Boolean) { done += "${share.name} $enable" }
        override fun delete(share: Share) { done += "delete ${share.name}" }
        override fun create(share: NewShare) { done += share }
        override fun startService(service: NasService) { done += "start ${service.service}" }
    }

    @Composable
    private fun Shares(readOnly: Boolean = false) =
        SharesScreen(Samples.shares, Samples.services, Samples.datasets, emptySet(), readOnly, shareActions)

    @Test
    fun aNewFolderIsSharedOverSmb() {
        show { Shares() }
        tap("Compartir una carpeta")
        compose.onNodeWithText("Compartir").assertIsNotEnabled()
        listOf("fotos", "a/b", " a", "Фото").forEach {
            type("Nombre", it)
            compose.onNodeWithText("Compartir").assertIsNotEnabled()
        }
        type("Nombre", "Vídeos")
        compose.onNodeWithText("En el NAS se llamará Videos").assertExists()
        tap("Compartir")
        assertEquals(listOf(NewShare(ShareKind.SMB, "Vídeos", null, "tank/Videos")), done)
    }

    @Test
    fun nfsWarnsWhenOpenToEverybody() {
        show { Shares() }
        tap("NFS (Linux)")
        compose.onNodeWithText("todos los equipos de la red").assertExists()
        tap("Iniciar NFS")
        tap("Compartir una carpeta")
        tap("Ya existe")
        compose.onNodeWithText("NFS no pide contraseña", substring = true).assertExists()
        type("Redes que pueden entrar", "192.168.1.0")
        compose.onNodeWithText("Compartir").assertIsNotEnabled()
        type("Redes que pueden entrar", "192.168.1.0/24, 10.0.0.0/8")
        tap("Compartir")
        assertEquals(listOf("start nfs", NewShare(ShareKind.NFS, "", "/mnt/tank", "tank", listOf("192.168.1.0/24", "10.0.0.0/8"))), done)
    }

    @Test
    fun aShareIsOnlyRemovedOnceConfirmed() {
        show { Shares() }
        menu("Fotos", "Dejar de compartir")
        compose.onNodeWithText("Los archivos se quedan en /mnt/tank/fotos", substring = true).assertExists()
        assertEquals(emptyList<Any>(), done)
        tap("Dejar de compartir")
        assertEquals(listOf<Any>("delete Fotos"), done)
    }

    private val userActions = object : UserActions {
        override fun create(username: String, fullName: String, password: String, smb: Boolean) { done += "$username/$fullName/$password/$smb" }
        override fun setPassword(user: NasUser, password: String) { done += "${user.username} $password" }
        override fun setLocked(user: NasUser, locked: Boolean) { done += "${user.username} locked=$locked" }
        override fun setGroups(user: NasUser, groups: Set<Long>) { done += "${user.username} $groups" }
        override fun delete(user: NasUser) { done += "delete ${user.username}" }
        override fun createGroup(name: String) { done += "group $name" }
        override fun deleteGroup(group: NasGroup) { done += "delete ${group.name}" }
    }

    @Composable
    private fun Users(readOnly: Boolean = false) =
        UsersScreen(Section(Samples.users), Section(Samples.groups), "demo", emptySet(), readOnly, userActions)

    @Test
    fun usersAreCreatedWithAValidName() {
        show { Users() }
        tap("Crear usuario")
        type("Contraseña", "secreta")
        listOf("Marta", "josé", "1a").forEach {
            type("Usuario", it)
            compose.onNodeWithText("Crear").assertIsNotEnabled()
        }
        type("Usuario", "luis")
        tap("Crear")
        assertEquals(listOf<Any>("luis/luis/secreta/true"), done)
    }

    @Test
    fun theAccountOfThisAppCannotLockItselfOut() {
        show { Users() }
        compose.onNode(hasContentDescription("Opciones de demo")).performClick()
        compose.onNodeWithText("Cambiar contraseña").assertExists()
        compose.onNodeWithText("Bloquear").assertDoesNotExist()
        compose.onNodeWithText("Eliminar").assertDoesNotExist()
    }

    @Test
    fun changingGroupsKeepsTheOnesOfTheSystem() {
        show { Users() }
        menu("marta", "Cambiar grupos")
        tap("familia")
        tap("trabajo")
        tap("Guardar")
        menu("marta", "Eliminar")
        tap("Eliminar")
        menu("invitado", "Desbloquear")
        assertEquals(listOf<Any>("marta [90, 51]", "delete marta", "invitado locked=false"), done)
    }

    private val backupActions = object : BackupActions {
        override fun run(task: BackupTask) { done += "run ${task.name}" }
        override fun stop(task: BackupTask, job: Long) { done += "stop $job" }
        override fun enable(task: BackupTask, enable: Boolean) { done += "${task.name} $enable" }
        override fun delete(task: BackupTask) { done += "delete ${task.name}" }
        override fun plan(plan: SnapshotPlan) { done += plan }
    }

    @Test
    fun aSyncWarnsThatItDeletes() {
        val cloud = Samples.cloud.copy(state = BackupTask.State.NEVER, jobId = null)
        show { BackupsScreen(Section(mapOf(cloud.kind to Section(listOf(cloud)))), Samples.datasets, emptySet(), false, backupActions) }
        tap("Ejecutar ahora")
        compose.onNodeWithText("se borrará del destino", substring = true).assertExists()
        assertEquals(emptyList<Any>(), done)
        tap("Ejecutar")
        menu(cloud.name, "Pausar")
        assertEquals(listOf<Any>("run ${cloud.name}", "${cloud.name} false"), done)
    }

    @Test
    fun snapshotsArePlanned() {
        show { BackupsScreen(Samples.backups, Samples.datasets, emptySet(), false, backupActions) }
        tap("Programar snapshots")
        compose.onNodeWithText("Programar").assertIsNotEnabled()
        tap("Dataset")
        compose.onAllNodesWithText("tank/fotos").let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()
        tap("Cada día")
        tap("Cada semana")
        tap("Programar")
        assertEquals(listOf(SnapshotPlan("tank/fotos", false, Schedule(hour = "0", dow = "sun"), Retention(2, "WEEK"))), done)
    }

    @Test
    fun aCardIsSetToTurnOnTheNas() {
        var on = false
        val network = Samples.network.copy(interfaces = Samples.network.interfaces.map { it.copy(physical = it.up) })
        val wake = object : WakeActions {
            override val sshReady = true
            override fun configureSsh() = Unit
            override fun state(card: String) = flowOf(Section(WakeCard(supported = true, on = on)))
            override suspend fun enable(card: String): String? {
                done += card
                on = true
                return null
            }
        }
        show { NetworkScreen(Section(network), emptySet(), false, wake) { _, _ -> } }
        tap("Activar Wake-on-LAN")
        compose.onNodeWithText("También tiene que estar activado en la BIOS", substring = true).assertExists()
        compose.onNodeWithText("Activar Wake-on-LAN").assertDoesNotExist()
        assertEquals(listOf<Any>("enp3s0"), done)
    }

    @Test
    fun networkIsCheckedBeforeItIsSent() {
        show { NetworkScreen(Section(Samples.network), emptySet(), false) { old, new -> done += old; done += new } }
        tap("Cambiar")
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        type("Puerta de enlace", "192.168.1.300")
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        type("Puerta de enlace", "192.168.1.254")
        compose.onNodeWithText("Si te equivocas", substring = true).assertExists()
        compose.onNodeWithText("Guardar").assertIsEnabled()
        tap("Guardar")
        assertEquals(listOf(Samples.network.settings, Samples.network.settings.copy(gateway = "192.168.1.254")), done)
    }

    @Test
    fun readOnlyModeOffersNoChanges() {
        show {
            androidx.compose.foundation.layout.Column {
                val part = androidx.compose.ui.Modifier.weight(1f)
                androidx.compose.foundation.layout.Box(part) { Shares(readOnly = true) }
                androidx.compose.foundation.layout.Box(part) { Users(readOnly = true) }
                androidx.compose.foundation.layout.Box(part) { BackupsScreen(Samples.backups, Samples.datasets, emptySet(), true, backupActions) }
                androidx.compose.foundation.layout.Box(part) { NetworkScreen(Section(Samples.network), emptySet(), true) { _, _ -> } }
            }
        }
        listOf("Compartir una carpeta", "Crear usuario", "Programar snapshots", "Ejecutar ahora", "Detener", "Cambiar").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        assertEquals(0, compose.onAllNodes(hasContentDescription("Opciones de", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun schedulesAreReadAloud() {
        assertEquals("cada hora", schedule(Schedule()))
        assertEquals("cada 15 minutos", schedule(Schedule(minute = "*/15")))
        assertEquals("cada 6 horas", schedule(Schedule(hour = "*/6")))
        assertEquals("cada día a las 3:30", schedule(Schedule("30", "3")))
        assertEquals("los lunes, viernes a las 2:00", schedule(Schedule("00", "2", dow = "mon,fri")))
        assertEquals("el día 1 de cada mes a las 0:00", schedule(Schedule(hour = "0", dom = "1")))
        assertEquals("cron: 0 0 1 */3 *", schedule(Schedule(hour = "0", dom = "1", month = "*/3")))
        assertEquals("cron: 0 9 * * 1-5", schedule(Schedule(hour = "9", dow = "1-5")))
    }

    @Test
    fun validationErrorsLoseTheirCodes() = assertEquals(
        "The username \"luis\" already exists.\nPassword is required",
        describe(RpcException(-32602, "[EEXIST] user_create.username: The username \"luis\" already exists.\n[EINVAL] user_create.password: Password is required\n", "EINVAL")),
    )
}
