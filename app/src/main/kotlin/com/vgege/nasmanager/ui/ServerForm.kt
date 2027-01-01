package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.rpc.ServerAddress
import com.vgege.nasmanager.core.ssh.SshKeys
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SshConfig

/**
 * The state is deliberately not saved across process death: that would write the API key and the
 * password, unencrypted, to the system's saved instance state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerFormScreen(
    server: Server?,
    onBack: (() -> Unit)?,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit,
    onSave: (Server) -> Unit,
    onImport: () -> Unit = {},
) {
    var address by remember {
        mutableStateOf(server?.let { if (it.port == 443) it.host else hostAndPort(it.host, it.port) }.orEmpty())
    }
    var name by remember { mutableStateOf(server?.name.orEmpty()) }
    var username by remember { mutableStateOf(server?.username.orEmpty()) }
    var apiKey by remember { mutableStateOf(server?.apiKey.orEmpty()) }
    var readOnly by remember { mutableStateOf(server?.readOnly ?: false) }
    var ssh by remember { mutableStateOf(server?.ssh ?: SshConfig()) }
    var sshPort by remember { mutableStateOf(ssh.port.toString()) }
    var deleting by remember { mutableStateOf(false) }

    val parsed = ServerAddress.parse(address)
    val port = sshPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val valid = parsed != null && port != null && username.isNotBlank() && apiKey.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (server == null) "Añadir NAS" else "Editar NAS") },
                navigationIcon = { if (onBack != null) IconAction(R.drawable.ic_back, "Volver", onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // With another NAS already here, it is in the menu.
            if (onBack == null) {
                OutlinedButton(onImport, Modifier.fillMaxWidth()) { Text("Importar desde una copia") }
            }
            Field(
                "Dirección", address, { address = it }, KeyboardType.Uri,
                hint = when {
                    address.trim().startsWith("http://", ignoreCase = true) ->
                        "Tiene que ser https: TrueNAS anula las claves API que viajan sin cifrar"
                    address.isNotBlank() && parsed == null -> "Dirección no válida"
                    else -> "Por ejemplo 192.168.1.50 o nas.local:444"
                },
                error = address.isNotBlank() && parsed == null,
            )
            Field("Nombre (opcional)", name, { name = it })
            Field("Usuario de TrueNAS", username, { username = it })
            Field(
                "Clave API", apiKey, { apiKey = it.trim() }, secret = true,
                hint = "En la web de TrueNAS: menú de tu usuario → My API Keys → Add",
            )
            Toggle(
                "Solo lectura",
                "Impide cualquier cambio desde la app y bloquea la consola",
                readOnly,
            ) { readOnly = it }

            HorizontalDivider()
            Text("Consola SSH (opcional)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Activa antes el servicio SSH en TrueNAS: System → Services.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Field("Usuario SSH", ssh.username, { ssh = ssh.copy(username = it.trim()) })
            Field("Puerto SSH", sshPort, { sshPort = it.trim() }, KeyboardType.Number, error = port == null)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!ssh.useKey, { ssh = ssh.copy(useKey = false) }, { Text("Contraseña") })
                FilterChip(ssh.useKey, { ssh = ssh.copy(useKey = true) }, { Text("Clave SSH") })
            }
            if (!ssh.useKey) {
                Field("Contraseña SSH", ssh.password, { ssh = ssh.copy(password = it) }, secret = true)
            } else if (ssh.publicKey.isEmpty()) {
                Text("Más segura que la contraseña. Se crea en el móvil y la parte privada solo sale de él, cifrada, si exportas los NAS.")
                OutlinedButton(onClick = {
                    val key = SshKeys.generate("nas-manager")
                    ssh = ssh.copy(privateKey = key.privatePem, publicKey = key.publicLine.trim())
                }) { Text("Crear clave") }
            } else {
                Text(
                    "Copia esta clave pública y pégala en TrueNAS: Credentials → Users → tu usuario → Edit → " +
                        "Authorized Keys. Después guarda aquí.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(ssh.publicKey, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { onCopy(ssh.publicKey) }) { Text("Copiar clave pública") }
            }

            Button(
                enabled = valid,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val target = parsed ?: return@Button
                    val moved = server != null && (server.host != target.host || server.port != target.port)
                    val sshMoved = server != null && (server.host != target.host || server.ssh.port != port)
                    val config = ssh.copy(
                        port = port ?: 22,
                        hostFingerprint = if (sshMoved) null else ssh.hostFingerprint,
                    )
                    val label = name.trim().ifEmpty { target.host }
                    onSave(
                        server?.copy(
                            name = label, host = target.host, port = target.port, username = username.trim(),
                            apiKey = apiKey, readOnly = readOnly, ssh = config,
                            certificateSha256 = if (moved) null else server.certificateSha256,
                        ) ?: Server(
                            name = label, host = target.host, port = target.port, username = username.trim(),
                            apiKey = apiKey, readOnly = readOnly, ssh = config,
                        ),
                    )
                },
            ) { Text("Guardar") }
            if (server != null) {
                OutlinedButton({ deleting = true }, Modifier.fillMaxWidth()) {
                    Text("Quitar de la app", color = Status.bad)
                }
            }
        }
    }
    if (deleting && server != null) {
        Confirm(
            "Quitar ${server.name}",
            "Se borran del móvil la dirección y las claves guardadas. En el NAS no cambia nada.",
            "Quitar", dangerous = true, onDismiss = { deleting = false }, onConfirm = onDelete,
        )
    }
}

private fun hostAndPort(host: String, port: Int) = if (':' in host) "[$host]:$port" else "$host:$port"

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text,
    hint: String? = null,
    error: Boolean = false,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        isError = error,
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = if (secret) KeyboardType.Password else type,
        ),
    )
}

@Composable
fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
