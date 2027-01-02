package com.vgege.nasmanager.core.ssh

import com.trilead.ssh2.ChannelCondition
import com.trilead.ssh2.Connection
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What a disk says of itself. Whatever it does not say is null.
 *
 * @param passed whether the disk believes it will go on working.
 * @param reallocated damaged sectors it has put others in place of.
 * @param pending sectors it could not read, and will replace if it still cannot.
 * @param unreadable those it has given up on, or what it could not recover in the case of NVMe.
 * @param cableErrors of what goes between the disk and the NAS, which are not the disk's fault.
 * @param wear how much of its life an SSD has used, in percent. It may go past 100.
 * @param written bytes.
 * @param lastTest whether the last test it was told to do went well, and [lastTestAge] how many hours it was on since.
 * @param testing how much of the one it is doing now is done, in percent, or null if it is doing none.
 * @param shortTest how many minutes it takes, as the disk tells. The same for [longTest].
 */
data class SmartReport(
    val passed: Boolean?,
    val hours: Long?,
    val starts: Long?,
    val reallocated: Long?,
    val pending: Long?,
    val unreadable: Long?,
    val cableErrors: Long?,
    val wear: Long?,
    val written: Long?,
    val lastTest: Boolean?,
    val lastTestAge: Long? = null,
    val testing: Int? = null,
    val shortTest: Long? = null,
    val longTest: Long? = null,
) {
    enum class Verdict { GOOD, WATCH, BAD }

    val verdict get() = when {
        passed == false -> Verdict.BAD
        listOf(reallocated, pending, unreadable).any { (it ?: 0) > 0 } || (wear ?: 0) >= 90 || lastTest == false -> Verdict.WATCH
        else -> Verdict.GOOD
    }
}

class SmartException(val reason: Reason, detail: String = "") : IOException(detail) {
    enum class Reason {
        /** The user may not run it as an administrator. */
        Denied,
        /** The disk does not have it, as some in USB boxes and those of virtual machines. */
        Unsupported,
        /** It would not start the test. */
        Refused,
    }
}

/** What the disk can be told about checking itself. It goes on working meanwhile, and nothing in it changes. */
enum class SelfTest(internal val option: String) { SHORT("-t short"), LONG("-t long"), STOP("-X") }

/**
 * Blocks. Reads it with smartctl, as TrueNAS no longer offers it in any other way. Nothing is changed in the disk.
 *
 * @param wake whether to read it even if it is asleep. If not, it is as if it did not tell its health.
 */
fun readSmart(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, disk: String, wake: Boolean = true): SmartReport =
    parseSmart(smartctl(host, port, username, auth, confirmedFingerprint, if (wake) "-a" else "-a -n standby", disk))

/** Blocks, but not until the test ends: how it goes is in what [readSmart] gives. */
fun selfTest(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, disk: String, test: SelfTest) =
    checkSelfTest(smartctl(host, port, username, auth, confirmedFingerprint, test.option, disk))

internal fun checkSelfTest(text: String) {
    val answer = parse(text).child("smartctl") ?: return
    // The rest of the bits tell of the health of the disk.
    if ((answer.long("exit_status") ?: 0) and 7 == 0L) return
    val said = answer.said()
    throw SmartException(if (said.denied) SmartException.Reason.Denied else SmartException.Reason.Refused, said.joinToString("\n"))
}

private fun smartctl(host: String, port: Int, username: String, auth: SshAuth, confirmedFingerprint: String?, options: String, disk: String): String {
    // It goes in a command, and comes from elsewhere.
    require(DISK_NAME.matches(disk)) { "Not a disk: $disk" }
    return openSsh(host, port, username, auth, confirmedFingerprint) { connection ->
        try {
            val command = "/usr/sbin/smartctl -j $options /dev/$disk"
            val first = connection.run(if (username == "root") command else "sudo -n $command", null)
            val password = (auth as? SshAuth.Password)?.password
            val answer = if ('{' in first || username == "root" || password == null) first else connection.run("sudo -S -p '' $command", password)
            if ('{' !in answer) throw SmartException(SmartException.Reason.Denied)
            answer.substring(answer.indexOf('{'))
        } finally {
            connection.close()
        }
    }
}

private val DISK_NAME = Regex("[a-z]+[a-z0-9]*")

