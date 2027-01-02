package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.Alert
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.FreeDisk
import com.vgege.nasmanager.core.api.JobException
import com.vgege.nasmanager.core.api.PeriodicTest
import com.vgege.nasmanager.core.api.PoolLayout
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.SmbClient
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.UnlockException
import com.vgege.nasmanager.core.api.addGroup
import com.vgege.nasmanager.core.api.attachDisk
import com.vgege.nasmanager.core.api.createPool
import com.vgege.nasmanager.core.api.cronJobs
import com.vgege.nasmanager.core.api.enableCronJob
import com.vgege.nasmanager.core.api.enableStartupTask
import com.vgege.nasmanager.core.api.expandPool
import com.vgege.nasmanager.core.api.groupKind
import com.vgege.nasmanager.core.api.growable
import com.vgege.nasmanager.core.api.keepWake
import com.vgege.nasmanager.core.api.lockDataset
import com.vgege.nasmanager.core.api.onBattery
import com.vgege.nasmanager.core.api.periodicTest
import com.vgege.nasmanager.core.api.periodicTests
import com.vgege.nasmanager.core.api.setPeriodicTest
import com.vgege.nasmanager.core.api.startupTasks
import com.vgege.nasmanager.core.api.temperatures
import com.vgege.nasmanager.core.api.unlockDataset
import com.vgege.nasmanager.core.api.ups
import com.vgege.nasmanager.core.rpc.NoRouteException
import com.vgege.nasmanager.core.rpc.Route
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.core.rpc.connectByAny
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import java.net.ServerSocket
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Pools, encryption, the battery, and the ways to get to the NAS. */
@RunWith(Parameterized::class)
class StorageTest(release: Release) {
    private val nas = MockNas(release).start()
    private val clients = mutableListOf<RpcClient>()

    @After
    fun tearDown() {
        clients.forEach { it.close() }
        nas.close()
    }

    private suspend fun fingerprint(port: Int = nas.port) = try {
        RpcClient.connect("127.0.0.1", port, null).close()
        throw AssertionError("The certificate should have been rejected")
    } catch (e: UntrustedCertificateException) {
        e.certificate.sha256
    }

    private suspend fun api(readOnly: Boolean = false): TrueNasApi {
        val rpc = RpcClient.connect("127.0.0.1", nas.port, fingerprint()).also { clients += it }
        return TrueNasApi(rpc, readOnly).also { it.login(MockNas.USERNAME, MockNas.API_KEY) }
    }

    private inline fun <reified T : Throwable> failure(action: () -> Unit): T = try {
        action()
        throw AssertionError("It should have failed")
    } catch (e: Throwable) {
        if (e is T) e else throw e
    }

    @Test
    fun `a pool is made and its disks are no longer free`() = runBlocking {
        val api = api()
        val disks = api.freeDisks().filter { it.name in listOf("sdg", "sdh") }
        api.createPool("fotos", PoolLayout.MIRROR, PoolLayout.MIRROR.groups(disks, 2))
        assertEquals(
            """{"name":"fotos","topology":{"data":[{"type":"MIRROR","disks":["sdg","sdh"]}]}}""", nas.poolChanges.single().second[0].toString(),
        )
        val made = api.pools().first { it.pool.name == "fotos" }.pool
        assertEquals(PoolLayout.MIRROR, made.groupKind!!.layout)
        assertEquals(2, made.groupKind!!.width)
        assertTrue(api.freeDisks().none { it.name in listOf("sdg", "sdh") })
        assertTrue("already exists" in failure<JobException> { api.createPool("tank", PoolLayout.STRIPE, listOf(api.freeDisks().take(1))) }.message!!)
    }

    @Test
    fun `a pool grows`() = runBlocking {
        val api = api()
        val pool = api.pools().first { it.pool.name == "tank" }.pool
        val disks = api.freeDisks().filter { it.name in listOf("sdg", "sdh") }
        api.addGroup(pool, pool.groupKind!!.layout, disks)
        api.attachDisk(pool, pool.growable.single(), disks[0].copy(sameSerial = listOf("sdz")))
        api.expandPool(pool)
        assertEquals(
            listOf(
                "pool.update" to """[1,{"topology":{"data":[{"type":"MIRROR","disks":["sdg","sdh"]}]}}]""",
                "pool.attach" to """[1,{"target_vdev":"${pool.topology!!.data[0].guid}","new_disk":"sdg","allow_duplicate_serials":true}]""",
                "pool.expand" to "[1]",
            ),
            nas.poolChanges.map { it.first to it.second.toString() },
        )
        // A group that lacks a disk is not the time to grow.
        assertTrue(api.pools().first { it.pool.name == "backup" }.pool.growable.isEmpty())
        val viewer = api(readOnly = true)
        nas.poolChanges.clear()
        failure<ReadOnlyException> { viewer.createPool("x", PoolLayout.STRIPE, listOf(disks)) }
        failure<ReadOnlyException> { viewer.addGroup(pool, PoolLayout.MIRROR, disks) }
        failure<ReadOnlyException> { viewer.attachDisk(pool, pool.growable[0], disks[0]) }
        failure<ReadOnlyException> { viewer.expandPool(pool) }
        assertTrue(nas.poolChanges.isEmpty())
    }

