package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

const val CONFIG_KEY = "config"

/** @param onSave gets whether to add the secrets. */
@Composable
fun ConfigScreen(busy: Boolean, onSave: (Boolean) -> Unit) {
    var secrets by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Panel(title = "Guardar la configuración de TrueNAS") {
            Text(
                "Usuarios, carpetas compartidas, copias programadas, red y demás ajustes, por si hay que reinstalar o cambiar el disco " +
                    "del sistema. No incluye tus datos ni las apps.",
            )
            Check("Incluir la clave que abre las contraseñas guardadas", secrets) { secrets = it }
            Text(
                if (secrets) {
                    "Con ella se recupera todo. Guarda el fichero en un sitio seguro: no va cifrado, y quien lo tenga puede leer las " +
                        "contraseñas que guarda TrueNAS."
                } else {
                    "Sin ella, al restaurar en otro disco habrá que volver a poner las contraseñas de copias en la nube, correo y demás."
                },
                color = if (secrets) Status.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Button({ onSave(secrets) }, enabled = !busy) { Text(if (busy) "Guardando…" else "Guardar en el móvil") }
            Text(
                "Para recuperarla, en la web de TrueNAS: System → General Settings → Manage Configuration → Upload File.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

fun configFileName(nas: String, version: String?, secrets: Boolean, day: LocalDate): String {
    val parts = listOfNotNull("truenas", nas, version, day.toString()).map { it.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-') }
    return parts.filter { it.isNotEmpty() }.joinToString("-") + if (secrets) ".tar" else ".db"
}
