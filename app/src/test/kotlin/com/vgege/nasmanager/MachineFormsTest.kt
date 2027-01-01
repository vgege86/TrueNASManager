package com.vgege.nasmanager

import org.robolectric.RobolectricTestRunner
import com.vgege.nasmanager.core.api.Access
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.NewOwners
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.cronJobs
import com.vgege.nasmanager.core.api.deleteMachine
import com.vgege.nasmanager.core.api.deleteStartupTask
import com.vgege.nasmanager.core.api.displayAddress
import com.vgege.nasmanager.core.api.enableStartupTask
import com.vgege.nasmanager.core.api.machineDevices
import com.vgege.nasmanager.core.api.permissions
import com.vgege.nasmanager.core.api.removeDevice
import com.vgege.nasmanager.core.api.setAcl
import com.vgege.nasmanager.core.api.setMode
import com.vgege.nasmanager.core.api.startupTasks
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.UntrustedCertificateException
import com.vgege.nasmanager.data.DeviceKind
import com.vgege.nasmanager.data.FormDraft
import com.vgege.nasmanager.data.Outcome
import com.vgege.nasmanager.data.containerDraft
import com.vgege.nasmanager.data.cronDraft
import com.vgege.nasmanager.data.deviceDraft
import com.vgege.nasmanager.data.machineDraft
import com.vgege.nasmanager.data.scheduleOf
import com.vgege.nasmanager.data.startupDraft
import com.vgege.nasmanager.data.toFields
import com.vgege.nasmanager.data.vmDraft
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.Release
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What the forms of machines, containers and tasks send to each TrueNAS. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class MachineFormsTest {
    private fun on(vararg releases: Release, test: suspend TrueNasApi.(MockNas) -> Unit) = releases.forEach { release ->
        MockNas(release).start().use { nas ->
            runBlocking {
                val print = try {
                    RpcClient.connect("127.0.0.1", nas.port, null).close()
                    error("The certificate should have been rejected")
                } catch (e: UntrustedCertificateException) {
                    e.certificate.sha256
                }
                val rpc = RpcClient.connect("127.0.0.1", nas.port, print)
                try {
                    TrueNasApi(rpc, readOnly = false).apply { login(MockNas.USERNAME, MockNas.API_KEY) }.test(nas)
                } finally {
                    rpc.close()
                }
            }
            // To have them judged by the real thing.
            System.getenv("FORMS_DIR")?.let { folder ->
                val sent = nas.asked + listOf("cronjob.create", "cronjob.update").mapNotNull { name -> runCatching { name to nas.sent(name) }.getOrNull() }
                File(folder, "sent-$release.jsonl").appendText(sent.joinToString("") { (method, params) -> "${JsonArray(listOf(JsonPrimitive(method), params))}\n" })
            }
        }
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    private fun FormDraft.fill(vararg values: Pair<String, Any?>) = apply {
        values.forEach { (name, value) ->
            set(
                name,
                when (value) {
                    null -> null
                    is Number -> JsonPrimitive(value)
                    is Boolean -> JsonPrimitive(value)
                    else -> JsonPrimitive("$value")
                },
            )
        }
    }

    private suspend fun TrueNasApi.send(draft: FormDraft): Outcome {
        assertEquals(emptyList<String>(), draft.problems().map { it.path })
        return submit(draft)
    }

    private suspend fun TrueNasApi.submit(draft: FormDraft) = draft.submit(this, draft) {}
    private fun MockNas.all(method: String) = asked.filter { it.first == method }.map { it.second }
    private fun MockNas.last(method: String) = all(method).last()

    @Test
    fun `a virtual machine is created with its disk, its CD, its network and its display`() = on(Release.V25_10) { nas ->
        val draft = vmDraft()
        assertEquals(setOf("name", "disk_parent", "password"), draft.problems().map { it.field.name }.toSet())
        draft.fill("name" to "debian13", "disk_parent" to "tank/vm", "disk_size" to 20, "cd" to "/mnt/tank/iso/debian-13.iso", "password" to "secreta", "memory" to 1.5)
        assertEquals("debian13 creado", send(draft).done)
        val settings = nas.last("vm.create").single().jsonObject
        assertEquals("1536", settings.getValue("memory").toString())
        assertFalse("enable_secure_boot" in settings)
        assertEquals(
            listOf(
                """{"vm":3,"attributes":{"dtype":"DISK","create_zvol":true,"zvol_name":"tank/vm/debian13-disk0","zvol_volsize":21474836480,"type":"VIRTIO"}}""",
                """{"vm":3,"attributes":{"dtype":"CDROM","path":"/mnt/tank/iso/debian-13.iso"}}""",
                """{"vm":3,"attributes":{"dtype":"NIC","nic_attach":"br0","type":"VIRTIO"}}""",
                """{"vm":3,"attributes":{"dtype":"DISPLAY","type":"SPICE","bind":"0.0.0.0","password":"secreta","web":true}}""",
            ).map(::json),
            nas.all("vm.device.create").map { it.single() },
        )
        val made = virtualMachines().first { it.name == "debian13" }
        assertTrue(made.running && made.display)
        assertEquals("https://nas:444/vm/display/3/spice_auto.html?autoconnect=1", displayAddress(made, "nas:444"))
    }

    @Test
    fun `Windows gets what its installer asks for`() = on(Release.V25_04, Release.V26) { nas ->
        send(vmDraft().fill("name" to "win11", "system" to "windows", "disk" to "existing", "disk_path" to "/dev/zvol/tank/vm/copia", "display" to false, "start" to false))
        val settings = nas.last("vm.create").single().jsonObject
        assertEquals("\"OVMF_CODE_4M.secboot.fd\"", settings["bootloader_ovmf"].toString())
        listOf("enable_secure_boot", "trusted_platform_module", "hyperv_enlightenments").forEach { assertEquals(JsonPrimitive(true), settings[it]) }
        assertEquals(listOf("AHCI", "E1000"), nas.all("vm.device.create").map { (it.single().jsonObject.getValue("attributes").jsonObject.getValue("type") as JsonPrimitive).content })
        assertTrue(virtualMachines().first { it.name == "win11" }.stopped)
    }

    @Test
    fun `what cannot be finished leaves nothing behind, and what does not start stays`() = on(Release.V25_10) { nas ->
        val wrong = vmDraft().fill("name" to "mala", "disk_parent" to "tank/vm", "cd" to "/mnt/tank/debian.iso", "password" to "x")
        assertTrue(runCatching { submit(wrong) }.exceptionOrNull()!!.message!!.contains("must be a dataset"))
        assertEquals(json("""[3, {"zvols": true}]"""), nas.last("vm.delete"))
        assertNull(virtualMachines().find { it.name == "mala" })

        val big = submit(vmDraft().fill("name" to "enorme", "disk" to "none", "display" to false, "memory" to 976))
        assertTrue(big.failed)
        assertTrue(big.done, big.done.startsWith("enorme se ha creado, pero no arranca"))
        assertTrue(virtualMachines().any { it.name == "enorme" })
    }

    @Test
    fun `a virtual machine is changed, and only what changes is sent`() = on(Release.V25_04, Release.V25_10, Release.V26) { nas ->
        val (debian, windows) = virtualMachines()
        val draft = machineDraft(debian)
        // Renaming needs it to be off.
        assertFalse(draft.sections.flatMap { it.second }.any { it.name == "name" })
        assertEquals(JsonPrimitive(4), draft.values["cpus"])
        assertEquals(JsonPrimitive(4), draft.values["memory"])
        send(draft.fill("memory" to 6))
        assertEquals(json("""[1, {"memory": 6144}]"""), nas.last("vm.update"))
        send(machineDraft(windows).fill("name" to "win", "cpus" to 2, "autostart" to false))
        assertEquals(json("""[2, {"name": "win", "vcpus": 1, "cores": 2, "threads": 1, "autostart": false}]"""), nas.last("vm.update"))
        deleteMachine(windows, withDisks = true)
        assertEquals(listOf("debian"), virtualMachines().map { it.name })
    }

    @Test
    fun `containers of TrueNAS 26 and later`() = on(Release.V26) { nas ->
        val draft = containerDraft()
        assertEquals(setOf("image", "name"), draft.problems().map { it.field.name }.toSet())
        send(draft.fill("image" to "debian:trixie:amd64:default", "name" to "web"))
        assertEquals(
            json("""{"name":"web","description":"","autostart":true,"pool":"tank","image":{"name":"debian:trixie:amd64:default","version":"20261230"}}"""),
            nas.last("container.create").single(),
        )
        assertEquals(json("""{"container":8,"attributes":{"dtype":"NIC","nic_attach":"truenasbr0","type":"VIRTIO"}}"""), nas.last("container.device.create").single())
        val web = containers().first { it.name == "web" }
        assertTrue(web.running)
        send(deviceDraft(web, DeviceKind.Folder).fill("source" to "/mnt/tank/media", "target" to "/mnt/media"))
        assertEquals(listOf("NIC", "FILESYSTEM"), machineDevices(web).map { it.type })
        stopMachine(web)
        removeDevice(web, machineDevices(web).last())
        send(machineDraft(web.copy(state = "STOPPED")).fill("name" to "web2"))
        assertEquals(json("""[8, {"name": "web2"}]"""), nas.last("container.update"))
        deleteMachine(web, withSnapshots = true)
        assertEquals(json("""[8, {"recursive": true}]"""), nas.last("container.delete"))
    }

    @Test
    fun `containers of TrueNAS 25`() = on(Release.V25_04, Release.V25_10) { nas ->
        val draft = containerDraft()
        // Those that only make virtual machines are left out.
        send(draft.fill("image" to "alpine/3.22/default", "name" to "web", "memory" to 0.5, "cpus" to 2, "autostart" to false))
        assertEquals(
            json("""{"name":"web","image":"alpine/3.22/default","autostart":false,"cpu":"2","memory":536870912}"""),
            nas.last("virt.instance.create").single(),
        )
        val web = containers().first { it.name == "web" }
        assertTrue(web.running)
        val change = machineDraft(web)
        assertEquals("0.5", change.values["memory"].toString())
        send(change.fill("memory" to null, "cpus" to 4))
        assertEquals(json("""["web", {"memory": null, "cpu": "4"}]"""), nas.last("virt.instance.update"))
        send(deviceDraft(web, DeviceKind.Folder).fill("source" to "/mnt/tank/media", "target" to "/mnt/media"))
        send(deviceDraft(web, DeviceKind.Network).fill("network" to "enp3s0"))
        assertEquals(json("""["web", {"dev_type": "NIC", "nic_type": "MACVLAN", "parent": "enp3s0"}]"""), nas.last("virt.instance.device_add"))
        val devices = machineDevices(web)
        assertEquals(listOf(false, true), devices.take(2).map { it.removable })
        removeDevice(web, devices[1])
        deleteMachine(web)
        assertEquals(listOf("alpine"), containers().map { it.name })
    }

    @Test
    fun `more things are connected to a virtual machine`() = on(Release.V25_10) { nas ->
        val windows = virtualMachines()[1]
        send(deviceDraft(windows, DeviceKind.Cd).fill("cd" to "/mnt/tank/iso/debian-13.iso"))
        send(deviceDraft(windows, DeviceKind.Display).fill("password" to "x", "address" to "192.168.1.10"))
        send(deviceDraft(windows, DeviceKind.Network).fill("network" to "enp3s0", "network_type" to "E1000"))
        send(deviceDraft(windows, DeviceKind.Disk).fill("disk_parent" to "tank/vm"))
        assertEquals(listOf("CDROM", "DISPLAY", "NIC", "DISK"), machineDevices(windows).map { it.type })
        val disk = machineDevices(virtualMachines().first()).first()
        assertEquals("tank/vm/debian", disk.volume)
        removeDevice(windows, disk, withDisk = true)
        assertEquals(json("""[1, {"zvol": true}]"""), nas.last("vm.device.delete"))
    }

    @Test
    fun `tasks are created and changed`() = on(Release.V25_04, Release.V25_10, Release.V26) { nas ->
        send(cronDraft(null).fill("command" to "/mnt/tank/limpiar.sh", "user" to "demo", "frequency" to "weekly", "day" to "mon", "time" to "7:05"))
        assertEquals(
            json(
                """{"command":"/mnt/tank/limpiar.sh","description":"","user":"demo","schedule":{"minute":"5","hour":"7","dom":"*","month":"*","dow":"mon"},
                    "stdout":true,"stderr":false}""",
            ),
            nas.sent("cronjob.create").single(),
        )
        val old = cronJobs().first()
        send(cronDraft(old).fill("mail_output" to true))
        val changed = cronJobs().first()
        assertEquals(old.copy(stdout = false, schedule = Schedule("0", "4")), changed)

        send(startupDraft(null).fill("type" to "SCRIPT", "script" to "/mnt/tank/scripts/inicio.sh", "when" to "SHUTDOWN", "timeout" to 30))
        val made = startupTasks().last()
        assertEquals("/mnt/tank/scripts/inicio.sh" to "SHUTDOWN", made.what to made.`when`)
        send(startupDraft(made).fill("type" to "COMMAND", "command" to "echo hola"))
        assertEquals("echo hola", startupTasks().last().what)
        enableStartupTask(made, false)
        assertFalse(startupTasks().last().enabled)
        deleteStartupTask(made)
        assertEquals(1, startupTasks().size)
    }

    @Test
    fun `any schedule can be filled in without losing it`() {
        listOf(
            Schedule("*/15"), Schedule("0"), Schedule("30"), Schedule("5", "7"), Schedule("0", "0", dow = "sun"), Schedule("0", "3", dom = "31"),
            Schedule("0", "3", dow = "1-5"), Schedule("*/7"), Schedule("0", "3", month = "jan"), Schedule("0,30", "8-20"), Schedule("0", "*/2"),
        ).forEach { assertEquals(it, scheduleOf(JsonObject(it.toFields()))) }
        assertEquals("sun", (Schedule("0", "0", dow = "7").toFields().getValue("day") as JsonPrimitive).content)
        assertEquals("mon", (Schedule("0", "0", dow = "1").toFields().getValue("day") as JsonPrimitive).content)
    }

    @Test
    fun `permissions are changed as each kind of dataset wants them`() = on(Release.V25_04, Release.V25_10, Release.V26) { nas ->
        val owners = NewOwners("luis", null, recursive = true, traverse = false)
        listOf("/mnt/tank/media", "/mnt/tank/fotos").forEach { path ->
            val now = permissions(path)
            val eva = Access(Access.Who.USER, "eva", Access.Level.READ, id = 1003)
            setAcl(path, now.entriesWith(now.access + eva), owners)
            assertTrue(permissions(path).access.any { it.level == Access.Level.READ && it.who == Access.Who.USER })
            val sent = nas.last("filesystem.setacl").single().jsonObject
            assertEquals(json("""{"recursive": true, "traverse": false}"""), sent["options"])
            assertEquals(JsonPrimitive("luis"), sent["user"])
            assertFalse("group" in sent)
        }
        val simple = permissions("/mnt/tank/simple")
        setMode(simple.path, simple.modeWith(simple.access.map { if (it.who == Access.Who.EVERYONE) it.copy(level = Access.Level.NONE) else it }), NewOwners(null, null, false, true))
        assertEquals(json("""{"path": "/mnt/tank/simple", "mode": "750", "options": {"recursive": false, "traverse": false}}"""), nas.last("filesystem.setperm").single())
    }
}
