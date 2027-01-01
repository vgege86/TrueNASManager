package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.UpdateStatus
import com.vgege.nasmanager.core.api.awaitsConsent
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.progressText

const val UPDATE_KEY = "update"

/**
 * @param last the latest attempt at updating since the NAS was started, if any.
 * @param onInstall also gets whether to save first the settings of TrueNAS.
 */
@Composable
fun UpdateScreen(
    installed: String?,
    status: Section<UpdateStatus>,
    last: Job?,
    busy: Boolean,
    readOnly: Boolean,
    onInstall: (reboot: Boolean, accepted: Boolean, config: Boolean) -> Unit,
    onReboot: () -> Unit,
    onCheck: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    var installing by remember { mutableStateOf<Boolean?>(null) }
    var rebooting by remember { mutableStateOf(false) }
    val running = last?.active == true
    val idle = !running && !busy && !readOnly
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Panel(title = "TrueNAS") {
            Labelled("Versión instalada", installed ?: "—")
            SectionContent(status) { now ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (now) {
                        UpdateStatus.UpToDate -> Text("Está al día.", color = Status.good)
                        UpdateStatus.RebootNeeded -> {
                            Text("La actualización está instalada. Falta reiniciar el NAS para usarla.", color = Status.warning)
                            if (idle) Button({ rebooting = true }) { Text("Reiniciar el NAS") }
                        }
                        is UpdateStatus.Unknown -> Text("TrueNAS no ofrece ninguna actualización. Dice: «${now.reason}»")
                        is UpdateStatus.Available -> {
                            Labelled("Disponible", now.version, Status.warning)
                            now.notesUrl?.takeIf { it.startsWith("https://") }?.let { url -> TextButton({ onOpenUrl(url) }) { Text("Ver los cambios") } }
                            if (idle) Button({ installing = false }) { Text("Actualizar") }
                        }
                    }
                }
            }
            if (!running) OutlinedButton(onCheck) { Text("Buscar de nuevo") }
        }
        if (busy && !running) {
            Panel(title = "Preparando la actualización") { LinearProgressIndicator() }
        }
        if (running) {
            Panel(title = "Actualizando") {
                val percent = last.progress.percent
                if (percent == null) LinearProgressIndicator() else Progress((percent / 100).toFloat())
                Text(progressText(last).ifEmpty { "Empezando…" })
                Text("Puedes salir de la app: el NAS sigue solo. No lo apagues.", style = MaterialTheme.typography.bodySmall)
            }
        } else if (last?.state == "FAILED" && status.value is UpdateStatus.Available) {
            val text = last.error.orEmpty().replace(Regex("^\\[E[A-Z]+] "), "").trim()
            if (last.awaitsConsent) {
                Panel(title = "TrueNAS avisa antes de seguir") {
                    Text(text, color = Status.warning)
                    if (idle) OutlinedButton({ installing = true }) { Text("Actualizar de todos modos") }
                }
            } else {
                Panel(title = "El último intento falló") { Text(text, color = Status.bad) }
            }
        }
    }
    installing?.let { accepted ->
        var reboot by remember { mutableStateOf(false) }
        // At the second try, the first one has saved it already.
        var config by remember { mutableStateOf(!accepted) }
        FormDialog("Actualizar TrueNAS", "Actualizar", true, { installing = null }, { onInstall(reboot, accepted, config) }) {
            Text(
                "Se descargará e instalará. La versión de ahora se conserva como entorno de arranque, así que se puede volver a ella " +
                    "desde TrueNAS.",
            )
            Check("Guardar antes la configuración en el móvil", config) { config = it }
            Text(
                if (config) {
                    "Elegirás dónde guardarla. Si no se puede guardar, no se actualizará. El fichero no va cifrado e incluye la clave de " +
                        "las contraseñas de TrueNAS: guárdalo en un sitio seguro."
                } else {
                    "Sin esa copia, si algo sale mal y hay que reinstalar, tendrás que volver a configurar TrueNAS a mano."
                },
                color = if (config) MaterialTheme.colorScheme.onSurfaceVariant else Status.warning,
                style = MaterialTheme.typography.bodySmall,
            )
            Check("Reiniciar el NAS al terminar", reboot) { reboot = it }
            Text(
                if (reboot) "Al reiniciar se cortarán las copias, las apps y las conexiones en curso." else "No se usará hasta que lo reinicies tú.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (rebooting) {
        Confirm(
            "Reiniciar el NAS",
            "Se cortarán las copias, las apps y las conexiones en curso. Tras una actualización puede tardar bastante en volver.",
            "Reiniciar", dangerous = true, onDismiss = { rebooting = false }, onConfirm = onReboot,
        )
    }
}
