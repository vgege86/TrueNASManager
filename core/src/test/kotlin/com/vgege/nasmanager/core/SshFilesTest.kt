package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.rpc.isMac
import com.vgege.nasmanager.core.rpc.magicPacket
import com.vgege.nasmanager.core.ssh.FileChangedException
import com.vgege.nasmanager.core.ssh.FileException
import com.vgege.nasmanager.core.ssh.FileTooBigException
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.NasFile
import com.vgege.nasmanager.core.ssh.NoCommandsException
import com.vgege.nasmanager.core.ssh.SshAuth
import com.vgege.nasmanager.core.ssh.SshFiles
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.MockSsh
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SshFilesTest {
    private val nas = MockSsh()
    private val files = connect()
    private val photos = "/mnt/tank/fotos"

    private fun connect(): SshFiles {
        val auth = SshAuth.Password(MockSsh.PASSWORD)
        val identity = assertThrows(HostKeyException::class.java) { SshFiles.connect("127.0.0.1", nas.port, MockNas.USERNAME, auth, null) }
        return SshFiles.connect("127.0.0.1", nas.port, MockNas.USERNAME, auth, identity.fingerprint)
    }

    @After
    fun tearDown() {
        files.close()
        nas.close()
    }

    private fun names(folder: String = photos) = files.list(folder).map(NasFile::name).sorted()
    private fun real(path: String) = nas.root.resolve(path.drop(1))

    @Test
    fun `a folder shows what it has`() {
        assertEquals(listOf(".oculto", "2024", "notas.txt"), names())
        val (folder, file) = listOf("2024", "notas.txt").map { name -> files.list(photos).single { it.name == name } }
        assertTrue(folder.folder)
        assertFalse(file.folder)
        assertEquals(5, file.size)
        assertEquals("$photos/notas.txt", file.path)
        assertTrue(file.modified > 1_700_000_000)
        assertEquals(FileException.Reason.Missing, assertThrows(FileException::class.java) { files.list("/mnt/nada") }.reason)
    }

    @Test
    fun `a file is changed without becoming another`() {
        val path = "$photos/notas.txt"
        Files.setPosixFilePermissions(real(path), PosixFilePermissions.fromString("rw-rw-r--"))
        val id = Files.getAttribute(real(path), "unix:ino")
        var now = files.read(path, 100)
        assertEquals("Hola\n", now.decodeToString())
        // Longer, shorter and empty.
        for (size in listOf(300_000, 256 * 1024, 40_000, 3, 0)) {
            val data = Random(size).nextBytes(size)
            files.write(path, data, now)
            assertArrayEquals(data, Files.readAllBytes(real(path)))
            now = files.read(path, size)
            assertArrayEquals(data, now)
        }
        assertEquals(id, Files.getAttribute(real(path), "unix:ino"))
        assertEquals("rw-rw-r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(real(path))))
        assertEquals(listOf(".oculto", "2024", "notas.txt"), names())
    }

    @Test
    fun `what another changed meanwhile is not lost`() {
        val path = "$photos/notas.txt"
        val before = files.read(path, 100)
        for (other in listOf("Adiós\n", "Hola", "Hola\nAdiós\n")) {
            Files.writeString(real(path), other)
            assertThrows(FileChangedException::class.java) { files.write(path, "Yo".encodeToByteArray(), before) }
            assertEquals(other, Files.readString(real(path)))
        }
        files.write(path, "Yo".encodeToByteArray(), null)
        assertEquals("Yo", Files.readString(real(path)))
        assertThrows(FileTooBigException::class.java) { files.read(path, 1) }
        assertEquals(FileException.Reason.Missing, assertThrows(FileException::class.java) { files.write("$photos/nada", ByteArray(1), ByteArray(0)) }.reason)
        assertEquals(listOf(".oculto", "2024", "notas.txt"), names())
    }

    @Test
    fun `files of any size come and go whole`() {
        for (size in listOf(0, 1, 32_000, 256 * 1024, 256 * 1024 + 1, 5_000_003)) {
            val data = Random(size).nextBytes(size)
            val steps = mutableListOf<Long>()
            files.upload(ByteArrayInputStream(data), "$photos/año ñ $size.bin") { steps += it }
            assertArrayEquals(data, Files.readAllBytes(real("$photos/año ñ $size.bin")))
            assertEquals(size.toLong(), steps.last())
            val back = ByteArrayOutputStream()
            files.download("$photos/año ñ $size.bin", back) { steps += it }
            assertArrayEquals(data, back.toByteArray())
            assertEquals(size.toLong(), steps.last())
        }
        assertFalse(names().any { it.endsWith(".part") })
    }

    @Test
    fun `an upload that fails leaves nothing and one never replaces another`() {
        val before = names()
        val broken = object : java.io.InputStream() {
            private var left = 2_000_000
            override fun read() = if (left-- > 0) 1 else throw IOException("gone")
        }
        assertThrows(IOException::class.java) { files.upload(broken, "$photos/roto") {} }
        assertThrows(CancellationException::class.java) {
            files.upload(ByteArrayInputStream(ByteArray(3_000_000)), "$photos/cancelado") { throw CancellationException() }
        }
        assertThrows(FileException::class.java) { files.upload(ByteArrayInputStream(ByteArray(9)), "$photos/notas.txt") {} }
        assertEquals(before, names())
        assertEquals("Hola\n", Files.readString(real("$photos/notas.txt")))
    }

    @Test
    fun `folders are made, renamed and deleted with what they have`() {
        files.createFolder("$photos/nueva")
        files.rename("$photos/nueva", "$photos/otra")
        assertThrows(FileException::class.java) { files.rename("$photos/otra", "$photos/notas.txt") }
        Files.createDirectories(real("$photos/otra/a/b"))
        Files.writeString(real("$photos/otra/a/b/c"), "c")
        // What is behind a link is not inside.
        Files.createSymbolicLink(real("$photos/otra/enlace"), real("$photos/2024"))
        files.delete(files.list(photos).single { it.name == "otra" })
        assertEquals(listOf(".oculto", "2024", "notas.txt"), names())
        assertEquals(listOf("playa.jpg"), names("$photos/2024"))
    }

    private fun file(name: String) = files.list(photos).single { it.name == name }

    @Test
    fun `the NAS copies and moves by itself`() {
        // Whatever the names are.
        val odd = "-it's \"año\" \$HOME `id`;\n* \\"
        Files.createDirectories(real("$photos/$odd/dentro"))
        Files.writeString(real("$photos/$odd/dentro/uno"), "1")
        Files.createSymbolicLink(real("$photos/$odd/enlace"), java.nio.file.Path.of("nada"))
        files.copy(file(odd), "/mnt/backup/$odd") { _, _ -> }
        assertEquals("1", Files.readString(real("/mnt/backup/$odd/dentro/uno")))
        assertTrue(Files.isSymbolicLink(real("/mnt/backup/$odd/enlace")))
        assertTrue(odd in names())

        files.move(file(odd), "$photos/2024/otro") { _, _ -> }
        assertFalse(odd in names())
        // As to another dataset.
        files.copy(files.list("$photos/2024").single { it.name == "otro" }, "$photos/vuelta", move = true) { _, _ -> }
        assertEquals(listOf("playa.jpg"), names("$photos/2024"))
        assertEquals("1", Files.readString(real("$photos/vuelta/dentro/uno")))
        assertEquals(listOf(odd), names("/mnt/backup"))
    }

    @Test
    fun `what takes up the most is known`() {
        files.createFolder("$photos/con 'comillas' y ñ")
        Files.createDirectories(real("$photos/.zfs/snapshot/a/dentro"))
        val sizes = files.sizes(photos) {}
        assertEquals(setOf("2024", "con 'comillas' y ñ"), sizes.keys)
        assertTrue(sizes.getValue("2024") >= 3_000_000)
        assertEquals(setOf("dentro"), files.sizes("$photos/.zfs/snapshot/a") {}.keys)
        assertEquals(emptyMap<String, Long>(), files.sizes("$photos/2024") {})
        nas.refuseCommands = true
        assertThrows(NoCommandsException::class.java) { files.sizes(photos) {} }
    }

    @Test
    fun `a file is found wherever it is`() {
        Files.createDirectories(real("$photos/.zfs/snapshot/a"))
        Files.writeString(real("$photos/.zfs/snapshot/a/playa.jpg"), "")
        Files.createDirectories(real("$photos/Playas de 'aquí'"))
        Files.writeString(real("$photos/100% [x]*.txt"), "abc")
        fun find(name: String, most: Int = 100) = files.find("/mnt/tank", name, most) {}
        assertEquals(setOf("$photos/2024/playa.jpg", "$photos/Playas de 'aquí'"), find("PLAYA").map { it.path }.toSet())
        assertTrue(find("playas").single().folder)
        val odd = find("[x]*").single()
        assertEquals(listOf("100% [x]*.txt", 3L, false), listOf(odd.name, odd.size, odd.folder))
        assertTrue(odd.modified > 1_700_000_000)
        assertEquals(emptyList<NasFile>(), find("p*a"))
        assertEquals(1, find("a", most = 1).size)
        assertEquals("in every pool", listOf("$photos/2024/playa.jpg"), files.find("/mnt", "playa.jpg", 9) {}.map { it.path })
        assertEquals("a snapshot can be searched on its own", 1, files.find("$photos/.zfs/snapshot/a", "playa", 9) {}.size)
        assertTrue("the connection is still good", "2024" in names(photos))
    }

    @Test
    fun `a copy that fails leaves nothing and one never replaces another`() {
        val before = names()
        val note = file("notas.txt")
        for (work in listOf<() -> Unit>({ files.copy(note, "$photos/2024") { _, _ -> } }, { files.move(note, "$photos/2024") { _, _ -> } })) {
            assertEquals("File exists", assertThrows(FileException::class.java) { work() }.message)
        }
        val gone = NasFile("$photos/nada", false, false, 1, 1)
        assertEquals(FileException.Reason.Missing, assertThrows(FileException::class.java) { files.copy(gone, "$photos/b") { _, _ -> } }.reason)
        assertThrows(FileException::class.java) { files.copy(file("2024"), "$photos/2024/dentro") { _, _ -> } }
        nas.refuseCommands = true
        assertThrows(NoCommandsException::class.java) { files.copy(note, "$photos/b") { _, _ -> } }
        assertEquals(before, names())
        assertEquals(listOf("playa.jpg"), names("$photos/2024"))
    }

    @Test
    fun `a copy tells how it goes and can be cancelled`() {
        // Big enough to be caught halfway.
        ProcessBuilder("dd", "if=/dev/zero", "of=${real("$photos/grande")}", "bs=1M", "count=1500", "status=none").start().waitFor()
        val before = names()
        var total: Long? = null
        assertThrows(CancellationException::class.java) {
            files.copy(file("grande"), "$photos/copia") { _, all ->
                total = all
                if (all != null) throw CancellationException()
            }
        }
        assertEquals(1500L * 1024 * 1024, total)
        assertEquals(before, names())
        // The connection is still good.
        files.createFolder("$photos/otra")
    }

    @Test
    fun `the packet that turns it on`() {
        val packet = magicPacket("aa:bb:CC:00:11:22")
        assertEquals(102, packet.size)
        assertEquals("ffffffffffffaabbcc001122aabbcc001122", packet.take(18).joinToString("") { "%02x".format(it) })
        assertEquals("aabbcc001122", packet.takeLast(6).joinToString("") { "%02x".format(it) })
        assertFalse(isMac("00:00:00:00:00:00"))
        assertFalse(isMac(""))
    }
}
