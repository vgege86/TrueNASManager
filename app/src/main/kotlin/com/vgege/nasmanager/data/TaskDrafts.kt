package com.vgege.nasmanager.data

import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.StartupTask
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.api.saveCronJob
import com.vgege.nasmanager.core.api.saveStartupTask
import com.vgege.nasmanager.core.form.Condition
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.Format
import com.vgege.nasmanager.core.form.Option
import com.vgege.nasmanager.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// The forms of what the NAS runs by itself

private const val MINUTES = "minutes"
private const val HOURLY = "hourly"
private const val DAILY = "daily"
private const val WEEKLY = "weekly"
private const val MONTHLY = "monthly"
private const val CUSTOM = "custom"

private val EVERY = listOf(5, 10, 15, 30)
private val PARTS = listOf("minute", "hour", "dom", "month", "dow")
private val DAYS = listOf(
    "mon" to R.string.monday, "tue" to R.string.tuesday, "wed" to R.string.wednesday, "thu" to R.string.thursday,
    "fri" to R.string.friday, "sat" to R.string.saturday, "sun" to R.string.sunday,
)

/** How it is filled in: what cannot be told in a simple way is left as the NAS writes it. */
internal fun Schedule.toFields(): Map<String, JsonElement> {
    val raw = "$minute $hour $dom $month $dow"
    val at = minute.toIntOrNull()
    val hours = hour.toIntOrNull()
    val everyDay = dom == "*" && dow == "*"
    fun fields(frequency: String, vararg more: Pair<String, JsonElement>) = mapOf("frequency" to JsonPrimitive(frequency), *more)
    val time = if (at != null && hours != null) "time" to JsonPrimitive("%02d:%02d".format(java.util.Locale.ROOT, hours, at)) else null
    val step = minute.removePrefix("*/").toIntOrNull()
    val day = DAYS.map { it.first }.find { it == dow.lowercase() } ?: dow.toIntOrNull()?.takeIf { it in 0..7 }?.let { DAYS[(it + 6) % 7].first }
    return when {
        month != "*" -> null
        everyDay && hour == "*" && at == null && step in EVERY -> fields(MINUTES, "every" to JsonPrimitive("$step"))
        everyDay && hour == "*" && at != null -> fields(HOURLY, "at" to JsonPrimitive(at))
        time == null -> null
        everyDay -> fields(DAILY, time)
        dom == "*" && day != null -> fields(WEEKLY, time, "day" to JsonPrimitive(day))
        dow == "*" && dom.toIntOrNull() != null -> fields(MONTHLY, time, "date" to JsonPrimitive(dom.toInt()))
        else -> null
    } ?: fields(CUSTOM, "cron" to JsonPrimitive(raw))
}

internal fun scheduleOf(values: JsonObject): Schedule {
    val (hour, minute) = values.text("time").ifEmpty { "0:0" }.split(':').map { "${it.trim().toInt()}" }
    return when (values.text("frequency")) {
        MINUTES -> Schedule(minute = "*/${values.text("every")}")
        HOURLY -> Schedule(minute = values.text("at"))
        DAILY -> Schedule(minute, hour)
        WEEKLY -> Schedule(minute, hour, dow = values.text("day"))
        MONTHLY -> Schedule(minute, hour, dom = values.text("date"))
        else -> values.text("cron").trim().split(Regex("\\s+")).let { Schedule(it[0], it[1], it[2], it[3], it[4]) }
    }
}

