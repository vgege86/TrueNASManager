package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolScan
import com.vgege.nasmanager.core.api.PoolSpace
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.Realtime
import com.vgege.nasmanager.core.api.SystemInfo
import com.vgege.nasmanager.core.api.Topology
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.VdevStats
import com.vgege.nasmanager.core.rpc.CertificateInfo
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.ui.AlertsScreen
import com.vgege.nasmanager.ui.ConnectedContent
import com.vgege.nasmanager.ui.DashboardScreen
import com.vgege.nasmanager.ui.MainScaffold
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.ServerFormScreen
import com.vgege.nasmanager.ui.StorageScreen
import com.vgege.nasmanager.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders each screen with sample data and leaves the pictures in app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-w411dp-h891dp-xhdpi", application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val server = Server(id = "1", name = "NAS de casa", host = "nas.local", username = "app", apiKey = "x")
    private var reboots = 0

    private fun shoot(name: String, dark: Boolean = true, content: @Composable () -> Unit) {
        compose.setContent {
            NasTheme(dark) { Surface(color = MaterialTheme.colorScheme.background, content = content) }
        }
        save(name)
    }

    private fun save(name: String) {
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Composable
    private fun Main(tab: Tab, state: NasState = NasState.Ready(DATA)) = MainScaffold(
        AppState(listOf(server)), server, state, tab, SnackbarHostState(), {}, {}, {}, {}, {}, { reboots++ }, {},
    ) {
        ConnectedContent(state, {}, {}, {}) {
            when (tab) {
                Tab.Storage -> StorageScreen(it, false) { _, _ -> }
                Tab.Alerts -> AlertsScreen(it, false, {}, {})
                else -> DashboardScreen(it) {}
            }
        }
    }

    @Test
    fun dashboard() = shoot("panel") { Main(Tab.Dashboard) }

    @Test
    fun dashboardLight() = shoot("panel-claro", dark = false) { Main(Tab.Dashboard) }

    @Test
    fun storage() = shoot("discos") { Main(Tab.Storage) }

    @Test
    fun alerts() = shoot("alertas") { Main(Tab.Alerts) }

    @Test
    fun form() = shoot("formulario") { ServerFormScreen(null, null, {}, {}, {}) }

    @Test
    fun certificate() = shoot("certificado") {
        val certificate = CertificateInfo(List(32) { "%02X".format(it * 7) }.joinToString(":"), "CN=localhost", "CN=localhost", 1_900_000_000_000)
        Main(Tab.Dashboard, NasState.Untrusted(certificate, changed = false))
    }

    @Test
    fun rebootNeedsConfirmation() {
        compose.setContent { NasTheme { Main(Tab.Dashboard) } }
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Más opciones")).performClick()
        compose.onNodeWithText("Reiniciar el NAS").performClick()
        assertEquals(0, reboots)
        compose.onNodeWithText("Reiniciar").performClick()
        assertEquals(1, reboots)
    }

    private companion object {
        const val TB = 1_000_000_000_000L

        fun mirror(status: String, vararg disks: Vdev) =
            Topology(data = listOf(Vdev("mirror-0", "MIRROR", status, children = disks.toList())))

        val POOLS = listOf(
            PoolStatus(
                Pool(
                    1, "tank", "ONLINE", fragmentation = "4",
                    scan = PoolScan("SCRUB", "SCANNING", 37.5, 0, 5_400),
                    topology = mirror("ONLINE", Vdev("sda", "DISK", "ONLINE", "sda"), Vdev("sdb", "DISK", "ONLINE", "sdb")),
                ),
                PoolSpace(5 * TB, 3 * TB),
            ),
            PoolStatus(
                Pool(
                    2, "backup", "DEGRADED", healthy = false, fragmentation = "21",
                    statusDetail = "One or more devices are faulted in response to persistent errors.",
                    topology = mirror(
                        "DEGRADED",
                        Vdev("sdc", "DISK", "ONLINE", "sdc", VdevStats(checksumErrors = 3)),
                        Vdev("123", "DISK", "FAULTED"),
                    ),
                ),
                PoolSpace(9 * TB / 10, TB / 10),
            ),
        )

        val DATA = NasData(
            info = Section(SystemInfo("25.10.3", "nas", 32_000_000_000, "Intel Core i5-12400", 12, uptimeSeconds = 1_051_382.0)),
            alerts = Section(
                listOf(
                    Alert("a", "CRITICAL", formatted = "Pool backup state is DEGRADED:<br>One or more devices are faulted.", datetime = 1_761_040_000_000),
                    Alert("b", "WARNING", text = "Disk sdc is running hot.", datetime = 1_761_050_000_000),
                    Alert("c", "INFO", text = "UPS is on line power.", dismissed = true, datetime = 1_761_000_000_000),
                ),
            ),
            pools = Section(POOLS),
            disks = Section(
                listOf(
                    DiskStatus(Disk(name = "sda", serial = "WD-0001", model = "WDC WD40EFPX", size = 4 * TB, type = "HDD", pool = "tank"), 34.0),
                    DiskStatus(Disk(name = "sdc", serial = "ST-0001", model = "ST1000DM010", size = TB, type = "HDD", pool = "backup"), 47.0),
                    DiskStatus(Disk(name = "nvme0n1", serial = "NV-0001", model = "Samsung SSD 980", size = TB / 2, type = "SSD", pool = "boot-pool"), null),
                ),
            ),
            realtime = Realtime(23.4, 51.0, 33_554_432_000, 9_500_000_000, 14_000_000_000, 42_000_000.0, 250_000.0, 5_242_880.0, 1_048_576.0),
            cpuHistory = List(45) { 25f + 18f * kotlin.math.sin(it / 3f) },
            networkHistory = List(45) { 40f + 30f * kotlin.math.sin(it / 5f) },
        )
    }
}
