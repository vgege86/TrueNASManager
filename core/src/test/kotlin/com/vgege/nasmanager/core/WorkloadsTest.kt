package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.AppStatsEntry
import com.vgege.nasmanager.core.api.DockerImage
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.NasApp
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.ShellDeniedException
import com.vgege.nasmanager.core.api.ShellTarget
import com.vgege.nasmanager.core.api.SomeFailedException
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.WebShell
import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Everything here must work the same whichever TrueNAS answers. */
@RunWith(Parameterized::class)
class WorkloadsTest(private val release: Release) {
    private val nas = MockNas(release).start()
    private val clients = mutableListOf<RpcClient>()

    @After
    fun tearDown() {
        clients.forEach { it.close() }
        nas.close()
    }

    private suspend fun fingerprint(): String = try {
        RpcClient.connect("127.0.0.1", nas.port, null).close()
        throw AssertionError("The certificate should have been rejected")
    } catch (e: UntrustedCertificateException) {
        e.certificate.sha256
    }

    private suspend fun api(readOnly: Boolean = false): TrueNasApi {
        val rpc = RpcClient.connect("127.0.0.1", nas.port, fingerprint()).also { clients += it }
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

    @Test
    fun `apps are listed, stopped, started and updated`() = runBlocking {
        val api = api()
        val jellyfin = api.apps().first { it.name == "jellyfin" }
        assertEquals("Jellyfin", jellyfin.title)
        assertEquals("http://192.168.1.10:8096/", jellyfin.portals["Web UI"])
        assertEquals(listOf("jellyfin"), jellyfin.running.map { it.service })

        api.stopApp("jellyfin")
        assertTrue(api.apps().first { it.name == "jellyfin" }.stopped)
        api.restartApp("jellyfin")
        assertFalse(api.apps().first { it.name == "jellyfin" }.stopped)

        assertEquals("10.9.12_1.3.0", api.upgradeSummary("jellyfin").version)
        api.upgradeApp("jellyfin")
        assertFalse(api.apps().first { it.name == "jellyfin" }.upgradeAvailable)
        assertTrue(failure<JobException> { api.upgradeApp("nextcloud") }.message!!.contains("No upgrade available"))
    }

    @Test
    fun `several apps are updated at once, and those that fail are told`() = runBlocking {
        val api = api()
        api.upgradeApps(listOf("jellyfin"))
        val failure = failure<SomeFailedException> { api.upgradeApps(listOf("paperless", "nextcloud")) }
        assertEquals(1, failure.done)
        assertEquals(setOf("nextcloud"), failure.failures.keys)
        assertEquals(emptyList<String>(), api.apps().filter { it.upgradeAvailable }.map { it.name })
    }

    @Test
    fun `logs lose their colour codes and end with the container`() = runBlocking {
        val lines = withTimeout(5_000) { api().appLogs("jellyfin", "c-jellyfin").toList() }
        assertEquals(3, lines.size)
        assertEquals("[WARN] Hardware acceleration is not available", lines[1])
        assertTrue("core.unsubscribe" in nas.calls)
    }

    @Test
    fun `an app goes back to an earlier version`() = runBlocking {
        val api = api()
        assertEquals(listOf("1.2.0", "1.1.0"), api.rollbackVersions("nextcloud"))
        api.rollbackApp("nextcloud", "1.2.0", withData = false)
        assertTrue(api.apps().first { it.name == "nextcloud" }.upgradeAvailable)
    }

    @Test
    fun `only images that are not in use are offered`() = runBlocking {
        val api = api()
        val images = api.unusedImages()
        // That of the app that is stopped is among them.
        assertEquals(setOf("demo/mi-web:latest", "demo/jellyfin:10.8", "viejo/programa:1", null), images.map { it.name }.toSet())
        val failure = failure<SomeFailedException> { api.deleteImages(images) }
        assertEquals(3, failure.done)
        assertEquals(setOf("viejo/programa:1"), failure.failures.keys)
        assertEquals(listOf("viejo/programa:1"), api.unusedImages().map { it.name })
    }

    @Test
    fun `the picture of an app is only that of the catalog`() {
        fun icon(custom: Boolean, address: String) =
            NasJson.decodeFromString<NasApp>("""{"id": "a", "name": "a", "state": "RUNNING", "custom_app": $custom, "metadata": {"icon": "$address"}}""").icon
        assertEquals("https://x/a.png", icon(false, "https://x/a.png"))
        assertEquals(null, icon(false, "http://x/a.png"))
        assertEquals(null, icon(true, "https://x/a.png"))
    }

    @Test
    fun `images are told by any of their names`() {
        val image = DockerImage("sha256:1", listOf("library/redis:7", "ghcr.io/a/b:latest"), listOf("ghcr.io/a/b@sha256:9"))
        listOf("redis:7", "docker.io/library/redis:7", "ghcr.io/a/b", "ghcr.io/a/b@sha256:9", "sha256:1").forEach { assertTrue(it, image.isFor(it)) }
        listOf("redis", "ghcr.io/a/b:2", "a/b").forEach { assertTrue(it, !image.isFor(it)) }
    }

    @Test
    fun `what each app is using`() = runBlocking {
        val (first, second) = withTimeout(15_000) { api().appStats().take(2).toList() }
        // The disk comes as a total, which says nothing by itself.
        assertEquals(null, first.getValue("jellyfin").written)
        val jellyfin = second.getValue("jellyfin")
        assertTrue(jellyfin.written!! > 0)
        assertEquals(0L, jellyfin.read)
        assertEquals(851_443_712L, jellyfin.memory)
        assertTrue(jellyfin.sent >= 1000)
        assertEquals(0.4, second.getValue("nextcloud").cpu, 0.001)
        assertTrue("core.unsubscribe" in nas.calls)
    }

    @Test
    fun `the disk of an app is counted again when it restarts`() {
        fun entry(read: Long, write: Long) = AppStatsEntry("a", blkio = AppStatsEntry.Disk(read, write))
        val stats = entry(500, 3_000).toStats(entry(9_000, 1_000), 4.0)
        assertEquals(0L to 500L, stats.read to stats.written)
    }

    @Test
    fun `machines of each kind can be controlled`() = runBlocking {
        val api = api()
        val debian = api.virtualMachines().first()
        assertEquals("4", debian.cpus)
        assertEquals(4L * 1024 * 1024 * 1024, debian.memory)
        api.suspendMachine(debian)
        assertTrue(api.virtualMachines().first().suspended)
        api.resumeMachine(debian)
        api.stopMachine(debian)
        assertTrue(api.virtualMachines().first().stopped)
        api.startMachine(debian)
        api.stopMachine(debian, force = true)
        assertTrue("vm.poweroff" in nas.calls)

        val alpine = api.containers().single()
        assertEquals(if (release == Release.V26) Machine.Kind.CONTAINER else Machine.Kind.INCUS, alpine.kind)
        api.stopMachine(alpine)
        assertTrue(api.containers().single().stopped)
        api.startMachine(alpine)
        assertTrue(api.containers().single().running)
        // The method that is missing is asked for only once.
        assertEquals(if (release == Release.V26) 3 else 1, nas.calls.count { it == "container.query" })
    }

    @Test
    fun `services are controlled and their failures noticed`() = runBlocking {
        val api = api()
        suspend fun service(name: String) = api.services().first { it.service == name }
        api.controlService("ftp", ServiceAction.START)
        assertTrue(service("ftp").running)
        api.controlService("ftp", ServiceAction.STOP)
        assertFalse(service("ftp").running)
        api.setServiceAutostart(service("ftp"), true)
        assertTrue(service("ftp").enable)
        val error = if (release == Release.V25_04) {
            failure<RpcException> { api.controlService("snmp", ServiceAction.START) }
        } else {
            failure<JobException> { api.controlService("snmp", ServiceAction.START) }
        }
        assertTrue(error.message!!.contains("not running after start"))
    }

    @Test
    fun `snapshots are created, rolled back and deleted`() = runBlocking {
        val api = api()
        val datasets = api.datasets()
        assertEquals(listOf("backup", "tank", "tank/fotos", "tank/privado", "tank/vm", "tank/vm/debian"), datasets.map { it.id })
        assertTrue(datasets.last().isVolume)

        val snapshots = api.snapshots("tank/fotos")
        assertEquals(listOf("auto-2026-01-02", "auto-2026-01-01", "antes-de-ordenar"), snapshots.map { it.name })
        assertEquals(1_767_400_000_000, snapshots[0].created)
        assertEquals(200_000_000L, snapshots[0].used)

        api.createSnapshot("tank/fotos", "manual", recursive = false)
        assertEquals("manual", api.snapshots("tank/fotos").first().name)
        failure<RpcException> { api.rollbackSnapshot("tank/fotos@auto-2026-01-01", destroyNewer = false) }
        assertEquals(4, api.snapshots("tank/fotos").size)
        api.rollbackSnapshot("tank/fotos@auto-2026-01-01", destroyNewer = true)
        assertEquals("auto-2026-01-01", api.snapshots("tank/fotos").first().name)
        api.cloneSnapshot("tank/fotos@auto-2026-01-01", "tank/copia")
        api.deleteSnapshot("tank/fotos@auto-2026-01-01")
        assertEquals(listOf("antes-de-ordenar"), api.snapshots("tank/fotos").map { it.name })
    }

    @Test
    fun `jobs are listed latest first and can be aborted`() = runBlocking {
        val api = api()
        val jobs = api.jobs()
        assertEquals(listOf(3L, 2L, 1L), jobs.map { it.id })
        assertEquals(42.0, jobs[0].progress.percent!!, 0.0)
        assertEquals("[EFAULT] Connection refused", jobs[1].error)
        api.abortJob(3)
        assertEquals(listOf(2L, 1L), api.jobs().map { it.id })
    }

    @Test
    fun `read-only mode changes nothing`() = runBlocking {
        val api = api(readOnly = true)
        val vm = api.virtualMachines().first()
        val guest = api.containers().single()
        val service = api.services().first()
        val before = nas.calls.size
        val changes = listOf<suspend () -> Unit>(
            { api.startApp("a") }, { api.stopApp("a") }, { api.restartApp("a") }, { api.redeployApp("a") }, { api.upgradeApp("a") }, { api.upgradeApps(listOf("a")) }, { api.rollbackApp("a", "1", true) }, { api.deleteImages(listOf(DockerImage("a"))) },
            { api.startMachine(vm) }, { api.stopMachine(vm) }, { api.stopMachine(vm, true) }, { api.restartMachine(vm) },
            { api.suspendMachine(vm) }, { api.resumeMachine(vm) },
            { api.startMachine(guest) }, { api.stopMachine(guest) }, { api.restartMachine(guest) },
            { api.controlService("ftp", ServiceAction.START) }, { api.setServiceAutostart(service, false) },
            { api.createSnapshot("a", "b", false) }, { api.deleteSnapshot("a@b") }, { api.rollbackSnapshot("a@b", true) },
            { api.cloneSnapshot("a@b", "c") }, { api.abortJob(1) },
        )
        changes.forEach { change -> failure<ReadOnlyException> { change() } }
        assertEquals(before, nas.calls.size)
    }

    private suspend fun shell(target: ShellTarget, key: String = MockNas.API_KEY) =
        WebShell.connect("127.0.0.1", nas.port, fingerprint(), MockNas.USERNAME, key, target, columns = 100, rows = 30)

    @Test
    fun `web shell types, resizes and ends`() = runBlocking {
        val shell = shell(ShellTarget.App("jellyfin", "c-jellyfin"))
        assertEquals("\"c-jellyfin\"", nas.shellOptions.single()["container_id"].toString())
        val output = StringBuffer()
        val ended = CountDownLatch(1)
        shell.start({ data, count -> output.append(String(data, 0, count)) }, ended::countDown)
        shell.resize(60, 20)
        withTimeout(5_000) { while (nas.shellSizes.lastOrNull() != 60 to 20) delay(20) }
        shell.write("hola\r".toByteArray())
        shell.write("exit\r".toByteArray())
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertTrue(output.toString(), output.contains("hola") && output.contains("nas-demo"))
    }

    @Test
    fun `web shell reaches the NAS and its machines`() = runBlocking {
        val api = api()
        listOf(ShellTarget.Nas, ShellTarget.Guest(api.virtualMachines().first()), ShellTarget.Guest(api.containers().single()))
            .forEach { shell(it).close() }
        val guest = if (release == Release.V26) "{\"container_id\":7}" else "{\"virt_instance_id\":\"alpine\"}"
        assertEquals(listOf("{}", "{\"vm_id\":1}", guest), nas.shellOptions.map { it.toString() })
    }

    @Test
    fun `a refused web shell says why`() = runBlocking {
        nas.refuseShells = true
        assertEquals("Invalid token", failure<ShellDeniedException> { shell(ShellTarget.Nas) }.message)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun releases() = Release.entries
    }
}
