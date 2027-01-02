package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.NasJson
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.core.ssh.wakeCommand
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/** A command the NAS runs at its hours. @param stdout,stderr whether what it writes there is thrown away instead of sent by mail. */
@Serializable
data class CronJob(
    val id: Long = 0,
    val command: String = "",
    val description: String = "",
    val user: String = "root",
    val enabled: Boolean = true,
    val stdout: Boolean = true,
    val stderr: Boolean = false,
    val schedule: Schedule = Schedule(),
)

/** A command, or a file with them, that the NAS runs when it starts or is shut down. */
@Serializable
data class StartupTask(
    val id: Long = 0,
    /** COMMAND or SCRIPT. */
    val type: String = "COMMAND",
    val command: String? = "",
    val script: String? = "",
    /** PREINIT, POSTINIT or SHUTDOWN. */
    val `when`: String = "POSTINIT",
    val enabled: Boolean = true,
    val timeout: Int = 10,
    val comment: String = "",
) {
    val what get() = (if (type == "SCRIPT") script else command).orEmpty()
}

suspend fun TrueNasApi.cronJobs(): List<CronJob> = NasJson.decodeFromJsonElement(rpc.call("cronjob.query"))

suspend fun TrueNasApi.startupTasks(): List<StartupTask> = NasJson.decodeFromJsonElement(rpc.call("initshutdownscript.query"))

/** @param id of the one to change, or null for a new one. */
suspend fun TrueNasApi.saveCronJob(id: Long?, values: JsonObject) = save("cronjob", id, values)

suspend fun TrueNasApi.saveStartupTask(id: Long?, values: JsonObject) = save("initshutdownscript", id, values)

private suspend fun TrueNasApi.save(namespace: String, id: Long?, values: JsonObject) =
    if (id == null) change("$namespace.create", values) else change("$namespace.update", JsonPrimitive(id), values)

suspend fun TrueNasApi.enableCronJob(job: CronJob, enable: Boolean) = saveCronJob(job.id, buildJsonObject { put("enabled", enable) })

suspend fun TrueNasApi.enableStartupTask(task: StartupTask, enable: Boolean) = saveStartupTask(task.id, buildJsonObject { put("enabled", enable) })

/** Ends when the command does. */
suspend fun TrueNasApi.runCronJob(job: CronJob) {
    job("cronjob.run", JsonPrimitive(job.id))
}

suspend fun TrueNasApi.deleteCronJob(job: CronJob) = change("cronjob.delete", JsonPrimitive(job.id))

suspend fun TrueNasApi.deleteStartupTask(task: StartupTask) = change("initshutdownscript.delete", JsonPrimitive(task.id))

/** What the disks can be told to do from time to time, all of them at once. */
enum class PeriodicTest(val option: String, internal val schedule: Schedule) {
    SHORT("short", Schedule(hour = "3", dow = "sun")), LONG("long", Schedule(hour = "3", dom = "1"));

    /** Their names change when the NAS restarts, so it looks for them each time. */
    internal val command get() = "/usr/sbin/smartctl --scan | while read -r disk rest; do /usr/sbin/smartctl -t $option \"\$disk\"; done"
}

/** TrueNAS 25.10 turned those of the versions before it into tasks with this command, for all the disks or for some. */
private val OWN_TEST = Regex("""midclt call disk\.smart_test (SHORT|LONG) '\["\*"]'""")

private fun CronJob.test() = PeriodicTest.entries.find { command.trim() == it.command }
    ?: OWN_TEST.matchEntire(command.trim())?.let { PeriodicTest.valueOf(it.groupValues[1]) }

/** Which of them a task does, if any, even if its hour was changed. */
val CronJob.periodicTest get() = if (enabled) test() else null

/** Null if the NAS has them in its web, as TrueNAS 25.04, and there are some there. */
suspend fun TrueNasApi.periodicTests(): List<PeriodicTest>? {
    val own = try {
        rpc.call("smart.test.query") as? JsonArray
    } catch (_: RpcException) {
        null
    }
    return if (own.isNullOrEmpty()) cronJobs().mapNotNull { it.periodicTest } else null
}

/** @param test null for none. */
suspend fun TrueNasApi.setPeriodicTest(test: PeriodicTest?, description: String) {
    val old = cronJobs().filter { it.test() != null }
    val kept = old.find { it.periodicTest == test && test != null }
    if (test != null && kept == null) {
        saveCronJob(
            null,
            buildJsonObject {
                put("command", test.command)
                put("description", description)
                put("user", "root")
                put("schedule", buildJsonObject {
                    put("minute", "0")
                    put("hour", test.schedule.hour)
                    put("dom", test.schedule.dom)
                    put("month", "*")
                    put("dow", test.schedule.dow)
                })
                // It would send a mail each time.
                put("stdout", true)
                put("stderr", true)
            },
        )
    }
    old.filter { it != kept }.forEach { deleteCronJob(it) }
}

/** So that it is still on after a restart. Does nothing if there already is a task for it. */
suspend fun TrueNasApi.keepWake(card: String, description: String) {
    val command = wakeCommand(card)
    val known = startupTasks().find { it.what.trim() == command }
    when {
        known == null -> saveStartupTask(
            null,
            buildJsonObject {
                put("type", "COMMAND")
                put("command", command)
                put("when", "POSTINIT")
                put("comment", description)
            },
        )
        !known.enabled -> enableStartupTask(known, true)
    }
}