private fun scheduleFields(): List<Field> {
    val timed = listOf(Condition("frequency", "in", JsonArray(listOf(DAILY, WEEKLY, MONTHLY).map(::JsonPrimitive))))
    return listOf(
        Field(
            "frequency", tr(R.string.how_often),
            FieldType.Text(
                options(
                    MINUTES to tr(R.string.every_few_minutes), HOURLY to tr(R.string.every_hour), DAILY to tr(R.string.every_day),
                    WEEKLY to tr(R.string.every_week), MONTHLY to tr(R.string.every_month), CUSTOM to tr(R.string.another_way),
                ),
            ),
            required = true, default = JsonPrimitive(DAILY),
        ),
        Field(
            "every", tr(R.string.minutes_between), FieldType.Text(EVERY.map { Option(JsonPrimitive("$it"), "$it") }),
            required = true, default = JsonPrimitive("15"), showIf = sameAs("frequency", MINUTES),
        ),
        Field(
            "at", tr(R.string.minute_of_the_hour), FieldType.Number(whole = true, min = 0.0, max = 59.0),
            required = true, default = JsonPrimitive(0), showIf = sameAs("frequency", HOURLY),
        ),
        Field(
            "day", tr(R.string.day_of_the_week), FieldType.Text(DAYS.map { (value, name) -> Option(JsonPrimitive(value), tr(name)) }),
            required = true, default = JsonPrimitive("sun"), showIf = sameAs("frequency", WEEKLY),
        ),
        Field(
            "date", tr(R.string.day_of_the_month), FieldType.Number(whole = true, min = 1.0, max = 31.0), help = tr(R.string.day_of_the_month_help),
            required = true, default = JsonPrimitive(1), showIf = sameAs("frequency", MONTHLY),
        ),
        Field(
            "time", tr(R.string.time), FieldType.Text(pattern = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$"), patternHelp = tr(R.string.time_rule)),
            help = tr(R.string.time_of_the_nas), required = true, default = JsonPrimitive("03:00"), showIf = timed,
        ),
        Field(
            "cron", tr(R.string.cron_expression), FieldType.Text(pattern = Regex("^\\s*\\S+(\\s+\\S+){4}\\s*$"), patternHelp = tr(R.string.cron_rule)),
            help = tr(R.string.cron_help), required = true, showIf = sameAs("frequency", CUSTOM),
        ),
    )
}

/** @param job to change, or null for a new one. */
suspend fun TrueNasApi.cronDraft(job: CronJob?): FormDraft {
    // The list is a help: those of a directory are not in it, and it may not be allowed.
    val names = runCatching { users().map { it.username } }.getOrDefault(emptyList())
    val user = job?.user ?: "root"
    val users = (listOf(user) + names.sorted()).distinct().map { Option(JsonPrimitive(it), it) }
    return FormDraft(
        title = tr(if (job == null) R.string.new_task else R.string.edit_task),
        sections = listOf(
            "" to listOf(
                Field("command", tr(R.string.command), FieldType.Text(length = 1..Int.MAX_VALUE, multiline = true), help = tr(R.string.command_help), required = true, default = job?.command?.let(::JsonPrimitive)),
                Field("description", tr(R.string.description), FieldType.Text(length = 0..200), default = JsonPrimitive(job?.description.orEmpty())),
                Field("user", tr(R.string.run_as), FieldType.Text(users), help = tr(R.string.run_as_help), required = true, default = JsonPrimitive(user)),
            ),
            tr(R.string.when_to) to scheduleFields().map { field -> field.startingAt(job?.schedule?.toFields()?.get(field.name)) },
            tr(R.string.mail) to listOf(
                Field("mail_output", tr(R.string.mail_output), FieldType.Flag, help = tr(R.string.mail_output_help), required = true, default = JsonPrimitive(job?.stdout == false)),
                Field("mail_errors", tr(R.string.mail_errors), FieldType.Flag, required = true, default = JsonPrimitive(job?.stderr != true)),
            ),
        ),
        action = tr(if (job == null) R.string.create else R.string.save),
    ) { draft, _ ->
        val values = draft.values
        val schedule = scheduleOf(values)
        saveCronJob(
            job?.id,
            buildJsonObject {
                put("command", values.text("command"))
                put("description", values.text("description"))
                put("user", values.text("user"))
                putJsonObject("schedule") {
                    PARTS.zip(listOf(schedule.minute, schedule.hour, schedule.dom, schedule.month, schedule.dow)).forEach { (name, value) -> put(name, value) }
                }
                put("stdout", !values.flag("mail_output"))
                put("stderr", !values.flag("mail_errors"))
            },
        )
        Outcome(tr(if (job == null) R.string.task_created else R.string.changes_saved))
    }
}

private fun Field.startingAt(value: JsonElement?) = if (value == null) this else Field(name, label, type, help, required, value, showIf = showIf)

/** @param task to change, or null for a new one. */
fun startupDraft(task: StartupTask?) = FormDraft(
    title = tr(if (task == null) R.string.new_startup_task else R.string.edit_task),
    sections = listOf(
        "" to listOf(
            Field(
                "type", tr(R.string.what_to_run), FieldType.Text(options("COMMAND" to tr(R.string.command), "SCRIPT" to tr(R.string.script))),
                required = true, default = JsonPrimitive(task?.type ?: "COMMAND"),
            ),
            Field(
                "command", tr(R.string.command), FieldType.Text(length = 1..Int.MAX_VALUE, multiline = true), help = tr(R.string.as_root_help),
                required = true, default = task?.command?.ifEmpty { null }?.let(::JsonPrimitive), showIf = sameAs("type", "COMMAND"),
            ),
            Field(
                "script", tr(R.string.script), FieldType.Text(format = Format.AbsolutePath, path = true, file = true), help = tr(R.string.script_help),
                required = true, default = task?.script?.ifEmpty { null }?.let(::JsonPrimitive), showIf = sameAs("type", "SCRIPT"),
            ),
            Field(
                "when", tr(R.string.when_to),
                FieldType.Text(options("POSTINIT" to tr(R.string.after_starting), "PREINIT" to tr(R.string.before_starting), "SHUTDOWN" to tr(R.string.when_shutting_down))),
                help = tr(R.string.when_to_help), required = true, default = JsonPrimitive(task?.`when` ?: "POSTINIT"),
            ),
            Field("comment", tr(R.string.description), FieldType.Text(length = 0..255), default = JsonPrimitive(task?.comment.orEmpty())),
            Field(
                "timeout", tr(R.string.seconds_to_wait), FieldType.Number(whole = true, min = 1.0), help = tr(R.string.seconds_to_wait_help),
                required = true, default = JsonPrimitive(task?.timeout ?: 10),
            ),
        ),
    ),
    action = tr(if (task == null) R.string.create else R.string.save),
) { draft, _ ->
    val values = draft.values
    val script = values.text("type") == "SCRIPT"
    saveStartupTask(
        task?.id,
        buildJsonObject {
            put("type", values.text("type"))
            put("command", if (script) "" else values.text("command"))
            put("script", if (script) values.text("script") else "")
            put("when", values.text("when"))
            put("comment", values.text("comment"))
            put("timeout", values.text("timeout").toInt())
        },
    )
    Outcome(tr(if (task == null) R.string.task_created else R.string.changes_saved))
}
