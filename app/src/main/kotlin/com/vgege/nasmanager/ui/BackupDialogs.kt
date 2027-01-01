package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.BACKUP_PASSWORD_MIN
import com.vgege.nasmanager.tr

@Composable
fun ExportDialog(onDismiss: () -> Unit, onConfirm: (password: String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val long = password.length >= BACKUP_PASSWORD_MIN
    FormDialog(tr(R.string.export_the_nas), tr(R.string.choose_where), long && password == again, onDismiss, { onConfirm(password) }) {
        Text(
            tr(R.string.all_the_nas_in_the_app),
        )
        Field(tr(R.string.password), password, long, tr(R.string.at_least_x_characters, BACKUP_PASSWORD_MIN), secret = true) { password = it }
        Field(tr(R.string.repeat_it), again, again == password, if (again.isNotEmpty() && again != password) tr(R.string.they_dont_match) else null, secret = true) { again = it }
        Text(
            tr(R.string.if_you_forget_it_it_cant),
            color = Status.warning, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** @param working while it is being read, which takes a moment. */
@Composable
fun ImportDialog(working: Boolean, error: String?, onDismiss: () -> Unit, onConfirm: (password: String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.import_nas)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(tr(R.string.type_the_password_you_set_when))
                Field(tr(R.string.password), password, secret = true) { password = it }
                if (working) LinearProgressIndicator() else if (error != null) Text(error, color = Status.bad)
            }
        },
        confirmButton = { TextButton({ onConfirm(password) }, enabled = password.isNotEmpty() && !working) { Text(tr(R.string.import_action)) } },
        dismissButton = { TextButton(onDismiss) { Text(tr(R.string.cancel)) } },
    )
}
