package com.vgege.nasmanager.ui

import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.ssh.ConsoleTarget
import com.vgege.nasmanager.ssh.SshStatus
import com.vgege.nasmanager.ssh.TerminalSession
import com.vgege.nasmanager.tr
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

/** @param selected the console to show; when it is gone, the last one is shown. */
@Composable
fun ConsoleScreen(
    server: Server,
    sessions: List<TerminalSession>,
    selected: TerminalSession?,
    snippets: List<String>,
    onSnippets: (List<String>) -> Unit,
    onSelect: (TerminalSession) -> Unit,
    textSize: Int,
    keepAwake: Boolean,
    onOpen: (ConsoleTarget) -> Unit,
    onClose: (TerminalSession) -> Unit,
    onReconnect: (TerminalSession) -> Unit,
    onTrust: (TerminalSession, String) -> Unit,
    onConfigure: () -> Unit,
) {
    var showSnippets by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val current = selected?.takeIf { it in sessions } ?: sessions.lastOrNull()

    if (server.readOnly) {
        Centered { Text(tr(R.string.the_console_is_blocked_because_this), textAlign = TextAlign.Center) }
        return
    }
    if (current == null) {
        Centered {
            if (server.ssh.ready) {
                Text("${server.ssh.username}@${server.host}", fontFamily = FontFamily.Monospace)
                Button({ onOpen(ConsoleTarget.Ssh) }) { Text(tr(R.string.open_ssh)) }
            } else {
                Text(tr(R.string.the_details_needed_to_log_in), textAlign = TextAlign.Center)
                Button(onConfigure) { Text(tr(R.string.set_up_ssh)) }
            }
            OutlinedButton({ onOpen(ConsoleTarget.Nas) }) { Text(tr(R.string.open_the_truenas_shell)) }
            Text(
                tr(R.string.the_truenas_shell_works_with_your),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sessions.forEach { session ->
                    FilterChip(session === current, { onSelect(session) }, { Text(session.title) })
                }
            }
            Box {
                IconAction(R.drawable.ic_add, tr(R.string.new_console)) { choosing = true }
                DropdownMenu(choosing, { choosing = false }) {
                    DropdownMenuItem({ Text("SSH") }, {
                        choosing = false
                        if (server.ssh.ready) onOpen(ConsoleTarget.Ssh) else onConfigure()
                    })
                    DropdownMenuItem({ Text(tr(R.string.truenas_shell)) }, { choosing = false; onOpen(ConsoleTarget.Nas) })
                }
            }
            IconAction(R.drawable.ic_list, tr(R.string.saved_commands)) { showSnippets = true }
            IconAction(R.drawable.ic_close, tr(R.string.close_console)) { onClose(current) }
        }
        SessionStatus(current, server, { onReconnect(current) }, { onTrust(current, it) }, onConfigure)
        if (keepAwake && current.status == SshStatus.Connected) {
            val view = LocalView.current
            DisposableEffect(view) {
                view.keepScreenOn = true
                onDispose { view.keepScreenOn = false }
            }
        }
        if (current.status == SshStatus.Connected || current.status == SshStatus.Closed) {
            key(current) { TerminalPane(current, frozen = showSnippets, textSize, Modifier.weight(1f)) }
            ExtraKeys(current)
        }
    }

    if (showSnippets) {
        SnippetSheet(
            snippets,
            onSnippets,
            onRun = { showSnippets = false; current.send(it + "\r") },
            onDismiss = { showSnippets = false },
        )
    }
}

/** @param frozen keeps the size while the keyboard hides under a sheet, instead of resizing at every frame. */
@Composable
private fun TerminalPane(session: TerminalSession, frozen: Boolean, textSize: Int, modifier: Modifier) {
    val context = LocalContext.current
    Box(modifier.fillMaxWidth().background(Color.Black)) {
        Terminal(
            terminalEmulator = session.emulator,
            modifier = Modifier.fillMaxSize(),
            initialFontSize = textSize.sp,
            keyboardEnabled = true,
            modifierManager = session.modifiers,
            resizeSuspended = frozen,
            onPasteRequest = {
                context.getSystemService(ClipboardManager::class.java).primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                    ?.let { session.emulator.pasteText(it.toString()) }
            },
        )
    }
}

