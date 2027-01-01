package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.cronJobs
import com.vgege.nasmanager.core.api.machineDevices
import com.vgege.nasmanager.core.api.permissions
import com.vgege.nasmanager.core.api.startupTasks
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.data.FormDraft
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.containerDraft
import com.vgege.nasmanager.data.cronDraft
import com.vgege.nasmanager.data.vmDraft
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import com.vgege.nasmanager.ui.DevicesScreen
import com.vgege.nasmanager.ui.FormScreen
import com.vgege.nasmanager.ui.MachinesScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.PermissionsScreen
import com.vgege.nasmanager.ui.TaskActions
import com.vgege.nasmanager.ui.TasksScreen
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the screens of machines, tasks and permissions with what the simulated NAS answers, to look at them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-w411dp-h891dp-xhdpi", application = TestApp::class)
class MachineShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        compose.setContent { NasTheme(true) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }
        File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun shoot(name: String, draft: FormDraft) = shoot(name) { FormScreen(draft, { _, _ -> Section() }, {}, {}) }

    private fun <T> nas(ask: suspend TrueNasApi.() -> T): T = MockNas(Release.V26).start().use { nas ->
        runBlocking {
            val print = try {
                RpcClient.connect("127.0.0.1", nas.port, null).close()
                error("The certificate should have been rejected")
            } catch (e: UntrustedCertificateException) {
                e.certificate.sha256
            }
            val rpc = RpcClient.connect("127.0.0.1", nas.port, print)
            try {
                TrueNasApi(rpc, readOnly = false).run { login(MockNas.USERNAME, MockNas.API_KEY); ask() }
            } finally {
                rpc.close()
            }
        }
    }

    @Test
    fun newVirtualMachine() = shoot("vm-nueva", nas { vmDraft() })

    @Test
    fun newContainer() = shoot("contenedor-nuevo", nas { containerDraft() })

    @Test
    fun newTask() = shoot("tarea-nueva", nas { cronDraft(null) }.apply { set("frequency", JsonPrimitive("weekly")) })

    @Test
    fun machines() {
        val (vms, containers) = nas { virtualMachines() to containers() }
        shoot("maquinas-nuevas") { MachinesScreen(Section(vms), Section(containers), emptySet(), false, noMachineActions, {}, {}) }
    }

    @Test
    fun devices() {
        val (machine, devices) = nas { virtualMachines().first().let { it to machineDevices(it) } }
        shoot("dispositivos") { DevicesScreen(machine.copy(state = "STOPPED"), Section(devices), false, false, {}, { _, _ -> }, {}) }
    }

    @Test
    fun tasks() {
        val (cron, startup) = nas { cronJobs() to startupTasks() }
        val actions = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TaskActions::class.java)) { _, _, _ -> } as TaskActions
        val paused = CronJob(9, "rsync -a /mnt/tank/fotos /mnt/backup/fotos", "Copia de las fotos", "marta", false, schedule = Schedule("30", "2", dow = "sun"))
        shoot("tareas-programadas") { TasksScreen(Section(cron + paused), Section(startup), emptySet(), false, actions) }
    }

    @Test
    fun folderPermissions() {
        val permissions = nas { permissions("/mnt/tank/media") }
        shoot("permisos") { PermissionsScreen(permissions.path, Section(permissions), Samples.users, Samples.groups, false, false, { _, _, _ -> }, {}) }
    }
}
