package com.vgege.nasmanager.ui

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.data.BACKUP_PASSWORD_MIN

@Composable
fun ExportDialog(onDismiss: () -> Unit, onConfirm: (password: String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val long = password.length >= BACKUP_PASSWORD_MIN
    FormDialog("Exportar los NAS", "Elegir dónde", long && password == again, onDismiss, { onConfirm(password) }) {
        Text(
            "Se guardarán todos los NAS de la app, con sus claves API y de SSH, y tus comandos guardados. El fichero va cifrado con " +
                "la contraseña que pongas aquí.",
        )
        Field("Contraseña", password, long, "Al menos $BACKUP_PASSWORD_MIN caracteres", secret = true) { password = it }
        Field("Repítela", again, again == password, if (again.isNotEmpty() && again != password) "No coinciden" else null, secret = true) { again = it }
        Text(
            "Si la olvidas, no se puede recuperar. Quien tenga el fichero y la contraseña podrá entrar en tus NAS.",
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
        title = { Text("Importar NAS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("Escribe la contraseña que pusiste al exportar. Los NAS que ya tengas en la app se sustituirán por los del fichero.")
                Field("Contraseña", password, secret = true) { password = it }
                if (working) LinearProgressIndicator() else if (error != null) Text(error, color = Status.bad)
            }
        },
        confirmButton = { TextButton({ onConfirm(password) }, enabled = password.isNotEmpty() && !working) { Text("Importar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}