/** What it writes, whatever the code it ends with: smartctl uses it to tell of the health of the disk. */
private fun Connection.run(command: String, input: String?): String {
    val session = openSession()
    try {
        session.execCommand(command)
        if (input != null) session.stdin.write((input + "\n").encodeToByteArray())
        session.stdin.close()
        val output = java.io.ByteArrayOutputStream()
        val deadline = System.nanoTime() + 60_000_000_000
        while (true) {
            val state = session.waitForCondition(ChannelCondition.STDOUT_DATA or ChannelCondition.EOF, 1_000)
            while (session.stdout.available() > 0) output.write(session.stdout.read())
            // Unread, it would fill up and hold the command.
            while (session.stderr.available() > 0) session.stderr.read()
            if (state and ChannelCondition.EOF != 0 && session.stdout.available() == 0) return output.toString("UTF-8")
            if (System.nanoTime() > deadline) throw IOException("No answer to smartctl")
        }
    } finally {
        session.close()
    }
}

private fun JsonObject.child(key: String) = this[key] as? JsonObject
private fun JsonObject.list(key: String) = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun parse(text: String): JsonObject = try {
    Json.parseToJsonElement(text) as JsonObject
} catch (e: IllegalArgumentException) {
    throw IOException(e)
}

private fun JsonObject.said() = list("messages").mapNotNull { (it["string"] as? JsonPrimitive)?.contentOrNull }
private val List<String>.denied get() = any { "Permission denied" in it || "Operation not permitted" in it }

internal fun parseSmart(text: String): SmartReport {
    val answer = parse(text)
    val passed = answer.child("smart_status")?.flag("passed")
    val attributes = answer.child("ata_smart_attributes")?.list("table").orEmpty()
    val nvme = answer.child("nvme_smart_health_information_log")
    val grown = answer.long("scsi_grown_defect_list")
    if (passed == null && attributes.isEmpty() && nvme == null && grown == null) {
        val said = answer.child("smartctl")?.said().orEmpty()
        throw SmartException(if (said.denied) SmartException.Reason.Denied else SmartException.Reason.Unsupported, said.joinToString("\n"))
    }
    fun raw(id: Long) = attributes.find { it.long("id") == id }?.child("raw")?.long("value")
    val tests = answer.child("ata_smart_self_test_log")
    // Both write the latest first. Without "passed", it was interrupted, which says nothing.
    val lastAta = (tests?.child("extended") ?: tests?.child("standard"))?.list("table")?.firstOrNull()
    val ataTest = lastAta?.child("status")?.flag("passed")
    val nvmeTests = answer.child("nvme_self_test_log")
    val lastNvme = nvmeTests?.list("table")?.firstOrNull()
    val nvmeTest = lastNvme?.child("self_test_result")?.long("value")
    val hours = answer.child("power_on_time")?.long("hours") ?: nvme?.long("power_on_hours")
    val lastTest = ataTest ?: nvmeTest?.let { it !in 5..7 }
    val ataTests = answer.child("ata_smart_data")?.child("self_test")
    // From 240 to 249, in tenths of what is left.
    val left = ataTests?.child("status")?.long("value")?.takeIf { it in 240..249 }?.let { (it - 240) * 10 }
    val nvmeNow = nvmeTests?.takeIf { (it.child("current_self_test_operation")?.long("value") ?: 0) != 0L }?.let { it.long("current_self_test_completion_percent") ?: 0 }
    return SmartReport(
        passed = if ((nvme?.long("critical_warning") ?: 0) != 0L) false else passed,
        hours = hours,
        starts = answer.long("power_cycle_count") ?: nvme?.long("power_cycles"),
        reallocated = raw(5) ?: grown,
        pending = raw(197),
        unreadable = raw(198) ?: nvme?.long("media_errors"),
        cableErrors = raw(199),
        wear = nvme?.long("percentage_used") ?: answer.child("endurance_used")?.long("current_percent"),
        // In thousands of sectors of 512 bytes.
        written = nvme?.long("data_units_written")?.let { it * 512_000 },
        lastTest = lastTest,
        lastTestAge = (lastAta?.long("lifetime_hours") ?: lastNvme?.long("power_on_hours"))?.let { hours?.minus(it) }?.takeIf { it >= 0 && lastTest != null },
        testing = (left?.let { 100 - it } ?: nvmeNow)?.toInt(),
        shortTest = ataTests?.child("polling_minutes")?.long("short"),
        longTest = ataTests?.child("polling_minutes")?.long("extended"),
    )
}
