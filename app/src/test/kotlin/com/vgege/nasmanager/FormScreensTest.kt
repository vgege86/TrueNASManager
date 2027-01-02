package com.vgege.nasmanager

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.PathEntry
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.form.at
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.data.FormDraft
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.configureDraft
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.data.installDraft
import com.vgege.nasmanager.data.methodDraft
import com.vgege.nasmanager.data.updateDraft
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import com.vgege.nasmanager.ui.CatalogScreen
import com.vgege.nasmanager.ui.FormScreen
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.ServiceActions
import com.vgege.nasmanager.ui.ServiceScreen
import com.vgege.nasmanager.widget.APP
import com.vgege.nasmanager.widget.WidgetData
import com.vgege.nasmanager.widget.summary
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The forms made from what the NAS describes, filled in on the screen and sent to the simulated one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class FormScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val nas = MockNas(Release.V26).start()
    private val fingerprint = runBlocking {
        try {
            RpcClient.connect("127.0.0.1", nas.port, null).close()
            error("The certificate should have been rejected")
        } catch (e: UntrustedCertificateException) {
            e.certificate.sha256
        }
    }
    private val rpc = runBlocking { RpcClient.connect("127.0.0.1", nas.port, fingerprint) }
    private val api = TrueNasApi(rpc, readOnly = false).also { runBlocking { it.login(MockNas.USERNAME, MockNas.API_KEY) } }
    private var submitted = 0
    private var closed = 0

    @After
    fun tearDown() {
        rpc.close()
        nas.close()
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent { NasTheme { content() } }
    private fun show(draft: FormDraft) = show {
        FormScreen(draft, { _, _ -> Section(listOf(PathEntry("media"), PathEntry("fotos"))) }, { submitted++ }, { closed++ })
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun reach(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    private fun type(label: String, text: String) {
        reach(label)
        compose.onNode(hasText(label) and hasSetTextAction()).performTextReplacement(text)
    }

    private fun send(draft: FormDraft) = runBlocking { draft.submit(api, draft) {} }
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun install() = runBlocking { api.installDraft(api.catalog().first { it.name == "fototeca" }) }

    @Test
    fun anAppIsInstalled() {
        val draft = install()
        show(draft)
        tap("Instalar")
        assertEquals(0, submitted)
        compose.onAllNodesWithText("Falta «Contraseña»").onFirst().assertExists()
        type("Nombre", "fotos")
        type("Puerto web", "8080")
        type("Contraseña *", "12345678")
        tap("Instalar")
        assertEquals(1, submitted)
        send(draft)
        val sent = nas.sent("app.create")[0].jsonObject
        assertEquals(JsonPrimitive("fotos"), sent["app_name"])
        assertEquals(json("""{"port": 8080, "password": "12345678", "hosts": []}"""), sent["values"]!!.jsonObject["web"])
    }

    @Test
    fun whatIsChosenBringsItsOwnFields() {
        val draft = install()
        show(draft)
        reach("Tipo")
        compose.onNodeWithText("Espacio propio de la app").assertExists()
        compose.onNode(hasContentDescription("Elegir Tipo") or hasClick("Elegir Tipo")).performClick()
        tap("Carpeta del NAS")
        reach("Elegir")
        compose.onAllNodesWithText("Elegir").onFirst().performClick()
        compose.onNodeWithText("Usar esta").assertIsNotEnabled()
        tap("media")
        compose.waitForIdle()
        tap("Usar esta")
        val library = draft.values["storage"]!!.jsonObject["library"]!!.jsonObject
        assertEquals("/mnt/media", (library["host_path_config"]!!.jsonObject["path"] as JsonPrimitive).content)
    }

    private fun hasClick(label: String) = androidx.compose.ui.test.SemanticsMatcher("click label is $label") {
        it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label == label
    }

    @Test
    fun anInstalledAppIsConfigured() {
        val draft = runBlocking { api.configureDraft("jellyfin", "Jellyfin", custom = false) }
        show(draft)
        type("Puerto web", "9000")
        tap("Guardar")
        assertEquals(0, submitted)
        compose.onAllNodesWithText("Guardar").onLast().performClick()
        assertEquals(1, submitted)
        send(draft)
        val values = nas.sent("app.update")[1].jsonObject["values"]!!.jsonObject
        assertEquals(json("""{"port": 9000, "password": "secreta-1", "hosts": ["nas.local"]}"""), values["web"])
    }

    @Test
    fun nothingIsLostWithoutAsking() {
        val draft = install()
        show(draft)
        type("Puerto web", "1")
        tap("Cancelar")
        assertEquals(0, closed)
        tap("Descartar")
        assertEquals(1, closed)
    }

    @Test
    fun theServerErrorsNameTheField() {
        val draft = install()
        val error = JobException("[EINVAL] app_create.web.port: The port is being used\n[EFAULT] Otra cosa")
        assertEquals("«Puerto web»: The port is being used\nOtra cosa", describe(error) { draft.root.at(it)?.label })
        assertEquals("The port is being used\nOtra cosa", describe(error))
    }

    @Test
    fun anythingInTheApiCanBeEdited() {
        val methods = runBlocking { api.apiMethods("cronjob") }
        val rows = runBlocking { api.contents(methods.first { it.action == "query" }) }
        val opened = mutableListOf<String>()
        show {
            ServiceScreen(
                Section(methods), Section(rows), settings = false, readOnly = false,
                object : ServiceActions {
                    override fun open(method: ApiMethod, known: Map<String, JsonElement>) { opened += "${method.name} $known" }
                    override fun update(method: ApiMethod, id: JsonElement?, current: JsonObject) { opened += "${method.name} $id" }
                    override fun delete(method: ApiMethod, id: JsonElement, title: String) { opened += "${method.name} $id $title" }
                },
            )
        }
        tap("Crear")
        tap("Limpieza")
        reach("Editar")
        tap("Editar")
        reach("cronjob.run")
        tap("cronjob.run")
        reach("Borrar")
        tap("Borrar")
        compose.onAllNodesWithText("Borrar").onLast().performClick()
        assertEquals(listOf("cronjob.create {}", "cronjob.update 1", "cronjob.run {id=1}", "cronjob.delete 1 Limpieza"), opened)

        val update = updateDraft(methods.first { it.action == "update" }, JsonPrimitive(1), "Limpieza", rows[0])!!
        update.set("description", JsonPrimitive("Otra"))
        send(update)
        assertEquals("""[1,{"description":"Otra"}]""", nas.sent("cronjob.update").toString())
        val create = methodDraft(methods.first { it.action == "create" })
        create.set("command", JsonPrimitive("date"))
        create.set("user", JsonPrimitive("root"))
        assertEquals(emptyList<Any>(), create.problems())
        send(create)
        assertEquals(JsonPrimitive("date"), nas.sent("cronjob.create")[0].jsonObject["command"])
        assertEquals(JsonPrimitive("hecho"), send(methodDraft(methods.first { it.action == "run" }, mapOf("id" to JsonPrimitive(1)))).answer)
    }

    @Test
    fun readOnlyModeOffersNoChanges() {
        val methods = runBlocking { api.apiMethods("cronjob") }
        val rows = runBlocking { api.contents(methods.first { it.action == "query" }) }
        val nothing = object : ServiceActions {
            override fun open(method: ApiMethod, known: Map<String, JsonElement>) = Unit
            override fun update(method: ApiMethod, id: JsonElement?, current: JsonObject) = Unit
            override fun delete(method: ApiMethod, id: JsonElement, title: String) = Unit
        }
        show { ServiceScreen(Section(methods), Section(rows), settings = false, readOnly = true, nothing) }
        compose.onNodeWithText("Crear").assertDoesNotExist()
        compose.onNodeWithText("cronjob.run").assertDoesNotExist()
        tap("Limpieza")
        compose.onNodeWithText("/root/limpiar.sh").assertExists()
        listOf("Editar", "Borrar", "cronjob.run").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun settingsThatCannotBeReadSaySo() {
        val nothing = object : ServiceActions {
            override fun open(method: ApiMethod, known: Map<String, JsonElement>) = Unit
            override fun update(method: ApiMethod, id: JsonElement?, current: JsonObject) = Unit
            override fun delete(method: ApiMethod, id: JsonElement, title: String) = Unit
        }
        show { ServiceScreen(Section(emptyList()), Section(emptyList()), settings = true, readOnly = false, nothing) }
        compose.onNodeWithText("Tu usuario no puede ver estos ajustes").assertExists()
    }

    @Test
    fun theCatalogIsSearched() {
        val catalog = runBlocking { api.catalog() }
        val chosen = mutableListOf<String>()
        show { CatalogScreen(Section(catalog), emptySet(), readOnly = false, { chosen += it.name }, { chosen += "compose" }, false, {}, { flowOf(Section()) }, {}) }
        reach("Jellyfin")
        reach("Buscar")
        compose.onNode(hasSetTextAction()).performTextReplacement("publicidad")
        compose.onNodeWithText("Jellyfin").assertDoesNotExist()
        reach("Instalar")
        compose.onNodeWithText("Instalar").assertIsEnabled().performClick()
        reach("Docker")
        tap("Docker Compose")
        assertEquals(listOf("adguard-home", "compose"), chosen)
    }

    @Test
    fun theWidgetKeepsWhatItKnew() = runBlocking {
        val server = Server(
            name = "Casa", host = "127.0.0.1", port = nas.port, username = MockNas.USERNAME, apiKey = MockNas.API_KEY, certificateSha256 = fingerprint,
        )
        val known = summary(server, WidgetData())
        assertNull(known.failure)
        assertTrue(known.pools.isNotEmpty() && known.at > 0)
        assertTrue(known.pools.all { it.used != null })
        // Apps are only looked at if something is to be said of them.
        nas.crash("jellyfin")
        assertTrue(summary(server, known).warnings.keys.none { it.startsWith(APP) })
        val stopped = summary(server.copy(notify = true), known)
        assertEquals("${APP}jellyfin", stopped.warnings.keys.single { it.startsWith(APP) })
        val failed = summary(server.copy(apiKey = "1-mal"), known)
        assertEquals("Usuario o clave API incorrectos", failed.failure)
        assertEquals(known, failed.copy(failure = null))
        assertEquals(known.pools, summary(server.copy(port = 1), known).pools)
        val away = server.copy(port = 1, otherHost = server.host, otherPort = server.port)
        assertNull("by the other address", summary(away, WidgetData()).failure)
        assertNull(known.apps)
        assertTrue(summary(server, known, apps = true).apps!!.any { it.state == "RUNNING" && it.name.isNotEmpty() })
    }
}
