package com.vgege.nasmanager

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.vgege.nasmanager.core.api.Access
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.MachineDevice
import com.vgege.nasmanager.core.api.PathEntry
import com.vgege.nasmanager.core.api.Permissions
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.StartupTask
import com.vgege.nasmanager.data.DeviceKind
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.startupDraft
import com.vgege.nasmanager.ui.DevicesScreen
import com.vgege.nasmanager.ui.FormScreen
import com.vgege.nasmanager.ui.MachineAction
import com.vgege.nasmanager.ui.MachineActions
import com.vgege.nasmanager.ui.MachinesScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.PermissionsScreen
import com.vgege.nasmanager.ui.TaskActions
import com.vgege.nasmanager.ui.TasksScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-h1400dp", application = TestApp::class)
class MachineScreensTest {
    @get:Rule
    val compose = createComposeRule()
    private val done = mutableListOf<String>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { NasTheme { content() } }
    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun options(name: String) = compose.onNodeWithContentDescription("Opciones de $name").performClick()
    private fun inDialog(text: String) = compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog()))

    private val debian = Machine(Machine.Kind.VM, "1", "debian", "RUNNING", isVm = true, display = true)
    private val windows = Machine(Machine.Kind.VM, "2", "windows", "STOPPED", isVm = true)
    private val alpine = Machine(Machine.Kind.CONTAINER, "7", "alpine", "STOPPED")

    private fun machines(readOnly: Boolean = false) = show {
        MachinesScreen(
            Section(listOf(debian, windows)), Section(listOf(alpine)), emptySet(), readOnly,
            object : MachineActions {
                override fun control(machine: Machine, action: MachineAction) { done += "$action ${machine.name}" }
                override fun createVm() { done += "vm" }
                override fun createContainer() { done += "contenedor" }
                override fun edit(machine: Machine) { done += "editar ${machine.name}" }
                override fun delete(machine: Machine, withData: Boolean) { done += "borrar ${machine.name} $withData" }
                override fun display(machine: Machine) { done += "pantalla ${machine.name}" }
            },
            onShell = {}, onDevices = { done += "dispositivos ${it.name}" },
        )
    }

    @Test
    fun machinesAreCreatedChangedAndDeleted() {
        machines()
        tap("+ Máquina virtual")
        tap("+ Contenedor")
        options("debian")
        compose.onNodeWithText("Borrar").assertDoesNotExist()
        tap("Ver su pantalla")
        options("debian")
        tap("Editar")
        options("windows")
        compose.onNodeWithText("Ver su pantalla").assertDoesNotExist()
        tap("Dispositivos")
        options("windows")
        tap("Borrar")
        tap("Borrar también sus discos, con todo lo que tienen")
        inDialog("Borrar").performClick()
        options("alpine")
        tap("Borrar")
        inDialog("Borrar").performClick()
        assertEquals(
            listOf("vm", "contenedor", "pantalla debian", "editar debian", "dispositivos windows", "borrar windows true", "borrar alpine false"), done,
        )
    }

    @Test
    fun onlyLookingNothingChanges() {
        machines(readOnly = true)
        compose.onNodeWithText("+ Contenedor").assertDoesNotExist()
        options("windows")
        compose.onNodeWithText("Dispositivos").assertExists()
        compose.onNodeWithText("Borrar").assertDoesNotExist()
        compose.onNodeWithText("Editar").assertDoesNotExist()
    }

    private val disk = MachineDevice("1", "DISK", Json.parseToJsonElement("""{"path": "/dev/zvol/tank/vm/debian"}""").jsonObject)

    @Test
    fun devicesAreAddedAndRemoved() {
        show {
            DevicesScreen(windows, Section(listOf(disk)), false, false, { done += "$it" }, { device, withDisk -> done += "quitar ${device.id} $withDisk" }, {})
        }
        listOf("+ Disco", "+ CD", "+ Red", "+ Pantalla").forEach(::tap)
        compose.onNodeWithText("tank/vm/debian").assertExists()
        options("Disco")
        tap("Quitar")
        tap("Borrar también tank/vm/debian con todo lo que tiene")
        inDialog("Quitar").performClick()
        assertEquals(DeviceKind.entries.filter { it != DeviceKind.Folder }.map { "$it" } + "quitar 1 true", done)
    }

    @Test
    fun aRunningMachineKeepsItsDevices() {
        show { DevicesScreen(debian, Section(listOf(disk)), false, false, {}, { _, _ -> }, {}) }
        compose.onNodeWithText("Para quitar alguno hay que apagarla antes.").assertExists()
        compose.onNodeWithContentDescription("Opciones de Disco").assertDoesNotExist()
    }

    @Test
    fun tasksAreRunPausedAndDeleted() {
        val job = CronJob(1, "/root/limpiar.sh", "", "root", schedule = Schedule("0", "4"))
        show {
            TasksScreen(
                Section(listOf(job)), Section(listOf(StartupTask(3, command = "echo hola", enabled = false, comment = "Saludo"))), emptySet(), false,
                object : TaskActions {
                    override fun edit(job: CronJob?) { done += "cron ${job?.id}" }
                    override fun edit(task: StartupTask?) { done += "arranque ${task?.id}" }
                    override fun run(job: CronJob) { done += "ejecutar ${job.id}" }
                    override fun enable(job: CronJob, enable: Boolean) { done += "cron $enable" }
                    override fun enable(task: StartupTask, enable: Boolean) { done += "arranque $enable" }
                    override fun delete(job: CronJob) { done += "borrar cron" }
                    override fun delete(task: StartupTask) { done += "borrar arranque" }
                },
            )
        }
        compose.onNodeWithText("cada día a las 4:00 · como root").assertExists()
        compose.onAllNodesWithText("Crear").onFirst().performClick()
        compose.onAllNodesWithText("Crear").onLast().performClick()
        tap("Ejecutar ahora")
        inDialog("Ejecutar").performClick()
        options("/root/limpiar.sh")
        tap("Pausar")
        options("Saludo")
        tap("Reanudar")
        options("Saludo")
        tap("Eliminar")
        inDialog("Eliminar").performClick()
        assertEquals(listOf("cron null", "arranque null", "ejecutar 1", "cron false", "arranque true", "borrar arranque"), done)
    }

    private val entries = """[{"tag": "owner@", "type": "ALLOW", "perms": {"BASIC": "FULL_CONTROL"}, "flags": {}, "id": -1},
        {"tag": "GROUP", "type": "ALLOW", "perms": {"READ_DATA": true}, "flags": {}, "id": 545, "who": "amigos"}]"""
    private val media = Permissions(
        "/mnt/tank/media", Permissions.Type.NFS4, "marta", "builtin_users", (Json.parseToJsonElement(entries) as kotlinx.serialization.json.JsonArray).map { it.jsonObject }, 0,
    )

    @Test
    fun permissionsAreGivenAndTakenAway() {
        show {
            PermissionsScreen("/mnt/tank/media", Section(media), Samples.users, Samples.groups, false, false, { _, access, owners ->
                done += access.map { "${it.who} ${it.name} ${it.level} ${it.id}" } + "${owners.user} ${owners.group} ${owners.recursive}"
            }, { done += "cerrar" })
        }
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        compose.onNodeWithText("marta (propietario)").assertExists()
        compose.onNodeWithText("Personalizado").assertExists()
        options("Grupo amigos")
        tap("Quitar el acceso")
        tap("Añadir")
        inDialog("Añadir").assertIsNotEnabled()
        tap("Elegir")
        tap("invitado")
        inDialog("Añadir").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Aplicarlo también", substring = true))
        tap("Aplicarlo también a todo lo que hay dentro")
        compose.onNodeWithText("Guardar").assertIsEnabled().performClick()
        inDialog("Guardar").performClick()
        assertEquals(listOf("OWNER  FULL null", "USER invitado READ 3001", "null null true"), done)
    }

    @Test
    fun aFileIsChosenAmongTheFolders() {
        val draft = startupDraft(null).apply { set("type", JsonPrimitive("SCRIPT")) }
        show {
            FormScreen(
                draft,
                { path, files ->
                    done += "$path $files"
                    Section(if (path == "/mnt") listOf(PathEntry("tank")) else listOf(PathEntry("inicio.sh", folder = false)))
                }, {}, {},
            )
        }
        compose.onNode(hasText("Elegir", substring = true) and hasClickAction()).performClick()
        tap("tank")
        tap("inicio.sh")
        compose.waitForIdle()
        assertEquals(JsonPrimitive("/mnt/tank/inicio.sh"), draft.values["script"])
        assertEquals(listOf("/mnt true", "/mnt/tank true"), done)
    }

    @Test
    fun whoCanIsSaidForLinuxToo() {
        val linux = Permissions("/mnt/tank/x", Permissions.Type.DISABLED, "marta", "amigos", emptyList(), 0b111_101_000)
        show { PermissionsScreen(linux.path, Section(linux), emptyList(), emptyList(), false, true, { _, _, _ -> }, {}) }
        listOf("Leer y escribir", "Solo leer", "Nada").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Guardar").assertDoesNotExist()
        assertEquals(Access.Level.NONE, linux.access.last().level)
    }
}
