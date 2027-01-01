package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.form.hideSecrets
import com.vgege.nasmanager.core.form.prettyJson
import com.vgege.nasmanager.core.form.visible
import com.vgege.nasmanager.data.Answer
import com.vgege.nasmanager.data.FormDraft
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn

/** A form that takes the whole screen. */
@Composable
fun FormScreen(draft: FormDraft, folders: suspend (String) -> Section<List<String>>, onSubmit: () -> Unit, onClose: () -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var strict by remember { mutableStateOf(false) }
    val sending = draft.sending
    fun leave() {
        // While it is being sent, closing would only hide how it ends.
        if (sending == null && draft.changed) leaving = true else onClose()
    }
    BackHandler { leave() }
    val problems = draft.problems()
    val context = FormContext(draft.editing, strict, folders)

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Header(draft.title) { leave() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (draft.help.isNotBlank()) {
                item { Text(plainText(draft.help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            draft.sections.forEachIndexed { index, (title, fields) ->
                val shown = fields.filter { it.visible(draft.values) }
                if (title.isNotEmpty() && shown.isNotEmpty()) {
                    item("title $index") { Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
                }
                items(shown, key = { "$index ${it.name}" }) { field -> FieldEditor(field, draft.values[field.name], context) { draft.set(field.name, it) } }
            }
            if (draft.sections.all { it.second.isEmpty() }) {
                item { Text(tr(R.string.there_is_nothing_to_fill_in)) }
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            draft.error?.let { SelectionContainer { Text(it, color = Status.bad, maxLines = 8) } }
            if (strict && problems.isNotEmpty()) {
                val more = if (problems.size > 3) "\n" + trn(R.plurals.and_more, problems.size - 3, problems.size - 3) else ""
                Text(problems.take(3).joinToString("\n") { it.message } + more, color = Status.bad, style = MaterialTheme.typography.bodyMedium)
            }
            if (sending != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(sending.ifEmpty { tr(R.string.sending) }, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton({ leave() }) { Text(if (sending == null) tr(R.string.cancel) else tr(R.string.close)) }
                Button(
                    {
                        strict = true
                        if (problems.isEmpty()) if (draft.warning != null) confirming = true else onSubmit()
                    },
                    enabled = sending == null && (draft.changed || !draft.onlyChanges),
                ) { Text(draft.action) }
            }
        }
    }

    if (leaving) Confirm(tr(R.string.discard_what_you_have_typed), tr(R.string.what_you_have_filled_in_will), tr(R.string.discard), dangerous = true, { leaving = false }, onClose)
    if (confirming) Confirm(draft.title, draft.warning.orEmpty(), draft.action, onDismiss = { confirming = false }, onConfirm = onSubmit)
}

/** What the NAS answered, as it came. */
@Composable
fun AnswerScreen(answer: Answer, onCopy: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var secrets by remember { mutableStateOf(false) }
    val hidden = remember(answer) { hideSecrets(answer.value) }
    val text = remember(answer, secrets) { prettyJson(if (secrets) answer.value else hidden) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Header(answer.title, onClose)
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ onCopy(text) }) { Text(tr(R.string.copy)) }
            if (hidden != answer.value) TextButton({ secrets = !secrets }) { Text(if (secrets) tr(R.string.hide_secrets) else tr(R.string.show_secrets)) }
        }
        SelectionContainer {
            // By lines, since it can be huge.
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                items(text.lines()) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}
