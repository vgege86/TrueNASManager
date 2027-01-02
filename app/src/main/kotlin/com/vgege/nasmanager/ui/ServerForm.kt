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
import com.vgege.nasmanager.tr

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
    onSettings: () -> Unit = {},
) {
    var address by remember {
        mutableStateOf(server?.let { if (it.port == 443) it.host else hostAndPort(it.host, it.port) }.orEmpty())
    }
    var other by remember { mutableStateOf(server?.takeIf { it.otherHost.isNotEmpty() }?.let { if (it.otherPort == 443) it.otherHost else hostAndPort(it.otherHost, it.otherPort) }.orEmpty()) }
    var name by remember { mutableStateOf(server?.name.orEmpty()) }
    var username by remember { mutableStateOf(server?.username.orEmpty()) }
    var apiKey by remember { mutableStateOf(server?.apiKey.orEmpty()) }
    var readOnly by remember { mutableStateOf(server?.readOnly ?: false) }
    var ssh by remember { mutableStateOf(server?.ssh ?: SshConfig()) }
    var sshPort by remember { mutableStateOf(ssh.port.toString()) }
    var deleting by remember { mutableStateOf(false) }

    val parsed = ServerAddress.parse(address)
    val port = sshPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val parsedOther = ServerAddress.parse(other)
    val valid = parsed != null && (other.isBlank() || parsedOther != null) && port != null && username.isNotBlank() && apiKey.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (server == null) tr(R.string.add_nas) else tr(R.string.edit_nas)) },
                navigationIcon = { if (onBack != null) IconAction(R.drawable.ic_back, tr(R.string.back), onBack) },
                // With a NAS, they are in the menu.
                actions = { if (onBack == null) IconAction(R.drawable.ic_tune, tr(R.string.settings_of_the_app), onSettings) },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).readable().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // With another NAS already here, it is in the menu.
            if (onBack == null) {
                OutlinedButton(onImport, Modifier.fillMaxWidth()) { Text(tr(R.string.import_from_a_backup)) }
            }
            Field(
                tr(R.string.address), address, { address = it }, KeyboardType.Uri,
                hint = when {
                    address.trim().startsWith("http://", ignoreCase = true) ->
                        tr(R.string.it_has_to_be_https_truenas)
                    address.isNotBlank() && parsed == null -> tr(R.string.invalid_address)
                    else -> tr(R.string.for_example_192_168_1_50)
                },
                error = address.isNotBlank() && parsed == null,
            )
            Field(
                tr(R.string.address_away_from_home), other, { other = it }, KeyboardType.Uri,
                hint = if (other.isNotBlank() && parsedOther == null) tr(R.string.invalid_address) else tr(R.string.such_as_that_of_tailscale_or),
                error = other.isNotBlank() && parsedOther == null,
            )
            Field(tr(R.string.name_optional), name, { name = it })
            Field(tr(R.string.truenas_user), username, { username = it })
            Field(
                tr(R.string.api_key), apiKey, { apiKey = it.trim() }, secret = true,
                hint = tr(R.string.in_the_truenas_web_interface_your),
            )
            Toggle(
                tr(R.string.read_only),
                tr(R.string.prevents_any_change_from_the_app),
                readOnly,
            ) { readOnly = it }

            HorizontalDivider()
            Text(tr(R.string.ssh_console_optional), style = MaterialTheme.typography.titleMedium)
            Text(
                tr(R.string.first_turn_on_the_ssh_service),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Field(tr(R.string.ssh_user), ssh.username, { ssh = ssh.copy(username = it.trim()) })
            Field(tr(R.string.ssh_port), sshPort, { sshPort = it.trim() }, KeyboardType.Number, error = port == null)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!ssh.useKey, { ssh = ssh.copy(useKey = false) }, { Text(tr(R.string.password)) })
                FilterChip(ssh.useKey, { ssh = ssh.copy(useKey = true) }, { Text(tr(R.string.ssh_key)) })
            }
            if (!ssh.useKey) {
                Field(tr(R.string.ssh_password), ssh.password, { ssh = ssh.copy(password = it) }, secret = true)
            } else if (ssh.publicKey.isEmpty()) {
                Text(tr(R.string.safer_than_the_password_it_is))
                OutlinedButton(onClick = {
                    val key = SshKeys.generate("nas-manager")
                    ssh = ssh.copy(privateKey = key.privatePem, publicKey = key.publicLine.trim())
                }) { Text(tr(R.string.create_key)) }
            } else {
                Text(
                    tr(R.string.copy_this_public_key_and_paste),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(ssh.publicKey, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { onCopy(ssh.publicKey) }) { Text(tr(R.string.copy_public_key)) }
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
                    val away = parsedOther?.takeIf { it != target }
                    val otherMoved = server != null && (server.otherHost != away?.host.orEmpty() || server.otherPort != (away?.port ?: 443))
                    val label = name.trim().ifEmpty { target.host }
                    onSave(
                        server?.copy(
                            name = label, host = target.host, port = target.port, username = username.trim(),
                            apiKey = apiKey, readOnly = readOnly, ssh = config,
                            certificateSha256 = if (moved) null else server.certificateSha256,
                            otherHost = away?.host.orEmpty(), otherPort = away?.port ?: 443,
                            otherCertificateSha256 = if (otherMoved) null else server.otherCertificateSha256,
                        ) ?: Server(
                            name = label, host = target.host, port = target.port, username = username.trim(),
                            apiKey = apiKey, readOnly = readOnly, ssh = config,
                            otherHost = away?.host.orEmpty(), otherPort = away?.port ?: 443,
                        ),
                    )
                },
            ) { Text(tr(R.string.save)) }
            if (server != null) {
                OutlinedButton({ deleting = true }, Modifier.fillMaxWidth()) {
                    Text(tr(R.string.remove_from_the_app), color = Status.bad)
                }
            }
        }
    }
    if (deleting && server != null) {
        Confirm(
            tr(R.string.remove_x, server.name),
            tr(R.string.the_address_and_the_saved_keys),
            tr(R.string.remove), dangerous = true, onDismiss = { deleting = false }, onConfirm = onDelete,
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
