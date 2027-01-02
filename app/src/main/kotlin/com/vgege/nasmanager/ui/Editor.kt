package com.vgege.nasmanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.PathEntry
import com.vgege.nasmanager.core.form.Field
import com.vgege.nasmanager.core.form.FieldType
import com.vgege.nasmanager.core.form.Option
import com.vgege.nasmanager.core.form.REDACTED
import com.vgege.nasmanager.core.form.newItem
import com.vgege.nasmanager.core.form.problems
import com.vgege.nasmanager.core.form.start
import com.vgege.nasmanager.core.form.typed
import com.vgege.nasmanager.core.form.variantOf
import com.vgege.nasmanager.core.form.visible
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * What every field of a form needs to know.
 *
 * @param strict whether to point out what is missing too, once the user has tried to go on.
 */
class FormContext(val editing: Boolean, val strict: Boolean, val folders: Folders)

/** What is inside a folder of the NAS, with its files too if asked for. */
typealias Folders = suspend (path: String, files: Boolean) -> Section<List<PathEntry>>

/** Edits anything a form can hold. */
@Composable
fun FieldEditor(field: Field, value: JsonElement?, context: FormContext, onChange: (JsonElement?) -> Unit) {
    val locked = field.fixed && context.editing
    when (val type = field.type) {
        is FieldType.Fixed -> Unit
        is FieldType.Text ->
            if (type.options.isEmpty()) TextEditor(field, value, context, locked, onChange) else OptionEditor(field, type.options, value, context, locked, onChange)
        is FieldType.Number ->
            if (type.options.isEmpty()) TextEditor(field, value, context, locked, onChange) else OptionEditor(field, type.options, value, context, locked, onChange)
        is FieldType.Json -> TextEditor(field, value, context, locked, onChange)
        FieldType.Flag -> FlagEditor(field, value, locked, onChange)
        is FieldType.Group -> Frame(field, value, onChange) {
            GroupEditor(type.fields, value as? JsonObject ?: JsonObject(emptyMap()), context, onChange)
        }
        is FieldType.Items -> Frame(field, value, onChange) { ItemsEditor(field, type, value as? JsonArray ?: JsonArray(emptyList()), context, onChange) }
        is FieldType.OneOf -> Frame(field, value, onChange) { VariantEditor(field, type, value, context, onChange) }
    }
}

/** The fields of one level, without those that do not count for what the others hold. */
@Composable
fun GroupEditor(fields: List<Field>, value: JsonObject, context: FormContext, onChange: (JsonObject) -> Unit) {
    fields.filter { it.visible(value) }.forEach { child ->
        key(child.name) {
            FieldEditor(child, value[child.name], context) { onChange(JsonObject(if (it == null) value - child.name else value + (child.name to it))) }
        }
    }
}

/** Something with more inside, which may be left out if it is optional. */
@Composable
private fun Frame(field: Field, value: JsonElement?, onChange: (JsonElement?) -> Unit, content: @Composable () -> Unit) {
    val optional = !field.required || field.nullable
    if (value == null && field.type !is FieldType.OneOf) {
        Column {
            TextButton({ onChange(field.start()) }) { Text(tr(R.string.add_x, field.label)) }
            Help(field.help)
        }
        return
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (optional && value != null) TextButton({ onChange(null) }) { Text(tr(R.string.remove)) }
            }
            Help(field.help)
            content()
        }
    }
}