    @Test
    fun `how disks are shared out and what fits in them`() {
        fun disk(name: String, size: Long) = FreeDisk(name, name, size = size)
        val disks = listOf(disk("a", 4), disk("b", 2), disk("c", 4), disk("d", 2))
        assertEquals(listOf(listOf("a", "c"), listOf("b", "d")), PoolLayout.MIRROR.groups(disks, 2).map { group -> group.map { it.name } })
        assertEquals(listOf(2, 4), PoolLayout.MIRROR.widths(4))
        assertEquals(listOf(4), PoolLayout.STRIPE.widths(4))
        assertEquals(listOf(3, 6), PoolLayout.RAIDZ1.widths(6))
        assertEquals(emptyList<Int>(), PoolLayout.RAIDZ2.widths(3))
        assertEquals(12, PoolLayout.STRIPE.usable(listOf(4, 2, 4, 2)))
        assertEquals(2, PoolLayout.MIRROR.usable(listOf(4, 2)))
        assertEquals(6, PoolLayout.RAIDZ1.usable(listOf(4, 2, 4, 2)))
        assertEquals(3, PoolLayout.MIRROR.spare(4))
        assertEquals(2, PoolLayout.RAIDZ2.spare(6))
    }

    @Test
    fun `an encrypted dataset is unlocked and locked`() = runBlocking {
        val api = api()
        suspend fun dataset() = api.datasets().first { it.id == "tank/privado" }
        val locked = dataset()
        assertTrue(locked.locked && locked.ownKey)
        assertEquals("PASSPHRASE", locked.keyFormat)
        assertNull(locked.path)
        assertNull(api.datasets().first { it.id == "tank" }.keyFormat)
        assertEquals("Invalid Key", failure<UnlockException> { api.unlockDataset(locked, "otra") }.message)
        assertTrue(dataset().locked)
        api.unlockDataset(locked, "abre-sesamo")
        assertFalse(dataset().locked)
        assertEquals("/mnt/tank/privado", dataset().path)
        api.lockDataset(locked, force = true)
        assertTrue(dataset().locked)
        assertEquals("""["tank/privado",{"force_umount":true}]""", nas.sent("pool.dataset.lock").toString())
        failure<ReadOnlyException> { api(readOnly = true).unlockDataset(locked, "abre-sesamo") }
        Unit
    }

    @Test
    fun `the battery is only there while its service runs`() = runBlocking {
        val api = api()
        val ups = api.ups()!!
        assertEquals(97.0, ups.charge!!, 0.01)
        assertEquals(2_520.0, ups.seconds!!, 0.01)
        assertEquals(18.0, ups.load!!, 0.01)
        api.controlService("ups", ServiceAction.STOP)
        assertNull(api.ups())
        val online = Alert("1", klass = "UPSOnline", datetime = 5)
        assertFalse(listOf(online).onBattery)
        assertFalse(emptyList<Alert>().onBattery)
        assertTrue(listOf(online, Alert("2", klass = "UPSOnBattery", datetime = 9)).onBattery)
        assertEquals(41.5, api.temperatures("sda")!!.max!!, 0.01)
    }

    @Test
    fun `the first way that answers is used`() = runBlocking {
        val pin = fingerprint()
        val good = Route("127.0.0.1", nas.port, pin)
        val closed = Route("127.0.0.1", ServerSocket(0).use { it.localPort }, null)
        suspend fun reach(vararg routes: Route) = connectByAny(routes.toList()).let { (index, client) -> client.close(); index }
        assertEquals(0, reach(good))
        assertEquals(0, reach(good, good))
        assertEquals(1, reach(closed, good))
        // Something that accepts the connection and then says nothing, as a network where the NAS is not.
        ServerSocket(0).use { silent ->
            val before = System.nanoTime()
            assertEquals(1, reach(Route("127.0.0.1", silent.localPort, null), good))
            assertTrue((System.nanoTime() - before) / 1e9 < 8)
        }
    }

