package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.core.ssh.SmartException
import com.vgege.nasmanager.core.ssh.SmartReport
import com.vgege.nasmanager.core.ssh.SshAuth
import com.vgege.nasmanager.core.ssh.WakeCard
import com.vgege.nasmanager.core.ssh.checkSelfTest
import com.vgege.nasmanager.core.ssh.enableWake
import com.vgege.nasmanager.core.ssh.parseSmart
import com.vgege.nasmanager.core.ssh.parseWake
import com.vgege.nasmanager.core.ssh.readSmart
import com.vgege.nasmanager.core.ssh.readWake
import com.vgege.nasmanager.core.ssh.selfTest
import com.vgege.nasmanager.mock.MockNas
import com.vgege.nasmanager.mock.MockSsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SmartTest {
    @Test
    fun `it is read with and without the password`() = MockSsh().use { ssh ->
        val auth = SshAuth.Password(MockSsh.PASSWORD)
        val print = assertThrows(HostKeyException::class.java) { readSmart("127.0.0.1", ssh.port, MockNas.USERNAME, auth, null, "sda") }.fingerprint
        for (asks in listOf(true, false)) {
            ssh.sudoAsks = asks
            val report = readSmart("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "sda")
            assertEquals(SmartReport(true, 31_245, 87, 8, 0, 0, 2, null, null, true, 1_245, null, 2, 430), report)
            assertEquals(SmartReport.Verdict.WATCH, report.verdict)
        }
        assertThrows(IllegalArgumentException::class.java) { readSmart("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "sda; reboot") }
        Unit
    }

    @Test
    fun `an NVMe disk tells it in another way`() {
        val report = parseSmart(
            """{"device": {"protocol": "NVMe"}, "smart_status": {"passed": true, "nvme": {"value": 0}}, "power_on_time": {"hours": 9000}, "power_cycle_count": 40,
            "nvme_smart_health_information_log": {"critical_warning": 0, "percentage_used": 12, "data_units_written": 2000000, "media_errors": 0},
            "nvme_self_test_log": {"table": [null, {"self_test_result": {"value": 0}}]}}""",
        )
        assertEquals(SmartReport(true, 9_000, 40, null, null, 0, null, 12, 1_024_000_000_000, true), report)
        assertEquals(SmartReport.Verdict.GOOD, report.verdict)
        assertEquals(SmartReport.Verdict.BAD, parseSmart("""{"smart_status": {"passed": true}, "nvme_smart_health_information_log": {"critical_warning": 4}}""").verdict)
    }

    @Test
    fun `an interrupted test says nothing and a failed one does`() {
        fun test(status: String) = parseSmart("""{"smart_status": {"passed": true}, "ata_smart_self_test_log": {"extended": {"table": [{"status": $status}]}}}""")
        assertNull(test("""{"value": 24}""").lastTest)
        assertEquals(SmartReport.Verdict.WATCH, test("""{"value": 112, "passed": false}""").verdict)
    }

    @Test
    fun `a network card is set to turn on the NAS`() = MockSsh().use { ssh ->
        val auth = SshAuth.Password(MockSsh.PASSWORD)
        val print = assertThrows(HostKeyException::class.java) { readWake("127.0.0.1", ssh.port, MockNas.USERNAME, auth, null, "enp3s0") }.fingerprint
        fun read() = readWake("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "enp3s0")
        assertEquals(WakeCard(supported = true, on = false), read())
        enableWake("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "enp3s0")
        assertEquals(WakeCard(supported = true, on = true), read())
        assertThrows(IllegalArgumentException::class.java) { enableWake("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "a; reboot") }
        assertEquals("one of a virtual machine says nothing", WakeCard(supported = false, on = false), parseWake("Settings for ens3:\n\tLink detected: yes\n"))
    }

    @Test
    fun `a disk checks itself`() = MockSsh().use { ssh ->
        val auth = SshAuth.Password(MockSsh.PASSWORD)
        val print = assertThrows(HostKeyException::class.java) { readSmart("127.0.0.1", ssh.port, MockNas.USERNAME, auth, null, "sda") }.fingerprint
        fun test(test: SelfTest) = selfTest("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "sda", test)
        fun testing() = readSmart("127.0.0.1", ssh.port, MockNas.USERNAME, auth, print, "sda").testing
        assertNull(testing())
        test(SelfTest.LONG)
        assertEquals(30, testing())
        assertEquals(SmartException.Reason.Refused, assertThrows(SmartException::class.java) { test(SelfTest.SHORT) }.reason)
        test(SelfTest.STOP)
        assertNull(testing())
        checkSelfTest("""{"smartctl": {"exit_status": 64}}""")
        val nvme = parseSmart("""{"nvme_smart_health_information_log": {"critical_warning": 0, "power_on_hours": 50},
            "nvme_self_test_log": {"current_self_test_operation": {"value": 2}, "current_self_test_completion_percent": 12, "table": [{"self_test_result": {"value": 0}, "power_on_hours": 20}]}}""")
        assertEquals(12, nvme.testing)
        assertEquals(30L, nvme.lastTestAge)
    }

    @Test
    fun `why there is nothing to read`() {
        fun reason(message: String) =
            assertThrows(SmartException::class.java) { parseSmart("""{"smartctl": {"messages": [{"string": "$message", "severity": "error"}], "exit_status": 2}}""") }.reason
        assertEquals(SmartException.Reason.Denied, reason("Smartctl open device: /dev/sda failed: Permission denied"))
        assertEquals(SmartException.Reason.Unsupported, reason("/dev/sda: Unknown USB bridge"))
    }
}
