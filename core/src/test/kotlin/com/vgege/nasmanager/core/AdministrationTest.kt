package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.ReadOnlyException
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.core.api.SnapshotPlan
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Everything here must work the same whichever TrueNAS answers. */
@RunWith(Parameterized::class)
class AdministrationTest(release: Release) {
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

    @Test
    fun `shares are listed, turned off, created and deleted`() = runBlocking {
        val api = api()
        val (archive, photos) = api.shares(ShareKind.SMB)
        assertTrue(archive.readOnly)
        assertFalse(archive.enabled)
        assertFalse(photos.readOnly)

        api.setShareEnabled(photos, false)
        assertFalse(api.shares(ShareKind.SMB).first { it.id == photos.id }.enabled)
        api.createSmbShare("Videos", api.createDataset("tank/videos", ShareKind.SMB))
        assertEquals("/mnt/tank/videos", api.shares(ShareKind.SMB).first { it.name == "Videos" }.path)
        assertEquals("\"SMB\"", nas.sent("pool.dataset.create")[0].jsonObject["share_type"].toString())
        assertTrue(failure<RpcException> { api.createSmbShare("fotos", "/mnt/tank/fotos") }.message!!.contains("must be unique"))
        api.deleteShare(photos)
        assertFalse(api.shares(ShareKind.SMB).any { it.id == photos.id })

        assertEquals(listOf("192.168.1.0/24", "tele.lan"), api.shares(ShareKind.NFS).single().networks)
        api.createNfsShare("/mnt/tank/web", listOf("10.0.0.0/8"), readOnly = true)
        val web = api.shares(ShareKind.NFS).first { it.name == "web" }
        assertTrue(web.readOnly)
        assertEquals(listOf("10.0.0.0/8"), web.networks)
    }

    @Test
    fun `accounts can be managed`() = runBlocking {
        val api = api()
        assertEquals(listOf("demo", "invitado", "marta", "root"), api.users().map { it.username })
        val marta = api.users().first { it.username == "marta" }
        assertFalse(marta.admin)

        api.createGroup("amigos")
        val friends = api.groups().first { it.name == "amigos" }
        api.setUserGroups(marta, marta.groups + friends.id)
        assertEquals(listOf(90L, 50L, friends.id), api.users().first { it.id == marta.id }.groups)
        api.deleteGroup(friends)
        assertFalse(api.groups().any { it.name == "amigos" })

        api.setUserLocked(marta, true)
        assertTrue(api.users().first { it.id == marta.id }.locked)
        api.setPassword(marta, "nueva")
        assertEquals("""{"password":"nueva"}""", nas.sent("user.update")[1].toString())

        api.createUser("luis", "Luis", "secreta", smb = true)
        assertTrue(api.users().first { it.username == "luis" }.smb)
        val error = failure<RpcException> { api.createUser("luis", "Luis", "secreta", smb = true) }
        assertTrue(error.message!!.contains("already exists"))
        api.deleteUser(api.users().first { it.username == "luis" })
        assertFalse(api.users().any { it.username == "luis" })
    }

    @Test
    fun `backups of each kind tell how they went`() = runBlocking {
        val api = api()
        val snapshots = api.backupTasks(BackupKind.SNAPSHOT).single()
        assertEquals(BackupTask.State.DONE, snapshots.state)
        assertEquals(Retention(2, "WEEK"), snapshots.retention)
        assertEquals(1767200000000, snapshots.lastRun)

        val replication = api.backupTasks(BackupKind.REPLICATION).single()
        assertEquals(BackupTask.State.FAILED, replication.state)
        assertEquals("Connection refused.", replication.error)
        assertEquals("tank/fotos" to "viejo/fotos", replication.source to replication.target)

        val cloud = api.backupTasks(BackupKind.CLOUD_SYNC).single()
        assertEquals(BackupTask.State.NEVER, cloud.state)
        assertEquals("/mnt/tank/documentos" to "Backblaze: mis-copias/documentos", cloud.source to cloud.target)
        assertEquals("SYNC", cloud.transferMode)

        // It pulls, so what is here is the target.
        val rsync = api.backupTasks(BackupKind.RSYNC).single()
        assertEquals("web.example.com:/var/www" to "/mnt/tank/web", rsync.source to rsync.target)
        assertEquals(BackupTask.State.DONE, rsync.state)
        assertEquals(1767200060000, rsync.lastRun)
        assertTrue(api.backupTasks(BackupKind.CLOUD_BACKUP).isEmpty())
    }

    @Test
    fun `backups can be run, aborted, paused and planned`() = runBlocking {
        val api = api()
        api.runBackup(api.backupTasks(BackupKind.CLOUD_SYNC).single())
        val running = api.backupTasks(BackupKind.CLOUD_SYNC).single()
        assertTrue(running.active)
        assertEquals(42.0, running.percent!!, 0.0)
        api.abortJob(running.jobId!!)

        BackupKind.entries.filter { it != BackupKind.CLOUD_BACKUP && it != BackupKind.CLOUD_SYNC }.forEach { kind ->
            val task = api.backupTasks(kind).single()
            api.runBackup(task)
            api.setBackupEnabled(task, !task.enabled)
            assertEquals(!task.enabled, api.backupTasks(kind).single().enabled)
        }
        assertNull(api.backupTasks(BackupKind.RSYNC).single().jobId)

        val plan = SnapshotPlan("tank/web", false, Schedule(hour = "4", dow = "sun"), Retention(3, "MONTH"))
        api.createSnapshotTask(plan)
        val planned = api.backupTasks(BackupKind.SNAPSHOT).first { it.name == "tank/web" }
        assertEquals(plan.schedule, planned.schedule)
        assertEquals(plan.retention, planned.retention)
        assertEquals("\"0\"", nas.sent("pool.snapshottask.create")[0].jsonObject["schedule"]!!.jsonObject["minute"].toString())
        api.deleteBackup(planned)
        assertEquals(1, api.backupTasks(BackupKind.SNAPSHOT).size)
    }

