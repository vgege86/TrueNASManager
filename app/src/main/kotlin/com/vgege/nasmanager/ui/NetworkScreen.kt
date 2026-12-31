package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.core.api.Network
import com.vgege.nasmanager.core.api.NetworkSettings
import com.vgege.nasmanager.data.Section

const val NETWORK_KEY = "network"

@Composable
fun NetworkScreen(network: Section<Network>, busy: Set<String>, readOnly: Boolean, onChange: (NetworkSettings, NetworkSettings) -> Unit) {
    val current = network.value
    if (current == null) {
        Centered { SectionContent(network) {} }
        return
    }
    // What was there when it was opened: the list refreshes behind the dialog.
    var editing by remember { mutableStateOf<NetworkSettings?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Panel(title = "General") {
                val settings = current.settings
                Labelled("Nombre", listOf(settings.hostname, settings.domain).filter { it.isNotEmpty() }.joinToString("."))
                Labelled("Puerta de enlace", current.gateways.joinToString().ifEmpty { "ninguna" })
                Labelled("DNS", current.nameservers.joinToString().ifEmpty { "ninguno" })
                if (!readOnly) OutlinedButton({ editing = settings }, enabled = NETWORK_KEY !in busy) { Text("Cambiar") }
            }
        }
        items(current.interfaces, { it.name }) {
            ItemCard(
                title = it.name,
                state = if (it.up) "Conectada" else "Sin conexión",
                color = if (it.up) Status.good else MaterialTheme.colorScheme.outline,
                detail = it.description,
            ) {
                Labelled("Direcciones", it.addresses.joinToString("\n").ifEmpty { "ninguna" })
                Labelled("Asignación", if (it.dhcp) "automática (DHCP)" else "manual")
                if (it.up && it.speed.isNotEmpty()) Labelled("Velocidad", it.speed)
                Labelled("MAC", it.mac)
            }
        }
    }
    editing?.let { old -> NetworkDialog(old, { editing = null }) { onChange(old, it) } }
}

private val HOSTNAME = Regex("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val DOMAIN = Regex("([A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*)?")
private val IPV4 = Regex("(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}")
private val IPV6 = Regex("[0-9A-Fa-f:]*:[0-9A-Fa-f:.]*")

@Composable
private fun NetworkDialog(old: NetworkSettings, onDismiss: () -> Unit, onChange: (NetworkSettings) -> Unit) {
    var new by remember { mutableStateOf(old) }
    fun address(text: String) = text.isEmpty() || IPV4.matches(text) || IPV6.matches(text)
    val validName = HOSTNAME.matches(new.hostname)
    val validDomain = DOMAIN.matches(new.domain)
    val validGateway = new.gateway.isEmpty() || IPV4.matches(new.gateway)
    FormDialog(
        "Red del NAS", "Guardar", new != old && validName && validDomain && validGateway && new.nameservers.all(::address),
        onDismiss, { onChange(new) },
    ) {
        Text("Deja vacías las direcciones que asigna tu router.", style = MaterialTheme.typography.bodySmall)
        Field("Nombre", new.hostname, validName) { new = new.copy(hostname = it.trim()) }
        Field("Dominio", new.domain, validDomain) { new = new.copy(domain = it.trim()) }
        Field("Puerta de enlace", new.gateway, validGateway) { new = new.copy(gateway = it.trim()) }
        if (new.gateway != old.gateway) {
            Text(
                "Si te equivocas, el NAS puede quedarse sin Internet y dejar de responder fuera de tu red local.",
                color = Status.warning, style = MaterialTheme.typography.bodySmall,
            )
        }
        Field("DNS 1", new.nameserver1, address(new.nameserver1)) { new = new.copy(nameserver1 = it.trim()) }
        Field("DNS 2", new.nameserver2, address(new.nameserver2)) { new = new.copy(nameserver2 = it.trim()) }
        Field("DNS 3", new.nameserver3, address(new.nameserver3)) { new = new.copy(nameserver3 = it.trim()) }
    }
}
