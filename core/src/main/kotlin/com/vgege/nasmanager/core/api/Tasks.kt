package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.NasJson
import kotlinx.serialization.Serializable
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