@Composable
private fun Help(text: String) {
    if (text.isBlank()) return
    var whole by remember(text) { mutableStateOf(false) }
    val plain = remember(text) { plainText(text) }
    Text(
        plain, Modifier.clickable { whole = !whole },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (whole) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun Field.problem(value: JsonElement?, context: FormContext) =
    if (value == null && !context.strict) null else problems(value).firstOrNull()?.message

private fun label(field: Field) = field.label + if (field.required && field.default == null && !field.nullable) " *" else ""

@Composable
private fun TextEditor(field: Field, value: JsonElement?, context: FormContext, locked: Boolean, onChange: (JsonElement?) -> Unit) {
    val type = field.type
    val text = (value as? JsonPrimitive)?.content.orEmpty()
    val json = type is FieldType.Json
    val multiline = json || type is FieldType.Text && type.multiline
    val path = type is FieldType.Text && type.path
    // Nothing of what the NAS hides can be seen, so there is no point in offering it.
    var shown by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    // What is already wrong with an empty field is said only when going on.
    val problem = field.problem(value.takeIf { text.isNotEmpty() }, context)
    Column {
        OutlinedTextField(
            text, { onChange(field.typed(it)) }, Modifier.fillMaxWidth(),
            enabled = !locked,
            label = { Text(label(field)) },
            supportingText = problem?.let { { Text(it) } },
            isError = problem != null,
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            maxLines = if (multiline) 14 else 1,
            textStyle = if (multiline) MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
            visualTransformation = if (field.secret && !multiline && !shown) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = when {
                    type is FieldType.Number && (type.min ?: -1.0) >= 0 -> if (type.whole) KeyboardType.Number else KeyboardType.Decimal
                    field.secret && !multiline -> KeyboardType.Password
                    else -> KeyboardType.Text
                },
            ),
            trailingIcon = when {
                locked -> null
                path -> ({ TextButton({ picking = true }) { Text(tr(R.string.choose)) } })
                field.secret && !multiline && text.isNotEmpty() && text != REDACTED -> ({ TextButton({ shown = !shown }) { Text(if (shown) tr(R.string.hide) else tr(R.string.show)) } })
                else -> null
            },
        )
        if (locked) Help(tr(R.string.it_cant_be_changed_once_created, field.help)) else Help(field.help)
    }
    if (picking) FolderPicker(text, type is FieldType.Text && type.file, context.folders, { picking = false }) { onChange(JsonPrimitive(it)) }
}

@Composable
private fun OptionEditor(
    field: Field, options: List<Option>, value: JsonElement?, context: FormContext, locked: Boolean, onChange: (JsonElement?) -> Unit,
) {
    val chosen = options.find { it.value == value }
    val problem = field.problem(value, context)
    val nothing = field.nullable || !field.required
    var open by remember { mutableStateOf(false) }
    Column {
        // The whole of it opens the list, which can have hundreds of time zones.
        Box {
            OutlinedTextField(
                chosen?.label ?: (value as? JsonPrimitive)?.content.orEmpty(), {}, Modifier.fillMaxWidth(),
                readOnly = true, singleLine = true, enabled = !locked, label = { Text(label(field)) }, isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
                placeholder = { Text(tr(R.string.not_chosen)) },
                trailingIcon = { Text("▾") },
            )
            if (!locked) Box(Modifier.matchParentSize().clickable(onClickLabel = tr(R.string.choose_x, field.label), role = Role.DropdownList) { open = true })
        }
        Help(field.help)
    }
    if (open) {
        PickDialog(field.label, listOf<Option?>(null).filter { nothing } + options, { it?.label ?: tr(R.string.not_chosen) }, { open = false }) { onChange(it?.value) }
    }
}

/** A list to choose one from, with a search if it is long. */
@Composable
fun <T> PickDialog(title: String, options: List<T>, name: (T) -> String, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    var search by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (options.size > 12) SearchField(search) { search = it }
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(options.filter { name(it).contains(search.trim(), ignoreCase = true) }) {
                        Text(name(it), Modifier.fillMaxWidth().clickable { onDismiss(); onPick(it) }.padding(vertical = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

@Composable
fun SearchField(text: String, modifier: Modifier = Modifier, label: String = tr(R.string.search), onChange: (String) -> Unit) = OutlinedTextField(
    text, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    trailingIcon = if (text.isEmpty()) null else ({ IconAction(R.drawable.ic_close, tr(R.string.clear_the_search)) { onChange("") } }),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
)

@Composable
private fun FlagEditor(field: Field, value: JsonElement?, locked: Boolean, onChange: (JsonElement?) -> Unit) {
    val on = (value as? JsonPrimitive)?.booleanOrNull
    // Going back to not set makes sense only where that is one of the answers.
    val next = when (on) {
        true -> false
        false -> if (field.nullable) null else true
        null -> true
    }
    val state = when (on) {
        true -> ToggleableState.On
        false -> ToggleableState.Off
        null -> ToggleableState.Indeterminate
    }
    Column {
        Row(
            Modifier.fillMaxWidth().triStateToggleable(state, enabled = !locked, role = Role.Checkbox) { onChange(next?.let(::JsonPrimitive)) }
                .padding(vertical = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            TriStateCheckbox(state, null, enabled = !locked)
            Text(field.label + if (on == null) " " + tr(R.string.not_set) else "")
        }
        Help(field.help)
    }
}

@Composable
private fun ItemsEditor(field: Field, type: FieldType.Items, list: JsonArray, context: FormContext, onChange: (JsonElement?) -> Unit) {
    if (list.isEmpty()) Text(tr(R.string.none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    list.forEachIndexed { index, item ->
        Column {
            FieldEditor(type.item.takeIf { it.label != field.label } ?: type.item.named("${field.label} ${index + 1}"), item, context) { changed ->
                // An item cannot be without a value: emptied, it is an empty text until it is removed.
                onChange(JsonArray(list.toMutableList().also { it[index] = changed ?: JsonPrimitive("") }))
            }
            TextButton({ onChange(JsonArray(list.filterIndexed { other, _ -> other != index })) }, Modifier.align(Alignment.End)) {
                Text(tr(R.string.remove_this_one), color = Status.bad)
            }
        }
    }
    val problem = if (list.size !in type.size && context.strict) field.problems(list).firstOrNull()?.message else null
    if (problem != null) Text(problem, color = Status.bad, style = MaterialTheme.typography.bodySmall)
    if (list.size < type.size.last) TextButton({ onChange(JsonArray(list + type.newItem())) }) { Text(tr(R.string.add)) }
}

private fun Field.named(label: String) = Field(name, label, type, help, required, default, nullable, hidden, fixed, secret, showIf)

@Composable
private fun VariantEditor(field: Field, type: FieldType.OneOf, value: JsonElement?, context: FormContext, onChange: (JsonElement?) -> Unit) {
    val current = type.variantOf(value)
    // Remembered for when what is typed so far does not say which it is.
    var picked by remember { mutableIntStateOf(-1) }
    val index = current.takeIf { it >= 0 } ?: picked
    Choice(tr(R.string.type), type.variants.getOrNull(index), type.variants, { it.title }) { variant ->
        picked = type.variants.indexOf(variant)
        if (picked != current) onChange(variant.start())
    }
    if (index < 0 && field.required && context.strict) Text(tr(R.string.choose_one_of_the_forms), color = Status.bad, style = MaterialTheme.typography.bodySmall)
    val variant = type.variants.getOrNull(index) ?: return
    val shape = variant.type
    if (shape is FieldType.Group) {
        GroupEditor(shape.fields, value as? JsonObject ?: JsonObject(emptyMap()), context, onChange)
    } else {
        FieldEditor(variant.named(tr(R.string.value)), value, context, onChange)
    }
}

/** Goes through the folders of the NAS to choose one. */
@Composable
private fun FolderPicker(current: String, file: Boolean, folders: Folders, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var path by remember {
        val folder = if (file) current.substringBeforeLast('/', "") else current.trimEnd('/')
        mutableStateOf(folder.takeIf { it.startsWith("$ROOT/") } ?: ROOT)
    }
    var section by remember { mutableStateOf(Section<List<PathEntry>>()) }
    LaunchedEffect(path) {
        section = Section()
        section = folders(path, file)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(if (file) R.string.choose_a_file else R.string.choose_a_folder)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                if (path != ROOT) TextButton({ path = path.substringBeforeLast('/') }) { Text(tr(R.string.up_one_level)) }
                SectionContent(section) { list ->
                    if (list.isEmpty()) Text(tr(if (file) R.string.it_is_empty else R.string.it_has_no_folders_inside), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(list) { entry ->
                            val inside = "$path/${entry.name}"
                            Row(
                                Modifier.fillMaxWidth().clickable { if (entry.folder) path = inside else { onDismiss(); onPick(inside) } }.padding(vertical = 12.dp),
                                Arrangement.spacedBy(12.dp),
                            ) {
                                if (file) Icon(painterResource(if (entry.folder) R.drawable.ic_folder else R.drawable.ic_file), null)
                                Text(entry.name)
                            }
                        }
                    }
                }
            }
        },
        // The pools themselves are inside this one, which is part of TrueNAS and not of the user.
        confirmButton = { if (!file) TextButton({ onDismiss(); onPick(path) }, enabled = path != ROOT) { Text(tr(R.string.use_this_one)) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

private const val ROOT = "/mnt"
