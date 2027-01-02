package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.NotInstallableException
import com.vgege.nasmanager.core.form.Reason
import com.vgege.nasmanager.core.api.ApiService
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.arguments
import com.vgege.nasmanager.core.form.changes
import com.vgege.nasmanager.core.form.clean
import com.vgege.nasmanager.core.form.initial
import com.vgege.nasmanager.core.form.load
import com.vgege.nasmanager.core.form.problems
import com.vgege.nasmanager.core.form.start
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** The catalog and the advanced mode must work the same whichever TrueNAS answers. */
@RunWith(Parameterized::class)
class AdvancedTest(release: Release) {
    private val nas = MockNas(release).start()
    private val clients = mutableListOf<RpcClient>()

    @After
    fun tearDown() {
        clients.forEach { it.close() }
        nas.close()
    }

    private suspend fun api(readOnly: Boolean = false): TrueNasApi {
        val fingerprint = try {
            RpcClient.connect("127.0.0.1", nas.port, null).close()
            throw AssertionError("The certificate should have been rejected")
        } catch (e: UntrustedCertificateException) {
            e.certificate.sha256
        }
        val rpc = RpcClient.connect("127.0.0.1", nas.port, fingerprint).also { clients += it }
        return TrueNasApi(rpc, readOnly).also { it.login(MockNas.USERNAME, MockNas.API_KEY) }
    }

