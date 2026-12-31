package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.LoginException
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.mock.MockNas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TrueNasApiTest {
    private val nas = MockNas(realtimeMillis = 50).start()
    private val clients = mutableListOf<RpcClient>()

    @After
    fun tearDown() {
        clients.forEach { it.close() }
        nas.close()
    }

    private suspend fun rejection(pinned: String?): UntrustedCertificateException = try {
        RpcClient.connect("127.0.0.1", nas.port, pinned).close()
        throw AssertionError("The certificate should have been rejected")
    } catch (e: UntrustedCertificateException) {
        e
    }

    private suspend fun connect(): RpcClient =
        RpcClient.connect("127.0.0.1", nas.port, rejection(null).certificate.sha256).also { clients += it }

    private suspend fun api(readOnly: Boolean = false) =
        TrueNasApi(connect(), readOnly).also { it.login(MockNas.USERNAME, MockNas.API_KEY) }

    @Test
    fun `self-signed certificate must be confirmed and a different one is flagged`() = runBlocking {
        assertFalse(rejection(null).changed)
        assertTrue(rejection("00:11:22").changed)
        assertEquals("nothing may be sent before trusting the server", 0, nas.calls.size)
    }

    @Test
    fun `wrong key is reported as bad credentials`() = runBlocking {
        try {
            TrueNasApi(connect(), false).login(MockNas.USERNAME, "nope")
            fail()
        } catch (e: LoginException) {
            assertEquals(LoginException.Reason.BAD_CREDENTIALS, e.reason)
        }
    }

    @Test
    fun `server errors keep their reason`() = runBlocking {
        try {
            TrueNasApi(connect(), false).systemInfo()
            fail()
        } catch (e: RpcException) {
            assertEquals("Not authenticated", e.message)
            assertTrue(e.notAuthorized)
        }
    }

    @Test
    fun `reads system, pools and disks`() = runBlocking {
        val api = api()
        assertEquals("nas-demo", api.systemInfo().hostname)

        val (tank, backup) = api.pools()
        assertEquals(0.625f, tank.space!!.fraction, 0.001f)
        assertEquals(1760920000000, tank.pool.scan!!.endTime)
        assertFalse(backup.pool.healthy)
        val members = backup.pool.topology!!.data.single().children
        assertEquals(3, members[0].stats!!.total)
        assertNull(members[1].disk)

        val disks = api.disks().associateBy { it.disk.name }
        assertEquals(47.0, disks.getValue("sdc").temperature!!, 0.0)
        assertNull(disks.getValue("nvme0n1").temperature)
        assertEquals("tank", disks.getValue("sda").disk.pool)
    }

    @Test
    fun `alerts come worst first and dismissed ones last`() = runBlocking {
        val api = api()
        assertEquals(listOf("a2", "a3", "a1"), api.alerts().map { it.uuid })
        assertEquals("Disk sdc is running hot.", api.alerts()[1].message)
        api.dismissAlert("a2")
        assertEquals(listOf("a3", "a1", "a2"), api.alerts().map { it.uuid })
        api.restoreAlert("a2")
        assertEquals("a2", api.alerts().first().uuid)
    }

    @Test
    fun `scrub can be started and stopped`() = runBlocking {
        val api = api()
        api.startScrub("tank")
        assertTrue(api.pools().first().pool.scan!!.running)
        api.stopScrub("tank")
        assertFalse(api.pools().first().pool.scan!!.running)
    }

    @Test
    fun `read-only mode never reaches the server`() = runBlocking {
        val api = api(readOnly = true)
        val changes = listOf<suspend () -> Unit>(
            { api.reboot("x") }, { api.shutdown("x") }, { api.startScrub("tank") },
            { api.stopScrub("tank") }, { api.dismissAlert("a1") }, { api.restoreAlert("a1") },
        )
        changes.forEach {
            try {
                it()
                fail()
            } catch (_: ReadOnlyException) {
            }
        }
        assertEquals(listOf("auth.login_ex"), nas.calls.toList())
    }

    @Test
    fun `realtime adds up the interfaces`() = runBlocking {
        val sample = withTimeout(5_000) { api().realtime().first() }
        assertEquals(250_000.0, sample.sentPerSecond, 0.0)
        assertEquals(51.0, sample.cpuTemperature!!, 0.0)
        assertTrue(sample.memoryUsed in 1 until sample.memoryTotal)
    }

    @Test
    fun `a dropped connection is noticed and later calls fail at once`() = runBlocking {
        val rpc = connect()
        // Once it answers, the NAS surely knows of this connection.
        try {
            rpc.call("core.ping")
        } catch (_: RpcException) {
        }
        nas.dropConnections()
        withTimeout(5_000) { rpc.closed.await() }
        try {
            withTimeout(1_000) { rpc.call("system.info") }
            fail()
        } catch (_: java.io.IOException) {
        }
    }

    @Test
    fun `closing while calls are ending does no harm`() = runBlocking {
        repeat(60) {
            val rpc = connect()
            val calls = List(3) { async(Dispatchers.IO) { runCatching { rpc.call("core.ping") } } }
            rpc.close()
            withTimeout(5_000) { calls.awaitAll() }
        }
    }
}