    @Test
    fun `another machine at the address of the NAS is not it`() = runBlocking {
        val pin = fingerprint()
        MockNas().start().use { other ->
            assertEquals(1, connectByAny(listOf(Route("127.0.0.1", other.port, pin), Route("127.0.0.1", nas.port, pin))).let { (index, client) -> client.close(); index })
            val problem = failure<NoRouteException> { connectByAny(listOf(Route("127.0.0.1", other.port, pin), Route("127.0.0.1", nas.port, null))) }
            // That one only lacks being accepted.
            assertEquals(1, problem.index)
            assertFalse((problem.cause as UntrustedCertificateException).changed)
        }
    }

    @Test
    fun `a backup that should have run is missed`() {
        val day = 86_400_000L
        fun task(schedule: Schedule?, daysAgo: Long, enabled: Boolean = true, state: BackupTask.State = BackupTask.State.DONE) =
            BackupTask(BackupKind.SNAPSHOT, 1, "a", "a", "", schedule, enabled, state, 100 * day - daysAgo * day, null, null).overdue(100 * day)
        assertNull(task(Schedule(hour = "0"), 2))
        assertEquals(3L, task(Schedule(hour = "0"), 3))
        assertNull(task(Schedule(hour = "0", dow = "sun"), 14))
        assertEquals(15L, task(Schedule(hour = "0", dow = "sun"), 15))
        assertNull(task(Schedule(hour = "0", dom = "1"), 62))
        assertNull("only in January", task(Schedule(month = "1"), 90))
        assertNull("by hand", task(null, 90))
        assertNull(task(Schedule(), 90, enabled = false))
        assertNull(task(Schedule(), 90, state = BackupTask.State.RUNNING))
        assertNull("never", task(Schedule(), 100))
    }

    @Test
    fun `what takes up the space of a dataset`() = runBlocking {
        val photos = api().datasets().first { it.id == "tank/fotos" }
        assertEquals(photos.used, photos.byFiles!! + photos.bySnapshots!! + photos.byInside!!)
        assertEquals(300_000_000L, photos.bySnapshots)
    }

    @Test
    fun `what is done from time to time`() = runBlocking {
        val api = api()
        suspend fun tests() = api.cronJobs().mapNotNull { it.periodicTest }
        val before = api.cronJobs()
        assertEquals(emptyList<PeriodicTest>(), tests())
        api.setPeriodicTest(PeriodicTest.SHORT, "x")
        api.setPeriodicTest(PeriodicTest.SHORT, "x")
        assertEquals(listOf(PeriodicTest.SHORT), tests())
        api.setPeriodicTest(PeriodicTest.LONG, "x")
        val job = api.cronJobs().single { it.periodicTest == PeriodicTest.LONG }
        assertEquals(listOf("root", "3", "1", "*"), listOf(job.user, job.schedule.hour, job.schedule.dom, job.schedule.dow))
        assertTrue("\"\$disk\"" in job.command)
        api.enableCronJob(job, false)
        assertEquals("paused is as not having it", emptyList<PeriodicTest>(), tests())
        api.setPeriodicTest(null, "x")
        assertEquals(before, api.cronJobs())
        assertEquals("the one TrueNAS made when it was updated", PeriodicTest.LONG, CronJob(command = """midclt call disk.smart_test LONG '["*"]'""").periodicTest)
        assertNull("only some disks", CronJob(command = """midclt call disk.smart_test LONG '["{serial}1"]'""").periodicTest)
        assertEquals(emptyList<PeriodicTest>(), api.periodicTests())

        val count = api.startupTasks().size
        api.keepWake("enp3s0", "x")
        api.enableStartupTask(api.startupTasks().last(), false)
        api.keepWake("enp3s0", "x")
        val task = api.startupTasks().last()
        assertEquals(count + 1, api.startupTasks().size)
        assertEquals(listOf<Any>("/usr/sbin/ethtool -s enp3s0 wol g", "POSTINIT", true), listOf(task.what, task.`when`, task.enabled))
    }

    @Test
    fun `who is using the shares`() = runBlocking {
        for (hidden in listOf(false, true)) {
            nas.hidePrivate = hidden
            val (ana, tv) = api().smbClients()
            assertEquals(SmbClient("1700000001", "ana", "192.168.1.23", listOf("fotos"), listOf("playa.jpg")), ana)
            assertEquals(listOf("tele", emptyList<String>(), emptyList<String>()), listOf(tv.user, tv.shares, tv.files))
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun releases() = Release.entries
    }
}