    private suspend inline fun <reified T : Throwable> failure(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        throw AssertionError("Expected ${T::class.simpleName}")
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun root(fields: List<Field>) = Field("", "", FieldType.Group(fields), required = true)

    @Test
    fun `an app of the catalog tells what it is`() = runBlocking {
        val api = api()
        val details = api.catalogDetails(api.catalog().first { it.name == "fototeca" })
        assertEquals("<p>Ordena las <b>fotos</b> por fecha y lugar.</p>", details.about)
        assertEquals(listOf("https://example.org/1.png"), details.screenshots)
        assertEquals(mapOf("host_network" to "Host Networking"), details.risks)
        assertEquals(true, details.asRoot)
        assertEquals("https://example.org/news", details.changes)
        // The home is not told twice.
        assertEquals(listOf("https://example.org/code"), details.sources)
        assertEquals(1_798_735_266_000, details.updated)
    }

    @Test
    fun `an app is installed from what was filled in`() = runBlocking {
        val api = api()
        val app = api.catalog().first { it.name == "fototeca" }
        val form = api.appForm(app)
        assertEquals("1.1.0", form.version)
        assertEquals(listOf("Configuración", "Almacenamiento"), form.groups.map { it.first })

        val root = root(form.fields)
        val empty = root.initial() as JsonObject
        assertEquals(listOf("Contraseña" to Reason.Missing), root.problems(empty).map { it.field.label to it.reason })
        val filled = JsonObject(empty + ("web" to json("""{"port": "8080", "password": "12345678", "hosts": ["nas.local"]}""")))
        val seen = mutableListOf<Job>()
        api.installApp(app, "fotos", form.version, root.clean(filled) as JsonObject) { seen += it }
        assertTrue(seen.isNotEmpty())
        assertTrue(api.apps().any { it.name == "fotos" })
        val values = nas.sent("app.create")[0].jsonObject["values"]
        // The hidden ones go too, and what depends on another choice does not.
        assertEquals(
            json(
                """{"TZ": "Etc/UTC", "release": "estable", "web": {"port": 8080, "password": "12345678", "hosts": ["nas.local"]},
                    "storage": {"library": {"type": "ix_volume", "ix_volume_config": {"dataset_name": "library"}}, "extra": []}}""",
            ),
            values,
        )

        val again = failure<Exception> { api.installApp(app, "fotos", form.version, JsonObject(emptyMap())) {} }
        assertTrue(again.message!!.contains("already exists"))
        val taken = failure<JobException> { api.installApp(app, "otra", form.version, json("""{"web": {"port": 80}}""")) {} }
        assertTrue(taken.message!!.contains("The port is being used"))
        assertNotNull(failure<NotInstallableException> { api.appForm(api.catalog().first { it.name == "futuro" }) }.version)
    }

    @Test
    fun `an installed app is edited and deleted`() = runBlocking {
        val api = api()
        val (form, values) = api.installedForm("jellyfin")
        val root = root(form.fields)
        val loaded = root.load(values) as JsonObject
        assertEquals(emptyList<Any>(), root.problems(loaded))
        assertFalse("ix_volumes" in loaded)
        api.configureApp("jellyfin", root.clean(JsonObject(loaded + ("TZ" to JsonPrimitive("Etc/UTC")))) as JsonObject) {}
        assertEquals(JsonPrimitive("Etc/UTC"), api.installedForm("jellyfin").second["TZ"])
        assertEquals("/mnt/tank/media", api.installedForm("jellyfin").second["storage"].toString().substringAfter("\"path\":\"").substringBefore('"'))

        api.deleteApp("jellyfin", withData = false)
        assertEquals(json("""{"remove_images": true, "remove_ix_volumes": false}"""), nas.sent("app.delete")[1])
        assertFalse(api.apps().any { it.name == "jellyfin" })
        api.installCompose("mia", "services: {}") {}
        assertTrue(api.apps().first { it.name == "mia" }.custom)
        api.setCompose("mia", json("""{"services": {}}""")) {}
        assertEquals("""["mia",{"custom_compose_config":{"services":{}}}]""", nas.sent("app.update").toString())
        assertEquals(listOf("fotos", "iso", "media"), api.folder("/mnt/tank").map { it.name })
    }

    @Test
    fun `any part of the API can be used from its own description`() = runBlocking {
        val api = api()
        assertEquals(
            listOf(ApiService.Kind.OTHER, ApiService.Kind.LIST, ApiService.Kind.SETTINGS), api.apiServices().map { it.kind },
        )
        val methods = api.apiMethods("cronjob").associateBy { it.action }
        val create = methods.getValue("create")
        val data = create.parameters.single()
        val started = create.parameters.start()
        assertEquals(setOf("command", "user"), data.problems(started[0]).map { it.path.substringAfterLast('.') }.toSet())
        val filled = JsonObject(started[0] as JsonObject + json("""{"command": "date", "user": "root"}"""))
        api.callMethod(create, create.parameters.arguments(listOf(filled)))
        val rows = api.callMethod(methods.getValue("query"), emptyList()) as JsonArray
        assertEquals(2, rows.size)

        // Only what changed is sent.
        val update = methods.getValue("update")
        val target = update.parameters[1]
        val before = target.load(rows[0]) as JsonObject
        val after = JsonObject(before + ("description" to JsonPrimitive("Otra")))
        assertEquals(json("""{"description": "Otra"}"""), target.changes(before, after))
        api.callMethod(update, listOf(JsonPrimitive(1), target.changes(before, after)))
        assertEquals(JsonPrimitive("hecho"), api.callMethod(methods.getValue("run"), listOf(JsonPrimitive(1))))
        api.callMethod(methods.getValue("delete"), listOf(JsonPrimitive(2)))
        assertEquals(listOf(JsonPrimitive("Otra")), api.contents(methods.getValue("query")).map { it["description"] })
        assertEquals("""[[],{"limit":200}]""", nas.sent("cronjob.query").toString())
        assertTrue(api.apiMethods("docker").first { it.action == "backup" }.withFile)

        val docker = api.apiMethods("docker").first { it.action == "update" }.parameters.single()
        val settings = docker.load(api.callMethod(api.apiMethods("docker").first { it.action == "config" }, emptyList())) as JsonObject
        assertEquals("""{"pool":null}""", docker.changes(settings, JsonObject(settings - "pool")).toString())
        assertNull(docker.changes(settings, settings)["address_pools"])
    }

    @Test
    fun `read only mode lets nothing but reading through`() = runBlocking {
        val api = api(readOnly = true)
        val app = api.catalog().first()
        val methods = api.apiMethods("cronjob") + api.apiMethods("docker")
        val before = nas.calls.size
        listOf<suspend () -> Unit>(
            { api.installApp(app, "a", "1", JsonObject(emptyMap())) {} }, { api.installCompose("a", "") {} },
            { api.configureApp("a", JsonObject(emptyMap())) {} }, { api.deleteApp("a", false) },
        ).plus(methods.filter { it.action !in setOf("query", "config") }.map { suspend { api.callMethod(it, emptyList()); Unit } })
            .forEach { failure<ReadOnlyException> { it() } }
        assertEquals(before, nas.calls.size)
        methods.filter { it.reads }.forEach { api.callMethod(it, emptyList()) }
        assertEquals(listOf("cronjob.query", "docker.config"), nas.calls.drop(before))
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun releases() = Release.entries
    }
}