    @Test
    fun `only what differs in the network settings is sent`() = runBlocking {
        val api = api()
        val network = api.network()
        assertEquals(listOf("192.168.1.10/24"), network.interfaces[0].addresses)
        assertTrue(network.interfaces[0].up)
        assertFalse(network.interfaces[1].up)
        assertEquals(listOf("192.168.1.1"), network.gateways)

        api.updateNetwork(network.settings, network.settings.copy(hostname = "nas", nameserver1 = ""))
        assertEquals("""{"hostname":"nas","nameserver1":""}""", nas.sent("network.configuration.update")[0].toString())
        val changed = api.network().settings
        assertEquals("nas", changed.hostname)
        val error = failure<RpcException> { api.updateNetwork(changed, changed.copy(gateway = "10.9.9.9")) }
        assertTrue(error.message!!.contains("unreachable"))
    }

    @Test
    fun `read only mode blocks all of it`() = runBlocking {
        val api = api(readOnly = true)
        val share = api.shares(ShareKind.SMB).first()
        val user = api.users().first()
        val task = api.backupTasks(BackupKind.SNAPSHOT).first()
        val network = api.network().settings
        val before = nas.calls.size
        listOf<suspend () -> Unit>(
            { api.setShareEnabled(share, false) }, { api.deleteShare(share) }, { api.createSmbShare("a", "b") },
            { api.createNfsShare("a", emptyList(), false) }, { api.createDataset("a/b", ShareKind.SMB) },
            { api.createUser("a", "a", "a", true) }, { api.setPassword(user, "a") }, { api.setUserLocked(user, true) },
            { api.setUserGroups(user, emptyList()) }, { api.deleteUser(user) }, { api.createGroup("a") },
            { api.deleteGroup(api.groups().first()) }, { api.runBackup(task) }, { api.setBackupEnabled(task, false) },
            { api.createSnapshotTask(SnapshotPlan("a", false, Schedule(), Retention(1, "DAY"))) }, { api.deleteBackup(task) },
            { api.updateNetwork(network, network.copy(hostname = "a")) },
        ).forEach { failure<ReadOnlyException> { it() } }
        assertEquals(listOf("group.query"), nas.calls.drop(before))
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun releases() = Release.entries
    }

    @Test
    fun `its settings are saved to a file, also in read-only mode`() = runBlocking {
        val output = java.io.ByteArrayOutputStream()
        api(readOnly = true).saveConfig(secrets = true, output)
        assertEquals(MockNas.CONFIG, output.toString())
        assertEquals("true", nas.downloads.single()[1].jsonArray[0].jsonObject["secretseed"].toString())
    }

    @Test
    fun `the addresses to turn it on`() = runBlocking {
        assertEquals(listOf("aa:bb:cc:00:11:22", "aa:bb:cc:00:11:23"), api().macs())
    }

    @Test
    fun `a broken disk is replaced by a free one`() = runBlocking {
        val api = api()
        // Neither those in use nor sdc, which is in a pool although the server says that it is not used.
        val (new, old) = api.freeDisks().filter { it.name in listOf("sde", "sdf") }
        assertEquals(listOf("sde", "sdf"), listOf(new.name, old.name))
        assertFalse(new.hasData)
        assertTrue(old.hasData)
        assertEquals("viejo", old.exportedPool)

        val pool = api.pools().first { it.pool.name == "backup" }.pool
        val broken = pool.topology!!.data.single().children[1]
        assertNull(broken.disk)
        assertEquals("ST-0002", broken.missing!!.serial)
        failure<ReadOnlyException> { api(readOnly = true).replaceDisk(pool, broken, new) }
        api.replaceDisk(pool, broken, new)
        val sent = nas.replacements.single()
        assertEquals("guid-gone", sent["label"]!!.jsonPrimitive.content)
        assertEquals("{serial}NEW", sent["disk"]!!.jsonPrimitive.content)
        assertEquals("false", sent["force"]!!.jsonPrimitive.content)
        assertEquals("sde", api.pools().first { it.pool.name == "backup" }.pool.topology!!.data.single().children[1].disk)

        api.replaceDisk(pool, broken, old)
        assertEquals("true", nas.replacements.last()["force"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a disk is taken out of its pool and back`() = runBlocking {
        val api = api()
        suspend fun tank() = api.pools().first { it.pool.name == "tank" }.pool
        suspend fun disk() = tank().topology!!.data.single().children[0]
        failure<ReadOnlyException> { api(readOnly = true).offlineDisk(tank(), disk()) }
        api.offlineDisk(tank(), disk())
        assertEquals("OFFLINE", disk().status)
        api.onlineDisk(tank(), disk())
        assertEquals("ONLINE", disk().status)
    }
}
