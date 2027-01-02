package com.vgege.nasmanager

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.AppContainer
import com.vgege.nasmanager.core.api.AppStats
import com.vgege.nasmanager.core.api.AppWorkloads
import com.vgege.nasmanager.core.api.CatalogApp
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.JobProgress
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.Pool
import com.vgege.nasmanager.core.api.PoolScan
import com.vgege.nasmanager.core.api.PoolSpace
import com.vgege.nasmanager.core.api.PoolStatus
import com.vgege.nasmanager.core.api.Realtime
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.core.api.SystemInfo
import com.vgege.nasmanager.core.api.Topology
import com.vgege.nasmanager.core.api.UpgradeSummary
import com.vgege.nasmanager.core.api.Vdev
import com.vgege.nasmanager.core.api.VdevStats
import com.vgege.nasmanager.core.form.questionField
import com.vgege.nasmanager.core.rpc.CertificateInfo
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.FormDraft
import com.vgege.nasmanager.data.NasData
import com.vgege.nasmanager.data.NasState
import com.vgege.nasmanager.data.Outcome
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.ui.AlertsScreen
import com.vgege.nasmanager.ui.AppsScreen
import com.vgege.nasmanager.ui.BackupsScreen
import com.vgege.nasmanager.ui.CatalogScreen
import com.vgege.nasmanager.ui.ConnectedContent
import com.vgege.nasmanager.ui.DashboardScreen
import com.vgege.nasmanager.ui.FormScreen
import com.vgege.nasmanager.ui.JobsScreen
import com.vgege.nasmanager.ui.MachinesScreen
import com.vgege.nasmanager.ui.MainScaffold
import com.vgege.nasmanager.ui.MoreScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.NetworkScreen
import com.vgege.nasmanager.ui.ServerFormScreen
import com.vgege.nasmanager.ui.ServicesScreen
import com.vgege.nasmanager.ui.SharesScreen
import com.vgege.nasmanager.ui.SnapshotActions
import com.vgege.nasmanager.ui.SnapshotsScreen
import com.vgege.nasmanager.ui.StorageScreen
import com.vgege.nasmanager.ui.Tab
import com.vgege.nasmanager.ui.UsersScreen
import com.vgege.nasmanager.ui.appKey
import com.vgege.nasmanager.widget.AppSummary
import com.vgege.nasmanager.widget.AppsWidget
import com.vgege.nasmanager.widget.NasWidget
import com.vgege.nasmanager.widget.PoolSummary
import com.vgege.nasmanager.widget.WidgetData
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders each screen with sample data and leaves the pictures in app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-w411dp-h891dp-xhdpi", application = TestApp::class)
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
        AppState(listOf(server)), server, state, tab, SnackbarHostState(), {}, {}, {}, {}, { reboots++ }, {},
    ) {
        ConnectedContent(state, {}, {}, {}) {
            when (tab) {
                Tab.Storage -> StorageScreen(it, false) { _, _ -> }
                Tab.More -> MoreScreen(it.pendingAlerts) {}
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
    fun alerts() = shoot("alertas") { AlertsScreen(DATA, false, true, {}, {}, {}) }

    @Test
    fun more() = shoot("mas") { Main(Tab.More) }

    @Composable
    private fun Apps(readOnly: Boolean = false, busy: Set<String> = emptySet(), apps: List<NasApp> = APPS) = AppsScreen(
        Section(apps), busy, readOnly,
        stats = mapOf(
            "jellyfin" to AppStats(12.4, 851_443_712, 48_000, 3_900_000, 0, 1_258_291),
            "nextcloud" to AppStats(0.4, 1_412_876_800, 320, 180, null, null), "mi-web" to AppStats(0.0, 0, 0, 0, 0, 0),
        ),
        logs = { _, _ -> flowOf(Section(listOf("[INFO] Starting server", "[INFO] Listening on port 8096"))) },
        upgradeSummary = { flowOf(Section(UpgradeSummary("10.9.12", "Corrige la reproducción."))) },
        onAction = { app, action -> done += "${app.name} $action" },
        onOpenUrl = { done += it },
        onShell = { app, container -> done += "${app.name} ${container.id}" },
        onConfigure = { done += "${it.name} configure" },
        onDelete = { app, withData -> done += "${app.name} delete $withData" },
        onUpgradeAll = { chosen -> done += "upgrade ${chosen.joinToString { it.name }}" },
    )

    @Test
    fun searchingAnApp() {
        shoot("apps-buscar") { Apps() }
        compose.onAllNodesWithText("CPU").assertCountEquals(2)
        compose.onNodeWithText("Escribe 1,2 MiB/s").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("NEXT")
        compose.onNodeWithText("Jellyfin").assertDoesNotExist()
        compose.onNodeWithText("nextcloud").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("nada")
        compose.onNodeWithText("No hay nada que coincida.").assertExists()
        compose.onNodeWithContentDescription("Borrar la búsqueda").performClick()
        compose.onNodeWithText("Jellyfin").assertExists()
    }

    private fun question(text: String) = questionField(kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)

    @Test
    fun installForm() {
        val fields = listOf(
            question("""{"variable": "TZ", "label": "Zona horaria", "schema": {"type": "string", "default": "Europe/Madrid", "enum": [{"value": "Europe/Madrid", "description": "Europe/Madrid"}]}}"""),
            question(
                """{"variable": "web", "label": "Página web", "description": "Cómo se llega a ella desde tu red.", "schema": {"type": "dict", "attrs": [
                    {"variable": "port", "label": "Puerto", "schema": {"type": "int", "default": 30080, "required": true}},
                    {"variable": "password", "label": "Contraseña", "schema": {"type": "string", "private": true, "required": true}},
                    {"variable": "https", "label": "Usar HTTPS", "schema": {"type": "boolean", "default": true}}]}}""",
            ),
            question(
                """{"variable": "folders", "label": "Carpetas", "schema": {"type": "list", "default": ["/mnt/tank/media"], "items": [
                    {"variable": "path", "label": "Carpeta", "schema": {"type": "hostpath", "required": true}}]}}""",
            ),
        )
        val draft = FormDraft("Instalar Fototeca", listOf("Configuración" to fields), "Instalar", "Versión 3.1.") { _, _ -> Outcome("") }
        shoot("install") { FormScreen(draft, { _, _ -> Section() }, {}, {}) }
    }

    @Test
    fun catalog() = shoot("catalog") {
        CatalogScreen(
            Section(
                listOf(
                    CatalogApp("jellyfin", "Jellyfin", "Vídeo y música en casa.", "community", listOf("media"), installed = true, version = "10.9.12"),
                    CatalogApp("nextcloud", "Nextcloud", "Ficheros, calendario y contactos.", categories = listOf("productivity"), version = "32.0"),
                ),
            ),
            setOf("catalog:stable/nextcloud"), false, {}, {},
        )
    }

    @Test
    fun widget() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.setTheme(R.style.Theme_NasManager)
        val data = WidgetData(
            listOf(PoolSummary("tank", true, 0.62f, 3_400_000_000_000), PoolSummary("copias", true, 0.31f, 1_200_000_000_000)),
            listOf("Hay una actualización de TrueNAS"), at = System.currentTimeMillis(),
        )
        fun draw(data: WidgetData, height: Int): Pair<Bitmap, android.view.View> {
            val view = NasWidget.views(context, 1, server, data, height).apply(context, android.widget.FrameLayout(context))
            val density = context.resources.displayMetrics.density
            val exactly = { dp: Int -> android.view.View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), android.view.View.MeasureSpec.EXACTLY) }
            view.measure(exactly(260), exactly(height))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) } to view
        }
        val (picture, view) = draw(data, 180)
        File("build/screenshots/widget.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(android.view.View.VISIBLE, view.findViewById<android.view.View>(R.id.pool2).visibility)
        assertEquals(android.view.View.GONE, view.findViewById<android.view.View>(R.id.pool3).visibility)
        // Whatever its size, when it was true is never cut off.
        listOf(110, 140, 180, 250).forEach { height ->
            val time = draw(data, height).second.findViewById<android.view.View>(R.id.time)
            assertEquals("$height", true, time.bottom <= (time.parent as android.view.View).height && time.height > 0)
        }
        val options = android.os.Bundle().apply {
            putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
            putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 180)
        }
        assertEquals(180, NasWidget.height(context, options))
        val old = draw(data.copy(failure = "x", at = 1_000), 180).second.findViewById<android.widget.TextView>(R.id.time).text
        assertEquals(true, old.startsWith("Sin conexión · datos de"))
    }

    @Test
    fun appsWidget() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.setTheme(R.style.Theme_NasManager)
        val some = listOf(
            AppSummary("Nextcloud", "STOPPED", false), AppSummary("Immich", "RUNNING", true), AppSummary("Jellyfin", "RUNNING", false),
            AppSummary("Pi-hole", "RUNNING", false), AppSummary("Syncthing", "RUNNING", false), AppSummary("Vaultwarden", "RUNNING", false),
        )
        fun draw(apps: List<AppSummary>?, height: Int): Pair<Bitmap, android.view.View> {
            val data = WidgetData(at = System.currentTimeMillis(), apps = apps)
            val view = AppsWidget.views(context, 1, server, data, height).apply(context, android.widget.FrameLayout(context))
            val density = context.resources.displayMetrics.density
            val exactly = { dp: Int -> android.view.View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), android.view.View.MeasureSpec.EXACTLY) }
            view.measure(exactly(260), exactly(height))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) } to view
        }
        fun text(view: android.view.View, id: Int) = view.findViewById<android.widget.TextView>(id).text.toString()
        val (picture, view) = draw(some, 180)
        File("build/screenshots/widget-apps.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals("1 app por actualizar", text(view, R.id.status))
        assertEquals(listOf("● Immich · En marcha · ↑", "● Jellyfin · En marcha", "y 4 más"), text(view, R.id.apps).lines())
        listOf(110, 140, 180, 250, 400).forEach { height ->
            val time = draw(some, height).second.findViewById<android.view.View>(R.id.time)
            assertEquals("$height", true, time.bottom <= (time.parent as android.view.View).height && time.height > 0)
        }
        assertEquals("1 app ha fallado", text(draw(some + AppSummary("Plex", "CRASHED", false), 180).second, R.id.status))
        assertEquals("1 de 2 en marcha", text(draw(listOf(some[0], some[2]), 180).second, R.id.status))
        assertEquals("No hay apps", text(draw(emptyList(), 180).second, R.id.status))
        assertEquals("No se pueden ver las apps", text(draw(null, 180).second, R.id.status))
    }

    private val done = mutableListOf<String>()

    private fun menu(title: String, option: String) {
        compose.onNode(hasContentDescription("Opciones de $title")).performClick()
        compose.onNodeWithText(option).performClick()
    }

    @Test
    fun apps() = shoot("apps") { Apps(busy = setOf(appKey("nextcloud"))) }

    @Test
    fun appLogs() {
        compose.setContent { NasTheme(true) { Surface(color = MaterialTheme.colorScheme.background) { Apps() } } }
        menu("Jellyfin", "Ver registros")
        compose.onNodeWithText("jellyfin").performClick()
        compose.onNodeWithText("[INFO] Listening on port 8096").assertExists()
        save("registros")
    }

    @Test
    fun appActions() {
        compose.setContent { NasTheme { Apps() } }
        // Only one of its two containers is running, so there is nothing to ask.
        menu("Jellyfin", "Abrir consola")
        menu("Jellyfin", "Detener")
        assertEquals(listOf("jellyfin c1"), done)
        compose.onNodeWithText("Detener").performClick()
        compose.onNodeWithText("Actualizar").performClick()
        compose.onNodeWithText("10.9.11 → 10.9.12").assertExists()
        compose.onAllNodesWithText("Actualizar")[1].performClick()
        compose.onNodeWithText("Iniciar").performClick()
        assertEquals(listOf("jellyfin c1", "jellyfin Stop", "jellyfin Upgrade", "mi-web Start"), done)
    }

    @Test
    fun updatesSeveralApps() {
        // One is stopped, and so cannot be updated.
        val more = APPS.map { if (it.name == "jellyfin") it else NasApp(it.name, it.state, upgradeAvailable = true, version = it.version) } +
            NasApp("immich", "RUNNING", upgradeAvailable = true, version = "2.0.0")
        compose.setContent { NasTheme { Apps(apps = more) } }
        save("actualizar-apps")
        compose.onNodeWithText("3 apps por actualizar").assertExists()
        compose.onNodeWithText("Actualizar todas").performClick()
        compose.onNodeWithText("Actualizar 3").performClick()
        compose.onNodeWithText("Elegir cuáles").performClick()
        compose.onNodeWithText("Actualizar 0").assertIsNotEnabled()
        compose.onNodeWithText("Todas").performClick()
        compose.onAllNodesWithText("nextcloud").onLast().performClick()
        compose.onNodeWithText("Actualizar 2").performClick()
        assertEquals(listOf("upgrade jellyfin, nextcloud, immich", "upgrade jellyfin, immich"), done)
    }

    @Test
    fun aSingleUpdateNeedsNoList() {
        compose.setContent { NasTheme { Apps() } }
        compose.onNodeWithText("Actualizar todas").assertDoesNotExist()
    }

    @Test
    fun readOnlyAppsOfferNoChanges() {
        compose.setContent { NasTheme { Apps(readOnly = true) } }
        compose.onNodeWithText("Actualizar").assertDoesNotExist()
        compose.onNodeWithText("Iniciar").assertDoesNotExist()
        compose.onNode(hasContentDescription("Opciones de Jellyfin")).performClick()
        listOf("Detener", "Reiniciar", "Volver a desplegar", "Abrir consola").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("Ver registros").assertExists()
    }

    @Test
    fun machines() = shoot("maquinas") {
        MachinesScreen(
            Section(
                listOf(
                    Machine(Machine.Kind.VM, "1", "debian", "RUNNING", isVm = true, cpus = "4", memory = 4L shl 30, autostart = true),
                    Machine(Machine.Kind.VM, "2", "windows", "SUSPENDED", isVm = true, cpus = "2", memory = 8L shl 30),
                ),
            ),
            Section(listOf(Machine(Machine.Kind.CONTAINER, "7", "alpine", "STOPPED"))),
            emptySet(), false, noMachineActions, {}, {},
        )
    }

    @Test
    fun machinesShowWhatCouldBeLoaded() {
        compose.setContent {
            NasTheme {
                MachinesScreen(
                    Section(listOf(Machine(Machine.Kind.VM, "1", "debian", "RUNNING", isVm = true))),
                    Section(error = "Tu usuario no tiene permiso para esto"), emptySet(), false, noMachineActions, {}, {},
                )
            }
        }
        compose.onNodeWithText("debian").assertExists()
    }

    @Test
    fun services() = shoot("servicios") {
        ServicesScreen(
            Section(listOf(NasService(1, "cifs", true, "RUNNING"), NasService(2, "nfs", false, "STOPPED"), NasService(3, "ssh", true, "RUNNING"))),
            setOf("service:nfs"), false, { _, _ -> }, { _, _ -> },
        )
    }

    @Test
    fun jobs() = shoot("tareas") {
        JobsScreen(
            Section(
                listOf(
                    Job(3, "cloudsync.sync", "Copia a la nube", "RUNNING", JobProgress(42.0, "Transferring files"), abortable = true, started = 1_761_050_000_000),
                    Job(2, "replication.run", null, "FAILED", error = "[EFAULT] Connection refused", started = 1_761_040_000_000),
                    Job(1, "pool.scrub.scrub", null, "SUCCESS", started = 1_761_000_000_000),
                ),
            ),
            false,
        ) {}
    }

    @Test
    fun shares() = shoot("carpetas") { SharesScreen(Samples.shares, Samples.services, Samples.datasets, emptySet(), false, stub()) }

    @Test
    fun users() = shoot("usuarios") { UsersScreen(Section(Samples.users), Section(Samples.groups), "demo", emptySet(), false, stub()) }

    @Test
    fun backups() = shoot("copias") { BackupsScreen(Samples.backups, Samples.datasets, emptySet(), false, stub()) }

    @Test
    fun network() = shoot("red") { NetworkScreen(Section(Samples.network), emptySet(), false) { _, _ -> } }

    /** For screens whose buttons are not pressed. */
    private inline fun <reified T> stub(): T =
        java.lang.reflect.Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

    @Test
    fun rollbackWarnsAboutNewerSnapshots() {
        val actions = object : SnapshotActions {
            override fun create(dataset: String, name: String, recursive: Boolean) = Unit
            override fun rollback(snapshot: Snapshot, destroyNewer: Boolean) { done += "rollback ${snapshot.id} $destroyNewer" }
            override fun delete(snapshot: Snapshot) = Unit
            override fun clone(snapshot: Snapshot, newDataset: String) = Unit
        }
        val list = listOf(
            Snapshot("tank/fotos@b", 200, 1_761_050_000_000, 120_000_000, 1),
            Snapshot("tank/fotos@a", 100, 1_761_000_000_000, 90_000_000, 1),
        )
        val datasets = listOf(Dataset("tank", false, 5 * TB, 3 * TB), Dataset("tank/fotos", false, TB, 3 * TB))
        compose.setContent {
            NasTheme(true) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    SnapshotsScreen(Section(datasets), { flowOf(Section(list)) }, emptySet(), false, actions)
                }
            }
        }
        save("datasets")
        compose.onNodeWithText("fotos").performClick()
        save("snapshots")
        menu("a", "Restaurar")
        compose.onNodeWithText("También se borrará 1 snapshot más reciente", substring = true).assertExists()
        assertEquals(emptyList<String>(), done)
        compose.onNodeWithText("Restaurar").performClick()
        menu("b", "Restaurar")
        compose.onNodeWithText("Restaurar").performClick()
        assertEquals(listOf("rollback tank/fotos@a true", "rollback tank/fotos@b false"), done)
    }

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
        compose.onNode(hasContentDescription("Más opciones")).performClick()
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

        val APPS = listOf(
            NasApp(
                "jellyfin", "RUNNING", upgradeAvailable = true, version = "10.9.11",
                metadata = buildJsonObject { put("title", "Jellyfin") },
                portals = mapOf("Web UI" to "http://192.168.1.10:8096/"),
                workloads = AppWorkloads(listOf(AppContainer("c1", "jellyfin", state = "running"), AppContainer("c2", "permissions", state = "exited"))),
            ),
            NasApp("nextcloud", "RUNNING", version = "31.0.1", workloads = AppWorkloads(listOf(AppContainer("c3", "nextcloud", state = "running")))),
            NasApp("mi-web", "STOPPED", custom = true, version = "1.0.0"),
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