@Composable
private fun SessionStatus(
    session: TerminalSession,
    server: Server,
    onReconnect: () -> Unit,
    onTrust: (String) -> Unit,
    onConfigure: () -> Unit,
) {
    when (val status = session.status) {
        SshStatus.Connected -> Unit
        SshStatus.Connecting -> Centered {
            CircularProgressIndicator()
            Text(tr(R.string.connecting_to_x, if (session.target.shell == null) server.host else session.target.name))
        }
        SshStatus.Closed -> Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr(R.string.session_ended), Modifier.weight(1f))
            OutlinedButton(onReconnect) { Text(tr(R.string.reconnect)) }
        }
        is SshStatus.Failed -> Centered {
            Text(status.message, textAlign = TextAlign.Center)
            Button(onReconnect) { Text(tr(R.string.try_again)) }
            OutlinedButton(onConfigure) { Text(tr(R.string.check_the_details)) }
        }
        is SshStatus.UnknownHost -> HostIdentity(status.fingerprint, status.algorithm, status.changed, onTrust)
    }
}

/** Asks whether the server is who it should be. */
@Composable
fun HostIdentity(fingerprint: String, algorithm: String, changed: Boolean, onTrust: (String) -> Unit) {
    Centered {
        Text(
            if (changed) tr(R.string.the_identity_of_the_server_has) else tr(R.string.first_connection_to_this_server),
            style = MaterialTheme.typography.titleMedium,
            color = if (changed) Status.bad else Color.Unspecified,
        )
        Text(
            if (changed) {
                tr(R.string.it_may_be_because_you_have)
            } else {
                tr(R.string.to_make_sure_this_is_your)
            },
            textAlign = TextAlign.Center,
        )
        Text(
            "${algorithm}\n${fingerprint}",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
        Button({ onTrust(fingerprint) }) {
            Text(if (changed) tr(R.string.accept_the_new_identity) else tr(R.string.trust_and_connect))
        }
    }
}

@Composable
private fun ExtraKeys(session: TerminalSession) {
    fun press(key: Int) {
        session.emulator.dispatchKey(session.modifiers.mask, key)
        session.modifiers.clearTransients()
    }

    fun type(character: Char) {
        session.emulator.dispatchCharacter(session.modifiers.mask, character.code)
        session.modifiers.clearTransients()
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .horizontalScroll(rememberScrollState()).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Key("Esc") { press(VTermKey.ESCAPE) }
        Key("Tab") { press(VTermKey.TAB) }
        Key("Ctrl", session.modifiers.ctrl) { session.modifiers.ctrl = !session.modifiers.ctrl }
        Key("Alt", session.modifiers.alt) { session.modifiers.alt = !session.modifiers.alt }
        Key("↑") { press(VTermKey.UP) }
        Key("↓") { press(VTermKey.DOWN) }
        Key("←") { press(VTermKey.LEFT) }
        Key("→") { press(VTermKey.RIGHT) }
        listOf('/', '|', '-', '~').forEach { Key(it.toString()) { type(it) } }
        Key(tr(R.string.home)) { press(VTermKey.HOME) }
        Key(tr(R.string.end)) { press(VTermKey.END) }
        Key(tr(R.string.pgup)) { press(VTermKey.PAGEUP) }
        Key(tr(R.string.pgdn)) { press(VTermKey.PAGEDOWN) }
        (1..12).forEach { number -> Key("F$number") { press(VTermKey.FUNCTION_0 + number) } }
    }
}

@Composable
private fun Key(label: String, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(label, Modifier.padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnippetSheet(
    snippets: List<String>,
    onChange: (List<String>) -> Unit,
    onRun: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    // Opening halfway would leave the field for new commands off the screen.
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            Text(tr(R.string.tap_a_command_to_run_it), style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(snippets) { snippet ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            snippet,
                            Modifier.weight(1f).clickable { onRun(snippet) }.padding(vertical = 14.dp),
                            fontFamily = FontFamily.Monospace,
                        )
                        IconAction(R.drawable.ic_close, tr(R.string.remove_x, snippet)) { onChange(snippets - snippet) }
                    }
                }
            }
            Row(
                Modifier.padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), label = { Text(tr(R.string.new_command)) }, singleLine = true)
                Button(
                    enabled = draft.isNotBlank() && draft.trim() !in snippets,
                    onClick = { onChange(snippets + draft.trim()); draft = "" },
                ) { Text(tr(R.string.add)) }
            }
        }
    }
}
