package com.vgege.nasmanager.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.ApiMethod
import com.vgege.nasmanager.core.api.CatalogApp
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.Problem
import com.vgege.nasmanager.core.form.arguments
import com.vgege.nasmanager.core.form.changes
import com.vgege.nasmanager.core.form.clean
import com.vgege.nasmanager.core.form.initial
import com.vgege.nasmanager.core.form.load
import com.vgege.nasmanager.core.form.problems
import com.vgege.nasmanager.core.form.start
import com.vgege.nasmanager.tr
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** @param answer what the NAS gave back, when it is worth showing. @param failed when part of it did not go well. */
class Outcome(val done: String, val answer: JsonElement? = null, val failed: Boolean = false)

/** What the NAS answered to something run by hand. */
class Answer(val title: String, val value: JsonElement)

/**
 * A form being filled in.
 *
 * @param sections each with its title, empty for none.
 * @param editing whether it is about something that exists, so that what cannot change is locked.
 * @param onlyChanges only what has changed is sent, so only that has to be right.
 * @param warning what to ask before sending what was filled in, if anything.
 */
class FormDraft(
    val title: String,
    val sections: List<Pair<String, List<Field>>>,
    val action: String,
    val help: String = "",
    val warning: (JsonObject) -> String? = { null },
    val editing: Boolean = false,
    val onlyChanges: Boolean = false,
    start: (Field) -> JsonObject = { it.initial() as JsonObject },
    val submit: suspend TrueNasApi.(FormDraft, (Job) -> Unit) -> Outcome,
) {
    val root = Field("", title, FieldType.Group(sections.flatMap { it.second }), required = true)
    val before = start(root)
    var values by mutableStateOf(before)

    /** How it is going, while it is being sent. */
    var sending by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    val changed get() = values != before
    val changes get() = root.changes(before, values)

    fun problems(): List<Problem> {
        if (!onlyChanges) return root.problems(values)
        return sections.flatMap { it.second }.filter { before[it.name] != values[it.name] }.flatMap { it.problems(values[it.name]) }
    }

    fun set(name: String, value: JsonElement?) {
        values = JsonObject(if (value == null) values - name else values + (name to value))
    }

    /** What goes in the fields of one level, ready to send. */
    fun cleaned(fields: List<Field>) = Field("", "", FieldType.Group(fields), required = true).clean(values) as JsonObject
}

fun progressText(job: Job): String = listOfNotNull(
    job.progress.percent?.let { "${it.toInt()} %" }, job.progress.description?.trim()?.takeIf { it.isNotEmpty() },
).joinToString(" · ")

private const val NAME = "app_name"

private fun nameField(suggested: String?) = Field(
    NAME, tr(R.string.name),
    FieldType.Text(length = 1..40, pattern = Regex("^[a-z]([-a-z0-9]*[a-z0-9])?$"), patternHelp = tr(R.string.lowercase_letters_numbers_and_hyphens)),
    help = tr(R.string.what_it_will_be_called_on), required = true, default = suggested?.let(::JsonPrimitive),
)

private fun JsonObject.appName() = (getValue(NAME) as JsonPrimitive).content

suspend fun TrueNasApi.installDraft(app: CatalogApp): FormDraft {
    val form = appForm(app)
    return FormDraft(
        title = tr(R.string.install_x, app.title),
        sections = listOf("" to listOf(nameField(app.name))) + form.groups,
        action = tr(R.string.install),
        help = tr(R.string.version_x_each_app_writes_its, form.shownVersion),
    ) { draft, progress ->
        installApp(app, draft.values.appName(), form.version, draft.cleaned(form.fields), progress)
        Outcome(tr(R.string.x_has_been_installed, app.title))
    }
}

fun composeDraft() = FormDraft(
    title = tr(R.string.install_from_docker_compose),
    sections = listOf(
        "" to listOf(
            nameField(null),
            Field("compose", tr(R.string.compose_file), FieldType.Text(multiline = true), help = tr(R.string.in_yaml_like_the_apps_docker), required = true),
        ),
    ),
    action = tr(R.string.install),
) { draft, progress ->
    val name = draft.values.appName()
    installCompose(name, (draft.values.getValue("compose") as JsonPrimitive).content, progress)
    Outcome(tr(R.string.x_has_been_installed, name))
}

suspend fun TrueNasApi.configureDraft(name: String, title: String, custom: Boolean): FormDraft {
    val warning = tr(R.string.x_will_be_created_again_with, title)
    if (custom) {
        val field = Field("compose", tr(R.string.compose_file), FieldType.Json(FieldType.Json.Shape.Object), required = true)
        val current = compose(name)
        return FormDraft(
            title = tr(R.string.configure_x, title), sections = listOf("" to listOf(field)), action = tr(R.string.save), warning = { warning }, editing = true,
            help = tr(R.string.this_is_how_truenas_keeps_it),
            start = { it.load(JsonObject(mapOf("compose" to current))) as JsonObject },
        ) { draft, progress ->
            setCompose(name, draft.cleaned(listOf(field)).getValue("compose"), progress)
            Outcome(tr(R.string.x_has_been_configured, title))
        }
    }
    val (form, current) = installedForm(name)
    return FormDraft(
        title = tr(R.string.configure_x, title), sections = form.groups, action = tr(R.string.save), warning = { warning }, editing = true,
        start = { it.load(current) as JsonObject },
    ) { draft, progress ->
        configureApp(name, draft.cleaned(form.fields), progress)
        Outcome(tr(R.string.x_has_been_configured, title))
    }
}

private fun unknown() = tr(R.string.the_app_does_not_know_what)

/** A method with everything it takes to be filled in. */
fun methodDraft(method: ApiMethod, known: Map<String, JsonElement> = emptyMap()): FormDraft {
    val data = method.parameters.singleOrNull()?.takeIf { method.action == "create" && it.type is FieldType.Group }
    if (data != null) {
        return FormDraft(method.name, listOf("" to (data.type as FieldType.Group).fields), tr(R.string.create), method.description) { draft, progress ->
            callMethod(method, listOf(data.clean(draft.values) ?: JsonNull), progress)
            Outcome(tr(R.string.created))
        }
    }
    return FormDraft(
        title = method.name,
        sections = listOf("" to method.parameters),
        action = tr(R.string.run),
        help = method.description,
        warning = { unknown().takeIf { !method.reads } },
        start = { root ->
            val fields = (root.type as FieldType.Group).fields
            JsonObject(fields.zip(fields.start()).mapNotNull { (field, value) -> (known[field.name] ?: value)?.let { field.name to it } }.toMap())
        },
    ) { draft, progress ->
        val answer = callMethod(method, method.parameters.arguments(method.parameters.map { draft.values[it.name] }), progress)
        Outcome(tr(R.string.done), answer.takeIf { it != JsonNull })
    }
}

/**
 * Changes something that exists.
 *
 * @param id of it, or null for settings, of which there is only one.
 */
fun updateDraft(method: ApiMethod, id: JsonElement?, title: String, current: JsonObject): FormDraft? {
    val data = method.parameters.getOrNull(if (id == null) 0 else 1) ?: return null
    if (data.type !is FieldType.Group) return null
    return FormDraft(
        title = title,
        sections = listOf("" to (data.type as FieldType.Group).fields),
        action = tr(R.string.save),
        help = method.description,
        editing = true,
        onlyChanges = true,
        start = { it.load(current) as JsonObject },
    ) { draft, progress ->
        callMethod(method, listOfNotNull(id, draft.changes), progress)
        Outcome(tr(R.string.changes_saved))
    }
}
