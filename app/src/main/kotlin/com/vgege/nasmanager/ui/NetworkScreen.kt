package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Network
import com.vgege.nasmanager.core.api.NetworkSettings
import com.vgege.nasmanager.core.ssh.WakeCard
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

const val NETWORK_KEY = "network"

@Composable
fun NetworkScreen(network: Section<Network>, busy: Set<String>, readOnly: Boolean, wake: WakeActions? = null, onChange: (NetworkSettings, NetworkSettings) -> Unit) {
    val current = network.value
    if (current == null) {
        Centered { SectionContent(network) {} }
        return
    }
    // What was there when it was opened: the list refreshes behind the dialog.
    var editing by remember { mutableStateOf<NetworkSettings?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Panel(title = tr(R.string.general)) {
                val settings = current.settings
                Labelled(tr(R.string.name), listOf(settings.hostname, settings.domain).filter { it.isNotEmpty() }.joinToString("."))
                Labelled(tr(R.string.gateway), current.gateways.joinToString().ifEmpty { tr(R.string.none_ninguna) })
                Labelled("DNS", current.nameservers.joinToString().ifEmpty { tr(R.string.none_ninguno) })
                if (!readOnly) OutlinedButton({ editing = settings }, enabled = NETWORK_KEY !in busy) { Text(tr(R.string.rename_cambiar)) }
            }
        }
        items(current.interfaces, { it.name }) {
            ItemCard(
                title = it.name,
                state = if (it.up) tr(R.string.connected) else tr(R.string.not_connected),
                color = if (it.up) Status.good else MaterialTheme.colorScheme.outline,
                detail = it.description,
            ) {
                Labelled(tr(R.string.addresses), it.addresses.joinToString("\n").ifEmpty { tr(R.string.none_ninguna) })
                Labelled(tr(R.string.assignment), if (it.dhcp) tr(R.string.automatic_dhcp) else tr(R.string.manual))
                if (it.up && it.speed.isNotEmpty()) Labelled(tr(R.string.speed), it.speed)
                Labelled("MAC", it.mac)
                // Only one with the cable in will hear the order.
                if (wake != null && it.physical && it.up) Wake(it.name, readOnly, wake)
            }
        }
    }
    editing?.let { old -> NetworkDialog(old, { editing = null }) { onChange(old, it) } }
}

/** Of each network card. */
interface WakeActions {
    val sshReady: Boolean
    fun configureSsh()
    fun state(card: String): Flow<Section<WakeCard>>

    /** From now on. Gives why it could not be, or null if all went well. */
    suspend fun enable(card: String): String?
}

@Composable
private fun Wake(card: String, readOnly: Boolean, actions: WakeActions) {
    var round by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val small = MaterialTheme.typography.bodySmall
    if (!actions.sshReady) {
        Text(tr(R.string.wake_needs_ssh), style = small)
        if (!readOnly) TextButton(actions::configureSsh) { Text(tr(R.string.set_up_ssh)) }
        return
    }
    val state by remember(card, round) { actions.state(card) }.collectAsStateWithLifecycle(Section())
    state.error?.let { Text("Wake-on-LAN: $it", style = small) }
    val now = state.value ?: return
    Labelled(
        "Wake-on-LAN", tr(if (!now.supported) R.string.it_cannot else if (now.on) R.string.wake_on else R.string.wake_off),
        if (now.on) Status.good else MaterialTheme.colorScheme.onSurface,
    )
    if (now.on) Text(tr(R.string.the_bios_also_has_a_say), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (now.supported && !now.on && !readOnly) {
        OutlinedButton({
            busy = true
            problem = null
            scope.launch {
                try {
                    problem = actions.enable(card)
                    round++
                } finally {
                    busy = false
                }
            }
        }, enabled = !busy) { Text(tr(R.string.turn_on_wake)) }
    }
    problem?.let { Text(it, color = Status.bad, style = small) }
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
        tr(R.string.nas_network), tr(R.string.save), new != old && validName && validDomain && validGateway && new.nameservers.all(::address),
        onDismiss, { onChange(new) },
    ) {
        Text(tr(R.string.leave_empty_the_addresses_that_your), style = MaterialTheme.typography.bodySmall)
        Field(tr(R.string.name), new.hostname, validName) { new = new.copy(hostname = it.trim()) }
        Field(tr(R.string.domain), new.domain, validDomain) { new = new.copy(domain = it.trim()) }
        Field(tr(R.string.gateway), new.gateway, validGateway) { new = new.copy(gateway = it.trim()) }
        if (new.gateway != old.gateway) {
            Text(
                tr(R.string.if_you_get_it_wrong_the),
                color = Status.warning, style = MaterialTheme.typography.bodySmall,
            )
        }
        Field("DNS 1", new.nameserver1, address(new.nameserver1)) { new = new.copy(nameserver1 = it.trim()) }
        Field("DNS 2", new.nameserver2, address(new.nameserver2)) { new = new.copy(nameserver2 = it.trim()) }
        Field("DNS 3", new.nameserver3, address(new.nameserver3)) { new = new.copy(nameserver3 = it.trim()) }
    }
}
