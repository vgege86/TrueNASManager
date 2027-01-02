package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.DatasetPurpose
import com.vgege.nasmanager.core.api.GraphKind
import com.vgege.nasmanager.core.api.History
import com.vgege.nasmanager.core.api.Period
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.UpdateStatus
import com.vgege.nasmanager.core.api.awaitsConsent
import com.vgege.nasmanager.core.api.updatesSystem
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Datasets, history and updates, the same whichever TrueNAS answers. */
@RunWith(Parameterized::class)
class UpkeepTest(private val release: Release) {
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

    @Test
    fun `datasets are created, changed and deleted`() = runBlocking {
        val api = api()
        val photos = api.datasets().first { it.id == "tank/fotos" }
        assertEquals(2 * 1_099_511_627_776, photos.quota)
        assertEquals("LZ4", photos.compression)
        assertTrue(photos.compressionInherited)
        val pool = api.datasets().first { it.id == "tank" }
        assertTrue(pool.isRoot)
        assertNull(pool.quota)
        assertFalse(pool.compressionInherited)

        assertEquals("/mnt/tank/apps", api.createDataset("tank/apps", DatasetPurpose.APPS, quota = 1_073_741_824, compression = "ZSTD"))
        assertEquals("""[{"name":"tank/apps","share_type":"APPS","quota":1073741824,"compression":"ZSTD"}]""", nas.sent("pool.dataset.create").toString())
        api.createDataset("tank/otro", DatasetPurpose.GENERIC)
        assertEquals("""[{"name":"tank/otro","share_type":"GENERIC"}]""", nas.sent("pool.dataset.create").toString())

        api.updateDataset(photos, quota = 0)
        assertEquals("""["tank/fotos",{"quota":0}]""", nas.sent("pool.dataset.update").toString())
        api.updateDataset(photos, compression = "OFF")
        val changed = api.datasets().first { it.id == "tank/fotos" }
        assertNull(changed.quota)
        assertEquals("OFF", changed.compression)
        assertFalse(changed.compressionInherited)

        assertEquals(listOf("Fotos"), api.dependents(photos).single().names)
        api.deleteDataset(api.datasets().first { it.id == "tank/vm" })
        assertEquals("""["tank/vm",{"recursive":true}]""", nas.sent("pool.dataset.delete").toString())
        assertEquals(listOf("backup", "tank", "tank/apps", "tank/fotos", "tank/otro", "tank/privado"), api.datasets().map { it.id })
    }

    @Test
    fun `history is read in the units the app shows`() = runBlocking {
        val api = api()
        val cpu = api.history(GraphKind.CPU, Period.HOUR).single().series.single()
        assertEquals(30.0, cpu.average, 1.0)
        assertEquals(50.0, cpu.highest, 0.5)
        assertEquals(History.POINTS, cpu.points.filterNotNull().size)
        // Without a value for the whole, the average of the cores.
        assertEquals(52.0, api.history(GraphKind.CPU_TEMPERATURE, Period.HOUR).single().series.single().average, 1.0)

        // The interface nothing is known of is not there.
        val network = api.history(GraphKind.NETWORK, Period.DAY).single()
        assertEquals("enp3s0", network.of)
        assertEquals(700_000 * 125.0, network.series[0].highest, 1e6)
        assertEquals(180_000 * 125.0, network.series[1].highest, 1e6)
        // While it was off there is a gap, not a zero.
        assertTrue(null in network.series[0].points)
        assertEquals(network.end * 1000.0, network.time(History.POINTS - 1).toDouble(), 86_400_000.0 / History.POINTS)

        assertEquals(2, api.history(GraphKind.DISK, Period.WEEK).size)
        assertEquals(110_000 * 1024.0, api.history(GraphKind.DISK, Period.WEEK)[0].series[0].highest, 1e6)
        for (kind in GraphKind.entries) assertTrue(kind.name, api.history(kind, Period.MONTH).isNotEmpty())
    }

    @Test
    fun `an update warns, goes on when accepted, and asks for a restart`() = runBlocking {
        nas.updateWarning = "Third-party software will be lost"
        val api = api()
        assertEquals("25.10.4", (api.updateStatus() as UpdateStatus.Available).version)

        suspend fun last(): com.vgege.nasmanager.core.api.Job {
            repeat(50) {
                api.jobs().first { it.updatesSystem }.let { if (!it.active) return it }
                delay(20)
            }
            throw AssertionError("It never ended")
        }
        api.installUpdate(reboot = false, accepted = false)
        assertTrue(last().awaitsConsent)
        api.installUpdate(reboot = true, accepted = true)
        val method = if (release == Release.V25_04) "update.update" else "update.run"
        assertEquals("""[{"reboot":true,"resume":true}]""", nas.sent(method).toString())
        assertEquals("SUCCESS", last().state)
        assertEquals(UpdateStatus.RebootNeeded, api.updateStatus())
    }

    @Test
    fun `read-only mode changes nothing`() = runBlocking {
        val api = api(readOnly = true)
        val dataset = api.datasets().first()
        val calls = nas.calls.size
        for (attempt in listOf<suspend () -> Unit>(
            { api.deleteDataset(dataset) }, { api.updateDataset(dataset, quota = 0) }, { api.createDataset("tank/x", DatasetPurpose.SMB) },
            { api.installUpdate(reboot = false, accepted = false) },
        )) {
            try {
                attempt()
                fail("It should have refused")
            } catch (_: ReadOnlyException) {
            }
        }
        assertEquals(calls, nas.calls.size)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun releases() = Release.entries
    }
}
