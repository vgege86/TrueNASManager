package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.ssh.FileChangedException
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.files.TextEdit
import com.vgege.nasmanager.files.fileProblem
import com.vgege.nasmanager.files.parent
import com.vgege.nasmanager.files.writable
import com.vgege.nasmanager.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The file that is open, if any, on top of the rest. */
@Composable
fun EditorTab(server: Server, manager: FileManager) {
    val open by manager.edit.collectAsStateWithLifecycle()
    val edit = open?.takeIf { it.serverId == server.id } ?: return
    var saving by remember(edit) { mutableStateOf(false) }
    var problem by remember(edit) { mutableStateOf<String?>(null) }
    var conflict by remember(edit) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save(anyway: Boolean) {
        saving = true
        scope.launch {
            try {
                manager.save(server, edit, anyway)
            } catch (e: CancellationException) {
                throw e
            } catch (_: FileChangedException) {
                conflict = true
            } catch (e: Exception) {
                problem = fileProblem(server, e)
            } finally {
                saving = false
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        EditorScreen(edit, saving, server.readOnly || !writable(parent(edit.path).orEmpty()), { save(false) }, manager::closeEdit)
    }
    problem?.let { Notice(tr(R.string.it_could_not_be_saved), it + "\n\n" + tr(R.string.what_you_wrote_is_still_here)) { problem = null } }
    if (conflict) {
        Confirm(
            tr(R.string.the_file_has_changed), tr(R.string.another_changed_it_meanwhile), tr(R.string.save_mine), dangerous = true,
            onDismiss = { conflict = false }, onConfirm = { save(true) },
        )
    }
}

@Composable
fun EditorScreen(edit: TextEdit, saving: Boolean, readOnly: Boolean, onSave: () -> Unit, onClose: () -> Unit) {
    var wrap by rememberSaveable { mutableStateOf(true) }
    var search by rememberSaveable { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val changed by remember(edit) { derivedStateOf { edit.changed } }
    val focus = remember { FocusRequester() }
    val leave = { if (saving) Unit else if (changed) leaving = true else onClose() }
    BackHandler(onBack = leave)

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Header((if (changed) "• " else "") + edit.name, leave) }
            if (!readOnly) TextButton(onSave, enabled = changed && !saving) { Text(tr(R.string.save)) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(search != null, { search = if (search == null) "" else null }, { Text(tr(R.string.search)) }, Modifier.padding(end = 8.dp))
            FilterChip(wrap, { wrap = !wrap }, { Text(tr(R.string.wrap_lines)) })
            if (!readOnly) {
                TextButton(edit.state.undoState::undo, enabled = edit.state.undoState.canUndo && !saving) { Text(tr(R.string.undo)) }
                TextButton(edit.state.undoState::redo, enabled = edit.state.undoState.canRedo && !saving) { Text(tr(R.string.redo)) }
            }
        }
        search?.let { words ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    words, { search = it; missing = false }, Modifier.weight(1f), label = { Text(tr(R.string.text_to_find)) }, singleLine = true,
                    isError = missing, supportingText = if (missing) ({ Text(tr(R.string.nothing_matches)) }) else null,
                )
                TextButton(
                    {
                        missing = !edit.find(words)
                        // The text only moves to what is selected when it is where one is writing.
                        if (!missing) focus.requestFocus()
                    },
                    enabled = words.isNotEmpty(),
                ) { Text(tr(R.string.next_one)) }
            }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val sideways = rememberScrollState()
            Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(sideways)) {
                BasicTextField(
                    edit.state,
                    (if (wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = this@BoxWithConstraints.maxWidth))
                        .fillMaxHeight().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus).testTag("text"),
                    readOnly = readOnly || saving,
                    // What the keyboard would correct here are settings.
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    textStyle = TextStyle(MaterialTheme.colorScheme.onSurface, 14.sp, fontFamily = FontFamily.Monospace, lineHeight = 20.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
    if (leaving) {
        Confirm(tr(R.string.discard_what_you_have_typed), tr(R.string.the_changes_will_be_lost), tr(R.string.discard), dangerous = true, { leaving = false }, onClose)
    }
}
